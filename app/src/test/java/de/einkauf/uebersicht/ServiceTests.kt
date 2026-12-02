package de.einkauf.uebersicht

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import de.einkauf.uebersicht.backup.BackupArea
import de.einkauf.uebersicht.backup.Csv
import de.einkauf.uebersicht.backup.Table
import de.einkauf.uebersicht.connectors.*
import de.einkauf.uebersicht.core.*
import de.einkauf.uebersicht.data.db.*
import de.einkauf.uebersicht.data.repo.ItemDraft
import de.einkauf.uebersicht.domain.*
import de.einkauf.uebersicht.extensions.ExtPermission
import de.einkauf.uebersicht.extensions.ExtensionException
import de.einkauf.uebersicht.work.SyncEngine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.util.zip.ZipInputStream

class PlainBox : SecretBox { override fun encrypt(plain: String) = "enc:" + plain.reversed(); override fun decrypt(token: String) = token.removePrefix("enc:").reversed() }

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ServiceTests {
    private lateinit var c: AppContainer
    private val tmpl = RawMessage(from = "Temu <order@temu.com>", subject = "Your order PO-123-456 has shipped", body = "Order number PO-123-456\nOrder total: 19,99 EUR\nTracking number 00340434292135100186\nYour order has been shipped", dateMillis = System.currentTimeMillis(), messageId = "m1")

    @Before fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        runCatching { androidx.work.WorkManager.initialize(ctx, androidx.work.Configuration.Builder().setExecutor(java.util.concurrent.Executors.newSingleThreadExecutor()).build()) }
        c = testContainer(ctx)
    }
    @After fun tearDown() { c.db.close() }

    // ---------------------------------------------------------------- Import & Konflikte
    @Test fun importCreatesThenUpdatesWithoutDuplicate() = runBlocking {
        val src = SourceInfo("email", "email")
        val p1 = ParsedImport(shop = "Temu", orderNumber = "X1", status = OrderStatus.ORDERED, totalMinor = 1000)
        val o1 = c.importer.apply(p1, src, null); assertTrue(o1.created)
        val o2 = c.importer.apply(p1.copy(status = OrderStatus.SHIPPED), src, null)
        assertFalse(o2.created); assertEquals(o1.orderId, o2.orderId)
        assertEquals(1, c.db.orders().getAll().size)
        assertEquals(OrderStatus.SHIPPED, c.db.orders().get(o1.orderId!!)!!.status)
    }

    @Test fun statusDoesNotRegress() = runBlocking {
        val src = SourceInfo("email", "email")
        val id = c.importer.apply(ParsedImport(shop = "Temu", orderNumber = "X2", status = OrderStatus.DELIVERED), src, null).orderId!!
        c.importer.apply(ParsedImport(shop = "Temu", orderNumber = "X2", status = OrderStatus.ORDERED), src, null)
        assertEquals(OrderStatus.DELIVERED, c.db.orders().get(id)!!.status)
    }

    @Test fun manualValueIsNotOverwrittenButConflictIsCreatedAndResolvable() = runBlocking {
        val id = c.orders.saveManual(OrderEntity(shop = "Temu", orderNumber = "X3", totalMinor = 1000, orderDate = 100), null)
        val out = c.importer.apply(ParsedImport(shop = "Temu", orderNumber = "X3", totalMinor = 2000), SourceInfo("email", "email"), null)
        assertTrue("expected a conflict", out.conflicts >= 1)
        assertEquals(1000L, c.db.orders().get(id)!!.totalMinor)
        val cf = c.db.meta().observeOpenConflicts().first().first { it.field == "total" }
        c.conflicts.resolve(cf.id, useIncoming = true)
        assertEquals(2000L, c.db.orders().get(id)!!.totalMinor)
        assertTrue(c.db.meta().observeOpenConflicts().first().none { it.id == cf.id })
    }

    @Test fun keepingCurrentValueResolvesWithoutChange() = runBlocking {
        val id = c.orders.saveManual(OrderEntity(shop = "Temu", orderNumber = "X4", totalMinor = 1000), null)
        c.importer.apply(ParsedImport(shop = "Temu", orderNumber = "X4", totalMinor = 3000), SourceInfo("email", "email"), null)
        val cf = c.db.meta().observeOpenConflicts().first().first()
        c.conflicts.resolve(cf.id, useIncoming = false)
        assertEquals(1000L, c.db.orders().get(id)!!.totalMinor)
    }

    @Test fun candidateFlowRequiresConfirmationForFirstImport() = runBlocking {
        val cand = c.candidates.ingest(tmpl, "email", Integrations.EMAIL, "me@example.com", autoApply = true)
        assertNotNull(cand); assertEquals(CandidateStatus.NEW, cand!!.status)
        assertEquals("first import must not be applied automatically", 0, c.db.orders().getAll().size)
        assertNull("same message is not ingested twice", c.candidates.ingest(tmpl, "email", Integrations.EMAIL, "me@example.com", autoApply = true))
        val r = c.candidates.importCandidate(cand.id, null); assertTrue(r.isSuccess)
        assertEquals(1, c.db.orders().getAll().size)
        assertEquals(1, c.db.parcels().getAll().size)
        // Folge-Mail zu bekannter Bestellung darf automatisch übernommen werden
        val follow = tmpl.copy(subject = "Delivered PO-123-456", body = "Order number PO-123-456\nYour order was delivered", messageId = "m2")
        c.candidates.ingest(follow, "email", Integrations.EMAIL, "me@example.com", autoApply = true)
        assertEquals(CandidateStatus.IMPORTED, c.db.meta().findCandidate("email", CandidateRepositoryRef.of(follow))!!.status)
    }

    @Test fun unparsedTextIsKeptAsFailedCandidate() = runBlocking {
        val cand = c.candidates.ingest(RawMessage(subject = "hello", body = "nothing useful here", messageId = "z"), "paste", null, null, false)
        assertEquals(CandidateStatus.FAILED, cand!!.status)
    }

    // ---------------------------------------------------------------- Zahlungen / Retouren
    @Test fun openPaymentsAreNeverCountedAsPaid() = runBlocking {
        val o = c.orders.saveManual(OrderEntity(shop = "S", orderNumber = "F1", totalMinor = 10000), null)
        c.payments.save(PaymentEntity(orderId = o, amountMinor = 10000, dueDate = LocalDate.now().plusDays(5).toEpochDay()))
        val fin = FinanceCalculator.summarize(c.db.orders().getAll(), c.db.payments().getAll(), c.db.payments().getAllRefunds(), LocalDate.now())
        assertEquals(0L, fin.paidEur); assertEquals(10000L, fin.openEur)
        c.payments.markPaid(c.db.payments().getAll().first().id)
        val fin2 = FinanceCalculator.summarize(c.db.orders().getAll(), c.db.payments().getAll(), c.db.payments().getAllRefunds(), LocalDate.now())
        assertEquals(10000L, fin2.paidEur); assertEquals(0L, fin2.openEur)
    }

    @Test fun installmentPlanSumsExactly() = runBlocking {
        val ids = c.payments.createInstallmentPlan(null, "Klarna", 10000, "EUR", 3, LocalDate.now().plusDays(1))
        assertEquals(3, ids.size)
        assertEquals(10000L, c.db.payments().getAll().sumOf { it.amountMinor })
    }

    @Test fun foreignCurrencyUsesStoredRate() = runBlocking {
        c.db.meta().upsertRate(ExchangeRateEntity("USD", LocalDate.now().toEpochDay(), 0.9, "manual"))
        val id = c.orders.saveManual(OrderEntity(shop = "S", orderNumber = "U1", totalMinor = 10000, currency = "USD", orderDate = LocalDate.now().toEpochDay()), null)
        val o = c.db.orders().get(id)!!
        assertEquals(9000L, o.totalEurMinor); assertEquals(0.9, o.fxRate!!, 1e-9)
    }

    @Test fun recomputeFxFillsMissingValuesAfterRateArrives() = runBlocking {
        val id = c.orders.saveManual(OrderEntity(shop = "S", orderNumber = "U2", totalMinor = 10000, currency = "GBP", orderDate = LocalDate.now().toEpochDay()), null)
        assertNull(c.db.orders().get(id)!!.totalEurMinor)
        c.db.meta().upsertRate(ExchangeRateEntity("GBP", LocalDate.now().toEpochDay(), 1.2, "manual"))
        assertEquals(1, c.orders.recomputeFx())
        assertEquals(12000L, c.db.orders().get(id)!!.totalEurMinor)
    }

    // ---------------------------------------------------------------- Undo / Papierkorb
    @Test fun undoRestoresDeletedOrder() = runBlocking {
        val id = c.orders.saveManual(OrderEntity(shop = "S", orderNumber = "D1"), null)
        c.orders.softDelete(id)
        assertNotNull(c.db.orders().get(id)!!.deletedAt)
        val ch = c.db.meta().getAllChanges().first { it.description.contains("gelöscht") }
        assertEquals(de.einkauf.uebersicht.data.repo.UndoResult.DONE, c.history.undo(ch.id))
        assertNull(c.db.orders().get(id)!!.deletedAt)
        assertEquals(de.einkauf.uebersicht.data.repo.UndoResult.ALREADY_UNDONE, c.history.undo(ch.id))
    }

    // ---------------------------------------------------------------- Backup
    @Test fun backupRoundTripRestoresDataAndCreatesSafetyBackup() = runBlocking {
        seed(c)
        val out = ByteArrayOutputStream(); c.backups.createBackup(BackupArea.values().toSet(), out)
        val ordersBefore = c.db.orders().getAll().size; val docsBefore = c.db.documents().getAll().size
        c.db.clearAllTables()
        assertEquals(0, c.db.orders().getAll().size)
        c.backups.restore(BackupArea.values().toSet()) { ByteArrayInputStream(out.toByteArray()) }
        assertEquals(ordersBefore, c.db.orders().getAll().size); assertEquals(docsBefore, c.db.documents().getAll().size)
        assertTrue(c.backups.localBackups().isNotEmpty())
        assertTrue(c.backups.checkDatabase().isEmpty())
    }

    @Test fun partialRestoreOnlyTouchesSelectedAreas() = runBlocking {
        seed(c)
        val out = ByteArrayOutputStream(); c.backups.createBackup(BackupArea.values().toSet(), out)
        val payments = c.db.payments().getAll().size
        c.db.payments().getAll().forEach { c.payments.softDelete(it.id) }
        val deletedId = c.db.orders().getAll().first().id
        c.orders.softDelete(deletedId)
        c.backups.restore(setOf(BackupArea.PAYMENTS)) { ByteArrayInputStream(out.toByteArray()) }
        assertEquals(payments, c.db.payments().getAll().count { it.deletedAt == null })
        assertNotNull("orders area must be untouched (still deleted)", c.db.orders().get(deletedId)!!.deletedAt)
    }

    @Test fun corruptBackupIsRejectedAndKeepsData() = runBlocking {
        seed(c); val n = c.db.orders().getAll().size
        val r = runCatching { c.backups.restore(BackupArea.values().toSet()) { ByteArrayInputStream("not a backup".toByteArray()) } }
        assertTrue(r.isFailure); assertEquals(n, c.db.orders().getAll().size)
    }

    @Test fun exportsAreWellFormed() = runBlocking {
        seed(c)
        val zip = ByteArrayOutputStream(); c.exports.exportZip(zip)
        val names = mutableListOf<String>(); ZipInputStream(ByteArrayInputStream(zip.toByteArray())).use { z -> generateSequence { z.nextEntry }.forEach { names += it.name } }
        assertTrue(names.any { it == "backup.json" }); assertTrue(names.any { it.startsWith("csv/") }); assertTrue(names.contains("export.xlsx")); assertTrue(names.any { it.startsWith("documents/") })
        val xlsx = ByteArrayOutputStream(); c.exports.exportXlsx(xlsx)
        val x = mutableListOf<String>(); ZipInputStream(ByteArrayInputStream(xlsx.toByteArray())).use { z -> generateSequence { z.nextEntry }.forEach { x += it.name } }
        assertTrue(x.contains("[Content_Types].xml")); assertTrue(x.contains("xl/workbook.xml")); assertTrue(x.any { it.startsWith("xl/worksheets/") })
        val csv = Csv.write(Table("t", listOf("a"), listOf(listOf("=HYPERLINK(\"x\")"), listOf("ok, \"quoted\""))))
        assertFalse("formula injection must be neutralized", csv.lines().any { it.startsWith("=") }); assertTrue(csv.contains("\"ok, \"\"quoted\"\"\""))
    }

    @Test fun wipeAllRemovesEverything() = runBlocking {
        seed(c); c.settings.setIntegration(Integrations.EMAIL, true)
        c.scheduler.reschedule()
        c.wipeAll()
        assertEquals(0, c.db.orders().getAll().size); assertEquals(0, c.db.documents().getAll().size)
        assertFalse(c.settings.value.isEnabled(Integrations.EMAIL))
        assertFalse(c.documents.fileOf(DocumentEntity(title = "t", fileName = "f", filePath = "none")).parentFile!!.listFiles().orEmpty().any())
    }

    // ---------------------------------------------------------------- Dokumente / OCR
    @Test fun documentIsAnalyzedAssignedAndDuplicateSkipped() = runBlocking {
        val oid = c.orders.saveManual(OrderEntity(shop = "Temu", orderNumber = "PO-111-222", totalMinor = 4999), null)
        val d = c.documents.importText("Invoice", "Rechnung\nBestellnummer: PO-111-222\nGesamtbetrag 49,99 EUR\nTemu", "t")
        val doc = c.db.documents().get(d.id)!!
        assertEquals(oid, doc.orderId); assertTrue(doc.ocrText.contains("PO-111-222"))
        assertTrue(c.documents.importText("Invoice", "Rechnung\nBestellnummer: PO-111-222\nGesamtbetrag 49,99 EUR\nTemu", "t").duplicate)
        assertTrue(c.documents.searchIds("PO-111").contains(d.id))
    }

    @Test fun uncertainOcrNeedsConfirmation() = runBlocking {
        val lowConf = de.einkauf.uebersicht.data.repo.TextExtractionEngine { f, _ -> de.einkauf.uebersicht.data.repo.OcrOutput(f.readText(), 0.4f) }
        val c2 = AppContainer(ApplicationProvider.getApplicationContext(), lowConf, androidx.room.Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).allowMainThreadQueries().build())
        val d = c2.documents.importText("Blurry", "Bestellnummer: AB-9999\nGesamt 12,00 EUR", "t")
        assertEquals(OcrStatus.UNCERTAIN, c2.db.documents().get(d.id)!!.ocrStatus)
        assertTrue(c2.db.documents().fields(d.id).none { it.confirmed })
        c2.documents.confirmOcr(d.id)
        assertEquals(OcrStatus.CONFIRMED, c2.db.documents().get(d.id)!!.ocrStatus); assertTrue(c2.db.documents().fields(d.id).all { it.confirmed })
        c2.db.close()
    }

    // ---------------------------------------------------------------- Erweiterungen
    private val extJson = """{"id":"my.shop","name":"My shop","permissions":["READ_IMPORT_TEXT","CREATE_ORDERS"],"templates":[{"shop":"MyShop","senderContains":["myshop.test"],"orderNumberRegex":"Ref\\s+(\\d+)","totalRegex":"Sum\\s+([0-9,.]+)"}]}"""

    @Test fun extensionNeedsPermissionAndEnabling() = runBlocking {
        c.extensions.install(extJson)
        kotlinx.coroutines.delay(300)
        assertTrue("installed disabled and without permissions", c.extensions.templates().isEmpty())
        assertTrue(runCatching { c.extensions.setEnabled("my.shop", true) }.exceptionOrNull() is ExtensionException)
        c.extensions.setGranted("my.shop", setOf(ExtPermission.READ_IMPORT_TEXT, ExtPermission.CREATE_ORDERS)); c.extensions.setEnabled("my.shop", true)
        kotlinx.coroutines.delay(300)
        val templates = c.extensions.templates(); assertEquals(1, templates.size)
        val parsed = ImportParser.parse(RawMessage(from = "info@myshop.test", subject = "Thanks", body = "Ref 777\nSum 12,50"), templates, emptyList())
        assertEquals("777", parsed?.orderNumber); assertEquals(1250L, parsed?.totalMinor)
        c.extensions.setGranted("my.shop", setOf(ExtPermission.READ_IMPORT_TEXT))
        kotlinx.coroutines.delay(300)
        val noOrders = ImportParser.parse(RawMessage(from = "info@myshop.test", subject = "Thanks", body = "Ref 777\nSum 12,50"), c.extensions.templates(), emptyList())
        assertNull("CREATE_ORDERS was revoked", noOrders?.orderNumber)
    }

    @Test fun maliciousExtensionsAreRejected() {
        fun bad(json: String) = assertTrue(runCatching { de.einkauf.uebersicht.extensions.ExtensionValidator.parse(json) }.exceptionOrNull() is ExtensionException)
        bad("""{"id":"x","name":"n"}""")
        bad("""{"id":"my.ext","name":"n","permissions":["ROOT"]}""")
        bad("""{"id":"my.ext","name":"n","permissions":["READ_IMPORT_TEXT"],"templates":[{"shop":"S","senderContains":["a"],"orderNumberRegex":"(a+)+$"}]}""")
        bad("""{"id":"my.ext","name":"n","permissions":["ADD_CARRIERS"],"carriers":[{"code":"ABC","name":"x","trackingUrl":"http://evil/{n}"}]}""")
        bad("""{"id":"my.ext","name":"n","templates":[{"shop":"S","senderContains":["a"]}]}""")
        bad("not json")
    }

    // ---------------------------------------------------------------- Verbindungen (simulierte Antworten)
    private fun engine(http: HttpClient, imap: ImapMailSource = ImapMailSource()): SyncEngine =
        SyncEngine(c.settings, Secrets(c.app, PlainBox()), c.mailboxes, c.health, c.parcels, c.candidates, c.log, null, http, imap, EcbRates(http, c.db.meta()))

    @Test fun dhlSyncUpdatesParcelAndOrder() = runBlocking {
        c.settings.setIntegration(Integrations.DHL_API, true)
        val secrets = Secrets(c.app, PlainBox()); secrets.set(SyncEngine.SECRET_DHL, "key")
        val oid = c.orders.saveManual(OrderEntity(shop = "S", orderNumber = "T1"), null)
        val pid = c.parcels.add("00340434292135100186", oid, carrier = "DHL")
        val seen = mutableListOf<Map<String, String>>()
        val http = HttpClient { _, _, h, _ -> seen += h; HttpResponse(200, """{"shipments":[{"status":{"timestamp":"2024-05-02T10:00:00Z","statusCode":"delivered","description":"Delivered"},"events":[{"timestamp":"2024-05-01T08:00:00Z","statusCode":"transit","description":"Parcel center","location":{"address":{"addressLocality":"Köln"}}}]}]}""") }
        val r = engine(http).syncTracking()
        assertEquals(1, r.updated); assertEquals("key", seen.first()["DHL-API-Key"])
        assertEquals(ParcelStatus.DELIVERED, c.db.parcels().get(pid)!!.status)
        assertEquals(DeliveryState.DELIVERED, c.db.orders().get(oid)!!.deliveryState)
        assertEquals(2, c.db.parcels().getAllEvents().filter { it.parcelId == pid }.size)
    }

    @Test fun repeatedAuthFailuresMarkIntegrationUnreachable() = runBlocking {
        c.settings.setIntegration(Integrations.DHL_API, true); Secrets(c.app, PlainBox()).set(SyncEngine.SECRET_DHL, "bad")
        c.parcels.add("00340434292135100186", null, carrier = "DHL")
        val e = engine(HttpClient { _, _, _, _ -> HttpResponse(401, "") })
        e.syncTracking()
        assertTrue("auth errors are permanent", c.health.get(Integrations.DHL_API).unreachable)
        c.health.reset(Integrations.DHL_API); assertFalse(c.health.get(Integrations.DHL_API).unreachable)
    }

    @Test fun disabledIntegrationsMakeNoRequests() = runBlocking {
        c.parcels.add("00340434292135100186", null, carrier = "DHL")
        var calls = 0
        val e = engine(HttpClient { _, _, _, _ -> calls++; HttpResponse(200, "{}") })
        e.syncTracking(); e.refreshRates(); e.syncMail()
        assertEquals(0, calls)
    }

    @Test fun ecbRatesAreStored() = runBlocking {
        c.settings.setIntegration(Integrations.ECB_RATES, true)
        val xml = """<gesmes:Envelope><Cube><Cube time='2024-05-02'><Cube currency='USD' rate='1.0800'/><Cube currency='GBP' rate='0.8500'/></Cube></Cube></gesmes:Envelope>"""
        val r = engine(HttpClient { _, _, _, _ -> HttpResponse(200, xml) }).refreshRates()
        assertEquals(2, r.getOrThrow())
        val usd = c.db.backup().rates().first { it.currency == "USD" }; assertEquals(1.0 / 1.08, usd.eurPerUnit, 1e-9)
    }

    @Test fun track17RegistersUnknownNumberThenReadsStatus() {
        val calls = mutableListOf<String>()
        val http = HttpClient { _, url, _, _ ->
            calls += url.substringAfterLast('/')
            when {
                url.endsWith("gettrackinfo") && calls.count { it == "gettrackinfo" } == 1 -> HttpResponse(200, """{"code":0,"data":{"accepted":[],"rejected":[]}}""")
                url.endsWith("register") -> HttpResponse(200, """{"code":0,"data":{"accepted":[{"number":"X"}]}}""")
                else -> HttpResponse(200, """{"code":0,"data":{"accepted":[{"number":"X","track_info":{"latest_status":{"status":"InTransit"},"tracking":{"providers":[{"events":[{"time_iso":"2024-05-01T10:00:00Z","description":"Arrived","location":"Berlin","stage":"InTransit"}]}]}}}]}}""")
            }
        }
        val r = runBlocking { Track17Connector(http, { "k" }).track("UNKNOWN", "X12345") }
        assertEquals(listOf("gettrackinfo", "register", "gettrackinfo"), calls); assertEquals(ParcelStatus.IN_TRANSIT, r.status); assertEquals(1, r.events.size)
    }

    @Test fun malformedApiResponsesDoNotCrash() {
        assertTrue(runCatching { DhlConnector.parse("<html>") }.exceptionOrNull() is ConnectorException)
        assertTrue(runCatching { DhlConnector.parse("""{"shipments":[]}""") }.exceptionOrNull() is ConnectorException)
        assertTrue(runCatching { EcbRates.parse("garbage") }.exceptionOrNull() is ConnectorException)
    }

    // ---------------------------------------------------------------- Suche & Filter
    @Test fun searchFindsOrdersByProductTrackingAndDocumentText() = runBlocking {
        val ids = seed(c)
        assertTrue(c.orders.searchIds("Phone case").contains(ids.getValue("order")))
        assertTrue(c.orders.searchIds("00340434292135100186").contains(ids.getValue("order")))
        assertTrue("document text is searchable", c.orders.searchIds("Gesamtbetrag").isNotEmpty() || c.documents.searchIds("Gesamtbetrag").isNotEmpty())
    }
}

/** Zugriff auf die interne Referenzbildung der Kandidaten. */
object CandidateRepositoryRef { fun of(m: RawMessage) = de.einkauf.uebersicht.data.repo.CandidateRepository.refOf(m) }
