package com.englesoft.netspeedindicator.presentation.screen.main.history

import com.englesoft.netspeedindicator.presentation.theme.icons.FilledIcons
import com.englesoft.netspeedindicator.presentation.theme.icons.OutlinedIcons
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.englesoft.netspeedindicator.R
import com.englesoft.netspeedindicator.core.util.FormatUtils
import com.englesoft.netspeedindicator.domain.model.UsageInfo
import com.englesoft.netspeedindicator.presentation.component.AppTopBar
import com.englesoft.netspeedindicator.presentation.theme.dimens
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

// IMP-012: hoisted formatters; created once instead of per row/tick.
private val MONTH_DAY_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MMM d", Locale.US)
private val MONTH_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MMM", Locale.US)
private val DAY_OF_MONTH_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("dd", Locale.US)
private val WEEKDAY_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("EEE", Locale.US)
private val YEAR_MONTH_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy-MM", Locale.US)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(
    viewModel: HistoryViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    HistoryScreenContent(
        uiState = uiState,
        onEvent = viewModel::onEvent
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HistoryScreenContent(
    uiState: HistoryUiState,
    onEvent: (HistoryUiEvent) -> Unit = {}
) {
    val dailyUsage = uiState.dailyUsage
    val isLoading = uiState.isLoading
    val selectedMonthIndex = uiState.selectedMonthIndex
    // IMP-012: resolved once here and passed to rows instead of
    // LocalDate.now() per row.
    val today = LocalDate.now()

    // T03-BUG-004: key on today too, so a month rollover while the
    // process survives cannot keep a stale yyyy-MM prefix.
    val targetMonthPrefix = remember(selectedMonthIndex, today) {
        YearMonth.from(today).minusMonths(selectedMonthIndex.toLong())
            .format(YEAR_MONTH_FORMATTER)
    }

    // BUG-017: index 3 ("Last 3 Months") loads three months of rows,
    // so filtering by minusMonths(3) matched nothing (0 B totals).
    // Sum every loaded row instead; other indices keep the
    // single-month prefix filter.
    val thisMonthUsage = remember(dailyUsage, targetMonthPrefix, selectedMonthIndex) {
        val rangedUsages = if (selectedMonthIndex == 3) {
            dailyUsage
        } else {
            dailyUsage.filter { it.date.startsWith(targetMonthPrefix) }
        }
        UsageInfo(
            date = "Total",
            wifiRxBytes = rangedUsages.sumOf { it.wifiRxBytes },
            wifiTxBytes = rangedUsages.sumOf { it.wifiTxBytes },
            mobileRxBytes = rangedUsages.sumOf { it.mobileRxBytes },
            mobileTxBytes = rangedUsages.sumOf { it.mobileTxBytes }
        )
    }

    // IMP-012: the range depends only on the selected window and the
    // loaded list bounds (yyyy-MM-dd sorts lexicographically), so it
    // is not recomputed on every live-usage tick. For index 3 the
    // range spans the loaded min..max dates (BUG-017).
    val firstLoadedDate = dailyUsage.firstOrNull()?.date
    val lastLoadedDate = dailyUsage.lastOrNull()?.date
    val dateRangeStr = remember(
        selectedMonthIndex, targetMonthPrefix, firstLoadedDate, lastLoadedDate
    ) {
        try {
            if (selectedMonthIndex == 3) {
                val dates = listOfNotNull(firstLoadedDate, lastLoadedDate)
                if (dates.isEmpty()) {
                    ""
                } else {
                    val minDate = LocalDate.parse(dates.min())
                    val maxDate = LocalDate.parse(dates.max())
                    "${minDate.format(MONTH_DAY_FORMATTER)} - " +
                        "${maxDate.format(MONTH_DAY_FORMATTER)}"
                }
            } else {
                val yearMonth = YearMonth.parse(targetMonthPrefix)
                val startOfMonth = yearMonth.atDay(1)
                val endOfMonth =
                    if (selectedMonthIndex == 0) today
                    else yearMonth.atEndOfMonth()
                "${startOfMonth.format(MONTH_DAY_FORMATTER)} - " +
                    "${endOfMonth.format(MONTH_DAY_FORMATTER)}"
            }
        } catch (e: Exception) {
            ""
        }
    }

    Scaffold(
        topBar = {
            AppTopBar(
                title = stringResource(R.string.history),
                subTitle = stringResource(R.string.data_usage_logs),
                showTrailingIcon = false
            )
        }
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = paddingValues.calculateTopPadding())
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = dimens.horizontalPadding)
            ) {
                Spacer(modifier = Modifier.height(8.dp))
                // Month Selector
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f))
                        .padding(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        SegmentedButton(
                            text = stringResource(R.string.this_month),
                            isSelected = selectedMonthIndex == 0,
                            modifier = Modifier.weight(1f),
                            onClick = { onEvent(HistoryUiEvent.OnSelectMonth(0)) }
                        )
                        SegmentedButton(
                            text = stringResource(R.string.last_month),
                            isSelected = selectedMonthIndex == 1,
                            modifier = Modifier.weight(1f),
                            onClick = { onEvent(HistoryUiEvent.OnSelectMonth(1)) }
                        )
                        SegmentedButton(
                            text = stringResource(R.string.last_3_months),
                            isSelected = selectedMonthIndex == 3,
                            modifier = Modifier.weight(1f),
                            onClick = { onEvent(HistoryUiEvent.OnSelectMonth(3)) }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // Table Area
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clip(RoundedCornerShape(24.dp))
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.7f))
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f), RoundedCornerShape(24.dp))
                ) {
                    Column(
                        modifier = Modifier.fillMaxSize()
                    ) {
                        TableHeader()

                        if (isLoading) {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                                    bottom = 140.dp
                                )
                            ) {
                                items(
                                    items = dailyUsage,
                                    key = { it.date }
                                ) { usage ->
                                    UsageRow(usage = usage, today = today)
                                }
                            }
                        }
                    }
                }
            }

            // Sticky Footer overlay
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.background) // opaque: rows must not bleed through (testing report 3.4)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 16.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.month_summary).uppercase(),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            letterSpacing = 1.sp
                        )
                        Text(
                            text = dateRangeStr,
                            color = MaterialTheme.colorScheme.primary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(16.dp))
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.2f))
                                .border(
                                    1.dp,
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.2f),
                                    RoundedCornerShape(16.dp)
                                )
                                .padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Total Usage
                        val (totalVal, totalUnit) = formatDataParts(thisMonthUsage.totalBytes)
                        Column {
                            Row(verticalAlignment = Alignment.Bottom) {
                                Text(
                                    text = totalVal,
                                    fontSize = 30.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    lineHeight = 30.sp
                                )
                                Spacer(modifier = Modifier.width(2.dp))
                                Text(
                                    text = totalUnit,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(bottom = 4.dp)
                                )
                            }
                            Text(
                                text = "TOTAL USAGE",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                letterSpacing = 1.sp,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }

                        // Divider
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .height(40.dp)
                                .background(MaterialTheme.colorScheme.outlineVariant)
                                .padding(horizontal = 12.dp)
                        )

                        // Mobile / Wifi splits
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            val (mobVal, mobUnit) = formatDataParts(thisMonthUsage.mobileTotalBytes)
                            Column {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = FilledIcons.SignalCellularAlt,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.secondary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "MOBILE",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Text(
                                    text = "$mobVal $mobUnit",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(start = 20.dp, top = 2.dp)
                                )
                            }

                            val (wifiVal, wifiUnit) = formatDataParts(thisMonthUsage.wifiTotalBytes)
                            Column {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = FilledIcons.Wifi,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.tertiary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "WIFI",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Text(
                                    text = "$wifiVal $wifiUnit",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(start = 20.dp, top = 2.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SegmentedButton(
    text: String,
    isSelected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(
                if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface.copy(alpha = 0.3f)
            )
            .clickable { onClick() }
            .padding(vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            fontSize = 12.sp,
            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
fun TableHeader() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 16.dp, horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Date
        Text(
            text = "Date".uppercase(),
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            letterSpacing = 1.sp,
            modifier = Modifier.weight(1f)
        )

        // Mobile
        Row(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                FilledIcons.SignalCellularAlt,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(14.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "Mobile".uppercase(),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                letterSpacing = 1.sp
            )
        }

        // WiFi
        Row(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                FilledIcons.Wifi,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(14.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "WiFi".uppercase(),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                letterSpacing = 1.sp
            )
        }

        // Total
        Row(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                OutlinedIcons.DonutLarge,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(14.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "Total".uppercase(),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                letterSpacing = 1.sp
            )
        }
    }
}

@Composable
fun UsageRow(usage: UsageInfo, today: LocalDate = LocalDate.now()) {
    // IMP-012: parse the row date once; reuse for weekday/month/day.
    val parsedDate = remember(usage.date) {
        try {
            LocalDate.parse(usage.date)
        } catch (e: Exception) {
            null
        }
    }
    val dateParts = if (parsedDate != null) {
        parsedDate.format(MONTH_FORMATTER) to
            parsedDate.format(DAY_OF_MONTH_FORMATTER)
    } else {
        "" to usage.date
    }
    val dayOfWeek = when {
        parsedDate == null -> usage.date
        parsedDate == today -> "Today"
        parsedDate == today.minusDays(1) -> "Yesterday"
        else -> parsedDate.format(WEEKDAY_FORMATTER)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Date Column
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = dayOfWeek,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = "${dateParts.first} ${dateParts.second}",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 10.sp,
                fontWeight = FontWeight.Normal
            )
        }

        // Mobile Column
        val (mobVal, mobUnit) = formatDataParts(usage.mobileTotalBytes)
        Text(
            text = "$mobVal $mobUnit",
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 14.sp,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f)
        )

        // WiFi Column
        val (wifiVal, wifiUnit) = formatDataParts(usage.wifiTotalBytes)
        Text(
            text = "$wifiVal $wifiUnit",
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 14.sp,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f)
        )

        // Total Column
        val (totVal, totUnit) = formatDataParts(usage.totalBytes)
        Text(
            text = "$totVal $totUnit",
            color = MaterialTheme.colorScheme.primary,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f)
        )
    }

    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 24.dp),
        thickness = 1.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
    )
}

// Delegates to FormatUtils so byte formatting is consistent with the Home screen
// (previously this reimplemented its own thresholds, which could show different values
// for the same byte count depending on which screen you were looking at).
private fun formatDataParts(bytes: Long): Pair<String, String> =
    FormatUtils.formatBytesValue(bytes) to FormatUtils.formatBytesUnit(bytes)
