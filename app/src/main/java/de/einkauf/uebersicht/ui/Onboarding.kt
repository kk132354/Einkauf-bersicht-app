package de.einkauf.uebersicht.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import de.einkauf.uebersicht.core.ThemeMode

@Composable
private fun Point(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, text: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.Top) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 2.dp).size(24.dp)); Spacer(Modifier.width(14.dp))
        Column { Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold); Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

/** Erster Start: erklärt Datenschutz, Berechtigungen und dass alle Verbindungen standardmäßig AUS sind. */
@Composable
fun OnboardingScreen(onDone: () -> Unit) {
    val c = container(); val s by c.settings.state.collectAsState()
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    Scaffold(containerColor = MaterialTheme.colorScheme.background) { pad ->
        Column(Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.onb_title), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.onb_subtitle), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(12.dp))
            Point(Icons.Filled.PhoneAndroid, stringResource(R.string.onb_local_title), stringResource(R.string.onb_local_text))
            Point(Icons.Filled.Cable, stringResource(R.string.onb_off_title), stringResource(R.string.onb_off_text))
            Point(Icons.Filled.FactCheck, stringResource(R.string.onb_confirm_title), stringResource(R.string.onb_confirm_text))
            Point(Icons.Filled.Security, stringResource(R.string.onb_perm_title), stringResource(R.string.onb_perm_text))
            SectionTitle(stringResource(R.string.language))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("system" to stringResource(R.string.lang_system), "de" to "Deutsch", "en" to "English").forEach { (k, l) -> FilterChip(s.language == k, { c.settings.setLanguage(k) }, label = { Text(l) }) }
            }
            SectionTitle(stringResource(R.string.theme))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(s.theme == ThemeMode.LIGHT, { c.settings.setTheme(ThemeMode.LIGHT) }, label = { Text(stringResource(R.string.theme_light)) })
                FilterChip(s.theme == ThemeMode.DARK, { c.settings.setTheme(ThemeMode.DARK) }, label = { Text(stringResource(R.string.theme_dark)) })
                FilterChip(s.theme == ThemeMode.SYSTEM, { c.settings.setTheme(ThemeMode.SYSTEM) }, label = { Text(stringResource(R.string.theme_system)) })
            }
            Spacer(Modifier.height(16.dp))
            if (Build.VERSION.SDK_INT >= 33) OutlinedButton(onClick = { notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.onb_allow_notifications)) }
            Button(onClick = { c.settings.setOnboardingDone(true); onDone() }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.onb_start)) }
        }
    }
}
