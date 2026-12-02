package de.einkauf.uebersicht

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import de.einkauf.uebersicht.ui.*
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

/** Rendert jeden Bildschirm mit Beispieldaten – findet Abstürze/fehlende Strings, die der Compiler nicht sieht. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ScreenSmokeTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var c: AppContainer
    private lateinit var ids: Map<String, Long>

    @Before fun setUp() {
        c = testContainer(ApplicationProvider.getApplicationContext())
        ids = runBlocking { seed(c) }
        c.settings.setOnboardingDone(true)
    }

    private fun show(content: @androidx.compose.runtime.Composable () -> Unit) {
        val data = AppData(c)
        rule.setContent {
            CompositionLocalProvider(LocalContainer provides c, LocalData provides data, LocalAppLocale provides Locale.ENGLISH) { EinkaufTheme(c.settings.value.theme) { content() } }
        }
        rule.waitForIdle()
        Thread.sleep(400); rule.waitForIdle()
    }

    private val noop: () -> Unit = {}
    private val id: (Long) -> Unit = {}

    @Test fun home() { show { HomeScreen(noop, {}, id, id) }; rule.onNodeWithText("Recent orders").assertExists() }
    @Test fun orders() { show { OrdersScreen(noop, id, noop, noop, noop, noop) }; rule.onNodeWithText("PO-111-222", substring = true).assertExists() }
    @Test fun orderDetail() { show { OrderDetailScreen(ids.getValue("order"), noop, noop, id, id, id) }; rule.onNodeWithText("Phone case", substring = true).assertExists() }
    @Test fun orderEditNew() { show { OrderEditScreen(null, noop) { } } }
    @Test fun orderEditExisting() { show { OrderEditScreen(ids.getValue("order"), noop) { } }; rule.onNodeWithText("PO-111-222").assertExists() }
    @Test fun parcels() { show { ParcelsScreen(noop, id, id) } ; rule.onNodeWithText("Case parcel", substring = true).assertExists() }
    @Test fun parcelDetail() { show { ParcelDetailScreen(ids.getValue("parcel"), noop, id) } }
    @Test fun payments() { show { PaymentsScreen(noop, id, noop) }; rule.onNodeWithText("Klarna", substring = true).assertExists() }
    @Test fun stats() { show { StatsScreen(noop) } }
    @Test fun products() { show { ProductsScreen(noop, id) }; rule.onNodeWithText("Phone case").assertExists() }
    @Test fun returns() { show { ReturnsScreen(noop, id) }; rule.onNodeWithText("Too big").assertExists() }
    @Test fun documents() { show { DocumentsScreen(noop, id) }; rule.onNodeWithText("Invoice", substring = true).assertExists() }
    @Test fun documentDetail() { show { DocumentDetailScreen(ids.getValue("doc"), noop, id) }; rule.onNodeWithText("Extracted values").assertExists() }
    @Test fun imports() { show { ImportScreen(noop, id, noop) } }
    @Test fun conflicts() { show { ConflictsScreen(noop, id) } }
    @Test fun duplicates() { show { DuplicatesScreen(noop, id) } }
    @Test fun trash() { show { TrashScreen(noop) } }
    @Test fun history() { show { HistoryScreen(noop) }; rule.onNodeWithText("Change history").assertExists() }
    @Test fun settings() { show { SettingsScreen(noop) {} } }
    @Test fun settingsAppearance() { show { AppearanceSettings(noop) } }
    @Test fun settingsDashboard() { show { DashboardSettings(noop) } }
    @Test fun settingsIntegrations() { show { IntegrationsSettings(noop, noop) } }
    @Test fun settingsNotifications() { show { NotificationSettings(noop) } }
    @Test fun settingsShops() { show { ShopSettings(noop) } }
    @Test fun settingsOrganize() { show { OrganizeSettings(noop) } }
    @Test fun settingsData() { show { DataSettings(noop, noop) } }
    @Test fun settingsExtensions() { show { ExtensionsSettings(noop) } }
    @Test fun settingsLog() { show { LogSettings(noop) } }
    @Test fun onboarding() { show { OnboardingScreen {} }; rule.onNodeWithText("Welcome").assertExists() }

    @Test fun integrationsEnabledStates() {
        listOf("email", "notification_listener", "dhl_api", "track17", "ecb_rates").forEach { c.settings.setIntegration(it, true) }
        show { IntegrationsSettings(noop, noop) }
    }

    @Test fun fullAppNavigation() {
        val data = AppData(c)
        rule.setContent { CompositionLocalProvider(LocalContainer provides c, LocalData provides data, LocalAppLocale provides Locale.ENGLISH) { EinkaufTheme(c.settings.value.theme) { AppRoot(null, {}, {}) } } }
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Menu").performClick(); rule.waitForIdle()
        listOf("Orders", "Parcels", "Payments", "Products", "Returns", "Documents", "Settings").forEach { label ->
            rule.onNodeWithContentDescription("Menu").performClick(); rule.waitForIdle()
            rule.onAllNodesWithText(label).onFirst().performClick(); rule.waitForIdle()
        }
    }
}
