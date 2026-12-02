package de.einkauf.uebersicht.domain

import de.einkauf.uebersicht.data.db.OrderStatus
import de.einkauf.uebersicht.data.db.PaymentKind
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class ParsedItem(
    val name: String,
    val quantity: Int = 1,
    val unitMinor: Long? = null,
    val variant: String? = null,
    val imageUrl: String? = null,
    val url: String? = null,
)

@Serializable
data class ParsedTracking(val number: String, val carrier: String = Carriers.UNKNOWN)

@Serializable
data class ParsedPayment(
    val provider: String,
    val kind: PaymentKind = PaymentKind.INVOICE,
    val amountMinor: Long,
    val currency: String = "EUR",
    val dueDate: Long? = null,
    val paid: Boolean = false,
    val paidDate: Long? = null,
    val reference: String? = null,
)

@Serializable
data class ParsedRefund(
    val amountMinor: Long,
    val currency: String = "EUR",
    val date: Long? = null,
    val received: Boolean = false,
)

/** Ergebnis der Erkennung einer E-Mail / eines Textes / einer Benachrichtigung. */
@Serializable
data class ParsedImport(
    val shop: String? = null,
    val orderNumber: String? = null,
    val orderDate: Long? = null,
    val status: OrderStatus? = null,
    val totalMinor: Long? = null,
    val currency: String? = null,
    val seller: String? = null,
    val url: String? = null,
    val items: List<ParsedItem> = emptyList(),
    val tracking: List<ParsedTracking> = emptyList(),
    val payments: List<ParsedPayment> = emptyList(),
    val refunds: List<ParsedRefund> = emptyList(),
    /** 0..1 – darunter wird der Eintrag als „unsicher“ markiert. */
    val confidence: Float = 1f,
    val warnings: List<String> = emptyList(),
) {
    val isEmpty: Boolean get() = orderNumber == null && tracking.isEmpty() && payments.isEmpty() && refunds.isEmpty()
    fun toJson(): String = codec.encodeToString(this)

    companion object {
        val codec = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        fun fromJson(s: String): ParsedImport = codec.decodeFromString(s)
    }
}

data class RawMessage(
    val from: String = "",
    val subject: String = "",
    val body: String = "",
    val dateMillis: Long? = null,
    val messageId: String = "",
)
