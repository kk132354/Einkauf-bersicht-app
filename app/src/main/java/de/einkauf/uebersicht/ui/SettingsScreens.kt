package de.einkauf.uebersicht.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings as AndroidSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import de.einkauf.uebersicht.BuildConfig
import de.einkauf.uebersicht.R
import de.einkauf.uebersicht.backup.BackupArea
import de.einkauf.uebersicht.core.*
import de.einkauf.uebersicht.data.db.AccountEntity
import de.einkauf.uebersicht.domain.Money
import de.einkauf.uebersicht.extensions.ExtPermission
import de.einkauf.uebersicht.work.SyncEngine
import kotlinx.coroutines.launch
import java.io.OutputStream
import java.util.UUID

// ------------------------------------------------------------------ Bausteine

@Composable
private fun SettingsColumn(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
}

@Composable
private fun SwitchRow(title: String, subtitle: String? = null, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Switch(checked, onChange, enabled = enabled)
    }
}

@Composable
private fun NavRow(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, subtitle: String? = null, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Icon(Icons.Filled.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun RadioRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick), verticalAlignment = Alignment.CenterVertically) { RadioButton(selected, onClick); Text(label) }
}

@Composable
private fun StepperRow(label: String, value: Int, range: IntRange, onChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        IconButton(onClick = { if (value > range.first) onChange(value - 1) }) { Icon(Icons.Filled.Remove, null) }
        Text(value.toString(), fontWeight = FontWeight.SemiBold)
        IconButton(onClick = { if (value < range.last) onChange(value + 1) }) { Icon(Icons.Filled.Add, null) }
    }
}

// ------------------------------------------------------------------ Übersicht

@Composable
fun SettingsScreen(onMenu: () -> Unit, onNavigate: (String) -> Unit) {
    ScreenScaffold(stringResource(R.string.nav_settings), onMenu = onMenu) { pad ->
        Column(Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            NavRow(Icons.Filled.Palette, stringResource(R.string.set_appearance), stringResource(R.string.set_appearance_sub)) { onNavigate("settings/appearance") }
            NavRow(Icons.Filled.Dashboard, stringResource(R.string.set_dashboard), stringResource(R.string.set_dashboard_sub)) { onNavigate("settings/dashboard") }
            NavRow(Icons.Filled.Cable, stringResource(R.string.set_integrations), stringResource(R.string.set_integrations_sub)) { onNavigate("settings/integrations") }
            NavRow(Icons.Filled.Notifications, stringResource(R.string.set_notifications), stringResource(R.string.set_notifications_sub)) { onNavigate("settings/notifications") }
            NavRow(Icons.Filled.Store, stringResource(R.string.set_shops), stringResource(R.string.set_shops_sub)) { onNavigate("settings/shops") }
            NavRow(Icons.Filled.Label, stringResource(R.string.set_organize), stringResource(R.string.set_organize_sub)) { onNavigate("settings/organize") }
            NavRow(Icons.Filled.Inbox, stringResource(R.string.import_inbox), stringResource(R.string.import_inbox_sub)) { onNavigate("imports") }
            NavRow(Icons.Filled.Storage, stringResource(R.string.set_data), stringResource(R.string.set_data_sub)) { onNavigate("settings/data") }
            NavRow(Icons.Filled.History, stringResource(R.string.history), stringResource(R.string.history_sub)) { onNavigate("history") }
            NavRow(Icons.Filled.Delete, stringResource(R.string.trash), stringResource(R.string.trash_sub)) { onNavigate("trash") }
            NavRow(Icons.Filled.Extension, stringResource(R.string.set_extensions), stringResource(R.string.set_extensions_sub)) { onNavigate("settings/extensions") }
            NavRow(Icons.Filled.BugReport, stringResource(R.string.set_log), stringResource(R.string.set_log_sub)) { onNavigate("settings/log") }
            Spacer(Modifier.height(16.dp))
            Text(stringResource(R.string.about_text, BuildConfig.VERSION_NAME), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(24.dp))
        }
    }
}

// ------------------------------------------------------------------ Darstellung

@Composable
fun AppearanceSettings(onBack: () -> Unit) {
    val c = container(); val s by c.settings.state.collectAsState()
    ScreenScaffold(stringResource(R.string.set_appearance), onBack = onBack) { pad ->
        Column(Modifier.padding(pad)) { SettingsColumn {
            SectionTitle(stringResource(R.string.theme))
            RadioRow(stringResource(R.string.theme_light), s.theme == ThemeMode.LIGHT) { c.settings.setTheme(ThemeMode.LIGHT) }
            RadioRow(stringResource(R.string.theme_dark), s.theme == ThemeMode.DARK) { c.settings.setTheme(ThemeMode.DARK) }
            RadioRow(stringResource(R.string.theme_system), s.theme == ThemeMode.SYSTEM) { c.settings.setTheme(ThemeMode.SYSTEM) }
            SectionTitle(stringResource(R.string.language))
            RadioRow(stringResource(R.string.lang_system), s.language == "system") { c.settings.setLanguage("system") }
            RadioRow("Deutsch", s.language == "de") { c.settings.setLanguage("de") }
            RadioRow("English", s.language == "en") { c.settings.setLanguage("en") }
            SectionTitle(stringResource(R.string.images))
            SwitchRow(stringResource(R.string.load_remote_images), stringResource(R.string.load_remote_images_sub), s.loadRemoteImages) { c.settings.setLoadRemoteImages(it) }
        } }
    }
}

