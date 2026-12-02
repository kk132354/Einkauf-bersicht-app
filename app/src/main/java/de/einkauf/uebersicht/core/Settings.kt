package de.einkauf.uebersicht.core

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

enum class ThemeMode { LIGHT, DARK, SYSTEM }

enum class DashboardCard { RECENT_ORDERS, OPEN_PAYMENTS, PARCELS_IN_TRANSIT, RETURN_DEADLINES, LATEST_REFUNDS, NEW_IMPORTS }

enum class NotifType {
    NEW_ORDER, SHIPPING_CHANGE, DELIVERED, PAYMENT_DUE, RETURN_DEADLINE, REFUND, DELAYED, UNUSUAL_ORDER, DUPLICATE_ORDER, MISSING_REFUND, SYNC_ERROR
}

/** Einzeln aktivierbare Verbindungen. Standardmäßig ist alles deaktiviert. */
object Integrations {
    const val EMAIL = "email"
    const val NOTIFICATION_LISTENER = "notification_listener"
    const val DHL_API = "dhl_api"
    const val TRACK17 = "track17"
    const val ECB_RATES = "ecb_rates"
    val all = listOf(EMAIL, NOTIFICATION_LISTENER, DHL_API, TRACK17, ECB_RATES)
}

data class SettingsState(
    val theme: ThemeMode = ThemeMode.LIGHT,
    /** "system", "de" oder "en" */
    val language: String = "system",
    val enabledIntegrations: Set<String> = emptySet(),
    val enabledNotifications: Set<NotifType> = NotifType.values().toSet(),
    val dashboardOrder: List<DashboardCard> = DashboardCard.values().toList(),
    val dashboardHidden: Set<DashboardCard> = emptySet(),
    val defaultReturnDays: Int = 14,
    val returnDaysByShop: Map<String, Int> = emptyMap(),
    val syncIntervalHours: Int = 12,
    val loadRemoteImages: Boolean = false,
    val listenerPackages: Set<String> = defaultListenerPackages,
    val paymentReminderDays: Int = 3,
    val returnReminderDays: Int = 3,
    val unusualThresholdMinor: Long? = null,
    val onboardingDone: Boolean = false,
    val viewModes: Map<String, String> = emptyMap(),
    val lastSyncAt: Long? = null,
    val extensionsEnabled: Boolean = true,
) {
    fun returnDaysFor(shop: String): Int = returnDaysByShop[shop] ?: defaultReturnDays
    fun isEnabled(id: String) = id in enabledIntegrations

    companion object {
        /** Standard-App-Pakete, deren Benachrichtigungen (nur wenn aktiviert) gelesen werden dürfen. In den Einstellungen änderbar. */
        val defaultListenerPackages = setOf("com.einnovation.temu", "com.zzkko", "com.myklarnamobile", "de.dhl.paket", "de.dpd.pickup")
    }
}

