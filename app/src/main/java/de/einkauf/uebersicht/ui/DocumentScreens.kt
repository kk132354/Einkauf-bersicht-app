package de.einkauf.uebersicht.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import de.einkauf.uebersicht.R
import de.einkauf.uebersicht.data.db.*
import de.einkauf.uebersicht.domain.DocumentAnalyzer
import de.einkauf.uebersicht.domain.Money
import kotlinx.coroutines.launch

private enum class DocFilter { ALL, UNASSIGNED, UNCERTAIN }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DocumentsScreen(onMenu: () -> Unit, onOpenDocument: (Long) -> Unit) {
    val c = container(); val data = appData(); val scope = rememberCoroutineScope(); val snackbar = rememberSnackbar()
    val docs by data.documents.collectAsState(); val orders by data.orders.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(DocFilter.ALL) }
    var hits by remember { mutableStateOf<Set<Long>?>(null) }
    var pasteDialog by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val orderById = remember(orders) { orders.associateBy { it.id } }
    LaunchedEffect(query, docs) { hits = if (query.isBlank()) null else c.documents.searchIds(query) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            busy = true
            var dup = 0; var fail = 0
            for (u in uris) runCatching { c.documents.importUri(u) }.onSuccess { if (it.duplicate) dup++ }.onFailure { fail++; c.log.error("documents", "Import fehlgeschlagen", it) }
            busy = false
            snackbar.showSnackbar(c.str(R.string.docs_imported, uris.size - dup - fail, dup, fail))
        }
    }
    val shown = remember(docs, hits, filter) {
        docs.filter { d -> (hits == null || d.id in hits!!) && when (filter) {
            DocFilter.ALL -> true; DocFilter.UNASSIGNED -> d.orderId == null; DocFilter.UNCERTAIN -> d.ocrStatus == OcrStatus.UNCERTAIN } }
    }
    ScreenScaffold(stringResource(R.string.nav_documents), onMenu = onMenu, snackbar = snackbar,
        actions = { IconButton(onClick = { pasteDialog = true }) { Icon(Icons.Filled.ContentPaste, stringResource(R.string.add_text_document)) } },
        floatingActionButton = { FloatingActionButton(onClick = { picker.launch(arrayOf("application/pdf", "image/*")) }) { Icon(Icons.Filled.UploadFile, stringResource(R.string.import_documents)) } }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), singleLine = true, leadingIcon = { Icon(Icons.Filled.Search, null) },
                placeholder = { Text(stringResource(R.string.search_documents)) }, shape = RoundedCornerShape(14.dp))
            FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(filter == DocFilter.ALL, { filter = DocFilter.ALL }, label = { Text(stringResource(R.string.all)) })
                FilterChip(filter == DocFilter.UNASSIGNED, { filter = DocFilter.UNASSIGNED }, label = { Text(stringResource(R.string.unassigned)) })
                FilterChip(filter == DocFilter.UNCERTAIN, { filter = DocFilter.UNCERTAIN }, label = { Text(stringResource(R.string.ocr_uncertain)) })
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp))
            LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (shown.isEmpty()) item { EmptyState(Icons.Filled.Description, stringResource(R.string.no_documents), hint = stringResource(R.string.no_documents_hint)) }
                items(shown, key = { it.id }) { d ->
                    Card(Modifier.fillMaxWidth().clickable { onOpenDocument(d.id) }, shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(if (d.mime == "application/pdf") Icons.Filled.PictureAsPdf else Icons.Filled.Description, null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(d.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                Text(listOfNotNull(d.type.label(), d.orderId?.let { orderById[it] }?.let { "${it.shop} · ${it.orderNumber}" } ?: stringResource(R.string.as_unassigned)).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                Text(dateTime(d.createdAt), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (d.ocrStatus != OcrStatus.NONE) StatusChip(d.ocrStatus.label(), d.ocrStatus.color())
                        }
                    }
                }
            }
        }
    }
    if (pasteDialog) {
        var title by remember { mutableStateOf("") }; var text by remember { mutableStateOf("") }
        FormDialog(stringResource(R.string.add_text_document), { pasteDialog = false }, saveEnabled = text.isNotBlank(), onSave = {
            c.documents.importText(title.ifBlank { c.str(R.string.pasted_text) }, text, "paste"); null
        }) {
            OutlinedTextField(title, { title = it }, label = { Text(stringResource(R.string.title)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(text, { text = it }, label = { Text(stringResource(R.string.text)) }, modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DocumentDetailScreen(id: Long, onBack: () -> Unit, onOpenOrder: (Long) -> Unit) {
    val c = container(); val scope = rememberCoroutineScope(); val ctx = LocalContext.current; val snackbar = rememberSnackbar()
    val doc by remember(id) { c.documents.observe(id) }.collectAsState(null)
    val fields by remember(id) { c.documents.observeFields(id) }.collectAsState(emptyList())
    val orders by appData().orders.collectAsState()
    var assign by remember { mutableStateOf(false) }; var delete by remember { mutableStateOf(false) }; var editField by remember { mutableStateOf<DocumentFieldEntity?>(null) }
    var working by remember { mutableStateOf(false) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri: Uri? ->
        if (uri != null) scope.launch { val ok = c.documents.exportTo(id, uri); snackbar.showSnackbar(c.str(if (ok) R.string.exported else R.string.export_failed)) }
    }
    val d = doc
    ScreenScaffold(d?.title ?: "", onBack = onBack, snackbar = snackbar,
        actions = {
            if (d != null) {
                IconButton(onClick = {
                    val send = Intent(Intent.ACTION_SEND).setType(d.mime).putExtra(Intent.EXTRA_STREAM, c.documents.shareUri(d)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    ctx.startActivity(Intent.createChooser(send, null))
                }) { Icon(Icons.Filled.Share, stringResource(R.string.share)) }
                IconButton(onClick = { export.launch(d.fileName) }) { Icon(Icons.Filled.Download, stringResource(R.string.export)) }
                IconButton(onClick = { delete = true }) { Icon(Icons.Filled.Delete, stringResource(R.string.delete)) }
            }
        }) { pad ->
        if (d == null) { EmptyState(Icons.Filled.Description, stringResource(R.string.not_found), Modifier.padding(pad)); return@ScreenScaffold }
        val order = orders.firstOrNull { it.id == d.orderId }
        val visibleFields = fields.filter { it.key != "suggestedOrderId" }
        val suggested = fields.firstOrNull { it.key == "suggestedOrderId" }?.value?.toLongOrNull()?.let { sid -> orders.firstOrNull { it.id == sid } }
        Column(Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (d.mime.startsWith("image/")) AsyncImage(c.documents.fileOf(d), null, Modifier.fillMaxWidth().heightIn(max = 280.dp), contentScale = ContentScale.Fit)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { StatusChip(d.type.label(), StatusColors.info); if (d.ocrStatus != OcrStatus.NONE) StatusChip(d.ocrStatus.label(), d.ocrStatus.color()); StatusChip(d.assignStatus.label(), StatusColors.neutral) }
            if (d.ocrStatus == OcrStatus.UNCERTAIN) InfoBanner(stringResource(R.string.ocr_uncertain_hint), StatusColors.warn, Icons.Filled.HelpOutline)
            if (d.ocrStatus == OcrStatus.FAILED) InfoBanner(stringResource(R.string.ocr_failed_hint), StatusColors.bad, Icons.Filled.ErrorOutline)
            KeyValue(stringResource(R.string.file), d.fileName)
            KeyValue(stringResource(R.string.imported_from), d.importedFrom)
            d.shop?.let { KeyValue(stringResource(R.string.shop), it) }
            d.ocrConfidence?.let { KeyValue(stringResource(R.string.ocr_confidence), "${(it * 100).toInt()} %") }
            SectionTitle(stringResource(R.string.order)) { TextButton(onClick = { assign = true }) { Text(stringResource(R.string.assign)) } }
            if (order != null) TextButton(onClick = { onOpenOrder(order.id) }) { Text("${order.shop} · ${order.orderNumber}") } else Text(stringResource(R.string.as_unassigned))
            if (d.orderId == null && suggested != null) InfoBanner(stringResource(R.string.suggested_order, "${suggested.shop} · ${suggested.orderNumber}"), StatusColors.info, Icons.Filled.Lightbulb, onClick = { scope.launch { c.documents.assign(id, suggested.id) } })
            SectionTitle(stringResource(R.string.extracted_fields)) {
                if (visibleFields.any { !it.confirmed }) TextButton(onClick = { scope.launch { c.documents.confirmOcr(id) } }) { Text(stringResource(R.string.confirm_all)) }
            }
            if (visibleFields.isEmpty()) Text("–")
            visibleFields.forEach { f ->
                val uncertain = !f.confirmed && f.confidence < DocumentAnalyzer.UNCERTAIN_BELOW
                Row(Modifier.fillMaxWidth().clickable { editField = f }, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(fieldLabel(f.key), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(fieldDisplay(f), style = MaterialTheme.typography.bodyMedium)
                    }
                    if (f.confirmed) StatusChip(stringResource(R.string.confirmed), StatusColors.ok, Icons.Filled.CheckCircle)
                    else StatusChip(if (uncertain) stringResource(R.string.uncertain) else stringResource(R.string.unconfirmed), if (uncertain) StatusColors.warn else StatusColors.neutral, if (uncertain) Icons.Filled.HelpOutline else null)
                }
            }
            SectionTitle(stringResource(R.string.ocr_text)) {
                TextButton(enabled = !working, onClick = { scope.launch { working = true; c.documents.analyzeDocument(id); working = false } }) { Text(stringResource(R.string.reanalyze)) }
            }
            if (working) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (d.ocrText.isBlank()) Text(stringResource(R.string.no_text), color = MaterialTheme.colorScheme.onSurfaceVariant)
            else SelectionContainer { Text(d.ocrText, style = MaterialTheme.typography.bodySmall) }
        }
        if (assign) AlertDialog(onDismissRequest = { assign = false }, title = { Text(stringResource(R.string.assign)) },
            text = { var sel by remember { mutableStateOf(d.orderId) }; Column {
                OrderPicker(sel, { sel = it; scope.launch { c.documents.assign(id, it); assign = false } })
            } }, confirmButton = { TextButton(onClick = { assign = false }) { Text(stringResource(R.string.close)) } })
        editField?.let { f ->
            var v by remember(f.id) { mutableStateOf(fieldEditValue(f)) }
            AlertDialog(onDismissRequest = { editField = null }, title = { Text(fieldLabel(f.key)) },
                text = { OutlinedTextField(v, { v = it }, modifier = Modifier.fillMaxWidth()) },
                confirmButton = { TextButton(onClick = { scope.launch { fieldFromEdit(f, v)?.let { nv -> c.documents.saveField(f.copy(value = nv, confirmed = true, confidence = 1f)); editField = null } } }) { Text(stringResource(R.string.confirm)) } },
                dismissButton = { TextButton(onClick = { editField = null }) { Text(stringResource(R.string.cancel)) } })
        }
        if (delete) ConfirmDialog(stringResource(R.string.delete_document_title), stringResource(R.string.delete_document_text), onConfirm = { scope.launch { c.documents.softDelete(id); onBack() } }, onDismiss = { delete = false })
    }
}

/** „total“ wird als „<Minor> <Währung>“ gespeichert; für die Anzeige/Bearbeitung in Dezimalschreibweise umwandeln. */
private fun totalParts(f: DocumentFieldEntity): Pair<Long, String>? =
    if (f.key != "total") null else f.value.split(" ").let { p -> p.getOrNull(0)?.toLongOrNull()?.let { m -> m to (p.getOrNull(1) ?: "EUR") } }

@Composable
private fun fieldDisplay(f: DocumentFieldEntity): String = totalParts(f)?.let { money(it.first, it.second) } ?: f.value

private fun fieldEditValue(f: DocumentFieldEntity): String = totalParts(f)?.let { Money.toInput(it.first, it.second) + " " + it.second } ?: f.value

/** Wandelt die Eingabe zurück; null = ungültig (Dialog bleibt offen). */
private fun fieldFromEdit(f: DocumentFieldEntity, input: String): String? {
    if (f.key != "total") return input
    val cur = totalParts(f)?.second ?: "EUR"
    val num = input.trim().split(" ").first()
    return Money.parse(num, cur)?.let { "$it $cur" }
}
