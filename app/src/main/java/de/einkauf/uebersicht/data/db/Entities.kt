package de.einkauf.uebersicht.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

/** Datumsfelder ohne Uhrzeit werden als epochDay (LocalDate.toEpochDay) gespeichert, Zeitstempel als epoch millis. */

enum class OrderStatus { UNKNOWN, ORDERED, CONFIRMED, SHIPPED, DELIVERED, CANCELLED, RETURNED }
enum class PaymentState { UNKNOWN, OPEN, PARTIAL, PAID, REFUNDED }
enum class DeliveryState { NONE, IN_TRANSIT, PARTIAL, DELIVERED }
enum class ItemStatus { ORDERED, SHIPPED, DELIVERED, RETURNED, CANCELLED }
enum class ParcelStatus { UNKNOWN, INFO_RECEIVED, IN_TRANSIT, OUT_FOR_DELIVERY, DELIVERED, EXCEPTION, RETURNED }
enum class PaymentKind { INVOICE, INSTALLMENT, DIRECT, OTHER }
enum class PaymentStatus { OPEN, PAID, CANCELLED }
enum class RefundStatus { EXPECTED, RECEIVED }
enum class ReturnStatus { PLANNED, REQUESTED, SHIPPED, RECEIVED_BY_SHOP, REFUNDED, REJECTED, CANCELLED }
enum class DocumentType { INVOICE, ORDER_CONFIRMATION, SHIPPING_CONFIRMATION, RETURN_RECEIPT, PAYMENT_PROOF, OTHER }
enum class OcrStatus { NONE, DONE, UNCERTAIN, CONFIRMED, FAILED }
enum class AssignStatus { UNASSIGNED, AUTO, SUGGESTED, MANUAL }
enum class CandidateStatus { NEW, IMPORTED, IGNORED, FAILED }

@Serializable
@Entity(tableName = "accounts")
data class AccountEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val shop: String,
    val name: String,
    val email: String? = null,
    val active: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
)

@Serializable
@Entity(tableName = "orders", indices = [Index("shop", "accountId", "orderNumber"), Index("deletedAt")])
data class OrderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val shop: String,
    val accountId: Long? = null,
    val orderNumber: String,
    val orderDate: Long? = null,
    val status: OrderStatus = OrderStatus.UNKNOWN,
    val totalMinor: Long? = null,
    val currency: String = "EUR",
    val paymentState: PaymentState = PaymentState.UNKNOWN,
    val deliveryState: DeliveryState = DeliveryState.NONE,
    val seller: String? = null,
    val url: String? = null,
    val category: String? = null,
    val notes: String = "",
    val favorite: Boolean = false,
    val archived: Boolean = false,
    val totalEurMinor: Long? = null,
    val fxRate: Double? = null,
    val fxDate: Long? = null,
    val source: String = "manual",
    val integrationId: String? = null,
    val importedAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val lastSyncedAt: Long? = null,
    val needsReview: Boolean = false,
    val deletedAt: Long? = null,
)

@Serializable
@Entity(tableName = "products", indices = [Index("shop", "name")])
data class ProductEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val variant: String? = null,
    val shop: String = "",
    val seller: String? = null,
    val imageUri: String? = null,
    val url: String? = null,
    val notes: String = "",
    val createdAt: Long = System.currentTimeMillis(),
)

@Serializable
@Entity(tableName = "order_items", indices = [Index("orderId"), Index("productId")])
data class OrderItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val orderId: Long,
    val productId: Long,
    val quantity: Int = 1,
    val unitMinor: Long? = null,
    val currency: String = "EUR",
    val status: ItemStatus = ItemStatus.ORDERED,
)

