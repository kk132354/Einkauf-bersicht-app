package de.einkauf.uebersicht.data.repo

import de.einkauf.uebersicht.core.ErrorLogger
import de.einkauf.uebersicht.data.db.*
import de.einkauf.uebersicht.domain.*
import java.security.MessageDigest
import java.time.LocalDate

data class ImportOutcome(
    val orderId: Long?,
    val created: Boolean,
    val conflicts: Int,
    val parcelsAdded: Int,
    val paymentsAdded: Int,
    val refundsAdded: Int,
)

/** Übernimmt Importvorschläge in die Datenbank – ohne Daten unkontrolliert zu überschreiben. */
class ImportService(
    private val c: RepoContext,
    private val orders: OrderRepository,
    private val parcels: ParcelRepository,
    private val payments: PaymentRepository,
) {
    private val odao = c.db.orders()
    private val meta = c.db.meta()

    suspend fun resolveAccount(shop: String, email: String?): Long? {
        if (email.isNullOrBlank()) return null
        val all = c.db.organization().getAccounts()
        all.firstOrNull { it.shop.equals(shop, true) && it.email.equals(email, true) }?.let { return it.id }
        return c.db.organization().insertAccount(AccountEntity(shop = shop, name = email, email = email))
    }

    suspend fun apply(parsed: ParsedImport, source: SourceInfo, accountId: Long?, shopOverride: String? = null, sourceRef: String? = null): ImportOutcome = c.tx {
        val shop = shopOverride?.takeIf { it.isNotBlank() } ?: parsed.shop
        var orderId: Long? = null
        var created = false
        var conflicts = 0
        val now = System.currentTimeMillis()

        if (parsed.orderNumber != null) {
            requireNotNull(shop) { "Shop unbekannt" }
            val existing = odao.findByKey(shop, parsed.orderNumber).firstOrNull { accountId == null || it.accountId == null || it.accountId == accountId }
            val incomingTotal = parsed.totalMinor?.let { "$it ${parsed.currency ?: "EUR"}" }
            if (existing == null) {
                val o = OrderEntity(
                    shop = shop, accountId = accountId, orderNumber = parsed.orderNumber, orderDate = parsed.orderDate,
                    status = parsed.status ?: OrderStatus.ORDERED, totalMinor = parsed.totalMinor, currency = parsed.currency ?: "EUR",
                    seller = parsed.seller, url = parsed.url, source = source.kind, integrationId = source.integrationId,
                    importedAt = now, updatedAt = now, lastSyncedAt = now, needsReview = parsed.confidence < 0.7f,
                )
                val withFx = o.totalMinor?.let { t -> c.fx.convert(t, o.currency, o.orderDate ?: LocalDate.now().toEpochDay()) }
                    ?.let { o.copy(totalEurMinor = it.eurMinor, fxRate = it.rate, fxDate = it.rateDate) } ?: o
                val id = odao.insert(withFx)
                orderId = id; created = true
                val saved = withFx.copy(id = id)
                orders.trackedValues(saved).forEach { (f, v) ->
                    if (!v.isNullOrBlank()) meta.upsertProvenance(ProvenanceEntity("order", id, f, source.key, source.integrationId, sourceRef, now, now))
                }
                if (parsed.items.isNotEmpty()) orders.replaceItems(id, shop, parsed.items.map { ItemDraft(it.name, it.quantity, it.unitMinor, it.variant, it.imageUrl, it.url) })
                c.audit.record<OrderEntity>("order", id, "CREATE", null, saved, "Bestellung ${saved.orderNumber} importiert (${source.key})")
                c.events.emit(AppEvent.NewOrder(id, shop, saved.orderNumber))
                val all = odao.getAll()
                val dismissed = meta.dismissals().map { it.orderIdA to it.orderIdB }.toSet()
                DuplicateDetector.find(all, dismissed).filter { it.a.id == id || it.b.id == id }.forEach { c.events.emit(AppEvent.PossibleDuplicate(it.a.id, it.b.id)) }
                if (UnusualOrderDetector.isUnusual(saved, all)) c.events.emit(AppEvent.UnusualOrder(id, shop))
            } else {
                orderId = existing.id
                val prov = meta.provenance("order", existing.id).associateBy { it.field }
                val cur = orders.trackedValues(existing)
                val existingMap = cur.mapValues { (f, v) -> FieldValue(v, prov[f]?.source ?: existing.source) }
                val incoming = mapOf(
                    "orderDate" to parsed.orderDate?.toString(), "status" to parsed.status?.name,
                    "total" to incomingTotal, "seller" to parsed.seller, "url" to parsed.url,
                )
                val result = MergeEngine.merge(existingMap, incoming, source.key)
                var o: OrderEntity = existing
                for (ch in result.applied) {
                    o = OrderFields.apply(o, ch.field, ch.newValue)
                    meta.upsertProvenance(ProvenanceEntity("order", existing.id, ch.field, source.key, source.integrationId, sourceRef, prov[ch.field]?.importedAt ?: now, now))
                }
                for (cf in result.conflicts) {
                    if (meta.openConflict("order", existing.id, cf.field) == null && meta.resolvedCount("order", existing.id, cf.field, cf.incoming) == 0) {
                        meta.insertConflict(ConflictEntity(entityType = "order", entityId = existing.id, field = cf.field, existingValue = cf.existing, existingSource = cf.existingSource, incomingValue = cf.incoming, incomingSource = source.key, incomingSourceRef = sourceRef))
                        conflicts++
                    }
                }
                o = o.copy(lastSyncedAt = now, updatedAt = if (result.applied.isNotEmpty()) now else o.updatedAt)
                odao.update(o)
                if (result.applied.isNotEmpty()) c.audit.record("order", existing.id, "UPDATE", existing, o, "Bestellung ${existing.orderNumber} synchronisiert (${source.key})")
                if (odao.getItems(existing.id).isEmpty() && parsed.items.isNotEmpty())
                    orders.replaceItems(existing.id, existing.shop, parsed.items.map { ItemDraft(it.name, it.quantity, it.unitMinor, it.variant, it.imageUrl, it.url) })
            }
        }

        // Pakete (nur hinzufügen)
        var parcelsAdded = 0
        for (t in parsed.tracking) {
            val isNew = c.db.parcels().findByTracking(CarrierDetector.normalize(t.number)) == null
            parcels.add(t.number, orderId, t.carrier, null, source.key)
            if (isNew) parcelsAdded++
        }

        // Zahlungen
        var paymentsAdded = 0
        for (p in parsed.payments) {
            val existing = (p.reference?.let { c.db.payments().findByReference(p.provider, it) })
                ?: c.db.payments().getAll().firstOrNull {
                    it.provider == p.provider && it.amountMinor == p.amountMinor && it.currency == p.currency && it.dueDate == p.dueDate &&
                        (orderId == null || it.orderId == orderId || it.orderId == null)
                }
            if (existing != null) {
                if (p.paid && existing.status == PaymentStatus.OPEN)
                    payments.save(existing.copy(status = PaymentStatus.PAID, paidDate = p.paidDate ?: LocalDate.now().toEpochDay(), orderId = existing.orderId ?: orderId))
                else if (existing.orderId == null && orderId != null) payments.save(existing.copy(orderId = orderId))
            } else {
                payments.save(
                    PaymentEntity(
                        orderId = orderId, provider = p.provider, kind = p.kind, amountMinor = p.amountMinor, currency = p.currency,
                        dueDate = p.dueDate, paidDate = p.paidDate, status = if (p.paid) PaymentStatus.PAID else PaymentStatus.OPEN,
                        reference = p.reference, source = source.key,
                    )
                )
                paymentsAdded++
            }
        }

        // Rückerstattungen (nur hinzufügen)
        var refundsAdded = 0
        for (r in parsed.refunds) {
            val dup = c.db.payments().getAllRefunds().any { it.orderId == orderId && it.amountMinor == r.amountMinor && it.currency == r.currency && (it.date == r.date || it.date == null) }
            if (!dup) {
                payments.saveRefund(RefundEntity(orderId = orderId, amountMinor = r.amountMinor, currency = r.currency, date = r.date, status = if (r.received) RefundStatus.RECEIVED else RefundStatus.EXPECTED, source = source.key))
                refundsAdded++
            }
        }
        orderId?.let { orders.refreshDerived(it) }
        ImportOutcome(orderId, created, conflicts, parcelsAdded, paymentsAdded, refundsAdded)
    }
}

