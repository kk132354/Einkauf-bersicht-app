package de.einkauf.uebersicht.backup

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import de.einkauf.uebersicht.data.db.*
import de.einkauf.uebersicht.data.repo.AppJson
import de.einkauf.uebersicht.domain.FinanceCalculator
import de.einkauf.uebersicht.domain.Money
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import java.io.OutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class Table(val name: String, val headers: List<String>, val rows: List<List<String>>)

object TableBuilder {
    private fun day(d: Long?) = d?.let { LocalDate.ofEpochDay(it).toString() } ?: ""
    private fun ts(t: Long?) = t?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDateTime().toString() } ?: ""
    private fun m(minor: Long?, cur: String) = minor?.let { Money.toInput(it, cur) } ?: ""

    fun build(d: BackupData): List<Table> {
        val account = d.accounts.associate { it.id to it.name }
        val products = d.products.associateBy { it.id }
        val orderNo = d.orders.associate { it.id to it.orderNumber }
        return listOf(
            Table("orders", listOf("id", "shop", "account", "order_number", "order_date", "status", "total", "currency", "total_eur", "payment_state", "delivery_state", "seller", "url", "category", "favorite", "archived", "deleted", "notes", "source", "imported_at"),
                d.orders.map { listOf(it.id.toString(), it.shop, it.accountId?.let { a -> account[a] } ?: "", it.orderNumber, day(it.orderDate), it.status.name, m(it.totalMinor, it.currency), it.currency, m(it.totalEurMinor, "EUR"), it.paymentState.name, it.deliveryState.name, it.seller ?: "", it.url ?: "", it.category ?: "", it.favorite.toString(), it.archived.toString(), (it.deletedAt != null).toString(), it.notes, it.source, ts(it.importedAt)) }),
            Table("items", listOf("id", "order_id", "order_number", "product", "variant", "quantity", "unit_price", "currency", "status"),
                d.items.map { i -> val p = products[i.productId]; listOf(i.id.toString(), i.orderId.toString(), orderNo[i.orderId] ?: "", p?.name ?: "", p?.variant ?: "", i.quantity.toString(), m(i.unitMinor, i.currency), i.currency, i.status.name) }),
            Table("parcels", listOf("id", "order_id", "order_number", "carrier", "tracking_number", "status", "estimated_delivery", "delivered_at", "deleted"),
                d.parcels.map { listOf(it.id.toString(), it.orderId?.toString() ?: "", it.orderId?.let { o -> orderNo[o] } ?: "", it.carrier, it.trackingNumber, it.status.name, day(it.estimatedDelivery), ts(it.deliveredAt), (it.deletedAt != null).toString()) }),
            Table("payments", listOf("id", "order_id", "order_number", "provider", "kind", "amount", "currency", "amount_eur", "fx_rate", "fx_date", "due_date", "paid_date", "status", "plan", "installment", "reference", "deleted"),
                d.payments.map { listOf(it.id.toString(), it.orderId?.toString() ?: "", it.orderId?.let { o -> orderNo[o] } ?: "", it.provider, it.kind.name, m(it.amountMinor, it.currency), it.currency, m(it.eurMinor, "EUR"), it.fxRate?.toString() ?: "", day(it.fxDate), day(it.dueDate), day(it.paidDate), it.status.name, it.planId ?: "", if (it.installmentNo != null) "${it.installmentNo}/${it.installmentCount}" else "", it.reference ?: "", (it.deletedAt != null).toString()) }),
            Table("refunds", listOf("id", "order_id", "order_number", "return_id", "amount", "currency", "amount_eur", "date", "status", "deleted"),
                d.refunds.map { listOf(it.id.toString(), it.orderId?.toString() ?: "", it.orderId?.let { o -> orderNo[o] } ?: "", it.returnId?.toString() ?: "", m(it.amountMinor, it.currency), it.currency, m(it.eurMinor, "EUR"), day(it.date), it.status.name, (it.deletedAt != null).toString()) }),
            Table("returns", listOf("id", "order_id", "order_number", "status", "reason", "deadline", "expected_refund", "currency", "tracking_number", "notes", "deleted"),
                d.returns.map { listOf(it.id.toString(), it.orderId.toString(), orderNo[it.orderId] ?: "", it.status.name, it.reason, day(it.deadline), m(it.expectedRefundMinor, it.currency), it.currency, it.trackingNumber ?: "", it.notes, (it.deletedAt != null).toString()) }),
            Table("documents", listOf("id", "order_id", "order_number", "type", "title", "file_name", "ocr_status", "assign_status", "created_at", "deleted"),
                d.documents.map { listOf(it.id.toString(), it.orderId?.toString() ?: "", it.orderId?.let { o -> orderNo[o] } ?: "", it.type.name, it.title, it.fileName, it.ocrStatus.name, it.assignStatus.name, ts(it.createdAt), (it.deletedAt != null).toString()) }),
        )
    }
}

