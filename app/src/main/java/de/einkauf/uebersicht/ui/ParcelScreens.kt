package de.einkauf.uebersicht.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.einkauf.uebersicht.R
import de.einkauf.uebersicht.core.Integrations
import de.einkauf.uebersicht.data.db.*
import de.einkauf.uebersicht.domain.Carriers
import kotlinx.coroutines.launch

@Composable
fun ParcelsScreen(onMenu: () -> Unit, onOpen: (Long) -> Unit, onOpenOrder: (Long) -> Unit) {
    val c = container(); val data = appData(); val scope = rememberCoroutineScope(); val snackbar = rememberSnackbar()
    val settings by c.settings.state.collectAsState()
    val parcels by data.parcels.collectAsState(); val orders by data.orders.collectAsState()
    var tab by rememberSaveable { mutableStateOf(0) }
    var add by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    val ext by c.extensions.all.collectAsState()
    val extra = remember(ext) { c.extensions.carriers() }
    val trackingEnabled = settings.isEnabled(Integrations.DHL_API) || settings.isEnabled(Integrations.TRACK17)
    val orderById = remember(orders) { orders.associateBy { it.id } }
    val active = parcels.filter { it.status != ParcelStatus.DELIVERED && it.status != ParcelStatus.RETURNED }
    val done = parcels.filter { it.status == ParcelStatus.DELIVERED || it.status == ParcelStatus.RETURNED }
    val shown = if (tab == 0) active else done
    val noSource = stringResource(R.string.no_tracking_source)
    ScreenScaffold(stringResource(R.string.nav_parcels), onMenu = onMenu, snackbar = snackbar, actions = {
        if (refreshing) CircularProgressIndicator(Modifier.size(24.dp).padding(2.dp), strokeWidth = 2.dp)
        else IconButton(onClick = {
            if (!trackingEnabled) { scope.launch { snackbar.showSnackbar(noSource) }; return@IconButton }
            scope.launch { refreshing = true; val r = c.sync.syncTracking(); refreshing = false; snackbar.showSnackbar(c.str(R.string.tracking_result, r.checked, r.updated, r.failed)) }
        }) { Icon(Icons.Filled.Refresh, stringResource(R.string.refresh)) }
    }, floatingActionButton = { FloatingActionButton(onClick = { add = true }) { Icon(Icons.Filled.Add, stringResource(R.string.add_parcel)) } }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            TabRow(selectedTabIndex = tab, containerColor = MaterialTheme.colorScheme.background) {
                Tab(tab == 0, { tab = 0 }, text = { Text(stringResource(R.string.in_transit_tab, active.size)) })
                Tab(tab == 1, { tab = 1 }, text = { Text(stringResource(R.string.delivered_tab, done.size)) })
            }
            if (!trackingEnabled) InfoBanner(stringResource(R.string.tracking_disabled_hint), StatusColors.neutral)
            if (shown.isEmpty()) EmptyState(Icons.Filled.LocalShipping, stringResource(R.string.no_parcels))
            else LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(shown, key = { it.id }) { p ->
                    Card(Modifier.fillMaxWidth().clickable { onOpen(p.id) }, shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(p.status.icon(), null, tint = p.status.color(), modifier = Modifier.size(28.dp)); Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                val numberLine = "${Carriers.displayName(p.carrier, extra)} · ${p.trackingNumber}"
                                if (p.label.isNullOrBlank()) Text(numberLine, style = MaterialTheme.typography.titleSmall)
                                else { Text(p.label!!, style = MaterialTheme.typography.titleSmall); Text(numberLine, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                                p.orderId?.let { orderById[it] }?.let { Text("${it.shop} · ${it.orderNumber}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                                p.estimatedDelivery?.let { Text(stringResource(R.string.eta, date(it)), style = MaterialTheme.typography.bodySmall) }
                                if (p.delayNotified && p.status != ParcelStatus.DELIVERED) Text(stringResource(R.string.delayed), style = MaterialTheme.typography.bodySmall, color = StatusColors.bad)
                            }
                            StatusChip(p.status.label(), p.status.color())
                        }
                    }
                }
            }
        }
    }
    if (add) AddParcelDialog(null, { add = false }, onSaved = { onOpen(it) })
}

