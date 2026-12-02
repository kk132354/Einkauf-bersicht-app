package de.einkauf.uebersicht

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import de.einkauf.uebersicht.core.LocaleManager
import de.einkauf.uebersicht.core.Settings
import de.einkauf.uebersicht.domain.RawMessage
import de.einkauf.uebersicht.ui.*
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var pendingRoute by mutableStateOf<String?>(null)
    private val container get() = (application as App).container

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleManager.wrap(newBase, Settings(newBase).value.language))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handle(intent)
        val c = container
        val startLanguage = c.settings.value.language
        setContent {
            val data = remember { AppData(c) }
            val settings by c.settings.state.collectAsState()
            // Sprache geändert → Activity neu erstellen, damit alle Texte in der neuen Sprache erscheinen.
            LaunchedEffect(settings.language) { if (settings.language != startLanguage) recreate() }
            CompositionLocalProvider(LocalContainer provides c, LocalData provides data, LocalAppLocale provides LocaleManager.effectiveLocale(settings.language)) {
                EinkaufTheme(settings.theme) {
                    AppRoot(pendingRoute, { pendingRoute = null }, onWiped = { recreate() })
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    /** Benachrichtigungs-Ziel oder Android-„Teilen“. Geteilte Inhalte landen im Import-Eingang bzw. bei den Dokumenten – nie direkt in den Bestellungen. */
    private fun handle(i: Intent?) {
        i ?: return
        i.getStringExtra(EXTRA_ROUTE)?.let { pendingRoute = it; i.removeExtra(EXTRA_ROUTE) }
        val c = container
        when (i.action) {
            Intent.ACTION_SEND -> {
                val uri: Uri? = if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java) else @Suppress("DEPRECATION") i.getParcelableExtra(Intent.EXTRA_STREAM)
                if (uri != null) importUris(listOf(uri))
                else i.getStringExtra(Intent.EXTRA_TEXT)?.takeIf { it.isNotBlank() }?.let { text ->
                    val subject = i.getStringExtra(Intent.EXTRA_SUBJECT).orEmpty()
                    c.scope.launch { runCatching { c.candidates.ingest(RawMessage(subject = subject, body = text, dateMillis = System.currentTimeMillis()), "share", null, null, autoApply = false) }
                        .onFailure { c.log.error("share", "Geteilter Text konnte nicht verarbeitet werden", it) } }
                    pendingRoute = "imports"
                }
                i.action = null
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val uris: List<Uri> = (if (Build.VERSION.SDK_INT >= 33) i.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java) else @Suppress("DEPRECATION") i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)).orEmpty()
                importUris(uris); i.action = null
            }
        }
    }

    private fun importUris(uris: List<Uri>) {
        val c = container
        c.scope.launch {
            var last: Long? = null
            for (u in uris) runCatching { c.documents.importUri(u, from = "share") }.onSuccess { last = it.id }.onFailure { c.log.error("share", "Geteilte Datei konnte nicht importiert werden", it) }
            last?.let { pendingRoute = if (uris.size == 1) "document/$it" else "documents" }
        }
    }

    companion object { const val EXTRA_ROUTE = "route" }
}
