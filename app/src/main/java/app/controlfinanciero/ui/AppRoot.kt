package app.controlfinanciero.ui

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.CreditCard
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.ReceiptLong
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import app.controlfinanciero.notify.Notifier
import app.controlfinanciero.ui.designsystem.Type
import app.controlfinanciero.ui.designsystem.Ui
import app.controlfinanciero.ui.designsystem.pressable
import app.controlfinanciero.ui.feature.analytics.AnalyticsScreen
import app.controlfinanciero.domain.AdviceTarget
import app.controlfinanciero.ui.feature.advice.AdviceScreen
import app.controlfinanciero.ui.feature.bills.BillsScreen
import app.controlfinanciero.ui.feature.goals.GoalsScreen
import app.controlfinanciero.ui.feature.people.PeopleScreen
import app.controlfinanciero.ui.feature.capture.CaptureScreen
import app.controlfinanciero.ui.feature.capture.RulesScreen
import app.controlfinanciero.ui.feature.capture.UnrecognizedScreen
import app.controlfinanciero.ui.feature.card.CardScreen
import app.controlfinanciero.ui.feature.card.ImportScreen
import app.controlfinanciero.ui.feature.catalog.AccountsScreen
import app.controlfinanciero.ui.feature.catalog.BudgetsScreen
import app.controlfinanciero.ui.feature.catalog.CategoriesScreen
import app.controlfinanciero.ui.feature.editor.EditorRequest
import app.controlfinanciero.ui.feature.editor.TransactionEditorSheet
import app.controlfinanciero.ui.feature.home.HomeScreen
import app.controlfinanciero.ui.feature.places.LocationSettingsScreen
import app.controlfinanciero.ui.feature.places.PlacesScreen
import app.controlfinanciero.ui.feature.places.TripScreen
import app.controlfinanciero.ui.feature.places.TripsScreen
import app.controlfinanciero.ui.feature.settings.SettingsScreen
import app.controlfinanciero.ui.feature.transactions.InboxScreen
import app.controlfinanciero.ui.feature.transactions.TransactionsScreen
import kotlinx.serialization.Serializable

@Serializable object HomeRoute
@Serializable object TransactionsRoute
@Serializable object AnalyticsRoute
@Serializable object CardRoute
@Serializable object SettingsRoute
@Serializable data class AccountsRoute(val createCard: Boolean = false)
@Serializable object CategoriesRoute
@Serializable object BudgetsRoute
@Serializable object InboxRoute
@Serializable object CaptureRoute
@Serializable object UnrecognizedRoute
@Serializable object RulesRoute
@Serializable object PlacesRoute
@Serializable object TripsRoute
@Serializable data class TripRoute(val id: Long)
@Serializable object LocationSettingsRoute
@Serializable object ImportRoute
@Serializable object BillsRoute
@Serializable object AdviceRoute
@Serializable object PeopleRoute
@Serializable object GoalsRoute

private data class Tab(val route: Any, val label: String, val icon: ImageVector)

private val tabs = listOf(
    Tab(HomeRoute, "Resumen", Icons.Rounded.Home),
    Tab(TransactionsRoute, "Movimientos", Icons.Rounded.ReceiptLong),
    Tab(AnalyticsRoute, "Análisis", Icons.Rounded.BarChart),
    Tab(CardRoute, "Tarjeta", Icons.Rounded.CreditCard),
)

/**
 * Raíz de la app: navegación, barra de pestañas y la hoja del editor de movimientos, que se puede
 * abrir desde cualquier pantalla.
 *
 * @param destination destino pedido desde una notificación ([Notifier.DESTINATION_INBOX], etc.).
 */
