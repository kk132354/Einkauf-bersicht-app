package de.einkauf.uebersicht.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import de.einkauf.uebersicht.R
import kotlinx.coroutines.launch

private data class Dest(val route: String, val labelRes: Int, val icon: ImageVector)

private val Destinations = listOf(
    Dest("home", R.string.nav_home, Icons.Filled.Home), Dest("orders", R.string.nav_orders, Icons.Filled.ShoppingBag), Dest("parcels", R.string.nav_parcels, Icons.Filled.LocalShipping),
    Dest("payments", R.string.nav_payments, Icons.Filled.Payments), Dest("products", R.string.nav_products, Icons.Filled.Inventory2), Dest("returns", R.string.nav_returns, Icons.Filled.AssignmentReturn),
    Dest("documents", R.string.nav_documents, Icons.Filled.Description), Dest("settings", R.string.nav_settings, Icons.Filled.Settings),
)

private fun NavHostController.goTop(route: String) = navigate(route) {
    popUpTo(graph.findStartDestination().id) { saveState = true }; launchSingleTop = true; restoreState = true
}

@Composable
fun AppRoot(pendingRoute: String?, onRouteConsumed: () -> Unit, onWiped: () -> Unit) {
    val c = container()
    val settings by c.settings.state.collectAsState()
    if (!settings.onboardingDone) { OnboardingScreen(onDone = {}); return }
    val nav = rememberNavController(); val drawer = rememberDrawerState(DrawerValue.Closed); val scope = rememberCoroutineScope()
    val backStack by nav.currentBackStackEntryAsState()
    val current = backStack?.destination?.route
    val topLevel = current in Destinations.map { it.route }

    fun go(route: String) {
        if (route in Destinations.map { it.route }) nav.goTop(route)
        else nav.navigate(route) { launchSingleTop = true }
    }
    LaunchedEffect(pendingRoute) { pendingRoute?.let { go(it); onRouteConsumed() } }
    val menu: () -> Unit = { scope.launch { drawer.open() } }
    val back: () -> Unit = { nav.popBackStack() }

    ModalNavigationDrawer(drawerState = drawer, gesturesEnabled = topLevel, drawerContent = {
        ModalDrawerSheet {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(24.dp))
            Destinations.forEach { d ->
                NavigationDrawerItem(label = { Text(stringResource(d.labelRes)) }, icon = { Icon(d.icon, null) }, selected = current == d.route || (d.route == "settings" && current?.startsWith("settings/") == true),
                    onClick = { scope.launch { drawer.close() }; go(d.route) }, modifier = Modifier.padding(horizontal = 12.dp))
            }
        }
    }) {
        NavHost(nav, startDestination = "home") {
            composable("home") { HomeScreen(menu, ::go, { go("order/$it") }, { go("parcel/$it") }) }
            composable("orders") { OrdersScreen(menu, { go("order/$it") }, { go("order/edit/0") }, { go("imports") }, { go("trash") }, { go("duplicates") }) }
            composable("order/{id}", listOf(navArgument("id") { type = NavType.LongType })) { e ->
                OrderDetailScreen(e.arguments!!.getLong("id"), back, { go("order/edit/${e.arguments!!.getLong("id")}") }, { go("parcel/$it") }, { go("document/$it") }, { go("returns") })
            }
            composable("order/edit/{id}", listOf(navArgument("id") { type = NavType.LongType })) { e ->
                val id = e.arguments!!.getLong("id")
                OrderEditScreen(id.takeIf { it > 0 }, back) { saved -> nav.popBackStack(); if (id == 0L) go("order/$saved") }
            }
            composable("parcels") { ParcelsScreen(menu, { go("parcel/$it") }, { go("order/$it") }) }
            composable("parcel/{id}", listOf(navArgument("id") { type = NavType.LongType })) { e -> ParcelDetailScreen(e.arguments!!.getLong("id"), back) { go("order/$it") } }
            composable("payments") { PaymentsScreen(menu, { go("order/$it") }) { go("stats") } }
            composable("stats") { StatsScreen(back) }
            composable("products") { ProductsScreen(menu) { go("order/$it") } }
            composable("returns") { ReturnsScreen(menu) { go("order/$it") } }
            composable("documents") { DocumentsScreen(menu) { go("document/$it") } }
            composable("document/{id}", listOf(navArgument("id") { type = NavType.LongType })) { e -> DocumentDetailScreen(e.arguments!!.getLong("id"), back) { go("order/$it") } }
            composable("imports") { ImportScreen(back, { go("order/$it") }) { go("settings/integrations") } }
            composable("conflicts") { ConflictsScreen(back) { go("order/$it") } }
            composable("duplicates") { DuplicatesScreen(back) { go("order/$it") } }
            composable("trash") { TrashScreen(back) }
            composable("history") { HistoryScreen(back) }
            composable("settings") { SettingsScreen(menu, ::go) }
            composable("settings/appearance") { AppearanceSettings(back) }
            composable("settings/dashboard") { DashboardSettings(back) }
            composable("settings/integrations") { IntegrationsSettings(back) { go("imports") } }
            composable("settings/notifications") { NotificationSettings(back) }
            composable("settings/shops") { ShopSettings(back) }
            composable("settings/organize") { OrganizeSettings(back) }
            composable("settings/data") { DataSettings(back, onWiped) }
            composable("settings/extensions") { ExtensionsSettings(back) }
            composable("settings/log") { LogSettings(back) }
        }
    }
}
