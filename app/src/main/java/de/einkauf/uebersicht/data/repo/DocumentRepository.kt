package de.einkauf.uebersicht.data.repo

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import de.einkauf.uebersicht.core.ErrorLogger
import de.einkauf.uebersicht.data.db.*
import de.einkauf.uebersicht.domain.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.UUID

data class OcrOutput(val text: String, val confidence: Float?)

/** Liest Text aus Bildern/PDFs/Textdateien (OCR). Austauschbar für Tests. */
fun interface TextExtractionEngine { suspend fun extract(file: File, mime: String): OcrOutput }

data class ImportedDocument(val id: Long, val duplicate: Boolean)

class DocumentRepository(
    private val context: Context,
    private val c: RepoContext,
    private val engine: TextExtractionEngine,
    private val log: ErrorLogger,
) {
    private val dao = c.db.documents()
    val dir: File get() = File(context.filesDir, "documents").also { it.mkdirs() }

    fun observeAll() = dao.observeAll()
    fun observe(id: Long) = dao.observe(id)
    fun observeForOrder(orderId: Long) = dao.observeForOrder(orderId)
    fun observeFields(id: Long) = dao.observeFields(id)
    fun observeDeleted() = dao.observeDeleted()
    suspend fun searchIds(q: String): Set<Long> = if (q.isBlank()) emptySet() else dao.searchIds("%${q.trim()}%").toSet()
    suspend fun get(id: Long) = dao.get(id)
    fun fileOf(d: DocumentEntity) = File(dir, d.filePath)

    private fun queryName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()

    /** Kopiert die Originaldatei unverändert in den privaten App-Speicher und startet die Analyse. */
    suspend fun importUri(uri: Uri, orderId: Long? = null, type: DocumentType? = null, from: String = "file", analyze: Boolean = true): ImportedDocument = withContext(Dispatchers.IO) {
        val name = queryName(uri) ?: uri.lastPathSegment ?: "document"
        val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
        val ext = name.substringAfterLast('.', "").take(8).ifBlank { when { mime.contains("pdf") -> "pdf"; mime.startsWith("image/") -> mime.substringAfter('/'); else -> "bin" } }
        val stored = File(dir, UUID.randomUUID().toString() + "." + ext.replace(Regex("[^A-Za-z0-9]"), ""))
        val md = MessageDigest.getInstance("SHA-256")
        context.contentResolver.openInputStream(uri)!!.use { input ->
            stored.outputStream().use { out ->
                val buf = ByteArray(16 * 1024)
                while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n); out.write(buf, 0, n) }
            }
        }
        val sha = md.digest().joinToString("") { "%02x".format(it) }
        dao.findBySha(sha)?.let { stored.delete(); return@withContext ImportedDocument(it.id, true) }
        val doc = DocumentEntity(orderId = orderId, type = type ?: DocumentType.OTHER, title = name.substringBeforeLast('.'), fileName = name, mime = mime, filePath = stored.name, sha256 = sha,
            assignStatus = if (orderId != null) AssignStatus.MANUAL else AssignStatus.UNASSIGNED, importedFrom = from)
        val id = dao.insert(doc)
        c.audit.record<DocumentEntity>("document", id, "CREATE", null, doc.copy(id = id), "Dokument ${doc.fileName} importiert")
        if (analyze) analyzeDocument(id, keepType = type != null)
        ImportedDocument(id, false)
    }

    /** Importiert Text (z. B. aus „Teilen“) als Textdokument. */
    suspend fun importText(title: String, text: String, from: String): ImportedDocument = withContext(Dispatchers.IO) {
        val stored = File(dir, UUID.randomUUID().toString() + ".txt")
        stored.writeText(text)
        val sha = MessageDigest.getInstance("SHA-256").digest(stored.readBytes()).joinToString("") { "%02x".format(it) }
        dao.findBySha(sha)?.let { stored.delete(); return@withContext ImportedDocument(it.id, true) }
        val doc = DocumentEntity(title = title.ifBlank { "Text" }, fileName = "$title.txt", mime = "text/plain", filePath = stored.name, sha256 = sha, importedFrom = from)
        val id = dao.insert(doc)
        c.audit.record<DocumentEntity>("document", id, "CREATE", null, doc.copy(id = id), "Textdokument importiert")
        analyzeDocument(id)
        ImportedDocument(id, false)
    }

    /** OCR + Feldextraktion + automatische Zuordnung. Unsichere Ergebnisse werden markiert und nie stillschweigend übernommen. */
    suspend fun analyzeDocument(id: Long, keepType: Boolean = false) {
        val doc = dao.get(id) ?: return
        val out = try { engine.extract(fileOf(doc), doc.mime) } catch (e: Exception) {
            log.error("ocr", "OCR fehlgeschlagen: ${doc.fileName}", e)
            dao.update(doc.copy(ocrStatus = OcrStatus.FAILED)); return
        }
        if (out.text.isBlank()) { dao.update(doc.copy(ocrStatus = OcrStatus.FAILED, ocrText = "")); return }
        val analysis = DocumentAnalyzer.analyze(out.text, out.confidence)
        dao.deleteFields(id)
        analysis.fields.forEach { dao.insertField(DocumentFieldEntity(documentId = id, key = it.key, value = it.value, confidence = it.confidence, confirmed = false)) }
        val match = if (doc.orderId == null) DocumentMatcher.match(analysis, c.db.orders().getAll(), c.db.parcels().getAll()) else DocMatch(doc.orderId, AssignStatus.MANUAL)
        var updated = doc.copy(
            ocrText = out.text, ocrConfidence = out.confidence,
            ocrStatus = if (analysis.uncertain) OcrStatus.UNCERTAIN else OcrStatus.DONE,
            type = if (keepType) doc.type else analysis.type,
            shop = analysis.shop ?: doc.shop,
        )
        when (match.status) {
            AssignStatus.AUTO -> updated = updated.copy(orderId = match.orderId, assignStatus = AssignStatus.AUTO)
            AssignStatus.SUGGESTED -> {
                updated = updated.copy(assignStatus = AssignStatus.SUGGESTED)
                match.orderId?.let { dao.insertField(DocumentFieldEntity(documentId = id, key = "suggestedOrderId", value = it.toString(), confidence = 0.5f)) }
            }
            else -> {}
        }
        dao.update(updated)
    }

    suspend fun confirmOcr(id: Long) {
        val d = dao.get(id) ?: return
        dao.fields(id).forEach { dao.updateField(it.copy(confirmed = true)) }
        var upd = d.copy(ocrStatus = OcrStatus.CONFIRMED)
        if (d.assignStatus == AssignStatus.SUGGESTED) {
            dao.fields(id).firstOrNull { it.key == "suggestedOrderId" }?.value?.toLongOrNull()?.let { upd = upd.copy(orderId = it, assignStatus = AssignStatus.MANUAL) }
        }
        dao.update(upd)
    }

    suspend fun saveField(f: DocumentFieldEntity) = dao.updateField(f)

    suspend fun assign(id: Long, orderId: Long?) {
        val d = dao.get(id) ?: return
        val after = d.copy(orderId = orderId, assignStatus = if (orderId == null) AssignStatus.UNASSIGNED else AssignStatus.MANUAL)
        dao.update(after)
        c.audit.record("document", id, "UPDATE", d, after, "Dokument ${d.title} zugeordnet")
    }

    suspend fun update(d: DocumentEntity) {
        val before = dao.get(d.id)
        dao.update(d)
        c.audit.record("document", d.id, "UPDATE", before, d, "Dokument ${d.title} geändert")
    }

    suspend fun softDelete(id: Long) {
        val d = dao.get(id) ?: return
        val after = d.copy(deletedAt = System.currentTimeMillis())
        dao.update(after)
        c.audit.record("document", id, "UPDATE", d, after, "Dokument ${d.title} gelöscht")
    }

    suspend fun restore(id: Long) { dao.get(id)?.let { dao.update(it.copy(deletedAt = null)) } }

    suspend fun purge(id: Long) = withContext(Dispatchers.IO) {
        dao.get(id)?.let { fileOf(it).delete() }
        dao.deleteFields(id); dao.hardDelete(id)
    }

    /** Kopiert das Originaldokument an ein vom Benutzer gewähltes Ziel (z. B. PDF exportieren). */
    suspend fun exportTo(id: Long, target: Uri): Boolean = withContext(Dispatchers.IO) {
        val d = dao.get(id) ?: return@withContext false
        context.contentResolver.openOutputStream(target)?.use { out -> fileOf(d).inputStream().use { it.copyTo(out) } } ?: return@withContext false
        true
    }

    /** Content-URI für „Teilen“ (FileProvider, nur lesend, nur für die Dauer der Freigabe). */
    fun shareUri(d: DocumentEntity): Uri = FileProvider.getUriForFile(context, context.packageName + ".files", fileOf(d))
}
