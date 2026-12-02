package de.einkauf.uebersicht.ui

import androidx.compose.foundation.clickable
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
import de.einkauf.uebersicht.core.DashboardCard
import de.einkauf.uebersicht.core.Integrations
import de.einkauf.uebersicht.data.db.*
import de.einkauf.uebersicht.domain.*
import kotlinx.coroutines.launch
import java.time.LocalDate

@Composable
private fun DashCard(title: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onMore: (() -> Unit)?, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(8.dp))
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                if (onMore != null) TextButton(onClick = onMore) { Text(stringResource(R.string.show_all)) }
            }
            content()
        }
    }
}

@Composable
private fun Line(left: String, right: String? = null, sub: String? = null, onClick: (() -> Unit)? = null, rightColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface) {
    Row(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(left, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
            sub?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1) }
        }
        right?.let { Text(it, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = rightColor) }
    }
}

@Composable
fun HomeScreen(onMenu: () -> Unit, onNavigate: (String) -> Unit, onOpenOrder: (Long) -> Unit, onOpenParcel: (Long) -> Unit) {
    val c = container(); val data = appData(); val scope = rememberCoroutineScope(); val snackbar = rememberSnackbar()
    val settings by c.settings.state.collectAsState(); val health by c.health.state.collectAsState()
    val orders by data.orders.collectAsState(); val parcels by data.parcels.collectAsState(); val payments by data.payments.collectAsState()
    val returns by data.returns.collectAsState(); val refunds by data.refunds.collectAsState()
    val conflicts by data.openConflicts.collectAsState(); val newImports by data.newCandidateCount.collectAsState()
    var syncing by remember { mutableStateOf(false) }
    val orderById = remember(orders) { orders.associateBy { it.id } }
    val alerts = remember(returns, refunds) { RefundMonitor.missing(returns, refunds, LocalDate.now()) }
    var duplicates by remember { mutableStateOf(0) }
    LaunchedEffect(orders) { duplicates = runCatching { c.orders.detectDuplicates().size }.getOrDefault(0) }
    val fin = remember(orders, payments, refunds) { FinanceCalculator.summarize(orders, payments, refunds, LocalDate.now()) }
    val unreachable = Integrations.all.filter { settings.isEnabled(it) && health[it]?.unreachable == true }
    val anySource = settings.enabledIntegrations.isNotEmpty()
    val syncDone = stringResource(R.string.sync_done)
    val noSource = stringResource(R.string.no_sync_source)

    ScreenScaffold(stringResource(R.string.nav_home), onMenu = onMenu, snackbar = snackbar, actions = {
        if (syncing) CircularProgressIndicator(Modifier.size(24.dp).padding(2.dp), strokeWidth = 2.dp)
        else IconButton(onClick = {
            if (!anySource) { scope.launch { snackbar.showSnackbar(noSource) }; return@IconButton }
            scope.launch { syncing = true; c.sync.syncAll(); syncing = false; snackbar.showSnackbar(syncDone) }
        }) { Icon(Icons.Filled.Sync, stringResource(R.string.sync_now)) }
    }) { pad ->
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Column {
                    if (conflicts.isNotEmpty()) InfoBanner(stringResource(R.string.banner_conflicts, conflicts.size), StatusColors.warn, Icons.Filled.CompareArrows, onClick = { onNavigate("conflicts") })
                    if (newImports > 0) InfoBanner(stringResource(R.string.banner_imports, newImports), StatusColors.info, Icons.Filled.Inbox, onClick = { onNavigate("imports") })
                    if (alerts.isNotEmpty()) InfoBanner(stringResource(R.string.missing_refunds_banner, alerts.size), StatusColors.bad, Icons.Filled.ReportProblem, onClick = { onNavigate("returns") })
                    if (duplicates > 0) InfoBanner(stringResource(R.string.banner_duplicates, duplicates), StatusColors.warn, Icons.Filled.ContentCopy, onClick = { onNavigate("duplicates") })
                    unreachable.forEach { id -> InfoBanner(stringResource(R.string.banner_unreachable, integrationName(id)), StatusColors.bad, Icons.Filled.CloudOff, onClick = { onNavigate("settings/integrations") }) }
                    if (!anySource && orders.isEmpty()) InfoBanner(stringResource(R.string.banner_no_sources), StatusColors.neutral, Icons.Filled.Info, onClick = { onNavigate("settings/integrations") })
                }
            }
            val visible = settings.dashboardOrder.filter { it !in settings.dashboardHidden }
            items(visible, key = { it.name }) { card ->
                when (card) {
                    DashboardCard.RECENT_ORDERS -> DashCard(stringResource(R.string.card_recent_orders), Icons.Filled.ShoppingBag, { onNavigate("orders") }) {
                        val recent = orders.filter { !it.archived }.sortedByDescending { it.orderDate ?: it.importedAt / 86_400_000 }.take(4)
                        if (recent.isEmpty()) Text(stringResource(R.string.no_orders), style = MaterialTheme.typography.bodySmall)
                        recent.forEach { Line("${it.shop} · ${it.orderNumber}", money(it.totalMinor, it.currency), date(it.orderDate), { onOpenOrder(it.id) }) }
                    }
                    DashboardCard.OPEN_PAYMENTS -> DashCard(stringResource(R.string.card_open_payments), Icons.Filled.Payments, { onNavigate("payments") }) {
                        val open = payments.filter { it.status == PaymentStatus.OPEN }.sortedBy { it.dueDate ?: Long.MAX_VALUE }
                        Text(money(fin.openEur, "EUR"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = if (fin.overdueEur > 0) StatusColors.bad else MaterialTheme.colorScheme.onSurface)
                        if (open.isEmpty()) Text(stringResource(R.string.no_open_payments), style = MaterialTheme.typography.bodySmall)
                        open.take(3).forEach { p ->
                            val overdue = p.dueDate != null && p.dueDate!! < today()
                            Line(p.provider.ifBlank { p.kind.label() }, money(p.amountMinor, p.currency), p.dueDate?.let { stringResource(R.string.due_on, date(it)) }, { onNavigate("payments") }, if (overdue) StatusColors.bad else MaterialTheme.colorScheme.onSurface)
                        }
                    }
                    DashboardCard.PARCELS_IN_TRANSIT -> DashCard(stringResource(R.string.card_parcels), Icons.Filled.LocalShipping, { onNavigate("parcels") }) {
                        val act = parcels.filter { it.status != ParcelStatus.DELIVERED && it.status != ParcelStatus.RETURNED }.take(4)
                        if (act.isEmpty()) Text(stringResource(R.string.no_parcels_in_transit), style = MaterialTheme.typography.bodySmall)
                        act.forEach { p -> Line(p.label ?: p.trackingNumber, p.status.label(), p.orderId?.let { orderById[it] }?.let { "${it.shop} · ${it.orderNumber}" }, { onOpenParcel(p.id) }) }
                    }
                    DashboardCard.RETURN_DEADLINES -> DashCard(stringResource(R.string.card_return_deadlines), Icons.Filled.AssignmentReturn, { onNavigate("returns") }) {
                        val rs = returns.filter { it.deadline != null && it.status in listOf(ReturnStatus.PLANNED, ReturnStatus.REQUESTED) }.sortedBy { it.deadline }.take(3)
                        val open = orders.filter { o -> !o.archived && o.status == OrderStatus.DELIVERED && returns.none { it.orderId == o.id } }.mapNotNull { o ->
                            val d = ReturnDeadline.forOrder(o, parcels, settings.returnDaysFor(o.shop)); if (d != null && d >= today()) o to d else null }.sortedBy { it.second }.take(3)
                        if (rs.isEmpty() && open.isEmpty()) Text(stringResource(R.string.no_deadlines), style = MaterialTheme.typography.bodySmall)
                        rs.forEach { r -> Line(orderById[r.orderId]?.let { "${it.shop} · ${it.orderNumber}" } ?: "?", date(r.deadline), null, { onNavigate("returns") }) }
                        open.forEach { (o, d) -> Line("${o.shop} · ${o.orderNumber}", date(d), stringResource(R.string.return_window), { onOpenOrder(o.id) }) }
                    }
                    DashboardCard.LATEST_REFUNDS -> DashCard(stringResource(R.string.card_refunds), Icons.Filled.Replay, { onNavigate("payments") }) {
                        val rs = refunds.sortedByDescending { it.date ?: 0 }.take(4)
                        if (rs.isEmpty()) Text(stringResource(R.string.no_refunds), style = MaterialTheme.typography.bodySmall)
                        rs.forEach { r -> Line(r.orderId?.let { orderById[it] }?.let { "${it.shop} · ${it.orderNumber}" } ?: "–", money(r.amountMinor, r.currency), r.status.label() + " · " + date(r.date), { onNavigate("payments") }) }
                    }
                    DashboardCard.NEW_IMPORTS -> DashCard(stringResource(R.string.card_new_imports), Icons.Filled.Inbox, { onNavigate("imports") }) {
                        val cs by data.pendingCandidates.collectAsState()
                        val news = cs.filter { it.status == CandidateStatus.NEW }
                        if (news.isEmpty()) Text(stringResource(R.string.no_new_imports), style = MaterialTheme.typography.bodySmall)
                        news.take(3).forEach { Line(it.title, null, it.sender, { onNavigate("imports") }) }
                    }
                }
            }
            item { Text(stringResource(R.string.last_sync, settings.lastSyncAt?.let { dateTime(it) } ?: "–"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

@Composable
fun integrationName(id: String): String = stringResource(when (id) {
    Integrations.EMAIL -> R.string.int_email; Integrations.NOTIFICATION_LISTENER -> R.string.int_listener
    Integrations.DHL_API -> R.string.int_dhl; Integrations.TRACK17 -> R.string.int_17track; else -> R.string.int_ecb })
