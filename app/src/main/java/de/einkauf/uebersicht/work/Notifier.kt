package de.einkauf.uebersicht.work

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import de.einkauf.uebersicht.MainActivity
import de.einkauf.uebersicht.R
import de.einkauf.uebersicht.core.LocaleManager
import de.einkauf.uebersicht.core.NotifType
import de.einkauf.uebersicht.core.Settings
import de.einkauf.uebersicht.data.db.ParcelStatus
import de.einkauf.uebersicht.data.repo.AppEvent
import de.einkauf.uebersicht.data.repo.EventSink
import de.einkauf.uebersicht.domain.Money

/** Zeigt Benachrichtigungen – nur für Arten, die der Benutzer aktiviert hat, und nur mit Systemberechtigung. */
class Notifier(private val app: Context, private val settings: Settings) : EventSink {
    private val prefs = app.getSharedPreferences("notified", Context.MODE_PRIVATE)

    private fun ctx(): Context = LocaleManager.wrap(app, settings.value.language)

    fun createChannels() {
        val nm = app.getSystemService(NotificationManager::class.java)
        val c = ctx()
        NotifType.values().forEach { t ->
            nm.createNotificationChannel(NotificationChannel(channelId(t), c.getString(labelRes(t)), NotificationManager.IMPORTANCE_DEFAULT))
        }
    }

    fun hasPermission(): Boolean = Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun channelId(t: NotifType) = "ch_" + t.name.lowercase()

    @android.annotation.SuppressLint("MissingPermission") // hasPermission() wird geprüft, notify zusätzlich abgesichert
    fun post(type: NotifType, key: String, title: String, text: String, route: String? = null) {
        if (type !in settings.value.enabledNotifications || !hasPermission()) return
        val intent = Intent(app, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP; route?.let { putExtra(MainActivity.EXTRA_ROUTE, it) } }
        val pi = PendingIntent.getActivity(app, key.hashCode(), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(app, channelId(type))
            .setSmallIcon(R.drawable.ic_notification).setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pi).setAutoCancel(true).build()
        runCatching { NotificationManagerCompat.from(app).notify(key.hashCode(), n) }
    }

    /** Verhindert, dass dieselbe Frist mehrfach gemeldet wird. */
    fun once(key: String): Boolean {
        if (prefs.contains(key)) return false
        prefs.edit().putBoolean(key, true).apply(); return true
    }

    fun clearMemory() = prefs.edit().clear().apply()

    override fun emit(event: AppEvent) {
        val c = ctx()
        when (event) {
            is AppEvent.NewOrder -> post(NotifType.NEW_ORDER, "order:${event.orderId}", c.getString(R.string.n_new_order), "${event.shop} · ${event.orderNumber}", "order/${event.orderId}")
            is AppEvent.ParcelStatusChanged -> {
                val type = if (event.new == ParcelStatus.DELIVERED) NotifType.DELIVERED else NotifType.SHIPPING_CHANGE
                val title = if (type == NotifType.DELIVERED) c.getString(R.string.n_delivered) else c.getString(R.string.n_shipping_change)
                post(type, "parcel:${event.parcelId}:${event.new}", title, "${event.tracking} · ${c.getString(parcelStatusRes(event.new))}", "parcel/${event.parcelId}")
            }
            is AppEvent.ParcelDelayed -> post(NotifType.DELAYED, "delay:${event.parcelId}", c.getString(R.string.n_delayed), event.tracking, "parcel/${event.parcelId}")
            is AppEvent.PossibleDuplicate -> post(NotifType.DUPLICATE_ORDER, "dup:${event.orderIdA}:${event.orderIdB}", c.getString(R.string.n_duplicate), c.getString(R.string.n_duplicate_text), "duplicates")
            is AppEvent.UnusualOrder -> post(NotifType.UNUSUAL_ORDER, "unusual:${event.orderId}", c.getString(R.string.n_unusual), event.shop, "order/${event.orderId}")
            is AppEvent.RefundReceived -> post(NotifType.REFUND, "refund:${event.refundId}", c.getString(R.string.n_refund), Money.format(event.amountMinor, event.currency, LocaleManager.effectiveLocale(settings.value.language)), "payments")
        }
    }

    companion object {
        fun labelRes(t: NotifType): Int = when (t) {
            NotifType.NEW_ORDER -> R.string.nt_new_order
            NotifType.SHIPPING_CHANGE -> R.string.nt_shipping_change
            NotifType.DELIVERED -> R.string.nt_delivered
            NotifType.PAYMENT_DUE -> R.string.nt_payment_due
            NotifType.RETURN_DEADLINE -> R.string.nt_return_deadline
            NotifType.REFUND -> R.string.nt_refund
            NotifType.DELAYED -> R.string.nt_delayed
            NotifType.UNUSUAL_ORDER -> R.string.nt_unusual
            NotifType.DUPLICATE_ORDER -> R.string.nt_duplicate
            NotifType.MISSING_REFUND -> R.string.nt_missing_refund
            NotifType.SYNC_ERROR -> R.string.nt_sync_error
        }

        fun parcelStatusRes(s: ParcelStatus): Int = when (s) {
            ParcelStatus.UNKNOWN -> R.string.ps_unknown
            ParcelStatus.INFO_RECEIVED -> R.string.ps_info_received
            ParcelStatus.IN_TRANSIT -> R.string.ps_in_transit
            ParcelStatus.OUT_FOR_DELIVERY -> R.string.ps_out_for_delivery
            ParcelStatus.DELIVERED -> R.string.ps_delivered
            ParcelStatus.EXCEPTION -> R.string.ps_exception
            ParcelStatus.RETURNED -> R.string.ps_returned
        }
    }
}
