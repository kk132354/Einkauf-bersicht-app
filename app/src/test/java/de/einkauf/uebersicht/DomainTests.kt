package de.einkauf.uebersicht

import de.einkauf.uebersicht.data.db.*
import de.einkauf.uebersicht.domain.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class MoneyTest {
    @Test fun parsesGermanAndEnglishFormats() {
        assertEquals(123456L, Money.parse("1.234,56"))
        assertEquals(123456L, Money.parse("1,234.56"))
        assertEquals(1250L, Money.parse("12,5"))
        assertEquals(1299L, Money.parse("12.99 €"))
        assertEquals(123400L, Money.parse("1.234"))
        assertEquals(1200L, Money.parse("12"))
        assertEquals(-500L, Money.parse("-5,00"))
        assertNull(Money.parse("abc"))
    }
    @Test fun zeroDecimalCurrency() { assertEquals(1500L, Money.parse("1500", "JPY")); assertEquals(2, Money.digits("EUR")); assertEquals(0, Money.digits("JPY")) }
    @Test fun eurConversion() {
        assertEquals(1000L, Money.toEur(1000, "EUR", 1.0))
        assertEquals(921L, Money.toEur(1000, "USD", 0.9209)) // 10.00 USD * 0.9209 = 9.21 EUR
    }
    @Test fun inputRoundTrip() { assertEquals("12.99", Money.toInput(1299, "EUR")); assertEquals("1500", Money.toInput(1500, "JPY")) }
}

class CarrierDetectorTest {
    @Test fun detectsStrongFormats() {
        assertEquals("UPS", CarrierDetector.detect("1Z999AA10123456784").code)
        assertEquals("DHL", CarrierDetector.detect("JJD000390007512345678").code)
        assertEquals("DEUTSCHE_POST", CarrierDetector.detect("RR123456789DE").code)
    }
    @Test fun ambiguousDigitsNeedHint() {
        assertEquals(Carriers.UNKNOWN, CarrierDetector.detect("12345678901234").code) // DPD oder Hermes
        assertEquals("DPD", CarrierDetector.detect("12345678901234", hint = "Ihr DPD Paket").code)
        assertEquals("HERMES", CarrierDetector.detect("12345678901234", hint = "Hermes Sendung").code)
    }
    @Test fun extractsFromText() {
        val t = "Ihre Sendungsnummer: 1Z999AA10123456784 wurde erstellt. Tracking number: 123456789012."
        val n = CarrierDetector.extractTrackingNumbers(t)
        assertTrue("1Z999AA10123456784" in n); assertTrue("123456789012" in n)
        assertTrue(CarrierDetector.extractTrackingNumbers("Bestellung 12345678 ist da").isEmpty())
    }
}

class ImportParserTest {
    private val date = LocalDate.of(2025, 3, 10).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()

