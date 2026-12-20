package com.englesoft.netspeedindicator.presentation.screen.main.home

import com.englesoft.netspeedindicator.presentation.theme.icons.FilledIcons
import android.app.Activity
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.englesoft.netspeedindicator.R
import com.englesoft.netspeedindicator.core.util.FormatUtils
import com.englesoft.netspeedindicator.domain.model.SpeedInfo
import com.englesoft.netspeedindicator.domain.model.UsageInfo
import com.englesoft.netspeedindicator.presentation.component.AppTopBar
import com.englesoft.netspeedindicator.presentation.component.StopMonitoringDialog
import com.englesoft.netspeedindicator.presentation.theme.NetSpeedIndicatorTheme
import com.englesoft.netspeedindicator.presentation.theme.OutfitFontFamily
import com.englesoft.netspeedindicator.presentation.theme.dimens

@Composable
fun HomeScreen(
    viewModel: HomeViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    // IMP-015: hoist the event handler so it is not recreated (and
    // does not restart) on every recomposition.
    val onEvent = remember(viewModel) { viewModel::onEvent }
    val context = LocalContext.current

    // Handle activity finish
    LaunchedEffect(uiState.shouldFinishActivity) {
        if (uiState.shouldFinishActivity) {
            (context as? Activity)?.finishAffinity()
            onEvent(HomeUiEvent.OnActivityFinished)
        }
    }

    HomeScreenContent(
        uiState = uiState,
        onEvent = onEvent
    )
}

