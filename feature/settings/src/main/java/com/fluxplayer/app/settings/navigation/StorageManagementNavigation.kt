package com.fluxplayer.app.settings.navigation

import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavOptions
import androidx.navigation.compose.composable
import com.fluxplayer.app.settings.screens.storage.StorageManagementScreen

const val storageManagementNavigationRoute = "storage_management_route"

fun NavController.navigateToStorageManagement(navOptions: NavOptions? = null) {
    this.navigate(storageManagementNavigationRoute, navOptions)
}

fun NavGraphBuilder.storageManagementScreen(onNavigateUp: () -> Unit) {
    composable(route = storageManagementNavigationRoute) {
        StorageManagementScreen(onNavigateUp = onNavigateUp)
    }
}
