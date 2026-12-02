package de.einkauf.uebersicht.data.repo

import androidx.room.withTransaction
import de.einkauf.uebersicht.data.db.*
import de.einkauf.uebersicht.domain.Money
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.serializer

/** Ereignisse, aus denen (je nach Einstellung) Benachrichtigungen entstehen. */
sealed interface AppEvent {
    data class NewOrder(val orderId: Long, val shop: String, val orderNumber: String) : AppEvent
    data class ParcelStatusChanged(val parcelId: Long, val tracking: String, val carrier: String, val old: ParcelStatus, val new: ParcelStatus) : AppEvent
    data class ParcelDelayed(val parcelId: Long, val tracking: String) : AppEvent
    data class PossibleDuplicate(val orderIdA: Long, val orderIdB: Long) : AppEvent
    data class UnusualOrder(val orderId: Long, val shop: String) : AppEvent
    data class RefundReceived(val refundId: Long, val amountMinor: Long, val currency: String) : AppEvent
}

fun interface EventSink { fun emit(event: AppEvent) }

object NoEvents : EventSink { override fun emit(event: AppEvent) {} }

val AppJson = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = false }

/** Änderungsverlauf mit Vorher/Nachher-Schnappschüssen als Grundlage für „Rückgängig“. */
class Audit(@PublishedApi internal val dao: MetaDao) {
    suspend inline fun <reified T> record(type: String, id: Long, action: String, before: T?, after: T?, description: String) {
        dao.insertChange(
            ChangeLogEntity(
                entityType = type, entityId = id, action = action,
                beforeJson = before?.let { AppJson.encodeToString(serializer<T>(), it) },
                afterJson = after?.let { AppJson.encodeToString(serializer<T>(), it) },
                description = description,
            )
        )
    }
}

class FxService(private val dao: MetaDao) {
    data class Conversion(val eurMinor: Long, val rate: Double, val rateDate: Long)

    /** Rechnet in EUR um, wenn für die Währung ein Kurs (am oder vor dem Datum) gespeichert ist. */
    suspend fun convert(minor: Long, currency: String, epochDay: Long): Conversion? {
        if (currency.equals("EUR", true)) return null
        val r = dao.rateOnOrBefore(currency.uppercase(), epochDay) ?: return null
        return Conversion(Money.toEur(minor, currency, r.eurPerUnit), r.eurPerUnit, r.date)
    }
}

/** Gemeinsame Abhängigkeiten der Repositories. */
class RepoContext(val db: AppDatabase, val audit: Audit, val fx: FxService, val events: EventSink) {
    suspend fun <T> tx(block: suspend () -> T): T = db.withTransaction { block() }
}
