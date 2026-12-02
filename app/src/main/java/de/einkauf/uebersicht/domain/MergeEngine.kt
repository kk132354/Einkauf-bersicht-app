package de.einkauf.uebersicht.domain

import de.einkauf.uebersicht.data.db.OrderStatus

/** Quelle einer Angabe: Art (email, manual, notification, share, file, tracking …) + optional Integration/Konto. */
data class SourceInfo(val kind: String, val integrationId: String? = null) {
    val key: String get() = if (integrationId == null) kind else "$kind:$integrationId"
    companion object {
        const val MANUAL = "manual"
    }
}

data class FieldValue(val value: String?, val source: String)

data class FieldChange(val field: String, val newValue: String?)
data class FieldConflict(val field: String, val existing: String?, val existingSource: String, val incoming: String?)

data class MergeResult(
    /** Felder, die automatisch übernommen werden (leer → gefüllt, gleiche Quelle → aktualisiert). */
    val applied: List<FieldChange>,
    /** Widersprüche, die der Benutzer entscheiden muss. */
    val conflicts: List<FieldConflict>,
)

/**
 * Regeln:
 *  - Feld leer → eingehender Wert wird übernommen.
 *  - Wert gleich → nichts zu tun.
 *  - Wert verschieden und bisherige Quelle == eingehende Quelle (und nicht manuell bearbeitet) → aktualisiert.
 *    Status-Felder dürfen dabei nie zurückfallen (z. B. DELIVERED → CONFIRMED wird ignoriert).
 *  - Sonst (andere Quelle oder manuell bearbeitet) → Konflikt. Nichts wird überschrieben.
 */
object MergeEngine {
    private val statusRank = mapOf(
        OrderStatus.UNKNOWN to 0, OrderStatus.ORDERED to 1, OrderStatus.CONFIRMED to 2,
        OrderStatus.SHIPPED to 3, OrderStatus.DELIVERED to 4, OrderStatus.RETURNED to 5, OrderStatus.CANCELLED to 5,
    )

    val orderStatusRank: (String) -> Int = { statusRank[runCatching { OrderStatus.valueOf(it) }.getOrDefault(OrderStatus.UNKNOWN)] ?: 0 }

    /** [statusRank]: Rangfunktion für das Feld „status“, damit Status nicht zurückfällt; null = Quelle ist maßgeblich (z. B. Sendungsverfolgung). */
    fun merge(
        existing: Map<String, FieldValue>,
        incoming: Map<String, String?>,
        incomingSource: String,
        statusRank: ((String) -> Int)? = orderStatusRank,
    ): MergeResult {
        val applied = mutableListOf<FieldChange>()
        val conflicts = mutableListOf<FieldConflict>()
        for ((field, newValue) in incoming) {
            if (newValue.isNullOrBlank()) continue
            val cur = existing[field]
            val curValue = cur?.value
            if (cur == null || curValue.isNullOrBlank() || (field == "status" && curValue == "UNKNOWN")) { applied += FieldChange(field, newValue); continue }
            if (normalize(field, curValue) == normalize(field, newValue)) continue
            val sameSource = cur.source == incomingSource && cur.source != SourceInfo.MANUAL
            if (sameSource) {
                if (field == "status" && statusRank != null) {
                    if (statusRank(newValue) > statusRank(curValue)) applied += FieldChange(field, newValue)
                    // sonst: Rückfall ignorieren
                } else applied += FieldChange(field, newValue)
            } else {
                // Gleicher Status-Fortschritt aus anderer Quelle ist trotzdem ein Konflikt, damit nichts unkontrolliert überschrieben wird
                conflicts += FieldConflict(field, curValue, cur.source, newValue)
            }
        }
        return MergeResult(applied, conflicts)
    }

    private fun normalize(field: String, v: String): String = when (field) {
        "orderNumber" -> DuplicateDetector.normalizeNumber(v)
        else -> v.trim().lowercase()
    }
}