@Composable
private fun HomeScreenContent(
    uiState: HomeUiState,
    onEvent: (HomeUiEvent) -> Unit = {}
) {
    val scrollState = rememberScrollState()

    // IMP-016: a single shared blink transition for every dot on
    // this screen (was one infinite transition per dot). Its value
    // is read inside drawBehind{} in BlinkingDot, so animation
    // invalidates drawing only, never recomposition.
    val blinkAlpha = rememberInfiniteTransition(label = "BlinkShared")
        .animateFloat(
            initialValue = 1f,
            targetValue = 0.2f,
            animationSpec = infiniteRepeatable(
                animation = tween(1000, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "Alpha"
        )

    if (uiState.showStopDialog) {
        StopMonitoringDialog(
            onDismiss = { onEvent(HomeUiEvent.OnDismissDialog) },
            onConfirm = { onEvent(HomeUiEvent.OnConfirmStop) }
        )
    }

    Scaffold(
        topBar = {
            AppTopBar(
                title = stringResource(R.string.dashboard),
                subTitle = stringResource(R.string.real_time_monitor),
                showTrailingIcon = true,
                trailingIcon = FilledIcons.PowerSettingsNew,
                trailingIconContentDescription = stringResource(
                    if (uiState.isServiceRunning) R.string.stop_monitoring else R.string.start_monitoring
                ),
                onTrailingIconClick = {
                    onEvent(
                        if (uiState.isServiceRunning) HomeUiEvent.OnStopClick
                        else HomeUiEvent.OnStartClick
                    )
                }
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = paddingValues.calculateTopPadding())
                .verticalScroll(scrollState)
                .padding(horizontal = dimens.horizontalPadding),
            verticalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            CurrentSpeedCard(
                currentSpeed = uiState.currentSpeed,
                peakSpeed = uiState.peakSpeed,
                sessionDurationSeconds = uiState.sessionDurationSeconds,
                blinkAlpha = blinkAlpha
            )

            Column(
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.today_s_usage),
                        fontFamily = OutfitFontFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 20.sp,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                            .padding(horizontal = 12.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.reset_12_00_am),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                TotalUsageCard(
                    todayUsage = uiState.todayUsage,
                    blinkAlpha = blinkAlpha
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    UsageCard(
                        modifier = Modifier.weight(1f),
                        usage = uiState.todayUsage.totalDownloadBytes,
                        title = stringResource(R.string.download),
                        icon = FilledIcons.Download,
                        accentColor = Color(0xFF3B82F6) // Blue
                    )
                    UsageCard(
                        modifier = Modifier.weight(1f),
                        usage = uiState.todayUsage.totalUploadBytes,
                        title = stringResource(R.string.upload),
                        icon = FilledIcons.Upload,
                        accentColor = Color(0xFF10B981) // Emerald
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    UsageCard(
                        modifier = Modifier.weight(1f),
                        usage = uiState.todayUsage.mobileTotalBytes,
                        title = stringResource(R.string.mobile),
                        icon = FilledIcons.SignalCellularAlt,
                        accentColor = Color(0xFFF59E0B) // Amber
                    )
                    UsageCard(
                        modifier = Modifier.weight(1f),
                        usage = uiState.todayUsage.wifiTotalBytes,
                        title = stringResource(R.string.wifi),
                        icon = FilledIcons.Wifi,
                        accentColor = Color(0xFF6366F1) // Indigo
                    )
                }
            }

            Spacer(modifier = Modifier.height(dimens.bottomBarHeight))
        }
    }
}

@Composable
private fun CurrentSpeedCard(
    currentSpeed: SpeedInfo,
    peakSpeed: Long,
    sessionDurationSeconds: Long,
    blinkAlpha: State<Float>
) {
    val totalSpeed = currentSpeed.totalBytesPerSecond
    val downloadSpeed = currentSpeed.downloadBytesPerSecond
    val uploadSpeed = currentSpeed.uploadBytesPerSecond

    // IMP-015: formatted strings cached per value instead of
    // reformatting on every recomposition of the card.
    val totalValue = remember(totalSpeed) { FormatUtils.formatSpeedValue(totalSpeed) }
    val totalUnit = remember(totalSpeed) { FormatUtils.formatSpeedUnit(totalSpeed) }
    val downloadText = remember(downloadSpeed) { FormatUtils.formatSpeed(downloadSpeed) }
    val uploadText = remember(uploadSpeed) { FormatUtils.formatSpeed(uploadSpeed) }
    val peakText = remember(peakSpeed) { FormatUtils.formatSpeed(peakSpeed) }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(MaterialTheme.colorScheme.primary)
            .padding(20.dp)
    ) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Live Session Badge
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.1f))
                        .border(
                            1.dp,
                            MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.1f),
                            RoundedCornerShape(16.dp)
                        )
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    BlinkingDot(blinkAlpha)
                    Text(
                        text = stringResource(R.string.live_session),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimary,
                        letterSpacing = 1.sp
                    )
                }

                AudioWaveBars()
            }

            Spacer(modifier = Modifier.height(16.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = stringResource(R.string.total_speed).uppercase(),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.8f),
                        letterSpacing = 1.sp
                    )
                    Text(
                        text = buildAnnotatedString {
                            withStyle(
                                SpanStyle(
                                    fontSize = 36.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                            ) {
                                append(totalValue)
                            }
                            append(" ")
                            withStyle(
                                SpanStyle(
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.8f)
                                )
                            ) {
                                append(totalUnit)
                            }
                        },
                        fontFamily = OutfitFontFamily
                    )
                }

                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.2f))
                        .border(
                            1.dp,
                            MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.1f),
                            CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = FilledIcons.Speed,
                        contentDescription = "Speed",
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                GlassPanelStat(
                    modifier = Modifier.weight(1f),
                    label = stringResource(R.string.download),
                    value = downloadText,
                    icon = {
                        Icon(
                            FilledIcons.ArrowDownward,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                )
                GlassPanelStat(
                    modifier = Modifier.weight(1f),
                    label = stringResource(R.string.upload),
                    value = uploadText,
                    icon = {
                        Icon(
                            FilledIcons.ArrowUpward,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                GlassPanelStat(
                    modifier = Modifier.weight(1f),
                    label = stringResource(R.string.peak),
                    value = peakText,
                    icon = {
                        Icon(
                            FilledIcons.Speed,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                )
                GlassPanelStat(
                    modifier = Modifier.weight(1f),
                    label = stringResource(R.string.time),
                    value = sessionDurationText(sessionDurationSeconds),
                    icon = {
                        Icon(
                            FilledIcons.Timer,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                )
            }
        }
    }
}

@Composable
private fun GlassPanelStat(
    modifier: Modifier = Modifier,
    label: String,
    value: String,
    icon: @Composable () -> Unit
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.05f))
            .border(
                1.dp,
                MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.1f),
                RoundedCornerShape(12.dp)
            )
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.2f)),
            contentAlignment = Alignment.Center
        ) {
            icon()
        }
        Column {
            Text(
                text = label,
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.7f)
            )
            Text(
                text = value,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimary
            )
        }
    }
}

@Composable
private fun BlinkingDot(
    blinkAlpha: State<Float>,
    color: Color = MaterialTheme.colorScheme.onPrimary
) {
    // IMP-016: alpha is read in drawBehind{} (draw phase only), so
    // the 60-120 Hz blink never recomposes this or any parent.
    Box(
        modifier = Modifier
            .size(8.dp)
            .clip(CircleShape)
            .drawBehind {
                drawCircle(color = color, alpha = blinkAlpha.value)
            }
    )
}

/** IMP-015: session timer text isolated in a leaf, cached per second value. */
@Composable
private fun sessionDurationText(sessionDurationSeconds: Long): String =
    remember(sessionDurationSeconds) {
        FormatUtils.formatDuration(sessionDurationSeconds)
    }

