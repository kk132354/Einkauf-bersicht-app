package de.einkauf.uebersicht.work

import android.content.Context
import androidx.work.*
import de.einkauf.uebersicht.App
import de.einkauf.uebersicht.R
import de.einkauf.uebersicht.core.Integrations
import de.einkauf.uebersicht.core.LocaleManager
import de.einkauf.uebersicht.core.NotifType
import de.einkauf.uebersicht.data.db.PaymentStatus
import de.einkauf.uebersicht.domain.Money
import de.einkauf.uebersicht.domain.ReturnDeadline
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/** Periodische Synchronisierung (nur geplant, wenn mindestens eine Netzwerk-Integration aktiv ist). */
class SyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val c = (applicationContext as App).container
        val r = c.sync.syncAll()
        val transient = r.tracking.transientFailures + r.mail.transientFailures
        return if (transient > 0 && runAttemptCount < 3) Result.retry() else Result.success()
    }
}

/** Täglich: Zahlungsfristen, Retourenfristen und fehlende Rückerstattungen prüfen (kein Netzwerk nötig). */
class DeadlineWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val c = (applicationContext as App).container
        DeadlineChecker(applicationContext, c).run()
        return Result.success()
    }
}

class DeadlineChecker(private val app: Context, private val c: de.einkauf.uebersicht.AppContainer) {
    suspend fun run(today: LocalDate = LocalDate.now()) {
        val s = c.settings.value
        val ctx = LocaleManager.wrap(app, s.language)
        val loc = LocaleManager.effectiveLocale(s.language)
        val n = c.notifier
        val orders = c.db.orders().getAll().associateBy { it.id }
        if (NotifType.PAYMENT_DUE in s.enabledNotifications) {
            c.db.payments().getAll().filter { it.status == PaymentStatus.OPEN && it.dueDate != null }.forEach { p ->
                val left = p.dueDate!! - today.toEpochDay()
                val bucket = when { left < 0 -> "overdue"; left <= s.paymentReminderDays -> "soon"; else -> null } ?: return@forEach
                if (n.once("pay:${p.id}:${p.dueDate}:$bucket")) {
                    val label = p.orderId?.let { orders[it]?.let { o -> "${o.shop} ${o.orderNumber}" } } ?: p.provider
                    val text = "$label · ${Money.format(p.amountMinor, p.currency, loc)} · " + if (left < 0) ctx.getString(R.string.n_overdue_days, -left) else ctx.getString(R.string.n_due_in_days, left)
                    n.post(NotifType.PAYMENT_DUE, "pay:${p.id}:$bucket", ctx.getString(R.string.n_payment_due), text, "payments")
                }
            }
        }
        if (NotifType.RETURN_DEADLINE in s.enabledNotifications) {
            c.db.returns().getAll().filter { it.deadline != null && it.status in listOf(de.einkauf.uebersicht.data.db.ReturnStatus.PLANNED) }.forEach { r ->
                val left = ReturnDeadline.daysLeft(r.deadline!!, today)
                if (left in 0..s.returnReminderDays.toLong() && n.once("ret:${r.id}:${r.deadline}")) {
                    val o = orders[r.orderId]
                    n.post(NotifType.RETURN_DEADLINE, "ret:${r.id}", ctx.getString(R.string.n_return_deadline), "${o?.shop ?: ""} ${o?.orderNumber ?: ""} · " + ctx.getString(R.string.n_due_in_days, left), "returns")
                }
            }
            // Auch Bestellungen ohne angelegte Retoure: Frist läuft bald ab
            val returnOrderIds = c.db.returns().getAll().map { it.orderId }.toSet()
            orders.values.filter { !it.archived && it.id !in returnOrderIds && it.status == de.einkauf.uebersicht.data.db.OrderStatus.DELIVERED }.forEach { o ->
                val dl = c.returns.deadlineFor(o.id) ?: return@forEach
                val left = ReturnDeadline.daysLeft(dl, today)
                if (left in 0..s.returnReminderDays.toLong() && n.once("retord:${o.id}:$dl")) {
                    n.post(NotifType.RETURN_DEADLINE, "retord:${o.id}", ctx.getString(R.string.n_return_deadline), "${o.shop} ${o.orderNumber} · " + ctx.getString(R.string.n_due_in_days, left), "order/${o.id}")
                }
            }
        }
        if (NotifType.MISSING_REFUND in s.enabledNotifications) {
            c.returns.missingRefunds(today).forEach { a ->
                if (n.once("miss:${a.returnId}")) {
                    val o = orders[a.orderId]
                    n.post(NotifType.MISSING_REFUND, "miss:${a.returnId}", ctx.getString(R.string.n_missing_refund), "${o?.shop ?: ""} ${o?.orderNumber ?: ""} · ${Money.format(a.expectedMinor - a.receivedMinor, o?.currency ?: "EUR", loc)} · " + ctx.getString(R.string.n_waiting_days, a.daysWaiting), "returns")
                }
            }
        }
    }
}

/** Plant Hintergrundjobs nur dann, wenn sie gebraucht werden (keine unnötigen Hintergrundprozesse). */
class Scheduler(private val app: Context, private val c: de.einkauf.uebersicht.AppContainer) {
    private val wm get() = WorkManager.getInstance(app)

    fun reschedule() {
        val s = c.settings.value
        val networkActive = Integrations.all.any { s.isEnabled(it) && it != Integrations.NOTIFICATION_LISTENER }
        if (networkActive) {
            val req = PeriodicWorkRequestBuilder<SyncWorker>(s.syncIntervalHours.toLong().coerceAtLeast(1), TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).setRequiresBatteryNotLow(true).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES).build()
            wm.enqueueUniquePeriodicWork(SYNC, ExistingPeriodicWorkPolicy.UPDATE, req)
        } else wm.cancelUniqueWork(SYNC)

        val deadlines = setOf(NotifType.PAYMENT_DUE, NotifType.RETURN_DEADLINE, NotifType.MISSING_REFUND).any { it in s.enabledNotifications }
        if (deadlines) {
            val req = PeriodicWorkRequestBuilder<DeadlineWorker>(1, TimeUnit.DAYS).setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build()).build()
            wm.enqueueUniquePeriodicWork(DEADLINES, ExistingPeriodicWorkPolicy.UPDATE, req)
        } else wm.cancelUniqueWork(DEADLINES)
    }

    fun syncNow() {
        wm.enqueueUniqueWork(SYNC_NOW, ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<SyncWorker>().setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build())
    }

    fun cancelAll() = wm.cancelAllWork()

    companion object { const val SYNC = "sync"; const val DEADLINES = "deadlines"; const val SYNC_NOW = "sync_now" }
}