@Composable
fun AppRoot(destination: String?, onDestinationHandled: () -> Unit) {
    val nav = rememberNavController()
    var editor by remember { mutableStateOf<EditorRequest?>(null) }
    val openEditor: (EditorRequest) -> Unit = { editor = it }
    val haptics = LocalHapticFeedback.current

    LaunchedEffect(destination) {
        when (destination) {
            Notifier.DESTINATION_INBOX -> nav.navigate(InboxRoute) { launchSingleTop = true }
            Notifier.DESTINATION_CARD -> nav.switchTab(CardRoute)
            Notifier.DESTINATION_SETTINGS -> nav.navigate(SettingsRoute) { launchSingleTop = true }
            Notifier.DESTINATION_IMPORT -> nav.navigate(ImportRoute) { launchSingleTop = true }
            Notifier.DESTINATION_CAPTURE -> nav.navigate(CaptureRoute) { launchSingleTop = true }
            Notifier.DESTINATION_BUDGETS -> nav.navigate(BudgetsRoute) { launchSingleTop = true }
            Notifier.DESTINATION_ANALYTICS -> nav.switchTab(AnalyticsRoute)
            Notifier.DESTINATION_UPDATE -> nav.switchTab(HomeRoute)
            Notifier.DESTINATION_BILLS -> nav.navigate(BillsRoute) { launchSingleTop = true }
            Notifier.DESTINATION_NEW_EXPENSE -> editor = EditorRequest()
            Notifier.DESTINATION_ACCOUNTS -> nav.navigate(AccountsRoute()) { launchSingleTop = true }
        }
        if (destination != null) onDestinationHandled()
    }

    val openAdviceTarget: (AdviceTarget) -> Unit = { target ->
        when (target) {
            AdviceTarget.BILLS -> nav.navigate(BillsRoute)
            AdviceTarget.CARD -> nav.switchTab(CardRoute)
            AdviceTarget.BUDGETS -> nav.navigate(BudgetsRoute)
            AdviceTarget.INBOX -> nav.navigate(InboxRoute)
            AdviceTarget.SETTINGS -> nav.navigate(SettingsRoute)
            AdviceTarget.ANALYTICS -> nav.switchTab(AnalyticsRoute)
            AdviceTarget.TRANSACTIONS -> nav.switchTab(TransactionsRoute)
            AdviceTarget.CAPTURE -> nav.navigate(CaptureRoute)
            AdviceTarget.UNRECOGNIZED -> nav.navigate(UnrecognizedRoute)
            AdviceTarget.GOALS -> nav.navigate(GoalsRoute)
            // La instala quien muestra el consejo; si llega hasta aquí, se muestra en Resumen.
            AdviceTarget.UPDATE -> nav.switchTab(HomeRoute)
        }
    }

    val entry by nav.currentBackStackEntryAsState()
    val current = entry?.destination

    Column(Modifier.fillMaxSize().background(Ui.colors.background)) {
        NavHost(
            navController = nav,
            startDestination = HomeRoute,
            modifier = Modifier.weight(1f),
            enterTransition = { fadeIn(tween(220)) + slideInHorizontally(tween(260)) { it / 10 } },
            exitTransition = { fadeOut(tween(160)) },
            popEnterTransition = { fadeIn(tween(220)) },
            popExitTransition = { fadeOut(tween(160)) + slideOutHorizontally(tween(220)) { it / 10 } },
        ) {
            composable<HomeRoute> {
                HomeScreen(
                    onOpenSettings = { nav.navigate(SettingsRoute) },
                    onOpenBudgets = { nav.navigate(BudgetsRoute) },
                    onOpenBills = { nav.navigate(BillsRoute) },
                    onOpenPeople = { nav.navigate(PeopleRoute) },
                    onOpenGoals = { nav.navigate(GoalsRoute) },
                    onOpenAdvice = { nav.navigate(AdviceRoute) },
                    onOpenAdviceTarget = openAdviceTarget,
                    onOpenTransactions = { nav.switchTab(TransactionsRoute) },
                    onOpenCard = { nav.switchTab(CardRoute) },
                    onOpenAccounts = { nav.navigate(AccountsRoute()) },
                    onOpenTrip = { nav.navigate(TripRoute(it)) },
                    onEdit = openEditor,
                )
            }
            composable<TransactionsRoute> { TransactionsScreen(onEdit = openEditor) }
            composable<AnalyticsRoute> {
                AnalyticsScreen(onOpenPlaces = { nav.navigate(PlacesRoute) }, onOpenTrips = { nav.navigate(TripsRoute) }, onEdit = openEditor)
            }
            composable<CardRoute> {
                CardScreen(onAddCard = { nav.navigate(AccountsRoute(createCard = true)) }, onEdit = openEditor)
            }
            composable<SettingsRoute> {
                SettingsScreen(
                    onBack = nav::popBackStack,
                    onOpenAccounts = { nav.navigate(AccountsRoute()) },
                    onOpenCategories = { nav.navigate(CategoriesRoute) },
                    onOpenBudgets = { nav.navigate(BudgetsRoute) },
                    onOpenBills = { nav.navigate(BillsRoute) },
                    onOpenCapture = { nav.navigate(CaptureRoute) },
                    onOpenInbox = { nav.navigate(InboxRoute) },
                    onOpenLocation = { nav.navigate(LocationSettingsRoute) },
                )
            }
            composable<AccountsRoute> { backStackEntry ->
                AccountsScreen(onBack = nav::popBackStack, onEdit = openEditor, createCard = backStackEntry.toRoute<AccountsRoute>().createCard)
            }
            composable<CategoriesRoute> { CategoriesScreen(onBack = nav::popBackStack) }
            composable<BudgetsRoute> { BudgetsScreen(onBack = nav::popBackStack) }
            composable<BillsRoute> { BillsScreen(onBack = nav::popBackStack, onEdit = openEditor) }
            composable<PeopleRoute> { PeopleScreen(onBack = nav::popBackStack, onEdit = openEditor) }
            composable<GoalsRoute> { GoalsScreen(onBack = nav::popBackStack) }
            composable<AdviceRoute> { AdviceScreen(onBack = nav::popBackStack, onOpen = openAdviceTarget) }
            composable<InboxRoute> { InboxScreen(onBack = nav::popBackStack, onEdit = openEditor) }
            composable<CaptureRoute> {
                CaptureScreen(
                    onBack = nav::popBackStack,
                    onOpenUnrecognized = { nav.navigate(UnrecognizedRoute) },
                    onOpenRules = { nav.navigate(RulesRoute) },
                )
            }
            composable<UnrecognizedRoute> { UnrecognizedScreen(onBack = nav::popBackStack, onEdit = openEditor) }
            composable<RulesRoute> { RulesScreen(onBack = nav::popBackStack) }
            composable<PlacesRoute> {
                PlacesScreen(
                    onBack = nav::popBackStack,
                    onOpenLocationSettings = { nav.navigate(LocationSettingsRoute) },
                    onEdit = openEditor,
                )
            }
            composable<TripsRoute> {
                TripsScreen(
                    onBack = nav::popBackStack,
                    onOpenTrip = { nav.navigate(TripRoute(it)) },
                    onOpenLocationSettings = { nav.navigate(LocationSettingsRoute) },
                )
            }
            composable<TripRoute> { backStackEntry ->
                TripScreen(tripId = backStackEntry.toRoute<TripRoute>().id, onBack = nav::popBackStack, onEdit = openEditor)
            }
            composable<LocationSettingsRoute> { LocationSettingsScreen(onBack = nav::popBackStack) }
            composable<ImportRoute> {
                ImportScreen(onBack = { nav.switchTab(CardRoute) }, onAddCard = { nav.navigate(AccountsRoute(createCard = true)) })
            }
        }

        TabBar(
            selectedIndex = tabs.indexOfFirst { tab -> current?.hasRoute(tab.route::class) == true },
            onSelect = { nav.switchTab(tabs[it].route) },
            onAdd = {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                editor = EditorRequest()
            },
        )
    }

    editor?.let { request ->
        TransactionEditorSheet(request = request, onDismiss = { editor = null })
    }
}

