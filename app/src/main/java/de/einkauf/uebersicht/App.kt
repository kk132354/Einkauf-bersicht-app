package de.einkauf.uebersicht

import android.app.Application
import android.content.Context
import de.einkauf.uebersicht.backup.BackupManager
import de.einkauf.uebersicht.backup.ExportManager
import de.einkauf.uebersicht.connectors.DefaultHttpClient
import de.einkauf.uebersicht.connectors.EcbRates
import de.einkauf.uebersicht.core.*
import de.einkauf.uebersicht.data.db.AppDatabase
import de.einkauf.uebersicht.data.repo.*
import de.einkauf.uebersicht.extensions.ExtensionRepository
import de.einkauf.uebersicht.work.Notifier
import de.einkauf.uebersicht.work.Scheduler
import de.einkauf.uebersicht.work.SyncEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File

/** Einfacher Service-Locator (kein DI-Framework nötig). */
class AppContainer(val app: Context, engineOverride: TextExtractionEngine? = null, dbOverride: AppDatabase? = null) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings = Settings(app)
    val secrets = Secrets(app, KeystoreSecretBox())
    val mailboxes = MailboxStore(app)
    val health = IntegrationHealth(app)
    val db: AppDatabase = dbOverride ?: AppDatabase.build(app)
    val log = ErrorLogger(db.meta())
    val notifier = Notifier(app, settings)
    private val ctx = RepoContext(db, Audit(db.meta()), FxService(db.meta()), notifier)
    val extensions = ExtensionRepository(db.meta(), scope)

    val orders = OrderRepository(ctx)
    val parcels = ParcelRepository(ctx, orders) { extensions.carriers() }
    val payments = PaymentRepository(ctx, orders)
    val returns = ReturnRepository(ctx, orders, payments, settings)
    val importer = ImportService(ctx, orders, parcels, payments)
    val candidates = CandidateRepository(ctx, importer, log, { extensions.templates() }, { extensions.carriers() })
    val conflicts = ConflictRepository(ctx, orders)
    val history = HistoryRepository(ctx)
    val org = OrganizationRepository(ctx)
    val documents = DocumentRepository(app, ctx, engineOverride ?: MlKitTextEngine(app), log)

    val backups = BackupManager(app, db)
    val exports = ExportManager(app, backups)
    val sync = SyncEngine(settings, secrets, mailboxes, health, parcels, candidates, log, notifier, ecb = EcbRates(DefaultHttpClient, db.meta()))
    val scheduler = Scheduler(app, this)
    /** String in der gewählten App-Sprache (auch außerhalb von Compose). */
    fun str(@androidx.annotation.StringRes id: Int, vararg args: Any): String = LocaleManager.wrap(app, settings.value.language).getString(id, *args)
    val imageDir: File get() = File(app.filesDir, "images").also { it.mkdirs() }

    /** „Alle App-Daten löschen“: Datenbank, Dateien, Einstellungen, Zugangsdaten, Hintergrundjobs. */
    suspend fun wipeAll() {
        scheduler.cancelAll()
        db.clearAllTables()
        listOf("documents", "images", "backups").forEach { File(app.filesDir, it).deleteRecursively() }
        settings.clearAll(); secrets.clearAll(); mailboxes.clearAll(); health.clearAll(); notifier.clearMemory()
    }
}

class App : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.notifier.createChannels()
        container.scheduler.reschedule()
    }
}
