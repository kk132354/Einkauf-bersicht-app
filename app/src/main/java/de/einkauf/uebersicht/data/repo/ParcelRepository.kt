package de.einkauf.uebersicht.data.repo

import de.einkauf.uebersicht.connectors.ConnectorException
import de.einkauf.uebersicht.connectors.TrackingResult
import de.einkauf.uebersicht.data.db.*
import de.einkauf.uebersicht.domain.*
import java.time.LocalDate

class ParcelRepository(private val c: RepoContext, private val orders: OrderRepository, private val extraCarriers: () -> List<CarrierDef>) {
    private val dao = c.db.parcels()
    private val meta = c.db.meta()

    fun observeAll() = dao.observeAll()
    fun observe(id: Long) = dao.observe(id)
    fun observeEvents(id: Long) = dao.observeEvents(id)
    fun observeForOrder(orderId: Long) = dao.observeForOrder(orderId)
    fun observeDeleted() = dao.observeDeleted()
    suspend fun get(id: Long) = dao.get(id)

    /** Legt ein Paket an. Existiert die Sendungsnummer schon, wird das vorhandene Paket (ggf. mit neuer Bestellung) zurückgegeben. */
    suspend fun add(trackingRaw: String, orderId: Long?, carrier: String? = null, label: String? = null, source: String = SourceInfo.MANUAL, hint: String = ""): Long {
        val tn = CarrierDetector.normalize(trackingRaw)
        require(tn.length >= 5) { "Sendungsnummer zu kurz" }
        dao.findByTracking(tn)?.let { existing ->
            if (existing.orderId == null && orderId != null) {
                dao.update(existing.copy(orderId = orderId)); orders.refreshDerived(orderId)
            }
            return existing.id
        }
        val code = carrier?.takeIf { it != Carriers.UNKNOWN } ?: CarrierDetector.detect(tn, extraCarriers(), hint).code
        val p = ParcelEntity(orderId = orderId, carrier = code, trackingNumber = tn, label = label, source = source, statusSource = source)
        val id = dao.insert(p)
        c.audit.record("parcel", id, "CREATE", null, p.copy(id = id), "Paket $tn angelegt")
        orderId?.let { orders.refreshDerived(it) }
        return id
    }

    suspend fun update(p: ParcelEntity) {
        val before = dao.get(p.id)
        dao.update(p)
        c.audit.record("parcel", p.id, "UPDATE", before, p, "Paket ${p.trackingNumber} geändert")
        p.orderId?.let { orders.refreshDerived(it) }
        if (before?.orderId != null && before.orderId != p.orderId) orders.refreshDerived(before.orderId)
    }

    suspend fun setManualStatus(id: Long, status: ParcelStatus) {
        val p = dao.get(id) ?: return
        update(p.copy(status = status, statusSource = SourceInfo.MANUAL, deliveredAt = if (status == ParcelStatus.DELIVERED) (p.deliveredAt ?: System.currentTimeMillis()) else p.deliveredAt))
    }

    suspend fun softDelete(id: Long) {
        val p = dao.get(id) ?: return
        update(p.copy(deletedAt = System.currentTimeMillis()))
    }

    suspend fun restore(id: Long) {
        val p = dao.get(id) ?: return
        update(p.copy(deletedAt = null))
    }

    suspend fun purge(id: Long) { dao.deleteEvents(id); dao.hardDelete(id) }

    /**
     * Übernimmt ein Trackingergebnis. Der Status der Sendungsverfolgung aktualisiert sich selbst (gleiche Quelle);
     * wurde der Status manuell gesetzt und weicht ab, entsteht stattdessen ein Konflikt.
     */
    suspend fun applyTracking(parcelId: Long, result: TrackingResult, sourceKey: String): Boolean {
        val p = dao.get(parcelId) ?: return false
        val now = System.currentTimeMillis()
        result.events.forEach { dao.insertEvent(ParcelEventEntity(parcelId = parcelId, time = it.time, location = it.location, description = it.description, status = it.status, source = sourceKey)) }
        val merge = MergeEngine.merge(
            existing = mapOf("status" to FieldValue(p.status.name, p.statusSource)),
            incoming = mapOf("status" to result.status.name),
            incomingSource = sourceKey, statusRank = null,
        )
        var updated = p.copy(lastCheckedAt = now, lastEventAt = result.events.maxOfOrNull { it.time } ?: p.lastEventAt)
        result.estimatedDelivery?.let { updated = updated.copy(estimatedDelivery = it) }
        result.deliveredAt?.let { updated = updated.copy(deliveredAt = it) }
        if (p.carrier == Carriers.UNKNOWN && result.detectedCarrier != null) updated = updated.copy(carrier = result.detectedCarrier)
        var changed = false
        merge.applied.firstOrNull { it.field == "status" }?.let {
            updated = updated.copy(status = ParcelStatus.valueOf(it.newValue!!), statusSource = sourceKey)
            changed = true
        }
        merge.conflicts.forEach { cf ->
            if (meta.openConflict("parcel", parcelId, cf.field) == null && meta.resolvedCount("parcel", parcelId, cf.field, cf.incoming) == 0) {
                meta.insertConflict(ConflictEntity(entityType = "parcel", entityId = parcelId, field = cf.field, existingValue = cf.existing, existingSource = cf.existingSource, incomingValue = cf.incoming, incomingSource = sourceKey))
            }
        }
        dao.update(updated)
        if (changed) {
            c.audit.record("parcel", parcelId, "UPDATE", p, updated, "Paket ${p.trackingNumber}: Status ${p.status} → ${updated.status}")
            c.events.emit(AppEvent.ParcelStatusChanged(parcelId, p.trackingNumber, p.carrier, p.status, updated.status))
        }
        updated.orderId?.let { orders.refreshDerived(it) }
        checkDelay(updated)
        return changed
    }

    suspend fun noteCheckFailed(parcelId: Long) {
        val p = dao.get(parcelId) ?: return
        dao.update(p.copy(lastCheckedAt = System.currentTimeMillis()))
    }

    /** Verspätet: voraussichtliche Lieferung liegt in der Vergangenheit und das Paket ist nicht zugestellt. */
    suspend fun checkDelay(p: ParcelEntity, today: LocalDate = LocalDate.now()) {
        val eta = p.estimatedDelivery ?: return
        if (p.status == ParcelStatus.DELIVERED || p.status == ParcelStatus.RETURNED || p.delayNotified) return
        if (eta < today.toEpochDay()) {
            dao.update(p.copy(delayNotified = true))
            c.events.emit(AppEvent.ParcelDelayed(p.id, p.trackingNumber))
        }
    }

    /** Pakete, die per Fernabfrage aktualisiert werden sollen (nicht zugestellt, nicht gelöscht). */
    suspend fun activeForSync(): List<ParcelEntity> =
        dao.getAll().filter { it.status != ParcelStatus.DELIVERED && it.status != ParcelStatus.RETURNED }
}

/** Fehlerklassifikation für Wiederholungslogik. */
fun ConnectorException.isRetryable() = kind == ConnectorException.Kind.TRANSIENT || kind == ConnectorException.Kind.RATE_LIMIT
