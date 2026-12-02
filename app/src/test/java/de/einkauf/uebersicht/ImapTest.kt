package de.einkauf.uebersicht

import com.icegreen.greenmail.util.GreenMail
import com.icegreen.greenmail.util.GreenMailUtil
import com.icegreen.greenmail.util.ServerSetupTest
import de.einkauf.uebersicht.connectors.ConnectorException
import de.einkauf.uebersicht.connectors.ImapConfig
import de.einkauf.uebersicht.connectors.ImapMailSource
import de.einkauf.uebersicht.domain.ImportParser
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.util.Properties
import javax.mail.Session
import javax.mail.internet.InternetAddress
import javax.mail.internet.MimeBodyPart
import javax.mail.internet.MimeMessage
import javax.mail.internet.MimeMultipart

/** Echter IMAP-Server (GreenMail) auf localhost – prüft Anmeldung, Filter, Text-/HTML-Mails und dass nichts verändert wird. */
class ImapTest {
    private lateinit var server: GreenMail
    private val cfg get() = ImapConfig("127.0.0.1", ServerSetupTest.IMAP.port, "me@example.com", "secret", ssl = false)

    @Before fun start() {
        server = GreenMail(ServerSetupTest.SMTP_IMAP); server.start(); server.setUser("me@example.com", "me@example.com", "secret")
        GreenMailUtil.sendTextEmail("me@example.com", "Temu <order@temu.com>", "Your order PO-123-456 has shipped",
            "Order number PO-123-456\nOrder total: 19,99 EUR\nTracking number 00340434292135100186", ServerSetupTest.SMTP)
        GreenMailUtil.sendTextEmail("me@example.com", "Friend <friend@example.org>", "Lunch?", "Not an order mail", ServerSetupTest.SMTP)
        val html = MimeMessage(GreenMailUtil.getSession(ServerSetupTest.SMTP)).apply {
            setFrom(InternetAddress("Klarna <no-reply@klarna.com>")); setRecipients(javax.mail.Message.RecipientType.TO, "me@example.com"); subject = "Invoice"
            setContent(MimeMultipart("alternative").apply { addBodyPart(MimeBodyPart().apply { setContent("<p>Pay <b>49,90 EUR</b> by <i>2030-01-31</i></p><style>x{}</style>", "text/html; charset=utf-8") }) })
        }
        GreenMailUtil.sendMimeMessage(html)
        server.waitForIncomingEmail(3)
    }
    @After fun stop() { server.stop() }

    @Test fun fetchesOnlyKnownSendersAndParsesThem() = runBlocking {
        val msgs = ImapMailSource().fetch(cfg, LocalDate.now().minusDays(1), emptyList())
        assertEquals("friend mail must be filtered out", 2, msgs.size)
        assertTrue(msgs.none { it.from.contains("friend") })
        val temu = msgs.first { it.from.contains("temu") }
        val parsed = ImportParser.parse(temu, emptyList(), emptyList())!!
        assertEquals("PO-123-456", parsed.orderNumber); assertEquals("00340434292135100186", parsed.tracking.first().number)
        val klarna = msgs.first { it.from.contains("klarna") }
        assertTrue("HTML is converted to text and styles removed", klarna.body.contains("49,90 EUR") && !klarna.body.contains("<b>") && !klarna.body.contains("x{}"))
    }

    @Test fun customSenderFilterIsRespected() = runBlocking {
        val msgs = ImapMailSource().fetch(cfg, LocalDate.now().minusDays(1), listOf("example.org"))
        assertEquals(1, msgs.size); assertTrue(msgs[0].from.contains("friend"))
    }

    @Test fun fetchingDoesNotModifyTheMailbox() = runBlocking {
        ImapMailSource().fetch(cfg, LocalDate.now().minusDays(1), emptyList())
        val msgs = server.getManagers().imapHostManager.getInbox(server.getManagers().userManager.getUserByEmail("me@example.com")).messages
        assertEquals(3, msgs.size); assertTrue(msgs.none { it.isSet(javax.mail.Flags.Flag.SEEN) || it.isSet(javax.mail.Flags.Flag.DELETED) })
    }

    @Test fun wrongPasswordIsAuthError() {
        val e = runCatching { runBlocking { ImapMailSource().testConnection(cfg.copy(password = "wrong")) } }.exceptionOrNull() as ConnectorException
        assertEquals(ConnectorException.Kind.AUTH, e.kind)
    }

    @Test fun unreachableServerIsTransient() {
        val e = runCatching { runBlocking { ImapMailSource().testConnection(cfg.copy(port = 1)) } }.exceptionOrNull() as ConnectorException
        assertEquals(ConnectorException.Kind.TRANSIENT, e.kind)
    }

    @Test fun connectionTestAndMissingFolder() = runBlocking {
        ImapMailSource().testConnection(cfg)
        val e = runCatching { ImapMailSource().testConnection(cfg.copy(folder = "Nope")) }.exceptionOrNull() as ConnectorException
        assertEquals(ConnectorException.Kind.NOT_FOUND, e.kind)
    }
}
