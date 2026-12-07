package com.nexus.gamehub.ui

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.GetApp
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.VideogameAsset
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.WindowInsets
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.nexus.gamehub.di.AppContainer
import com.nexus.gamehub.ui.components.GlassBackground
import com.nexus.gamehub.ui.controllers.ControllersScreen
import com.nexus.gamehub.ui.emulator.EmulatorRuntimeScreen
import com.nexus.gamehub.ui.emulator.EmulatorScreen
import com.nexus.gamehub.ui.home.HomeScreen
import com.nexus.gamehub.ui.imports.ImportsScreen
import com.nexus.gamehub.ui.library.GameDetailScreen
import com.nexus.gamehub.ui.library.GameSettingsScreen
import com.nexus.gamehub.ui.library.LibraryScreen
import com.nexus.gamehub.ui.pc.PCCompatScreen
import com.nexus.gamehub.ui.performance.PerformanceScreen
import com.nexus.gamehub.ui.platforms.AndroidGamesScreen
import com.nexus.gamehub.ui.platforms.PlatformsScreen
import com.nexus.gamehub.ui.remote.RemoteScreen
import com.nexus.gamehub.ui.settings.LicensesScreen
import com.nexus.gamehub.ui.settings.SettingsScreen
import com.nexus.gamehub.ui.theme.NexusColors
import kotlinx.coroutines.launch
import kotlin.math.abs

object Routes {
    const val HOME = "home"
    const val LIBRARY = "library"
    const val GAME = "game/{id}"
    const val GAME_SETTINGS = "gamesettings/{id}"
    const val EMULATOR = "emulator"
    const val RUN = "run/{id}"
    const val IMPORTS = "imports"
    const val CONTROLLERS = "controllers"
    const val PERFORMANCE = "performance"
    const val PC = "pc"
    // Round 79: the pack manager moves here; Routes.PC is now the PC HUB
    // (the rebuilt mockup interface: hero start, container card, games, features).
    const val PC_COMPAT = "pccompat"
    const val PC_CONSOLE = "pcconsole/{id}"
    // Round 69: the DEDICATED Windows-PC place (slider entry, no game required).
    const val PC_DESKTOP = "pcdesktop"
    const val REMOTE = "remote"
    const val PLATFORMS = "platforms"
    const val ANDROID_GAMES = "android"
    const val SETTINGS = "settings"
    const val LICENSES = "licenses"

    fun game(id: Long) = "game/$id"
    fun run(id: Long) = "run/$id"
    fun gameSettings(id: Long) = "gamesettings/$id"
    fun pcConsole(id: Long) = "pcconsole/$id"
}

private data class NavItem(val route: String, val label: String, val icon: ImageVector)

private val drawerItems = listOf(
    NavItem(Routes.HOME, "Home", Icons.Filled.Home),
    NavItem(Routes.LIBRARY, "Game Library", Icons.Filled.VideogameAsset),
    NavItem(Routes.EMULATOR, "Emulator", Icons.Filled.Gamepad),
    NavItem(Routes.PC, "PC Runtime Hub", Icons.Filled.Computer),
    // Round 69: the desktop is its OWN place in the slider — one tap boots the PC.
    NavItem(Routes.PC_DESKTOP, "Windows Desktop", Icons.Filled.DesktopWindows),
    NavItem(Routes.REMOTE, "Remote Gaming", Icons.Filled.CloudSync),
    NavItem(Routes.PLATFORMS, "Platforms", Icons.Filled.SportsEsports),
    NavItem(Routes.ANDROID_GAMES, "Android Games", Icons.Filled.Apps),
    NavItem(Routes.IMPORTS, "Downloads & Imports", Icons.Filled.GetApp),
    NavItem(Routes.CONTROLLERS, "Controllers", Icons.Filled.Gamepad),
    NavItem(Routes.PERFORMANCE, "Performance", Icons.Filled.Speed),
    NavItem(Routes.SETTINGS, "Settings", Icons.Filled.Settings),
)

