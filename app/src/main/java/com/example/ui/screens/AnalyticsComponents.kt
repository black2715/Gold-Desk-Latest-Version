package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.TrendingDown
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.BusinessLogic
import com.example.model.Settings
import com.example.ui.components.GoldDeskAlertDialog
import com.example.ui.theme.*
import kotlin.math.abs
import kotlin.math.max

@Composable
internal fun AnalyticsMetricTile(
    label: String,
    value: String,
    subtitle: String? = null,
    accentColor: Color = Navy900,
    containerColor: Color = Color.White,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, CardBorder),
        color = containerColor
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MutedText, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(value, fontSize = 17.sp, fontWeight = FontWeight.Black, color = accentColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = Slate500, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
internal fun AnalyticsTrendChart(
    series: List<BusinessLogic.AdvancedAnalyticsPoint>,
    category: BusinessLogic.AnalyticsCategory,
    onPointClick: (BusinessLogic.CalendarPeriodOption) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Income vs Settlement Trend", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Navy800)
                Text("Tap any period bar to inspect underlying records", fontSize = 10.sp, color = Slate500)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AnalyticsLegendDot(color = Teal600, label = if (category == BusinessLogic.AnalyticsCategory.HELPER) "Share" else "Earned")
                AnalyticsLegendDot(color = Emerald500, label = if (category == BusinessLogic.AnalyticsCategory.HELPER) "Paid" else "Settled")
            }
        }

        if (series.isEmpty()) {
            Surface(color = Slate50, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                Text(
                    "No period bars in the selected range.",
                    fontSize = 11.sp,
                    color = Slate500,
                    modifier = Modifier.padding(14.dp),
                    textAlign = TextAlign.Center
                )
            }
            return
        }

        val maxTrend = max(1.0, series.maxOfOrNull { max(abs(it.earned), abs(it.settled)) } ?: 1.0)
        val fitWithoutScroll = series.size <= 7

        Surface(
            color = Slate50,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, CardBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            val rowModifier = if (fitWithoutScroll) {
                Modifier.fillMaxWidth().height(166.dp).padding(horizontal = 8.dp, vertical = 10.dp)
            } else {
                Modifier.fillMaxWidth().height(166.dp).horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 10.dp)
            }
            Row(
                modifier = rowModifier,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                series.forEach { pt ->
                    val earnedFrac = if (pt.earned == 0.0) 0.03f else (abs(pt.earned) / maxTrend).toFloat().coerceIn(0.06f, 1f)
                    val settledFrac = if (pt.settled == 0.0) 0.03f else (abs(pt.settled) / maxTrend).toFloat().coerceIn(0.06f, 1f)
                    val itemModifier = (if (fitWithoutScroll) Modifier.weight(1f) else Modifier.widthIn(min = 58.dp))
                        .testTag("analytics_bar_${pt.key}")

                    Surface(
                        onClick = {
                            onPointClick(
                                BusinessLogic.CalendarPeriodOption(
                                    key = pt.key,
                                    startDate = pt.startDate,
                                    endDate = pt.endDate,
                                    label = pt.label,
                                    shortLabel = pt.shortLabel
                                )
                            )
                        },
                        shape = RoundedCornerShape(8.dp),
                        color = Color.Transparent,
                        modifier = itemModifier
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Bottom,
                            modifier = Modifier.padding(horizontal = 3.dp, vertical = 4.dp)
                        ) {
                            Text(
                                formatCompactInr(pt.earned),
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (pt.earned > 0) Navy800 else Slate400,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Row(
                                modifier = Modifier.height(86.dp),
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                                verticalAlignment = Alignment.Bottom
                            ) {
                                Box(
                                    modifier = Modifier
                                        .width(14.dp)
                                        .fillMaxHeight(earnedFrac)
                                        .background(
                                            if (pt.earned > 0) Brush.verticalGradient(listOf(Teal500, Navy900))
                                            else Brush.verticalGradient(listOf(Slate200, Slate200)),
                                            RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)
                                        )
                                )
                                Box(
                                    modifier = Modifier
                                        .width(14.dp)
                                        .fillMaxHeight(settledFrac)
                                        .background(
                                            if (pt.settled > 0) Brush.verticalGradient(listOf(Emerald500, Emerald600))
                                            else Brush.verticalGradient(listOf(Slate200, Slate200)),
                                            RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)
                                        )
                                )
                            }
                            Spacer(modifier = Modifier.height(5.dp))
                            Text(
                                pt.shortLabel,
                                fontSize = 8.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Slate600,
                                maxLines = 2,
                                textAlign = TextAlign.Center,
                                lineHeight = 10.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun TeamComparisonSection(
    summary: BusinessLogic.AdvancedAnalyticsSummary,
    settings: Settings
) {
    val comparisons = summary.teamComparisons
    if (comparisons.isEmpty()) return

    val maxEarned = max(1.0, comparisons.maxOfOrNull { abs(it.totalEarned) } ?: 1.0)

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("analytics_team_comparison_card"),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, CardBorder),
        color = Color.White
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("TEAM COMPARISON & INSIGHTS", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Teal600, letterSpacing = 0.8.sp)
                Text("${settings.appraiser1Name} vs ${settings.appraiser2Name} vs ${settings.helperName}", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Navy800)
                Text(
                    "Breakdown for ${BusinessLogic.formatDateDisplay(summary.fromOption.startDate)} – ${BusinessLogic.formatDateDisplay(summary.toOption.endDate)}",
                    fontSize = 11.sp,
                    color = Slate500
                )
            }

            // Side-by-side cards on medium/expanded, stacked clean cards on compact phones
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val wide = maxWidth >= 600.dp
                if (wide) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        comparisons.forEach { person ->
                            TeamPersonCard(
                                person = person,
                                maxEarned = maxEarned,
                                helperName = settings.helperName,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        comparisons.forEach { person ->
                            TeamPersonCard(
                                person = person,
                                maxEarned = maxEarned,
                                helperName = settings.helperName,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }

            // Period-over-Period Trend Box
            summary.periodComparison?.let { pc ->
                val isPositive = pc.deltaEarned >= 0
                val deltaColor = if (isPositive) Emerald600 else Rose600
                val deltaBg = if (isPositive) Emerald50.copy(alpha = 0.6f) else Rose50.copy(alpha = 0.6f)
                Surface(
                    color = deltaBg,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, deltaColor.copy(alpha = 0.25f)),
                    modifier = Modifier.fillMaxWidth().testTag("analytics_period_comparison_card")
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = if (isPositive) Icons.Default.TrendingUp else Icons.Default.TrendingDown,
                                contentDescription = if (isPositive) "Income increased" else "Income decreased",
                                tint = deltaColor
                            )
                            Column {
                                Text("Period-over-Period Trend", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Navy800)
                                Text(
                                    "Prior (${pc.previousLabel}): ${BusinessLogic.formatInr(pc.previousEarned)} earned",
                                    fontSize = 10.sp,
                                    color = Slate600
                                )
                            }
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                "${if (isPositive) "+" else "−"}${BusinessLogic.formatInr(abs(pc.deltaEarned))}",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Black,
                                color = deltaColor
                            )
                            pc.deltaPercent?.let { pct ->
                                Text(
                                    "${if (pct >= 0) "+" else ""}$pct%",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = deltaColor
                                )
                            }
                        }
                    }
                }
            }

            // Data-Backed Financial Insights
            if (summary.insights.isNotEmpty()) {
                Surface(
                    color = Slate50,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, CardBorder),
                    modifier = Modifier.fillMaxWidth().testTag("analytics_insights_card")
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Default.Insights, contentDescription = "Insights", tint = Teal600, modifier = Modifier.size(16.dp))
                            Text("Financial Insights", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Navy800)
                        }
                        summary.insights.forEach { bullet ->
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("•", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Teal600)
                                Text(bullet, fontSize = 11.sp, color = Slate700, lineHeight = 15.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TeamPersonCard(
    person: BusinessLogic.PersonComparisonMetrics,
    maxEarned: Double,
    helperName: String,
    modifier: Modifier = Modifier
) {
    val accent = when (person.key) {
        "appraiser1" -> Indigo600
        "appraiser2" -> Blue600
        else -> Gold700
    }
    val roleTag = when (person.key) {
        "appraiser1" -> "AP1"
        "appraiser2" -> "AP2"
        else -> "H"
    }
    val barFrac = (abs(person.totalEarned) / maxEarned).toFloat().coerceIn(0.04f, 1f)

    Surface(
        color = Slate50,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, CardBorder),
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(roleTag, fontSize = 9.sp, fontWeight = FontWeight.Bold, color = accent)
                    Text(person.name, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, color = Navy800, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(BusinessLogic.formatInr(person.totalEarned), fontSize = 15.sp, fontWeight = FontWeight.Black, color = Navy900)
            }

            // Proportional visual comparison bar
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(7.dp)
                    .background(Slate200, RoundedCornerShape(4.dp))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(if (person.totalEarned > 0) barFrac else 0f)
                        .fillMaxHeight()
                        .background(accent, RoundedCornerShape(4.dp))
                )
            }

            // Source components
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Loan Fee Split", fontSize = 10.sp, color = Slate500)
                Text(BusinessLogic.formatInr(person.loanEarned), fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Navy800)
            }
            if (person.key == "appraiser1" || person.inspectionEarned != 0.0) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Inspection Net (100%)", fontSize = 10.sp, color = Slate500)
                    Text(BusinessLogic.formatInr(person.inspectionEarned), fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Teal600)
                }
            }
            if (person.adjustmentNet != 0.0) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Adjustments", fontSize = 10.sp, color = Slate500)
                    Text(BusinessLogic.formatInr(person.adjustmentNet), fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Rose600)
                }
            }

            HorizontalDivider(color = Slate200)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    "Settled: ${BusinessLogic.formatInr(person.settled)}",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Emerald600
                )
                Text(
                    "Pending: ${BusinessLogic.formatInr(person.pending)}",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (person.pending > 0) Rose600 else Slate500
                )
            }

            if (person.key != "helper" && person.helperPendingAllocation > 0) {
                Surface(color = Amber50, shape = RoundedCornerShape(6.dp), modifier = Modifier.fillMaxWidth()) {
                    Text(
                        "$helperName Pending Share (÷2): ${BusinessLogic.formatInr(person.helperPendingAllocation)}",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = Gold700,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
        }
    }
}