/** Setzt ein einzelnes (Konflikt-/Merge-)Feld auf einer Bestellung. */
object OrderFields {
    fun apply(o: OrderEntity, field: String, value: String?): OrderEntity = when (field) {
        "orderDate" -> o.copy(orderDate = value?.toLongOrNull())
        "status" -> o.copy(status = runCatching { OrderStatus.valueOf(value!!) }.getOrDefault(o.status))
        "total" -> value?.split(" ")?.let { o.copy(totalMinor = it[0].toLongOrNull(), currency = it.getOrElse(1) { "EUR" }) } ?: o
        "seller" -> o.copy(seller = value)
        "url" -> o.copy(url = value)
        else -> o
    }
}

/** Verwaltet Importkandidaten (Vorschau → Bestätigung → Übernahme, Wiederholung bei Fehlern). */
class CandidateRepository(
    private val c: RepoContext,
    private val importer: ImportService,
    private val log: ErrorLogger,
    private val templates: () -> List<ImportTemplate>,
    private val carriers: () -> List<CarrierDef>,
) {
    private val meta = c.db.meta()

    fun observePending() = meta.observePendingCandidates()
    fun observeNewCount() = meta.observeNewCandidateCount()

    companion object {
        fun refOf(msg: RawMessage): String =
            msg.messageId.ifBlank { sha1(msg.from + "|" + msg.subject + "|" + msg.body + "|" + (msg.dateMillis ?: 0)) }

        fun sha1(s: String): String = MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    /** Erzeugt einen Kandidaten. Rückgabe: null, wenn die Nachricht schon bekannt ist. */
    suspend fun ingest(msg: RawMessage, source: String, integrationId: String?, accountEmail: String?, autoApply: Boolean, storeUnparsed: Boolean = true): ImportCandidateEntity? {
        val ref = refOf(msg)
        if (meta.findCandidate(source, ref) != null) return null
        val parsed = ImportParser.parse(msg, templates(), carriers())
        if (parsed == null && !storeUnparsed) return null
        val cand = ImportCandidateEntity(
            source = source, sourceRef = ref, integrationId = integrationId, accountEmail = accountEmail, sender = msg.from,
            title = msg.subject.ifBlank { msg.body.lineSequence().firstOrNull { it.isNotBlank() }?.take(80) ?: "?" },
            rawText = msg.body.take(200_000), parsedJson = parsed?.toJson(),
            status = if (parsed == null) CandidateStatus.FAILED else CandidateStatus.NEW,
            error = if (parsed == null) "nothing_recognized" else null,
            receivedAt = msg.dateMillis ?: System.currentTimeMillis(),
        )
        val id = meta.insertCandidate(cand)
        if (id <= 0) return null
        if (parsed != null && autoApply && shouldAutoApply(parsed, accountEmail)) {
            importCandidate(id, null)
        }
        return meta.getCandidate(id)
    }

    /** Auto-Übernahme: nur bei sicherer Erkennung und wenn die Bestellung bekannt ist oder der Erstimport für Shop+Konto bereits bestätigt wurde. */
    private suspend fun shouldAutoApply(p: ParsedImport, accountEmail: String?): Boolean {
        if (p.confidence < 0.7f || p.warnings.isNotEmpty()) return false
        val shop = p.shop
        if (p.orderNumber != null) {
            if (shop == null) return false
            if (c.db.orders().findByKey(shop, p.orderNumber).isNotEmpty()) return true
            val accounts = c.db.organization().getAccounts().filter { it.shop.equals(shop, true) && (accountEmail == null || it.email.equals(accountEmail, true)) }
            return c.db.orders().getAll().any { o -> o.shop.equals(shop, true) && o.source != SourceInfo.MANUAL && (accounts.isEmpty() || accounts.any { it.id == o.accountId }) }
        }
        return true
    }

    suspend fun importCandidate(id: Long, shopOverride: String?): Result<ImportOutcome> {
        val cand = meta.getCandidate(id) ?: return Result.failure(IllegalArgumentException("Kandidat nicht gefunden"))
        return try {
            val parsed = cand.parsedJson?.let { ParsedImport.fromJson(it) } ?: error("Nichts erkannt")
            val shop = shopOverride ?: parsed.shop
            val accountId = shop?.let { importer.resolveAccount(it, cand.accountEmail) }
            val outcome = importer.apply(parsed, SourceInfo(cand.source, cand.integrationId), accountId, shopOverride, cand.sourceRef)
            meta.updateCandidate(cand.copy(status = CandidateStatus.IMPORTED, error = null, attempts = cand.attempts + 1))
            Result.success(outcome)
        } catch (e: Exception) {
            meta.updateCandidate(cand.copy(status = CandidateStatus.FAILED, error = e.message ?: e.javaClass.simpleName, attempts = cand.attempts + 1))
            log.error("import", "Import fehlgeschlagen: ${cand.title}", e, cand.integrationId)
            Result.failure(e)
        }
    }

    suspend fun ignore(id: Long) {
        val cand = meta.getCandidate(id) ?: return
        meta.updateCandidate(cand.copy(status = CandidateStatus.IGNORED))
    }

    /** Erneut erkennen (z. B. nach neuer Erweiterungsvorlage) und neu bewerten. */
    suspend fun reparse(id: Long): Boolean {
        val cand = meta.getCandidate(id) ?: return false
        val parsed = ImportParser.parse(RawMessage(cand.sender, cand.title, cand.rawText, cand.receivedAt, cand.sourceRef), templates(), carriers())
        meta.updateCandidate(cand.copy(parsedJson = parsed?.toJson(), status = if (parsed == null) CandidateStatus.FAILED else CandidateStatus.NEW, error = if (parsed == null) "nothing_recognized" else null, attempts = cand.attempts + 1))
        return parsed != null
    }

    suspend fun importAllNew(): Int {
        var n = 0
        for (cand in meta.getAllCandidates().filter { it.status == CandidateStatus.NEW }) if (importCandidate(cand.id, null).isSuccess) n++
        return n
    }
}
