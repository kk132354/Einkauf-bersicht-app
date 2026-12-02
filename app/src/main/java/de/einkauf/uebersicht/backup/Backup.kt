package de.einkauf.uebersicht.backup

import android.content.Context
import androidx.room.withTransaction
import de.einkauf.uebersicht.data.db.*
import de.einkauf.uebersicht.data.repo.AppJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Datenbereiche, die einzeln gesichert und wiederhergestellt werden können. */
enum class BackupArea { ORDERS, PARCELS, PAYMENTS, RETURNS, DOCUMENTS, ORGANIZATION, HISTORY, IMPORTS, EXTENSIONS, RATES }

@Serializable
data class BackupData(
    val orders: List<OrderEntity> = emptyList(), val products: List<ProductEntity> = emptyList(), val items: List<OrderItemEntity> = emptyList(),
    val parcels: List<ParcelEntity> = emptyList(), val parcelEvents: List<ParcelEventEntity> = emptyList(),
    val payments: List<PaymentEntity> = emptyList(), val refunds: List<RefundEntity> = emptyList(),
    val returns: List<ReturnEntity> = emptyList(),
    val documents: List<DocumentEntity> = emptyList(), val documentFields: List<DocumentFieldEntity> = emptyList(),
    val accounts: List<AccountEntity> = emptyList(), val tags: List<TagEntity> = emptyList(), val orderTags: List<OrderTagEntity> = emptyList(),
    val collections: List<CollectionEntity> = emptyList(), val collectionOrders: List<CollectionOrderEntity> = emptyList(), val savedViews: List<SavedViewEntity> = emptyList(),
    val provenance: List<ProvenanceEntity> = emptyList(), val conflicts: List<ConflictEntity> = emptyList(), val changeLog: List<ChangeLogEntity> = emptyList(),
    val dismissals: List<DuplicateDismissalEntity> = emptyList(),
    val candidates: List<ImportCandidateEntity> = emptyList(),
    val extensions: List<ExtensionEntity> = emptyList(),
    val rates: List<ExchangeRateEntity> = emptyList(),
)

@Serializable
data class BackupManifest(
    val format: Int = 1,
    val dbVersion: Int,
    val createdAt: Long,
    val areas: List<String>,
    val counts: Map<String, Int>,
)

@Serializable
data class BackupFile(val manifest: BackupManifest, val data: BackupData)

class BackupException(message: String) : Exception(message)

class BackupManager(private val context: Context, private val db: AppDatabase) {
    private val dao get() = db.backup()
    val localDir: File get() = File(context.filesDir, "backups").also { it.mkdirs() }
    val documentsDir: File get() = File(context.filesDir, "documents").also { it.mkdirs() }

    suspend fun snapshot(areas: Set<BackupArea>): BackupData {
        fun <T> If(a: BackupArea, f: suspend () -> List<T>): suspend () -> List<T> = { if (a in areas) f() else emptyList() }
        return BackupData(
            orders = If(BackupArea.ORDERS) { dao.orders() }(), products = If(BackupArea.ORDERS) { dao.products() }(), items = If(BackupArea.ORDERS) { dao.items() }(),
            parcels = If(BackupArea.PARCELS) { dao.parcels() }(), parcelEvents = If(BackupArea.PARCELS) { dao.parcelEvents() }(),
            payments = If(BackupArea.PAYMENTS) { dao.payments() }(), refunds = If(BackupArea.PAYMENTS) { dao.refunds() }(),
            returns = If(BackupArea.RETURNS) { dao.returns() }(),
            documents = If(BackupArea.DOCUMENTS) { dao.documents() }(), documentFields = If(BackupArea.DOCUMENTS) { dao.documentFields() }(),
            accounts = If(BackupArea.ORGANIZATION) { dao.accounts() }(), tags = If(BackupArea.ORGANIZATION) { dao.tags() }(), orderTags = If(BackupArea.ORGANIZATION) { dao.orderTags() }(),
            collections = If(BackupArea.ORGANIZATION) { dao.collections() }(), collectionOrders = If(BackupArea.ORGANIZATION) { dao.collectionOrders() }(), savedViews = If(BackupArea.ORGANIZATION) { dao.savedViews() }(),
            provenance = If(BackupArea.HISTORY) { dao.provenance() }(), conflicts = If(BackupArea.HISTORY) { dao.conflicts() }(), changeLog = If(BackupArea.HISTORY) { dao.changeLog() }(),
            dismissals = If(BackupArea.HISTORY) { dao.dismissals() }(),
            candidates = If(BackupArea.IMPORTS) { dao.candidates() }(),
            extensions = If(BackupArea.EXTENSIONS) { dao.extensions() }(),
            rates = If(BackupArea.RATES) { dao.rates() }(),
        )
    }

