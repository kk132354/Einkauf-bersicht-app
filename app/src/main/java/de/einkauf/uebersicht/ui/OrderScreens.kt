package de.einkauf.uebersicht.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import de.einkauf.uebersicht.R
import de.einkauf.uebersicht.core.ImageStore
import de.einkauf.uebersicht.data.db.*
import de.einkauf.uebersicht.data.repo.ItemDraft
import de.einkauf.uebersicht.domain.*
import kotlinx.coroutines.launch

private class ItemEdit(name: String = "", variant: String = "", qty: String = "1", price: String = "", image: String? = null, url: String = "", status: ItemStatus = ItemStatus.ORDERED) {
    var name by mutableStateOf(name); var variant by mutableStateOf(variant); var qty by mutableStateOf(qty)
    var price by mutableStateOf(price); var image by mutableStateOf(image); var url by mutableStateOf(url); var status by mutableStateOf(status)
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun OrderEditScreen(orderId: Long?, onBack: () -> Unit, onSaved: (Long) -> Unit) {
    val c = container(); val data = appData(); val scope = rememberCoroutineScope(); val ctx = LocalContext.current
    val accounts by data.accounts.collectAsState(); val orders by data.orders.collectAsState()
    var loaded by remember { mutableStateOf(orderId == null) }
    var existing by remember { mutableStateOf<OrderEntity?>(null) }
    var shop by remember { mutableStateOf("") }; var accountId by remember { mutableStateOf<Long?>(null) }
    var number by remember { mutableStateOf("") }; var odate by remember { mutableStateOf<Long?>(today()) }
    var status by remember { mutableStateOf(OrderStatus.ORDERED) }; var total by remember { mutableStateOf("") }; var currency by remember { mutableStateOf("EUR") }
    var seller by remember { mutableStateOf("") }; var url by remember { mutableStateOf("") }; var category by remember { mutableStateOf("") }; var notes by remember { mutableStateOf("") }
    val items = remember { mutableStateListOf<ItemEdit>() }
    var error by remember { mutableStateOf<String?>(null) }
    var pickIndex by remember { mutableStateOf(-1) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null && pickIndex in items.indices) scope.launch { ImageStore.import(ctx, uri)?.let { items[pickIndex].image = it } }
    }
    LaunchedEffect(orderId) {
        if (orderId != null) {
            c.orders.get(orderId)?.let { o ->
                existing = o; shop = o.shop; accountId = o.accountId; number = o.orderNumber; odate = o.orderDate; status = o.status
                total = Money.toInput(o.totalMinor, o.currency); currency = o.currency; seller = o.seller ?: ""; url = o.url ?: ""; category = o.category ?: ""; notes = o.notes
                c.db.orders().getItems(orderId).forEach { ip -> items += ItemEdit(ip.product.name, ip.product.variant ?: "", ip.item.quantity.toString(), Money.toInput(ip.item.unitMinor, ip.item.currency), ip.product.imageUri, ip.product.url ?: "", ip.item.status) }
            }
            loaded = true
        }
    }
    val knownShops = remember(orders) { (listOf("Temu", "SHEIN") + orders.map { it.shop }).distinct() }
    val totalMinor = if (total.isBlank()) null else Money.parse(total, currency)
    val dupMsg = stringResource(R.string.err_order_exists)
    val needMsg = stringResource(R.string.err_required)
    val invalidMsg = stringResource(R.string.err_invalid_amount)

