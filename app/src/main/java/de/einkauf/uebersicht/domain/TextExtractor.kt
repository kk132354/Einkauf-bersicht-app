package de.einkauf.uebersicht.domain

import de.einkauf.uebersicht.data.db.OrderStatus
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

data class Cand<T>(val value: T, val confidence: Float)
data class Amount(val minor: Long, val currency: String)

/** Heuristische Textextraktion für E-Mails, Teilen-Inhalte und OCR-Text (Deutsch/Englisch). */
object TextExtractor {
    private val shopKeywords = listOf(
        "Temu" to listOf("temu"),
        "SHEIN" to listOf("shein", "romwe"),
        "Amazon" to listOf("amazon"),
        "AliExpress" to listOf("aliexpress"),
        "Zalando" to listOf("zalando"),
        "eBay" to listOf("ebay"),
        "Otto" to listOf("otto.de", "otto gmbh"),
    )
    val providerKeywords = listOf("Klarna" to listOf("klarna"))

    fun detectShop(text: String, sender: String = ""): Cand<String>? {
        val s = sender.lowercase()
        for ((shop, keys) in shopKeywords) if (keys.any { it in s }) return Cand(shop, 0.95f)
        val t = text.lowercase()
        val hits = shopKeywords.filter { (_, keys) -> keys.any { k -> Regex("\\b" + Regex.escape(k)).containsMatchIn(t) } }
        return when (hits.size) {
            1 -> Cand(hits[0].first, 0.7f)
            else -> null
        }
    }

    fun detectProvider(text: String, sender: String = ""): String? {
        val all = (sender + "\n" + text).lowercase()
        return providerKeywords.firstOrNull { (_, keys) -> keys.any { it in all } }?.first
    }

    // ---- Bestellnummern ----
    private val temuOrder = Regex("\\bPO-\\d{3}-\\d{10,}\\b")
    private val labeledOrder = Regex(
        "(?i)(?:bestell(?:ung)?s?[- ]?(?:nummer|nr\\.?)|auftrags[- ]?(?:nummer|nr\\.?)|order\\s*(?:number|no\\.?|id|nr\\.?|#)|order|bestellung)\\s*[:#]?\\s*#?\\s*([A-Z0-9][A-Z0-9\\-_/]{4,30})"
    )

    fun orderNumbers(text: String): List<Cand<String>> {
        val out = linkedMapOf<String, Float>()
        for (m in temuOrder.findAll(text)) out[m.value] = 0.95f
        for (m in labeledOrder.findAll(text)) {
            val v = m.groupValues[1].trimEnd('-', '_', '/')
            if (v.any { it.isDigit() } && v.length >= 5) out.putIfAbsent(v, 0.85f)
        }
        return out.map { Cand(it.key, it.value) }
    }

    // ---- Beträge ----
    private const val CUR = "€|EUR|USD|US\\$|\\$|£|GBP|CHF|PLN|SEK|DKK|CZK"
    private val amountRegex = Regex("(?:($CUR)\\s*)?(?<![\\d.,])(\\d{1,3}(?:[.,]\\d{3})+[.,]\\d{2}|\\d+[.,]\\d{2})(?![\\d])(?:\\s*($CUR))?", RegexOption.IGNORE_CASE)
    private val totalLabel = Regex(
        "(?i)(gesamt(?:summe|betrag|preis)?|gesamtsumme|bestellsumme|summe|total|order total|grand total|zu zahlen|zahlbetrag|rechnungsbetrag|endbetrag|amount due|amount|betrag|offener betrag|payable)"
    )

    fun currencyFromToken(tok: String?): String? = when (tok?.uppercase()) {
        "€", "EUR" -> "EUR"
        "$", "US$", "USD" -> "USD"
        "£", "GBP" -> "GBP"
        null, "" -> null
        else -> tok.uppercase()
    }

    fun amountsIn(line: String): List<Amount> = amountRegex.findAll(line).mapNotNull { m ->
        val cur = currencyFromToken(m.groupValues[1].ifEmpty { m.groupValues[3] }) ?: "EUR"
        Money.parse(m.groupValues[2], cur)?.let { Amount(it, cur) }
    }.toList()

