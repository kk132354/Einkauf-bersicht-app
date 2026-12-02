package de.einkauf.uebersicht.domain

import de.einkauf.uebersicht.data.db.OrderStatus
import de.einkauf.uebersicht.data.db.PaymentKind
import java.time.Instant
import java.time.ZoneId

/** Deklarative Vorlage (aus Erweiterungen) für Shops/Zahlungsanbieter. Enthält keinen ausführbaren Code. */
data class ImportTemplate(
    val id: String,
    val shop: String,
    val kind: String = "shop", // shop | payment
    val senderContains: List<String> = emptyList(),
    val orderNumberRegex: String? = null,
    val totalRegex: String? = null,
    val trackingRegex: String? = null,
    val statusRules: List<Pair<String, OrderStatus>> = emptyList(),
    /** Dem Benutzer freigegebene Berechtigungen der Erweiterung (CREATE_ORDERS, CREATE_PARCELS, CREATE_PAYMENTS). */
    val allow: Set<String> = setOf("CREATE_ORDERS", "CREATE_PARCELS", "CREATE_PAYMENTS"),
)

/** Wandelt eine Roh-Nachricht (E-Mail, geteilter Text, Benachrichtigung) in einen Importvorschlag um. */
object ImportParser {
    fun parse(msg: RawMessage, templates: List<ImportTemplate> = emptyList(), carrierExtras: List<CarrierDef> = emptyList()): ParsedImport? {
        val text = msg.subject + "\n" + msg.body
        val sender = msg.from.lowercase()
        val warnings = mutableListOf<String>()
        val template = templates.firstOrNull { t -> t.senderContains.isNotEmpty() && t.senderContains.any { it.lowercase() in sender } }

        // Shop
        val shop = template?.shop ?: TextExtractor.detectShop(text, msg.from)?.value
        val provider = if (template?.kind == "payment") template.shop else TextExtractor.detectProvider(text, msg.from)

        // Bestellnummer
        var orderNumber: String? = null
        var confidence = 1f
        template?.orderNumberRegex?.let { rx ->
            SafeRegex.find(rx, text)?.let { m -> m.groupValues.getOrNull(1)?.ifEmpty { null } ?: m.value }?.let { orderNumber = it }
        }
        if (orderNumber == null) {
            val nums = TextExtractor.orderNumbers(text)
            val distinct = nums.map { it.value }.distinct()
            if (distinct.size == 1) { orderNumber = distinct[0]; confidence = minOf(confidence, nums[0].confidence) }
            else if (distinct.size > 1) {
                orderNumber = nums.maxBy { it.confidence }.value
                confidence = minOf(confidence, 0.6f)
                warnings += "ambiguous_order_number"
            }
        }

        // Summe
        var total: Amount? = null
        template?.totalRegex?.let { rx ->
            SafeRegex.find(rx, text)?.let { m -> m.groupValues.getOrNull(1)?.ifEmpty { null } ?: m.value }
                ?.let { s -> TextExtractor.amountsIn(s).firstOrNull() ?: Money.parse(s)?.let { Amount(it, "EUR") } }
                ?.let { total = it }
        }
        val totals = TextExtractor.totals(text)
        if (total == null && totals.isNotEmpty()) {
            total = totals.first().value
            if (totals.map { it.value }.distinct().size > 1) { confidence = minOf(confidence, 0.7f); warnings += "ambiguous_total" }
        }

        // Datum
        val mailDate = msg.dateMillis?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate() }
        val orderDate = TextExtractor.labeledDate(text, TextExtractor.orderDateLabel) ?: mailDate

        // Status
        var status: OrderStatus? = null
        template?.statusRules?.forEach { (rx, st) -> if (status == null && SafeRegex.contains(rx, text)) status = st }
        if (status == null) status = TextExtractor.status(text)

        // Sendungsnummern
        val trackNums = linkedSetOf<String>()
        template?.trackingRegex?.let { rx -> SafeRegex.findAll(rx, text).forEach { m -> trackNums += CarrierDetector.normalize(m.groupValues.getOrNull(1)?.ifEmpty { null } ?: m.value) } }
        trackNums += CarrierDetector.extractTrackingNumbers(text)
        val tracking = trackNums.map { ParsedTracking(it, CarrierDetector.detect(it, carrierExtras, hint = msg.from + " " + text).code) }

        // Positionen
        val items = TextExtractor.items(text)

        // Zahlungen
        val payments = mutableListOf<ParsedPayment>()
        val refunds = mutableListOf<ParsedRefund>()
        val isRefund = TextExtractor.isRefund(text) && status != OrderStatus.SHIPPED
        if (isRefund) {
            val amt = total
            if (amt != null) refunds += ParsedRefund(amt.minor, amt.currency, TextExtractor.toEpoch(mailDate), TextExtractor.isRefundDone(text))
            else warnings += "refund_without_amount"
        } else if (provider != null && total != null) {
            val due = TextExtractor.labeledDate(text, TextExtractor.dueDateLabel)
            val paid = TextExtractor.isPaid(text)
            payments += ParsedPayment(
                provider = provider,
                kind = if (TextExtractor.isInstallment(text)) PaymentKind.INSTALLMENT else PaymentKind.INVOICE,
                amountMinor = total!!.minor, currency = total!!.currency,
                dueDate = TextExtractor.toEpoch(due),
                paid = paid, paidDate = if (paid) TextExtractor.toEpoch(mailDate) else null,
                reference = orderNumber,
            )
            if (due == null && !paid) { confidence = minOf(confidence, 0.6f); warnings += "payment_without_due_date" }
        }

        // Bei reinen Zahlungsanbietern ist die Nummer eine Referenz, keine Shop-Bestellung
        val isPaymentOnly = provider != null && shop == null
        var parsed = ParsedImport(
            shop = if (isPaymentOnly) null else shop,
            orderNumber = if (isPaymentOnly) null else orderNumber,
            orderDate = if (isPaymentOnly) null else TextExtractor.toEpoch(orderDate),
            status = if (isPaymentOnly || isRefund) null else status,
            totalMinor = if (isPaymentOnly || isRefund) null else total?.minor,
            currency = if (isPaymentOnly || isRefund) null else total?.currency,
            items = if (isPaymentOnly) emptyList() else items,
            tracking = tracking,
            payments = payments,
            refunds = refunds,
            confidence = confidence,
            warnings = warnings,
        )
        // Berechtigungen einer Erweiterungsvorlage durchsetzen
        if (template != null) {
            if ("CREATE_ORDERS" !in template.allow) parsed = parsed.copy(orderNumber = null, orderDate = null, status = null, totalMinor = null, currency = null, items = emptyList(), shop = null)
            if ("CREATE_PARCELS" !in template.allow) parsed = parsed.copy(tracking = emptyList())
            if ("CREATE_PAYMENTS" !in template.allow) parsed = parsed.copy(payments = emptyList(), refunds = emptyList())
        }
        if (parsed.isEmpty) return null
        if (!isPaymentOnly && parsed.orderNumber != null && parsed.shop == null) {
            return parsed.copy(confidence = minOf(parsed.confidence, 0.5f), warnings = parsed.warnings + "unknown_shop")
        }
        return parsed
    }
}