@Composable
private fun AudioWaveBars() {
    Row(
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.Bottom,
        modifier = Modifier
            .height(24.dp)
            .alpha(0.6f)
    ) {
        listOf(0.3f, 0.5f, 0.7f, 0.4f, 0.6f).forEach { heightFraction ->
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .fillMaxHeight(heightFraction)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.onPrimary)
            )
        }
    }
}

@Composable
private fun TotalUsageCard(
    todayUsage: UsageInfo,
    blinkAlpha: State<Float>
) {
    val totalBytes = todayUsage.totalBytes
    val totalValue = remember(totalBytes) { FormatUtils.formatBytesValue(totalBytes) }
    val totalUnit = remember(totalBytes) { FormatUtils.formatBytesUnit(totalBytes) }
    val uploadBytes = todayUsage.totalUploadBytes
    val downloadBytes = todayUsage.totalDownloadBytes

    val uploadPercentage = if (totalBytes > 0) (uploadBytes.toFloat() / totalBytes) * 100f else 0f
    val downloadPercentage =
        if (totalBytes > 0) (downloadBytes.toFloat() / totalBytes) * 100f else 0f

    val (maxTitle, maxPercentage) = if (uploadPercentage >= downloadPercentage) {
        stringResource(R.string.upload) to uploadPercentage
    } else {
        stringResource(R.string.download) to downloadPercentage
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.2f))
            .border(
                1.dp,
                MaterialTheme.colorScheme.primary.copy(alpha = 0.2f),
                RoundedCornerShape(24.dp)
            )
            .padding(24.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.1f))
                            .border(
                                1.dp,
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.3f),
                                RoundedCornerShape(8.dp)
                            )
                            .padding(6.dp)
                    ) {
                        Icon(
                            imageVector = FilledIcons.DataUsage,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Text(
                        text = stringResource(R.string.total_usage).uppercase(),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        letterSpacing = 1.sp
                    )
                }

                Spacer(
                    modifier = Modifier.height(12.dp)
                )

                Text(
                    text = buildAnnotatedString {
                        withStyle(
                            SpanStyle(
                                fontSize = 42.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = OutfitFontFamily,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                        ) {
                            append(totalValue)
                        }
                        append(" ")
                        withStyle(
                            SpanStyle(
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        ) {
                            append(totalUnit)
                        }
                    },
                    fontFamily = OutfitFontFamily
                )

                Spacer(modifier = Modifier.height(16.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    BlinkingDot(
                        blinkAlpha = blinkAlpha,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = stringResource(R.string.active_monitoring).uppercase(),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        letterSpacing = 1.sp
                    )
                }
            }

            // Conic gauge mock
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(120.dp)
            ) {
                // Outer track
                CircularProgressIndicator(
                    modifier = Modifier.size(120.dp),
                    strokeWidth = 10.dp,
                    progress = { maxPercentage / 100f },
                    strokeCap = StrokeCap.Butt,
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.1f)
                )

                // Inner circle
                Box(
                    modifier = Modifier
                        .size(85.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.background)
                        .border(1.dp, Color.White.copy(alpha = 0.05f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = stringResource(R.string.today).uppercase(),
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            letterSpacing = 1.sp
                        )
                        Text(
                            text = "${maxPercentage.toInt()}%",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = maxTitle.uppercase(),
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            letterSpacing = 1.sp
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun UsageCard(
    modifier: Modifier = Modifier,
    title: String,
    usage: Long,
    icon: ImageVector,
    accentColor: Color
) {
    val usageValue = remember(usage) { FormatUtils.formatBytesValue(usage) }
    val usageUnit = remember(usage) { FormatUtils.formatBytesUnit(usage) }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(24.dp))
            .background(accentColor.copy(alpha = 0.05f))
            .border(1.dp, accentColor.copy(alpha = 0.1f), RoundedCornerShape(24.dp))
            .padding(20.dp)
            .height(108.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = accentColor.copy(alpha = 0.2f),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .size(48.dp)
        )

        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(accentColor)
                )

                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.SemiBold
                    )
                )
            }

            Text(
                text = buildAnnotatedString {
                    withStyle(
                        SpanStyle(
                            fontSize = 30.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                    ) {
                        append(usageValue)
                    }
                    append(" ")
                    withStyle(
                        SpanStyle(
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    ) {
                        append(usageUnit)
                    }
                },
                fontFamily = OutfitFontFamily
            )
        }
    }
}

@Preview
@Composable
fun HomeScreenPreview() {
    NetSpeedIndicatorTheme {
        HomeScreenContent(
            uiState = HomeUiState(),
            onEvent = {}
        )
    }
}