    private fun counts(d: BackupData) = mapOf(
        "orders" to d.orders.size, "items" to d.items.size, "parcels" to d.parcels.size, "payments" to d.payments.size, "refunds" to d.refunds.size,
        "returns" to d.returns.size, "documents" to d.documents.size, "tags" to d.tags.size, "accounts" to d.accounts.size,
    )

    /** Schreibt ein ZIP: backup.json + Dokumentdateien (bei Bereich DOCUMENTS) + Produktbilder (bei ORDERS). */
    suspend fun createBackup(areas: Set<BackupArea>, out: OutputStream, extra: ((ZipOutputStream, BackupData) -> Unit)? = null): BackupManifest = withContext(Dispatchers.IO) {
        val data = snapshot(areas)
        val manifest = BackupManifest(dbVersion = 1, createdAt = System.currentTimeMillis(), areas = areas.map { it.name }, counts = counts(data))
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("backup.json"))
            zip.write(AppJson.encodeToString(BackupFile(manifest, data)).toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            if (BackupArea.DOCUMENTS in areas) data.documents.forEach { d -> addFile(zip, "documents/${d.filePath}", File(documentsDir, d.filePath)) }
            if (BackupArea.ORDERS in areas) data.products.forEach { p -> p.imageUri?.takeIf { it.startsWith("images/") }?.let { addFile(zip, it, File(context.filesDir, it)) } }
            extra?.invoke(zip, data)
        }
        manifest
    }

    private fun addFile(zip: ZipOutputStream, name: String, f: File) {
        if (!f.exists()) return
        zip.putNextEntry(ZipEntry(name)); f.inputStream().use { it.copyTo(zip) }; zip.closeEntry()
    }

    suspend fun createLocalBackup(areas: Set<BackupArea> = BackupArea.values().toSet(), prefix: String = "backup"): File = withContext(Dispatchers.IO) {
        val f = File(localDir, "$prefix-${System.currentTimeMillis()}.zip")
        f.outputStream().use { createBackup(areas, it) }
        f
    }

    fun localBackups(): List<File> = localDir.listFiles { f -> f.extension == "zip" }?.sortedByDescending { it.lastModified() } ?: emptyList()

    /** Liest die Inhaltsangabe einer Sicherung, ohne etwas zu verändern. */
    suspend fun inspect(input: InputStream): BackupManifest = withContext(Dispatchers.IO) { readBackupFile(input).manifest }

    private fun readBackupFile(input: InputStream): BackupFile {
        ZipInputStream(input).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                if (e.name == "backup.json") {
                    val text = zip.readBytes().toString(Charsets.UTF_8)
                    val bf = try { AppJson.decodeFromString<BackupFile>(text) } catch (ex: Exception) { throw BackupException("Sicherung beschädigt oder nicht lesbar") }
                    if (bf.manifest.format != 1) throw BackupException("Unbekanntes Sicherungsformat ${bf.manifest.format}")
                    if (bf.manifest.dbVersion > 1) throw BackupException("Sicherung stammt aus einer neueren App-Version")
                    return bf
                }
            }
        }
        throw BackupException("backup.json fehlt – keine gültige Sicherung")
    }

    /**
     * Stellt die gewählten Bereiche wieder her. Davor wird automatisch eine Sicherung des aktuellen Stands angelegt.
     * [openInput] wird zweimal aufgerufen (Daten, Dateien).
     */
    suspend fun restore(areas: Set<BackupArea>, openInput: () -> InputStream): Int = withContext(Dispatchers.IO) {
        val bf = openInput().use { readBackupFile(it) }
        val available = bf.manifest.areas.mapNotNull { runCatching { BackupArea.valueOf(it) }.getOrNull() }.toSet()
        val selected = areas.intersect(available)
        if (selected.isEmpty()) throw BackupException("Keine der gewählten Bereiche ist in der Sicherung enthalten")
        createLocalBackup(prefix = "vor-wiederherstellung")
        val d = bf.data
        db.withTransaction {
            val b = dao
            if (BackupArea.ORDERS in selected) { b.clearItems(); b.clearProducts(); b.clearOrders(); b.putOrders(d.orders); b.putProducts(d.products); b.putItems(d.items) }
            if (BackupArea.PARCELS in selected) { b.clearParcelEvents(); b.clearParcels(); b.putParcels(d.parcels); b.putParcelEvents(d.parcelEvents) }
            if (BackupArea.PAYMENTS in selected) { b.clearRefunds(); b.clearPayments(); b.putPayments(d.payments); b.putRefunds(d.refunds) }
            if (BackupArea.RETURNS in selected) { b.clearReturns(); b.putReturns(d.returns) }
            if (BackupArea.DOCUMENTS in selected) { b.clearDocumentFields(); b.clearDocuments(); b.putDocuments(d.documents); b.putDocumentFields(d.documentFields) }
            if (BackupArea.ORGANIZATION in selected) {
                b.clearOrderTags(); b.clearTags(); b.clearCollectionOrders(); b.clearCollections(); b.clearSavedViews(); b.clearAccounts()
                b.putAccounts(d.accounts); b.putTags(d.tags); b.putOrderTags(d.orderTags); b.putCollections(d.collections); b.putCollectionOrders(d.collectionOrders); b.putSavedViews(d.savedViews)
            }
            if (BackupArea.HISTORY in selected) { b.clearProvenance(); b.clearConflicts(); b.clearChangeLog(); b.clearDismissals(); b.putProvenance(d.provenance); b.putConflicts(d.conflicts); b.putChangeLog(d.changeLog); b.putDismissals(d.dismissals) }
            if (BackupArea.IMPORTS in selected) { b.clearCandidates(); b.putCandidates(d.candidates) }
            if (BackupArea.EXTENSIONS in selected) { b.clearExtensions(); b.putExtensions(d.extensions) }
            if (BackupArea.RATES in selected) { b.clearRates(); b.putRates(d.rates) }
        }
        // Dateien (nur eigene Pfade, Zip-Slip-sicher)
        openInput().use { input ->
            ZipInputStream(input).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    val wanted = (BackupArea.DOCUMENTS in selected && e.name.startsWith("documents/")) || (BackupArea.ORDERS in selected && e.name.startsWith("images/"))
                    if (!wanted || e.isDirectory) continue
                    val target = File(context.filesDir, e.name).canonicalFile
                    if (!target.path.startsWith(context.filesDir.canonicalPath + File.separator)) continue
                    target.parentFile?.mkdirs()
                    target.outputStream().use { zip.copyTo(it) }
                }
            }
        }
        selected.size
    }

    /** Prüft die Datenbank auf Fehler. Leere Liste = in Ordnung. */
    suspend fun checkDatabase(): List<String> = withContext(Dispatchers.IO) {
        val r = db.integrityCheck()
        if (r == listOf("ok")) emptyList() else r
    }
}
