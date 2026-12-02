package de.einkauf.uebersicht.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import de.einkauf.uebersicht.data.db.*
import de.einkauf.uebersicht.data.repo.UndoResult
import de.einkauf.uebersicht.domain.DuplicateDetector
import kotlinx.coroutines.launch

@Composable
private fun conflictValue(field: String, v: String?): String {
    if (v == null) return "–"
    return when (field) {
        "status" -> runCatching { OrderStatus.valueOf(v).label() }.getOrNull() ?: runCatching { ParcelStatus.valueOf(v).label() }.getOrNull() ?: v
        "orderDate" -> v.toLongOrNull()?.let { date(it) } ?: v
        else -> v
    }
}

@Composable
fun ConflictsScreen(onBack: () -> Unit, onOpenOrder: (Long) -> Unit) {
    val c = container(); val scope = rememberCoroutineScope()
    val conflicts by appData().openConflicts.collectAsState(); val orders by appData().orders.collectAsState()
    ScreenScaffold(stringResource(R.string.conflicts), onBack = onBack) { pad ->
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { Text(stringResource(R.string.conflicts_intro), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (conflicts.isEmpty()) item { EmptyState(Icons.Filled.CheckCircle, stringResource(R.string.no_conflicts)) }
            items(conflicts, key = { it.id }) { cf ->
                val o = if (cf.entityType == "order") orders.firstOrNull { it.id == cf.entityId } else null
                Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(o?.let { "${it.shop} · ${it.orderNumber}" } ?: stringResource(R.string.parcel), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text(fieldLabel(cf.field), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Column(Modifier.weight(1f)) { Text(stringResource(R.string.current_value, cf.existingSource), style = MaterialTheme.typography.labelSmall); Text(conflictValue(cf.field, cf.existingValue)) }
                            Column(Modifier.weight(1f)) { Text(stringResource(R.string.new_value, cf.incomingSource), style = MaterialTheme.typography.labelSmall); Text(conflictValue(cf.field, cf.incomingValue)) }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { scope.launch { c.conflicts.resolve(cf.id, false) } }, Modifier.weight(1f)) { Text(stringResource(R.string.keep_current)) }
                            Button(onClick = { scope.launch { c.conflicts.resolve(cf.id, true) } }, Modifier.weight(1f)) { Text(stringResource(R.string.use_new)) }
                        }
                        o?.let { TextButton(onClick = { onOpenOrder(it.id) }) { Text(stringResource(R.string.open_order)) } }
                    }
                }
            }
        }
    }
}

@Composable
fun DuplicatesScreen(onBack: () -> Unit, onOpenOrder: (Long) -> Unit) {
    val c = container(); val scope = rememberCoroutineScope(); val orders by appData().orders.collectAsState()
    var dups by remember { mutableStateOf<List<DuplicateDetector.Dup>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<DuplicateDetector.Dup?>(null) }
    LaunchedEffect(orders) { dups = c.orders.detectDuplicates(); loaded = true }
    ScreenScaffold(stringResource(R.string.duplicates), onBack = onBack) { pad ->
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (loaded && dups.isEmpty()) item { EmptyState(Icons.Filled.CheckCircle, stringResource(R.string.no_duplicates)) }
            items(dups, key = { "${it.a.id}-${it.b.id}" }) { d ->
                Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        StatusChip(stringResource(if (d.match == DuplicateDetector.Match.EXACT) R.string.dup_exact else R.string.dup_possible), if (d.match == DuplicateDetector.Match.EXACT) StatusColors.bad else StatusColors.warn)
                        listOf(d.a, d.b).forEach { o ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("${o.shop} · ${o.orderNumber}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                    Text(listOf(date(o.orderDate), money(o.totalMinor, o.currency), o.source).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                TextButton(onClick = { onOpenOrder(o.id) }) { Text(stringResource(R.string.open)) }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { scope.launch { c.orders.dismissDuplicate(d.a.id, d.b.id); dups = c.orders.detectDuplicates() } }, Modifier.weight(1f)) { Text(stringResource(R.string.not_duplicate)) }
                            Button(onClick = { confirm = d }, Modifier.weight(1f)) { Text(stringResource(R.string.merge)) }
                        }
                    }
                }
            }
        }
    }
    confirm?.let { d ->
        AlertDialog(onDismissRequest = { confirm = null }, title = { Text(stringResource(R.string.merge)) },
            text = { Text(stringResource(R.string.merge_text, "${d.a.shop} · ${d.a.orderNumber}", "${d.b.shop} · ${d.b.orderNumber}")) },
            confirmButton = { TextButton(onClick = { scope.launch { c.orders.mergeDuplicates(d.a.id, d.b.id); confirm = null; dups = c.orders.detectDuplicates() } }) { Text(stringResource(R.string.merge_keep_first)) } },
            dismissButton = { TextButton(onClick = { scope.launch { c.orders.mergeDuplicates(d.b.id, d.a.id); confirm = null; dups = c.orders.detectDuplicates() } }) { Text(stringResource(R.string.merge_keep_second)) } })
    }
}