object Csv {
    private fun esc(s: String): String {
        // Schutz vor Formel-Injection beim Öffnen in Tabellenkalkulationen
        val safe = if (s.isNotEmpty() && s[0] in "=+@" || (s.startsWith("-") && s.length > 1 && !s[1].isDigit())) "'$s" else s
        return if (safe.any { it == ',' || it == '"' || it == '\n' || it == '\r' || it == ';' }) "\"" + safe.replace("\"", "\"\"") + "\"" else safe
    }
    fun write(t: Table): String = "\uFEFF" + (listOf(t.headers) + t.rows).joinToString("\r\n") { r -> r.joinToString(",") { esc(it) } } + "\r\n"
}

/** Minimaler XLSX-Writer (Office Open XML) ohne Fremdbibliothek. */
object Xlsx {
    private fun xml(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").filter { it.code >= 32 || it == '\n' || it == '\t' }
    private fun col(i: Int): String { var n = i; val sb = StringBuilder(); do { sb.insert(0, 'A' + n % 26); n = n / 26 - 1 } while (n >= 0); return sb.toString() }

    fun write(tables: List<Table>, out: OutputStream) {
        ZipOutputStream(out).use { zip ->
            fun put(name: String, content: String) { zip.putNextEntry(ZipEntry(name)); zip.write(content.toByteArray(Charsets.UTF_8)); zip.closeEntry() }
            put("[Content_Types].xml", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>${tables.indices.joinToString("") { """<Override PartName="/xl/worksheets/sheet${it + 1}.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>""" }}</Types>""")
            put("_rels/.rels", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/></Relationships>""")
            put("xl/workbook.xml", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets>${tables.mapIndexed { i, t -> """<sheet name="${xml(t.name.take(31))}" sheetId="${i + 1}" r:id="rId${i + 1}"/>""" }.joinToString("")}</sheets></workbook>""")
            put("xl/_rels/workbook.xml.rels", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">${tables.indices.joinToString("") { """<Relationship Id="rId${it + 1}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet${it + 1}.xml"/>""" }}</Relationships>""")
            tables.forEachIndexed { ti, t ->
                val sb = StringBuilder("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>""")
                (listOf(t.headers) + t.rows).forEachIndexed { r, row ->
                    sb.append("""<row r="${r + 1}">""")
                    row.forEachIndexed { c, v -> sb.append("""<c r="${col(c)}${r + 1}" t="inlineStr"><is><t xml:space="preserve">${xml(v)}</t></is></c>""") }
                    sb.append("</row>")
                }
                sb.append("</sheetData></worksheet>")
                put("xl/worksheets/sheet${ti + 1}.xml", sb.toString())
            }
        }
    }
}

class ExportManager(private val context: Context, private val backups: BackupManager) {
    private val allAreas = BackupArea.values().toSet()

    suspend fun exportJson(out: OutputStream) = withContext(Dispatchers.IO) {
        val data = backups.snapshot(allAreas)
        val mf = BackupManifest(dbVersion = 1, createdAt = System.currentTimeMillis(), areas = allAreas.map { it.name }, counts = mapOf("orders" to data.orders.size))
        out.write(AppJson.encodeToString(BackupFile(mf, data)).toByteArray(Charsets.UTF_8)); out.flush()
    }

