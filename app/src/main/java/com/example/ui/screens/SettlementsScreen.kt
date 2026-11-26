package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.BusinessLogic
import com.example.model.Loan
import com.example.model.Payment
import com.example.model.Receivable
import com.example.model.Settings
import com.example.ui.components.GoldDeskAlertDialog
import com.example.ui.theme.*

@Immutable
private data class PaymentRowModel(
    val payment: Payment,
    val isReversed: Boolean,
    val acctLabel: String,
    val dateNoteText: String,
    val formattedAmount: String,
    val logLabel: String
)

private val SettlementSectionShape = RoundedCornerShape(16.dp)
private val PaymentCardShape = RoundedCornerShape(12.dp)
private val PaymentBadgeShape = RoundedCornerShape(10.dp)

@Composable
fun SettlementsScreen(
    loans: List<Loan>,
    payments: List<Payment>,
    settings: Settings,
    onOpenPaymentModal: (account: String, presetAmount: Double) -> Unit,
    onCorrectPayment: (Payment) -> Unit,
    onOpenLogModal: (Payment) -> Unit,
    onReversePayment: (String) -> Unit,
    modifier: Modifier = Modifier,
    receivables: List<Receivable> = emptyList()
) {
    val summary = remember(loans, payments, settings, receivables) {
        BusinessLogic.calculateSettlements(loans, payments, settings, receivables)
    }

    var filterAccount by remember { mutableStateOf("") } // "", "a2", "hA1"
    var filterYear by remember { mutableStateOf("") }
    var filterMonth by remember { mutableStateOf("") }
    var filterWeekStart by remember { mutableStateOf("") }
    var filterDay by remember { mutableStateOf("") }
    var paymentToReverse by remember { mutableStateOf<Payment?>(null) }

    val accountPayments = remember(payments, filterAccount) {
        payments.filter { filterAccount.isBlank() || it.acct == filterAccount }
            .sortedWith(compareByDescending<Payment> { it.date }.thenByDescending { it.createdAt })
    }
    val years = remember(accountPayments) {
        accountPayments.mapNotNull { it.date.takeIf { d -> d.length >= 4 }?.substring(0, 4) }.distinct().sortedDescending()
    }
    val yearPayments = remember(accountPayments, filterYear) {
        accountPayments.filter { filterYear.isBlank() || it.date.startsWith(filterYear) }
    }
    val months = remember(yearPayments, filterYear) {
        if (filterYear.isBlank()) emptyList()
        else yearPayments.mapNotNull { it.date.takeIf { d -> d.length >= 7 }?.substring(5, 7) }.distinct().sorted()
    }
    val monthPayments = remember(yearPayments, filterMonth) {
        yearPayments.filter { filterMonth.isBlank() || (it.date.length >= 7 && it.date.substring(5, 7) == filterMonth) }
    }
    val weeks = remember(monthPayments, filterMonth) {
        if (filterMonth.isBlank()) emptyList()
        else monthPayments.map { BusinessLogic.getWeekRangeMonToSat(it.date).first }.distinct().sortedDescending()
    }
    val weekPayments = remember(monthPayments, filterWeekStart) {
        monthPayments.filter { filterWeekStart.isBlank() || BusinessLogic.getWeekRangeMonToSat(it.date).first == filterWeekStart }
    }
    val days = remember(weekPayments, filterWeekStart) {
        if (filterWeekStart.isBlank()) emptyList()
        else weekPayments.map { it.date }.distinct().sortedDescending()
    }
    val visiblePayments = remember(weekPayments, filterDay) {
        weekPayments.filter { filterDay.isBlank() || it.date == filterDay }
    }
    val paymentRowModels = remember(visiblePayments, settings.appraiser2Name, settings.helperName) {
        visiblePayments.map { p ->
            val isRev = p.status == "reversed"
            val acctLabel = if (p.acct == "a2") "${settings.appraiser2Name} (Appraiser 2)" else "${settings.helperName} (Helper)"
            val dateNoteText = "${BusinessLogic.formatDateDisplay(p.date)}${if (p.note.isNotBlank()) " · ${p.note}" else ""}"
            PaymentRowModel(
                payment = p,
                isReversed = isRev,
                acctLabel = acctLabel,
                dateNoteText = dateNoteText,
                formattedAmount = BusinessLogic.formatInr(p.amount),
                logLabel = "Log (${p.history.size})"
            )
        }
    }
    val filteredTotalPaid = remember(visiblePayments) {
        visiblePayments.filter { it.status != "reversed" }.sumOf { it.amount }
    }

    if (paymentToReverse != null) {
        val target = paymentToReverse!!
        GoldDeskAlertDialog(
            onDismissRequest = { paymentToReverse = null },
            title = { Text("Reverse Payment") },
            text = {
                Text(
                    "Reverse settlement payment of ${BusinessLogic.formatInr(target.amount)} recorded on ${BusinessLogic.formatDateDisplay(target.date)}? The amount will be added back to the pending balance. The record stays in history marked Reversed."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onReversePayment(target.id)
                        paymentToReverse = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Rose600)
                ) {
                    Text("Reverse")
                }
            },
            dismissButton = {
                TextButton(onClick = { paymentToReverse = null }) { Text("Cancel") }
            }
        )
    }

    val listState = rememberLazyListState()

    LazyColumn(
        state = listState,
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item(key = "settlements_header", contentType = "header") {
            Column {
                Text("RUNNING ACCOUNT & PAYOUTS", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Teal600, letterSpacing = 1.sp)
                Text("Settlement", fontSize = 22.sp, fontWeight = FontWeight.Black, color = Navy800)
                Text(
                    "Settlement payments and running accounts for appraisers and helper. Record partial or full payments directly below.",
                    fontSize = 11.sp,
                    color = MutedText
                )
            }
        }

        // Active Running Balances (2 Primary Accounts matching JS MD)
        item(key = "settlements_balances", contentType = "balances") {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = SettlementSectionShape,
                border = BorderStroke(1.dp, CardBorder),
                color = Color.White
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("Active Running Balances", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Navy800)
                            Text("Calculated automatically from gold loans registered.", fontSize = 10.sp, color = MutedText)
                        }
                        Surface(
                            color = Teal50,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, Teal500.copy(alpha = 0.3f))
                        ) {
                            Text(
                                "Real-time Balance",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = Teal600,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }

                    HorizontalDivider(color = CardBorder)

                    SettlementAccountRow(
                        title = "${settings.appraiser2Name} (Appraiser 2)",
                        subtitle = "Independent settlements",
                        subtitleColor = MutedText,
                        balance = summary.a2,
                        pendingColor = Rose600,
                        onRecordClick = { onOpenPaymentModal("a2", 0.0) },
                        onSettleFullClick = { onOpenPaymentModal("a2", summary.a2.pending) },
                        testTagPrefix = "a2"
                    )

                    HorizontalDivider(color = Slate100)

                    SettlementAccountRow(
                        title = "${settings.helperName} (Helper)",
                        subtitle = "Helper Settlement",
                        subtitleColor = Gold700,
                        balance = summary.helper,
                        pendingColor = Gold700,
                        onRecordClick = { onOpenPaymentModal("hA1", 0.0) },
                        onSettleFullClick = { onOpenPaymentModal("hA1", summary.helper.pending) },
                        testTagPrefix = "hA1"
                    )
                }
            }
        }

        // 5-Level Cascading Filters + Filtered Total Paid
        item(key = "settlements_filters", contentType = "filters") {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = SettlementSectionShape,
                border = BorderStroke(1.dp, CardBorder),
                color = Color.White
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("PAYMENT HISTORY & AUDIT", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Navy800)
                        Surface(color = Emerald50, shape = RoundedCornerShape(8.dp)) {
                            Text(
                                "Filtered Total Paid: ${BusinessLogic.formatInr(filteredTotalPaid)}",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = Emerald600,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }

                    // Level 1: Account
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("" to "All Accounts", "a2" to settings.appraiser2Name, "hA1" to settings.helperName).forEach { (key, lbl) ->
                            FilterChip(
                                selected = filterAccount == key,
                                onClick = {
                                    filterAccount = key; filterYear = ""; filterMonth = ""; filterWeekStart = ""; filterDay = ""
                                },
                                label = { Text(lbl, fontSize = 10.sp) }
                            )
                        }
                    }

                    // Level 2: Year
                    if (years.isNotEmpty()) {
                        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(
                                selected = filterYear == "",
                                onClick = { filterYear = ""; filterMonth = ""; filterWeekStart = ""; filterDay = "" },
                                label = { Text("All Years", fontSize = 10.sp) }
                            )
                            years.forEach { yr ->
                                FilterChip(
                                    selected = filterYear == yr,
                                    onClick = { filterYear = yr; filterMonth = ""; filterWeekStart = ""; filterDay = "" },
                                    label = { Text(yr, fontSize = 10.sp) }
                                )
                            }
                        }
                    }

                    // Level 3: Month
                    if (months.isNotEmpty()) {
                        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(
                                selected = filterMonth == "",
                                onClick = { filterMonth = ""; filterWeekStart = ""; filterDay = "" },
                                label = { Text("All Months", fontSize = 10.sp) }
                            )
                            months.forEach { mo ->
                                val monthLabel = mo.toIntOrNull()?.let { idx ->
                                    java.time.Month.of(idx.coerceIn(1, 12))
                                        .getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.ENGLISH)
                                } ?: "Month $mo"
                                FilterChip(
                                    selected = filterMonth == mo,
                                    onClick = { filterMonth = mo; filterWeekStart = ""; filterDay = "" },
                                    label = { Text(monthLabel, fontSize = 10.sp) }
                                )
                            }
                        }
                    }

                    // Level 4: Week
                    if (weeks.isNotEmpty()) {
                        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(
                                selected = filterWeekStart == "",
                                onClick = { filterWeekStart = ""; filterDay = "" },
                                label = { Text("All Weeks", fontSize = 10.sp) }
                            )
                            weeks.forEach { wk ->
                                val wkRange = BusinessLogic.getWeekRangeMonToSat(wk)
                                val wkLabel = "${BusinessLogic.formatDateDisplay(wkRange.first)} – ${BusinessLogic.formatDateDisplay(wkRange.second)}"
                                FilterChip(
                                    selected = filterWeekStart == wk,
                                    onClick = { filterWeekStart = wk; filterDay = "" },
                                    label = { Text(wkLabel, fontSize = 10.sp) }
                                )
                            }
                        }
                    }

                    // Level 5: Day
                    if (days.isNotEmpty()) {
                        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(
                                selected = filterDay == "",
                                onClick = { filterDay = "" },
                                label = { Text("All Days", fontSize = 10.sp) }
                            )
                            days.forEach { dy ->
                                FilterChip(
                                    selected = filterDay == dy,
                                    onClick = { filterDay = dy },
                                    label = { Text(BusinessLogic.formatDateDisplay(dy), fontSize = 10.sp) }
                                )
                            }
                        }
                    }
                }
            }
        }

        if (paymentRowModels.isEmpty()) {
            item(key = "settlements_empty", contentType = "empty") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color.White, PaymentCardShape)
                        .border(1.dp, CardBorder, PaymentCardShape)
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("No settlement payment transactions match this filter.", color = Slate400, fontSize = 12.sp)
                }
            }
        } else {
            items(paymentRowModels, key = { it.payment.id }, contentType = { "payment_card" }) { row ->
                val payment = row.payment
                val isReversed = row.isReversed
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(if (isReversed) Slate100 else Color.White, PaymentCardShape)
                        .border(1.dp, CardBorder, PaymentCardShape)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = row.acctLabel,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isReversed) Slate400 else Navy800
                                )
                                Box(
                                    modifier = Modifier
                                        .background(if (isReversed) Rose50 else Emerald50, PaymentBadgeShape)
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                ) {
                                    Text(
                                        text = if (isReversed) "Reversed" else "Recorded",
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isReversed) Rose600 else Emerald600
                                    )
                                }
                            }
                            Text(
                                text = row.dateNoteText,
                                fontSize = 10.sp,
                                color = Slate500
                            )
                        }
                        Text(
                            text = row.formattedAmount,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Black,
                            color = if (isReversed) Slate400 else Navy900
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            onClick = { onOpenLogModal(payment) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.height(28.dp)
                        ) {
                            Text(row.logLabel, fontSize = 10.sp, color = Indigo600, fontWeight = FontWeight.Bold)
                        }
                        if (!isReversed) {
                            TextButton(
                                onClick = { onCorrectPayment(payment) },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                modifier = Modifier.height(28.dp)
                            ) {
                                Text("Correct", fontSize = 10.sp, color = Navy800, fontWeight = FontWeight.Bold)
                            }
                            TextButton(
                                onClick = { paymentToReverse = payment },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                modifier = Modifier.height(28.dp)
                            ) {
                                Text("Reverse", fontSize = 10.sp, color = Rose600, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }

        item(key = "settlements_bottom_spacer", contentType = "spacer") { Spacer(modifier = Modifier.height(60.dp)) }
    }
}

@Composable
private fun SettlementAccountRow(
    title: String,
    subtitle: String,
    subtitleColor: Color,
    balance: BusinessLogic.AccountSettlement,
    pendingColor: Color,
    onRecordClick: () -> Unit,
    onSettleFullClick: () -> Unit,
    testTagPrefix: String
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(title, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Navy800)
                Text(subtitle, fontSize = 10.sp, color = subtitleColor, fontWeight = FontWeight.Medium)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(BusinessLogic.formatInr(balance.pending), fontSize = 16.sp, fontWeight = FontWeight.Black, color = pendingColor)
                if (balance.advance > 0) {
                    Text("Advance: ${BusinessLogic.formatInr(balance.advance)}", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = Teal600)
                }
            }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Accrued: ${BusinessLogic.formatInr(balance.accrued)}", fontSize = 11.sp, color = Slate600)
            Text("Paid so far: ${BusinessLogic.formatInr(balance.paid)}", fontSize = 11.sp, color = Emerald600, fontWeight = FontWeight.SemiBold)
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onRecordClick,
                colors = ButtonDefaults.buttonColors(containerColor = Navy900),
                shape = RoundedCornerShape(8.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                modifier = Modifier.weight(1f).height(34.dp).testTag("record_payment_$testTagPrefix")
            ) {
                Text("Record Payment", fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
            Button(
                onClick = onSettleFullClick,
                enabled = balance.pending > 0,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Emerald50,
                    contentColor = Emerald600,
                    disabledContainerColor = Slate100,
                    disabledContentColor = Slate400
                ),
                shape = RoundedCornerShape(8.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                modifier = Modifier.weight(1f).height(34.dp)
            ) {
                Text("Settle Full", fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}