    ScreenScaffold(title = stringResource(if (orderId == null) R.string.new_order else R.string.edit_order), onBack = onBack, actions = {
        TextButton(onClick = {
            scope.launch {
                if (shop.isBlank() || number.isBlank()) { error = needMsg; return@launch }
                if (total.isNotBlank() && totalMinor == null || !Money.isValidCurrency(currency)) { error = invalidMsg; return@launch }
                val drafts = items.filter { it.name.isNotBlank() }.map { ie ->
                    ItemDraft(ie.name.trim(), ie.qty.toIntOrNull() ?: 1, ie.price.takeIf { it.isNotBlank() }?.let { Money.parse(it, currency) }, ie.variant.ifBlank { null }, ie.image, ie.url.ifBlank { null }, seller.ifBlank { null }, ie.status)
                }
                if (existing == null && orders.any { it.shop.equals(shop.trim(), true) && DuplicateDetector.normalizeNumber(it.orderNumber) == DuplicateDetector.normalizeNumber(number) && it.accountId == accountId }) { error = dupMsg; return@launch }
                val base = existing ?: OrderEntity(shop = shop.trim(), orderNumber = number.trim())
                val id = c.orders.saveManual(base.copy(shop = shop.trim(), accountId = accountId, orderNumber = number.trim(), orderDate = odate, status = status, totalMinor = totalMinor, currency = currency,
                    seller = seller.ifBlank { null }, url = url.ifBlank { null }, category = category.ifBlank { null }, notes = notes), drafts)
                onSaved(id)
            }
        }) { Text(stringResource(R.string.save)) }
    }) { pad ->
        if (!loaded) { Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }; return@ScreenScaffold }
        Column(Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            error?.let { InfoBanner(it, StatusColors.bad, Icons.Filled.ErrorOutline) }
            OutlinedTextField(shop, { shop = it; accountId = null }, label = { Text(stringResource(R.string.shop)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { knownShops.forEach { s -> AssistChip(onClick = { shop = s; accountId = null }, label = { Text(s) }) } }
            val shopAccounts = accounts.filter { it.shop.equals(shop.trim(), true) && it.active }
            if (shopAccounts.isNotEmpty()) DropdownField(stringResource(R.string.account), shopAccounts, shopAccounts.firstOrNull { it.id == accountId }, { it.name }, { accountId = it.id }, noneLabel = stringResource(R.string.none), onNone = { accountId = null })
            OutlinedTextField(number, { number = it }, label = { Text(stringResource(R.string.order_number)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            DateField(stringResource(R.string.order_date), odate, { odate = it })
            DropdownField(stringResource(R.string.order_status), OrderStatus.values().toList(), status, { it.label() }, { status = it })
            AmountFields(total, { total = it }, currency, { currency = it }, stringResource(R.string.total))
            val sum = items.sumOf { (Money.parse(it.price, currency) ?: 0L) * (it.qty.toLongOrNull() ?: 1L) }
            if (sum > 0 && sum != totalMinor) TextButton(onClick = { total = Money.toInput(sum, currency) }) { Text(stringResource(R.string.use_items_sum, money(sum, currency))) }
            OutlinedTextField(seller, { seller = it }, label = { Text(stringResource(R.string.seller)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(url, { url = it }, label = { Text(stringResource(R.string.order_link)) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth())
            OutlinedTextField(category, { category = it }, label = { Text(stringResource(R.string.category)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            SectionTitle(stringResource(R.string.products)) { TextButton(onClick = { items += ItemEdit() }) { Icon(Icons.Filled.Add, null); Text(stringResource(R.string.add)) } }
            items.forEachIndexed { i, it ->
                Card(shape = RoundedCornerShape(14.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.clickable { pickIndex = i; picker.launch("image/*") }) { ProductImage(it.image, fallbackText = it.name.ifBlank { "+" }) }
                            Spacer(Modifier.width(10.dp))
                            OutlinedTextField(it.name, { v -> it.name = v }, label = { Text(stringResource(R.string.product_name)) }, singleLine = true, modifier = Modifier.weight(1f))
                            IconButton(onClick = { items.removeAt(i) }) { Icon(Icons.Filled.Delete, stringResource(R.string.delete)) }
                        }
                        OutlinedTextField(it.variant, { v -> it.variant = v }, label = { Text(stringResource(R.string.variant)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(it.qty, { v -> it.qty = v.filter(Char::isDigit).take(3) }, label = { Text(stringResource(R.string.quantity)) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(0.35f))
                            OutlinedTextField(it.price, { v -> it.price = v }, label = { Text(stringResource(R.string.unit_price)) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(0.65f))
                        }
                        OutlinedTextField(it.url, { v -> it.url = v }, label = { Text(stringResource(R.string.product_link)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        DropdownField(stringResource(R.string.status), ItemStatus.values().toList(), it.status, { s -> s.label() }, { s -> it.status = s })
                    }
                }
            }
            OutlinedTextField(notes, { notes = it }, label = { Text(stringResource(R.string.notes)) }, modifier = Modifier.fillMaxWidth().heightIn(min = 90.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun OrderDetailScreen(orderId: Long, onBack: () -> Unit, onEdit: () -> Unit, onOpenParcel: (Long) -> Unit, onOpenDocument: (Long) -> Unit, onOpenReturn: (Long) -> Unit) {
    val c = container(); val data = appData(); val scope = rememberCoroutineScope(); val ctx = LocalContext.current
    val order by remember(orderId) { c.orders.observeOrder(orderId) }.collectAsState(null)
    val items by remember(orderId) { c.orders.observeItems(orderId) }.collectAsState(emptyList())
    val parcels by remember(orderId) { c.parcels.observeForOrder(orderId) }.collectAsState(emptyList())
    val payments by remember(orderId) { c.payments.observeForOrder(orderId) }.collectAsState(emptyList())
    val refunds by remember(orderId) { c.payments.observeRefundsForOrder(orderId) }.collectAsState(emptyList())
    val returns by remember(orderId) { c.returns.observeForOrder(orderId) }.collectAsState(emptyList())
    val docs by remember(orderId) { c.documents.observeForOrder(orderId) }.collectAsState(emptyList())
    val prov by remember(orderId) { c.db.meta().observeProvenance("order", orderId) }.collectAsState(emptyList())
    val tags by data.tags.collectAsState(); val orderTags by data.orderTags.collectAsState()
    val collections by data.collections.collectAsState(); val collOrders by data.collectionOrders.collectAsState()
    val accounts by data.accounts.collectAsState()
    var dialog by remember { mutableStateOf<String?>(null) }
    var editPayment by remember { mutableStateOf<PaymentEntity?>(null) }
    var editRefund by remember { mutableStateOf<RefundEntity?>(null) }
    var notes by remember(order?.id) { mutableStateOf(order?.notes ?: "") }
    var menu by remember { mutableStateOf(false) }
    val docPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris -> scope.launch { uris.forEach { c.documents.importUri(it, orderId) } } }
    val o = order
    if (o == null) { ScreenScaffold(stringResource(R.string.order), onBack = onBack) { Box(Modifier.padding(it).fillMaxSize(), contentAlignment = Alignment.Center) { Text(stringResource(R.string.not_found)) } }; return }

    ScreenScaffold(title = "${o.shop} · ${o.orderNumber}", onBack = onBack, actions = {
        IconButton(onClick = { scope.launch { c.orders.setFlag(orderId, favorite = !o.favorite) } }) { Icon(if (o.favorite) Icons.Filled.Star else Icons.Filled.StarBorder, stringResource(R.string.favorite)) }
        IconButton(onClick = onEdit) { Icon(Icons.Filled.Edit, stringResource(R.string.edit)) }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, stringResource(R.string.more)) }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem(text = { Text(stringResource(if (o.archived) R.string.unarchive else R.string.archive_action)) }, leadingIcon = { Icon(Icons.Filled.Archive, null) }, onClick = { menu = false; scope.launch { c.orders.setFlag(orderId, archived = !o.archived) } })
                DropdownMenuItem(text = { Text(stringResource(R.string.tags)) }, leadingIcon = { Icon(Icons.Filled.Sell, null) }, onClick = { menu = false; dialog = "tags" })
                DropdownMenuItem(text = { Text(stringResource(R.string.collections)) }, leadingIcon = { Icon(Icons.Filled.Folder, null) }, onClick = { menu = false; dialog = "collections" })
                DropdownMenuItem(text = { Text(stringResource(R.string.delete)) }, leadingIcon = { Icon(Icons.Filled.Delete, null) }, onClick = { menu = false; dialog = "delete" })
            }
        }
    }) { pad ->
        Column(Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 32.dp)) {
            if (o.needsReview) InfoBanner(stringResource(R.string.needs_review), StatusColors.warn, Icons.Filled.Warning)
            Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(Modifier.padding(16.dp)) {
                    Text(money(o.totalMinor, o.currency), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                    if (o.totalEurMinor != null && o.currency != "EUR") Text("≈ ${money(o.totalEurMinor, "EUR")} (${o.fxRate?.let { r -> "1 ${o.currency} = ${"%.4f".format(r)} EUR" } ?: ""}, ${date(o.fxDate)})", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp)); OrderChips(o); Spacer(Modifier.height(10.dp))
                    KeyValue(stringResource(R.string.order_date), date(o.orderDate))
                    accounts.firstOrNull { it.id == o.accountId }?.let { KeyValue(stringResource(R.string.account), it.name) }
                    o.seller?.let { KeyValue(stringResource(R.string.seller), it) }
                    o.category?.let { KeyValue(stringResource(R.string.category), it) }
                    o.url?.let { u -> Row(Modifier.clickable { openUrl(ctx, u) }.padding(vertical = 3.dp)) { Icon(Icons.Filled.OpenInNew, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.open_order_page), color = MaterialTheme.colorScheme.primary) } }
                    val myTags = orderTags.filter { it.orderId == orderId }.mapNotNull { l -> tags.firstOrNull { it.id == l.tagId } }
                    val myColls = collOrders.filter { it.orderId == orderId }.mapNotNull { l -> collections.firstOrNull { it.id == l.collectionId } }
                    if (myTags.isNotEmpty() || myColls.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 6.dp)) {
                        myTags.forEach { AssistChip(onClick = { dialog = "tags" }, label = { Text("#${it.name}") }) }
                        myColls.forEach { AssistChip(onClick = { dialog = "collections" }, label = { Text(it.name) }, leadingIcon = { Icon(Icons.Filled.Folder, null, Modifier.size(16.dp)) }) }
                    }
                }
            }

            SectionTitle(stringResource(R.string.products))
            if (items.isEmpty()) Text(stringResource(R.string.no_items), color = MaterialTheme.colorScheme.onSurfaceVariant)
            items.forEach { ip ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    ProductImage(ip.product.imageUri, fallbackText = ip.product.name); Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("${ip.item.quantity}× ${ip.product.name}", style = MaterialTheme.typography.bodyMedium)
                        ip.product.variant?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        StatusChip(ip.item.status.label(), ip.item.status.color())
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(money(ip.item.unitMinor, ip.item.currency), style = MaterialTheme.typography.bodyMedium)
                        ip.product.url?.let { u -> IconButton(onClick = { openUrl(ctx, u) }, Modifier.size(28.dp)) { Icon(Icons.Filled.OpenInNew, stringResource(R.string.product_link), Modifier.size(16.dp)) } }
                    }
                }
            }

            SectionTitle(stringResource(R.string.nav_parcels)) { TextButton(onClick = { dialog = "parcel" }) { Icon(Icons.Filled.Add, null); Text(stringResource(R.string.add)) } }
            parcels.forEach { p ->
                Row(Modifier.fillMaxWidth().clickable { onOpenParcel(p.id) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.LocalShipping, null, tint = p.status.color()); Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) { Text(p.trackingNumber, style = MaterialTheme.typography.bodyMedium); Text(Carriers.displayName(p.carrier), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    StatusChip(p.status.label(), p.status.color(), p.status.icon())
                }
            }

            SectionTitle(stringResource(R.string.nav_payments)) {
                TextButton(onClick = { editPayment = null; dialog = "payment" }) { Icon(Icons.Filled.Add, null); Text(stringResource(R.string.add)) }
                TextButton(onClick = { dialog = "plan" }) { Text(stringResource(R.string.plan)) }
            }
            payments.forEach { p ->
                val overdue = p.status == PaymentStatus.OPEN && p.dueDate != null && p.dueDate < today()
                Row(Modifier.fillMaxWidth().clickable { editPayment = p; dialog = "payment" }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${p.provider} · ${money(p.amountMinor, p.currency)}", style = MaterialTheme.typography.bodyMedium)
                        Text(listOfNotNull(p.kind.label() + (if (p.installmentNo != null) " ${p.installmentNo}/${p.installmentCount}" else ""), p.dueDate?.let { stringResource(R.string.due_on, date(it)) }).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    StatusChip(p.status.label(overdue), p.status.color(overdue), p.status.icon(overdue))
                    if (p.status == PaymentStatus.OPEN) IconButton(onClick = { scope.launch { c.payments.markPaid(p.id) } }) { Icon(Icons.Filled.CheckCircleOutline, stringResource(R.string.mark_paid)) }
                }
            }
            refunds.forEach { r ->
                Row(Modifier.fillMaxWidth().clickable { editRefund = r; dialog = "refund" }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Replay, null, tint = r.status.color()); Spacer(Modifier.width(10.dp))
                    Text("${stringResource(R.string.refund)} · ${money(r.amountMinor, r.currency)}", Modifier.weight(1f))
                    StatusChip(r.status.label(), r.status.color())
                }
            }
            TextButton(onClick = { editRefund = null; dialog = "refund" }) { Text(stringResource(R.string.add_refund)) }

            SectionTitle(stringResource(R.string.nav_returns)) { TextButton(onClick = { dialog = "return" }) { Icon(Icons.Filled.Add, null); Text(stringResource(R.string.add)) } }
            returns.forEach { r ->
                Row(Modifier.fillMaxWidth().clickable { onOpenReturn(r.id) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text(r.reason.ifBlank { stringResource(R.string.nav_returns) }); r.deadline?.let { Text(stringResource(R.string.deadline_on, date(it)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
                    StatusChip(r.status.label(), r.status.color())
                }
            }
            if (returns.isEmpty()) {
                var deadline by remember { mutableStateOf<Long?>(null) }
                LaunchedEffect(o) { deadline = c.returns.deadlineFor(o.id) }
                deadline?.let { Text(stringResource(R.string.return_until, date(it)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }

            SectionTitle(stringResource(R.string.nav_documents)) { TextButton(onClick = { docPicker.launch("*/*") }) { Icon(Icons.Filled.Add, null); Text(stringResource(R.string.add)) } }
            docs.forEach { d ->
                Row(Modifier.fillMaxWidth().clickable { onOpenDocument(d.id) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Description, null); Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) { Text(d.title, maxLines = 1); Text(d.type.label(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    if (d.ocrStatus == OcrStatus.UNCERTAIN) StatusChip(d.ocrStatus.label(), d.ocrStatus.color(), Icons.Filled.Warning)
                }
            }

            SectionTitle(stringResource(R.string.notes))
            OutlinedTextField(notes, { notes = it }, modifier = Modifier.fillMaxWidth().heightIn(min = 90.dp))
            if (notes != o.notes) TextButton(onClick = { scope.launch { c.orders.setFlag(orderId, notes = notes) } }) { Text(stringResource(R.string.save_notes)) }

            SectionTitle(stringResource(R.string.data_origin))
            Text(stringResource(R.string.origin_hint, o.source, dateTime(o.importedAt), dateTime(o.lastSyncedAt ?: o.updatedAt)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            prov.sortedBy { it.field }.forEach { p -> KeyValue(fieldLabel(p.field), "${p.source} · ${dateTime(p.updatedAt)}") }
        }
    }

    when (dialog) {
        "parcel" -> AddParcelDialog(orderId, { dialog = null })
        "payment" -> PaymentDialog(editPayment, orderId, { dialog = null })
        "plan" -> InstallmentPlanDialog(orderId, { dialog = null })
        "refund" -> RefundDialog(editRefund, orderId, null, { dialog = null })
        "return" -> ReturnDialog(null, orderId, { dialog = null })
        "tags" -> TagsDialog(orderId) { dialog = null }
        "collections" -> CollectionsDialog(orderId) { dialog = null }
        "delete" -> ConfirmDialog(stringResource(R.string.delete_order_title), stringResource(R.string.delete_order_text), onConfirm = { scope.launch { c.orders.softDelete(orderId); onBack() } }, onDismiss = { dialog = null })
    }
}

@Composable
fun fieldLabel(field: String): String = when (field) {
    "orderNumber" -> stringResource(R.string.order_number); "orderDate" -> stringResource(R.string.order_date); "status" -> stringResource(R.string.status)
    "total" -> stringResource(R.string.total); "seller" -> stringResource(R.string.seller); "url" -> stringResource(R.string.order_link); else -> field
}
