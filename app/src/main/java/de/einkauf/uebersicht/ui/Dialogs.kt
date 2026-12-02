package de.einkauf.uebersicht.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import de.einkauf.uebersicht.R
import de.einkauf.uebersicht.data.db.*
import de.einkauf.uebersicht.domain.*
import kotlinx.coroutines.launch
import java.time.LocalDate

/** Dialog mit Speichern/Abbrechen. [onSave] gibt eine Fehlermeldung zurück oder null bei Erfolg. */
@Composable
fun FormDialog(title: String, onDismiss: () -> Unit, saveEnabled: Boolean = true, onSave: suspend () -> String?, content: @Composable ColumnScope.() -> Unit) {
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text(title) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) { content(); error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) } } },
        confirmButton = { TextButton(enabled = saveEnabled, onClick = { scope.launch { val e = runCatching { onSave() }.getOrElse { it.userMessage() }; if (e == null) onDismiss() else error = e } }) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
fun OrderPicker(selectedId: Long?, onSelect: (Long?) -> Unit, label: String = stringResource(R.string.order), required: Boolean = false) {
    val orders by appData().orders.collectAsState()
    val sel = orders.firstOrNull { it.id == selectedId }
    DropdownField(label, orders, sel, { "${it.shop} · ${it.orderNumber}" }, { onSelect(it.id) }, noneLabel = if (required) null else stringResource(R.string.none), onNone = if (required) null else ({ onSelect(null) }))
}

@Composable
fun AmountFields(amount: String, onAmount: (String) -> Unit, currency: String, onCurrency: (String) -> Unit, label: String = stringResource(R.string.amount)) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(amount, onAmount, label = { Text(label) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(0.65f),
            isError = amount.isNotBlank() && Money.parse(amount, currency) == null)
        OutlinedTextField(currency, { onCurrency(it.uppercase().take(3)) }, label = { Text(stringResource(R.string.currency)) }, singleLine = true, modifier = Modifier.weight(0.35f), isError = currency.length == 3 && !Money.isValidCurrency(currency))
    }
}

