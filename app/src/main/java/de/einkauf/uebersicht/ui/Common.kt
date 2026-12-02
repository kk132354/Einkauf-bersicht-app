package de.einkauf.uebersicht.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import de.einkauf.uebersicht.App
import de.einkauf.uebersicht.AppContainer
import de.einkauf.uebersicht.R
import de.einkauf.uebersicht.core.LocaleManager
import de.einkauf.uebersicht.domain.Money
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

val LocalContainer = staticCompositionLocalOf<AppContainer> { error("AppContainer fehlt") }
val LocalData = staticCompositionLocalOf<AppData> { error("AppData fehlt") }
val LocalAppLocale = staticCompositionLocalOf { Locale.getDefault() }

@Composable fun container(): AppContainer = LocalContainer.current
@Composable fun appData(): AppData = LocalData.current

@Composable fun money(minor: Long?, currency: String): String = Money.format(minor, currency, LocalAppLocale.current)

@Composable fun date(epochDay: Long?): String =
    epochDay?.let { LocalDate.ofEpochDay(it).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(LocalAppLocale.current)) } ?: "–"

@Composable fun dateTime(millis: Long?): String =
    millis?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withLocale(LocalAppLocale.current)) } ?: "–"

fun today(): Long = LocalDate.now().toEpochDay()

fun openUrl(context: Context, url: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

@Composable
fun StatusChip(text: String, color: Color, icon: ImageVector? = null, modifier: Modifier = Modifier) {
    Surface(modifier = modifier, shape = RoundedCornerShape(50), color = color.copy(alpha = 0.12f), border = BorderStroke(0.5.dp, color.copy(alpha = 0.4f))) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) { Icon(icon, null, Modifier.size(13.dp), tint = color); Spacer(Modifier.width(4.dp)) }
            Text(text, color = color, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun EmptyState(icon: ImageVector, text: String, modifier: Modifier = Modifier, hint: String? = null) {
    Column(modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(icon, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.outline)
        Spacer(Modifier.height(12.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (hint != null) { Spacer(Modifier.height(4.dp)); Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Row(modifier.fillMaxWidth().padding(top = 16.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
        action?.invoke()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InfoBanner(text: String, color: Color = StatusColors.info, icon: ImageVector = Icons.Filled.Info, onClick: (() -> Unit)? = null) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), shape = RoundedCornerShape(12.dp), color = color.copy(alpha = 0.1f),
        border = BorderStroke(0.5.dp, color.copy(alpha = 0.4f)), onClick = onClick ?: {}, enabled = onClick != null,
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = color, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(10.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
fun ConfirmDialog(title: String, text: String, confirmLabel: String = stringResource(R.string.delete), onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) }, text = { Text(text) },
        confirmButton = { TextButton(onClick = { onConfirm(); onDismiss() }) { Text(confirmLabel) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateField(label: String, epochDay: Long?, onChange: (Long?) -> Unit, modifier: Modifier = Modifier, clearable: Boolean = true) {
    var show by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = epochDay?.let { date(it) } ?: "", onValueChange = {}, readOnly = true, label = { Text(label) }, modifier = modifier.fillMaxWidth(),
        trailingIcon = {
            Row {
                if (clearable && epochDay != null) IconButton(onClick = { onChange(null) }) { Icon(Icons.Filled.Clear, stringResource(R.string.clear)) }
                IconButton(onClick = { show = true }) { Icon(Icons.Filled.CalendarMonth, label) }
            }
        },
        interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }.also { src ->
            LaunchedEffect(src) { src.interactions.collect { if (it is androidx.compose.foundation.interaction.PressInteraction.Release) show = true } }
        },
    )
    if (show) {
        val state = rememberDatePickerState(initialSelectedDateMillis = (epochDay ?: today()) * 86_400_000L)
        DatePickerDialog(onDismissRequest = { show = false },
            confirmButton = { TextButton(onClick = { state.selectedDateMillis?.let { onChange(Math.floorDiv(it, 86_400_000L)) }; show = false }) { Text(stringResource(R.string.ok)) } },
            dismissButton = { TextButton(onClick = { show = false }) { Text(stringResource(R.string.cancel)) } }) { DatePicker(state) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <T> DropdownField(label: String, options: List<T>, selected: T?, labelOf: @Composable (T) -> String, onSelect: (T) -> Unit, modifier: Modifier = Modifier, noneLabel: String? = null, onNone: (() -> Unit)? = null) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }, modifier = modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = selected?.let { labelOf(it) } ?: (noneLabel ?: ""), onValueChange = {}, readOnly = true, label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) }, modifier = Modifier.menuAnchor().fillMaxWidth(),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            if (noneLabel != null && onNone != null) DropdownMenuItem(text = { Text(noneLabel) }, onClick = { onNone(); expanded = false })
            options.forEach { o -> DropdownMenuItem(text = { Text(labelOf(o)) }, onClick = { onSelect(o); expanded = false }) }
        }
    }
}

/** Produktbild: lokale Datei (images/…) oder – nur wenn in den Einstellungen erlaubt – Internet-URL. */
@Composable
fun ProductImage(uri: String?, modifier: Modifier = Modifier, fallbackText: String = "", size: Int = 56) {
    val c = container()
    val allowRemote by c.settings.state.collectAsState()
    val shape = RoundedCornerShape(10.dp)
    val model: Any? = when {
        uri == null -> null
        uri.startsWith("http") -> if (allowRemote.loadRemoteImages) uri else null
        else -> File(c.app.filesDir, uri)
    }
    Box(modifier.size(size.dp).clip(shape).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
        if (model != null) AsyncImage(model = model, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        else Text(fallbackText.take(1).uppercase(), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = (size / 2.4).sp)
    }
}

@Composable
fun KeyValue(label: String, value: String, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(0.42f))
        Text(value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(0.58f))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScreenScaffold(
    title: String, onBack: (() -> Unit)? = null, onMenu: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {},
    floatingActionButton: @Composable () -> Unit = {}, snackbar: SnackbarHostState? = null, content: @Composable (PaddingValues) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    when {
                        onBack != null -> IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, stringResource(R.string.back)) }
                        onMenu != null -> IconButton(onClick = onMenu) { Icon(Icons.Filled.Menu, stringResource(R.string.menu)) }
                    }
                },
                actions = actions,
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        floatingActionButton = floatingActionButton,
        snackbarHost = { snackbar?.let { SnackbarHost(it) } },
        containerColor = MaterialTheme.colorScheme.background, content = content,
    )
}

@Composable
fun Dot(color: Color, size: Int = 8) = Box(Modifier.size(size.dp).clip(CircleShape).background(color))

/** Einheitliche Rückmeldung bei Fehlern. */
fun Throwable.userMessage(): String = message ?: javaClass.simpleName

@Composable
fun rememberSnackbar(): SnackbarHostState = remember { SnackbarHostState() }

val ContentPadding = PaddingValues(horizontal = 16.dp)