@Composable
fun DashboardSettings(onBack: () -> Unit) {
    val c = container(); val s by c.settings.state.collectAsState()
    ScreenScaffold(stringResource(R.string.set_dashboard), onBack = onBack) { pad ->
        Column(Modifier.padding(pad)) { SettingsColumn {
            Text(stringResource(R.string.dashboard_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            s.dashboardOrder.forEachIndexed { i, card ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(card !in s.dashboardHidden, { on -> c.settings.setDashboard(s.dashboardOrder, if (on) s.dashboardHidden - card else s.dashboardHidden + card) })
                    Text(cardTitle(card), Modifier.weight(1f))
                    IconButton(enabled = i > 0, onClick = { val l = s.dashboardOrder.toMutableList(); l.add(i - 1, l.removeAt(i)); c.settings.setDashboard(l, s.dashboardHidden) }) { Icon(Icons.Filled.ArrowUpward, stringResource(R.string.move_up)) }
                    IconButton(enabled = i < s.dashboardOrder.lastIndex, onClick = { val l = s.dashboardOrder.toMutableList(); l.add(i + 1, l.removeAt(i)); c.settings.setDashboard(l, s.dashboardHidden) }) { Icon(Icons.Filled.ArrowDownward, stringResource(R.string.move_down)) }
                }
            }
        } }
    }
}

@Composable
private fun cardTitle(card: DashboardCard) = stringResource(when (card) {
    DashboardCard.RECENT_ORDERS -> R.string.card_recent_orders; DashboardCard.OPEN_PAYMENTS -> R.string.card_open_payments; DashboardCard.PARCELS_IN_TRANSIT -> R.string.card_parcels
    DashboardCard.RETURN_DEADLINES -> R.string.card_return_deadlines; DashboardCard.LATEST_REFUNDS -> R.string.card_refunds; DashboardCard.NEW_IMPORTS -> R.string.card_new_imports })

// ------------------------------------------------------------------ Integrationen

@Composable
private fun IntegrationCard(id: String, title: String, text: String, extra: @Composable ColumnScope.() -> Unit = {}) {
    val c = container(); val s by c.settings.state.collectAsState(); val health by c.health.state.collectAsState()
    val h = health[id] ?: Health()
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SwitchRow(title, null, s.isEnabled(id)) { c.settings.setIntegration(id, it); c.scheduler.reschedule() }
            Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (s.isEnabled(id)) {
                if (h.unreachable) InfoBanner(stringResource(R.string.int_unreachable, h.lastError ?: ""), StatusColors.bad, Icons.Filled.CloudOff)
                else if (h.lastError != null && h.consecutiveFailures > 0) InfoBanner(stringResource(R.string.int_last_error, h.lastError!!), StatusColors.warn, Icons.Filled.Warning)
                Text(stringResource(R.string.int_last_ok, h.lastSuccessAt?.let { dateTime(it) } ?: "–"), style = MaterialTheme.typography.labelSmall)
                if (h.permanent || h.consecutiveFailures > 0) TextButton(onClick = { c.health.reset(id) }) { Text(stringResource(R.string.int_reset_status)) }
                extra()
            }
        }
    }
}

@Composable
private fun KeyField(secretName: String, label: String) {
    val c = container(); val scope = rememberCoroutineScope()
    var value by remember { mutableStateOf("") }; var has by remember { mutableStateOf(c.secrets.has(secretName)) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(value, { value = it }, Modifier.weight(1f), label = { Text(label) }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
            placeholder = { if (has) Text(stringResource(R.string.key_saved)) })
        Spacer(Modifier.width(8.dp))
        Column {
            TextButton(enabled = value.isNotBlank(), onClick = { c.secrets.set(secretName, value.trim()); value = ""; has = true }) { Text(stringResource(R.string.save)) }
            if (has) TextButton(onClick = { c.secrets.set(secretName, null); has = false }) { Text(stringResource(R.string.remove)) }
        }
    }
    if (!has) Text(stringResource(R.string.key_missing), style = MaterialTheme.typography.bodySmall, color = StatusColors.warn)
}

