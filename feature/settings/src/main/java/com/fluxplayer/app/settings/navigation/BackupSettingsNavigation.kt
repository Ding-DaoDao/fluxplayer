package com.fluxplayer.app.settings.navigation

import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavOptions
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import androidx.navigation.navOptions
import com.fluxplayer.app.settings.screens.backup.BackupScreen

const val backupSettingsNavigationRoute = "backup_settings_route"
private const val OPEN_REMOTE_ARG = "openRemote"

fun NavController.navigateToBackupSettings(
    openRemoteBackupList: Boolean = false,
    navOptions: NavOptions? = navOptions { launchSingleTop = true },
) {
    val route = if (openRemoteBackupList) {
        "$backupSettingsNavigationRoute?$OPEN_REMOTE_ARG=true"
    } else {
        backupSettingsNavigationRoute
    }
    this.navigate(route, navOptions)
}

fun NavGraphBuilder.backupSettingsScreen(onNavigateUp: () -> Unit) {
    composable(
        route = "$backupSettingsNavigationRoute?$OPEN_REMOTE_ARG={$OPEN_REMOTE_ARG}",
        arguments = listOf(
            navArgument(OPEN_REMOTE_ARG) {
                type = NavType.BoolType
                defaultValue = false
            },
        ),
    ) { entry ->
        BackupScreen(
            onNavigateUp = onNavigateUp,
            openRemoteBackupList = entry.arguments?.getBoolean(OPEN_REMOTE_ARG) ?: false,
        )
    }
}
