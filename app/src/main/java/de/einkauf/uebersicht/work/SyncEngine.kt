package de.einkauf.uebersicht.work

import de.einkauf.uebersicht.connectors.*
import de.einkauf.uebersicht.core.*
import de.einkauf.uebersicht.data.db.ParcelEntity
import de.einkauf.uebersicht.data.repo.*
import de.einkauf.uebersicht.domain.Carriers
import java.time.LocalDate

data class TrackingReport(val checked: Int = 0, val updated: Int = 0, val failed: Int = 0, val transientFailures: Int = 0, val skippedNoSource: Int = 0)
data class MailReport(val fetched: Int = 0, val newCandidates: Int = 0, val skipped: Int = 0, val failedBoxes: Int = 0, val transientFailures: Int = 0)

/**
 * Führt Fernabfragen aus (Sendungsverfolgung, E-Mail, Wechselkurse). Es werden ausschließlich Integrationen genutzt,
 * die der Benutzer aktiviert hat.
 */
class SyncEngine(
    private val settings: Settings,
    private val secrets: Secrets,
    private val mailboxes: MailboxStore,
    private val health: IntegrationHealth,
    private val parcels: ParcelRepository,
    private val candidates: CandidateRepository,
    private val log: ErrorLogger,
    private val notifier: Notifier?,
    private val http: HttpClient = DefaultHttpClient,
    private val imap: ImapMailSource = ImapMailSource(),
    private val ecb: EcbRates,
) {
    val dhl = DhlConnector(http, { secrets.get(SECRET_DHL) })
    val track17 = Track17Connector(http, { secrets.get(SECRET_17TRACK) })

    companion object {
        const val SECRET_DHL = "dhl_api_key"
        const val SECRET_17TRACK = "track17_key"
        fun mailSecret(id: String) = "mail_$id"
    }

    private fun connectorsFor(p: ParcelEntity): List<TrackingConnector> = buildList {
        if (p.carrier == "DHL" && settings.value.isEnabled(Integrations.DHL_API)) add(dhl)
        if (settings.value.isEnabled(Integrations.TRACK17)) add(track17)
    }

    private fun notifyProblem(id: String, e: ConnectorException) {
        notifier?.post(NotifType.SYNC_ERROR, "sync:$id", id, e.message ?: "", "settings/integrations")
    }

    suspend fun syncTracking(only: List<Long>? = null): TrackingReport {
        var checked = 0; var updated = 0; var failed = 0; var transient = 0; var skipped = 0
        val list = parcels.activeForSync().filter { only == null || it.id in only }
        for (p in list) {
            val cons = connectorsFor(p)
            if (cons.isEmpty()) { skipped++; continue }
            checked++
            var done = false
            var lastError: ConnectorException? = null
            for (c in cons) {
                try {
                    val res = c.track(p.carrier, p.trackingNumber)
                    if (parcels.applyTracking(p.id, res, "tracking:${c.integrationId}")) updated++
                    health.success(c.integrationId)
                    done = true; break
                } catch (e: ConnectorException) {
                    lastError = e
                    if (e.kind == ConnectorException.Kind.NOT_FOUND) continue // nächste Quelle versuchen
                    log.error("tracking", "${c.integrationId}: ${p.trackingNumber}: ${e.message}", e, c.integrationId)
                    if (health.failure(c.integrationId, e)) notifyProblem(c.integrationId, e)
                    if (e.kind == ConnectorException.Kind.AUTH || e.kind == ConnectorException.Kind.RATE_LIMIT) break
                }
            }
            if (!done) {
                failed++
                if (lastError?.isRetryable() == true) transient++
                parcels.noteCheckFailed(p.id)
            }
        }
        return TrackingReport(checked, updated, failed, transient, skipped)
    }

    /** Verbindungstest (zeigt Fehler im Klartext). */
    suspend fun testMailbox(m: Mailbox) = imap.testConnection(cfgOf(m))

    private fun cfgOf(m: Mailbox) = ImapConfig(m.host, m.port, m.username, secrets.get(mailSecret(m.id)).orEmpty(), m.folder)

    /**
     * Holt E-Mails ab [since] und legt Importkandidaten an.
     * [autoApply] = false → nur Vorschau (Erstimport): nichts wird übernommen, bevor der Benutzer bestätigt.
     */
    suspend fun syncMail(mailboxId: String? = null, since: LocalDate? = null, autoApply: Boolean = true): MailReport {
        if (!settings.value.isEnabled(Integrations.EMAIL)) return MailReport()
        var fetched = 0; var created = 0; var skipped = 0; var failedBoxes = 0; var transient = 0
        for (m in mailboxes.boxes.value.filter { it.enabled && (mailboxId == null || it.id == mailboxId) }) {
            try {
                val from = since ?: m.lastImportAt?.let { java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()).toLocalDate().minusDays(2) } ?: LocalDate.now().minusDays(30)
                val msgs = imap.fetch(cfgOf(m), from, m.senderFilters).sortedBy { it.dateMillis ?: 0L }
                fetched += msgs.size
                for (msg in msgs) {
                    val c = candidates.ingest(msg, "email", Integrations.EMAIL, m.username, autoApply, storeUnparsed = false)
                    if (c == null) skipped++ else created++
                }
                mailboxes.upsert(m.copy(lastImportAt = System.currentTimeMillis()))
                health.success(Integrations.EMAIL)
            } catch (e: ConnectorException) {
                failedBoxes++
                if (e.kind == ConnectorException.Kind.TRANSIENT) transient++
                log.error("email", "${m.label}: ${e.message}", e, Integrations.EMAIL)
                if (health.failure(Integrations.EMAIL, e)) notifyProblem(Integrations.EMAIL, e)
            } catch (e: Exception) {
                failedBoxes++
                log.error("email", "${m.label}: ${e.message}", e, Integrations.EMAIL)
            }
        }
        return MailReport(fetched, created, skipped, failedBoxes, transient)
    }

    suspend fun refreshRates(): Result<Int> {
        if (!settings.value.isEnabled(Integrations.ECB_RATES)) return Result.success(0)
        return try {
            val n = ecb.refresh(); health.success(Integrations.ECB_RATES); Result.success(n)
        } catch (e: ConnectorException) {
            log.error("rates", e.message ?: "EZB", e, Integrations.ECB_RATES)
            if (health.failure(Integrations.ECB_RATES, e)) notifyProblem(Integrations.ECB_RATES, e)
            Result.failure(e)
        }
    }

    /** Alles in einem Durchlauf (für Hintergrundjob und „Jetzt aktualisieren“). */
    data class Full(val tracking: TrackingReport, val mail: MailReport, val rates: Boolean)

    suspend fun syncAll(): Full {
        val t = syncTracking()
        val m = syncMail()
        val r = refreshRates().isSuccess
        settings.setLastSync(System.currentTimeMillis())
        return Full(t, m, r)
    }
}
