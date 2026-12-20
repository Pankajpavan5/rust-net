package com.englesoft.netspeedindicator.presentation.navigation

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import com.englesoft.netspeedindicator.presentation.screen.main.screen.MainScreen
import com.englesoft.netspeedindicator.presentation.util.appNavComposable

// IMP-019: the SnackbarHost, both CompositionLocals and the empty
// Onboarding destination were dead scaffolding (provided/created
// but never read or navigated to) and are removed.
@Composable
fun AppNavigation(
    navController: NavHostController,
    initialRoute: ScreenRoute
) {
    Scaffold(
        contentWindowInsets = WindowInsets(0)
    ) {
        AppNavHost(
            modifier = Modifier.padding(it),
            navController = navController,
            initialRoute = initialRoute
        )
    }
}

@Composable
fun AppNavHost(
    modifier: Modifier = Modifier,
    navController: NavHostController,
    initialRoute: ScreenRoute
) {
    NavHost(
        navController = navController,
        startDestination = initialRoute,
    ) {
        appNavComposable<ScreenRoute.Main> {
            MainScreen()
        }
    }
}