@Composable
internal fun CustomDateRangeSelector(
    startDate: String,
    endDate: String,
    onPickStart: () -> Unit,
    onPickEnd: () -> Unit,
    onApplyPreset: (days: Int) -> Unit,
    onThisMonthPreset: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = onPickStart,
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("analytics_custom_start_input")
            ) {
                Icon(Icons.Default.CalendarMonth, contentDescription = "Start date", modifier = Modifier.size(16.dp), tint = Teal600)
                Spacer(modifier = Modifier.width(6.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("Start Date", fontSize = 9.sp, color = Slate500)
                    Text(BusinessLogic.formatDateDisplay(startDate), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Navy900)
                }
            }
            OutlinedButton(
                onClick = onPickEnd,
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("analytics_custom_end_input")
            ) {
                Icon(Icons.Default.CalendarMonth, contentDescription = "End date", modifier = Modifier.size(16.dp), tint = Teal600)
                Spacer(modifier = Modifier.width(6.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("End Date", fontSize = 9.sp, color = Slate500)
                    Text(BusinessLogic.formatDateDisplay(endDate), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Navy900)
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            SuggestionChip(onClick = { onApplyPreset(6) }, label = { Text("Last 7 Days", fontSize = 10.sp) })
            SuggestionChip(onClick = onThisMonthPreset, label = { Text("This Month", fontSize = 10.sp) })
            SuggestionChip(onClick = { onApplyPreset(29) }, label = { Text("Last 30 Days", fontSize = 10.sp) })
            SuggestionChip(onClick = { onApplyPreset(89) }, label = { Text("Last 90 Days", fontSize = 10.sp) })
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PeriodRangeDropdown(
    label: String,
    selectedOption: BusinessLogic.CalendarPeriodOption,
    options: List<BusinessLogic.CalendarPeriodOption>,
    onOptionSelected: (BusinessLogic.CalendarPeriodOption) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = !expanded },
        modifier = modifier
    ) {
        OutlinedTextField(
            value = selectedOption.label,
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            label = { Text(label, fontSize = 11.sp) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(MenuAnchorType.PrimaryNotEditable),
            shape = RoundedCornerShape(10.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = Slate50,
                unfocusedContainerColor = Slate50
            )
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.heightIn(max = 320.dp)
        ) {
            options.forEach { opt ->
                DropdownMenuItem(
                    text = {
                        Text(
                            opt.label,
                            fontSize = 12.sp,
                            fontWeight = if (opt.key == selectedOption.key) FontWeight.Bold else FontWeight.Normal,
                            color = if (opt.key == selectedOption.key) Teal600 else Navy800
                        )
                    },
                    onClick = {
                        onOptionSelected(opt)
                        expanded = false
                    }
                )
            }
        }
    }
}

@Composable
internal fun AnalyticsDrillDownDialog(
    drillDownData: BusinessLogic.PeriodDrillDownData,
    selectedCategory: BusinessLogic.AnalyticsCategory,
    settings: Settings,
    onDismiss: () -> Unit
) {
    val catDisplay = when (selectedCategory) {
        BusinessLogic.AnalyticsCategory.OVERALL -> "Overall (Total Income)"
        BusinessLogic.AnalyticsCategory.APPRAISER_1 -> "AP1 · ${settings.appraiser1Name}"
        BusinessLogic.AnalyticsCategory.APPRAISER_2 -> "AP2 · ${settings.appraiser2Name}"
        BusinessLogic.AnalyticsCategory.HELPER -> "H · ${settings.helperName}"
    }
    GoldDeskAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(drillDownData.option.label, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Navy800)
                Text(
                    "$catDisplay · ${BusinessLogic.formatDateDisplay(drillDownData.option.startDate)} – ${BusinessLogic.formatDateDisplay(drillDownData.option.endDate)}",
                    fontSize = 10.sp,
                    color = Slate500
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MiniDrillKpi("Earned", BusinessLogic.formatInr(drillDownData.earned), Teal600, Modifier.weight(1f))
                    MiniDrillKpi("Settled", BusinessLogic.formatInr(drillDownData.settled), Emerald600, Modifier.weight(1f))
                    MiniDrillKpi("Pending", BusinessLogic.formatInr(drillDownData.pending), Rose600, Modifier.weight(1f))
                }
                Text(
                    "Underlying Records (${drillDownData.items.size})",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = Navy800
                )
                if (drillDownData.items.isEmpty()) {
                    Text("No financial records recorded in this period.", fontSize = 11.sp, color = Slate400)
                } else {
                    drillDownData.items.take(60).forEach { item ->
                        Surface(
                            color = Slate50,
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, CardBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(item.title, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Navy800)
                                    Text(
                                        "${BusinessLogic.formatDateDisplay(item.date)} · ${item.subtitle}",
                                        fontSize = 9.sp,
                                        color = Slate500
                                    )
                                    if (item.secondaryLabel.isNotBlank()) {
                                        Text(item.secondaryLabel, fontSize = 9.sp, color = Teal600, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                                Text(
                                    BusinessLogic.formatInr(item.amount),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (item.amount < 0) Rose600 else Navy900
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", fontWeight = FontWeight.Bold)
            }
        }
    )
}

@Composable
internal fun CollapsibleSectionBar(
    title: String,
    subtitle: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    testTag: String
) {
    Surface(
        onClick = onToggle,
        color = Slate50,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, CardBorder),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Navy800)
                Text(subtitle, fontSize = 9.sp, color = MutedText)
            }
            Icon(
                imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = if (expanded) "Collapse $title" else "Expand $title",
                tint = Navy800
            )
        }
    }
}

@Composable
internal fun MiniDrillKpi(label: String, value: String, color: Color, modifier: Modifier = Modifier) {
    Surface(
        color = Slate50,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, CardBorder),
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(8.dp)) {
            Text(label, fontSize = 9.sp, fontWeight = FontWeight.Bold, color = MutedText, maxLines = 1)
            Spacer(modifier = Modifier.height(2.dp))
            Text(value, fontSize = 12.sp, fontWeight = FontWeight.Black, color = color, maxLines = 1)
        }
    }
}

@Composable
internal fun AnalyticsLegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(modifier = Modifier.size(8.dp).background(color, RoundedCornerShape(2.dp)))
        Text(label, fontSize = 10.sp, color = Slate600, fontWeight = FontWeight.SemiBold)
    }
}

private fun formatCompactInr(amount: Double): String {
    val absAmt = abs(amount)
    val sign = if (amount < 0) "−" else ""
    return when {
        absAmt >= 100000.0 -> "${sign}₹${BusinessLogic.roundTwoDecimals(absAmt / 100000.0)}L"
        absAmt >= 1000.0 -> "${sign}₹${BusinessLogic.roundTwoDecimals(absAmt / 1000.0)}k"
        else -> BusinessLogic.formatInr(amount)
    }
}
