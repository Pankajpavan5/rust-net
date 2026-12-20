package com.englesoft.netspeedindicator.presentation.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// IMP-019: trimmed to the four fields actually read via `dimens`
// (iconSize/smallIconSize/mediumIconSize/contentPadding and four
// more were unused). AppTopBar uses vectorImageSize/verticalPadding.
@Immutable
data class AppDimensions(
    val bottomBarHeight: Dp = 55.dp,
    val horizontalPadding: Dp = 24.dp,
    val verticalPadding: Dp = 16.dp,
    val vectorImageSize: Dp = 28.dp
)

@Composable
fun rememberAppDimensions(): AppDimensions = remember { AppDimensions() }

val dimens: AppDimensions
    @Composable
    @ReadOnlyComposable
    get() = LocalDimensions.current

val LocalDimensions =
    staticCompositionLocalOf<AppDimensions> { error("AppDimensions must be provided") }
