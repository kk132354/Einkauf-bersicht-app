package de.einkauf.uebersicht.domain

import de.einkauf.uebersicht.data.db.*

data class FieldCandidate(val key: String, val value: String, val confidence: Float)

data class Analysis(
    val type: DocumentType,
    val shop: String?,
    val fields: List<FieldCandidate>,
    /** Gesamtbewertung: true, wenn Werte unsicher/mehrdeutig sind und bestätigt werden müssen. */
    val uncertain: Boolean,
)

object DocumentAnalyzer {
    const val UNCERTAIN_BELOW = 0.75f

    private val typeRules = listOf(
        DocumentType.RETURN_RECEIPT to Regex("(?i)retoure|rücksende|return (?:label|receipt|authori[sz]ation)|rma\\b"),
        DocumentType.SHIPPING_CONFIRMATION to Regex("(?i)versandbestätigung|versandbenachrichtigung|shipping confirmation|dispatch (?:note|confirmation)|lieferschein|packing slip"),
        DocumentType.ORDER_CONFIRMATION to Regex("(?i)bestellbestätigung|auftragsbestätigung|order confirmation"),
        DocumentType.PAYMENT_PROOF to Regex("(?i)zahlungsbeleg|zahlungsbestätigung|zahlungsnachweis|payment (?:confirmation|receipt|proof)|quittung"),
        DocumentType.INVOICE to Regex("(?i)rechnung|invoice|faktura"),
    )

    fun detectType(text: String): DocumentType = typeRules.firstOrNull { it.second.containsMatchIn(text) }?.first ?: DocumentType.OTHER

    /** [ocrConfidence]: mittlere Zeichen-/Zeilen-Erkennungssicherheit der OCR (0..1) oder null, wenn der Text nicht per OCR entstand. */
    fun analyze(text: String, ocrConfidence: Float? = null): Analysis {
        val fields = mutableListOf<FieldCandidate>()
        var uncertain = ocrConfidence != null && ocrConfidence < UNCERTAIN_BELOW
        val factor = ocrConfidence?.let { it.coerceIn(0.5f, 1f) } ?: 1f
        val shop = TextExtractor.detectShop(text)
        shop?.let { fields += FieldCandidate("shop", it.value, it.confidence * factor) }

        val orders = TextExtractor.orderNumbers(text)
        val distinctOrders = orders.map { it.value }.distinct()
        orders.distinctBy { it.value }.forEach { fields += FieldCandidate("orderNumber", it.value, it.confidence * factor * (if (distinctOrders.size > 1) 0.7f else 1f)) }

        val totals = TextExtractor.totals(text)
        val distinctTotals = totals.map { it.value }.distinct()
        totals.distinctBy { it.value }.take(3).forEach {
            fields += FieldCandidate("total", "${it.value.minor} ${it.value.currency}", it.confidence * factor * (if (distinctTotals.size > 1) 0.75f else 1f))
        }
        TextExtractor.labeledDate(text, TextExtractor.dueDateLabel)?.let { fields += FieldCandidate("dueDate", it.toEpochDay().toString(), 0.8f * factor) }
        val date = TextExtractor.labeledDate(text, TextExtractor.orderDateLabel) ?: TextExtractor.parseDates(text).firstOrNull()
        date?.let { fields += FieldCandidate("date", it.toEpochDay().toString(), if (TextExtractor.labeledDate(text, TextExtractor.orderDateLabel) != null) 0.85f * factor else 0.5f * factor) }
        CarrierDetector.extractTrackingNumbers(text).forEach { fields += FieldCandidate("trackingNumber", it, 0.85f * factor) }

        if (distinctOrders.size > 1 || distinctTotals.size > 1) uncertain = true
        if (fields.any { (it.key == "orderNumber" || it.key == "total") && it.confidence < UNCERTAIN_BELOW }) uncertain = true
        return Analysis(detectType(text), shop?.value, fields, uncertain)
    }
}

data class DocMatch(val orderId: Long?, val status: AssignStatus, val reason: String? = null)

object DocumentMatcher {
    /** Ordnet ein Dokument anhand von Bestell-/Sendungsnummer einer Bestellung zu. Nur eindeutige, sichere Treffer sind AUTO. */
    fun match(analysis: Analysis, orders: List<OrderEntity>, parcels: List<ParcelEntity>): DocMatch {
        val candidates = linkedMapOf<Long, Float>()
        val nums = analysis.fields.filter { it.key == "orderNumber" }
        for (f in nums) {
            val n = DuplicateDetector.normalizeNumber(f.value)
            val hits = orders.filter { it.deletedAt == null && DuplicateDetector.normalizeNumber(it.orderNumber) == n && (analysis.shop == null || it.shop.equals(analysis.shop, true)) }
            hits.forEach { candidates.merge(it.id, f.confidence, ::maxOf) }
        }
        for (f in analysis.fields.filter { it.key == "trackingNumber" }) {
            parcels.filter { it.deletedAt == null && it.orderId != null && it.trackingNumber == CarrierDetector.normalize(f.value) }
                .forEach { candidates.merge(it.orderId!!, f.confidence, ::maxOf) }
        }
        if (candidates.isEmpty()) return DocMatch(null, AssignStatus.UNASSIGNED)
        if (candidates.size > 1) return DocMatch(candidates.maxBy { it.value }.key, AssignStatus.SUGGESTED, "ambiguous")
        val (id, conf) = candidates.entries.first()
        return if (conf >= DocumentAnalyzer.UNCERTAIN_BELOW && !analysis.uncertain) DocMatch(id, AssignStatus.AUTO) else DocMatch(id, AssignStatus.SUGGESTED, "low_confidence")
    }
}