@Composable
fun AddParcelDialog(orderId: Long?, onDismiss: () -> Unit, onSaved: (Long) -> Unit = {}) {
    val c = container()
    val ext by c.extensions.all.collectAsState()
    var tracking by remember { mutableStateOf("") }
    var carrier by remember { mutableStateOf<String?>(null) }
    var order by remember { mutableStateOf(orderId) }
    var label by remember { mutableStateOf("") }
    val extra = remember(ext) { c.extensions.carriers() }
    val all = remember(extra) { Carriers.builtIn + extra }
    val guess = remember(tracking, extra) { if (tracking.length >= 5) CarrierDetector.detect(tracking, extra) else null }
    FormDialog(stringResource(R.string.add_parcel), onDismiss, saveEnabled = CarrierDetector.normalize(tracking).length >= 5, onSave = {
        val id = c.parcels.add(tracking, order, carrier, label.ifBlank { null })
        onSaved(id); null
    }) {
        OutlinedTextField(tracking, { tracking = it }, label = { Text(stringResource(R.string.tracking_number)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        DropdownField(stringResource(R.string.carrier), all, all.firstOrNull { it.code == carrier }, { it.name }, { carrier = it.code },
            noneLabel = guess?.let { g -> if (g.code != Carriers.UNKNOWN) stringResource(R.string.auto_detected, Carriers.displayName(g.code, extra)) else stringResource(R.string.carrier_unknown_auto) } ?: stringResource(R.string.carrier_unknown_auto), onNone = { carrier = null })
        if (orderId == null) OrderPicker(order, { order = it })
        OutlinedTextField(label, { label = it }, label = { Text(stringResource(R.string.label_optional)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
fun PaymentDialog(existing: PaymentEntity?, orderId: Long?, onDismiss: () -> Unit) {
    val c = container()
    var provider by remember { mutableStateOf(existing?.provider ?: "Klarna") }
    var kind by remember { mutableStateOf(existing?.kind ?: PaymentKind.INVOICE) }
    var currency by remember { mutableStateOf(existing?.currency ?: "EUR") }
    var amount by remember { mutableStateOf(existing?.let { Money.toInput(it.amountMinor, it.currency) } ?: "") }
    var due by remember { mutableStateOf(existing?.dueDate) }
    var status by remember { mutableStateOf(existing?.status ?: PaymentStatus.OPEN) }
    var paidDate by remember { mutableStateOf(existing?.paidDate) }
    var reference by remember { mutableStateOf(existing?.reference ?: "") }
    var notes by remember { mutableStateOf(existing?.notes ?: "") }
    var order by remember { mutableStateOf(existing?.orderId ?: orderId) }
    val minor = Money.parse(amount, currency)
    FormDialog(stringResource(if (existing == null) R.string.add_payment else R.string.edit_payment), onDismiss, saveEnabled = minor != null && minor > 0 && provider.isNotBlank() && Money.isValidCurrency(currency), onSave = {
        c.payments.save((existing ?: PaymentEntity(amountMinor = 0)).copy(orderId = order, provider = provider.trim(), kind = kind, amountMinor = minor!!, currency = currency, dueDate = due,
            status = status, paidDate = if (status == PaymentStatus.PAID) paidDate else null, reference = reference.ifBlank { null }, notes = notes)); null
    }) {
        OutlinedTextField(provider, { provider = it }, label = { Text(stringResource(R.string.provider)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        DropdownField(stringResource(R.string.payment_kind), PaymentKind.values().toList(), kind, { it.label() }, { kind = it })
        AmountFields(amount, { amount = it }, currency, { currency = it })
        DateField(stringResource(R.string.due_date), due, { due = it })
        DropdownField(stringResource(R.string.payment_status), listOf(PaymentStatus.OPEN, PaymentStatus.PAID, PaymentStatus.CANCELLED), status, { it.label() }, { status = it })
        if (status == PaymentStatus.PAID) DateField(stringResource(R.string.paid_on), paidDate, { paidDate = it })
        OrderPicker(order, { order = it })
        OutlinedTextField(reference, { reference = it }, label = { Text(stringResource(R.string.reference)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(notes, { notes = it }, label = { Text(stringResource(R.string.notes)) }, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
fun InstallmentPlanDialog(orderId: Long?, onDismiss: () -> Unit) {
    val c = container()
    var provider by remember { mutableStateOf("Klarna") }
    var amount by remember { mutableStateOf("") }
    var currency by remember { mutableStateOf("EUR") }
    var count by remember { mutableStateOf("3") }
    var first by remember { mutableStateOf<Long?>(LocalDate.now().plusMonths(1).toEpochDay()) }
    var order by remember { mutableStateOf(orderId) }
    val minor = Money.parse(amount, currency); val n = count.toIntOrNull()
    FormDialog(stringResource(R.string.add_installment_plan), onDismiss, saveEnabled = minor != null && minor > 0 && n != null && n in 2..60 && first != null, onSave = {
        c.payments.createInstallmentPlan(order, provider.trim().ifBlank { "Klarna" }, minor!!, currency, n!!, LocalDate.ofEpochDay(first!!)); null
    }) {
        OutlinedTextField(provider, { provider = it }, label = { Text(stringResource(R.string.provider)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        AmountFields(amount, { amount = it }, currency, { currency = it }, stringResource(R.string.total_amount))
        OutlinedTextField(count, { count = it.filter(Char::isDigit).take(2) }, label = { Text(stringResource(R.string.installment_count)) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
        DateField(stringResource(R.string.first_due_date), first, { first = it }, clearable = false)
        OrderPicker(order, { order = it })
        if (minor != null && n != null && n in 2..60) {
            val parts = de.einkauf.uebersicht.data.repo.PaymentRepository.splitEvenly(minor, n)
            Text(stringResource(R.string.installment_preview, money(parts.last(), currency), n), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
fun RefundDialog(existing: RefundEntity?, orderId: Long?, returnId: Long?, onDismiss: () -> Unit) {
    val c = container()
    var currency by remember { mutableStateOf(existing?.currency ?: "EUR") }
    var amount by remember { mutableStateOf(existing?.let { Money.toInput(it.amountMinor, it.currency) } ?: "") }
    var date by remember { mutableStateOf(existing?.date) }
    var status by remember { mutableStateOf(existing?.status ?: RefundStatus.EXPECTED) }
    var order by remember { mutableStateOf(existing?.orderId ?: orderId) }
    var notes by remember { mutableStateOf(existing?.notes ?: "") }
    val minor = Money.parse(amount, currency)
    FormDialog(stringResource(if (existing == null) R.string.add_refund else R.string.edit_refund), onDismiss, saveEnabled = minor != null && minor > 0 && Money.isValidCurrency(currency), onSave = {
        c.payments.saveRefund((existing ?: RefundEntity(amountMinor = 0)).copy(orderId = order, returnId = existing?.returnId ?: returnId, amountMinor = minor!!, currency = currency, status = status, date = if (status == RefundStatus.RECEIVED) date else null, notes = notes)); null
    }) {
        AmountFields(amount, { amount = it }, currency, { currency = it })
        DropdownField(stringResource(R.string.refund_status), RefundStatus.values().toList(), status, { it.label() }, { status = it })
        if (status == RefundStatus.RECEIVED) DateField(stringResource(R.string.received_on), date, { date = it })
        OrderPicker(order, { order = it })
        OutlinedTextField(notes, { notes = it }, label = { Text(stringResource(R.string.notes)) }, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
fun ReturnDialog(existing: ReturnEntity?, orderId: Long?, onDismiss: () -> Unit) {
    val c = container()
    var order by remember { mutableStateOf(existing?.orderId ?: orderId) }
    var reason by remember { mutableStateOf(existing?.reason ?: "") }
    var status by remember { mutableStateOf(existing?.status ?: ReturnStatus.PLANNED) }
    var deadline by remember { mutableStateOf(existing?.deadline) }
    var currency by remember { mutableStateOf(existing?.currency ?: "EUR") }
    var amount by remember { mutableStateOf(existing?.expectedRefundMinor?.let { Money.toInput(it, currency) } ?: "") }
    var tracking by remember { mutableStateOf(existing?.trackingNumber ?: "") }
    var notes by remember { mutableStateOf(existing?.notes ?: "") }
    var deadlineAuto by remember { mutableStateOf(existing?.deadline == null) }
    LaunchedEffect(order) { if (deadlineAuto) order?.let { deadline = c.returns.deadlineFor(it) } }
    val minor = if (amount.isBlank()) null else Money.parse(amount, currency)
    FormDialog(stringResource(if (existing == null) R.string.add_return else R.string.edit_return), onDismiss, saveEnabled = order != null && (amount.isBlank() || minor != null), onSave = {
        c.returns.save((existing ?: ReturnEntity(orderId = order!!)).copy(orderId = order!!, reason = reason, status = status, deadline = deadline, expectedRefundMinor = minor, currency = currency, trackingNumber = tracking.ifBlank { null }, notes = notes)); null
    }) {
        OrderPicker(order, { order = it }, required = true)
        DateField(stringResource(R.string.return_deadline), deadline, { deadline = it; deadlineAuto = it == null })
        DropdownField(stringResource(R.string.return_status), ReturnStatus.values().toList(), status, { it.label() }, { status = it })
        OutlinedTextField(reason, { reason = it }, label = { Text(stringResource(R.string.return_reason)) }, modifier = Modifier.fillMaxWidth())
        AmountFields(amount, { amount = it }, currency, { currency = it }, stringResource(R.string.expected_refund))
        OutlinedTextField(tracking, { tracking = it }, label = { Text(stringResource(R.string.return_tracking)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(notes, { notes = it }, label = { Text(stringResource(R.string.notes)) }, modifier = Modifier.fillMaxWidth())
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TagsDialog(orderId: Long, onDismiss: () -> Unit) {
    val c = container(); val data = appData(); val scope = rememberCoroutineScope()
    val tags by data.tags.collectAsState(); val links by data.orderTags.collectAsState()
    var name by remember { mutableStateOf("") }
    val mine = links.filter { it.orderId == orderId }.map { it.tagId }.toSet()
    AlertDialog(onDismissRequest = onDismiss, title = { Text(stringResource(R.string.tags)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    tags.forEach { t -> FilterChip(t.id in mine, { scope.launch { if (t.id in mine) c.org.removeTag(orderId, t.id) else c.org.addTag(orderId, t.name) } }, { Text("#${t.name}") }) }
                }
                OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.new_tag)) }, singleLine = true,
                    trailingIcon = { TextButton(enabled = name.isNotBlank(), onClick = { scope.launch { c.org.addTag(orderId, name); name = "" } }) { Text(stringResource(R.string.add)) } })
            }
        }, confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.done)) } })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CollectionsDialog(orderId: Long, onDismiss: () -> Unit) {
    val c = container(); val data = appData(); val scope = rememberCoroutineScope()
    val colls by data.collections.collectAsState(); val links by data.collectionOrders.collectAsState()
    var name by remember { mutableStateOf("") }
    val mine = links.filter { it.orderId == orderId }.map { it.collectionId }.toSet()
    AlertDialog(onDismissRequest = onDismiss, title = { Text(stringResource(R.string.collections)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    colls.forEach { t -> FilterChip(t.id in mine, { scope.launch { if (t.id in mine) c.org.removeFromCollection(t.id, orderId) else c.org.addToCollection(t.id, orderId) } }, { Text(t.name) }) }
                }
                OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.new_collection)) }, singleLine = true,
                    trailingIcon = { TextButton(enabled = name.isNotBlank(), onClick = { scope.launch { val id = c.org.createCollection(name); c.org.addToCollection(id, orderId); name = "" } }) { Text(stringResource(R.string.add)) } })
            }
        }, confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.done)) } })
}
