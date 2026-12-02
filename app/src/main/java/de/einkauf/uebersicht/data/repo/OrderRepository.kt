package de.einkauf.uebersicht.data.repo

import de.einkauf.uebersicht.data.db.*
import de.einkauf.uebersicht.domain.*
import java.time.LocalDate

data class ItemDraft(
    val name: String,
    val quantity: Int = 1,
    val unitMinor: Long? = null,
    val variant: String? = null,
    val imageUri: String? = null,
    val url: String? = null,
    val seller: String? = null,
    val status: ItemStatus = ItemStatus.ORDERED,
)

class OrderRepository(private val c: RepoContext) {
    private val orders = c.db.orders()
    private val meta = c.db.meta()

    fun observeOrders() = orders.observeAll()
    fun observeDeleted() = orders.observeDeleted()
    fun observeOrder(id: Long) = orders.observe(id)
    fun observeItems() = orders.observeAllItems()
    fun observeItems(orderId: Long) = orders.observeItems(orderId)
    fun observeProducts() = orders.observeProducts()
    suspend fun get(id: Long) = orders.get(id)
    suspend fun searchIds(query: String): Set<Long> =
        if (query.isBlank()) emptySet() else orders.searchIds("%" + query.trim() + "%").toSet()

    private val trackedFields = listOf("orderNumber", "orderDate", "status", "total", "seller", "url")

    fun trackedValues(o: OrderEntity): Map<String, String?> = mapOf(
        "orderNumber" to o.orderNumber,
        "orderDate" to o.orderDate?.toString(),
        "status" to o.status.name,
        "total" to o.totalMinor?.let { "$it ${o.currency}" },
        "seller" to o.seller,
        "url" to o.url,
    )

    private suspend fun withFx(o: OrderEntity): OrderEntity {
        val total = o.totalMinor ?: return o.copy(totalEurMinor = null, fxRate = null, fxDate = null)
        if (o.currency.equals("EUR", true)) return o.copy(totalEurMinor = null, fxRate = null, fxDate = null)
        val conv = c.fx.convert(total, o.currency, o.orderDate ?: LocalDate.now().toEpochDay())
        return if (conv != null) o.copy(totalEurMinor = conv.eurMinor, fxRate = conv.rate, fxDate = conv.rateDate)
        else o.copy(totalEurMinor = null, fxRate = null, fxDate = null)
    }

    /** Legt eine Bestellung an oder speichert Änderungen (manuell vom Benutzer). Gibt die Order-ID zurück. */
    suspend fun saveManual(order: OrderEntity, items: List<ItemDraft>?): Long = c.tx {
        val now = System.currentTimeMillis()
        val prepared = withFx(order.copy(updatedAt = now))
        if (order.id == 0L) {
            val id = orders.insert(prepared.copy(source = SourceInfo.MANUAL, importedAt = now))
            val saved = prepared.copy(id = id, source = SourceInfo.MANUAL, importedAt = now)
            items?.let { replaceItems(id, prepared.shop, it) }
            trackedValues(saved).forEach { (f, v) -> if (!v.isNullOrBlank()) meta.upsertProvenance(ProvenanceEntity("order", id, f, SourceInfo.MANUAL)) }
            c.audit.record<OrderEntity>("order", id, "CREATE", null, saved, "Bestellung ${saved.orderNumber} angelegt")
            c.events.emit(AppEvent.NewOrder(id, saved.shop, saved.orderNumber))
            checkDuplicatesAndUnusual(saved)
            id
        } else {
            val before = orders.get(order.id)
            orders.update(prepared)
            items?.let { replaceItems(order.id, prepared.shop, it) }
            if (before != null) {
                val a = trackedValues(before); val b = trackedValues(prepared)
                trackedFields.filter { a[it] != b[it] }.forEach { meta.upsertProvenance(ProvenanceEntity("order", order.id, it, SourceInfo.MANUAL)) }
            }
            c.audit.record("order", order.id, "UPDATE", before, prepared, "Bestellung ${prepared.orderNumber} geändert")
            order.id
        }
    }

