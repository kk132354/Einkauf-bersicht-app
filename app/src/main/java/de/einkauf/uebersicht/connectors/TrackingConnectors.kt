package de.einkauf.uebersicht.connectors

import de.einkauf.uebersicht.core.Integrations
import de.einkauf.uebersicht.data.db.ParcelStatus
import kotlinx.serialization.json.*
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId

internal fun parseInstant(s: String?): Long? {
    if (s.isNullOrBlank()) return null
    return runCatching { OffsetDateTime.parse(s).toInstant().toEpochMilli() }.getOrNull()
        ?: runCatching { Instant.parse(s).toEpochMilli() }.getOrNull()
        ?: runCatching { LocalDateTime.parse(s).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() }.getOrNull()
        ?: runCatching { LocalDate.parse(s.take(10)).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() }.getOrNull()
}

internal fun epochDayOf(millis: Long?): Long? =
    millis?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay() }

private fun JsonElement?.obj(): JsonObject? = this as? JsonObject
private fun JsonElement?.arr(): JsonArray? = this as? JsonArray
private fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.takeIf { it.isString || it.contentOrNull != null }?.contentOrNull

/**
 * DHL „Shipment Tracking – Unified“ (offizielle API, kostenloser API-Schlüssel über developer.dhl.com).
 * Deckt DHL Paket, DHL eCommerce und DHL Express ab.
 */
class DhlConnector(
    private val http: HttpClient,
    private val apiKey: () -> String?,
    private val baseUrl: String = "https://api-eu.dhl.com",
) : TrackingConnector {
    override val integrationId = Integrations.DHL_API
    override fun supports(carrier: String) = carrier == "DHL"

    override suspend fun track(carrier: String, number: String): TrackingResult {
        val key = apiKey()?.takeIf { it.isNotBlank() }
            ?: throw ConnectorException(ConnectorException.Kind.AUTH, "Kein DHL-API-Schlüssel hinterlegt")
        val resp = http.request("GET", "$baseUrl/track/shipments?trackingNumber=${URLEncoder.encode(number, "UTF-8")}", mapOf("DHL-API-Key" to key, "Accept" to "application/json"), null)
        resp.failureOrNull()?.let { throw it }
        return parse(resp.body)
    }

    companion object {
        fun mapStatus(code: String?): ParcelStatus = when (code?.lowercase()) {
            "pre-transit" -> ParcelStatus.INFO_RECEIVED
            "transit" -> ParcelStatus.IN_TRANSIT
            "delivered" -> ParcelStatus.DELIVERED
            "failure" -> ParcelStatus.EXCEPTION
            "returned" -> ParcelStatus.RETURNED
            else -> ParcelStatus.UNKNOWN
        }

        fun parse(body: String): TrackingResult {
            val root = runCatching { Json.parseToJsonElement(body).obj() }.getOrNull()
                ?: throw ConnectorException(ConnectorException.Kind.PARSE, "DHL: ungültige JSON-Antwort")
            val shipment = root["shipments"].arr()?.firstOrNull().obj()
                ?: throw ConnectorException(ConnectorException.Kind.NOT_FOUND, "DHL: Sendung nicht gefunden")
            fun eventOf(o: JsonObject): TrackingEvent? {
                val t = parseInstant(o["timestamp"].str()) ?: return null
                val loc = o["location"].obj()?.get("address").obj()?.get("addressLocality").str()
                val desc = o["description"].str() ?: o["status"].str() ?: return null
                return TrackingEvent(t, loc, desc, mapStatus(o["statusCode"].str()))
            }
            val statusObj = shipment["status"].obj()
            val events = (shipment["events"].arr()?.mapNotNull { it.obj()?.let(::eventOf) } ?: emptyList()).toMutableList()
            statusObj?.let(::eventOf)?.let { latest -> if (events.none { it.time == latest.time && it.description == latest.description }) events += latest }
            val status = mapStatus(statusObj?.get("statusCode").str())
            val eta = parseInstant(shipment["estimatedTimeOfDelivery"].str())
                ?: parseInstant(shipment["estimatedDeliveryTimeFrame"].obj()?.get("estimatedThrough").str())
            val deliveredAt = if (status == ParcelStatus.DELIVERED) parseInstant(statusObj?.get("timestamp").str()) else null
            return TrackingResult(status, events.sortedByDescending { it.time }, epochDayOf(eta), deliveredAt)
        }
    }
}