@Composable
fun ParcelDetailScreen(parcelId: Long, onBack: () -> Unit, onOpenOrder: (Long) -> Unit) {
    val c = container(); val scope = rememberCoroutineScope(); val ctx = LocalContext.current; val snackbar = rememberSnackbar()
    val settings by c.settings.state.collectAsState()
    val parcel by remember(parcelId) { c.parcels.observe(parcelId) }.collectAsState(null)
    val events by remember(parcelId) { c.parcels.observeEvents(parcelId) }.collectAsState(emptyList())
    val orders by appData().orders.collectAsState()
    val ext by c.extensions.all.collectAsState()
    val extra = remember(ext) { c.extensions.carriers() }
    var busy by remember { mutableStateOf(false) }
    var statusMenu by remember { mutableStateOf(false) }
    var assign by remember { mutableStateOf(false) }
    var delete by remember { mutableStateOf(false) }
    val p = parcel
    if (p == null) { ScreenScaffold(stringResource(R.string.nav_parcels), onBack = onBack) { Box(Modifier.padding(it).fillMaxSize(), contentAlignment = Alignment.Center) { Text(stringResource(R.string.not_found)) } }; return }
    val trackingEnabled = settings.isEnabled(Integrations.DHL_API) || settings.isEnabled(Integrations.TRACK17)
    val url = Carriers.trackingUrl(p.carrier, p.trackingNumber, extra)
    val noSource = stringResource(R.string.no_tracking_source)
    ScreenScaffold(p.trackingNumber, onBack = onBack, snackbar = snackbar, actions = {
        IconButton(onClick = { delete = true }) { Icon(Icons.Filled.Delete, stringResource(R.string.delete)) }
    }) { pad ->
        Column(Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 32.dp)) {
            Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        StatusChip(p.status.label(), p.status.color(), p.status.icon())
                        Spacer(Modifier.weight(1f))
                        Box {
                            TextButton(onClick = { statusMenu = true }) { Text(stringResource(R.string.set_status_manually)) }
                            DropdownMenu(statusMenu, { statusMenu = false }) { ParcelStatus.values().forEach { s -> DropdownMenuItem(text = { Text(s.label()) }, onClick = { statusMenu = false; scope.launch { c.parcels.setManualStatus(p.id, s) } }) } }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    KeyValue(stringResource(R.string.carrier), Carriers.displayName(p.carrier, extra))
                    KeyValue(stringResource(R.string.eta_label), date(p.estimatedDelivery))
                    KeyValue(stringResource(R.string.last_checked), dateTime(p.lastCheckedAt))
                    KeyValue(stringResource(R.string.status_source), p.statusSource)
                    val order = orders.firstOrNull { it.id == p.orderId }
                    Row(Modifier.padding(top = 6.dp).clickable { if (order != null) onOpenOrder(order.id) else assign = true }, verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.ShoppingBag, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                        Text(order?.let { "${it.shop} · ${it.orderNumber}" } ?: stringResource(R.string.assign_order), color = MaterialTheme.colorScheme.primary)
                        if (order != null) TextButton(onClick = { assign = true }) { Text(stringResource(R.string.change)) }
                    }
                }
            }
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = !busy, onClick = {
                    if (!trackingEnabled) { scope.launch { snackbar.showSnackbar(noSource) }; return@Button }
                    scope.launch { busy = true; val r = c.sync.syncTracking(listOf(p.id)); busy = false; snackbar.showSnackbar(c.str(R.string.tracking_result, r.checked, r.updated, r.failed)) }
                }) { if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Icon(Icons.Filled.Refresh, null); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.refresh)) }
                url?.let { u -> OutlinedButton(onClick = { openUrl(ctx, u) }) { Icon(Icons.Filled.OpenInNew, null); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.open_tracking)) } }
            }
            SectionTitle(stringResource(R.string.history))
            if (events.isEmpty()) Text(stringResource(R.string.no_events), color = MaterialTheme.colorScheme.onSurfaceVariant)
            events.forEach { e ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Icon(e.status.icon(), null, tint = e.status.color(), modifier = Modifier.size(20.dp)); Spacer(Modifier.width(10.dp))
                    Column { Text(e.description, style = MaterialTheme.typography.bodyMedium); Text(listOfNotNull(dateTime(e.time), e.location).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }
    }
    if (assign) {
        var sel by remember { mutableStateOf(p.orderId) }
        AlertDialog(onDismissRequest = { assign = false }, title = { Text(stringResource(R.string.assign_order)) },
            text = { OrderPicker(sel, { sel = it }) },
            confirmButton = { TextButton(onClick = { scope.launch { c.parcels.update(p.copy(orderId = sel)) }; assign = false }) { Text(stringResource(R.string.save)) } },
            dismissButton = { TextButton(onClick = { assign = false }) { Text(stringResource(R.string.cancel)) } })
    }
    if (delete) ConfirmDialog(stringResource(R.string.delete_parcel_title), stringResource(R.string.delete_parcel_text), onConfirm = { scope.launch { c.parcels.softDelete(p.id); onBack() } }, onDismiss = { delete = false })
}
