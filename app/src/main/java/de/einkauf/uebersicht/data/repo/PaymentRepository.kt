package de.einkauf.uebersicht.data.repo

import de.einkauf.uebersicht.core.Settings
import de.einkauf.uebersicht.data.db.*
import de.einkauf.uebersicht.domain.*
import java.time.LocalDate
import java.util.UUID

class PaymentRepository(private val c: RepoContext, private val orders: OrderRepository) {
    private val dao = c.db.payments()

    fun observePayments() = dao.observeAll()
    fun observeRefunds() = dao.observeRefunds()
    fun observeForOrder(orderId: Long) = dao.observeForOrder(orderId)
    fun observeRefundsForOrder(orderId: Long) = dao.observeRefundsForOrder(orderId)

    private suspend fun withFx(p: PaymentEntity): PaymentEntity {
        if (p.currency.equals("EUR", true)) return p.copy(eurMinor = null, fxRate = null, fxDate = null)
        val conv = c.fx.convert(p.amountMinor, p.currency, p.paidDate ?: p.dueDate ?: LocalDate.now().toEpochDay())
        return if (conv != null) p.copy(eurMinor = conv.eurMinor, fxRate = conv.rate, fxDate = conv.rateDate) else p.copy(eurMinor = null, fxRate = null, fxDate = null)
    }

    private suspend fun withFx(r: RefundEntity): RefundEntity {
        if (r.currency.equals("EUR", true)) return r.copy(eurMinor = null, fxRate = null, fxDate = null)
        val conv = c.fx.convert(r.amountMinor, r.currency, r.date ?: LocalDate.now().toEpochDay())
        return if (conv != null) r.copy(eurMinor = conv.eurMinor, fxRate = conv.rate, fxDate = conv.rateDate) else r.copy(eurMinor = null, fxRate = null, fxDate = null)
    }

    suspend fun save(p: PaymentEntity): Long = c.tx {
        val prepared = withFx(if (p.status == PaymentStatus.PAID && p.paidDate == null) p.copy(paidDate = LocalDate.now().toEpochDay()) else p)
        val id: Long
        if (p.id == 0L) {
            id = dao.insert(prepared)
            c.audit.record("payment", id, "CREATE", null, prepared.copy(id = id), "Zahlung ${prepared.provider} ${Money.format(prepared.amountMinor, prepared.currency)} angelegt")
        } else {
            val before = dao.get(p.id)
            dao.update(prepared); id = p.id
            c.audit.record("payment", id, "UPDATE", before, prepared, "Zahlung #$id geändert")
        }
        prepared.orderId?.let { orders.refreshDerived(it) }
        id
    }

    suspend fun markPaid(id: Long, date: Long = LocalDate.now().toEpochDay()) {
        val p = dao.get(id) ?: return
        save(p.copy(status = PaymentStatus.PAID, paidDate = date))
    }

    suspend fun markOpen(id: Long) {
        val p = dao.get(id) ?: return
        save(p.copy(status = PaymentStatus.OPEN, paidDate = null))
    }

    suspend fun softDelete(id: Long) {
        val p = dao.get(id) ?: return
        val after = p.copy(deletedAt = System.currentTimeMillis())
        dao.update(after)
        c.audit.record("payment", id, "UPDATE", p, after, "Zahlung #$id gelöscht")
        p.orderId?.let { orders.refreshDerived(it) }
    }

    /** Ratenplan: teilt [totalMinor] gleichmäßig auf [count] monatliche Raten (Rest in der ersten Rate). */
    suspend fun createInstallmentPlan(orderId: Long?, provider: String, totalMinor: Long, currency: String, count: Int, firstDue: LocalDate, reference: String? = null): List<Long> = c.tx {
        require(count in 2..60) { "Anzahl der Raten muss 2–60 sein" }
        val planId = UUID.randomUUID().toString()
        val amounts = splitEvenly(totalMinor, count)
        amounts.mapIndexed { i, a ->
            save(PaymentEntity(orderId = orderId, provider = provider, kind = PaymentKind.INSTALLMENT, amountMinor = a, currency = currency,
                dueDate = firstDue.plusMonths(i.toLong()).toEpochDay(), planId = planId, installmentNo = i + 1, installmentCount = count, reference = reference))
        }
    }

