package de.einkauf.uebersicht.domain

import de.einkauf.uebersicht.data.db.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

enum class OrderSort { DATE_DESC, DATE_ASC, TOTAL_DESC, TOTAL_ASC, SHOP, NUMBER }

/** Filter, Sortierung und Ansicht – serialisierbar, damit sie als „gespeicherte Ansicht“ abgelegt werden können. */
@Serializable
data class OrderQuery(
    val text: String = "",
    val shops: Set<String> = emptySet(),
    val statuses: Set<OrderStatus> = emptySet(),
    val payment: Set<PaymentState> = emptySet(),
    val delivery: Set<DeliveryState> = emptySet(),
    val favoritesOnly: Boolean = false,
    val showArchived: Boolean = false,
    val tagIds: Set<Long> = emptySet(),
    val collectionId: Long? = null,
    val category: String? = null,
    val fromDay: Long? = null,
    val toDay: Long? = null,
    val minMinor: Long? = null,
    val maxMinor: Long? = null,
    val sort: OrderSort = OrderSort.DATE_DESC,
    val grid: Boolean = false,
) {
    fun toJson(): String = codec.encodeToString(this)
    val activeFilterCount: Int get() = listOf(shops.isNotEmpty(), statuses.isNotEmpty(), payment.isNotEmpty(), delivery.isNotEmpty(), favoritesOnly, showArchived, tagIds.isNotEmpty(), collectionId != null, category != null, fromDay != null || toDay != null, minMinor != null || maxMinor != null).count { it }

    companion object {
        val codec = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        fun fromJson(s: String): OrderQuery = runCatching { codec.decodeFromString<OrderQuery>(s) }.getOrDefault(OrderQuery())
    }
}

object OrderFilter {
    /**
     * @param textMatchIds Bestell-IDs, die die Volltextsuche (Produktname, Sendungsnummer, Dokumenteninhalt …) in der Datenbank gefunden hat.
     * @param labelOf lokalisierte Status-Texte einer Bestellung (damit z. B. „bezahlt“/„paid“ durchsuchbar ist).
     */
    fun apply(
        orders: List<OrderEntity>, q: OrderQuery, textMatchIds: Set<Long>,
        orderTags: List<OrderTagEntity>, collectionOrders: List<CollectionOrderEntity>,
        labelOf: (OrderEntity) -> String = { "" },
    ): List<OrderEntity> {
        val text = q.text.trim()
        val textMinor = if (text.isNotEmpty() && text.any { it.isDigit() } && text.all { it.isDigit() || it in ".,€ " }) Money.parse(text) else null
        val textDays = if (text.isNotEmpty()) TextExtractor.parseDates(text).map { it.toEpochDay() }.toSet() else emptySet()
        val tagsByOrder = orderTags.groupBy({ it.orderId }, { it.tagId })
        val inCollection = q.collectionId?.let { id -> collectionOrders.filter { it.collectionId == id }.map { it.orderId }.toSet() }
        val filtered = orders.filter { o ->
            if (o.deletedAt != null) return@filter false
            if (o.archived != q.showArchived) return@filter false
            if (q.favoritesOnly && !o.favorite) return@filter false
            if (q.shops.isNotEmpty() && o.shop !in q.shops) return@filter false
            if (q.statuses.isNotEmpty() && o.status !in q.statuses) return@filter false
            if (q.payment.isNotEmpty() && o.paymentState !in q.payment) return@filter false
            if (q.delivery.isNotEmpty() && o.deliveryState !in q.delivery) return@filter false
            if (q.category != null && o.category != q.category) return@filter false
            if (q.tagIds.isNotEmpty() && tagsByOrder[o.id].orEmpty().none { it in q.tagIds }) return@filter false
            if (inCollection != null && o.id !in inCollection) return@filter false
            if (q.fromDay != null && (o.orderDate ?: Long.MIN_VALUE) < q.fromDay) return@filter false
            if (q.toDay != null && (o.orderDate ?: Long.MAX_VALUE) > q.toDay) return@filter false
            if (q.minMinor != null && (o.totalMinor ?: Long.MIN_VALUE) < q.minMinor) return@filter false
            if (q.maxMinor != null && (o.totalMinor ?: Long.MAX_VALUE) > q.maxMinor) return@filter false
            if (text.isNotEmpty()) {
                val hit = o.id in textMatchIds || (textMinor != null && o.totalMinor == textMinor) || (o.orderDate != null && o.orderDate in textDays) ||
                    labelOf(o).contains(text, ignoreCase = true)
                if (!hit) return@filter false
            }
            true
        }
        return when (q.sort) {
            OrderSort.DATE_DESC -> filtered.sortedWith(compareByDescending<OrderEntity> { it.orderDate ?: Long.MIN_VALUE }.thenByDescending { it.id })
            OrderSort.DATE_ASC -> filtered.sortedWith(compareBy<OrderEntity> { it.orderDate ?: Long.MAX_VALUE }.thenBy { it.id })
            OrderSort.TOTAL_DESC -> filtered.sortedByDescending { it.totalEurMinor ?: it.totalMinor ?: Long.MIN_VALUE }
            OrderSort.TOTAL_ASC -> filtered.sortedBy { it.totalEurMinor ?: it.totalMinor ?: Long.MAX_VALUE }
            OrderSort.SHOP -> filtered.sortedWith(compareBy<OrderEntity, String>(String.CASE_INSENSITIVE_ORDER) { it.shop }.thenByDescending { it.orderDate ?: 0 })
            OrderSort.NUMBER -> filtered.sortedBy { it.orderNumber.lowercase() }
        }
    }
}
