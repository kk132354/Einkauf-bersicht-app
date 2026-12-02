package de.einkauf.uebersicht

import android.content.Context
import androidx.room.Room
import de.einkauf.uebersicht.data.db.*
import de.einkauf.uebersicht.data.repo.ItemDraft
import de.einkauf.uebersicht.data.repo.OcrOutput
import de.einkauf.uebersicht.data.repo.TextExtractionEngine
import java.time.LocalDate

/** Liest Textdateien direkt (statt ML Kit) – für Tests ohne Gerät. */
val FakeEngine = TextExtractionEngine { file, _ -> OcrOutput(file.readText(), 0.95f) }

fun testContainer(ctx: Context): AppContainer {
    val db = Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java).allowMainThreadQueries().build()
    return AppContainer(ctx, FakeEngine, db)
}

/** Legt Beispieldaten in allen Bereichen an. */
suspend fun seed(c: AppContainer): Map<String, Long> {
    val today = LocalDate.now().toEpochDay()
    val order = c.orders.saveManual(OrderEntity(shop = "Temu", orderNumber = "PO-111-222", orderDate = today - 5, status = OrderStatus.DELIVERED, totalMinor = 4999, currency = "EUR"),
        listOf(ItemDraft("Phone case", 2, 999), ItemDraft("USB cable", 1, 3001)))
    val order2 = c.orders.saveManual(OrderEntity(shop = "SHEIN", orderNumber = "GS123", orderDate = today - 2, status = OrderStatus.SHIPPED, totalMinor = 2500, currency = "USD"), listOf(ItemDraft("Dress", 1, 2500)))
    val parcel = c.parcels.add("00340434292135100186", order, label = "Case parcel")
    val pay = c.payments.save(PaymentEntity(orderId = order, provider = "Klarna", amountMinor = 4999, dueDate = today - 1))
    c.payments.createInstallmentPlan(order2, "Klarna", 2500, "USD", 3, LocalDate.now().plusDays(10))
    val ret = c.returns.save(ReturnEntity(orderId = order, reason = "Too big", deadline = today + 2, expectedRefundMinor = 999, status = ReturnStatus.SHIPPED))
    val refund = c.payments.saveRefund(RefundEntity(orderId = order, returnId = ret, amountMinor = 999, date = today))
    val doc = c.documents.importText("Invoice", "Rechnung\nBestellnummer: PO-111-222\nGesamtbetrag 49,99 EUR\nTemu", "test").id
    c.org.addTag(order, "gift"); c.org.createCollection("Summer")
    return mapOf("order" to order, "order2" to order2, "parcel" to parcel, "payment" to pay, "return" to ret, "refund" to refund, "doc" to doc)
}
