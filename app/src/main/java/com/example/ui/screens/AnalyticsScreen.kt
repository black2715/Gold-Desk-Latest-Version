package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.PosterGenerator
import com.example.model.*
import com.example.ui.components.GoldDeskDatePickerDialog
import com.example.ui.components.SearchInput
import com.example.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.math.max

@Immutable
private data class AuditTransactionRow(
    val date: String,
    val type: String,
    val ref: String,
    val who: String,
    val gross: Double,
    val a1: Double?,
    val st: String,
    val headerText: String,
    val subtitleText: String,
    val formattedGross: String,
    val formattedA1: String?
)

@Immutable
private data class ReceivableRowModel(
    val rec: Receivable,
    val titleText: String,
    val dateTotalText: String,
    val paidPendingText: String,
    val pending: Double
)

private val AnalyticsCardShape = RoundedCornerShape(16.dp)
private val AnalyticsTileCardShape = RoundedCornerShape(14.dp)
private val ReceivableCardShape = RoundedCornerShape(12.dp)
private val AuditRowShape = RoundedCornerShape(10.dp)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AnalyticsScreen(
    customers: List<Customer>,
    loans: List<Loan>,
    inspections: List<Inspection>,
    payments: List<Payment>,
    receivables: List<Receivable>,
    settings: Settings,
    onOpenAddReceivable: () -> Unit,
    onOpenRecordReceipt: (Receivable) -> Unit,
    onExportBackup: () -> String,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val todayDate = remember { LocalDate.now() }
    val todayStr = remember(todayDate) { todayDate.format(DateTimeFormatter.ISO_LOCAL_DATE) }
    val monthStartStr = remember(todayDate) { todayDate.withDayOfMonth(1).format(DateTimeFormatter.ISO_LOCAL_DATE) }

    var selectedCategory by rememberSaveable { mutableStateOf(BusinessLogic.AnalyticsCategory.OVERALL) }
    var periodMode by rememberSaveable { mutableStateOf(BusinessLogic.AnalyticsPeriodMode.MONTHLY) }
    var fromKey by rememberSaveable(periodMode) { mutableStateOf<String?>(null) }
    var toKey by rememberSaveable(periodMode) { mutableStateOf<String?>(null) }
    var customStartDate by rememberSaveable { mutableStateOf(monthStartStr) }
    var customEndDate by rememberSaveable { mutableStateOf(todayStr) }
    var customPickerTarget by remember { mutableStateOf<String?>(null) }

    var showAllSeriesRows by rememberSaveable { mutableStateOf(false) }
    var historyExpanded by rememberSaveable { mutableStateOf(false) }
    var drillDownOption by remember { mutableStateOf<BusinessLogic.CalendarPeriodOption?>(null) }

    var auditSearch by remember { mutableStateOf("") }
    var auditExpanded by rememberSaveable { mutableStateOf(false) }

    val availableYears = remember(loans, inspections, receivables, payments, todayDate) {
        BusinessLogic.getAllAvailableAnalyticsYears(loans, inspections, receivables, payments, todayDate.year)
    }

    val periodOptions = remember(periodMode, availableYears) {
        when (periodMode) {
            BusinessLogic.AnalyticsPeriodMode.WEEKLY -> BusinessLogic.getCalendarWeekOptions(availableYears)
            BusinessLogic.AnalyticsPeriodMode.MONTHLY -> BusinessLogic.getCalendarMonthOptions(availableYears)
            BusinessLogic.AnalyticsPeriodMode.YEARLY -> BusinessLogic.getCalendarYearOptions(availableYears)
            BusinessLogic.AnalyticsPeriodMode.CUSTOM -> emptyList()
        }
    }

    val summary = remember(
        selectedCategory,
        periodMode,
        fromKey,
        toKey,
        customStartDate,
        customEndDate,
        loans,
        inspections,
        payments,
        receivables,
        customers,
        settings,
        todayDate
    ) {
        BusinessLogic.calculateAdvancedAnalytics(
            category = selectedCategory,
            mode = periodMode,
            fromKey = fromKey,
            toKey = toKey,
            loans = loans,
            inspections = inspections,
            payments = payments,
            receivables = receivables,
            customers = customers,
            settings = settings,
            today = todayDate,
            customStartDate = customStartDate,
            customEndDate = customEndDate
        )
    }

    val effectiveFromOption = summary.fromOption
    val effectiveToOption = summary.toOption

    val stats = remember(loans, inspections, payments, receivables, settings, todayDate) {
        BusinessLogic.calculateDashboardStats(loans, inspections, payments, receivables, settings, todayDate)
    }
    val periodTypeBreakdown = remember(loans, summary.isRangeValid, effectiveFromOption, effectiveToOption) {
        if (summary.isRangeValid) {
            BusinessLogic.calculateLoanTypeBreakdown(loans, effectiveFromOption.startDate, effectiveToOption.endDate)
        } else {
            BusinessLogic.LoanTypeBreakdownSummary()
        }
    }
    val allTimeTypeBreakdown = remember(loans) {
        BusinessLogic.calculateLoanTypeBreakdown(loans)
    }
    val periodThresholdBreakdown = remember(loans, settings.feeThreshold, summary.isRangeValid, effectiveFromOption, effectiveToOption) {
        if (summary.isRangeValid) {
            BusinessLogic.calculateLoanThresholdBreakdown(loans, settings.feeThreshold, effectiveFromOption.startDate, effectiveToOption.endDate)
        } else {
            BusinessLogic.LoanThresholdBreakdownSummary(threshold = settings.feeThreshold)
        }
    }
    val allTimeThresholdBreakdown = remember(loans, settings.feeThreshold) {
        BusinessLogic.calculateLoanThresholdBreakdown(loans, settings.feeThreshold)
    }

    val drillDownData = remember(
        drillDownOption,
        selectedCategory,
        loans,
        inspections,
        payments,
        receivables,
        customers,
        settings
    ) {
        drillDownOption?.let { opt ->
            BusinessLogic.getAnalyticsPeriodDrillDown(
                category = selectedCategory,
                option = opt,
                loans = loans,
                inspections = inspections,
                payments = payments,
                receivables = receivables,
                customers = customers,
                settings = settings
            )
        }
    }

    if (customPickerTarget != null) {
        val target = customPickerTarget!!
        val initialIso = if (target == "start") customStartDate else customEndDate
        val initialMillis = remember(initialIso) {
            val ld = BusinessLogic.parseDateOrNull(initialIso) ?: todayDate
            ld.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        }
        val datePickerState = rememberDatePickerState(initialSelectedDateMillis = initialMillis)
        GoldDeskDatePickerDialog(
            onDismissRequest = { customPickerTarget = null },
            confirmButton = {
                TextButton(
                    onClick = {
                        datePickerState.selectedDateMillis?.let { millis ->
                            val formatted = Instant.ofEpochMilli(millis)
                                .atZone(ZoneOffset.UTC)
                                .toLocalDate()
                                .format(DateTimeFormatter.ISO_LOCAL_DATE)
                            if (target == "start") customStartDate = formatted else customEndDate = formatted
                        }
                        customPickerTarget = null
                    }
                ) { Text("Apply", fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { customPickerTarget = null }) { Text("Cancel") }
            }
        ) {
            DatePicker(state = datePickerState)
        }
    }

    if (drillDownData != null) {
        AnalyticsDrillDownDialog(
            drillDownData = drillDownData,
            selectedCategory = selectedCategory,
            settings = settings,
            onDismiss = { drillDownOption = null }
        )
    }

    val customerMap = remember(customers) { customers.associateBy { it.id } }
    val receivableRows = remember(receivables) {
        receivables.map { rec ->
            val pending = max(0.0, rec.amount - rec.paid)
            ReceivableRowModel(
                rec = rec,
                titleText = rec.description.ifEmpty { rec.id },
                dateTotalText = "Date: ${BusinessLogic.formatDateDisplay(rec.sourceDate)} · Total: ${BusinessLogic.formatInr(rec.amount)}",
                paidPendingText = "Paid: ${BusinessLogic.formatInr(rec.paid)} | Pending: ${BusinessLogic.formatInr(pending)}",
                pending = pending
            )
        }
    }
    val auditCount = remember(loans, inspections, payments, receivables) {
        loans.size + inspections.size + payments.count { it.status != "reversed" } + receivables.sumOf { 1 + it.payments.size }
    }
    val auditRows by produceState<List<AuditTransactionRow>>(
        initialValue = emptyList(),
        auditExpanded,
        loans,
        inspections,
        payments,
        receivables,
        settings,
        customerMap,
        auditSearch
    ) {
        value = if (auditExpanded) {
            withContext(Dispatchers.Default) {
                buildAuditRows(loans, inspections, payments, receivables, settings, customerMap, auditSearch)
            }
        } else {
            emptyList()
        }
    }

    val listState = rememberLazyListState()

    LazyColumn(
        state = listState,
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Header & Actions
        item(key = "analytics_header", contentType = "header") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("PERFORMANCE & LEDGER", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Teal600, letterSpacing = 1.sp)
                Text("Analytics & Reports", fontSize = 21.sp, fontWeight = FontWeight.Bold, color = Navy800)
                Text(
                    "Total income & insights across Overall, AP1, AP2 & H.",
                    fontSize = 11.sp,
                    color = MutedText
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onOpenAddReceivable,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "Add adjustment", modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Income Adj.", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                    Button(
                        onClick = {
                            val json = onExportBackup()
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            clipboard.setPrimaryClip(ClipData.newPlainText("GoldDesk Backup", json))
                            scope.launch {
                                PosterGenerator.shareBackupFile(context, json, "GoldDesk_Backup_${todayStr}.json")
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Navy900),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("export_backup_button")
                    ) {
                        Icon(Icons.Default.Share, contentDescription = "Export backup", modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Export Backup", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // Compact Snapshot Strip
        item(key = "analytics_snapshot", contentType = "snapshot") {
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val wide = maxWidth >= 600.dp
                if (wide) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AnalyticsMetricTile("Month Income", BusinessLogic.formatInr(stats.monthTotal), settings.appraiser1Name, Emerald600, modifier = Modifier.weight(1f))
                        AnalyticsMetricTile("Year Income", BusinessLogic.formatInr(stats.yearTotal), "Avg ${BusinessLogic.formatInr(stats.avgMonthly)}/mo", Blue600, modifier = Modifier.weight(1f))
                        AnalyticsMetricTile("Total Customers", "${customers.size}", "Registered", Navy900, modifier = Modifier.weight(1f))
                        AnalyticsMetricTile("Total Gold Loans", "${loans.size}", "All statuses", Indigo600, modifier = Modifier.weight(1f))
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AnalyticsMetricTile("Month Income", BusinessLogic.formatInr(stats.monthTotal), settings.appraiser1Name, Emerald600, modifier = Modifier.weight(1f))
                            AnalyticsMetricTile("Year Income", BusinessLogic.formatInr(stats.yearTotal), "Avg ${BusinessLogic.formatInr(stats.avgMonthly)}/mo", Blue600, modifier = Modifier.weight(1f))
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AnalyticsMetricTile("Total Customers", "${customers.size}", null, Navy900, modifier = Modifier.weight(1f))
                            AnalyticsMetricTile("Total Gold Loans", "${loans.size}", null, Indigo600, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        // Main Analytics Workspace (Category + Date Mode + Primary Summary + Trend Chart)
        item(key = "analytics_main_workspace", contentType = "workspace") {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = AnalyticsCardShape,
                border = BorderStroke(1.dp, CardBorder),
                color = Color.White
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Financial Analytics · ${selectedCategory.title}", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Navy800)
                            Text(
                                when (selectedCategory) {
                                    BusinessLogic.AnalyticsCategory.OVERALL -> "Total Income (AP1 + AP2 + H)"
                                    BusinessLogic.AnalyticsCategory.APPRAISER_1 -> "AP1 · ${settings.appraiser1Name}"
                                    BusinessLogic.AnalyticsCategory.APPRAISER_2 -> "AP2 · ${settings.appraiser2Name}"
                                    BusinessLogic.AnalyticsCategory.HELPER -> "H · ${settings.helperName}"
                                },
                                fontSize = 10.sp,
                                color = Slate500
                            )
                        }
                        Surface(color = Teal50, shape = RoundedCornerShape(8.dp), border = BorderStroke(1.dp, Teal500.copy(alpha = 0.25f))) {
                            Text(
                                "${BusinessLogic.formatDateDisplay(effectiveFromOption.startDate)} – ${BusinessLogic.formatDateDisplay(effectiveToOption.endDate)}",
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                color = Teal600,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }

                    // 4 Category Tabs
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(
                            BusinessLogic.AnalyticsCategory.OVERALL to "Overall",
                            BusinessLogic.AnalyticsCategory.APPRAISER_1 to "AP1",
                            BusinessLogic.AnalyticsCategory.APPRAISER_2 to "AP2",
                            BusinessLogic.AnalyticsCategory.HELPER to "H"
                        ).forEach { (cat, label) ->
                            FilterChip(
                                selected = selectedCategory == cat,
                                onClick = { selectedCategory = cat },
                                label = { Text(label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold) },
                                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Navy900, selectedLabelColor = Color.White),
                                modifier = Modifier.testTag("analytics_category_${cat.key}")
                            )
                        }
                    }

                    // 4 Period Mode Tabs (Weekly / Monthly / Yearly / Custom Range)
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(
                            BusinessLogic.AnalyticsPeriodMode.WEEKLY to "Weekly",
                            BusinessLogic.AnalyticsPeriodMode.MONTHLY to "Monthly",
                            BusinessLogic.AnalyticsPeriodMode.YEARLY to "Yearly",
                            BusinessLogic.AnalyticsPeriodMode.CUSTOM to "Custom Range"
                        ).forEach { (mode, label) ->
                            FilterChip(
                                selected = periodMode == mode,
                                onClick = {
                                    periodMode = mode
                                    fromKey = null
                                    toKey = null
                                    showAllSeriesRows = false
                                },
                                label = { Text(label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold) },
                                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Teal600, selectedLabelColor = Color.White),
                                modifier = Modifier.testTag("analytics_mode_${mode.key}")
                            )
                        }
                    }

                    // Date / Period Range Controls
                    if (periodMode == BusinessLogic.AnalyticsPeriodMode.CUSTOM) {
                        CustomDateRangeSelector(
                            startDate = customStartDate,
                            endDate = customEndDate,
                            onPickStart = { customPickerTarget = "start" },
                            onPickEnd = { customPickerTarget = "end" },
                            onApplyPreset = { daysBack ->
                                customEndDate = todayStr
                                customStartDate = todayDate.minusDays(daysBack.toLong()).format(DateTimeFormatter.ISO_LOCAL_DATE)
                            },
                            onThisMonthPreset = {
                                customStartDate = monthStartStr
                                customEndDate = todayStr
                            }
                        )
                    } else {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PeriodRangeDropdown(
                                label = "From",
                                selectedOption = effectiveFromOption,
                                options = periodOptions,
                                onOptionSelected = { opt -> fromKey = opt.key },
                                modifier = Modifier.weight(1f).testTag("analytics_from_dropdown")
                            )
                            PeriodRangeDropdown(
                                label = "To",
                                selectedOption = effectiveToOption,
                                options = periodOptions,
                                onOptionSelected = { opt -> toKey = opt.key },
                                modifier = Modifier.weight(1f).testTag("analytics_to_dropdown")
                            )
                        }
                    }

                    if (!summary.isRangeValid) {
                        Surface(
                            color = Rose50,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, Rose500.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth().testTag("analytics_invalid_range_banner")
                        ) {
                            Text(
                                "Invalid period range: Start (${effectiveFromOption.label}) cannot be later than End (${effectiveToOption.label}).",
                                color = Rose600,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    } else {
                        AnalyticsTrendChart(
                            series = summary.series,
                            category = selectedCategory,
                            onPointClick = { drillDownOption = it }
                        )

                        // Period-wise clickable rows (capped gracefully on long custom ranges)
                        if (summary.series.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text("Period Breakdown (${summary.series.size})", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Navy800)
                                    Text("Tap row to inspect", fontSize = 10.sp, color = Slate500)
                                }
                                val visibleRows = if (showAllSeriesRows || summary.series.size <= 8) summary.series else summary.series.take(8)
                                visibleRows.forEach { pt ->
                                    Surface(
                                        onClick = {
                                            drillDownOption = BusinessLogic.CalendarPeriodOption(
                                                key = pt.key,
                                                startDate = pt.startDate,
                                                endDate = pt.endDate,
                                                label = pt.label,
                                                shortLabel = pt.shortLabel
                                            )
                                        },
                                        color = Slate50,
                                        shape = RoundedCornerShape(8.dp),
                                        border = BorderStroke(1.dp, CardBorder),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(pt.label, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Navy800)
                                                Text(
                                                    "Settled: ${BusinessLogic.formatInr(pt.settled)} · Pending: ${BusinessLogic.formatInr(pt.pending)}",
                                                    fontSize = 9.sp,
                                                    color = Slate500
                                                )
                                            }
                                            Text(BusinessLogic.formatInr(pt.earned), fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, color = Navy900)
                                        }
                                    }
                                }
                                if (summary.series.size > 8) {
                                    TextButton(onClick = { showAllSeriesRows = !showAllSeriesRows }, modifier = Modifier.align(Alignment.End)) {
                                        Text(
                                            if (showAllSeriesRows) "Show fewer periods" else "Show all ${summary.series.size} periods",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }

                        CollapsibleSectionBar(
                            title = "Detailed ${selectedCategory.title} History (${summary.history.size})",
                            subtitle = if (historyExpanded) "Tap to collapse records in range" else "Tap to inspect appraisals & settlements in range",
                            expanded = historyExpanded,
                            onToggle = { historyExpanded = !historyExpanded },
                            testTag = "analytics_category_history_toggle"
                        )

                        if (historyExpanded) {
                            if (summary.history.isEmpty()) {
                                Text("No records for this category in the selected period.", fontSize = 11.sp, color = Slate400)
                            } else {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    summary.history.take(60).forEach { item ->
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
                                                    Text("${BusinessLogic.formatDateDisplay(item.date)} · ${item.subtitle}", fontSize = 9.sp, color = Slate500)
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
                        }
                    }
                }
            }
        }

        // Separate Team Comparison & Financial Insights Section BELOW Main Summaries
        if (summary.isRangeValid) {
            item(key = "analytics_team_comparison", contentType = "team_comparison") {
                TeamComparisonSection(summary = summary, settings = settings)
            }
        }

        // PA / PF & Threshold Loan Counts
        item(key = "analytics_pa_pf_threshold", contentType = "breakdown") {
            val thresholdFormatted = BusinessLogic.formatInr(allTimeThresholdBreakdown.threshold)
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("analytics_pa_pf_card"),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, CardBorder),
                    color = Color.White
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Column {
                            Text("PA & PF Loan Counts", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Navy800)
                            Text("All-time and selected period breakdown", fontSize = 10.sp, color = MutedText)
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AnalyticsMetricTile(
                                label = "PA LOANS",
                                value = "${allTimeTypeBreakdown.pa.count}",
                                subtitle = "Period: ${periodTypeBreakdown.pa.count}",
                                accentColor = Teal600,
                                containerColor = Teal50.copy(alpha = 0.55f),
                                modifier = Modifier.weight(1f).testTag("analytics_pa_bucket")
                            )
                            AnalyticsMetricTile(
                                label = "PF LOANS",
                                value = "${allTimeTypeBreakdown.pf.count}",
                                subtitle = "Period: ${periodTypeBreakdown.pf.count}",
                                accentColor = Indigo600,
                                containerColor = Indigo50.copy(alpha = 0.65f),
                                modifier = Modifier.weight(1f).testTag("analytics_pf_bucket")
                            )
                        }
                        if (allTimeTypeBreakdown.untagged.count > 0) {
                            Text("Untagged legacy loans: ${allTimeTypeBreakdown.untagged.count}", fontSize = 10.sp, color = Slate500)
                        }
                    }
                }

                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("analytics_threshold_card"),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, CardBorder),
                    color = Color.White
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Column {
                            Text("Loan Threshold Counts", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Navy800)
                            Text("Configured threshold: $thresholdFormatted", fontSize = 10.sp, color = MutedText)
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AnalyticsMetricTile(
                                label = "ABOVE (> $thresholdFormatted)",
                                value = "${allTimeThresholdBreakdown.above.count}",
                                subtitle = "Period: ${periodThresholdBreakdown.above.count}",
                                accentColor = Gold700,
                                containerColor = Amber50,
                                modifier = Modifier.weight(1f).testTag("analytics_above_threshold_bucket")
                            )
                            AnalyticsMetricTile(
                                label = "BELOW (≤ $thresholdFormatted)",
                                value = "${allTimeThresholdBreakdown.below.count}",
                                subtitle = "Period: ${periodThresholdBreakdown.below.count}",
                                accentColor = Blue600,
                                containerColor = Blue50,
                                modifier = Modifier.weight(1f).testTag("analytics_below_threshold_bucket")
                            )
                        }
                    }
                }
            }
        }

        // Pending Receivables Summary & Items
        item(key = "analytics_pending_receipts", contentType = "pending_receipts") {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = AnalyticsTileCardShape,
                border = BorderStroke(1.dp, CardBorder),
                color = Color.White
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Pending Receipts & Adjustments", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Navy800)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Unpaid loan charges", fontSize = 11.sp, color = Slate600)
                        Text(BusinessLogic.formatInr(stats.pendLoans), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Navy800)
                    }
                    HorizontalDivider(color = Slate100)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Inspections pending", fontSize = 11.sp, color = Slate600)
                        Text(BusinessLogic.formatInr(stats.pendInsp), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Navy800)
                    }
                    HorizontalDivider(color = Slate100)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Income adjustments pending", fontSize = 11.sp, color = Slate600)
                        Text(BusinessLogic.formatInr(stats.pendRec), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Navy800)
                    }
                    HorizontalDivider(color = Slate100)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Total pending to receive", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Navy800)
                        Text(BusinessLogic.formatInr(stats.pendingToReceive), fontSize = 13.sp, fontWeight = FontWeight.Black, color = Rose600)
                    }
                }
            }
        }

        if (receivableRows.isNotEmpty()) {
            items(receivableRows, key = { it.rec.id }, contentType = { "receivable_card" }) { row ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color.White, ReceivableCardShape)
                        .border(1.dp, CardBorder, ReceivableCardShape)
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(row.titleText, fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Navy800)
                        Text(row.dateTotalText, fontSize = 10.sp, color = Slate500)
                        Text(
                            row.paidPendingText,
                            fontSize = 10.sp,
                            color = if (row.pending > 0) Rose600 else Emerald600,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    if (row.pending > 0) {
                        Button(
                            onClick = { onOpenRecordReceipt(row.rec) },
                            colors = ButtonDefaults.buttonColors(containerColor = Navy900),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier.heightIn(min = 36.dp)
                        ) {
                            Text("Receive", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        // Collapsible Financial Audit & Transactions Log
        item(key = "analytics_audit_toggle", contentType = "audit_toggle") {
            CollapsibleSectionBar(
                title = "Financial Audit & Transactions (${if (auditExpanded) auditRows.size else auditCount})",
                subtitle = if (auditExpanded) "Tap to collapse transaction ledger" else "Tap to expand & search all recorded transactions",
                expanded = auditExpanded,
                onToggle = { auditExpanded = !auditExpanded },
                testTag = "analytics_audit_toggle"
            )
        }

        if (auditExpanded) {
            item(key = "analytics_audit_search", contentType = "search") {
                SearchInput(
                    query = auditSearch,
                    onQueryChange = { auditSearch = it },
                    placeholder = "Filter audit log..."
                )
            }
            itemsIndexed(
                items = auditRows.take(80),
                key = { idx, row -> "${idx}_${row.date}_${row.type}_${row.ref}" },
                contentType = { _, _ -> "audit_row" }
            ) { _, row ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color.White, AuditRowShape)
                        .border(1.dp, CardBorder, AuditRowShape)
                        .padding(10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(row.headerText, fontWeight = FontWeight.Bold, fontSize = 12.sp, color = Navy800)
                        Text(row.subtitleText, fontSize = 10.sp, color = Slate500)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(row.formattedGross, fontWeight = FontWeight.Bold, fontSize = 12.sp, color = if (row.gross < 0) Rose600 else Navy900)
                        if (row.formattedA1 != null) Text(row.formattedA1, fontSize = 9.sp, color = Teal600)
                        if (row.st.isNotBlank()) Text(row.st, fontSize = 9.sp, color = Slate500)
                    }
                }
            }
        }

        item(key = "analytics_bottom_spacer", contentType = "spacer") { Spacer(modifier = Modifier.height(60.dp)) }
    }
}

private fun makeAuditRow(
    date: String,
    type: String,
    ref: String,
    who: String,
    gross: Double,
    a1: Double?,
    st: String
): AuditTransactionRow = AuditTransactionRow(
    date = date,
    type = type,
    ref = ref,
    who = who,
    gross = gross,
    a1 = a1,
    st = st,
    headerText = "$type · $ref",
    subtitleText = "${BusinessLogic.formatDateDisplay(date)}${if (who.isNotBlank()) " · $who" else ""}",
    formattedGross = BusinessLogic.formatInr(gross),
    formattedA1 = a1?.let { "A1: ${BusinessLogic.formatInr(it)}" }
)

private fun buildAuditRows(
    loans: List<Loan>,
    inspections: List<Inspection>,
    payments: List<Payment>,
    receivables: List<Receivable>,
    settings: Settings,
    customerMap: Map<String, Customer>,
    auditSearch: String
): List<AuditTransactionRow> {
    val list = mutableListOf<AuditTransactionRow>()
    loans.forEach { l ->
        val alloc = BusinessLogic.allocateFee(l.charge, settings)
        list.add(
            makeAuditRow(
                date = l.date,
                type = "Loan charge",
                ref = l.ledger,
                who = customerMap[l.cid]?.name ?: "Unknown Borrower",
                gross = alloc.charge,
                a1 = alloc.a1,
                st = BusinessLogic.getReceiptStatus(l.charge, l.received)
            )
        )
    }
    inspections.forEach { i ->
        list.add(
            makeAuditRow(
                date = i.date,
                type = "Inspection",
                ref = i.branch,
                who = "${i.packets} pkts",
                gross = i.charge,
                a1 = BusinessLogic.calculateInspectionNet(i, settings),
                st = BusinessLogic.getReceiptStatus(i.charge, i.received)
            )
        )
    }
    payments.filter { it.status != "reversed" }.forEach { p ->
        list.add(
            makeAuditRow(
                date = p.date,
                type = "Settlement payment",
                ref = if (p.acct == "a2") settings.appraiser2Name else settings.helperName,
                who = p.note,
                gross = p.amount,
                a1 = null,
                st = "Paid"
            )
        )
    }
    receivables.forEach { r ->
        val recAlloc = BusinessLogic.allocateFee(r.amount, settings)
        val pct = if (settings.split1 == settings.split1.toLong().toDouble()) settings.split1.toLong().toString() else settings.split1.toString()
        list.add(
            makeAuditRow(
                date = r.sourceDate,
                type = "Income adjustment",
                ref = r.description.ifBlank { r.id },
                who = "All appraisers ($pct% A1)",
                gross = -r.amount,
                a1 = -recAlloc.a1,
                st = if (r.paid >= r.amount) "Settled" else "Pending"
            )
        )
        r.payments.forEach { rp ->
            val pAlloc = BusinessLogic.allocateFee(rp.amount, settings)
            list.add(
                makeAuditRow(
                    date = rp.date,
                    type = "Adjustment received",
                    ref = r.description.ifBlank { r.id },
                    who = rp.reference,
                    gross = rp.amount,
                    a1 = pAlloc.a1,
                    st = "Paid"
                )
            )
        }
    }

    val sorted = list.sortedByDescending { it.date }
    val q = auditSearch.trim().lowercase()
    return if (q.isBlank()) sorted else sorted.filter {
        listOf(it.type, it.ref, it.who, it.st, it.date, BusinessLogic.formatDateDisplay(it.date))
            .any { field -> field.lowercase().contains(q) }
    }
}
