package de.einkauf.uebersicht.data.repo

import de.einkauf.uebersicht.data.db.*
import de.einkauf.uebersicht.domain.SourceInfo
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.serializer

/** Konflikte: der Benutzer entscheidet, welche Angabe gilt. */
class ConflictRepository(private val c: RepoContext, private val orders: OrderRepository) {
    private val meta = c.db.meta()
    fun observeOpen() = meta.observeOpenConflicts()
    fun observeCount() = meta.observeOpenConflictCount()

    suspend fun resolve(id: Long, useIncoming: Boolean) = c.tx {
        val cf = meta.getConflict(id) ?: return@tx
        if (cf.resolved) return@tx
        if (useIncoming) {
            when (cf.entityType) {
                "order" -> c.db.orders().get(cf.entityId)?.let { before ->
                    val after = OrderFields.apply(before, cf.field, cf.incomingValue).copy(updatedAt = System.currentTimeMillis())
                    c.db.orders().update(after)
                    meta.upsertProvenance(ProvenanceEntity("order", cf.entityId, cf.field, cf.incomingSource, null, cf.incomingSourceRef))
                    c.audit.record("order", cf.entityId, "UPDATE", before, after, "Konflikt gelöst: ${cf.field} = ${cf.incomingValue}")
                    orders.refreshDerived(cf.entityId)
                }
                "parcel" -> c.db.parcels().get(cf.entityId)?.let { before ->
                    val after = before.copy(status = runCatching { ParcelStatus.valueOf(cf.incomingValue ?: "") }.getOrDefault(before.status), statusSource = cf.incomingSource)
                    c.db.parcels().update(after)
                    c.audit.record("parcel", cf.entityId, "UPDATE", before, after, "Konflikt gelöst: Status = ${cf.incomingValue}")
                    after.orderId?.let { orders.refreshDerived(it) }
                }
            }
        } else if (cf.entityType == "order") {
            // Bewusste Entscheidung für den bisherigen Wert: als manuell bestätigt markieren
            meta.upsertProvenance(ProvenanceEntity("order", cf.entityId, cf.field, SourceInfo.MANUAL))
        }
        meta.insertConflict(cf.copy(resolved = true, resolution = if (useIncoming) "incoming" else "existing"))
    }
}

enum class UndoResult { DONE, NOT_FOUND, ALREADY_UNDONE, CHANGED_SINCE, UNSUPPORTED }

/** Änderungsverlauf und Rückgängig-Machen anhand gespeicherter Vorher-/Nachher-Schnappschüsse. */
class HistoryRepository(private val c: RepoContext) {
    private val meta = c.db.meta()
    fun observe(limit: Int = 300) = meta.observeChanges(limit)

    private suspend inline fun <reified T> undoGeneric(
        ch: ChangeLogEntity,
        crossinline load: suspend (Long) -> T?,
        crossinline save: suspend (T) -> Unit,
        crossinline markDeleted: (T) -> T,
        crossinline normalize: (T, T) -> T = { a, _ -> a },
        crossinline keepCurrent: (T, T) -> T = { restored, _ -> restored },
    ): UndoResult {
        val current = load(ch.entityId) ?: return UndoResult.NOT_FOUND
        val after = ch.afterJson?.let { AppJson.decodeFromString(serializer<T>(), it) }
        if (after != null && normalize(after, current) != normalize(current, current)) return UndoResult.CHANGED_SINCE
        if (ch.action == "CREATE") save(markDeleted(current))
        else {
            val before = ch.beforeJson?.let { AppJson.decodeFromString(serializer<T>(), it) } ?: return UndoResult.UNSUPPORTED
            save(keepCurrent(before, current))
        }
        meta.markUndone(ch.id)
        return UndoResult.DONE
    }