    /** Erzeugt/aktualisiert die Positionen einer Bestellung (inkl. Produktverknüpfung). */
    suspend fun replaceItems(orderId: Long, shop: String, drafts: List<ItemDraft>) {
        orders.deleteItemsOfOrder(orderId)
        for (d in drafts.filter { it.name.isNotBlank() }) {
            val product = orders.findProduct(shop, d.name.trim(), d.variant?.ifBlank { null })
                ?: ProductEntity(name = d.name.trim(), variant = d.variant?.ifBlank { null }, shop = shop, seller = d.seller, imageUri = d.imageUri, url = d.url)
                    .let { it.copy(id = orders.insertProduct(it)) }
            if (product.imageUri == null && d.imageUri != null || product.url == null && d.url != null) {
                orders.updateProduct(product.copy(imageUri = product.imageUri ?: d.imageUri, url = product.url ?: d.url))
            }
            orders.insertItem(OrderItemEntity(orderId = orderId, productId = product.id, quantity = d.quantity.coerceAtLeast(1), unitMinor = d.unitMinor, status = d.status))
        }
        orders.deleteOrphanProducts()
    }

    suspend fun updateProduct(p: ProductEntity) = orders.updateProduct(p)

    suspend fun setFlag(orderId: Long, favorite: Boolean? = null, archived: Boolean? = null, notes: String? = null, category: String? = null) {
        val before = orders.get(orderId) ?: return
        val after = before.copy(
            favorite = favorite ?: before.favorite, archived = archived ?: before.archived,
            notes = notes ?: before.notes, category = if (category != null) category.ifBlank { null } else before.category,
            updatedAt = System.currentTimeMillis(),
        )
        orders.update(after)
        c.audit.record("order", orderId, "UPDATE", before, after, "Bestellung ${after.orderNumber}: Organisation geändert")
    }

    suspend fun softDelete(orderId: Long) {
        val before = orders.get(orderId) ?: return
        val after = before.copy(deletedAt = System.currentTimeMillis())
        orders.update(after)
        c.audit.record("order", orderId, "UPDATE", before, after, "Bestellung ${before.orderNumber} gelöscht")
    }

    suspend fun restore(orderId: Long) {
        val before = orders.get(orderId) ?: return
        val after = before.copy(deletedAt = null, updatedAt = System.currentTimeMillis())
        orders.update(after)
        c.audit.record("order", orderId, "UPDATE", before, after, "Bestellung ${before.orderNumber} wiederhergestellt")
    }

    /** Endgültig löschen (nur aus dem Papierkorb). Entfernt auch zugehörige Positionen, Pakete etc. */
    suspend fun purge(orderId: Long) = c.tx {
        c.db.parcels().forOrder(orderId).forEach { c.db.parcels().deleteEvents(it.id); c.db.parcels().hardDelete(it.id) }
        c.db.payments().forOrder(orderId).forEach { c.db.payments().hardDelete(it.id) }
        orders.deleteItemsOfOrder(orderId)
        orders.hardDelete(orderId)
        meta.deleteProvenance("order", orderId)
        orders.deleteOrphanProducts()
    }

    /** Leitet Zahlungs- und Lieferstatus aus Zahlungen/Paketen ab. */
    suspend fun refreshDerived(orderId: Long) {
        val o = orders.get(orderId) ?: return
        val payments = c.db.payments().forOrder(orderId)
        val refunds = c.db.payments().getAllRefunds().filter { it.orderId == orderId }
        val pay = StateDerivation.paymentState(payments, refunds, o.paymentState)
        val parcels = c.db.parcels().forOrder(orderId)
        val del = StateDerivation.deliveryState(parcels)
        var status = o.status
        if (del == DeliveryState.DELIVERED && status != OrderStatus.CANCELLED && status != OrderStatus.RETURNED) status = OrderStatus.DELIVERED
        else if (del != DeliveryState.NONE && (status == OrderStatus.UNKNOWN || status == OrderStatus.ORDERED || status == OrderStatus.CONFIRMED)) status = OrderStatus.SHIPPED
        if (pay != o.paymentState || del != o.deliveryState || status != o.status) {
            orders.update(o.copy(paymentState = pay, deliveryState = del, status = status, updatedAt = System.currentTimeMillis()))
        }
    }

    private suspend fun checkDuplicatesAndUnusual(o: OrderEntity) {
        val all = orders.getAll()
        val dismissed = meta.dismissals().map { it.orderIdA to it.orderIdB }.toSet()
        DuplicateDetector.find(all, dismissed).filter { it.a.id == o.id || it.b.id == o.id }.forEach {
            c.events.emit(AppEvent.PossibleDuplicate(it.a.id, it.b.id))
        }
        if (UnusualOrderDetector.isUnusual(o, all)) c.events.emit(AppEvent.UnusualOrder(o.id, o.shop))
    }