@Composable
fun IntegrationsSettings(onBack: () -> Unit, onImport: () -> Unit) {
    val c = container(); val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val snackbar = rememberSnackbar()
    val boxes by c.mailboxes.boxes.collectAsState(); val s by c.settings.state.collectAsState()
    var editBox by remember { mutableStateOf<Mailbox?>(null) }; var newBox by remember { mutableStateOf(false) }
    var packagesDialog by remember { mutableStateOf(false) }
    var listenerOn by remember { mutableStateOf(false) }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) listenerOn = NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName) }
        lifecycle.addObserver(obs); onDispose { lifecycle.removeObserver(obs) }
    }
    ScreenScaffold(stringResource(R.string.set_integrations), onBack = onBack, snackbar = snackbar) { pad ->
        Column(Modifier.padding(pad)) { SettingsColumn {
            Text(stringResource(R.string.integrations_intro), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            InfoBanner(stringResource(R.string.no_shop_api_hint), StatusColors.info, Icons.Filled.Info)

            IntegrationCard(Integrations.EMAIL, stringResource(R.string.int_email), stringResource(R.string.int_email_desc)) {
                boxes.forEach { m ->
                    Row(Modifier.fillMaxWidth().clickable { editBox = m }, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Text(m.label, fontWeight = FontWeight.Medium); Text("${m.username} · ${m.host}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        Switch(m.enabled, { c.mailboxes.upsert(m.copy(enabled = it)) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { newBox = true }) { Text(stringResource(R.string.add_mailbox)) }
                    if (boxes.isNotEmpty()) OutlinedButton(onClick = onImport) { Text(stringResource(R.string.load_emails)) }
                }
            }
            IntegrationCard(Integrations.NOTIFICATION_LISTENER, stringResource(R.string.int_listener), stringResource(R.string.int_listener_desc)) {
                if (!listenerOn) InfoBanner(stringResource(R.string.listener_access_missing), StatusColors.warn, Icons.Filled.Warning)
                else Text(stringResource(R.string.listener_access_ok), style = MaterialTheme.typography.bodySmall, color = StatusColors.ok)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { ctx.startActivity(Intent(AndroidSettings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }) { Text(stringResource(R.string.open_android_settings)) }
                    OutlinedButton(onClick = { packagesDialog = true }) { Text(stringResource(R.string.watched_apps, s.listenerPackages.size)) }
                }
            }
            IntegrationCard(Integrations.DHL_API, stringResource(R.string.int_dhl), stringResource(R.string.int_dhl_desc)) { KeyField(SyncEngine.SECRET_DHL, stringResource(R.string.api_key)) }
            IntegrationCard(Integrations.TRACK17, stringResource(R.string.int_17track), stringResource(R.string.int_17track_desc)) { KeyField(SyncEngine.SECRET_17TRACK, stringResource(R.string.api_key)) }
            IntegrationCard(Integrations.ECB_RATES, stringResource(R.string.int_ecb), stringResource(R.string.int_ecb_desc))
            SectionTitle(stringResource(R.string.sync_section))
            StepperRow(stringResource(R.string.sync_interval_hours), s.syncIntervalHours, 1..48) { c.settings.setSyncInterval(it); c.scheduler.reschedule() }
        } }
    }
    if (newBox) MailboxDialog(null, { newBox = false })
    editBox?.let { MailboxDialog(it, { editBox = null }) }
    if (packagesDialog) {
        var text by remember { mutableStateOf(s.listenerPackages.sorted().joinToString("\n")) }
        FormDialog(stringResource(R.string.watched_apps_title), { packagesDialog = false }, onSave = {
            c.settings.setListenerPackages(text.lines().map { it.trim() }.filter { it.isNotEmpty() }.toSet()); null
        }) {
            Text(stringResource(R.string.watched_apps_hint), style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().heightIn(min = 140.dp))
        }
    }
}

@Composable
private fun MailboxDialog(existing: Mailbox?, onDismiss: () -> Unit) {
    val c = container(); val scope = rememberCoroutineScope()
    var label by remember { mutableStateOf(existing?.label ?: "") }; var host by remember { mutableStateOf(existing?.host ?: "") }
    var port by remember { mutableStateOf((existing?.port ?: 993).toString()) }; var user by remember { mutableStateOf(existing?.username ?: "") }
    var pass by remember { mutableStateOf("") }; var folder by remember { mutableStateOf(existing?.folder ?: "INBOX") }
    var filters by remember { mutableStateOf(existing?.senderFilters?.joinToString(", ") ?: "") }
    var testResult by remember { mutableStateOf<String?>(null) }; var testing by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val id = remember { existing?.id ?: UUID.randomUUID().toString() }
    fun build() = Mailbox(id, label.ifBlank { user }, host.trim(), port.toIntOrNull() ?: 993, user.trim(), folder.ifBlank { "INBOX" }, existing?.enabled ?: true,
        filters.split(',', ';', '\n').map { it.trim() }.filter { it.isNotEmpty() }, existing?.lastImportAt)
    val valid = host.isNotBlank() && user.isNotBlank() && port.toIntOrNull() != null && (existing != null || pass.isNotBlank())
    FormDialog(stringResource(if (existing == null) R.string.add_mailbox else R.string.edit_mailbox), onDismiss, saveEnabled = valid, onSave = {
        c.mailboxes.upsert(build()); if (pass.isNotBlank()) c.secrets.set(SyncEngine.mailSecret(id), pass); null
    }) {
        Text(stringResource(R.string.mailbox_hint), style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(label, { label = it }, label = { Text(stringResource(R.string.label)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(host, { host = it }, label = { Text(stringResource(R.string.imap_host)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(port, { port = it.filter(Char::isDigit) }, label = { Text(stringResource(R.string.port)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(user, { user = it }, label = { Text(stringResource(R.string.username)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(pass, { pass = it }, label = { Text(stringResource(R.string.password_app)) }, singleLine = true, visualTransformation = PasswordVisualTransformation(), placeholder = { if (existing != null) Text(stringResource(R.string.key_saved)) }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(folder, { folder = it }, label = { Text(stringResource(R.string.folder)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(filters, { filters = it }, label = { Text(stringResource(R.string.sender_filters)) }, supportingText = { Text(stringResource(R.string.sender_filters_hint)) }, modifier = Modifier.fillMaxWidth())
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(enabled = valid && !testing, onClick = { scope.launch {
                testing = true
                if (pass.isNotBlank()) c.secrets.set(SyncEngine.mailSecret(id), pass)
                c.mailboxes.upsert(build())
                testResult = runCatching { c.sync.testMailbox(build()) }.fold({ c.str(R.string.test_ok) }, { it.userMessage() })
                testing = false
            } }) { Text(stringResource(R.string.test_connection)) }
            if (testing) CircularProgressIndicator(Modifier.padding(start = 8.dp).size(20.dp), strokeWidth = 2.dp)
        }
        testResult?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        if (existing != null) TextButton(onClick = { confirmDelete = true }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
    }
    if (confirmDelete) ConfirmDialog(stringResource(R.string.delete_mailbox_title), stringResource(R.string.delete_mailbox_text), onConfirm = { c.mailboxes.remove(id); c.secrets.set(SyncEngine.mailSecret(id), null); onDismiss() }, onDismiss = { confirmDelete = false })
}

// ------------------------------------------------------------------ Benachrichtigungen

@Composable
private fun notifLabel(t: NotifType) = stringResource(when (t) {
    NotifType.NEW_ORDER -> R.string.nt_new_order; NotifType.SHIPPING_CHANGE -> R.string.nt_shipping_change; NotifType.DELIVERED -> R.string.nt_delivered
    NotifType.PAYMENT_DUE -> R.string.nt_payment_due; NotifType.RETURN_DEADLINE -> R.string.nt_return_deadline; NotifType.REFUND -> R.string.nt_refund
    NotifType.DELAYED -> R.string.nt_delayed; NotifType.UNUSUAL_ORDER -> R.string.nt_unusual_order; NotifType.DUPLICATE_ORDER -> R.string.nt_duplicate_order
    NotifType.MISSING_REFUND -> R.string.nt_missing_refund; NotifType.SYNC_ERROR -> R.string.nt_sync_error })

@Composable
fun NotificationSettings(onBack: () -> Unit) {
    val c = container(); val ctx = LocalContext.current; val s by c.settings.state.collectAsState()
    var threshold by remember(s.unusualThresholdMinor) { mutableStateOf(s.unusualThresholdMinor?.let { Money.toInput(it, "EUR") } ?: "") }
    ScreenScaffold(stringResource(R.string.set_notifications), onBack = onBack) { pad ->
        Column(Modifier.padding(pad)) { SettingsColumn {
            if (!NotificationManagerCompat.from(ctx).areNotificationsEnabled()) InfoBanner(stringResource(R.string.notifications_blocked), StatusColors.warn, Icons.Filled.NotificationsOff, onClick = {
                ctx.startActivity(Intent(AndroidSettings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(AndroidSettings.EXTRA_APP_PACKAGE, ctx.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) })
            NotifType.values().forEach { t -> SwitchRow(notifLabel(t), null, t in s.enabledNotifications) { c.settings.setNotification(t, it) } }
            SectionTitle(stringResource(R.string.reminder_lead_times))
            StepperRow(stringResource(R.string.payment_reminder_days), s.paymentReminderDays, 0..14) { c.settings.setPaymentReminderDays(it) }
            StepperRow(stringResource(R.string.return_reminder_days), s.returnReminderDays, 0..14) { c.settings.setReturnReminderDays(it) }
            SectionTitle(stringResource(R.string.unusual_orders))
            Text(stringResource(R.string.unusual_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(threshold, { threshold = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.unusual_threshold)) }, singleLine = true, supportingText = { Text(stringResource(R.string.unusual_threshold_hint)) },
                trailingIcon = { TextButton(onClick = { if (threshold.isBlank()) c.settings.setUnusualThreshold(null) else Money.parse(threshold, "EUR")?.let { c.settings.setUnusualThreshold(it) } }) { Text(stringResource(R.string.save)) } })
        } }
    }
}

// ------------------------------------------------------------------ Shops & Konten

@Composable
fun ShopSettings(onBack: () -> Unit) {
    val c = container(); val scope = rememberCoroutineScope(); val snackbar = rememberSnackbar()
    val s by c.settings.state.collectAsState(); val accounts by appData().accounts.collectAsState(); val orders by appData().orders.collectAsState()
    var edit by remember { mutableStateOf<AccountEntity?>(null) }; var dialog by remember { mutableStateOf(false) }; var daysDialog by remember { mutableStateOf(false) }
    val shops = remember(orders, accounts, s.returnDaysByShop) { (orders.map { it.shop } + accounts.map { it.shop } + s.returnDaysByShop.keys).filter { it.isNotBlank() }.distinct().sorted() }
    val stillUsed = stringResource(R.string.account_deactivated)
    ScreenScaffold(stringResource(R.string.set_shops), onBack = onBack, snackbar = snackbar) { pad ->
        Column(Modifier.padding(pad)) { SettingsColumn {
            SectionTitle(stringResource(R.string.accounts)) { TextButton(onClick = { edit = null; dialog = true }) { Text(stringResource(R.string.add)) } }
            Text(stringResource(R.string.accounts_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (accounts.isEmpty()) Text("–")
            accounts.forEach { a ->
                Row(Modifier.fillMaxWidth().clickable { edit = a; dialog = true }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text("${a.shop} · ${a.name}", fontWeight = FontWeight.Medium); Text(listOfNotNull(a.email, if (!a.active) stringResource(R.string.inactive) else null).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    IconButton(onClick = { scope.launch { if (!c.org.removeAccount(a)) snackbar.showSnackbar(stillUsed) } }) { Icon(Icons.Filled.Delete, stringResource(R.string.delete)) }
                }
            }
            SectionTitle(stringResource(R.string.return_periods)) { TextButton(onClick = { daysDialog = true }) { Text(stringResource(R.string.add)) } }
            StepperRow(stringResource(R.string.default_return_days), s.defaultReturnDays, 0..365) { c.settings.setDefaultReturnDays(it) }
            s.returnDaysByShop.toSortedMap().forEach { (shop, days) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(shop, Modifier.weight(1f))
                    Text(stringResource(R.string.n_days, days)); IconButton(onClick = { c.settings.setReturnDaysForShop(shop, null) }) { Icon(Icons.Filled.Close, stringResource(R.string.remove)) }
                }
            }
        } }
    }
    if (dialog) {
        val a = edit
        var shop by remember { mutableStateOf(a?.shop ?: "") }; var name by remember { mutableStateOf(a?.name ?: "") }; var email by remember { mutableStateOf(a?.email ?: "") }; var active by remember { mutableStateOf(a?.active ?: true) }
        FormDialog(stringResource(if (a == null) R.string.add_account else R.string.edit_account), { dialog = false }, saveEnabled = shop.isNotBlank() && name.isNotBlank(), onSave = {
            c.org.saveAccount((a ?: AccountEntity(shop = "", name = "")).copy(shop = shop.trim(), name = name.trim(), email = email.trim().ifBlank { null }, active = active)); null
        }) {
            OutlinedTextField(shop, { shop = it }, label = { Text(stringResource(R.string.shop)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.account_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(email, { email = it }, label = { Text(stringResource(R.string.email)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            SwitchRow(stringResource(R.string.active), null, active) { active = it }
        }
    }
    if (daysDialog) {
        var shop by remember { mutableStateOf("") }; var days by remember { mutableStateOf("14") }
        FormDialog(stringResource(R.string.return_periods), { daysDialog = false }, saveEnabled = shop.isNotBlank() && days.toIntOrNull() != null, onSave = { c.settings.setReturnDaysForShop(shop.trim(), days.toInt()); null }) {
            DropdownField(stringResource(R.string.shop), shops, shop.takeIf { it in shops }, { it }, { shop = it })
            OutlinedTextField(shop, { shop = it }, label = { Text(stringResource(R.string.shop)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(days, { days = it.filter(Char::isDigit) }, label = { Text(stringResource(R.string.default_return_days)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        }
    }
}

// ------------------------------------------------------------------ Tags & Sammlungen

@Composable
fun OrganizeSettings(onBack: () -> Unit) {
    val c = container(); val scope = rememberCoroutineScope(); val data = appData()
    val tags by data.tags.collectAsState(); val orderTags by data.orderTags.collectAsState(); val cols by data.collections.collectAsState(); val colOrders by data.collectionOrders.collectAsState()
    var newCol by remember { mutableStateOf(false) }; var confirm by remember { mutableStateOf<(suspend () -> Unit)?>(null) }
    ScreenScaffold(stringResource(R.string.set_organize), onBack = onBack) { pad ->
        Column(Modifier.padding(pad)) { SettingsColumn {
            SectionTitle(stringResource(R.string.tags))
            Text(stringResource(R.string.tags_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (tags.isEmpty()) Text("–")
            tags.forEach { t -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text("#${t.name}", Modifier.weight(1f)); Text(orderTags.count { it.tagId == t.id }.toString(), color = MaterialTheme.colorScheme.onSurfaceVariant)
                IconButton(onClick = { confirm = { c.org.deleteTag(t.id) } }) { Icon(Icons.Filled.Delete, stringResource(R.string.delete)) } } }
            SectionTitle(stringResource(R.string.collections)) { TextButton(onClick = { newCol = true }) { Text(stringResource(R.string.add)) } }
            if (cols.isEmpty()) Text("–")
            cols.forEach { col -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text(col.name, Modifier.weight(1f)); Text(colOrders.count { it.collectionId == col.id }.toString(), color = MaterialTheme.colorScheme.onSurfaceVariant)
                IconButton(onClick = { confirm = { c.org.deleteCollection(col.id) } }) { Icon(Icons.Filled.Delete, stringResource(R.string.delete)) } } }
        } }
    }
    if (newCol) { var name by remember { mutableStateOf("") }
        FormDialog(stringResource(R.string.add_collection), { newCol = false }, saveEnabled = name.isNotBlank(), onSave = { c.org.createCollection(name); null }) {
            OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.name)) }, singleLine = true, modifier = Modifier.fillMaxWidth()) } }
    confirm?.let { a -> ConfirmDialog(stringResource(R.string.delete), stringResource(R.string.delete_label_text), onConfirm = { scope.launch { a() } }, onDismiss = { confirm = null }) }
}

// ------------------------------------------------------------------ Daten

private enum class ExportKind(val mime: String, val ext: String) { JSON("application/json", "json"), CSV("text/csv", "csv"), XLSX("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "xlsx"), ZIP("application/zip", "zip"), PDF("application/pdf", "pdf"), BACKUP("application/zip", "zip") }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DataSettings(onBack: () -> Unit, onWiped: () -> Unit) {
    val c = container(); val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val snackbar = rememberSnackbar()
    var backupAreas by remember { mutableStateOf(BackupArea.values().toSet()) }
    var pending by remember { mutableStateOf<Pair<ExportKind, String?>?>(null) }
    var restoreUri by remember { mutableStateOf<Uri?>(null) }; var restoreAreas by remember { mutableStateOf<Set<BackupArea>>(emptySet()) }
    var restoreInfo by remember { mutableStateOf<String?>(null) }; var restoreError by remember { mutableStateOf<String?>(null) }
    var csvDialog by remember { mutableStateOf<List<String>?>(null) }
    var wipe by remember { mutableStateOf(false) }; var working by remember { mutableStateOf(false) }
    val okMsg = stringResource(R.string.exported); val failMsg = stringResource(R.string.export_failed)
    val title = stringResource(R.string.report_title)
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val p = pending; pending = null
        if (uri != null && p != null) scope.launch {
            working = true
            val r = runCatching {
                ctx.contentResolver.openOutputStream(uri)!!.use { out: OutputStream ->
                    when (p.first) {
                        ExportKind.JSON -> c.exports.exportJson(out); ExportKind.CSV -> c.exports.exportCsv(p.second!!, out); ExportKind.XLSX -> c.exports.exportXlsx(out)
                        ExportKind.ZIP -> c.exports.exportZip(out); ExportKind.PDF -> c.exports.exportPdf(out, title); ExportKind.BACKUP -> c.backups.createBackup(backupAreas, out)
                    }
                }
            }
            working = false
            snackbar.showSnackbar(r.fold({ okMsg }, { c.log.error("export", "Export fehlgeschlagen", it); failMsg + ": " + it.userMessage() }))
        }
    }
    fun start(kind: ExportKind, name: String, dataset: String? = null) { pending = kind to dataset; create.launch("$name.${kind.ext}") }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            runCatching { ctx.contentResolver.openInputStream(uri)!!.use { c.backups.inspect(it) } }.onSuccess { m ->
                restoreUri = uri; restoreAreas = m.areas.mapNotNull { runCatching { BackupArea.valueOf(it) }.getOrNull() }.toSet()
                restoreInfo = ctx.getString(R.string.backup_info, java.text.DateFormat.getDateTimeInstance().format(java.util.Date(m.createdAt)), m.counts.entries.joinToString(", ") { "${it.key}: ${it.value}" })
            }.onFailure { snackbar.showSnackbar(it.userMessage()) }
        }
    }
    val stamp = remember { java.time.LocalDate.now().toString() }
    ScreenScaffold(stringResource(R.string.set_data), onBack = onBack, snackbar = snackbar) { pad ->
        Column(Modifier.padding(pad)) { SettingsColumn {
            if (working) LinearProgressIndicator(Modifier.fillMaxWidth())
            SectionTitle(stringResource(R.string.backup))
            Text(stringResource(R.string.backup_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                BackupArea.values().forEach { a -> FilterChip(a in backupAreas, { backupAreas = if (a in backupAreas) backupAreas - a else backupAreas + a }, label = { Text(areaLabel(a)) }) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = backupAreas.isNotEmpty() && !working, onClick = { start(ExportKind.BACKUP, "einkauf-backup-$stamp") }) { Text(stringResource(R.string.create_backup)) }
                OutlinedButton(enabled = !working, onClick = { open.launch(arrayOf("application/zip", "application/octet-stream", "application/json")) }) { Text(stringResource(R.string.restore_backup)) }
            }
            SectionTitle(stringResource(R.string.export))
            Text(stringResource(R.string.export_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(enabled = !working, onClick = { start(ExportKind.JSON, "einkauf-export-$stamp") }) { Text("JSON") }
                OutlinedButton(enabled = !working, onClick = { scope.launch { csvDialog = c.exports.csvDatasets() } }) { Text("CSV") }
                OutlinedButton(enabled = !working, onClick = { start(ExportKind.XLSX, "einkauf-export-$stamp") }) { Text("XLSX") }
                OutlinedButton(enabled = !working, onClick = { start(ExportKind.PDF, "einkauf-bericht-$stamp") }) { Text("PDF") }
                OutlinedButton(enabled = !working, onClick = { start(ExportKind.ZIP, "einkauf-komplett-$stamp") }) { Text(stringResource(R.string.zip_with_documents)) }
            }
            SectionTitle(stringResource(R.string.integrity))
            var issues by remember { mutableStateOf<List<String>?>(null) }
            OutlinedButton(onClick = { scope.launch { issues = c.backups.checkDatabase() } }) { Text(stringResource(R.string.check_database)) }
            issues?.let { l -> if (l.isEmpty()) Text(stringResource(R.string.db_ok), color = StatusColors.ok) else l.forEach { Text(it, color = StatusColors.bad, style = MaterialTheme.typography.bodySmall) } }
            SectionTitle(stringResource(R.string.danger_zone))
            Text(stringResource(R.string.wipe_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = { wipe = true }, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) { Text(stringResource(R.string.delete_all_data)) }
        } }
    }
    csvDialog?.let { sets ->
        AlertDialog(onDismissRequest = { csvDialog = null }, title = { Text("CSV") },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) { sets.forEach { n -> TextButton(onClick = { csvDialog = null; start(ExportKind.CSV, "einkauf-$n-$stamp", n) }) { Text(n) } } } },
            confirmButton = { TextButton(onClick = { csvDialog = null }) { Text(stringResource(R.string.close)) } })
    }
    restoreUri?.let { uri ->
        AlertDialog(onDismissRequest = { restoreUri = null }, title = { Text(stringResource(R.string.restore_backup)) },
            text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                restoreInfo?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                Text(stringResource(R.string.restore_warning), color = StatusColors.warn)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val avail = remember(uri) { restoreAreas }
                    avail.forEach { a -> FilterChip(a in restoreAreas, { restoreAreas = if (a in restoreAreas) restoreAreas - a else restoreAreas + a }, label = { Text(areaLabel(a)) }) }
                }
                restoreError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            } },
            confirmButton = { TextButton(enabled = restoreAreas.isNotEmpty(), onClick = { scope.launch {
                runCatching { c.backups.restore(restoreAreas) { ctx.contentResolver.openInputStream(uri)!! } }
                    .onSuccess { restoreUri = null; snackbar.showSnackbar(ctx.getString(R.string.restore_done)) }.onFailure { restoreError = it.userMessage() }
            } }) { Text(stringResource(R.string.restore)) } },
            dismissButton = { TextButton(onClick = { restoreUri = null }) { Text(stringResource(R.string.cancel)) } })
    }
    if (wipe) {
        var typed by remember { mutableStateOf("") }; val word = stringResource(R.string.wipe_word)
        AlertDialog(onDismissRequest = { wipe = false }, title = { Text(stringResource(R.string.delete_all_data)) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.wipe_text)); Text(stringResource(R.string.wipe_type, word))
                OutlinedTextField(typed, { typed = it }, singleLine = true) } },
            confirmButton = { TextButton(enabled = typed.trim().equals(word, true), onClick = { scope.launch { c.wipeAll(); wipe = false; onWiped() } }) { Text(stringResource(R.string.delete_all_data), color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { wipe = false }) { Text(stringResource(R.string.cancel)) } })
    }
}

@Composable
private fun areaLabel(a: BackupArea) = stringResource(when (a) {
    BackupArea.ORDERS -> R.string.area_orders; BackupArea.PARCELS -> R.string.area_parcels; BackupArea.PAYMENTS -> R.string.area_payments; BackupArea.RETURNS -> R.string.area_returns
    BackupArea.DOCUMENTS -> R.string.area_documents; BackupArea.ORGANIZATION -> R.string.area_organization; BackupArea.HISTORY -> R.string.area_history; BackupArea.IMPORTS -> R.string.area_imports
    BackupArea.EXTENSIONS -> R.string.area_extensions; BackupArea.RATES -> R.string.area_rates })

// ------------------------------------------------------------------ Erweiterungen

@Composable
fun ExtensionsSettings(onBack: () -> Unit) {
    val c = container(); val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val snackbar = rememberSnackbar()
    val exts by c.extensions.all.collectAsState()
    var install by remember { mutableStateOf(false) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            runCatching { c.extensions.install(ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes().toString(Charsets.UTF_8) }) }
                .onSuccess { snackbar.showSnackbar(ctx.getString(R.string.ext_installed, it.name)) }.onFailure { snackbar.showSnackbar(it.userMessage()) }
        }
    }
    ScreenScaffold(stringResource(R.string.set_extensions), onBack = onBack, snackbar = snackbar) { pad ->
        Column(Modifier.padding(pad)) { SettingsColumn {
            Text(stringResource(R.string.ext_intro), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { open.launch(arrayOf("application/json", "text/plain", "*/*")) }) { Text(stringResource(R.string.ext_from_file)) }
                OutlinedButton(onClick = { install = true }) { Text(stringResource(R.string.paste_text)) }
            }
            if (exts.isEmpty()) Text(stringResource(R.string.ext_none))
            exts.forEach { e ->
                val m = remember(e.manifestJson) { runCatching { c.extensions.manifestOf(e) }.getOrNull() }
                val granted = c.extensions.grantedOf(e)
                Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (m == null) Text(e.id, color = StatusColors.bad)
                        else {
                            Text("${m.name} ${m.version}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            if (m.author.isNotBlank()) Text(m.author, style = MaterialTheme.typography.bodySmall)
                            if (m.description.isNotBlank()) Text(m.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(stringResource(R.string.ext_contains, m.templates.size, m.carriers.size), style = MaterialTheme.typography.bodySmall)
                            Text(stringResource(R.string.ext_permissions), style = MaterialTheme.typography.labelMedium)
                            m.permissions.mapNotNull { runCatching { ExtPermission.valueOf(it) }.getOrNull() }.forEach { p ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(p in granted, { on -> scope.launch { c.extensions.setGranted(e.id, if (on) granted + p else granted - p) } })
                                    Text(permLabel(p), style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            SwitchRow(stringResource(R.string.enabled), if (granted.isEmpty()) stringResource(R.string.ext_grant_first) else null, e.enabled, enabled = granted.isNotEmpty()) { on ->
                                scope.launch { runCatching { c.extensions.setEnabled(e.id, on) }.onFailure { snackbar.showSnackbar(it.userMessage()) } } }
                        }
                        TextButton(onClick = { scope.launch { c.extensions.uninstall(e.id) } }) { Text(stringResource(R.string.uninstall), color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
        } }
    }
    if (install) { var text by remember { mutableStateOf("") }
        FormDialog(stringResource(R.string.set_extensions), { install = false }, saveEnabled = text.isNotBlank(), onSave = { runCatching { c.extensions.install(text) }.fold({ null }, { it.userMessage() }) }) {
            OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().heightIn(min = 180.dp), label = { Text("JSON") }) } }
}

@Composable
private fun permLabel(p: ExtPermission) = stringResource(when (p) {
    ExtPermission.READ_IMPORT_TEXT -> R.string.perm_read_import_text; ExtPermission.CREATE_ORDERS -> R.string.perm_create_orders; ExtPermission.CREATE_PARCELS -> R.string.perm_create_parcels
    ExtPermission.CREATE_PAYMENTS -> R.string.perm_create_payments; ExtPermission.ADD_CARRIERS -> R.string.perm_add_carriers })

// ------------------------------------------------------------------ Fehlerprotokoll & Diagnose

@Composable
fun LogSettings(onBack: () -> Unit) {
    val c = container(); val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val snackbar = rememberSnackbar()
    val errors by remember { c.db.meta().observeErrors(300) }.collectAsState(emptyList())
    val health by c.health.state.collectAsState()
    val okMsg = stringResource(R.string.exported)
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) scope.launch {
            runCatching {
                val sb = StringBuilder()
                sb.appendLine("Purchases diagnostics").appendLine("version=${BuildConfig.VERSION_NAME} android=${android.os.Build.VERSION.SDK_INT} device=${android.os.Build.MODEL}")
                sb.appendLine("db_issues=" + c.backups.checkDatabase())
                health.forEach { (k, h) -> sb.appendLine("integration $k enabled=${c.settings.value.isEnabled(k)} fails=${h.consecutiveFailures} permanent=${h.permanent} lastError=${h.lastError}") }
                sb.appendLine("--- errors ---")
                errors.forEach { sb.appendLine("${java.time.Instant.ofEpochMilli(it.time)} ${it.level} [${it.component}] ${it.message}" + (it.details?.let { d -> "\n$d" } ?: "")) }
                ctx.contentResolver.openOutputStream(uri)!!.use { it.write(sb.toString().toByteArray()) }
            }.onSuccess { snackbar.showSnackbar(okMsg) }.onFailure { snackbar.showSnackbar(it.userMessage()) }
        }
    }
    ScreenScaffold(stringResource(R.string.set_log), onBack = onBack, snackbar = snackbar, actions = {
        IconButton(onClick = { export.launch("diagnose-${java.time.LocalDate.now()}.txt") }) { Icon(Icons.Filled.Share, stringResource(R.string.export_diagnostics)) }
        IconButton(onClick = { scope.launch { c.db.meta().clearErrors() } }) { Icon(Icons.Filled.DeleteSweep, stringResource(R.string.clear_log)) }
    }) { pad ->
        Column(Modifier.padding(pad)) { SettingsColumn {
            Text(stringResource(R.string.log_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (errors.isEmpty()) EmptyState(Icons.Filled.CheckCircle, stringResource(R.string.log_empty))
            errors.forEach { e ->
                Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Column(Modifier.padding(10.dp)) {
                        Text("${dateTime(e.time)} · ${e.level} · ${e.component}", style = MaterialTheme.typography.labelSmall, color = if (e.level == "ERROR") StatusColors.bad else MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(e.message, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        } }
    }
}