/**
 * 17TRACK-Aggregator (Schlüssel über api.17track.net). Erkennt Dienstleister automatisch und deckt u. a.
 * DPD, Hermes, GLS, UPS, FedEx, Deutsche Post sowie internationale Dienste ab.
 */
class Track17Connector(
    private val http: HttpClient,
    private val apiKey: () -> String?,
    private val baseUrl: String = "https://api.17track.net/track/v2.2",
) : TrackingConnector {
    override val integrationId = Integrations.TRACK17
    override fun supports(carrier: String) = true

    private suspend fun call(path: String, key: String, number: String): JsonObject {
        val body = buildJsonArray { add(buildJsonObject { put("number", number) }) }.toString()
        val resp = http.request("POST", "$baseUrl/$path", mapOf("17token" to key, "Content-Type" to "application/json"), body)
        resp.failureOrNull()?.let { throw it }
        val root = runCatching { Json.parseToJsonElement(resp.body).obj() }.getOrNull()
            ?: throw ConnectorException(ConnectorException.Kind.PARSE, "17TRACK: ungültige JSON-Antwort")
        val code = (root["code"] as? JsonPrimitive)?.intOrNull
        if (code != null && code != 0) {
            val kind = when (code) {
                -18010002, -18010003, -18010004, -18010005 -> ConnectorException.Kind.AUTH
                -18010012 -> ConnectorException.Kind.RATE_LIMIT
                else -> ConnectorException.Kind.PARSE
            }
            throw ConnectorException(kind, "17TRACK Fehlercode $code")
        }
        return root
    }

    override suspend fun track(carrier: String, number: String): TrackingResult {
        val key = apiKey()?.takeIf { it.isNotBlank() }
            ?: throw ConnectorException(ConnectorException.Kind.AUTH, "Kein 17TRACK-Schlüssel hinterlegt")
        var root = call("gettrackinfo", key, number)
        var accepted = root["data"].obj()?.get("accepted").arr()?.firstOrNull().obj()
        if (accepted == null) {
            // Noch nicht registriert → registrieren und erneut abfragen
            call("register", key, number)
            root = call("gettrackinfo", key, number)
            accepted = root["data"].obj()?.get("accepted").arr()?.firstOrNull().obj()
                ?: throw ConnectorException(ConnectorException.Kind.NOT_FOUND, "17TRACK: noch keine Daten – später erneut versuchen")
        }
        return parse(accepted)
    }

    companion object {
        fun mapStatus(s: String?): ParcelStatus = when (s) {
            "InfoReceived" -> ParcelStatus.INFO_RECEIVED
            "InTransit", "AvailableForPickup" -> ParcelStatus.IN_TRANSIT
            "OutForDelivery" -> ParcelStatus.OUT_FOR_DELIVERY
            "Delivered" -> ParcelStatus.DELIVERED
            "DeliveryFailure", "Exception" -> ParcelStatus.EXCEPTION
            else -> ParcelStatus.UNKNOWN
        }

        fun parse(accepted: JsonObject): TrackingResult {
            val info = accepted["track_info"].obj()
            val latest = info?.get("latest_status").obj()
            val status = mapStatus(latest?.get("status").str())
            val events = mutableListOf<TrackingEvent>()
            info?.get("tracking").obj()?.get("providers").arr()?.forEach { p ->
                p.obj()?.get("events").arr()?.forEach { e ->
                    val o = e.obj() ?: return@forEach
                    val t = parseInstant(o["time_iso"].str() ?: o["time_utc"].str()) ?: return@forEach
                    val desc = o["description"].str() ?: return@forEach
                    events += TrackingEvent(t, o["location"].str(), desc, mapStatus(o["stage"].str()))
                }
            }
            val eta = info?.get("time_metrics").obj()?.get("estimated_delivery_date").obj()
            val etaMillis = parseInstant(eta?.get("to").str() ?: eta?.get("from").str())
            val deliveredAt = if (status == ParcelStatus.DELIVERED) events.maxByOrNull { it.time }?.time else null
            return TrackingResult(status, events.sortedByDescending { it.time }, epochDayOf(etaMillis), deliveredAt)
        }
    }
}
