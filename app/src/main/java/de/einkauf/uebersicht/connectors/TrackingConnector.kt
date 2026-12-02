package de.einkauf.uebersicht.connectors

import de.einkauf.uebersicht.data.db.ParcelStatus

data class TrackingEvent(val time: Long, val location: String?, val description: String, val status: ParcelStatus)

data class TrackingResult(
    val status: ParcelStatus,
    val events: List<TrackingEvent>,
    /** epochDay */
    val estimatedDelivery: Long? = null,
    val deliveredAt: Long? = null,
    val detectedCarrier: String? = null,
)

class ConnectorException(val kind: Kind, message: String, cause: Throwable? = null) : Exception(message, cause) {
    enum class Kind {
        /** Schlüssel/Anmeldung ungültig oder abgelaufen (401/403). */
        AUTH,
        /** Kontingent erschöpft (429). */
        RATE_LIMIT,
        /** Schnittstelle existiert nicht mehr / wird nicht mehr unterstützt (404/410/501). */
        UNSUPPORTED,
        /** Netzwerk/Server vorübergehend nicht erreichbar → erneut versuchen. */
        TRANSIENT,
        /** Sendung unbekannt / nicht gefunden. */
        NOT_FOUND,
        /** Antwort nicht lesbar. */
        PARSE,
    }
}

/** Eine Quelle für Sendungsverfolgung. Wird nur genutzt, wenn die zugehörige Integration aktiviert ist. */
interface TrackingConnector {
    val integrationId: String
    fun supports(carrier: String): Boolean
    suspend fun track(carrier: String, number: String): TrackingResult
}