@Serializable
@Entity(tableName = "parcels", indices = [Index("orderId"), Index("trackingNumber")])
data class ParcelEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val orderId: Long? = null,
    val carrier: String = "UNKNOWN",
    val trackingNumber: String,
    val status: ParcelStatus = ParcelStatus.UNKNOWN,
    val statusSource: String = "manual",
    val estimatedDelivery: Long? = null,
    val deliveredAt: Long? = null,
    val lastEventAt: Long? = null,
    val lastCheckedAt: Long? = null,
    val label: String? = null,
    val delayNotified: Boolean = false,
    val source: String = "manual",
    val createdAt: Long = System.currentTimeMillis(),
    val deletedAt: Long? = null,
)

@Serializable
@Entity(tableName = "parcel_events", indices = [Index("parcelId", "time", "description", unique = true)])
data class ParcelEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val parcelId: Long,
    val time: Long,
    val location: String? = null,
    val description: String,
    val status: ParcelStatus = ParcelStatus.UNKNOWN,
    val source: String = "",
)

@Serializable
@Entity(tableName = "payments", indices = [Index("orderId"), Index("planId")])
data class PaymentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val orderId: Long? = null,
    val provider: String = "Klarna",
    val kind: PaymentKind = PaymentKind.INVOICE,
    val amountMinor: Long,
    val currency: String = "EUR",
    val dueDate: Long? = null,
    val paidDate: Long? = null,
    val status: PaymentStatus = PaymentStatus.OPEN,
    val planId: String? = null,
    val installmentNo: Int? = null,
    val installmentCount: Int? = null,
    val reference: String? = null,
    val notes: String = "",
    val eurMinor: Long? = null,
    val fxRate: Double? = null,
    val fxDate: Long? = null,
    val source: String = "manual",
    val createdAt: Long = System.currentTimeMillis(),
    val deletedAt: Long? = null,
)

@Serializable
@Entity(tableName = "refunds", indices = [Index("orderId"), Index("returnId")])
data class RefundEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val orderId: Long? = null,
    val returnId: Long? = null,
    val paymentId: Long? = null,
    val amountMinor: Long,
    val currency: String = "EUR",
    val date: Long? = null,
    val status: RefundStatus = RefundStatus.EXPECTED,
    val notes: String = "",
    val eurMinor: Long? = null,
    val fxRate: Double? = null,
    val fxDate: Long? = null,
    val source: String = "manual",
    val createdAt: Long = System.currentTimeMillis(),
    val deletedAt: Long? = null,
)

@Serializable
@Entity(tableName = "returns", indices = [Index("orderId")])
data class ReturnEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val orderId: Long,
    val itemId: Long? = null,
    val reason: String = "",
    val status: ReturnStatus = ReturnStatus.PLANNED,
    val deadline: Long? = null,
    val requestedAt: Long? = null,
    val shippedAt: Long? = null,
    val expectedRefundMinor: Long? = null,
    val currency: String = "EUR",
    val trackingNumber: String? = null,
    val notes: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val deletedAt: Long? = null,
)

@Serializable
@Entity(tableName = "documents", indices = [Index("orderId"), Index("sha256")])
data class DocumentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val orderId: Long? = null,
    val paymentId: Long? = null,
    val returnId: Long? = null,
    val shop: String? = null,
    val type: DocumentType = DocumentType.OTHER,
    val title: String,
    val fileName: String,
    val mime: String = "application/octet-stream",
    /** Pfad relativ zum privaten Dokumentenverzeichnis der App. */
    val filePath: String,
    val sha256: String = "",
    val ocrText: String = "",
    val ocrStatus: OcrStatus = OcrStatus.NONE,
    val ocrConfidence: Float? = null,
    val assignStatus: AssignStatus = AssignStatus.UNASSIGNED,
    val importedFrom: String = "file",
    val createdAt: Long = System.currentTimeMillis(),
    val deletedAt: Long? = null,
)

/** Aus Dokumenten extrahierte Felder; unsichere Felder müssen bestätigt werden. */
@Serializable
@Entity(tableName = "document_fields", indices = [Index("documentId")])
data class DocumentFieldEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val documentId: Long,
    val key: String,
    val value: String,
    val confidence: Float,
    val confirmed: Boolean = false,
)