/** Cambia de pestaña conservando el estado de cada una, como en una barra de pestañas nativa. */
private fun NavHostController.switchTab(route: Any) {
    // Desde una pantalla interna (Ajustes, Lugares…), tocar una pestaña lleva a su raíz en vez de
    // guardar y restaurar la pila, que dejaría al usuario en la misma pantalla interna.
    val onTabRoot = tabs.any { tab -> currentDestination?.hasRoute(tab.route::class) == true }
    // Resumen es el inicio del grafo: basta con volver a él. Pedir que se "restaure" podía traer de
    // vuelta la pila guardada de otra pestaña y dejar al usuario donde estaba.
    if (route == HomeRoute) {
        popBackStack(graph.findStartDestination().id, inclusive = false, saveState = onTabRoot)
        return
    }
    navigate(route) {
        popUpTo(graph.findStartDestination().id) { saveState = onTabRoot }
        launchSingleTop = true
        restoreState = onTabRoot
    }
}

@Composable
private fun TabBar(selectedIndex: Int, onSelect: (Int) -> Unit, onAdd: () -> Unit) {
    val colors = Ui.colors
    Column(Modifier.fillMaxWidth().background(colors.surface)) {
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(colors.separator))
        Row(Modifier.fillMaxWidth().navigationBarsPadding().height(60.dp), verticalAlignment = Alignment.CenterVertically) {
            TabItem(tabs[0], selectedIndex == 0, Modifier.weight(1f)) { onSelect(0) }
            TabItem(tabs[1], selectedIndex == 1, Modifier.weight(1f)) { onSelect(1) }
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Box(
                    modifier = Modifier.size(48.dp).clip(CircleShape).background(colors.accent).pressable(onClick = onAdd),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = "Agregar movimiento", tint = colors.onAccent, modifier = Modifier.size(28.dp))
                }
            }
            TabItem(tabs[2], selectedIndex == 2, Modifier.weight(1f)) { onSelect(2) }
            TabItem(tabs[3], selectedIndex == 3, Modifier.weight(1f)) { onSelect(3) }
        }
    }
}

@Composable
private fun TabItem(tab: Tab, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val color = if (selected) Ui.colors.accent else Ui.colors.secondaryLabel
    Column(
        modifier = modifier
            .height(60.dp)
            .selectable(
                selected = selected,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Tab,
                onClick = onClick,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
    ) {
        Icon(tab.icon, contentDescription = null, tint = color, modifier = Modifier.size(24.dp))
        Text(tab.label, style = Type.caption, color = color, maxLines = 1)
    }
}
