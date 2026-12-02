package de.einkauf.uebersicht.extensions

import de.einkauf.uebersicht.data.db.ExtensionEntity
import de.einkauf.uebersicht.data.db.MetaDao
import de.einkauf.uebersicht.data.db.OrderStatus
import de.einkauf.uebersicht.domain.CarrierDef
import de.einkauf.uebersicht.domain.ImportTemplate
import de.einkauf.uebersicht.domain.RegexTimeoutException
import de.einkauf.uebersicht.domain.TimeLimitedCharSequence
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Erweiterungen sind rein deklarativ (JSON): Importvorlagen, Versanddienstleister-Definitionen.
 * Sie enthalten keinen ausführbaren Code, haben keinen Netzwerkzugriff und können keine gespeicherten Daten lesen.
 * Jede Fähigkeit muss vom Benutzer einzeln freigegeben werden und wird bei der Verarbeitung erzwungen.
 */
enum class ExtPermission {
    /** Text von Nachrichten lesen, deren Absender zur Vorlage passt (E-Mail, Teilen, Benachrichtigung). */
    READ_IMPORT_TEXT,
    /** Aus dem gelesenen Text Bestellungen (inkl. Positionen) vorschlagen. */
    CREATE_ORDERS,
    /** Aus dem gelesenen Text Sendungsnummern vorschlagen. */
    CREATE_PARCELS,
    /** Aus dem gelesenen Text Zahlungen/Rückerstattungen vorschlagen. */
    CREATE_PAYMENTS,
    /** Eigene Versanddienstleister mit Tracking-Link-Vorlage definieren. */
    ADD_CARRIERS,
}

@Serializable data class StatusRuleDef(val regex: String, val status: String)

@Serializable
data class ShopTemplateDef(
    val shop: String,
    val kind: String = "shop",
    val senderContains: List<String> = emptyList(),
    val orderNumberRegex: String? = null,
    val totalRegex: String? = null,
    val trackingRegex: String? = null,
    val statusRules: List<StatusRuleDef> = emptyList(),
)

@Serializable
data class CarrierTemplateDef(
    val code: String,
    val name: String,
    val trackingUrl: String? = null,
    val numberPattern: String? = null,
    val keywords: List<String> = emptyList(),
)

@Serializable
data class ExtensionManifest(
    val schemaVersion: Int = 1,
    val id: String,
    val name: String,
    val version: String = "1.0",
    val author: String = "",
    val description: String = "",
    val permissions: List<String> = emptyList(),
    val templates: List<ShopTemplateDef> = emptyList(),
    val carriers: List<CarrierTemplateDef> = emptyList(),
)

class ExtensionException(message: String) : Exception(message)

object ExtensionValidator {
    const val MAX_BYTES = 100_000
    private val idRx = Regex("^[a-z0-9][a-z0-9._-]{2,63}$")
    private val codeRx = Regex("^[A-Z0-9_]{2,24}$")
    val json = Json { ignoreUnknownKeys = true }

    private fun checkRegex(rx: String?, what: String) {
        if (rx == null) return
        if (rx.length > 300) throw ExtensionException("$what: Regex zu lang")
        val compiled = try { Regex(rx) } catch (e: Exception) { throw ExtensionException("$what: ungültiger regulärer Ausdruck") }
        // Probelauf gegen pathologische Eingabe
        try { compiled.find(TimeLimitedCharSequence("a".repeat(2000) + "!", System.nanoTime() + 200_000_000L)) } catch (e: RegexTimeoutException) { throw ExtensionException("$what: Regex zu rechenintensiv") }
    }