    // --- Rückerstattungen ---
    suspend fun saveRefund(r: RefundEntity): Long = c.tx {
        val prepared = withFx(if (r.status == RefundStatus.RECEIVED && r.date == null) r.copy(date = LocalDate.now().toEpochDay()) else r)
        val id: Long
        if (r.id == 0L) {
            id = dao.insertRefund(prepared)
            c.audit.record("refund", id, "CREATE", null, prepared.copy(id = id), "Rückerstattung ${Money.format(prepared.amountMinor, prepared.currency)} angelegt")
            if (prepared.status == RefundStatus.RECEIVED) c.events.emit(AppEvent.RefundReceived(id, prepared.amountMinor, prepared.currency))
        } else {
            val before = dao.getRefund(r.id)
            dao.updateRefund(prepared); id = r.id
            c.audit.record("refund", id, "UPDATE", before, prepared, "Rückerstattung #$id geändert")
            if (before?.status != RefundStatus.RECEIVED && prepared.status == RefundStatus.RECEIVED) c.events.emit(AppEvent.RefundReceived(id, prepared.amountMinor, prepared.currency))
        }
        prepared.orderId?.let { orders.refreshDerived(it) }
        id
    }

    suspend fun markRefundReceived(id: Long, date: Long = LocalDate.now().toEpochDay()) {
        val r = dao.getRefund(id) ?: return
        saveRefund(r.copy(status = RefundStatus.RECEIVED, date = date))
    }

    suspend fun deleteRefund(id: Long) {
        val r = dao.getRefund(id) ?: return
        val after = r.copy(deletedAt = System.currentTimeMillis())
        dao.updateRefund(after)
        c.audit.record("refund", id, "UPDATE", r, after, "Rückerstattung #$id gelöscht")
        r.orderId?.let { orders.refreshDerived(it) }
    }

    companion object {
        fun splitEvenly(total: Long, count: Int): List<Long> {
            val base = total / count
            val rest = total - base * count
            return List(count) { if (it == 0) base + rest else base }
        }
    }
}

class ReturnRepository(private val c: RepoContext, private val orders: OrderRepository, private val payments: PaymentRepository, private val settings: Settings) {
    private val dao = c.db.returns()

    fun observeAll() = dao.observeAll()
    fun observeForOrder(orderId: Long) = dao.observeForOrder(orderId)

    /** Berechnet die Rückgabefrist für eine Bestellung (Zustellung, sonst Bestelldatum, + Frist des Shops). */
    suspend fun deadlineFor(orderId: Long): Long? {
        val o = orders.get(orderId) ?: return null
        val delivered = c.db.parcels().forOrder(orderId).mapNotNull { it.deliveredAt }.maxOrNull()?.let {
            java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toEpochDay()
        }
        return ReturnDeadline.compute(o.orderDate, delivered, settings.value.returnDaysFor(o.shop))
    }

    suspend fun save(r: ReturnEntity): Long = c.tx {
        val prepared = if (r.deadline == null) r.copy(deadline = deadlineFor(r.orderId)) else r
        val id: Long
        if (r.id == 0L) {
            id = dao.insert(prepared)
            c.audit.record("return", id, "CREATE", null, prepared.copy(id = id), "Retoure #$id angelegt")
        } else {
            val before = dao.get(r.id)
            dao.update(prepared); id = r.id
            c.audit.record("return", id, "UPDATE", before, prepared, "Retoure #$id geändert")
        }
        // Bestellstatus nachziehen
        if (prepared.status == ReturnStatus.REFUNDED) orders.get(prepared.orderId)?.let {
            if (it.status != OrderStatus.CANCELLED) c.db.orders().update(it.copy(status = OrderStatus.RETURNED, updatedAt = System.currentTimeMillis()))
        }
        id
    }

    suspend fun setStatus(id: Long, status: ReturnStatus) {
        val r = dao.get(id) ?: return
        val today = LocalDate.now().toEpochDay()
        save(r.copy(status = status,
            requestedAt = if (status == ReturnStatus.REQUESTED) (r.requestedAt ?: today) else r.requestedAt,
            shippedAt = if (status == ReturnStatus.SHIPPED) (r.shippedAt ?: today) else r.shippedAt))
    }

    suspend fun softDelete(id: Long) {
        val r = dao.get(id) ?: return
        val after = r.copy(deletedAt = System.currentTimeMillis())
        dao.update(after)
        c.audit.record("return", id, "UPDATE", r, after, "Retoure #$id gelöscht")
    }

    suspend fun missingRefunds(today: LocalDate = LocalDate.now()): List<RefundMonitor.Alert> =
        RefundMonitor.missing(dao.getAll(), c.db.payments().getAllRefunds(), today)
}