    suspend fun detectDuplicates(): List<DuplicateDetector.Dup> {
        val dismissed = meta.dismissals().map { it.orderIdA to it.orderIdB }.toSet()
        return DuplicateDetector.find(orders.getAll(), dismissed)
    }

    suspend fun dismissDuplicate(a: Long, b: Long) = meta.dismiss(DuplicateDismissalEntity(minOf(a, b), maxOf(a, b)))

    /** Führt zwei Bestellungen zusammen: [keepId] bleibt, [dropId] wird in den Papierkorb verschoben, Verknüpfungen wandern zu [keepId]. */
    suspend fun mergeDuplicates(keepId: Long, dropId: Long) = c.tx {
        val keep = orders.get(keepId) ?: return@tx
        val drop = orders.get(dropId) ?: return@tx
        c.db.parcels().forOrder(dropId).forEach { c.db.parcels().update(it.copy(orderId = keepId)) }
        c.db.payments().forOrder(dropId).forEach { c.db.payments().update(it.copy(orderId = keepId)) }
        c.db.payments().getAllRefunds().filter { it.orderId == dropId }.forEach { c.db.payments().updateRefund(it.copy(orderId = keepId)) }
        c.db.returns().getAll().filter { it.orderId == dropId }.forEach { c.db.returns().update(it.copy(orderId = keepId)) }
        c.db.documents().getAll().filter { it.orderId == dropId }.forEach { c.db.documents().update(it.copy(orderId = keepId)) }
        if (orders.getItems(keepId).isEmpty()) orders.getItems(dropId).forEach { orders.updateItem(it.item.copy(orderId = keepId)) }
        val merged = keep.copy(
            orderDate = keep.orderDate ?: drop.orderDate, totalMinor = keep.totalMinor ?: drop.totalMinor,
            seller = keep.seller ?: drop.seller, url = keep.url ?: drop.url,
            notes = listOf(keep.notes, drop.notes).filter { it.isNotBlank() }.distinct().joinToString("\n"),
            favorite = keep.favorite || drop.favorite, updatedAt = System.currentTimeMillis(),
        )
        orders.update(merged)
        c.audit.record("order", keepId, "UPDATE", keep, merged, "Bestellung ${drop.orderNumber} (#$dropId) zusammengeführt")
        val dropped = drop.copy(deletedAt = System.currentTimeMillis())
        orders.update(dropped)
        c.audit.record("order", dropId, "UPDATE", drop, dropped, "Duplikat #$dropId in #$keepId zusammengeführt")
        refreshDerived(keepId)
    }

    /** Berechnet fehlende Euro-Gegenwerte neu (z. B. nachdem Wechselkurse hinzugekommen sind). Gibt die Anzahl aktualisierter Datensätze zurück. */
    suspend fun recomputeFx(): Int = c.tx {
        var n = 0
        for (o in orders.getAll()) {
            if (o.totalMinor == null || o.currency.equals("EUR", true) || o.totalEurMinor != null) continue
            val conv = c.fx.convert(o.totalMinor, o.currency, o.orderDate ?: LocalDate.now().toEpochDay()) ?: continue
            orders.update(o.copy(totalEurMinor = conv.eurMinor, fxRate = conv.rate, fxDate = conv.rateDate)); n++
        }
        for (p in c.db.payments().getAll()) {
            if (p.currency.equals("EUR", true) || p.eurMinor != null) continue
            val conv = c.fx.convert(p.amountMinor, p.currency, p.paidDate ?: p.dueDate ?: LocalDate.now().toEpochDay()) ?: continue
            c.db.payments().update(p.copy(eurMinor = conv.eurMinor, fxRate = conv.rate, fxDate = conv.rateDate)); n++
        }
        for (r in c.db.payments().getAllRefunds()) {
            if (r.currency.equals("EUR", true) || r.eurMinor != null) continue
            val conv = c.fx.convert(r.amountMinor, r.currency, r.date ?: LocalDate.now().toEpochDay()) ?: continue
            c.db.payments().updateRefund(r.copy(eurMinor = conv.eurMinor, fxRate = conv.rate, fxDate = conv.rateDate)); n++
        }
        n
    }

    // --- Konten ---
    fun observeAccounts() = c.db.organization().observeAccounts()
    suspend fun saveAccount(a: AccountEntity): Long = c.db.organization().insertAccount(a)
    suspend fun deleteAccount(a: AccountEntity) = c.db.organization().deleteAccount(a)
}
