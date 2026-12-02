package de.einkauf.uebersicht.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.einkauf.uebersicht.R
import de.einkauf.uebersicht.core.ImageStore
import de.einkauf.uebersicht.data.db.*
import de.einkauf.uebersicht.domain.*
import kotlinx.coroutines.launch
import java.time.LocalDate

// ------------------------------------------------------------------ Produkte

@Composable
fun ProductsScreen(onMenu: () -> Unit, onOpenOrder: (Long) -> Unit) {
    val data = appData()
    val products by data.products.collectAsState(); val items by data.items.collectAsState(); val orders by data.orders.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    var edit by remember { mutableStateOf<ProductEntity?>(null) }
    val usage = remember(items) { items.groupBy { it.product.id } }
    val orderById = remember(orders) { orders.associateBy { it.id } }
    val shown = remember(products, query) { products.filter { query.isBlank() || listOfNotNull(it.name, it.variant, it.shop, it.seller, it.notes).any { f -> f.contains(query, true) } } }
    ScreenScaffold(stringResource(R.string.nav_products), onMenu = onMenu) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), singleLine = true, leadingIcon = { Icon(Icons.Filled.Search, null) },
                placeholder = { Text(stringResource(R.string.search_products)) }, shape = RoundedCornerShape(14.dp))
            if (shown.isEmpty()) EmptyState(Icons.Filled.Inventory2, stringResource(R.string.no_products), hint = stringResource(R.string.no_products_hint))
            LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(shown, key = { it.id }) { p ->
                    val uses = usage[p.id].orEmpty()
                    Card(Modifier.fillMaxWidth().clickable { edit = p }, shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            ProductImage(p.imageUri, fallbackText = p.name, size = 64); Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(p.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 2)
                                p.variant?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                                Text(listOf(p.shop, stringResource(R.string.in_n_orders, uses.map { it.item.orderId }.distinct().size)).filter { it.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
    edit?.let { p ->
        val uses = usage[p.id].orEmpty()
        ProductDialog(p, uses.map { it.item.orderId }.distinct().mapNotNull { orderById[it] }, onOpenOrder) { edit = null }
    }
}

@Composable
private fun ProductDialog(p: ProductEntity, orders: List<OrderEntity>, onOpenOrder: (Long) -> Unit, onDismiss: () -> Unit) {
    val c = container(); val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(p.name) }; var variant by remember { mutableStateOf(p.variant ?: "") }
    var seller by remember { mutableStateOf(p.seller ?: "") }; var url by remember { mutableStateOf(p.url ?: "") }
    var notes by remember { mutableStateOf(p.notes) }; var image by remember { mutableStateOf(p.imageUri) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri -> if (uri != null) scope.launch { ImageStore.import(ctx, uri)?.let { image = it } } }
    FormDialog(stringResource(R.string.edit_product), onDismiss, saveEnabled = name.isNotBlank(), onSave = {
        c.orders.updateProduct(p.copy(name = name.trim(), variant = variant.ifBlank { null }, seller = seller.ifBlank { null }, url = url.ifBlank { null }, notes = notes, imageUri = image)); null
    }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ProductImage(image, fallbackText = name, size = 64); Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = { pick.launch("image/*") }) { Text(stringResource(R.string.choose_image)) }
            if (image != null) TextButton(onClick = { image = null }) { Text(stringResource(R.string.remove)) }
        }
        OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.product_name)) }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(variant, { variant = it }, label = { Text(stringResource(R.string.variant)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(seller, { seller = it }, label = { Text(stringResource(R.string.seller)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(url, { url = it }, label = { Text(stringResource(R.string.product_url)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(notes, { notes = it }, label = { Text(stringResource(R.string.notes)) }, modifier = Modifier.fillMaxWidth())
        if (orders.isNotEmpty()) {
            Text(stringResource(R.string.used_in_orders), style = MaterialTheme.typography.labelMedium)
            orders.forEach { o -> TextButton(onClick = { onDismiss(); onOpenOrder(o.id) }) { Text("${o.shop} · ${o.orderNumber}") } }
        }
    }
}

// ------------------------------------------------------------------ Retouren

@Composable
fun ReturnsScreen(onMenu: () -> Unit, onOpenOrder: (Long) -> Unit) {
    val c = container(); val data = appData(); val scope = rememberCoroutineScope()
    val returns by data.returns.collectAsState(); val orders by data.orders.collectAsState(); val refunds by data.refunds.collectAsState()
    var dialog by remember { mutableStateOf(false) }; var edit by remember { mutableStateOf<ReturnEntity?>(null) }
    var refundFor by remember { mutableStateOf<ReturnEntity?>(null) }; var delete by remember { mutableStateOf<ReturnEntity?>(null) }
    val orderById = remember(orders) { orders.associateBy { it.id } }
    val alerts = remember(returns, refunds) { RefundMonitor.missing(returns, refunds, LocalDate.now()) }
    val alertByReturn = remember(alerts) { alerts.associateBy { it.returnId } }
    val sorted = remember(returns) { returns.sortedWith(compareBy<ReturnEntity> { it.status in listOf(ReturnStatus.REFUNDED, ReturnStatus.REJECTED, ReturnStatus.CANCELLED) }.thenBy { it.deadline ?: Long.MAX_VALUE }) }
    ScreenScaffold(stringResource(R.string.nav_returns), onMenu = onMenu, floatingActionButton = { FloatingActionButton(onClick = { edit = null; dialog = true }) { Icon(Icons.Filled.Add, stringResource(R.string.add_return)) } }) { pad ->
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (alerts.isNotEmpty()) item { InfoBanner(stringResource(R.string.missing_refunds_banner, alerts.size), StatusColors.bad, Icons.Filled.ReportProblem) }
            if (sorted.isEmpty()) item { EmptyState(Icons.Filled.AssignmentReturn, stringResource(R.string.no_returns)) }
            items(sorted, key = { it.id }) { r ->
                val o = orderById[r.orderId]
                val days = r.deadline?.let { it - today() }
                val finished = r.status in listOf(ReturnStatus.REFUNDED, ReturnStatus.REJECTED, ReturnStatus.CANCELLED)
                val alert = alertByReturn[r.id]
                Card(Modifier.fillMaxWidth().clickable { edit = r; dialog = true }, shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(o?.let { "${it.shop} · ${it.orderNumber}" } ?: "?", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            StatusChip(r.status.label(), r.status.color())
                        }
                        if (r.reason.isNotBlank()) Text(r.reason, style = MaterialTheme.typography.bodyMedium)
                        if (r.deadline != null && !finished) {
                            val col = when { days!! < 0 -> StatusColors.bad; days <= 3 -> StatusColors.warn; else -> MaterialTheme.colorScheme.onSurfaceVariant }
                            Text(when { days < 0 -> stringResource(R.string.deadline_passed, date(r.deadline)); days == 0L -> stringResource(R.string.deadline_today); else -> stringResource(R.string.deadline_in_days, date(r.deadline), days.toInt()) }, style = MaterialTheme.typography.bodySmall, color = col)
                        }
                        r.expectedRefundMinor?.let { Text(stringResource(R.string.expected_refund) + ": " + money(it, r.currency), style = MaterialTheme.typography.bodySmall) }
                        if (alert != null) InfoBanner(stringResource(R.string.refund_missing_detail, money(alert.expectedMinor - alert.receivedMinor, r.currency), alert.daysWaiting.toInt()), StatusColors.bad, Icons.Filled.ReportProblem)
                        Row {
                            TextButton(onClick = { o?.let { onOpenOrder(it.id) } }) { Text(stringResource(R.string.open_order)) }
                            if (!finished) TextButton(onClick = { refundFor = r }) { Text(stringResource(R.string.record_refund)) }
                            Spacer(Modifier.weight(1f))
                            IconButton(onClick = { delete = r }) { Icon(Icons.Filled.Delete, stringResource(R.string.delete)) }
                        }
                    }
                }
            }
        }
    }
    if (dialog) ReturnDialog(edit, null) { dialog = false }
    refundFor?.let { r -> RefundDialog(null, r.orderId, r.id) { refundFor = null } }
    delete?.let { r -> ConfirmDialog(stringResource(R.string.delete_return_title), stringResource(R.string.delete_return_text), onConfirm = { scope.launch { c.returns.softDelete(r.id) } }, onDismiss = { delete = null }) }
}
