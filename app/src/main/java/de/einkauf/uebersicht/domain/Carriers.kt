package de.einkauf.uebersicht.domain

/** Versanddienstleister (eingebaut). Erweiterungen können weitere ergänzen (siehe CarrierRegistry). */
data class CarrierDef(
    val code: String,
    val name: String,
    /** Platzhalter {n} wird durch die Sendungsnummer ersetzt. */
    val trackingUrl: String?,
    val numberPatterns: List<Regex> = emptyList(),
    val keywords: List<String> = emptyList(),
)

object Carriers {
    const val UNKNOWN = "UNKNOWN"

    val builtIn: List<CarrierDef> = listOf(
        CarrierDef("DHL", "DHL", "https://www.dhl.com/de-de/home/tracking.html?tracking-id={n}",
            listOf(Regex("^JJD\\d{18,}$"), Regex("^00\\d{18}$"), Regex("^\\d{10,12}$")), listOf("dhl")),
        CarrierDef("DEUTSCHE_POST", "Deutsche Post", "https://www.deutschepost.de/de/s/sendungsverfolgung.html?piececode={n}",
            listOf(Regex("^[A-Z]{2}\\d{9}[A-Z]{2}$")), listOf("deutsche post", "deutschepost")),
        CarrierDef("DPD", "DPD", "https://tracking.dpd.de/status/de_DE/parcel/{n}",
            listOf(Regex("^\\d{14}$"), Regex("^0\\d{13}$")), listOf("dpd")),
        CarrierDef("HERMES", "Hermes", "https://www.myhermes.de/empfangen/sendungsverfolgung/sendungsinformation/#{n}",
            listOf(Regex("^\\d{14}$"), Regex("^\\d{16}$"), Regex("^H\\d{19}$")), listOf("hermes")),
        CarrierDef("GLS", "GLS", "https://gls-group.com/DE/de/paketverfolgung?match={n}",
            listOf(Regex("^\\d{11,12}$")), listOf("gls")),
        CarrierDef("UPS", "UPS", "https://www.ups.com/track?tracknum={n}",
            listOf(Regex("^1Z[0-9A-Z]{16}$")), listOf("ups")),
        CarrierDef("FEDEX", "FedEx", "https://www.fedex.com/fedextrack/?trknbr={n}",
            listOf(Regex("^\\d{12}$"), Regex("^\\d{15}$"), Regex("^\\d{20,22}$")), listOf("fedex")),
    )

    fun byCode(code: String, extra: List<CarrierDef> = emptyList()): CarrierDef? =
        (builtIn + extra).firstOrNull { it.code == code }

    fun displayName(code: String, extra: List<CarrierDef> = emptyList()): String =
        byCode(code, extra)?.name ?: if (code == UNKNOWN) "?" else code

    fun trackingUrl(code: String, number: String, extra: List<CarrierDef> = emptyList()): String? =
        byCode(code, extra)?.trackingUrl?.replace("{n}", number)
}

data class CarrierGuess(val code: String, val confident: Boolean)

object CarrierDetector {
    private val strong = listOf(
        "UPS" to Regex("^1Z[0-9A-Z]{16}$"),
        "DHL" to Regex("^JJD\\d{18,}$"),
        "DHL" to Regex("^00340\\d{15}$"),
        "DEUTSCHE_POST" to Regex("^[A-Z]{2}\\d{9}[A-Z]{2}$"),
        "HERMES" to Regex("^H\\d{19}$"),
    )

    fun normalize(raw: String): String = raw.trim().replace(Regex("[\\s\\-]"), "").uppercase()

    /**
     * Rät den Dienstleister. [hint] ist optionaler Kontext (Absender, Betreff, Text), in dem Dienstleister
     * namentlich genannt sein können. Ist nichts eindeutig, wird UNKNOWN zurückgegeben – dann kann der
     * Benutzer selbst wählen oder ein Aggregator (17TRACK) den Dienst automatisch erkennen.
     */
    fun detect(number: String, extra: List<CarrierDef> = emptyList(), hint: String = ""): CarrierGuess {
        val n = normalize(number)
        strong.firstOrNull { it.second.matches(n) }?.let { return CarrierGuess(it.first, true) }
        val all = Carriers.builtIn + extra
        val h = hint.lowercase()
        val fromHint = all.filter { c -> c.keywords.any { k -> Regex("\\b" + Regex.escape(k) + "\\b").containsMatchIn(h) } }
        val candidates = all.filter { c -> c.numberPatterns.any { it.matches(n) } }
        val both = candidates.filter { c -> fromHint.any { it.code == c.code } }
        if (both.size == 1) return CarrierGuess(both[0].code, true)
        if (candidates.size == 1) return CarrierGuess(candidates[0].code, false)
        if (fromHint.size == 1 && candidates.isEmpty() && n.length >= 8) return CarrierGuess(fromHint[0].code, false)
        return CarrierGuess(Carriers.UNKNOWN, false)
    }

    private val keywordRegex = Regex(
        "(?i)(?:sendungsnummer|sendungsnr\\.?|paketnummer|trackingnummer|tracking[- ]?(?:number|no\\.?|id|code|nummer)|sendungs-?id|paket-?id|" +
            "tracking|waybill|shipment (?:number|no\\.?))\\s*[:#]?\\s*([A-Z0-9]{8,30})\\b"
    )
    private val strongInText = Regex("\\b(1Z[0-9A-Z]{16}|JJD\\d{18,}|00340\\d{15}|[A-Z]{2}\\d{9}[A-Z]{2})\\b")

    /** Findet Sendungsnummern in freiem Text (nur bei Schlüsselwort oder eindeutigem Format). */
    fun extractTrackingNumbers(text: String): List<String> {
        val found = linkedSetOf<String>()
        for (m in keywordRegex.findAll(text)) {
            val n = normalize(m.groupValues[1])
            if (n.length >= 8 && n.any { it.isDigit() } && !n.all { it.isLetter() }) found += n
        }
        for (m in strongInText.findAll(text.uppercase())) found += m.groupValues[1]
        return found.toList()
    }
}
