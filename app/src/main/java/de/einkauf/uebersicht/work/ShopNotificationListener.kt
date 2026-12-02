package de.einkauf.uebersicht.work

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import de.einkauf.uebersicht.App
import de.einkauf.uebersicht.core.Integrations
import de.einkauf.uebersicht.domain.RawMessage
import kotlinx.coroutines.launch

/**
 * Liest Benachrichtigungen ausgewählter Shop-/Versand-Apps, wenn der Benutzer die Integration aktiviert UND in den
 * Android-Einstellungen den „Benachrichtigungszugriff“ erteilt hat. Erkannte Inhalte landen nur im Import-Eingang –
 * übernommen wird erst nach Bestätigung. Alle anderen Benachrichtigungen werden sofort verworfen.
 */
class ShopNotificationListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val c = (applicationContext as App).container
        val s = c.settings.value
        if (!s.isEnabled(Integrations.NOTIFICATION_LISTENER)) return
        if (sbn.packageName !in s.listenerPackages) return
        val extras = sbn.notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()
        if (title.isBlank() && text.isBlank()) return
        val msg = RawMessage(from = sbn.packageName, subject = title, body = text, dateMillis = sbn.postTime, messageId = "notif:${sbn.packageName}:${sbn.postTime}:${(title + text).hashCode()}")
        c.scope.launch {
            runCatching { c.candidates.ingest(msg, "notification", Integrations.NOTIFICATION_LISTENER, null, autoApply = false, storeUnparsed = false) }
                .onFailure { c.log.error("notification", "Benachrichtigung konnte nicht verarbeitet werden", it, Integrations.NOTIFICATION_LISTENER) }
        }
    }
}
