package de.einkauf.uebersicht.connectors

import de.einkauf.uebersicht.domain.RawMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import java.util.Properties
import javax.mail.AuthenticationFailedException
import javax.mail.FetchProfile
import javax.mail.Folder
import javax.mail.Message
import javax.mail.MessagingException
import javax.mail.Multipart
import javax.mail.Part
import javax.mail.Session
import javax.mail.internet.InternetAddress
import javax.mail.internet.MimeMessage
import javax.mail.search.ComparisonTerm
import javax.mail.search.SentDateTerm

data class ImapConfig(
    val host: String,
    val port: Int = 993,
    val username: String,
    val password: String,
    val folder: String = "INBOX",
    /** Nur für Tests ohne TLS; die Oberfläche bietet ausschließlich verschlüsselte Verbindungen an. */
    val ssl: Boolean = true,
)

object HtmlText {
    fun toPlain(html: String): String = html
        .replace(Regex("(?is)<(script|style|head)[^>]*>.*?</\\1>"), " ")
        .replace(Regex("(?i)<br\\s*/?>|</(p|div|tr|li|h[1-6]|table)>"), "\n")
        .replace(Regex("(?i)</t[dh]>"), "  ")
        .replace(Regex("<[^>]+>"), "")
        .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'")
        .replace("&euro;", "€").replace("&auml;", "ä").replace("&ouml;", "ö").replace("&uuml;", "ü").replace("&szlig;", "ß")
        .replace(Regex("&#(\\d+);")) { m -> m.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: "" }
        .lines().joinToString("\n") { it.trim().replace(Regex("[ \\t]{2,}"), "  ") }
        .replace(Regex("\n{3,}"), "\n\n").trim()
}

/** Liest Nachrichten per IMAP (nur lesend – nichts wird als gelesen markiert, verändert oder gelöscht). */
class ImapMailSource {
    /** Standard-Absenderfilter: bekannte Shops, Zahlungs- und Versanddienste. */
    companion object {
        val DEFAULT_SENDERS = listOf("temu", "shein", "klarna", "dhl", "dpd", "hermes", "gls", "ups.com", "fedex", "deutschepost", "amazon", "zalando", "aliexpress", "ebay", "paypal")
    }

    private fun session(cfg: ImapConfig): Session = Session.getInstance(Properties().apply {
        val p = if (cfg.ssl) "imaps" else "imap"
        put("mail.store.protocol", p)
        put("mail.$p.connectiontimeout", "15000"); put("mail.$p.timeout", "60000")
        put("mail.$p.peek", "true") // BODY.PEEK: Nachrichten werden nie als gelesen markiert
        if (cfg.ssl) { put("mail.imaps.ssl.enable", "true"); put("mail.imaps.ssl.checkserveridentity", "true") }
    })

    private fun <T> withStore(cfg: ImapConfig, block: (javax.mail.Store) -> T): T {
        val s = session(cfg)
        val store = s.getStore(if (cfg.ssl) "imaps" else "imap")
        try {
            store.connect(cfg.host, cfg.port, cfg.username, cfg.password)
            return block(store)
        } catch (e: AuthenticationFailedException) {
            throw ConnectorException(ConnectorException.Kind.AUTH, "Anmeldung fehlgeschlagen – Zugangsdaten/App-Passwort prüfen", e)
        } catch (e: MessagingException) {
            throw ConnectorException(ConnectorException.Kind.TRANSIENT, "E-Mail-Server nicht erreichbar: ${e.message}", e)
        } finally {
            runCatching { store.close() }
        }
    }

    suspend fun testConnection(cfg: ImapConfig): Unit = withContext(Dispatchers.IO) {
        withStore(cfg) { store -> store.getFolder(cfg.folder).also { if (!it.exists()) throw ConnectorException(ConnectorException.Kind.NOT_FOUND, "Ordner '${cfg.folder}' existiert nicht") } }
        Unit
    }

    suspend fun fetch(cfg: ImapConfig, since: LocalDate, senderFilters: List<String>, limit: Int = 500): List<RawMessage> = withContext(Dispatchers.IO) {
        val filters = (senderFilters.ifEmpty { DEFAULT_SENDERS }).map { it.lowercase() }
        withStore(cfg) { store ->
            val folder = store.getFolder(cfg.folder)
            folder.open(Folder.READ_ONLY)
            try {
                val sinceDate = Date.from(since.atStartOfDay(ZoneId.systemDefault()).toInstant())
                val found: Array<Message> = folder.search(SentDateTerm(ComparisonTerm.GE, sinceDate))
                // Kopfdaten gebündelt laden (statt je Mail einzeln) – sonst bricht Gmail bei vielen Mails ab
                folder.fetch(found, FetchProfile().apply { add(FetchProfile.Item.ENVELOPE) })
                fun fromOf(m: Message): String = runCatching {
                    (m.from?.firstOrNull() as? InternetAddress)?.let { "${it.personal ?: ""} <${it.address}>" } ?: m.from?.firstOrNull()?.toString().orEmpty()
                }.getOrDefault("")
                val matching = found.map { it to fromOf(it) }
                    .filter { (_, from) -> filters.any { it in from.lowercase() } }
                    .sortedByDescending { (m, _) -> runCatching { m.sentDate?.time }.getOrNull() ?: 0L }
                    .take(limit)
                matching.mapNotNull { (m, from) ->
                    runCatching {
                        RawMessage(
                            from = from, subject = m.subject.orEmpty(), body = bodyOf(m),
                            dateMillis = m.sentDate?.time, messageId = (m as? MimeMessage)?.messageID.orEmpty(),
                        )
                    }.getOrNull()
                }
            } finally {
                runCatching { folder.close(false) }
            }
        }
    }

    private fun bodyOf(p: Part): String {
        var plain: String? = null
        var html: String? = null
        fun walk(part: Part) {
            when {
                part.isMimeType("text/plain") -> if (plain == null) plain = part.content as? String
                part.isMimeType("text/html") -> if (html == null) html = part.content as? String
                part.isMimeType("multipart/*") -> (part.content as? Multipart)?.let { mp -> for (i in 0 until mp.count) walk(mp.getBodyPart(i)) }
            }
        }
        runCatching { walk(p) }
        return (plain?.takeIf { it.isNotBlank() } ?: html?.let { HtmlText.toPlain(it) }).orEmpty()
    }
}