    @Test fun temuOrderConfirmation() {
        val p = ImportParser.parse(RawMessage("Temu <noreply@temu.com>", "Bestellbestätigung",
            "Vielen Dank für deine Bestellung!\nBestellnummer: PO-211-12345678901234567\nBestelldatum: 10.03.2025\n2 x Handyhülle blau 4,99 €\nGesamtsumme: 12,98 €", date))!!
        assertEquals("Temu", p.shop); assertEquals("PO-211-12345678901234567", p.orderNumber)
        assertEquals(1298L, p.totalMinor); assertEquals("EUR", p.currency)
        assertEquals(OrderStatus.CONFIRMED, p.status)
        assertEquals(LocalDate.of(2025, 3, 10).toEpochDay(), p.orderDate)
        assertEquals(1, p.items.size); assertEquals(2, p.items[0].quantity); assertEquals(499L, p.items[0].unitMinor)
        assertTrue(p.confidence >= 0.7f)
    }
    @Test fun sheinShipped() {
        val p = ImportParser.parse(RawMessage("SHEIN <no-reply@shein.com>", "Your order has shipped",
            "Order number: GSHA1B2C3D4E5\nYour package is on its way.\nTracking number: 1Z999AA10123456784\nOrder total: €45.90", date))!!
        assertEquals("SHEIN", p.shop); assertEquals(OrderStatus.SHIPPED, p.status)
        assertEquals("UPS", p.tracking.single().carrier); assertEquals(4590L, p.totalMinor)
    }
    @Test fun klarnaInvoiceCreatesOpenPaymentWithoutOrder() {
        val p = ImportParser.parse(RawMessage("Klarna <no-reply@klarna.com>", "Deine Rechnung",
            "Deine Rechnung von Temu\nBetrag: 34,99 €\nFällig am: 24.03.2025", date))!!
        assertNull(p.orderNumber); assertEquals(1, p.payments.size)
        val pay = p.payments[0]; assertEquals("Klarna", pay.provider); assertEquals(3499L, pay.amountMinor)
        assertEquals(LocalDate.of(2025, 3, 24).toEpochDay(), pay.dueDate); assertFalse(pay.paid)
    }
    @Test fun klarnaPaid() {
        val p = ImportParser.parse(RawMessage("Klarna <no-reply@klarna.com>", "Zahlung eingegangen",
            "Vielen Dank für deine Zahlung.\nBetrag: 34,99 €", date))!!
        assertTrue(p.payments.single().paid)
    }
    @Test fun refundMail() {
        val p = ImportParser.parse(RawMessage("SHEIN <no-reply@shein.com>", "Rückerstattung",
            "Bestellnummer: GSHA1B2C3D4E5\nDeine Rückerstattung wurde erstattet.\nGesamt: 12,00 €", date))!!
        assertEquals(1, p.refunds.size); assertTrue(p.refunds[0].received); assertEquals(1200L, p.refunds[0].amountMinor)
    }
    @Test fun unknownTextIsNotInvented() { assertNull(ImportParser.parse(RawMessage("a@b.de", "Hallo", "Wie geht es dir? Bis bald.", date))) }
    @Test fun extensionTemplateOverrides() {
        val t = ImportTemplate("x", "MyShop", senderContains = listOf("myshop.example"), orderNumberRegex = "Ref ([A-Z]{2}-\\d{6})", totalRegex = "Sum: ([0-9,.]+ EUR)")
        val p = ImportParser.parse(RawMessage("shop@myshop.example", "Order", "Ref AB-123456\nSum: 19,90 EUR", date), listOf(t))!!
        assertEquals("MyShop", p.shop); assertEquals("AB-123456", p.orderNumber); assertEquals(1990L, p.totalMinor)
    }
}

class FinanceTests {
    private fun order(id: Long, shop: String, total: Long, cur: String = "EUR", eur: Long? = null, st: OrderStatus = OrderStatus.CONFIRMED) =
        OrderEntity(id = id, shop = shop, orderNumber = "N$id", totalMinor = total, currency = cur, totalEurMinor = eur, status = st)
    private val day = LocalDate.of(2025, 3, 15)

