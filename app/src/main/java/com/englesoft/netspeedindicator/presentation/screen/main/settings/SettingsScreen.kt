package com.englesoft.netspeedindicator.presentation.screen.main.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.FormatPaint
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.LockClock
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.englesoft.netspeedindicator.R
import com.englesoft.netspeedindicator.presentation.component.AppTopBar
import com.englesoft.netspeedindicator.presentation.theme.dimens

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current

    // Permissions can change in system settings while this screen is backgrounded;
    // recheck them whenever the screen comes back into the foreground.
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            viewModel.onEvent(SettingsUiEvent.OnResume)
        }
    }

    SettingsScreenContent(
        uiState = uiState,
        onEvent = viewModel::onEvent
    )
}

@Composable
private fun SettingsScreenContent(
    uiState: SettingsUiState,
    onEvent: (SettingsUiEvent) -> Unit = {}
) {
    Box(
        modifier = Modifier.fillMaxSize()
    ) {
        Scaffold(
            topBar = {
                AppTopBar(
                    title = stringResource(R.string.settings),
                    subTitle = stringResource(R.string.preferences_and_customization),
                    showTrailingIcon = false
                )
            },
            containerColor = Color.Transparent
        ) { paddingValues ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = paddingValues.calculateTopPadding())
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = dimens.horizontalPadding),
                verticalArrangement = Arrangement.spacedBy(24.dp)
            ) {
                // Appearance Section
                SettingsSection(
                    title = stringResource(R.string.appearance)
                ) {
                    GlassPanelItem(
                        icon = Icons.Default.Palette,
                        iconTint = Color(0xFF60A5FA), // blue-400
                        iconBgColor = Color(0xFF3B82F6).copy(alpha = 0.2f),
                        title = stringResource(R.string.app_theme),
                        subtitle = stringResource(R.string.theme_options_desc),
                        onClick = { onEvent(SettingsUiEvent.OnThemeCycle) },
                        trailingContent = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = when (uiState.appTheme) {
                                        1 -> stringResource(R.string.light)
                                        2 -> stringResource(R.string.dark)
                                        else -> stringResource(R.string.system)
                                    },
                                    fontSize = 14.sp,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Icon(
                                    Icons.Default.ChevronRight,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    )
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.05f),
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                    GlassPanelItem(
                        icon = Icons.Default.FormatPaint,
                        iconTint = Color(0xFFC084FC), // purple-400
                        iconBgColor = Color(0xFFA855F7).copy(alpha = 0.2f),
                        title = stringResource(R.string.dynamic_color),
                        subtitle = stringResource(R.string.match_system_wallpaper),
                        trailingContent = {
                            CustomSwitch(
                                checked = uiState.dynamicColor,
                                onCheckedChange = { onEvent(SettingsUiEvent.OnDynamicColorChanged(it)) }
                            )
                        }
                    )
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.05f),
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                    GlassPanelItem(
                        icon = Icons.Default.Language,
                        iconTint = Color(0xFFFB7185), // rose-400
                        iconBgColor = Color(0xFFF43F5E).copy(alpha = 0.2f),
                        title = stringResource(R.string.app_language),
                        subtitle = stringResource(R.string.english_us),
                        trailingContent = {
                            Text(
                                text = stringResource(R.string.en),
                                fontSize = 14.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    )
                }

                // Display Section
                SettingsSection(title = stringResource(R.string.display)) {
                    GlassPanelItem(
                        icon = Icons.Default.Speed,
                        iconTint = Color(0xFF34D399), // emerald-400
                        iconBgColor = Color(0xFF10B981).copy(alpha = 0.2f),
                        title = stringResource(R.string.unit_display),
                        subtitle = stringResource(R.string.mb_s_vs_mb_s),
                        trailingContent = {
                            Text(
                                text = "MB/s",
                                fontSize = 14.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    )
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.05f),
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                    GlassPanelItem(
                        icon = Icons.Default.LockClock,
                        iconTint = Color(0xFFFBBF24), // amber-400
                        iconBgColor = Color(0xFFF59E0B).copy(alpha = 0.2f),
                        title = stringResource(R.string.lock_screen_widget),
                        subtitle = stringResource(R.string.show_speed_on_lockscreen),
                        trailingContent = {
                            CustomSwitch(
                                checked = uiState.lockScreenNotification,
                                onCheckedChange = {
                                    onEvent(SettingsUiEvent.OnLockScreenNotificationChanged(it))
                                }
                            )
                        }
                    )
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.05f),
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                    GlassPanelItem(
                        icon = Icons.Default.NotificationsActive,
                        iconTint = Color(0xFFF472B6), // pink-400
                        iconBgColor = Color(0xFFEC4899).copy(alpha = 0.2f),
                        title = stringResource(R.string.notification_bar),
                        subtitle = stringResource(R.string.persistent_speed_monitor),
                        trailingContent = {
                            CustomSwitch(
                                checked = uiState.showUploadSpeed,
                                onCheckedChange = { onEvent(SettingsUiEvent.OnNotificationBarChanged(it)) }
                            )
                        }
                    )
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.05f),
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                    GlassPanelItem(
                        icon = Icons.Default.Timer,
                        iconTint = Color(0xFF38BDF8),
                        iconBgColor = Color(0xFF0EA5E9).copy(alpha = 0.2f),
                        title = stringResource(R.string.update_interval),
                        subtitle = stringResource(R.string.update_interval_desc),
                        onClick = { onEvent(SettingsUiEvent.OnPollingIntervalCycle) },
                        trailingContent = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "${uiState.pollingIntervalMs / 1000}s",
                                    fontSize = 14.sp,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Icon(
                                    Icons.Default.ChevronRight,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    )
                }

                // System Section
                SettingsSection(title = stringResource(R.string.system)) {
                    GlassPanelItem(
                        // No Icons.Default.Security available in the icon set in use; Info is the closest fit.
                        icon = Icons.Default.Info,
                        iconTint = Color(0xFF22D3EE), // cyan-400
                        iconBgColor = Color(0xFF06B6D4).copy(alpha = 0.2f),
                        title = stringResource(R.string.usage_access),
                        subtitle = stringResource(R.string.required_for_data_tracking),
                        onClick = { onEvent(SettingsUiEvent.OnRequestUsagePermission) },
                        trailingContent = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (uiState.hasUsagePermission) {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(16.dp))
                                            .background(Color(0xFF22C55E).copy(alpha = 0.2f)) // green-500/20
                                            .border(
                                                1.dp,
                                                Color(0xFF22C55E).copy(alpha = 0.3f),
                                                RoundedCornerShape(16.dp)
                                            )
                                            .padding(horizontal = 8.dp, vertical = 2.dp)
                                    ) {
                                        Text(
                                            stringResource(R.string.granted),
                                            fontSize = 12.sp,
                                            color = Color(0xFF4ADE80)
                                        )
                                    }
                                }
                                Icon(
                                    Icons.Default.ChevronRight,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    )
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.05f),
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                    GlassPanelItem(
                        icon = Icons.Default.BatteryChargingFull,
                        iconTint = Color(0xFFFB923C), // orange-400
                        iconBgColor = Color(0xFFF97316).copy(alpha = 0.2f),
                        title = stringResource(R.string.battery_optimization),
                        subtitle = stringResource(R.string.disable_for_accurate_monitoring),
                        onClick = { onEvent(SettingsUiEvent.OnRequestBatteryOptimization) },
                        trailingContent = {
                            CustomSwitch(
                                checked = uiState.isBatteryOptimizationDisabled,
                                onCheckedChange = { onEvent(SettingsUiEvent.OnRequestBatteryOptimization) }
                            )
                        }
                    )
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.05f),
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                    GlassPanelItem(
                        icon = Icons.Default.Refresh,
                        iconTint = Color(0xFFA78BFA), // violet-400
                        iconBgColor = Color(0xFF8B5CF6).copy(alpha = 0.2f),
                        title = stringResource(R.string.check_for_updates),
                        subtitle = stringResource(R.string.github_releases),
                        onClick = { onEvent(SettingsUiEvent.OnCheckForUpdates) },
                        trailingContent = {
                            Icon(
                                Icons.Default.ChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    )
                    if (uiState.isAutoStartAvailable) {
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.05f),
                            modifier = Modifier.padding(horizontal = 16.dp)
                        )
                        GlassPanelItem(
                            icon = Icons.Default.RocketLaunch,
                            iconTint = Color(0xFF2DD4BF),
                            iconBgColor = Color(0xFF14B8A6).copy(alpha = 0.2f),
                            title = stringResource(R.string.auto_start),
                            subtitle = stringResource(R.string.launch_on_device_boot),
                            onClick = { onEvent(SettingsUiEvent.OnRequestAutoStart) },
                            trailingContent = {
                                Icon(
                                    Icons.Default.ChevronRight,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun SettingsSection(title: String, content: @Composable () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = title.uppercase(),
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
            letterSpacing = 1.sp,
            modifier = Modifier.padding(start = 12.dp, bottom = 12.dp)
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.2f))
                .border(
                    1.dp,
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                    RoundedCornerShape(24.dp)
                )
                .padding(4.dp)
        ) {
            Column {
                content()
            }
        }
    }
}

@Composable
fun GlassPanelItem(
    icon: ImageVector,
    iconTint: Color,
    iconBgColor: Color,
    title: String,
    subtitle: String,
    onClick: (() -> Unit)? = null,
    trailingContent: @Composable () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(iconBgColor),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(24.dp)
                )
            }
            Column {
                Text(
                    text = title,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = subtitle,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        trailingContent()
    }
}

@Composable
fun CustomSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Switch(
        modifier = Modifier.scale(0.8f),
        checked = checked,
        onCheckedChange = onCheckedChange
    )
}