    /** Beträge hinter Gesamt-/Summen-Schlüsselwörtern; die letzte Fundstelle zuerst (meist der Endbetrag). */
    fun totals(text: String): List<Cand<Amount>> {
        val lines = text.lines()
        val out = mutableListOf<Cand<Amount>>()
        for ((i, line) in lines.withIndex()) {
            val label = totalLabel.find(line) ?: continue
            val after = line.substring(label.range.last + 1)
            val amounts = amountsIn(after).ifEmpty { lines.getOrNull(i + 1)?.let { amountsIn(it) }.orEmpty() }
            amounts.firstOrNull()?.let {
                val strong = label.value.lowercase().let { l -> "gesamt" in l || "total" in l || "zu zahlen" in l || "rechnungs" in l || "amount due" in l }
                out += Cand(it, if (strong) 0.9f else 0.7f)
            }
        }
        return out.reversed()
    }

    // ---- Datum ----
    private val months = mapOf(
        "jan" to 1, "feb" to 2, "mär" to 3, "mar" to 3, "mae" to 3, "apr" to 4, "mai" to 5, "may" to 5, "jun" to 6,
        "jul" to 7, "aug" to 8, "sep" to 9, "okt" to 10, "oct" to 10, "nov" to 11, "dez" to 12, "dec" to 12,
    )
    private val dateRegexes: List<Regex> = listOf(
        Regex("\\b(\\d{1,2})\\.(\\d{1,2})\\.(\\d{4})\\b"),
        Regex("\\b(\\d{4})-(\\d{2})-(\\d{2})\\b"),
        Regex("\\b(\\d{1,2})/(\\d{1,2})/(\\d{4})\\b"),
        Regex("(?i)\\b(\\d{1,2})\\.?\\s+(januar|februar|märz|maerz|april|mai|juni|juli|august|september|oktober|november|dezember|january|february|march|may|june|july|october|december|jan|feb|mär|mar|apr|jun|jul|aug|sept?|okt|oct|nov|dez|dec)[a-z]*\\.?,?\\s+(\\d{4})\\b"),
    )