    @Test fun openIsNeverCountedAsSpend() {
        val s = FinanceCalculator.summarize(
            listOf(order(1, "Temu", 5000), order(2, "SHEIN", 3000)),
            listOf(
                PaymentEntity(id = 1, orderId = 1, amountMinor = 5000, status = PaymentStatus.PAID, paidDate = day.toEpochDay()),
                PaymentEntity(id = 2, orderId = 2, amountMinor = 3000, status = PaymentStatus.OPEN, dueDate = day.minusDays(1).toEpochDay()),
            ),
            listOf(RefundEntity(id = 1, orderId = 1, amountMinor = 1000, status = RefundStatus.RECEIVED, date = day.toEpochDay()),
                RefundEntity(id = 2, orderId = 1, amountMinor = 700, status = RefundStatus.EXPECTED)), day)
        assertEquals(8000, s.totalPurchaseEur); assertEquals(5000, s.paidEur); assertEquals(3000, s.openEur); assertEquals(3000, s.overdueEur)
        assertEquals(1000, s.refundedEur); assertEquals(700, s.expectedRefundsEur); assertEquals(4000, s.actualSpendEur)
        assertEquals(4000L, s.perShop["Temu"]); assertNull(s.perShop["SHEIN"])
        assertEquals(4000L, s.perYear[2025])
    }
    @Test fun cancelledOrdersAndForeignCurrencies() {
        val s = FinanceCalculator.summarize(
            listOf(order(1, "A", 1000, st = OrderStatus.CANCELLED), order(2, "B", 1000, "USD", 920), order(3, "C", 1000, "USD")),
            emptyList(), emptyList(), day)
        assertEquals(920, s.totalPurchaseEur); assertEquals(setOf("USD"), s.unconvertedCurrencies)
    }
    @Test fun stateDerivation() {
        val open = PaymentEntity(id = 1, amountMinor = 1, status = PaymentStatus.OPEN)
        val paid = open.copy(id = 2, status = PaymentStatus.PAID)
        assertEquals(PaymentState.OPEN, StateDerivation.paymentState(listOf(open), emptyList(), PaymentState.UNKNOWN))
        assertEquals(PaymentState.PARTIAL, StateDerivation.paymentState(listOf(open, paid), emptyList(), PaymentState.UNKNOWN))
        assertEquals(PaymentState.PAID, StateDerivation.paymentState(listOf(paid), emptyList(), PaymentState.UNKNOWN))
        assertEquals(PaymentState.UNKNOWN, StateDerivation.paymentState(emptyList(), emptyList(), PaymentState.UNKNOWN))
        val p1 = ParcelEntity(trackingNumber = "A", status = ParcelStatus.DELIVERED); val p2 = ParcelEntity(trackingNumber = "B", status = ParcelStatus.IN_TRANSIT)
        assertEquals(DeliveryState.PARTIAL, StateDerivation.deliveryState(listOf(p1, p2))); assertEquals(DeliveryState.DELIVERED, StateDerivation.deliveryState(listOf(p1)))
    }
}

class ReturnTests {
    @Test fun deadlineUsesDeliveryOverOrderDate() {
        assertEquals(114L, ReturnDeadline.compute(100, 110, 4)); assertEquals(114L, ReturnDeadline.compute(100, null, 14)); assertNull(ReturnDeadline.compute(null, null, 14))
        assertEquals(-2L, ReturnDeadline.daysLeft(LocalDate.of(2025, 1, 8).toEpochDay(), LocalDate.of(2025, 1, 10)))
    }
    @Test fun missingRefundDetected() {
        val today = LocalDate.of(2025, 3, 30)
        val r = ReturnEntity(id = 1, orderId = 1, status = ReturnStatus.SHIPPED, shippedAt = today.minusDays(20).toEpochDay(), expectedRefundMinor = 1000)
        assertEquals(1, RefundMonitor.missing(listOf(r), emptyList(), today).size)
        assertEquals(0, RefundMonitor.missing(listOf(r), listOf(RefundEntity(returnId = 1, amountMinor = 1000, status = RefundStatus.RECEIVED)), today).size)
        assertEquals(0, RefundMonitor.missing(listOf(r.copy(shippedAt = today.minusDays(3).toEpochDay())), emptyList(), today).size)
    }
}

