package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.BusinessLogic
import com.example.model.Inspection
import com.example.model.Loan
import com.example.model.Payment
import com.example.model.Receivable
import com.example.model.Settings
import com.example.ui.components.NavTab
import com.example.ui.components.QuickActionButton
import com.example.ui.theme.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

private val HeroCardShape = RoundedCornerShape(20.dp)
private val DashCardShape = RoundedCornerShape(16.dp)
private val DashIconBoxShape = RoundedCornerShape(10.dp)
private val DashButtonShape = RoundedCornerShape(8.dp)
private val BarTopShape = RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp)
private val DashDayTapShape = RoundedCornerShape(8.dp)
private val HeroCardGradient = Brush.linearGradient(listOf(Navy900, Navy700))
private val ActiveBarGradient = Brush.verticalGradient(listOf(Teal500, Teal600))
private val EmptyBarGradient = Brush.verticalGradient(listOf(Slate100, Slate100))

@Composable
fun DashboardScreen(
    loans: List<Loan>,
    inspections: List<Inspection>,
    payments: List<Payment>,
    receivables: List<Receivable>,
    settings: Settings,
    onNavigate: (NavTab) -> Unit,
    onOpenNewLoan: () -> Unit,
    onOpenNewCustomer: () -> Unit,
    modifier: Modifier = Modifier,
    precomputedSettlements: BusinessLogic.SettlementsSummary? = null
) {
    var weekOffset by remember { mutableIntStateOf(0) }
    var weeklyCategory by remember { mutableStateOf(BusinessLogic.AnalyticsCategory.OVERALL) }
    var selectedBarDay by remember { mutableStateOf<BusinessLogic.PeriodPoint?>(null) }

    val todayDate = remember { LocalDate.now() }
    val monthYearLabel = remember(todayDate) {
        todayDate.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale("en", "IN")))
    }

    val stats = remember(loans, inspections, payments, receivables, settings, todayDate) {
        BusinessLogic.calculateDashboardStats(loans, inspections, payments, receivables, settings, todayDate)
    }
    val settlements = precomputedSettlements ?: remember(loans, payments, settings, receivables) {
        BusinessLogic.calculateSettlements(loans, payments, settings, receivables)
    }

    val refWeekDate = remember(todayDate, weekOffset) {
        todayDate.plusDays(weekOffset * 7L).format(DateTimeFormatter.ISO_LOCAL_DATE)
    }
    val weekRange = remember(refWeekDate) { BusinessLogic.getWeekRangeMonToSat(refWeekDate) }
    val weeklySeries = remember(loans, inspections, receivables, settings, refWeekDate, weeklyCategory) {
        BusinessLogic.getPeriodSeries(loans, inspections, receivables, settings, "week", refWeekDate, weeklyCategory)
            .filter { !it.isSunday }
    }
    val displayedWeekTotal = remember(weeklySeries) { weeklySeries.sumOf { it.value } }

    val listState = rememberLazyListState()

    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item(key = "dash_header", contentType = "header") {
            Column {
                Text(
                    text = "FINANCIAL OVERVIEW",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = Teal600,
                    letterSpacing = 1.sp
                )
                Text(
                    text = "GoldDesk Dashboard",
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Black,
                    color = Navy800
                )
                Text(
                    text = "Real-time appraisal charges, settlements, and PNB rate operations",
                    fontSize = 12.sp,
                    color = MutedText
                )
            }
        }

        // Quick Access (6 Tiles matching original JS OD)
        item(key = "dash_quick_access", contentType = "quick_access") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "QUICK ACCESS",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = MutedText,
                    letterSpacing = 1.sp
                )

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QuickActionButton(
                        title = "Add Gold Loan",
                        icon = "＋",
                        bgColor = Blue50,
                        textColor = Blue600,
                        onClick = onOpenNewLoan,
                        modifier = Modifier.weight(1f)
                    )
                    QuickActionButton(
                        title = "Add Customer",
                        icon = "♙",
                        bgColor = Indigo50,
                        textColor = Indigo600,
                        onClick = onOpenNewCustomer,
                        modifier = Modifier.weight(1f)
                    )
                    QuickActionButton(
                        title = "Inspection",
                        icon = "◇",
                        bgColor = Emerald50,
                        textColor = Emerald600,
                        onClick = { onNavigate(NavTab.INSPECTION) },
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QuickActionButton(
                        title = "Settlement",
                        icon = "⇄",
                        bgColor = Rose50,
                        textColor = Rose600,
                        onClick = { onNavigate(NavTab.SETTLEMENTS) },
                        modifier = Modifier.weight(1f)
                    )
                    QuickActionButton(
                        title = "Gold Rate Poster",
                        icon = "₹",
                        bgColor = Amber100,
                        textColor = Gold700,
                        onClick = { onNavigate(NavTab.RATES) },
                        modifier = Modifier.weight(1f)
                    )
                    QuickActionButton(
                        title = "Loan Renewal",
                        icon = "◷",
                        bgColor = Purple50,
                        textColor = Purple600,
                        onClick = { onNavigate(NavTab.RENEWALS) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Card 1: Monthly Income Hero Card (Exact match to JS OD)
        item(key = "dash_hero_income", contentType = "hero_card") {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("monthly_income_card")
                    .clip(HeroCardShape)
                    .background(HeroCardGradient, HeroCardShape)
                    .padding(20.dp)
            ) {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${settings.appraiser1Name} — Monthly Income",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = Slate300
                        )
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .background(Color.White.copy(alpha = 0.1f), DashIconBoxShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("₹", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Emerald500)
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Text(
                        text = BusinessLogic.formatInr(stats.monthTotal),
                        fontSize = 32.sp,
                        fontWeight = FontWeight.Black,
                        color = Color.White
                    )

                    Spacer(modifier = Modifier.height(14.dp))
                    HorizontalDivider(color = Slate600.copy(alpha = 0.45f))
                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(monthYearLabel, fontSize = 11.sp, color = Slate400)
                        Text("Calendar Month", fontSize = 11.sp, color = Emerald500, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        // Cards 2 & 3: Appraiser 2 Total Pending & Helper Total Pending (Exact match to JS OD)
        item(key = "dash_pending_cards", contentType = "pending_cards") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .background(Color.White, DashCardShape)
                        .border(1.dp, CardBorder, DashCardShape)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${settings.appraiser2Name} — Total Pending",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = MutedText,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = { onNavigate(NavTab.SETTLEMENTS) },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                colors = ButtonDefaults.textButtonColors(containerColor = Rose50, contentColor = Rose600),
                                modifier = Modifier.height(26.dp)
                            ) {
                                Text("Settle", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        Text(
                            text = BusinessLogic.formatInr(stats.a2Unpaid),
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Black,
                            color = Navy800
                        )
                        HorizontalDivider(color = Slate100)
                        Text(
                            text = "Accrued: ${BusinessLogic.formatInr(settlements.a2.accrued)} · Paid: ${BusinessLogic.formatInr(settlements.a2.paid)}",
                            fontSize = 10.sp,
                            color = MutedText
                        )
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .background(Color.White, DashCardShape)
                        .border(1.dp, CardBorder, DashCardShape)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${settings.helperName} — Total Pending",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = MutedText,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = { onNavigate(NavTab.SETTLEMENTS) },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                colors = ButtonDefaults.textButtonColors(containerColor = Amber50, contentColor = Gold700),
                                modifier = Modifier.height(26.dp)
                            ) {
                                Text("Settle", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        Text(
                            text = BusinessLogic.formatInr(stats.helperPending),
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Black,
                            color = Navy800
                        )
                        HorizontalDivider(color = Slate100)
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Appraiser 1 Share", fontSize = 10.sp, color = MutedText, fontWeight = FontWeight.Medium)
                                Text(BusinessLogic.formatInr(stats.helperA1Share), fontSize = 10.sp, color = Navy800, fontWeight = FontWeight.Bold)
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Appraiser 2 Share", fontSize = 10.sp, color = MutedText, fontWeight = FontWeight.Medium)
                                Text(BusinessLogic.formatInr(stats.helperA2Share), fontSize = 10.sp, color = Navy800, fontWeight = FontWeight.Bold)
                            }
                        }
                }
            }
        }

        // Weekly Income Bar Chart with ‹ Prev / This week / Next › (Exact match to JS OD)
        item(key = "dash_weekly_chart", contentType = "weekly_chart") {
            val activeCategoryLabel = when (weeklyCategory) {
                BusinessLogic.AnalyticsCategory.OVERALL -> "Total Income"
                BusinessLogic.AnalyticsCategory.APPRAISER_1 -> "AP1 (${settings.appraiser1Name})"
                BusinessLogic.AnalyticsCategory.APPRAISER_2 -> "AP2 (${settings.appraiser2Name})"
                BusinessLogic.AnalyticsCategory.HELPER -> "H (${settings.helperName})"
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.White, DashCardShape)
                    .border(1.dp, CardBorder, DashCardShape)
                    .padding(16.dp)
            ) {
                    Column {
                        Text("Weekly Income (Mon – Sat)", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Navy800)
                        Text(
                            text = "$activeCategoryLabel · ${BusinessLogic.formatDateDisplay(weekRange.first)} – ${BusinessLogic.formatDateDisplay(weekRange.second)}",
                            fontSize = 11.sp,
                            color = MutedText
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(
                            BusinessLogic.AnalyticsCategory.OVERALL to "Total",
                            BusinessLogic.AnalyticsCategory.APPRAISER_1 to "AP1",
                            BusinessLogic.AnalyticsCategory.APPRAISER_2 to "AP2",
                            BusinessLogic.AnalyticsCategory.HELPER to "H"
                        ).forEach { (cat, chipLabel) ->
                            FilterChip(
                                selected = weeklyCategory == cat,
                                onClick = { weeklyCategory = cat; selectedBarDay = null },
                                label = { Text(chipLabel, fontSize = 11.sp, fontWeight = FontWeight.Bold) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = Teal600,
                                    selectedLabelColor = Color.White
                                ),
                                modifier = Modifier.testTag("dash_income_${cat.key}")
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(
                            onClick = { weekOffset -= 1; selectedBarDay = null },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                            border = BorderStroke(1.dp, CardBorder),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.height(30.dp)
                        ) {
                            Text("‹ Prev", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Slate700)
                        }
                        Button(
                            onClick = { weekOffset = 0; selectedBarDay = null },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (weekOffset == 0) Navy900 else Color.White,
                                contentColor = if (weekOffset == 0) Color.White else Slate700
                            ),
                            border = if (weekOffset == 0) null else BorderStroke(1.dp, CardBorder),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.height(30.dp)
                        ) {
                            Text("This week", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton(
                            onClick = { weekOffset += 1; selectedBarDay = null },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                            border = BorderStroke(1.dp, CardBorder),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.height(30.dp)
                        ) {
                            Text("Next ›", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Slate700)
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("Week Total:", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MutedText)
                        Text(
                            text = BusinessLogic.formatInr(displayedWeekTotal),
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Black,
                            color = Emerald600
                        )
                    }

                    selectedBarDay?.let { sel ->
                        Spacer(modifier = Modifier.height(8.dp))
                        Surface(
                            color = Navy900,
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                text = "${sel.label} (${BusinessLogic.formatDateDisplay(sel.key)}) · $activeCategoryLabel: ${BusinessLogic.formatInr(sel.value)}",
                                color = Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    val maxVal = max(1.0, weeklySeries.maxOfOrNull { abs(it.value) } ?: 1.0)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.Bottom
                    ) {
                        weeklySeries.forEach { day ->
                            val hasValue = day.value != 0.0
                            val frac = if (hasValue) (abs(day.value) / maxVal).toFloat().coerceIn(0.10f, 1f) else 0.06f
                            val isSelected = selectedBarDay?.key == day.key
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(DashDayTapShape)
                                    .clickable { selectedBarDay = day }
                                    .padding(vertical = 4.dp)
                            ) {
                                Box(
                                    modifier = Modifier.height(16.dp),
                                    contentAlignment = Alignment.BottomCenter
                                ) {
                                    if (hasValue) {
                                        Text(
                                            text = BusinessLogic.formatInrNumberOnly(day.value),
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (isSelected) Teal600 else Navy800,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Clip
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(96.dp),
                                    contentAlignment = Alignment.BottomCenter
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .width(26.dp)
                                            .fillMaxHeight(frac)
                                            .background(
                                                brush = if (day.value > 0) ActiveBarGradient else EmptyBarGradient,
                                                shape = BarTopShape
                                            )
                                    )
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = day.label,
                                    fontSize = 11.sp,
                                    fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.SemiBold,
                                    color = if (isSelected) Navy900 else Slate600,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
            }
        }

        item(key = "dash_bottom_spacer", contentType = "spacer") { Spacer(modifier = Modifier.height(60.dp)) }
    }
}
