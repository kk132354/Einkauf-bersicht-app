package de.einkauf.uebersicht.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import de.einkauf.uebersicht.core.Mailbox
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.einkauf.uebersicht.R
import de.einkauf.uebersicht.core.Integrations
import de.einkauf.uebersicht.data.db.*
import de.einkauf.uebersicht.domain.*
import kotlinx.coroutines.launch
import java.time.LocalDate

@Composable
fun ImportScreen(onBack: () -> Unit, onOpenOrder: (Long) -> Unit, onSettings: () -> Unit) {
    val c = container(); val data = appData(); val scope = rememberCoroutineScope(); val snackbar = rememberSnackbar()
    val cands by data.pendingCandidates.collectAsState(); val settings by c.settings.state.collectAsState(); val boxes by c.mailboxes.boxes.collectAsState()
    var mailDialog by remember { mutableStateOf(false) }; var pasteDialog by remember { mutableStateOf(false) }
    var detail by remember { mutableStateOf<ImportCandidateEntity?>(null) }
    var busy by remember { mutableStateOf(false) }
    val emailReady = settings.isEnabled(Integrations.EMAIL) && boxes.any { it.enabled }
    val newOnes = cands.filter { it.status == CandidateStatus.NEW }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            busy = true
            for (u in uris) {
                val mime = c.app.contentResolver.getType(u) ?: ""
                runCatching {
                    if (mime.startsWith("text/") || mime == "message/rfc822") {
                        val text = c.app.contentResolver.openInputStream(u)!!.use { it.readBytes().toString(Charsets.UTF_8) }
                        c.candidates.ingest(RawMessage(subject = u.lastPathSegment ?: "file", body = text, dateMillis = System.currentTimeMillis()), "file", null, null, false)
                    } else c.documents.importUri(u, from = "file")
                }.onFailure { c.log.error("import", "Datei konnte nicht importiert werden", it) }
            }
            busy = false
        }
    }
    ScreenScaffold(stringResource(R.string.import_inbox), onBack = onBack, snackbar = snackbar, actions = {
        if (newOnes.isNotEmpty()) TextButton(onClick = { scope.launch { val n = c.candidates.importAllNew(); snackbar.showSnackbar(c.str(R.string.imported_n, n)) } }) { Text(stringResource(R.string.import_all)) }
    }) { pad ->
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.import_intro), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { if (emailReady) mailDialog = true else scope.launch { snackbar.showSnackbar(c.str(R.string.email_not_ready)) } }, Modifier.weight(1f)) { Icon(Icons.Filled.Email, null); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.from_email)) }
                        OutlinedButton(onClick = { pasteDialog = true }, Modifier.weight(1f)) { Icon(Icons.Filled.ContentPaste, null); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.paste_text)) }
                    }
                    OutlinedButton(onClick = { files.launch(arrayOf("text/*", "message/rfc822", "application/pdf", "image/*")) }, Modifier.fillMaxWidth()) { Icon(Icons.Filled.UploadFile, null); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.from_files)) }
                    if (!emailReady) InfoBanner(stringResource(R.string.email_hint), StatusColors.neutral, onClick = onSettings)
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
            if (cands.isEmpty()) item { EmptyState(Icons.Filled.Inbox, stringResource(R.string.no_candidates)) }
            items(cands, key = { it.id }) { cd ->
                val parsed = remember(cd.parsedJson) { cd.parsedJson?.let { runCatching { ParsedImport.fromJson(it) }.getOrNull() } }
                Card(Modifier.fillMaxWidth().clickable { detail = cd }, shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(cd.title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 2)
                            if (cd.status == CandidateStatus.FAILED) StatusChip(stringResource(R.string.not_recognized), StatusColors.bad)
                            else if (parsed != null && parsed.confidence < 0.7f) StatusChip(stringResource(R.string.uncertain), StatusColors.warn, Icons.Filled.HelpOutline)
                        }
                        Text(listOf(cd.sender, dateTime(cd.receivedAt)).filter { it.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        if (parsed != null) Text(listOfNotNull(parsed.shop, parsed.orderNumber, parsed.totalMinor?.let { money(it, parsed.currency ?: "EUR") }, parsed.tracking.firstOrNull()?.number).joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
    detail?.let { cd -> CandidateDialog(cd, { detail = null }, onOpenOrder) }
    if (mailDialog) {
        var since by remember { mutableStateOf<Long?>(today() - 30) }
        var box by remember { mutableStateOf<Mailbox?>(null) }
        var loading by remember { mutableStateOf(false) }
        AlertDialog(onDismissRequest = { if (!loading) mailDialog = false }, title = { Text(stringResource(R.string.load_emails)) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.first_import_hint), style = MaterialTheme.typography.bodySmall)
                DateField(stringResource(R.string.since_date), since, { since = it }, clearable = false)
                DropdownField(stringResource(R.string.mailbox), boxes, box, { it.label }, { box = it }, noneLabel = stringResource(R.string.all), onNone = { box = null })
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            } },
            confirmButton = { TextButton(enabled = !loading && since != null, onClick = { scope.launch {
                loading = true
                val r = c.sync.syncMail(box?.id, LocalDate.ofEpochDay(since!!), autoApply = false)
                loading = false; mailDialog = false
                snackbar.showSnackbar(c.str(R.string.mail_result, r.fetched, r.newCandidates, r.failedBoxes))
            } }) { Text(stringResource(R.string.load)) } },
            dismissButton = { TextButton(enabled = !loading, onClick = { mailDialog = false }) { Text(stringResource(R.string.cancel)) } })
    }
    if (pasteDialog) {
        var title by remember { mutableStateOf("") }; var text by remember { mutableStateOf("") }
        FormDialog(stringResource(R.string.paste_text), { pasteDialog = false }, saveEnabled = text.isNotBlank(), onSave = {
            val cd = c.candidates.ingest(RawMessage(subject = title, body = text, dateMillis = System.currentTimeMillis()), "paste", null, null, false)
            if (cd == null) c.str(R.string.already_known) else null
        }) {
            OutlinedTextField(title, { title = it }, label = { Text(stringResource(R.string.title)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(text, { text = it }, label = { Text(stringResource(R.string.text)) }, modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp))
        }
    }
}

@Composable
private fun CandidateDialog(cd: ImportCandidateEntity, onDismiss: () -> Unit, onOpenOrder: (Long) -> Unit) {
    val c = container(); val scope = rememberCoroutineScope()
    val parsed = remember(cd.parsedJson) { cd.parsedJson?.let { runCatching { ParsedImport.fromJson(it) }.getOrNull() } }
    var shop by remember { mutableStateOf(parsed?.shop ?: "") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(cd.title, maxLines = 2) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(listOf(cd.sender, dateTime(cd.receivedAt)).filter { it.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
            if (parsed == null) Text(stringResource(R.string.nothing_recognized), color = StatusColors.bad)
            else {
                if (parsed.warnings.isNotEmpty()) InfoBanner(parsed.warnings.joinToString("\n"), StatusColors.warn, Icons.Filled.Warning)
                OutlinedTextField(shop, { shop = it }, label = { Text(stringResource(R.string.shop)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                parsed.orderNumber?.let { KeyValue(stringResource(R.string.order_number), it) }
                parsed.orderDate?.let { KeyValue(stringResource(R.string.order_date), date(it)) }
                parsed.status?.let { KeyValue(stringResource(R.string.status), it.label()) }
                parsed.totalMinor?.let { KeyValue(stringResource(R.string.total), money(it, parsed.currency ?: "EUR")) }
                parsed.items.forEach { KeyValue(stringResource(R.string.product), "${it.quantity}× ${it.name}" + (it.unitMinor?.let { m -> " (" + money(m, parsed.currency ?: "EUR") + ")" } ?: "")) }
                parsed.tracking.forEach { KeyValue(stringResource(R.string.tracking_number), "${it.number} (${it.carrier})") }
                parsed.payments.forEach { KeyValue(stringResource(R.string.nav_payments), "${it.provider} ${money(it.amountMinor, it.currency)}" + (it.dueDate?.let { d -> " · " + date(d) } ?: "")) }
                parsed.refunds.forEach { KeyValue(stringResource(R.string.refund), money(it.amountMinor, it.currency)) }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            HorizontalDivider()
            Text(stringResource(R.string.original_text), style = MaterialTheme.typography.labelMedium)
            Text(cd.rawText.take(2000), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } },
        confirmButton = {
            if (parsed != null && cd.status != CandidateStatus.IMPORTED) TextButton(onClick = { scope.launch {
                c.candidates.importCandidate(cd.id, shop.ifBlank { null }).onSuccess { o -> onDismiss(); o.orderId?.let(onOpenOrder) }.onFailure { error = it.userMessage() }
            } }) { Text(stringResource(R.string.import_action)) }
        },
        dismissButton = { Row {
            TextButton(onClick = { scope.launch { c.candidates.ignore(cd.id); onDismiss() } }) { Text(stringResource(R.string.ignore)) }
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
        } })
}