class MergeAndDuplicateTests {
    @Test fun fillsEmptyAndKeepsEqual() {
        val r = MergeEngine.merge(mapOf("seller" to FieldValue(null, "email:1"), "url" to FieldValue("x", "email:1")), mapOf("seller" to "S", "url" to "X"), "email:1")
        assertEquals(listOf("seller"), r.applied.map { it.field }); assertTrue(r.conflicts.isEmpty())
    }
    @Test fun differentSourceIsConflictNeverOverwrite() {
        val r = MergeEngine.merge(mapOf("total" to FieldValue("1000 EUR", "manual")), mapOf("total" to "1200 EUR"), "email:1")
        assertTrue(r.applied.isEmpty()); assertEquals("total", r.conflicts.single().field)
    }
    @Test fun sameSourceUpdatesButStatusNeverRegresses() {
        val ex = mapOf("status" to FieldValue("SHIPPED", "email:1"), "total" to FieldValue("1000 EUR", "email:1"))
        val r = MergeEngine.merge(ex, mapOf("status" to "CONFIRMED", "total" to "900 EUR"), "email:1")
        assertEquals(listOf("total"), r.applied.map { it.field }); assertTrue(r.conflicts.isEmpty())
        val r2 = MergeEngine.merge(ex, mapOf("status" to "DELIVERED"), "email:1")
        assertEquals("DELIVERED", r2.applied.single().newValue)
    }
    @Test fun duplicates() {
        val a = OrderEntity(id = 1, shop = "Temu", orderNumber = "PO-1-2", totalMinor = 1000, orderDate = 100)
        val b = a.copy(id = 2, orderNumber = "po 1 2")
        val c = OrderEntity(id = 3, shop = "Temu", orderNumber = "X", totalMinor = 1000, orderDate = 101)
        val d = OrderEntity(id = 4, shop = "SHEIN", orderNumber = "PO-1-2", totalMinor = 1000, orderDate = 100)
        val found = DuplicateDetector.find(listOf(a, b, c, d))
        assertTrue(found.any { it.a.id == 1L && it.b.id == 2L && it.match == DuplicateDetector.Match.EXACT })
        assertTrue(found.any { it.match == DuplicateDetector.Match.POSSIBLE })
        assertTrue(found.none { it.a.id == 4L || it.b.id == 4L })
        assertTrue(DuplicateDetector.find(listOf(a, b), setOf(1L to 2L)).isEmpty())
    }
    @Test fun unusual() {
        val others = (1..6L).map { OrderEntity(id = it, shop = "A", orderNumber = "$it", totalMinor = 2000 + it * 10) }
        assertTrue(UnusualOrderDetector.isUnusual(OrderEntity(id = 99, shop = "A", orderNumber = "x", totalMinor = 90000), others))
        assertFalse(UnusualOrderDetector.isUnusual(OrderEntity(id = 99, shop = "A", orderNumber = "x", totalMinor = 2100), others))
    }
    @Test fun installmentSplit() { assertEquals(listOf(3334L, 3333L, 3333L), de.einkauf.uebersicht.data.repo.PaymentRepository.splitEvenly(10000, 3)) }
}

class DocumentTests {
    @Test fun invoiceAnalysisAndAutoMatch() {
        val text = "Rechnung\nTemu\nBestellnummer: PO-211-12345678901234567\nGesamtsumme: 12,98 €"
        val a = DocumentAnalyzer.analyze(text)
        assertEquals(DocumentType.INVOICE, a.type); assertEquals("Temu", a.shop); assertFalse(a.uncertain)
        val orders = listOf(OrderEntity(id = 7, shop = "Temu", orderNumber = "PO-211-12345678901234567"))
        val m = DocumentMatcher.match(a, orders, emptyList())
        assertEquals(7L, m.orderId); assertEquals(AssignStatus.AUTO, m.status)
    }
    @Test fun lowOcrConfidenceIsUncertainAndOnlySuggested() {
        val a = DocumentAnalyzer.analyze("Rechnung Temu\nBestellnummer: PO-211-12345678901234567\nGesamt: 12,98 €", ocrConfidence = 0.6f)
        assertTrue(a.uncertain)
        val m = DocumentMatcher.match(a, listOf(OrderEntity(id = 7, shop = "Temu", orderNumber = "PO-211-12345678901234567")), emptyList())
        assertEquals(AssignStatus.SUGGESTED, m.status)
    }
    @Test fun conflictingTotalsAreUncertain() {
        assertTrue(DocumentAnalyzer.analyze("Rechnung\nGesamt: 10,00 €\nSumme: 12,00 €").uncertain)
    }
    @Test fun noMatchStaysUnassigned() { assertEquals(AssignStatus.UNASSIGNED, DocumentMatcher.match(DocumentAnalyzer.analyze("Hallo"), emptyList(), emptyList()).status) }
}