class Settings(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val _state = MutableStateFlow(load())
    val state: StateFlow<SettingsState> = _state.asStateFlow()
    val value: SettingsState get() = _state.value

    private fun <T : Enum<T>> parseEnums(raw: String?, parse: (String) -> T?): List<T>? =
        raw?.split(',')?.filter { it.isNotBlank() }?.mapNotNull(parse)

    private fun load(): SettingsState {
        val d = SettingsState()
        val order = parseEnums(prefs.getString("dashboardOrder", null)) { runCatching { DashboardCard.valueOf(it) }.getOrNull() }
            ?.let { saved -> saved + DashboardCard.values().filter { it !in saved } } ?: d.dashboardOrder
        return SettingsState(
            theme = runCatching { ThemeMode.valueOf(prefs.getString("theme", null) ?: "") }.getOrDefault(d.theme),
            language = prefs.getString("language", d.language) ?: d.language,
            enabledIntegrations = prefs.getStringSet("integrations", emptySet()) ?: emptySet(),
            enabledNotifications = prefs.getString("notifs", null)?.let { raw ->
                parseEnums(raw) { runCatching { NotifType.valueOf(it) }.getOrNull() }?.toSet()
            } ?: d.enabledNotifications,
            dashboardOrder = order,
            dashboardHidden = parseEnums(prefs.getString("dashboardHidden", null)) { runCatching { DashboardCard.valueOf(it) }.getOrNull() }?.toSet() ?: emptySet(),
            defaultReturnDays = prefs.getInt("defaultReturnDays", d.defaultReturnDays),
            returnDaysByShop = prefs.getString("returnDaysByShop", null)?.let { runCatching { json.decodeFromString<Map<String, Int>>(it) }.getOrNull() } ?: emptyMap(),
            syncIntervalHours = prefs.getInt("syncIntervalHours", d.syncIntervalHours),
            loadRemoteImages = prefs.getBoolean("loadRemoteImages", false),
            listenerPackages = prefs.getStringSet("listenerPackages", null) ?: d.listenerPackages,
            paymentReminderDays = prefs.getInt("paymentReminderDays", d.paymentReminderDays),
            returnReminderDays = prefs.getInt("returnReminderDays", d.returnReminderDays),
            unusualThresholdMinor = if (prefs.contains("unusualThreshold")) prefs.getLong("unusualThreshold", 0) else null,
            onboardingDone = prefs.getBoolean("onboardingDone", false),
            viewModes = prefs.getString("viewModes", null)?.let { runCatching { json.decodeFromString<Map<String, String>>(it) }.getOrNull() } ?: emptyMap(),
            lastSyncAt = if (prefs.contains("lastSyncAt")) prefs.getLong("lastSyncAt", 0) else null,
            extensionsEnabled = prefs.getBoolean("extensionsEnabled", true),
        )
    }

    private fun update(block: SettingsState.() -> SettingsState, persist: SharedPreferences.Editor.(SettingsState) -> Unit) {
        val next = _state.value.block()
        prefs.edit().also { it.persist(next) }.apply()
        _state.value = next
    }

    fun setTheme(t: ThemeMode) = update({ copy(theme = t) }) { putString("theme", it.theme.name) }
    fun setLanguage(l: String) = update({ copy(language = l) }) { putString("language", l) }
    fun setIntegration(id: String, on: Boolean) = update({ copy(enabledIntegrations = if (on) enabledIntegrations + id else enabledIntegrations - id) }) { putStringSet("integrations", it.enabledIntegrations) }
    fun setNotification(t: NotifType, on: Boolean) = update({ copy(enabledNotifications = if (on) enabledNotifications + t else enabledNotifications - t) }) { putString("notifs", it.enabledNotifications.joinToString(",") { n -> n.name }) }
    fun setDashboard(order: List<DashboardCard>, hidden: Set<DashboardCard>) = update({ copy(dashboardOrder = order, dashboardHidden = hidden) }) {
        putString("dashboardOrder", it.dashboardOrder.joinToString(",") { c -> c.name }); putString("dashboardHidden", it.dashboardHidden.joinToString(",") { c -> c.name })
    }
    fun setDefaultReturnDays(d: Int) = update({ copy(defaultReturnDays = d) }) { putInt("defaultReturnDays", d) }
    fun setReturnDaysForShop(shop: String, days: Int?) = update({ copy(returnDaysByShop = if (days == null) returnDaysByShop - shop else returnDaysByShop + (shop to days)) }) { putString("returnDaysByShop", json.encodeToString(it.returnDaysByShop)) }
    fun setSyncInterval(h: Int) = update({ copy(syncIntervalHours = h) }) { putInt("syncIntervalHours", h) }
    fun setLoadRemoteImages(b: Boolean) = update({ copy(loadRemoteImages = b) }) { putBoolean("loadRemoteImages", b) }
    fun setListenerPackages(p: Set<String>) = update({ copy(listenerPackages = p) }) { putStringSet("listenerPackages", it.listenerPackages) }
    fun setPaymentReminderDays(d: Int) = update({ copy(paymentReminderDays = d) }) { putInt("paymentReminderDays", d) }
    fun setReturnReminderDays(d: Int) = update({ copy(returnReminderDays = d) }) { putInt("returnReminderDays", d) }
    fun setUnusualThreshold(v: Long?) = update({ copy(unusualThresholdMinor = v) }) { if (it.unusualThresholdMinor == null) remove("unusualThreshold") else putLong("unusualThreshold", it.unusualThresholdMinor) }
    fun setOnboardingDone(b: Boolean) = update({ copy(onboardingDone = b) }) { putBoolean("onboardingDone", b) }
    fun setViewMode(screen: String, mode: String) = update({ copy(viewModes = viewModes + (screen to mode)) }) { putString("viewModes", json.encodeToString(it.viewModes)) }
    fun setLastSync(t: Long) = update({ copy(lastSyncAt = t) }) { putLong("lastSyncAt", t) }
    fun setExtensionsEnabled(b: Boolean) = update({ copy(extensionsEnabled = b) }) { putBoolean("extensionsEnabled", b) }

    /** Setzt alle Einstellungen zurück (bei „Alle Daten löschen“). */
    fun clearAll() {
        prefs.edit().clear().apply()
        _state.value = load()
    }
}

/** Verschlüsselte Zugangsdaten (API-Schlüssel, Mail-Passwörter). */
class Secrets(context: Context, private val box: SecretBox) {
    private val prefs = context.getSharedPreferences("secrets", Context.MODE_PRIVATE)
    fun get(name: String): String? = prefs.getString(name, null)?.let { box.decrypt(it) }
    fun has(name: String): Boolean = prefs.contains(name)
    fun set(name: String, value: String?) {
        if (value.isNullOrEmpty()) prefs.edit().remove(name).apply() else prefs.edit().putString(name, box.encrypt(value)).apply()
    }
    fun clearAll() = prefs.edit().clear().apply()
}

@Serializable
data class Mailbox(
    val id: String,
    val label: String,
    val host: String,
    val port: Int = 993,
    val username: String,
    val folder: String = "INBOX",
    val enabled: Boolean = true,
    /** Nur Nachrichten dieser Absender/Domains importieren (leer = Standardliste bekannter Shops/Dienste). */
    val senderFilters: List<String> = emptyList(),
    val lastImportAt: Long? = null,
)

class MailboxStore(context: Context) {
    private val prefs = context.getSharedPreferences("mailboxes", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val _boxes = MutableStateFlow(load())
    val boxes: StateFlow<List<Mailbox>> = _boxes.asStateFlow()

    private fun load(): List<Mailbox> =
        prefs.getString("list", null)?.let { runCatching { json.decodeFromString<List<Mailbox>>(it) }.getOrNull() } ?: emptyList()

    private fun save(list: List<Mailbox>) {
        prefs.edit().putString("list", json.encodeToString(list)).apply()
        _boxes.value = list
    }

    fun upsert(m: Mailbox) = save(_boxes.value.filter { it.id != m.id } + m)
    fun remove(id: String) = save(_boxes.value.filter { it.id != id })
    fun get(id: String) = _boxes.value.firstOrNull { it.id == id }
    fun clearAll() = save(emptyList())
}
