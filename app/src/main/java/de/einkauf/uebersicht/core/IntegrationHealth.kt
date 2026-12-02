package de.einkauf.uebersicht.core

import android.content.Context
import de.einkauf.uebersicht.connectors.ConnectorException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class Health(
    val lastSuccessAt: Long? = null,
    val lastError: String? = null,
    val lastErrorAt: Long? = null,
    val consecutiveFailures: Int = 0,
    /** Dauerhafter Fehler (abgelaufener Schlüssel, nicht mehr unterstützte Schnittstelle) – Benutzer muss eingreifen. */
    val permanent: Boolean = false,
    val kind: String? = null,
) {
    /** Nach 3 aufeinanderfolgenden Fehlschlägen gilt der Dienst als dauerhaft nicht erreichbar. */
    val unreachable: Boolean get() = permanent || consecutiveFailures >= 3
}

/** Merkt sich pro Integration Erfolg/Fehler, damit Fehler sichtbar werden und nur bei dauerhaften Problemen benachrichtigt wird. */
class IntegrationHealth(context: Context) {
    private val prefs = context.getSharedPreferences("integration_health", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(load())
    val state: StateFlow<Map<String, Health>> = _state

    private fun load(): Map<String, Health> = Integrations.all.associateWith { id ->
        Health(
            lastSuccessAt = if (prefs.contains("$id.ok")) prefs.getLong("$id.ok", 0) else null,
            lastError = prefs.getString("$id.err", null),
            lastErrorAt = if (prefs.contains("$id.errAt")) prefs.getLong("$id.errAt", 0) else null,
            consecutiveFailures = prefs.getInt("$id.fails", 0),
            permanent = prefs.getBoolean("$id.perm", false),
            kind = prefs.getString("$id.kind", null),
        )
    }

    fun get(id: String): Health = _state.value[id] ?: Health()

    fun success(id: String) {
        prefs.edit().putLong("$id.ok", System.currentTimeMillis()).putInt("$id.fails", 0).putBoolean("$id.perm", false).remove("$id.err").remove("$id.errAt").remove("$id.kind").apply()
        _state.value = load()
    }

    /** Gibt true zurück, wenn der Dienst durch diesen Fehler neu als „dauerhaft gestört“ gilt (→ einmal benachrichtigen). */
    fun failure(id: String, e: ConnectorException): Boolean {
        val before = get(id)
        val permanent = e.kind == ConnectorException.Kind.AUTH || e.kind == ConnectorException.Kind.UNSUPPORTED
        val fails = before.consecutiveFailures + 1
        prefs.edit().putInt("$id.fails", fails).putString("$id.err", e.message).putLong("$id.errAt", System.currentTimeMillis()).putBoolean("$id.perm", permanent).putString("$id.kind", e.kind.name).apply()
        _state.value = load()
        val after = get(id)
        return !before.unreachable && after.unreachable
    }

    fun reset(id: String) {
        prefs.edit().remove("$id.ok").remove("$id.err").remove("$id.errAt").remove("$id.fails").remove("$id.perm").remove("$id.kind").apply()
        _state.value = load()
    }

    fun clearAll() { prefs.edit().clear().apply(); _state.value = load() }
}