    suspend fun undo(changeId: Long): UndoResult = c.tx {
        val ch = meta.getChange(changeId) ?: return@tx UndoResult.NOT_FOUND
        if (ch.undone) return@tx UndoResult.ALREADY_UNDONE
        val now = System.currentTimeMillis()
        when (ch.entityType) {
            "order" -> undoGeneric<OrderEntity>(ch, { c.db.orders().get(it) }, { c.db.orders().insert(it) }, { it.copy(deletedAt = now) },
                normalize = { x, ref -> x.copy(paymentState = ref.paymentState, deliveryState = ref.deliveryState, status = ref.status, updatedAt = 0, lastSyncedAt = null) },
                keepCurrent = { restored, cur -> restored.copy(paymentState = cur.paymentState, deliveryState = cur.deliveryState, updatedAt = now) })
            "parcel" -> undoGeneric<ParcelEntity>(ch, { c.db.parcels().get(it) }, { c.db.parcels().insert(it) }, { it.copy(deletedAt = now) },
                normalize = { x, _ -> x.copy(lastCheckedAt = null, lastEventAt = null, delayNotified = false) })
            "payment" -> undoGeneric<PaymentEntity>(ch, { c.db.payments().get(it) }, { c.db.payments().insert(it) }, { it.copy(deletedAt = now) })
            "refund" -> undoGeneric<RefundEntity>(ch, { c.db.payments().getRefund(it) }, { c.db.payments().insertRefund(it) }, { it.copy(deletedAt = now) })
            "return" -> undoGeneric<ReturnEntity>(ch, { c.db.returns().get(it) }, { c.db.returns().insert(it) }, { it.copy(deletedAt = now) })
            "document" -> undoGeneric<DocumentEntity>(ch, { c.db.documents().get(it) }, { c.db.documents().insert(it) }, { it.copy(deletedAt = now) })
            else -> UndoResult.UNSUPPORTED
        }
    }
}

class OrganizationRepository(private val c: RepoContext) {
    private val dao = c.db.organization()
    fun observeTags() = dao.observeTags()
    fun observeOrderTags() = dao.observeOrderTags()
    fun observeCollections() = dao.observeCollections()
    fun observeCollectionOrders() = dao.observeCollectionOrders()
    fun observeViews(screen: String) = dao.observeViews(screen)
    fun observeAccounts() = dao.observeAccounts()

    suspend fun addTag(orderId: Long, name: String) {
        val n = name.trim().removePrefix("#")
        if (n.isEmpty()) return
        val tag = dao.findTag(n) ?: TagEntity(name = n).let { it.copy(id = dao.insertTag(it)) }
        dao.addOrderTag(OrderTagEntity(orderId, tag.id))
    }
    suspend fun removeTag(orderId: Long, tagId: Long) = dao.removeOrderTag(OrderTagEntity(orderId, tagId))
    suspend fun deleteTag(id: Long) { dao.deleteTagLinks(id); dao.deleteTag(id) }
    suspend fun createCollection(name: String): Long = dao.insertCollection(CollectionEntity(name = name.trim()))
    suspend fun deleteCollection(id: Long) { dao.deleteCollectionLinks(id); dao.deleteCollection(id) }
    suspend fun addToCollection(collectionId: Long, orderId: Long) = dao.addToCollection(CollectionOrderEntity(collectionId, orderId))
    suspend fun removeFromCollection(collectionId: Long, orderId: Long) = dao.removeFromCollection(CollectionOrderEntity(collectionId, orderId))
    suspend fun saveView(screen: String, name: String, json: String) = dao.insertView(SavedViewEntity(screen = screen, name = name.trim(), json = json))
    suspend fun deleteView(id: Long) = dao.deleteView(id)

    suspend fun saveAccount(a: AccountEntity): Long = dao.insertAccount(a)
    /** Konten mit Bestellungen werden nur deaktiviert, leere Konten gelöscht. */
    suspend fun removeAccount(a: AccountEntity): Boolean {
        val used = c.db.orders().getAll().any { it.accountId == a.id }
        return if (used) { dao.updateAccount(a.copy(active = false)); false } else { dao.deleteAccount(a); true }
    }
}