@Composable
fun TrashScreen(onBack: () -> Unit) {
    val c = container(); val scope = rememberCoroutineScope()
    val orders by remember { c.orders.observeDeleted() }.collectAsState(emptyList())
    val parcels by remember { c.parcels.observeDeleted() }.collectAsState(emptyList())
    val docs by remember { c.documents.observeDeleted() }.collectAsState(emptyList())
    var purge by remember { mutableStateOf<(suspend () -> Unit)?>(null) }
    @Composable fun Row3(title: String, sub: String, restore: suspend () -> Unit, delete: suspend () -> Unit) {
        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text(title, style = MaterialTheme.typography.bodyMedium, maxLines = 1); Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                IconButton(onClick = { scope.launch { restore() } }) { Icon(Icons.Filled.RestoreFromTrash, stringResource(R.string.restore)) }
                IconButton(onClick = { purge = delete }) { Icon(Icons.Filled.DeleteForever, stringResource(R.string.delete_forever)) }
            }
        }
    }
    ScreenScaffold(stringResource(R.string.trash), onBack = onBack) { pad ->
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (orders.isEmpty() && parcels.isEmpty() && docs.isEmpty()) item { EmptyState(Icons.Filled.Delete, stringResource(R.string.trash_empty)) }
            items(orders, key = { "o${it.id}" }) { o -> Row3("${o.shop} · ${o.orderNumber}", stringResource(R.string.nav_orders), { c.orders.restore(o.id) }, { c.orders.purge(o.id) }) }
            items(parcels, key = { "p${it.id}" }) { p -> Row3(p.label ?: p.trackingNumber, stringResource(R.string.nav_parcels), { c.parcels.restore(p.id) }, { c.parcels.purge(p.id) }) }
            items(docs, key = { "d${it.id}" }) { d -> Row3(d.title, stringResource(R.string.nav_documents), { c.documents.restore(d.id) }, { c.documents.purge(d.id) }) }
        }
    }
    purge?.let { action -> ConfirmDialog(stringResource(R.string.delete_forever), stringResource(R.string.delete_forever_text), onConfirm = { scope.launch { action() } }, onDismiss = { purge = null }) }
}

@Composable
fun HistoryScreen(onBack: () -> Unit) {
    val c = container(); val scope = rememberCoroutineScope(); val snackbar = rememberSnackbar()
    val changes by remember { c.history.observe() }.collectAsState(emptyList())
    val msgs = mapOf(
        UndoResult.DONE to R.string.undo_done, UndoResult.NOT_FOUND to R.string.undo_not_found, UndoResult.ALREADY_UNDONE to R.string.undo_already,
        UndoResult.CHANGED_SINCE to R.string.undo_changed_since, UndoResult.UNSUPPORTED to R.string.undo_unsupported)
    ScreenScaffold(stringResource(R.string.history), onBack = onBack, snackbar = snackbar) { pad ->
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Text(stringResource(R.string.history_intro), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (changes.isEmpty()) item { EmptyState(Icons.Filled.History, stringResource(R.string.no_history)) }
            items(changes, key = { it.id }) { ch ->
                Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(ch.description.ifBlank { "${ch.entityType} ${ch.action}" }, style = MaterialTheme.typography.bodyMedium)
                            Text(dateTime(ch.time) + if (ch.undone) " · " + stringResource(R.string.undone) else "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (!ch.undone) TextButton(onClick = { scope.launch { val r = c.history.undo(ch.id); snackbar.showSnackbar(c.str(msgs.getValue(r))) } }) { Text(stringResource(R.string.undo)) }
                    }
                }
            }
        }
    }
}