    fun parseDates(text: String): List<LocalDate> {
        val out = mutableListOf<LocalDate>()
        runCatching { dateRegexes[0].findAll(text).forEach { m -> out += LocalDate.of(m.groupValues[3].toInt(), m.groupValues[2].toInt(), m.groupValues[1].toInt()) } }
        runCatching { dateRegexes[1].findAll(text).forEach { m -> out += LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt()) } }
        dateRegexes[2].findAll(text).forEach { m ->
            val a = m.groupValues[1].toInt(); val b = m.groupValues[2].toInt(); val y = m.groupValues[3].toInt()
            // dd/MM/yyyy, außer der zweite Wert ist > 12 (dann MM/dd/yyyy)
            runCatching { out += if (b > 12) LocalDate.of(y, a, b) else LocalDate.of(y, b, a) }
        }
        dateRegexes[3].findAll(text).forEach { m ->
            val mon = months[m.groupValues[2].lowercase().take(3).replace("ä", "ä")]
            if (mon != null) runCatching { out += LocalDate.of(m.groupValues[3].toInt(), mon, m.groupValues[1].toInt()) }
        }
        return out
    }

    /** Erstes Datum hinter einem Label (innerhalb der gleichen oder nächsten Zeile). */
    fun labeledDate(text: String, label: Regex): LocalDate? {
        val lines = text.lines()
        for ((i, line) in lines.withIndex()) {
            val m = label.find(line) ?: continue
            val rest = line.substring(m.range.last + 1)
            parseDates(rest).firstOrNull()?.let { return it }
            lines.getOrNull(i + 1)?.let { parseDates(it).firstOrNull() }?.let { return it }
        }
        return null
    }

    val orderDateLabel = Regex("(?i)(bestelldatum|bestellt am|bestellung vom|bestelldatum:|order date|ordered on|date of order|placed on)")
    val dueDateLabel = Regex("(?i)(fällig(?:keit(?:sdatum)?)?(?: am| bis)?|zahlbar bis|zahlungsziel|zahlungsfrist|spätestens am|due date|due on|payable by|pay by|payment due|due)")
    val paidDateLabel = Regex("(?i)(bezahlt am|zahlung erhalten am|zahlungseingang|paid on|payment received on)")

    fun toEpoch(d: LocalDate?): Long? = d?.toEpochDay()

    // ---- Status ----
    private val statusRules: List<Pair<OrderStatus, Regex>> = listOf(
        OrderStatus.CANCELLED to Regex("(?i)storniert|stornierung|cancell?ed|cancell?ation"),
        OrderStatus.DELIVERED to Regex("(?i)zugestellt|wurde geliefert|ist angekommen|delivered|has been delivered|paket erhalten"),
        OrderStatus.SHIPPED to Regex("(?i)versandt|verschickt|ist unterwegs|auf dem weg|versandbestätigung|shipped|dispatched|on its way|out for delivery|shipping confirmation"),
        OrderStatus.CONFIRMED to Regex("(?i)bestellbestätigung|vielen dank für (?:deine|ihre|ihren) (?:bestellung|einkauf)|danke für (?:deine|ihre) bestellung|order confirmation|thank you for your order|order received|bestelleingang|wir haben (?:deine|ihre) bestellung erhalten"),
    )

    fun status(text: String): OrderStatus? = statusRules.firstOrNull { it.second.containsMatchIn(text) }?.first

    // ---- Rückerstattung ----
    private val refundWord = Regex("(?i)rückerstattung|erstattung|gutschrift|refund|credit note")
    private val refundDone = Regex("(?i)wurde (?:bereits )?erstattet|wurde (?:bereits )?überwiesen|wurde gutgeschrieben|has been refunded|was refunded|refund (?:has been )?(?:issued|processed|sent)|erstattet")

    fun isRefund(text: String) = refundWord.containsMatchIn(text)
    fun isRefundDone(text: String) = refundDone.containsMatchIn(text)

    // ---- Zahlung (Klarna & Co.) ----
    private val paidWord = Regex("(?i)zahlung (?:ist )?eingegangen|vielen dank für (?:deine|ihre) zahlung|wurde bezahlt|ist bezahlt|payment (?:has been )?received|thank you for (?:your )?payment|has been paid|paid in full")
    private val reminderWord = Regex("(?i)zahlungserinnerung|mahnung|payment reminder|overdue|überfällig")
    private val installmentWord = Regex("(?i)raten(?:zahlung|kauf)?|teilzahlung|installment|pay in \\d|in \\d+ (?:raten|installments)")
    fun isPaid(text: String) = paidWord.containsMatchIn(text)
    fun isInstallment(text: String) = installmentWord.containsMatchIn(text)
    fun isReminder(text: String) = reminderWord.containsMatchIn(text)

    // ---- Positionen ----
    private val itemQtyFirst = Regex("^\\s*(\\d{1,3})\\s*[x×]\\s+(.{3,80}?)\\s+(?:($CUR)\\s*)?(\\d+[.,]\\d{2})\\s*(?:($CUR))?\\s*$", RegexOption.IGNORE_CASE)
    private val itemQtyLast = Regex("^\\s*(.{3,80}?)\\s+[x×]\\s*(\\d{1,3})\\s+(?:($CUR)\\s*)?(\\d+[.,]\\d{2})\\s*(?:($CUR))?\\s*$", RegexOption.IGNORE_CASE)

    fun items(text: String): List<ParsedItem> = text.lines().mapNotNull { line ->
        itemQtyFirst.find(line)?.let { m ->
            val cur = currencyFromToken(m.groupValues[3].ifEmpty { m.groupValues[5] }) ?: "EUR"
            ParsedItem(m.groupValues[2].trim(), m.groupValues[1].toInt(), Money.parse(m.groupValues[4], cur))
        } ?: itemQtyLast.find(line)?.let { m ->
            val cur = currencyFromToken(m.groupValues[3].ifEmpty { m.groupValues[5] }) ?: "EUR"
            ParsedItem(m.groupValues[1].trim(), m.groupValues[2].toInt(), Money.parse(m.groupValues[4], cur))
        }
    }

    fun formatDate(epochDay: Long?, locale: Locale = Locale.getDefault()): String =
        epochDay?.let { LocalDate.ofEpochDay(it).format(DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM).withLocale(locale)) } ?: "–"
}
