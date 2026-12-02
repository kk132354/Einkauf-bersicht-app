package de.einkauf.uebersicht.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.einkauf.uebersicht.R
import de.einkauf.uebersicht.data.db.*
import de.einkauf.uebersicht.domain.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val querySaver = Saver<OrderQuery, String>(save = { it.toJson() }, restore = { OrderQuery.fromJson(it) })

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OrdersScreen(onMenu: () -> Unit, onOpen: (Long) -> Unit, onNew: () -> Unit, onImports: () -> Unit, onTrash: () -> Unit, onDuplicates: () -> Unit, initialQuery: OrderQuery? = null) {
    val c = container(); val data = appData(); val scope = rememberCoroutineScope()
    val settings by c.settings.state.collectAsState()
    val orders by data.orders.collectAsState(); val items by data.items.collectAsState(); val parcels by data.parcels.collectAsState()
    val orderTags by data.orderTags.collectAsState(); val collOrders by data.collectionOrders.collectAsState()
    val tags by data.tags.collectAsState(); val collections by data.collections.collectAsState()
    val savedViews by remember { c.org.observeViews("orders") }.collectAsState(emptyList())
    var query by rememberSaveable(stateSaver = querySaver) { mutableStateOf(initialQuery ?: OrderQuery(grid = settings.viewModes["orders"] == "grid")) }
    var searching by rememberSaveable { mutableStateOf(query.text.isNotEmpty()) }
    var showFilter by remember { mutableStateOf(false) }
    var sortMenu by remember { mutableStateOf(false) }
    var viewsMenu by remember { mutableStateOf(false) }
    var saveViewDialog by remember { mutableStateOf(false) }
    var overflow by remember { mutableStateOf(false) }
    var textIds by remember { mutableStateOf(emptySet<Long>()) }
    val expanded = remember { mutableStateListOf<Long>() }

    LaunchedEffect(query.text) { delay(200); textIds = c.orders.searchIds(query.text) }

    val localizedLabel = rememberLocalizedLabels()
    val list = remember(orders, query, textIds, orderTags, collOrders, localizedLabel) {
        OrderFilter.apply(orders, query, textIds, orderTags, collOrders) { localizedLabel(it) }
    }
    val itemsByOrder = remember(items) { items.groupBy { it.item.orderId } }
    val parcelsByOrder = remember(parcels) { parcels.groupBy { it.orderId } }
    val shops = remember(orders) { orders.map { it.shop }.distinct().sortedBy { it.lowercase() } }

    ScreenScaffold(
        title = stringResource(R.string.nav_orders), onMenu = onMenu,
        actions = {
            IconButton(onClick = { searching = !searching; if (!searching) query = query.copy(text = "") }) { Icon(Icons.Filled.Search, stringResource(R.string.search)) }
            IconButton(onClick = { showFilter = true }) {
                BadgedBox(badge = { if (query.activeFilterCount > 0) Badge { Text(query.activeFilterCount.toString()) } }) { Icon(Icons.Filled.FilterList, stringResource(R.string.filter)) }
            }
            IconButton(onClick = { query = query.copy(grid = !query.grid); c.settings.setViewMode("orders", if (query.grid) "grid" else "list") }) {
                Icon(if (query.grid) Icons.Filled.ViewList else Icons.Filled.GridView, stringResource(R.string.toggle_view))
            }
            Box {
                IconButton(onClick = { overflow = true }) { Icon(Icons.Filled.MoreVert, stringResource(R.string.more)) }
                DropdownMenu(overflow, { overflow = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.sort)) }, leadingIcon = { Icon(Icons.Filled.Sort, null) }, onClick = { overflow = false; sortMenu = true })
                    DropdownMenuItem(text = { Text(stringResource(R.string.saved_views)) }, leadingIcon = { Icon(Icons.Filled.Bookmarks, null) }, onClick = { overflow = false; viewsMenu = true })
                    DropdownMenuItem(text = { Text(stringResource(R.string.save_current_view)) }, leadingIcon = { Icon(Icons.Filled.BookmarkAdd, null) }, onClick = { overflow = false; saveViewDialog = true })
                    DropdownMenuItem(text = { Text(stringResource(R.string.import_inbox)) }, leadingIcon = { Icon(Icons.Filled.Inbox, null) }, onClick = { overflow = false; onImports() })
                    DropdownMenuItem(text = { Text(stringResource(R.string.duplicates)) }, leadingIcon = { Icon(Icons.Filled.ContentCopy, null) }, onClick = { overflow = false; onDuplicates() })
                    DropdownMenuItem(text = { Text(stringResource(R.string.trash)) }, leadingIcon = { Icon(Icons.Filled.DeleteOutline, null) }, onClick = { overflow = false; onTrash() })
                }
                DropdownMenu(sortMenu, { sortMenu = false }) {
                    OrderSort.values().forEach { s -> DropdownMenuItem(text = { Text(s.label()) }, leadingIcon = { if (query.sort == s) Icon(Icons.Filled.Check, null) }, onClick = { query = query.copy(sort = s); sortMenu = false }) }
                }
                DropdownMenu(viewsMenu, { viewsMenu = false }) {
                    if (savedViews.isEmpty()) DropdownMenuItem(text = { Text(stringResource(R.string.no_saved_views)) }, onClick = { viewsMenu = false }, enabled = false)
                    savedViews.forEach { v ->
                        DropdownMenuItem(text = { Text(v.name) }, onClick = { query = OrderQuery.fromJson(v.json); viewsMenu = false },
                            trailingIcon = { IconButton(onClick = { scope.launch { c.org.deleteView(v.id) } }) { Icon(Icons.Filled.Delete, stringResource(R.string.delete)) } })
                    }
                }
            }
        },
        floatingActionButton = { FloatingActionButton(onClick = onNew) { Icon(Icons.Filled.Add, stringResource(R.string.new_order)) } },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (searching) {
                OutlinedTextField(
                    value = query.text, onValueChange = { query = query.copy(text = it) }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    placeholder = { Text(stringResource(R.string.search_orders_hint)) }, leadingIcon = { Icon(Icons.Filled.Search, null) },
                    trailingIcon = { if (query.text.isNotEmpty()) IconButton(onClick = { query = query.copy(text = "") }) { Icon(Icons.Filled.Clear, stringResource(R.string.clear)) } },
                )
            }
            if (query.showArchived) InfoBanner(stringResource(R.string.showing_archived), StatusColors.neutral, Icons.Filled.Archive)
            if (list.isEmpty()) {
                EmptyState(Icons.Filled.ShoppingBag, if (orders.isEmpty()) stringResource(R.string.no_orders) else stringResource(R.string.no_results), hint = if (orders.isEmpty()) stringResource(R.string.no_orders_hint) else null)
            } else if (query.grid) {
                LazyVerticalGrid(GridCells.Adaptive(160.dp), contentPadding = PaddingValues(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(list, key = { it.id }) { o -> OrderGridCard(o, itemsByOrder[o.id].orEmpty(), onClick = { onOpen(o.id) }) }
                }
            } else {
                LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(list, key = { it.id }) { o ->
                        OrderCard(o, itemsByOrder[o.id].orEmpty(), parcelsByOrder[o.id].orEmpty(), expanded = o.id in expanded,
                            onToggle = { if (o.id in expanded) expanded.remove(o.id) else expanded.add(o.id) }, onOpen = { onOpen(o.id) },
                            onFavorite = { scope.launch { c.orders.setFlag(o.id, favorite = !o.favorite) } })
                    }
                }
            }
        }
    }

    if (showFilter) FilterSheet(query, shops, tags, collections, orders.mapNotNull { it.category }.distinct(), { query = it }, { showFilter = false })
    if (saveViewDialog) {
        var name by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { saveViewDialog = false }, title = { Text(stringResource(R.string.save_current_view)) },
            text = { OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.name)) }, singleLine = true) },
            confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { scope.launch { c.org.saveView("orders", name, query.copy(text = query.text).toJson()) }; saveViewDialog = false }) { Text(stringResource(R.string.save)) } },
            dismissButton = { TextButton(onClick = { saveViewDialog = false }) { Text(stringResource(R.string.cancel)) } })
    }
}

