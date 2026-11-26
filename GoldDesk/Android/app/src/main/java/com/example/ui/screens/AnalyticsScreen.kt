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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.PosterGenerator
import com.example.model.*
import com.example.ui.components.SearchInput
import com.example.ui.theme.*
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.max

private data class AuditTransactionRow(
    val date: String,
    val type: String,
    val ref: String,
    val who: String,
    val gross: Double,
    val a1: Double?,
    val st: String
)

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

    var periodType by remember { mutableStateOf("month") } // week, month, year
    var selectedYear by remember { mutableIntStateOf(todayDate.year) }
    var selectedMonth by remember { mutableIntStateOf(todayDate.monthValue) }
    var chartSeries by remember { mutableStateOf("total") } // total, a1, a2, helper
    var auditSearch by remember { mutableStateOf("") }

    val availableYears = remember(loans, inspections, receivables, todayDate) {
        BusinessLogic.getAvailableAnalyticsYears(loans, inspections, receivables, todayDate.year)
    }
    LaunchedEffect(availableYears) {
        if (availableYears.isNotEmpty() && selectedYear !in availableYears) {
            selectedYear = availableYears.first()
        }
    }

    val stats = remember(loans, inspections, payments, receivables, settings, todayDate) {
        BusinessLogic.calculateDashboardStats(loans, inspections, payments, receivables, settings, todayDate)
    }
    val settlements = remember(loans, payments, settings) {
        BusinessLogic.calculateSettlements(loans, payments, settings)
    }

    val periodRange = remember(periodType, selectedYear, selectedMonth, availableYears) {
        when (periodType) {
            "week" -> {
                val m = selectedMonth.coerceIn(1, 12)
                val first = LocalDate.of(selectedYear, m, 1)
                val last = first.withDayOfMonth(first.lengthOfMonth())
                first.format(DateTimeFormatter.ISO_LOCAL_DATE) to last.format(DateTimeFormatter.ISO_LOCAL_DATE)
            }
            "month" -> "${selectedYear}-01-01" to "${selectedYear}-12-31"
            else -> {
                val minYr = availableYears.minOrNull() ?: todayDate.year
                val maxYr = availableYears.maxOrNull() ?: todayDate.year
                "${minYr}-01-01" to "${maxYr}-12-31"
            }
        }
    }
    val periodTotals = remember(loans, inspections, receivables, settings, periodRange) {
        BusinessLogic.calculateAnalyticsPeriodTotals(
            loans = loans,
            inspections = inspections,
            receivables = receivables,
            settings = settings,
            startDate = periodRange.first,
            endDate = periodRange.second
        )
    }
    val breakdownSeries = remember(loans, inspections, receivables, settings, periodType, selectedYear, selectedMonth, todayDate) {
        when (periodType) {
            "week" -> BusinessLogic.getAnalyticsMonthWeekSeries(loans, inspections, receivables, settings, selectedYear, selectedMonth)
            "month" -> BusinessLogic.getAnalyticsYearMonthSeries(loans, inspections, receivables, settings, selectedYear)
            else -> BusinessLogic.getAnalyticsYearlySeries(loans, inspections, receivables, settings, todayDate.year)
        }
    }
    val periodTypeBreakdown = remember(loans, periodRange) {
        BusinessLogic.calculateLoanTypeBreakdown(loans, periodRange.first, periodRange.second)
    }
    val allTimeTypeBreakdown = remember(loans) {
        BusinessLogic.calculateLoanTypeBreakdown(loans)
    }

    val customerMap = remember(customers) { customers.associateBy { it.id } }
    val auditRows = remember(loans, inspections, payments, receivables, settings, customerMap, auditSearch) {
        val list = mutableListOf<AuditTransactionRow>()
        loans.forEach { l ->
            val alloc = BusinessLogic.allocateFee(l.charge, settings)
            list.add(
                AuditTransactionRow(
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
                AuditTransactionRow(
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
                AuditTransactionRow(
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
            list.add(
                AuditTransactionRow(
                    date = r.sourceDate,
                    type = "Income adjustment",
                    ref = r.description.ifBlank { r.id },
                    who = "",
                    gross = -r.amount,
                    a1 = null,
                    st = if (r.paid >= r.amount) "Settled" else "Pending"
                )
            )
            r.payments.forEach { rp ->
                list.add(
                    AuditTransactionRow(
                        date = rp.date,
                        type = "Adjustment received",
                        ref = r.description.ifBlank { r.id },
                        who = rp.reference,
                        gross = rp.amount,
                        a1 = null,
                        st = "Paid"
                    )
                )
            }
        }

        val sorted = list.sortedByDescending { it.date }
        val q = auditSearch.trim().lowercase()
        if (q.isBlank()) sorted else sorted.filter {
            listOf(it.type, it.ref, it.who, it.st, it.date, BusinessLogic.formatDateDisplay(it.date))
                .any { field -> field.lowercase().contains(q) }
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("PERFORMANCE & LEDGER", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Teal600, letterSpacing = 1.sp)
                Text("Analytics & Reports", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Navy800)
                Text(
                    "Actual income by calendar period, pending receivables, and settlement figures.",
                    fontSize = 11.sp,
                    color = MutedText
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onOpenAddReceivable, shape = RoundedCornerShape(10.dp), modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.Add, contentDescription = "Add", modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Income Adjustment", fontSize = 11.sp, fontWeight = FontWeight.Bold)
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
                        modifier = Modifier.weight(1f).testTag("export_backup_button")
                    ) {
                        Icon(Icons.Default.Share, contentDescription = "Export", modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Export Backup", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // Top KPI Cards + Customer & Gold Loan Counts
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AnalyticsKpiCard("Total Customers", "${customers.size}", Navy900, Modifier.weight(1f))
                    AnalyticsKpiCard("Total Gold Loans", "${loans.size}", Indigo600, Modifier.weight(1f))
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AnalyticsKpiCard("Income this Week", BusinessLogic.formatInr(stats.weekTotal), Navy900, Modifier.weight(1f))
                    AnalyticsKpiCard("Income this Month", BusinessLogic.formatInr(stats.monthTotal), Emerald600, Modifier.weight(1f))
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AnalyticsKpiCard("Income this Year", BusinessLogic.formatInr(stats.yearTotal), Blue600, Modifier.weight(1f))
                    AnalyticsKpiCard("Average Monthly Income", BusinessLogic.formatInr(stats.avgMonthly), Teal600, Modifier.weight(1f))
                }
            }
        }

        // Period Analysis + Bar Chart
        item {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .border(1.dp, CardBorder, RoundedCornerShape(16.dp)),
                color = Color.White
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Period Analysis", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Navy800)
                        Surface(color = Slate50, shape = RoundedCornerShape(8.dp), border = BorderStroke(1.dp, CardBorder)) {
                            Text(
                                "${BusinessLogic.formatDateDisplay(periodRange.first)} – ${BusinessLogic.formatDateDisplay(periodRange.second)}",
                                fontSize = 10.sp,
                                color = Slate600,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }

                    Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            "week" to "Week",
                            "month" to "Month",
                            "year" to "Year"
                        ).forEach { (key, label) ->
                            FilterChip(
                                selected = periodType == key,
                                onClick = { periodType = key },
                                label = { Text(label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold) },
                                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Navy900, selectedLabelColor = Color.White),
                                modifier = Modifier.testTag("analytics_period_$key")
                            )
                        }
                    }

                    if (periodType == "week" || periodType == "month") {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Select Year", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MutedText)
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                availableYears.forEach { yr ->
                                    FilterChip(
                                        selected = selectedYear == yr,
                                        onClick = { selectedYear = yr },
                                        label = { Text(yr.toString(), fontSize = 10.sp) },
                                        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Navy800, selectedLabelColor = Color.White)
                                    )
                                }
                            }
                        }
                    }

                    if (periodType == "week") {
                        val monthLabels = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Select Month", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MutedText)
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                monthLabels.forEachIndexed { idx, mLabel ->
                                    val mVal = idx + 1
                                    FilterChip(
                                        selected = selectedMonth == mVal,
                                        onClick = { selectedMonth = mVal },
                                        label = { Text(mLabel, fontSize = 10.sp) },
                                        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Teal600, selectedLabelColor = Color.White)
                                    )
                                }
                            }
                        }
                    }

                    Surface(
                        color = Slate50,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, CardBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text("TOTAL INCOME (A1 + A2 + HELPER)", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = MutedText)
                                    Text(
                                        BusinessLogic.formatInr(periodTotals.total),
                                        fontSize = 18.sp,
                                        fontWeight = FontWeight.Black,
                                        color = Navy900
                                    )
                                }
                            }
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Surface(
                                    color = Color.White,
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(1.dp, CardBorder),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Column(modifier = Modifier.padding(8.dp)) {
                                        Text(settings.appraiser1Name, fontSize = 9.sp, fontWeight = FontWeight.Bold, color = MutedText, maxLines = 1)
                                        Text(BusinessLogic.formatInr(periodTotals.a1), fontSize = 12.sp, fontWeight = FontWeight.Black, color = Teal600)
                                    }
                                }
                                Surface(
                                    color = Color.White,
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(1.dp, CardBorder),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Column(modifier = Modifier.padding(8.dp)) {
                                        Text(settings.appraiser2Name, fontSize = 9.sp, fontWeight = FontWeight.Bold, color = MutedText, maxLines = 1)
                                        Text(BusinessLogic.formatInr(periodTotals.a2), fontSize = 12.sp, fontWeight = FontWeight.Black, color = Blue600)
                                    }
                                }
                                Surface(
                                    color = Color.White,
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(1.dp, CardBorder),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Column(modifier = Modifier.padding(8.dp)) {
                                        Text(settings.helperName, fontSize = 9.sp, fontWeight = FontWeight.Bold, color = MutedText, maxLines = 1)
                                        Text(BusinessLogic.formatInr(periodTotals.helper), fontSize = 12.sp, fontWeight = FontWeight.Black, color = Gold700)
                                    }
                                }
                            }
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Graph Series", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MutedText)
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(
                                "total" to "Total Combined",
                                "a1" to settings.appraiser1Name,
                                "a2" to settings.appraiser2Name,
                                "helper" to settings.helperName
                            ).forEach { (seriesKey, seriesLabel) ->
                                FilterChip(
                                    selected = chartSeries == seriesKey,
                                    onClick = { chartSeries = seriesKey },
                                    label = { Text(seriesLabel, fontSize = 10.sp) },
                                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Navy900, selectedLabelColor = Color.White),
                                    modifier = Modifier.testTag("analytics_series_$seriesKey")
                                )
                            }
                        }
                    }

                    val chartValues = breakdownSeries.map { pt ->
                        val valForSeries = when (chartSeries) {
                            "a1" -> pt.a1
                            "a2" -> pt.a2
                            "helper" -> pt.helper
                            else -> pt.total
                        }
                        pt.label to valForSeries
                    }
                    val maxVal = max(1.0, chartValues.maxOfOrNull { abs(it.second) } ?: 1.0)
                    val barColWidth = if (periodType == "week") 56.dp else 40.dp
                    val barGradient = when (chartSeries) {
                        "a1" -> listOf(Teal500, Teal600)
                        "a2" -> listOf(Blue600, Navy700)
                        "helper" -> listOf(Gold400, Gold600)
                        else -> listOf(Teal500, Navy900)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(130.dp)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Bottom
                    ) {
                        chartValues.forEach { (label, value) ->
                            val frac = (abs(value) / maxVal).toFloat().coerceIn(0.06f, 1f)
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Bottom,
                                modifier = Modifier.width(barColWidth)
                            ) {
                                if (value != 0.0) {
                                    Text(BusinessLogic.formatInrNumberOnly(value), fontSize = 8.sp, color = Navy800, maxLines = 1)
                                }
                                Box(
                                    modifier = Modifier
                                        .width(22.dp)
                                        .fillMaxHeight(frac)
                                        .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                                        .background(
                                            if (value > 0) Brush.verticalGradient(barGradient)
                                            else Brush.verticalGradient(listOf(Slate200, Slate200))
                                        )
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(label, fontSize = 9.sp, color = Slate600, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }

        // PA & PF Loan Type Breakdown
        item {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .border(1.dp, CardBorder, RoundedCornerShape(16.dp))
                    .testTag("analytics_pa_pf_card"),
                color = Color.White
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("PA & PF Breakdown", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Navy800)
                            Text("Loan volume & appraisal charges by PA / PF", fontSize = 10.sp, color = MutedText)
                        }
                    }

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Surface(
                            color = Teal50.copy(alpha = 0.55f),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, Teal500.copy(alpha = 0.35f)),
                            modifier = Modifier.weight(1f).testTag("analytics_pa_bucket")
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("PA", fontSize = 14.sp, fontWeight = FontWeight.Black, color = Teal600)
                                    Text("${allTimeTypeBreakdown.pa.count} total", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Teal600)
                                }
                                Text(
                                    "Period: ${periodTypeBreakdown.pa.count} · ${BusinessLogic.formatInr(periodTypeBreakdown.pa.loanAmount)}",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Navy800
                                )
                                Text(
                                    "Period Fee: ${BusinessLogic.formatInr(periodTypeBreakdown.pa.charges)}",
                                    fontSize = 10.sp,
                                    color = Slate600
                                )
                                HorizontalDivider(color = Teal500.copy(alpha = 0.2f))
                                Text(
                                    "All-Time Loan: ${BusinessLogic.formatInr(allTimeTypeBreakdown.pa.loanAmount)}",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Navy900
                                )
                                Text(
                                    "All-Time Fee: ${BusinessLogic.formatInr(allTimeTypeBreakdown.pa.charges)}",
                                    fontSize = 10.sp,
                                    color = Slate600
                                )
                            }
                        }

                        Surface(
                            color = Indigo50.copy(alpha = 0.65f),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, Indigo600.copy(alpha = 0.25f)),
                            modifier = Modifier.weight(1f).testTag("analytics_pf_bucket")
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("PF", fontSize = 14.sp, fontWeight = FontWeight.Black, color = Indigo600)
                                    Text("${allTimeTypeBreakdown.pf.count} total", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Indigo600)
                                }
                                Text(
                                    "Period: ${periodTypeBreakdown.pf.count} · ${BusinessLogic.formatInr(periodTypeBreakdown.pf.loanAmount)}",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Navy800
                                )
                                Text(
                                    "Period Fee: ${BusinessLogic.formatInr(periodTypeBreakdown.pf.charges)}",
                                    fontSize = 10.sp,
                                    color = Slate600
                                )
                                HorizontalDivider(color = Indigo600.copy(alpha = 0.18f))
                                Text(
                                    "All-Time Loan: ${BusinessLogic.formatInr(allTimeTypeBreakdown.pf.loanAmount)}",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Navy900
                                )
                                Text(
                                    "All-Time Fee: ${BusinessLogic.formatInr(allTimeTypeBreakdown.pf.charges)}",
                                    fontSize = 10.sp,
                                    color = Slate600
                                )
                            }
                        }
                    }

                    if (allTimeTypeBreakdown.untagged.count > 0) {
                        Text(
                            text = "Untagged legacy loans: ${allTimeTypeBreakdown.untagged.count} (${BusinessLogic.formatInr(allTimeTypeBreakdown.untagged.loanAmount)} · Fee ${BusinessLogic.formatInr(allTimeTypeBreakdown.untagged.charges)})",
                            fontSize = 10.sp,
                            color = Slate500
                        )
                    }
                }
            }
        }

        // Receivables (Pending Receipts) & Income Shares (Loan Pool) matching JS xO
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).border(1.dp, CardBorder, RoundedCornerShape(14.dp)),
                    color = Color.White
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Receivables (Pending Receipts)", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Navy800)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Loan charges pending", fontSize = 11.sp, color = Slate600)
                            Text(BusinessLogic.formatInr(stats.pendLoans), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Navy800)
                        }
                        HorizontalDivider(color = Slate100)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Inspection pending", fontSize = 11.sp, color = Slate600)
                            Text(BusinessLogic.formatInr(stats.pendInsp), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Navy800)
                        }
                        HorizontalDivider(color = Slate100)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Adjustments pending", fontSize = 11.sp, color = Slate600)
                            Text(BusinessLogic.formatInr(stats.pendRec), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Navy800)
                        }
                        HorizontalDivider(color = Slate100)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Total pending to receive", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Navy800)
                            Text(BusinessLogic.formatInr(stats.pendingToReceive), fontSize = 13.sp, fontWeight = FontWeight.Black, color = Rose600)
                        }
                    }
                }

                Surface(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).border(1.dp, CardBorder, RoundedCornerShape(14.dp)),
                    color = Color.White
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Income Shares (Loan Pool)", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Navy800)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Total loan charges (100% pool)", fontSize = 11.sp, color = Slate600)
                            Text(BusinessLogic.formatInr(stats.loanPool), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Navy800)
                        }
                        HorizontalDivider(color = Slate100)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("${settings.appraiser2Name} share (${formatAnalyticsPct(settings.split2)}%)", fontSize = 11.sp, color = Slate600)
                            Text(BusinessLogic.formatInr(settlements.a2.accrued), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Navy800)
                        }
                        HorizontalDivider(color = Slate100)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("${settings.helperName} allocation (${formatAnalyticsPct(settings.splitHelper)}%)", fontSize = 11.sp, color = Slate600)
                            Text(BusinessLogic.formatInr(stats.helperAllocation), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Navy800)
                        }
                        HorizontalDivider(color = Slate100)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Total Helper pending (unpaid balance)", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Gold700)
                            Text(BusinessLogic.formatInr(stats.helperPending), fontSize = 13.sp, fontWeight = FontWeight.Black, color = Gold700)
                        }
                    }
                }
            }
        }

        // Receivables List
        if (receivables.isNotEmpty()) {
            item {
                Text("PENDING ADJUSTMENTS & RECEIVABLES", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MutedText)
            }
            items(receivables, key = { it.id }) { rec ->
                val pending = max(0.0, rec.amount - rec.paid)
                Surface(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).border(1.dp, CardBorder, RoundedCornerShape(12.dp)),
                    color = Color.White
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(rec.description.ifEmpty { rec.id }, fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Navy800)
                            Text("Date: ${BusinessLogic.formatDateDisplay(rec.sourceDate)} · Total: ${BusinessLogic.formatInr(rec.amount)}", fontSize = 10.sp, color = Slate500)
                            Text("Paid: ${BusinessLogic.formatInr(rec.paid)} | Pending: ${BusinessLogic.formatInr(pending)}", fontSize = 10.sp, color = if (pending > 0) Rose600 else Emerald600, fontWeight = FontWeight.SemiBold)
                        }
                        if (pending > 0) {
                            Button(
                                onClick = { onOpenRecordReceipt(rec) },
                                colors = ButtonDefaults.buttonColors(containerColor = Navy900),
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.height(30.dp)
                            ) {
                                Text("Receive", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }

        // Financial Audit & Transactions History
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("FINANCIAL AUDIT & TRANSACTIONS HISTORY (${auditRows.size})", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MutedText)
                SearchInput(
                    query = auditSearch,
                    onQueryChange = { auditSearch = it },
                    placeholder = "Filter audit log..."
                )
            }
        }

        items(auditRows.take(80)) { row ->
            Surface(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).border(1.dp, CardBorder, RoundedCornerShape(10.dp)),
                color = Color.White
            ) {
                Row(
                    modifier = Modifier.padding(10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("${row.type} · ${row.ref}", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = Navy800)
                        Text(
                            "${BusinessLogic.formatDateDisplay(row.date)}${if (row.who.isNotBlank()) " · ${row.who}" else ""}",
                            fontSize = 10.sp,
                            color = Slate500
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(BusinessLogic.formatInr(row.gross), fontWeight = FontWeight.Bold, fontSize = 12.sp, color = if (row.gross < 0) Rose600 else Navy900)
                        if (row.a1 != null) {
                            Text("A1: ${BusinessLogic.formatInr(row.a1)}", fontSize = 9.sp, color = Teal600)
                        }
                        if (row.st.isNotBlank()) {
                            Text(row.st, fontSize = 9.sp, color = Slate500)
                        }
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(60.dp)) }
    }
}

@Composable
private fun AnalyticsKpiCard(title: String, value: String, color: Color, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.clip(RoundedCornerShape(12.dp)).border(1.dp, CardBorder, RoundedCornerShape(12.dp)),
        color = Color.White
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(title, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MutedText)
            Spacer(modifier = Modifier.height(4.dp))
            Text(value, fontSize = 16.sp, fontWeight = FontWeight.Black, color = color)
        }
    }
}

private fun formatAnalyticsPct(pct: Double): String {
    return if (pct == pct.toLong().toDouble()) pct.toLong().toString() else pct.toString()
}
