package de.einkauf.uebersicht.domain

import de.einkauf.uebersicht.data.db.*
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.sqrt

object ReturnDeadline {
    const val DEFAULT_DAYS = 14

    /** Frist = Zustelldatum (sonst Bestelldatum) + [days] Tage. Gibt epochDay oder null zurück. */
    fun compute(orderDate: Long?, deliveredDate: Long?, days: Int): Long? {
        val base = deliveredDate ?: orderDate ?: return null
        return base + days
    }

    /** Frist für eine Bestellung anhand ihrer Pakete (Zustellung) bzw. des Bestelldatums. */
    fun forOrder(order: OrderEntity, parcels: List<ParcelEntity>, days: Int): Long? {
        val delivered = parcels.filter { it.deletedAt == null && it.orderId == order.id }.mapNotNull { it.deliveredAt }.maxOrNull()?.let {
            java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toEpochDay()
        }
        return compute(order.orderDate, delivered, days)
    }

    /** Verbleibende Tage (negativ = abgelaufen). */
    fun daysLeft(deadline: Long, today: LocalDate): Long = deadline - today.toEpochDay()
}

/** Leitet Zahlungs-/Lieferstatus einer Bestellung aus ihren Zahlungen/Paketen ab. */
object StateDerivation {
    fun paymentState(payments: List<PaymentEntity>, refunds: List<RefundEntity>, current: PaymentState): PaymentState {
        val active = payments.filter { it.deletedAt == null && it.status != PaymentStatus.CANCELLED }
        if (active.isEmpty()) return current
        val paid = active.count { it.status == PaymentStatus.PAID }
        val received = refunds.filter { it.deletedAt == null && it.status == RefundStatus.RECEIVED }.sumOf { it.amountMinor }
        val paidSum = active.filter { it.status == PaymentStatus.PAID }.sumOf { it.amountMinor }
        return when {
            paid == active.size && received > 0 && received >= paidSum -> PaymentState.REFUNDED
            paid == active.size -> PaymentState.PAID
            paid == 0 -> PaymentState.OPEN
            else -> PaymentState.PARTIAL
        }
    }

    fun deliveryState(parcels: List<ParcelEntity>): DeliveryState {
        val active = parcels.filter { it.deletedAt == null }
        if (active.isEmpty()) return DeliveryState.NONE
        val delivered = active.count { it.status == ParcelStatus.DELIVERED }
        return when {
            delivered == active.size -> DeliveryState.DELIVERED
            delivered > 0 -> DeliveryState.PARTIAL
            else -> DeliveryState.IN_TRANSIT
        }
    }
}

data class FinanceSummary(
    val totalPurchaseEur: Long = 0,
    val paidEur: Long = 0,
    val openEur: Long = 0,
    val overdueEur: Long = 0,
    val refundedEur: Long = 0,
    val expectedRefundsEur: Long = 0,
    /** bezahlt − erhaltene Rückerstattungen. Offene Posten zählen nie mit. */
    val actualSpendEur: Long = 0,
    val perShop: Map<String, Long> = emptyMap(),
    val perMonth: Map<YearMonth, Long> = emptyMap(),
    val perYear: Map<Int, Long> = emptyMap(),
    /** Währungen, für die kein Euro-Gegenwert vorlag (Beträge fehlen dann in der Summe). */
    val unconvertedCurrencies: Set<String> = emptySet(),
)

object FinanceCalculator {
    private fun eurOf(minor: Long, currency: String, eurMinor: Long?, missing: MutableSet<String>): Long? =
        when {
            currency.equals("EUR", true) -> minor
            eurMinor != null -> eurMinor
            else -> { missing += currency.uppercase(); null }
        }

    fun summarize(
        orders: List<OrderEntity>,
        payments: List<PaymentEntity>,
        refunds: List<RefundEntity>,
        today: LocalDate,
    ): FinanceSummary {
        val missing = mutableSetOf<String>()
        val shopByOrder = orders.associate { it.id to it.shop }
        var purchase = 0L
        for (o in orders) {
            if (o.deletedAt != null || o.status == OrderStatus.CANCELLED) continue
            val t = o.totalMinor ?: continue
            purchase += eurOf(t, o.currency, o.totalEurMinor, missing) ?: 0
        }
        var paid = 0L; var open = 0L; var overdue = 0L; var refunded = 0L; var expected = 0L
        val perShop = mutableMapOf<String, Long>()
        val perMonth = mutableMapOf<YearMonth, Long>()
        val perYear = mutableMapOf<Int, Long>()
        fun bucket(shop: String, date: Long?, amount: Long) {
            perShop.merge(shop, amount, Long::plus)
            if (date != null) {
                val d = LocalDate.ofEpochDay(date)
                perMonth.merge(YearMonth.from(d), amount, Long::plus)
                perYear.merge(d.year, amount, Long::plus)
            }
        }
        for (p in payments) {
            if (p.deletedAt != null || p.status == PaymentStatus.CANCELLED) continue
            val eur = eurOf(p.amountMinor, p.currency, p.eurMinor, missing) ?: continue
            val shop = p.orderId?.let { shopByOrder[it] } ?: p.provider
            when (p.status) {
                PaymentStatus.PAID -> { paid += eur; bucket(shop, p.paidDate ?: p.dueDate, eur) }
                PaymentStatus.OPEN -> { open += eur; if (p.dueDate != null && p.dueDate < today.toEpochDay()) overdue += eur }
                else -> {}
            }
        }
        for (r in refunds) {
            if (r.deletedAt != null) continue
            val eur = eurOf(r.amountMinor, r.currency, r.eurMinor, missing) ?: continue
            val shop = r.orderId?.let { shopByOrder[it] } ?: "?"
            when (r.status) {
                RefundStatus.RECEIVED -> { refunded += eur; bucket(shop, r.date, -eur) }
                RefundStatus.EXPECTED -> expected += eur
            }
        }
        return FinanceSummary(purchase, paid, open, overdue, refunded, expected, paid - refunded, perShop, perMonth, perYear, missing)
    }
}

