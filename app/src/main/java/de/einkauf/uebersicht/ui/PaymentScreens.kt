package de.einkauf.uebersicht.ui

import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.einkauf.uebersicht.R
import de.einkauf.uebersicht.core.Integrations
import de.einkauf.uebersicht.data.db.*
import de.einkauf.uebersicht.domain.*
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth

@Composable
private fun SummaryTile(label: String, value: String, color: androidx.compose.ui.graphics.Color, modifier: Modifier = Modifier) {
    Card(modifier, shape = RoundedCornerShape(14.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(12.dp)) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = color)
        }
    }
}

@Composable
fun PaymentsScreen(onMenu: () -> Unit, onOpenOrder: (Long) -> Unit, onStats: () -> Unit) {
    val c = container(); val data = appData(); val scope = rememberCoroutineScope()
    val payments by data.payments.collectAsState(); val refunds by data.refunds.collectAsState(); val orders by data.orders.collectAsState()
    var tab by rememberSaveable { mutableStateOf(0) }
    var dialog by remember { mutableStateOf<String?>(null) }
    var fabMenu by remember { mutableStateOf(false) }
    var editPayment by remember { mutableStateOf<PaymentEntity?>(null) }
    var editRefund by remember { mutableStateOf<RefundEntity?>(null) }
    var deletePayment by remember { mutableStateOf<PaymentEntity?>(null) }
    val fin = remember(orders, payments, refunds) { FinanceCalculator.summarize(orders, payments, refunds, LocalDate.now()) }
    val orderById = remember(orders) { orders.associateBy { it.id } }
    val open = payments.filter { it.status == PaymentStatus.OPEN }.sortedBy { it.dueDate ?: Long.MAX_VALUE }
    val paid = payments.filter { it.status == PaymentStatus.PAID }.sortedByDescending { it.paidDate ?: 0 }

    ScreenScaffold(stringResource(R.string.nav_payments), onMenu = onMenu, actions = { IconButton(onClick = onStats) { Icon(Icons.Filled.BarChart, stringResource(R.string.statistics)) } },
        floatingActionButton = {
            Box {
                FloatingActionButton(onClick = { fabMenu = true }) { Icon(Icons.Filled.Add, stringResource(R.string.add)) }
                DropdownMenu(fabMenu, { fabMenu = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.add_payment)) }, onClick = { fabMenu = false; editPayment = null; dialog = "payment" })
                    DropdownMenuItem(text = { Text(stringResource(R.string.add_installment_plan)) }, onClick = { fabMenu = false; dialog = "plan" })
                    DropdownMenuItem(text = { Text(stringResource(R.string.add_refund)) }, onClick = { fabMenu = false; editRefund = null; dialog = "refund" })
                }
            }
        }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SummaryTile(stringResource(R.string.open), money(fin.openEur, "EUR"), if (fin.overdueEur > 0) StatusColors.bad else StatusColors.warn, Modifier.weight(1f))
                SummaryTile(stringResource(R.string.actual_spend), money(fin.actualSpendEur, "EUR"), MaterialTheme.colorScheme.onSurface, Modifier.weight(1f))
            }
            if (fin.overdueEur > 0) Box(Modifier.padding(horizontal = 16.dp)) { InfoBanner(stringResource(R.string.overdue_total, money(fin.overdueEur, "EUR")), StatusColors.bad, Icons.Filled.Warning) }
            if (fin.unconvertedCurrencies.isNotEmpty()) Box(Modifier.padding(horizontal = 16.dp)) { InfoBanner(stringResource(R.string.unconverted_hint, fin.unconvertedCurrencies.joinToString()), StatusColors.warn, Icons.Filled.CurrencyExchange) }
            TabRow(selectedTabIndex = tab, containerColor = MaterialTheme.colorScheme.background) {
                Tab(tab == 0, { tab = 0 }, text = { Text(stringResource(R.string.open_tab, open.size)) })
                Tab(tab == 1, { tab = 1 }, text = { Text(stringResource(R.string.paid_tab, paid.size)) })
                Tab(tab == 2, { tab = 2 }, text = { Text(stringResource(R.string.refunds_tab, refunds.size)) })
            }
            LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (tab < 2) {
                    val list = if (tab == 0) open else paid
                    if (list.isEmpty()) item { EmptyState(Icons.Filled.Payments, stringResource(R.string.no_payments)) }
                    items(list, key = { it.id }) { p ->
                        val overdue = p.status == PaymentStatus.OPEN && p.dueDate != null && p.dueDate!! < today()
                        Card(Modifier.fillMaxWidth().clickable { editPayment = p; dialog = "payment" }, shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(money(p.amountMinor, p.currency), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                    Text(listOfNotNull(p.provider, p.kind.label() + (if (p.installmentNo != null) " ${p.installmentNo}/${p.installmentCount}" else "")).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                                    p.orderId?.let { orderById[it] }?.let { Text("${it.shop} · ${it.orderNumber}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                                    if (p.status == PaymentStatus.OPEN) p.dueDate?.let { Text(stringResource(R.string.due_on, date(it)), style = MaterialTheme.typography.bodySmall, color = if (overdue) StatusColors.bad else MaterialTheme.colorScheme.onSurfaceVariant) }
                                    else p.paidDate?.let { Text(stringResource(R.string.paid_on_date, date(it)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    StatusChip(p.status.label(overdue), p.status.color(overdue), p.status.icon(overdue))
                                    Row {
                                        if (p.status == PaymentStatus.OPEN) IconButton(onClick = { scope.launch { c.payments.markPaid(p.id) } }) { Icon(Icons.Filled.CheckCircleOutline, stringResource(R.string.mark_paid)) }
                                        else IconButton(onClick = { scope.launch { c.payments.markOpen(p.id) } }) { Icon(Icons.Filled.Undo, stringResource(R.string.mark_open)) }
                                        IconButton(onClick = { deletePayment = p }) { Icon(Icons.Filled.Delete, stringResource(R.string.delete)) }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    if (refunds.isEmpty()) item { EmptyState(Icons.Filled.Replay, stringResource(R.string.no_refunds)) }
                    items(refunds, key = { it.id }) { r ->
                        Card(Modifier.fillMaxWidth().clickable { editRefund = r; dialog = "refund" }, shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(money(r.amountMinor, r.currency), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                    r.orderId?.let { orderById[it] }?.let { Text("${it.shop} · ${it.orderNumber}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                                    Text(date(r.date), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                StatusChip(r.status.label(), r.status.color())
                                if (r.status == RefundStatus.EXPECTED) IconButton(onClick = { scope.launch { c.payments.markRefundReceived(r.id) } }) { Icon(Icons.Filled.CheckCircleOutline, stringResource(R.string.mark_received)) }
                                IconButton(onClick = { scope.launch { c.payments.deleteRefund(r.id) } }) { Icon(Icons.Filled.Delete, stringResource(R.string.delete)) }
                            }
                        }
                    }
                }
            }
        }
    }
    when (dialog) {
        "payment" -> PaymentDialog(editPayment, null) { dialog = null }
        "plan" -> InstallmentPlanDialog(null) { dialog = null }
        "refund" -> RefundDialog(editRefund, null, null) { dialog = null }
    }
    deletePayment?.let { p -> ConfirmDialog(stringResource(R.string.delete_payment_title), stringResource(R.string.delete_payment_text), onConfirm = { scope.launch { c.payments.softDelete(p.id) } }, onDismiss = { deletePayment = null }) }
}

@Composable
fun BarChart(values: List<Pair<String, Long>>, modifier: Modifier = Modifier) {
    val max = (values.maxOfOrNull { it.second } ?: 0L).coerceAtLeast(1L)
    val color = MaterialTheme.colorScheme.primary
    val neg = StatusColors.ok
    Column(modifier) {
        Canvas(Modifier.fillMaxWidth().height(120.dp)) {
            val bw = size.width / (values.size.coerceAtLeast(1) * 1.5f)
            values.forEachIndexed { i, (_, v) ->
                val h = (kotlin.math.abs(v).toFloat() / max) * size.height
                drawRect(if (v >= 0) color else neg, topLeft = Offset(i * bw * 1.5f + bw * 0.25f, size.height - h), size = Size(bw, h.coerceAtLeast(1f)))
            }
        }
        Row(Modifier.fillMaxWidth()) { values.forEach { Text(it.first, Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1) } }
    }
}

@Composable
fun StatsScreen(onBack: () -> Unit) {
    val c = container(); val data = appData(); val scope = rememberCoroutineScope(); val snackbar = rememberSnackbar()
    val settings by c.settings.state.collectAsState()
    val orders by data.orders.collectAsState(); val payments by data.payments.collectAsState(); val refunds by data.refunds.collectAsState()
    val rates by remember { c.db.meta().observeRates() }.collectAsState(emptyList())
    var rateDialog by remember { mutableStateOf(false) }
    val fin = remember(orders, payments, refunds) { FinanceCalculator.summarize(orders, payments, refunds, LocalDate.now()) }
    val months = remember(fin) {
        val now = YearMonth.now(); (11 downTo 0).map { now.minusMonths(it.toLong()) }.map { it.monthValue.toString().padStart(2, '0') to (fin.perMonth[it] ?: 0L) }
    }
    val ratesUpdated = stringResource(R.string.rates_updated)
    ScreenScaffold(stringResource(R.string.statistics), onBack = onBack, snackbar = snackbar) { pad ->
        Column(Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SummaryTile(stringResource(R.string.total_purchase_value), money(fin.totalPurchaseEur, "EUR"), MaterialTheme.colorScheme.onSurface, Modifier.weight(1f))
                SummaryTile(stringResource(R.string.actual_spend), money(fin.actualSpendEur, "EUR"), MaterialTheme.colorScheme.primary, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SummaryTile(stringResource(R.string.paid), money(fin.paidEur, "EUR"), StatusColors.ok, Modifier.weight(1f))
                SummaryTile(stringResource(R.string.open), money(fin.openEur, "EUR"), StatusColors.warn, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SummaryTile(stringResource(R.string.refunded), money(fin.refundedEur, "EUR"), StatusColors.info, Modifier.weight(1f))
                SummaryTile(stringResource(R.string.refunds_expected), money(fin.expectedRefundsEur, "EUR"), StatusColors.neutral, Modifier.weight(1f))
            }
            Text(stringResource(R.string.stats_explainer), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (fin.unconvertedCurrencies.isNotEmpty()) InfoBanner(stringResource(R.string.unconverted_hint, fin.unconvertedCurrencies.joinToString()), StatusColors.warn, Icons.Filled.CurrencyExchange)
            SectionTitle(stringResource(R.string.monthly_spend))
            BarChart(months)
            SectionTitle(stringResource(R.string.yearly_spend))
            if (fin.perYear.isEmpty()) Text("–")
            fin.perYear.toSortedMap(compareByDescending { it }).forEach { (y, v) -> KeyValue(y.toString(), money(v, "EUR")) }
            SectionTitle(stringResource(R.string.spend_per_shop))
            if (fin.perShop.isEmpty()) Text("–")
            fin.perShop.entries.sortedByDescending { it.value }.forEach { (s, v) -> KeyValue(s, money(v, "EUR")) }
            SectionTitle(stringResource(R.string.exchange_rates)) {
                TextButton(onClick = { rateDialog = true }) { Text(stringResource(R.string.add_rate)) }
            }
            Text(stringResource(R.string.exchange_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            rates.groupBy { it.currency }.forEach { (cur, l) -> val r = l.first(); KeyValue(cur, "1 $cur = ${"%.4f".format(r.eurPerUnit)} EUR · ${date(r.date)} · ${r.source}") }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (settings.isEnabled(Integrations.ECB_RATES)) OutlinedButton(onClick = { scope.launch { val r = c.sync.refreshRates(); if (r.isSuccess) { c.orders.recomputeFx(); snackbar.showSnackbar(ratesUpdated) } else snackbar.showSnackbar(r.exceptionOrNull()?.userMessage() ?: "") } }) { Text(stringResource(R.string.refresh_rates)) }
                OutlinedButton(onClick = { scope.launch { val n = c.orders.recomputeFx(); snackbar.showSnackbar(c.str(R.string.recomputed_n, n)) } }) { Text(stringResource(R.string.recompute_eur)) }
            }
        }
    }
    if (rateDialog) {
        var cur by remember { mutableStateOf("USD") }; var rate by remember { mutableStateOf("") }; var day by remember { mutableStateOf<Long?>(today()) }
        val r = rate.replace(',', '.').toDoubleOrNull()
        FormDialog(stringResource(R.string.add_rate), { rateDialog = false }, saveEnabled = Money.isValidCurrency(cur) && cur.length == 3 && cur != "EUR" && r != null && r > 0 && day != null, onSave = {
            c.db.meta().upsertRate(ExchangeRateEntity(cur, day!!, r!!, "manual")); c.orders.recomputeFx(); null
        }) {
            OutlinedTextField(cur, { cur = it.uppercase().take(3) }, label = { Text(stringResource(R.string.currency)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(rate, { rate = it }, label = { Text(stringResource(R.string.rate_eur_per_unit, cur)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            DateField(stringResource(R.string.rate_date), day, { day = it }, clearable = false)
        }
    }
}
