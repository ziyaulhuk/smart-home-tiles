package com.ziyaulhuk.alexa.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.ziyaulhuk.alexa.BuildConfig
import com.ziyaulhuk.alexa.auth.LoginWebViewActivity

private const val ROUTE_HOME = "home"
private const val ROUTE_DEVICES = "devices"
private const val ROUTE_SETTINGS = "settings"
private const val ROUTE_DEVICE = "device/{key}"
private const val ROUTE_EDIT_FAVORITES = "edit-favorites"

/**
 * App shell: a sign-in screen when logged out, otherwise three bottom tabs
 * (Home / Devices / Settings) plus a full-screen device detail route.
 */
@Composable
fun AlexaHomeApp(viewModel: MainViewModel = viewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val loginLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) viewModel.onLoginComplete()
    }

    state.updateAvailable?.let { update ->
        AlertDialog(
            onDismissRequest = { viewModel.dismissUpdate() },
            title = { Text("Update available") },
            text = {
                Text(
                    "Version ${update.version} of Smart Home Tiles is available. " +
                        "You're running ${BuildConfig.VERSION_NAME}.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(
                                    Intent.ACTION_VIEW,
                                    Uri.parse(update.downloadUrl),
                                ),
                            )
                        }
                    },
                ) {
                    Text("Download")
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissUpdate() }) {
                    Text("Later")
                }
            },
        )
    }

    if (state.session == null) {
        LoginScreen(
            state = state,
            onSelectMarketplace = viewModel::selectMarketplace,
            onSignIn = {
                loginLauncher.launch(
                    Intent(context, LoginWebViewActivity::class.java)
                        .putExtra(
                            LoginWebViewActivity.EXTRA_MARKETPLACE,
                            state.marketplace.name,
                        ),
                )
            },
        )
        return
    }

    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val showBottomBar = currentRoute == null ||
        currentRoute == ROUTE_HOME ||
        currentRoute == ROUTE_DEVICES ||
        currentRoute == ROUTE_SETTINGS

    Scaffold(
        bottomBar = {
            if (showBottomBar) {
                NavigationBar {
                    val selected = when (currentRoute) {
                        ROUTE_DEVICES -> ROUTE_DEVICES
                        ROUTE_SETTINGS -> ROUTE_SETTINGS
                        else -> ROUTE_HOME
                    }
                    NavigationBarItem(
                        selected = selected == ROUTE_HOME,
                        onClick = {
                            navController.navigate(ROUTE_HOME) {
                                popUpTo(ROUTE_HOME) { inclusive = false }
                            }
                        },
                        icon = {
                            Icon(
                                if (selected == ROUTE_HOME) Icons.Filled.Home else Icons.Outlined.Home,
                                contentDescription = "Home",
                            )
                        },
                        label = { Text("Home") },
                    )
                    NavigationBarItem(
                        selected = selected == ROUTE_DEVICES,
                        onClick = {
                            navController.navigate(ROUTE_DEVICES) { popUpTo(ROUTE_HOME) }
                        },
                        icon = {
                            Icon(
                                if (selected == ROUTE_DEVICES) Icons.Filled.Devices else Icons.Outlined.Devices,
                                contentDescription = "Devices",
                            )
                        },
                        label = { Text("Devices") },
                    )
                    NavigationBarItem(
                        selected = selected == ROUTE_SETTINGS,
                        onClick = {
                            navController.navigate(ROUTE_SETTINGS) { popUpTo(ROUTE_HOME) }
                        },
                        icon = {
                            Icon(
                                if (selected == ROUTE_SETTINGS) Icons.Filled.Settings else Icons.Outlined.Settings,
                                contentDescription = "Settings",
                            )
                        },
                        label = { Text("Settings") },
                    )
                }
            }
        },
    ) { padding ->
        NavHost(
            navController = navController,
            startDestination = ROUTE_HOME,
            modifier = Modifier.padding(padding),
        ) {
            composable(ROUTE_HOME) {
                HomeScreen(
                    state = state,
                    viewModel = viewModel,
                    onOpenDevice = { key -> navController.navigate("device/${Uri.encode(key)}") },
                    onEditFavorites = { navController.navigate(ROUTE_EDIT_FAVORITES) },
                )
            }
            composable(ROUTE_DEVICES) {
                DevicesScreen(state = state, viewModel = viewModel) { key ->
                    navController.navigate("device/${Uri.encode(key)}")
                }
            }
            composable(ROUTE_SETTINGS) {
                SettingsScreen(state = state, viewModel = viewModel)
            }
            composable(
                route = ROUTE_DEVICE,
                arguments = listOf(navArgument("key") { type = NavType.StringType }),
            ) { entry ->
                DeviceDetailScreen(
                    state = state,
                    viewModel = viewModel,
                    deviceKey = entry.arguments?.getString("key").orEmpty(),
                    onBack = { navController.popBackStack() },
                )
            }
            composable(ROUTE_EDIT_FAVORITES) {
                EditFavoritesScreen(
                    favorites = state.favorites.mapNotNull { id ->
                        state.devices.firstOrNull { it.id == id }
                    },
                    onDone = viewModel::reorderFavorites,
                    onRemove = { viewModel.toggleFavorite(it) },
                    onBack = { navController.popBackStack() },
                )
            }
        }
    }
}