/** Liefert eine Funktion, die die lokalisierten Statusbezeichnungen einer Bestellung als Suchtext liefert. */
@Composable
private fun rememberLocalizedLabels(): (OrderEntity) -> String {
    val os = OrderStatus.values().associateWith { it.label() }
    val ps = PaymentState.values().associateWith { it.label() }
    val ds = DeliveryState.values().associateWith { it.label() }
    return remember(os, ps, ds) { { o: OrderEntity -> "${os[o.status]} ${ps[o.paymentState]} ${ds[o.deliveryState]}" } }
}

@Composable
fun OrderChips(o: OrderEntity) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        StatusChip(o.status.label(), o.status.color(), o.status.icon())
        if (o.paymentState != PaymentState.UNKNOWN) StatusChip(o.paymentState.label(), o.paymentState.color(), o.paymentState.icon())
        if (o.deliveryState != DeliveryState.NONE) StatusChip(o.deliveryState.label(), o.deliveryState.color(), o.deliveryState.icon())
    }
}

@Composable
fun OrderCard(o: OrderEntity, items: List<ItemWithProduct>, parcels: List<ParcelEntity>, expanded: Boolean, onToggle: () -> Unit, onOpen: () -> Unit, onFavorite: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onOpen), shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), elevation = CardDefaults.cardElevation(1.dp)) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                ProductImage(items.firstOrNull()?.product?.imageUri, fallbackText = o.shop)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("${o.shop} · ${o.orderNumber}", style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(buildString { append(dateText(o.orderDate)); if (items.isNotEmpty()) append(" · ${items.sumOf { it.item.quantity }} ").append(stringResource(R.string.items_short)) },
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(6.dp))
                    OrderChips(o)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(money(o.totalMinor, o.currency), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Row {
                        IconButton(onClick = onFavorite, Modifier.size(32.dp)) { Icon(if (o.favorite) Icons.Filled.Star else Icons.Filled.StarBorder, stringResource(R.string.favorite), tint = if (o.favorite) StatusColors.warn else MaterialTheme.colorScheme.outline) }
                        IconButton(onClick = onToggle, Modifier.size(32.dp)) { Icon(if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, stringResource(R.string.expand)) }
                    }
                }
            }
            if (expanded) {
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                if (items.isEmpty()) Text(stringResource(R.string.no_items), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                items.forEach { ip ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        ProductImage(ip.product.imageUri, fallbackText = ip.product.name, size = 36)
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text("${ip.item.quantity}× ${ip.product.name}", style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            ip.product.variant?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                        Text(money(ip.item.unitMinor, ip.item.currency), style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (parcels.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    parcels.forEach { p ->
                        Row(Modifier.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.LocalShipping, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant); Spacer(Modifier.width(6.dp))
                            Text("${Carriers.displayName(p.carrier)} ${p.trackingNumber}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                            StatusChip(p.status.label(), p.status.color(), p.status.icon())
                        }
                    }
                }
                TextButton(onClick = onOpen) { Text(stringResource(R.string.details)) }
            }
        }
    }
}

@Composable private fun dateText(d: Long?) = date(d)

@Composable
fun OrderGridCard(o: OrderEntity, items: List<ItemWithProduct>, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick), shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), elevation = CardDefaults.cardElevation(1.dp)) {
        Column(Modifier.padding(10.dp)) {
            ProductImage(items.firstOrNull()?.product?.imageUri, Modifier.fillMaxWidth().aspectRatio(1.4f), o.shop, size = 120)
            Spacer(Modifier.height(8.dp))
            Text(o.shop, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(o.orderNumber, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(money(o.totalMinor, o.currency), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            StatusChip(o.status.label(), o.status.color(), o.status.icon())
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun FilterSheet(q: OrderQuery, shops: List<String>, tags: List<TagEntity>, collections: List<CollectionEntity>, categories: List<String>, onChange: (OrderQuery) -> Unit, onClose: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onClose) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 32.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.filter), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = { onChange(OrderQuery(text = q.text, sort = q.sort, grid = q.grid)) }) { Text(stringResource(R.string.reset)) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                FilterChip(q.favoritesOnly, { onChange(q.copy(favoritesOnly = !q.favoritesOnly)) }, { Text(stringResource(R.string.favorites)) }, leadingIcon = { Icon(Icons.Filled.Star, null, Modifier.size(16.dp)) })
                Spacer(Modifier.width(8.dp))
                FilterChip(q.showArchived, { onChange(q.copy(showArchived = !q.showArchived)) }, { Text(stringResource(R.string.archive)) }, leadingIcon = { Icon(Icons.Filled.Archive, null, Modifier.size(16.dp)) })
            }
            if (shops.isNotEmpty()) {
                SectionTitle(stringResource(R.string.shop))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { shops.forEach { s -> FilterChip(s in q.shops, { onChange(q.copy(shops = q.shops.toggle(s))) }, { Text(s) }) } }
            }
            SectionTitle(stringResource(R.string.order_status))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { OrderStatus.values().forEach { s -> FilterChip(s in q.statuses, { onChange(q.copy(statuses = q.statuses.toggle(s))) }, { Text(s.label()) }) } }
            SectionTitle(stringResource(R.string.payment_status))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { PaymentState.values().forEach { s -> FilterChip(s in q.payment, { onChange(q.copy(payment = q.payment.toggle(s))) }, { Text(s.label()) }) } }
            SectionTitle(stringResource(R.string.delivery_status))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { DeliveryState.values().forEach { s -> FilterChip(s in q.delivery, { onChange(q.copy(delivery = q.delivery.toggle(s))) }, { Text(s.label()) }) } }
            if (categories.isNotEmpty()) {
                SectionTitle(stringResource(R.string.category))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { categories.forEach { s -> FilterChip(q.category == s, { onChange(q.copy(category = if (q.category == s) null else s)) }, { Text(s) }) } }
            }
            if (tags.isNotEmpty()) {
                SectionTitle(stringResource(R.string.tags))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { tags.forEach { t -> FilterChip(t.id in q.tagIds, { onChange(q.copy(tagIds = q.tagIds.toggle(t.id))) }, { Text("#${t.name}") }) } }
            }
            if (collections.isNotEmpty()) {
                SectionTitle(stringResource(R.string.collections))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { collections.forEach { t -> FilterChip(q.collectionId == t.id, { onChange(q.copy(collectionId = if (q.collectionId == t.id) null else t.id)) }, { Text(t.name) }) } }
            }
            SectionTitle(stringResource(R.string.date_range))
            DateField(stringResource(R.string.from), q.fromDay, { onChange(q.copy(fromDay = it)) })
            Spacer(Modifier.height(8.dp))
            DateField(stringResource(R.string.to), q.toDay, { onChange(q.copy(toDay = it)) })
            SectionTitle(stringResource(R.string.price_range))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                var min by remember(q.minMinor) { mutableStateOf(q.minMinor?.let { Money.toInput(it, "EUR") } ?: "") }
                var max by remember(q.maxMinor) { mutableStateOf(q.maxMinor?.let { Money.toInput(it, "EUR") } ?: "") }
                OutlinedTextField(min, { min = it; onChange(q.copy(minMinor = Money.parse(it))) }, label = { Text(stringResource(R.string.min)) }, singleLine = true, modifier = Modifier.weight(1f))
                OutlinedTextField(max, { max = it; onChange(q.copy(maxMinor = Money.parse(it))) }, label = { Text(stringResource(R.string.max)) }, singleLine = true, modifier = Modifier.weight(1f))
            }
        }
    }
}

private fun <T> Set<T>.toggle(v: T): Set<T> = if (v in this) this - v else this + v