/** Erkennt fehlende bzw. verspätete Rückerstattungen. */
object RefundMonitor {
    data class Alert(val returnId: Long, val orderId: Long, val expectedMinor: Long, val receivedMinor: Long, val daysWaiting: Long)

    /**
     * Eine Retoure gilt als „Rückerstattung fehlt“, wenn sie versandt/vom Shop erhalten wurde, [graceDays]
     * Tage vergangen sind und die erhaltenen Rückerstattungen den erwarteten Betrag nicht erreichen.
     */
    fun missing(returns: List<ReturnEntity>, refunds: List<RefundEntity>, today: LocalDate, graceDays: Int = 14): List<Alert> =
        returns.mapNotNull { r ->
            if (r.deletedAt != null) return@mapNotNull null
            if (r.status != ReturnStatus.SHIPPED && r.status != ReturnStatus.RECEIVED_BY_SHOP) return@mapNotNull null
            val expected = r.expectedRefundMinor ?: return@mapNotNull null
            val since = r.shippedAt ?: r.requestedAt ?: return@mapNotNull null
            val waiting = today.toEpochDay() - since
            val received = refunds.filter { it.deletedAt == null && it.returnId == r.id && it.status == RefundStatus.RECEIVED }.sumOf { it.amountMinor }
            if (waiting >= graceDays && received < expected) Alert(r.id, r.orderId, expected, received, waiting) else null
        }
}

object UnusualOrderDetector {
    /** Ungewöhnlich: Summe > Mittelwert + 3σ aller bisherigen Bestellungen desselben Shops (ab 5 Vergleichsbestellungen) oder über [threshold]. */
    fun isUnusual(order: OrderEntity, others: List<OrderEntity>, threshold: Long? = null): Boolean {
        val total = order.totalMinor ?: return false
        if (threshold != null && total > threshold) return true
        val sample = others.filter { it.id != order.id && it.deletedAt == null && it.currency == order.currency && it.totalMinor != null }.map { it.totalMinor!!.toDouble() }
        if (sample.size < 5) return false
        val mean = sample.average()
        val sd = sqrt(sample.sumOf { (it - mean) * (it - mean) } / sample.size)
        return total > mean + 3 * sd && total > mean * 1.5
    }
}

object DuplicateDetector {
    enum class Match { EXACT, POSSIBLE }
    data class Dup(val a: OrderEntity, val b: OrderEntity, val match: Match)

    fun normalizeNumber(s: String) = s.trim().uppercase().replace(Regex("[\\s\\-_/]"), "")

    /** EXACT: gleicher Shop + gleiche Bestellnummer + gleiches Konto. POSSIBLE: gleicher Shop, gleiche Summe, Datum ±1 Tag. */
    fun find(orders: List<OrderEntity>, dismissed: Set<kotlin.Pair<Long, Long>> = emptySet()): List<Dup> {
        val active = orders.filter { it.deletedAt == null }
        val out = mutableListOf<Dup>()
        for (i in active.indices) for (j in i + 1 until active.size) {
            val a = active[i]; val b = active[j]
            if (!a.shop.equals(b.shop, true)) continue
            val key = minOf(a.id, b.id) to maxOf(a.id, b.id)
            if (key in dismissed) continue
            val sameNumber = normalizeNumber(a.orderNumber) == normalizeNumber(b.orderNumber) && a.orderNumber.isNotBlank()
            if (sameNumber && a.accountId == b.accountId) { out += Dup(a, b, Match.EXACT); continue }
            if (sameNumber) { out += Dup(a, b, Match.POSSIBLE); continue }
            val sameTotal = a.totalMinor != null && a.totalMinor == b.totalMinor && a.currency == b.currency
            val closeDate = a.orderDate != null && b.orderDate != null && kotlin.math.abs(a.orderDate - b.orderDate) <= 1
            if (sameTotal && closeDate && a.accountId == b.accountId) out += Dup(a, b, Match.POSSIBLE)
        }
        return out
    }
}