    fun parse(text: String): ExtensionManifest {
        if (text.toByteArray().size > MAX_BYTES) throw ExtensionException("Datei zu groß")
        val m = try { json.decodeFromString<ExtensionManifest>(text) } catch (e: Exception) { throw ExtensionException("Ungültiges Erweiterungsformat") }
        if (m.schemaVersion != 1) throw ExtensionException("Nicht unterstützte Schema-Version ${m.schemaVersion}")
        if (!idRx.matches(m.id)) throw ExtensionException("Ungültige ID (a-z, 0-9, . _ -, mind. 3 Zeichen)")
        if (m.name.isBlank() || m.name.length > 60) throw ExtensionException("Name fehlt oder zu lang")
        val perms = m.permissions.map { p -> runCatching { ExtPermission.valueOf(p) }.getOrNull() ?: throw ExtensionException("Unbekannte Berechtigung: $p") }
        if (m.templates.size > 20 || m.carriers.size > 20) throw ExtensionException("Zu viele Einträge")
        m.templates.forEach { t ->
            if (t.shop.isBlank()) throw ExtensionException("Vorlage ohne Shop-Namen")
            if (t.senderContains.isEmpty()) throw ExtensionException("Vorlage '${t.shop}' braucht mindestens einen Absender-Filter")
            if (t.kind != "shop" && t.kind != "payment") throw ExtensionException("Unbekannte Vorlagenart ${t.kind}")
            checkRegex(t.orderNumberRegex, t.shop); checkRegex(t.totalRegex, t.shop); checkRegex(t.trackingRegex, t.shop)
            t.statusRules.forEach { r ->
                checkRegex(r.regex, t.shop)
                runCatching { OrderStatus.valueOf(r.status) }.getOrNull() ?: throw ExtensionException("Unbekannter Status ${r.status}")
            }
        }
        m.carriers.forEach { c ->
            if (!codeRx.matches(c.code)) throw ExtensionException("Ungültiger Carrier-Code ${c.code}")
            checkRegex(c.numberPattern, c.name)
            c.trackingUrl?.let { if (!it.startsWith("https://") || "{n}" !in it) throw ExtensionException("Tracking-URL muss mit https:// beginnen und {n} enthalten") }
        }
        if (m.carriers.isNotEmpty() && ExtPermission.ADD_CARRIERS !in perms) throw ExtensionException("Carrier ohne Berechtigung ADD_CARRIERS")
        if (m.templates.isNotEmpty() && ExtPermission.READ_IMPORT_TEXT !in perms) throw ExtensionException("Vorlagen ohne Berechtigung READ_IMPORT_TEXT")
        return m
    }
}

class ExtensionRepository(private val dao: MetaDao, scope: CoroutineScope) {
    private val _all = MutableStateFlow<List<ExtensionEntity>>(emptyList())
    val all: StateFlow<List<ExtensionEntity>> = _all
    init { scope.launch { dao.observeExtensions().collect { _all.value = it } } }

    fun observe() = dao.observeExtensions()

    fun manifestOf(e: ExtensionEntity): ExtensionManifest = ExtensionValidator.json.decodeFromString(e.manifestJson)
    fun grantedOf(e: ExtensionEntity): Set<ExtPermission> =
        runCatching { ExtensionValidator.json.decodeFromString<List<String>>(e.grantedPermissionsJson).map { ExtPermission.valueOf(it) }.toSet() }.getOrDefault(emptySet())

    /** Installiert deaktiviert und ohne Berechtigungen – der Benutzer muss sie ausdrücklich freigeben. */
    suspend fun install(jsonText: String): ExtensionManifest {
        val m = ExtensionValidator.parse(jsonText)
        dao.upsertExtension(ExtensionEntity(id = m.id, manifestJson = jsonText, enabled = false, grantedPermissionsJson = "[]"))
        return m
    }

    suspend fun setGranted(id: String, granted: Set<ExtPermission>) {
        val e = dao.getExtension(id) ?: return
        val allowed = manifestOf(e).permissions.map { ExtPermission.valueOf(it) }.toSet()
        val g = granted.intersect(allowed)
        dao.upsertExtension(e.copy(grantedPermissionsJson = ExtensionValidator.json.encodeToString(g.map { it.name }), enabled = e.enabled && g.isNotEmpty()))
    }

    suspend fun setEnabled(id: String, enabled: Boolean) {
        val e = dao.getExtension(id) ?: return
        if (enabled && grantedOf(e).isEmpty()) throw ExtensionException("Erst Berechtigungen freigeben")
        dao.upsertExtension(e.copy(enabled = enabled))
    }

    suspend fun uninstall(id: String) = dao.deleteExtension(id)

    fun templates(): List<ImportTemplate> = _all.value.filter { it.enabled }.flatMap { e ->
        val g = grantedOf(e)
        if (ExtPermission.READ_IMPORT_TEXT !in g) return@flatMap emptyList()
        val allow = g.map { it.name }.toSet()
        manifestOf(e).templates.map { t ->
            ImportTemplate(
                id = e.id, shop = t.shop, kind = t.kind, senderContains = t.senderContains, orderNumberRegex = t.orderNumberRegex,
                totalRegex = t.totalRegex, trackingRegex = t.trackingRegex, allow = allow,
                statusRules = t.statusRules.map { it.regex to OrderStatus.valueOf(it.status) },
            )
        }
    }

    fun carriers(): List<CarrierDef> = _all.value.filter { it.enabled && ExtPermission.ADD_CARRIERS in grantedOf(it) }.flatMap { e ->
        manifestOf(e).carriers.map { c ->
            CarrierDef(c.code, c.name, c.trackingUrl, listOfNotNull(c.numberPattern?.let { Regex(it) }), c.keywords)
        }
    }
}