    suspend fun csvDatasets(): List<String> = TableBuilder.build(backups.snapshot(allAreas)).map { it.name }

    suspend fun exportCsv(dataset: String, out: OutputStream) = withContext(Dispatchers.IO) {
        val t = TableBuilder.build(backups.snapshot(allAreas)).firstOrNull { it.name == dataset } ?: error("Unbekannter Datensatz $dataset")
        out.write(Csv.write(t).toByteArray(Charsets.UTF_8)); out.flush()
    }

    suspend fun exportXlsx(out: OutputStream) = withContext(Dispatchers.IO) { Xlsx.write(TableBuilder.build(backups.snapshot(allAreas)), out) }

    /** Vollständiger Export: backup.json (auch zur Wiederherstellung nutzbar), CSV-Dateien, XLSX, alle Dokumente und Bilder. */
    suspend fun exportZip(out: OutputStream) {
        backups.createBackup(allAreas, out) { zip, data ->
            val tables = TableBuilder.build(data)
            tables.forEach { t -> zip.putNextEntry(ZipEntry("csv/${t.name}.csv")); zip.write(Csv.write(t).toByteArray(Charsets.UTF_8)); zip.closeEntry() }
            zip.putNextEntry(ZipEntry("export.xlsx"))
            val buf = java.io.ByteArrayOutputStream(); Xlsx.write(tables, buf); zip.write(buf.toByteArray()); zip.closeEntry()
        }
    }

    /** PDF-Bericht: Finanzübersicht + Bestellliste. */
    suspend fun exportPdf(out: OutputStream, title: String) = withContext(Dispatchers.IO) {
        val data = backups.snapshot(allAreas)
        val orders = data.orders.filter { it.deletedAt == null }
        val fin = FinanceCalculator.summarize(orders, data.payments, data.refunds, LocalDate.now())
        val doc = PdfDocument()
        val w = 595; val h = 842; val margin = 40f
        val normal = Paint().apply { textSize = 10f; isAntiAlias = true }
        val bold = Paint(normal).apply { typeface = Typeface.DEFAULT_BOLD }
        val big = Paint(bold).apply { textSize = 18f }
        var pageNo = 0
        var page: PdfDocument.Page? = null
        var y = 0f
        fun newPage() {
            page?.let { doc.finishPage(it) }
            pageNo++
            page = doc.startPage(PdfDocument.PageInfo.Builder(w, h, pageNo).create()); y = margin
        }
        fun line(text: String, p: Paint = normal, dy: Float = 14f) {
            if (page == null || y > h - margin) newPage()
            page!!.canvas.drawText(text.take(110), margin, y, p); y += dy
        }
        fun eur(v: Long) = Money.format(v, "EUR")
        newPage()
        line(title, big, 26f)
        line(Instant.now().atZone(ZoneId.systemDefault()).toLocalDate().toString(), normal, 20f)
        listOf("Gesamter Einkaufswert" to fin.totalPurchaseEur, "Bezahlt" to fin.paidEur, "Offen" to fin.openEur, "Rückerstattet" to fin.refundedEur, "Tatsächliche Ausgaben" to fin.actualSpendEur)
            .forEach { (k, v) -> line("$k: ${eur(v)}", bold) }
        if (fin.unconvertedCurrencies.isNotEmpty()) line("Hinweis: ohne Euro-Umrechnung nicht enthalten: ${fin.unconvertedCurrencies.joinToString()}")
        y += 10
        line("Bestellungen (${orders.size})", bold, 18f)
        orders.sortedByDescending { it.orderDate ?: 0 }.forEach {
            line("${it.orderDate?.let { d -> LocalDate.ofEpochDay(d).toString() } ?: "----------"}  ${it.shop.take(14).padEnd(14)}  ${it.orderNumber.take(26).padEnd(26)}  ${Money.format(it.totalMinor, it.currency).padStart(12)}  ${it.status}")
        }
        page?.let { doc.finishPage(it) }
        doc.writeTo(out); doc.close(); out.flush()
    }
}