private val bottomItems = listOf(
    NavItem(Routes.HOME, "Home", Icons.Filled.Home),
    NavItem(Routes.LIBRARY, "Library", Icons.Filled.VideogameAsset),
    NavItem(Routes.EMULATOR, "Emulator", Icons.Filled.Gamepad),
    NavItem(Routes.PERFORMANCE, "Perf", Icons.Filled.Speed),
    NavItem(Routes.SETTINGS, "Settings", Icons.Filled.Settings),
)

private val bottomRoutes = bottomItems.map { it.route }.toSet()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppRoot(container: AppContainer, glassDark: Boolean = true) {
    val nav = rememberNavController()
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val backStack by nav.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination?.route

    val openDrawer: () -> Unit = { scope.launch { drawerState.open() } }
    val navigate: (String) -> Unit = { route ->
        nav.navigate(route) {
            popUpTo(Routes.HOME) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        // ROUND 70 (user: "when i slide my finger in screen anywhere the slider start
        // opening — fix by when i slide my finger on edge of screen at the slider
        // position it's open"): M3's ModalNavigationDrawer attaches an anchoredDrag
        // to the WHOLE content (source: Drawer.kt — Box.fillMaxSize().anchoredDraggable),
        // so ANY horizontal drag anywhere opened the slider — and it STEALS the
        // horizontal component of touchpad drags on the Windows desktop. Disabled here;
        // the edge-restricted opener below + the menu button are the only ways in.
        // Note: scrim-tap-close is gated by the same flag in M3, so a BackHandler is
        // added and every nav item closes the drawer.
        gesturesEnabled = false,
        drawerContent = {
            ModalDrawerSheet(drawerContainerColor = MaterialTheme.colorScheme.surface) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 24.dp),
                ) {
                    Column {
                        Text(
                            buildAnnotatedString {
                                withStyle(
                                    SpanStyle(
                                        brush = Brush.linearGradient(listOf(NexusColors.Blue, NexusColors.Violet, NexusColors.Cyan)),
                                        fontWeight = FontWeight.Black,
                                    ),
                                ) { append("NEXUS") }
                            },
                            style = MaterialTheme.typography.headlineMedium,
                        )
                        Text(
                            "GAME HUB",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                drawerItems.forEach { item ->
                    NavigationDrawerItem(
                        label = { Text(item.label) },
                        icon = { Icon(item.icon, contentDescription = null) },
                        selected = currentRoute == item.route,
                        onClick = {
                            scope.launch { drawerState.close() }
                            if (item.route == Routes.HOME) {
                                nav.popBackStack(Routes.HOME, false)
                            } else {
                                navigate(item.route)
                            }
                        },
                    )
                }
            }
        },
    ) {
        // Round 70: back button closes the open drawer (scrim-tap is a no-op while
        // full-area gestures are disabled).
        androidx.activity.compose.BackHandler(drawerState.isOpen) {
            scope.launch { drawerState.close() }
        }
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput("nx-edge-swipe") {
                    // EDGE-ONLY slider opener (round 70): a horizontal drag that STARTS
                    // inside the left-edge band (the slider's position) and moves right
                    // opens the drawer. Events are NEVER consumed, so app content — the
                    // desktop touchpad drags, lists, dialogs — keeps working untouched.
                    val edgePx = 28.dp.toPx()
                    val slopPx = viewConfiguration.touchSlop * 2f
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        var tracking = down.position.x <= edgePx
                        var opened = false
                        while (true) {
                            val ev = awaitPointerEvent()
                            val c = ev.changes.firstOrNull() ?: break
                            if (tracking && !opened && c.pressed) {
                                val dx = c.position.x - down.position.x
                                val dy = c.position.y - down.position.y
                                if (dx > slopPx && abs(dy) <= dx) {
                                    opened = true
                                    scope.launch { drawerState.open() }
                                }
                            }
                            if (!c.pressed) break
                        }
                    }
                },
        ) {
            GlassBackground(glassDark, Modifier.matchParentSize())
            Scaffold(
                containerColor = Color.Transparent,
                bottomBar = {
                    if (currentRoute in bottomRoutes) {
                        NavigationBar(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)) {
                            bottomItems.forEach { item ->
                                NavigationBarItem(
                                    selected = currentRoute == item.route,
                                    onClick = { navigate(item.route) },
                                    icon = { Icon(item.icon, contentDescription = null) },
                                    label = { Text(item.label) },
                                )
                            }
                        }
                    }
                },
            ) { padding ->
                NavHost(
                    navController = nav,
                    startDestination = Routes.HOME,
                    modifier = Modifier.padding(padding),
                    enterTransition = { slideInHorizontally(initialOffsetX = { it / 5 }) + fadeIn(tween(280)) },
                    exitTransition = { fadeOut(tween(200)) },
                    popEnterTransition = { fadeIn(tween(220)) },
                    popExitTransition = { slideOutHorizontally(targetOffsetX = { it / 5 }) + fadeOut(tween(240)) },
                ) {
                composable(Routes.HOME) {
                    HomeScreen(container, navigate, openDrawer)
                }
                composable(Routes.LIBRARY) {
                    LibraryScreen(container, navigate, openDrawer)
                }
                composable(Routes.GAME) { entry ->
                    val id = entry.arguments?.getString("id")?.toLongOrNull() ?: 0L
                    GameDetailScreen(container, id, navigate) { nav.popBackStack() }
                }
                composable(Routes.GAME_SETTINGS) { entry ->
                    val id = entry.arguments?.getString("id")?.toLongOrNull() ?: 0L
                    GameSettingsScreen(container, id) { nav.popBackStack() }
                }
                composable(Routes.EMULATOR) {
                    EmulatorScreen(container, navigate, openDrawer)
                }
                composable(Routes.RUN) { entry ->
                    val id = entry.arguments?.getString("id")?.toLongOrNull() ?: 0L
                    EmulatorRuntimeScreen(container, id) { nav.popBackStack() }
                }
                composable(Routes.IMPORTS) {
                    ImportsScreen(container, openDrawer)
                }
                composable(Routes.CONTROLLERS) {
                    ControllersScreen(container, openDrawer)
                }
                composable(Routes.PERFORMANCE) {
                    PerformanceScreen(container, openDrawer)
                }
                composable(Routes.PC) {
                    com.nexus.gamehub.ui.pc.PCHubScreen(container, openDrawer, navigate)
                }
                // Round 79: the runtime-pack manager lives behind the hub now.
                composable(Routes.PC_COMPAT) {
                    PCCompatScreen(container, openDrawer, navigate)
                }
                composable(Routes.PC_CONSOLE) { entry ->
                    val id = entry.arguments?.getString("id")?.toLongOrNull() ?: 0L
                    com.nexus.gamehub.ui.pc.PCConsoleScreen(container, id) { nav.popBackStack() }
                }
                // Round 69: the dedicated Windows desktop — boots the PC itself.
                composable(Routes.PC_DESKTOP) {
                    com.nexus.gamehub.ui.pc.PCDesktopScreen(container) { nav.popBackStack() }
                }
                composable(Routes.REMOTE) {
                    RemoteScreen(container, openDrawer)
                }
                composable(Routes.PLATFORMS) {
                    PlatformsScreen(container, navigate, openDrawer)
                }
                composable(Routes.ANDROID_GAMES) {
                    AndroidGamesScreen(container, openDrawer)
                }
                composable(Routes.SETTINGS) {
                    SettingsScreen(container, navigate, openDrawer)
                }
                composable(Routes.LICENSES) {
                    LicensesScreen { nav.popBackStack() }
                }
            }
            }
        }
    }
}

/** Shared top bar for secondary screens (back + drawer access). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScreenTopBar(
    title: String,
    onOpenDrawer: () -> Unit,
    showBack: Boolean = false,
    onBack: () -> Unit = {},
    actions: @Composable () -> Unit = {},
) {
    TopAppBar(
        title = { Text(title, fontWeight = FontWeight.Bold) },
        navigationIcon = {
            if (showBack) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
            } else {
                IconButton(onClick = onOpenDrawer) { Icon(Icons.Filled.Menu, contentDescription = "Menu") }
            }
        },
        actions = { actions() },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
    )
}