@Serializable
@Entity(tableName = "tags", indices = [Index("name", unique = true)])
data class TagEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0, val name: String)

@Serializable
@Entity(tableName = "order_tags", primaryKeys = ["orderId", "tagId"])
data class OrderTagEntity(val orderId: Long, val tagId: Long)

@Serializable
@Entity(tableName = "collections", indices = [Index("name", unique = true)])
data class CollectionEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0, val name: String)

@Serializable
@Entity(tableName = "collection_orders", primaryKeys = ["collectionId", "orderId"])
data class CollectionOrderEntity(val collectionId: Long, val orderId: Long)

@Serializable
@Entity(tableName = "saved_views")
data class SavedViewEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val screen: String,
    val name: String,
    val json: String,
)

/** Herkunft einzelner Felder eines Datensatzes. */
@Serializable
@Entity(tableName = "provenance", primaryKeys = ["entityType", "entityId", "field"])
data class ProvenanceEntity(
    val entityType: String,
    val entityId: Long,
    val field: String,
    val source: String,
    val integrationId: String? = null,
    val sourceRef: String? = null,
    val importedAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

@Serializable
@Entity(tableName = "conflicts", indices = [Index("resolved")])
data class ConflictEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val entityType: String,
    val entityId: Long,
    val field: String,
    val existingValue: String?,
    val existingSource: String,
    val incomingValue: String?,
    val incomingSource: String,
    val incomingSourceRef: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val resolved: Boolean = false,
    val resolution: String? = null,
)

@Serializable
@Entity(tableName = "change_log", indices = [Index("entityType", "entityId")])
data class ChangeLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val time: Long = System.currentTimeMillis(),
    val entityType: String,
    val entityId: Long,
    /** CREATE, UPDATE oder DELETE */
    val action: String,
    val beforeJson: String? = null,
    val afterJson: String? = null,
    val description: String = "",
    val undone: Boolean = false,
)

@Serializable
@Entity(tableName = "error_log", indices = [Index("time")])
data class ErrorLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val time: Long = System.currentTimeMillis(),
    val level: String = "ERROR",
    val component: String,
    val message: String,
    val details: String? = null,
    val integrationId: String? = null,
)

/** Importkandidat (E-Mail, Teilen, Benachrichtigung, Datei) – wird erst nach Bestätigung übernommen. */
@Serializable
@Entity(tableName = "import_candidates", indices = [Index("source", "sourceRef", unique = true), Index("status")])
data class ImportCandidateEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val source: String,
    val sourceRef: String,
    val integrationId: String? = null,
    val accountEmail: String? = null,
    val sender: String = "",
    val title: String,
    val rawText: String,
    val parsedJson: String? = null,
    val status: CandidateStatus = CandidateStatus.NEW,
    val error: String? = null,
    val attempts: Int = 0,
    val receivedAt: Long = System.currentTimeMillis(),
    val createdAt: Long = System.currentTimeMillis(),
)

@Serializable
@Entity(tableName = "exchange_rates", primaryKeys = ["currency", "date"])
data class ExchangeRateEntity(
    val currency: String,
    val date: Long,
    /** Wert von 1 Einheit der Währung in Euro. */
    val eurPerUnit: Double,
    val source: String,
)

@Serializable
@Entity(tableName = "extensions")
data class ExtensionEntity(
    @PrimaryKey val id: String,
    val manifestJson: String,
    val enabled: Boolean = false,
    val grantedPermissionsJson: String = "[]",
    val installedAt: Long = System.currentTimeMillis(),
)

/** Vom Benutzer verworfene Duplikatvorschläge. */
@Serializable
@Entity(tableName = "duplicate_dismissals", primaryKeys = ["orderIdA", "orderIdB"])
data class DuplicateDismissalEntity(val orderIdA: Long, val orderIdB: Long)
