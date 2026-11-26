package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.BusinessLogic
import com.example.model.Customer
import com.example.model.Loan
import com.example.model.Settings
import com.example.ui.components.SearchInput
import com.example.ui.theme.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter

@Composable
fun RenewalsScreen(
    loans: List<Loan>,
    customers: List<Customer>,
    settings: Settings,
    onOpenRenewModal: (Loan) -> Unit,
    onOpenReminderModal: (Loan, Customer) -> Unit,
    onViewLoan: (Loan) -> Unit,
    modifier: Modifier = Modifier
) {
    var stateFilter by remember { mutableStateOf("All Active Loans") }
    var searchQuery by remember { mutableStateOf("") }

    val customerMap = remember(customers) { customers.associateBy { it.id } }
    val loanMap = remember(loans) { loans.associateBy { it.id } }
    val todayStr = remember { LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE) }

    val activeQueue = remember(loans, settings, todayStr) {
        BusinessLogic.getActiveRenewalQueue(loans, settings, todayStr)
    }
    val completedArchive = remember(loans) {
        BusinessLogic.getArchivedLoans(loans)
    }

    val dueTodayCount = remember(activeQueue, todayStr) {
        activeQueue.count { BusinessLogic.getLoanRenewalState(it, todayStr) == "Due Today" }
    }
    val upcomingCount = remember(activeQueue, todayStr) {
        activeQueue.count { BusinessLogic.getLoanRenewalState(it, todayStr) == "Upcoming" }
    }
    val overdueCount = remember(activeQueue, todayStr) {
        activeQueue.count { BusinessLogic.getLoanRenewalState(it, todayStr) == "Overdue" }
    }

    val filteredQueue = remember(activeQueue, stateFilter, searchQuery, customerMap, todayStr) {
        val q = searchQuery.trim().lowercase()
        activeQueue.filter { loan ->
            val st = BusinessLogic.getLoanRenewalState(loan, todayStr)
            val stateOk = when (stateFilter) {
                "Due Today" -> st == "Due Today"
                "Upcoming" -> st == "Upcoming"
                "Overdue" -> st == "Overdue"
                else -> true
            }
            val cust = customerMap[loan.cid]
            val qOk = if (q.isBlank()) true else {
                listOf(loan.ledger, cust?.name ?: "", cust?.mobile ?: "", loan.renewal)
                    .any { it.lowercase().contains(q) }
            }
            stateOk && qOk
        }
    }

    val filteredArchive = remember(completedArchive, searchQuery, customerMap) {
        val q = searchQuery.trim().lowercase()
        if (q.isBlank()) completedArchive else completedArchive.filter { loan ->
            val cust = customerMap[loan.cid]
            listOf(loan.ledger, cust?.name ?: "", cust?.mobile ?: "", loan.renewalStatus)
                .any { it.lowercase().contains(q) }
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("CUSTOMER RETENTION & ALERTS", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Teal600, letterSpacing = 1.sp)
                    Text("Gold Loan Renewals", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Navy800)
                    Text(
                        "Loans overdue and due within ${settings.reminderDays} days. Send WhatsApp borrower cards directly to customers.",
                        fontSize = 11.sp,
                        color = MutedText
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Blue50,
                    border = androidx.compose.foundation.BorderStroke(1.dp, Blue600.copy(alpha = 0.25f))
                ) {
                    Text(
                        text = "Reminder window: ${settings.reminderDays} days",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = Blue600,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
        }

        // 3 KPI Cards
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RenewalKpiCard("Due Today", "$dueTodayCount", Gold700, Amber50, Modifier.weight(1f))
                RenewalKpiCard("Upcoming (${settings.reminderDays}d)", "$upcomingCount", Blue600, Blue50, Modifier.weight(1f))
                RenewalKpiCard("Overdue", "$overdueCount", Rose600, Rose50, Modifier.weight(1f))
            }
        }

        item {
            SearchInput(
                query = searchQuery,
                onQueryChange = { searchQuery = it },
                placeholder = "Search ledger, customer, mobile, or date..."
            )
        }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(
                    "All Active Loans" to "All Active Loans (${activeQueue.size})",
                    "Due Today" to "Due Today ($dueTodayCount)",
                    "Upcoming" to "Upcoming ($upcomingCount)",
                    "Overdue" to "Overdue ($overdueCount)"
                ).forEach { (key, label) ->
                    FilterChip(
                        selected = stateFilter == key,
                        onClick = { stateFilter = key },
                        label = { Text(label, fontSize = 11.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = Navy900,
                            selectedLabelColor = Color.White
                        )
                    )
                }
            }
        }

        item {
            Text(
                "ACTIVE RENEWAL QUEUE (${filteredQueue.size})",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = MutedText,
                letterSpacing = 0.8.sp
            )
        }

        if (filteredQueue.isEmpty()) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = Color.White,
                    border = androidx.compose.foundation.BorderStroke(1.dp, CardBorder)
                ) {
                    Box(modifier = Modifier.padding(20.dp), contentAlignment = Alignment.Center) {
                        Text("No loans in active renewal queue for this filter.", color = Slate400, fontSize = 12.sp)
                    }
                }
            }
        } else {
            items(filteredQueue, key = { it.id }) { loan ->
                val customer = customerMap[loan.cid] ?: Customer(name = "Customer")
                val state = BusinessLogic.getLoanRenewalState(loan, todayStr)
                val badgeColor = when (state) {
                    "Overdue" -> Rose600
                    "Due Today" -> Gold700
                    else -> Blue600
                }
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .border(1.dp, CardBorder, RoundedCornerShape(14.dp))
                        .clickable { onViewLoan(loan) },
                    color = Color.White
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(Navy900)
                                        .padding(horizontal = 7.dp, vertical = 2.dp)
                                ) {
                                    Text(loan.ledger, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(customer.name, fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Navy800)
                            }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(badgeColor.copy(alpha = 0.14f))
                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Text(state, color = badgeColor, fontWeight = FontWeight.Bold, fontSize = 10.sp)
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column {
                                Text("Amount: ${BusinessLogic.formatInr(loan.amount)}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Navy900)
                                Text("Loan Date: ${BusinessLogic.formatDateDisplay(loan.date)}", fontSize = 10.sp, color = Slate500)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text("Renewal Date: ${BusinessLogic.formatDateDisplay(loan.renewal)}", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Maroon)
                                Text(
                                    text = "Customer WhatsApp: ${customer.mobile.ifBlank { "No mobile saved" }}",
                                    fontSize = 10.sp,
                                    color = if (customer.mobile.isNotBlank()) Slate600 else Slate400
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        HorizontalDivider(color = Slate100)
                        Spacer(modifier = Modifier.height(8.dp))

                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { onOpenRenewModal(loan) },
                                colors = ButtonDefaults.buttonColors(containerColor = Navy900),
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.weight(1f).height(32.dp)
                            ) {
                                Text("Renew / Close", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            }
                            Button(
                                onClick = { onOpenReminderModal(loan, customer) },
                                colors = ButtonDefaults.buttonColors(containerColor = Maroon),
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.weight(1f).height(32.dp).testTag("reminder_button_${loan.id}")
                            ) {
                                Text("💬 Reminder", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }

        // Renewed & Closed Loans Archive
        item {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                "RENEWED & CLOSED LOANS ARCHIVE (${filteredArchive.size})",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = MutedText,
                letterSpacing = 0.8.sp
            )
        }

        if (filteredArchive.isEmpty()) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = Color.White,
                    border = androidx.compose.foundation.BorderStroke(1.dp, CardBorder)
                ) {
                    Box(modifier = Modifier.padding(18.dp), contentAlignment = Alignment.Center) {
                        Text("No renewed or closed loans archived yet.", color = Slate400, fontSize = 11.sp)
                    }
                }
            }
        } else {
            items(filteredArchive, key = { "arch_${it.id}" }) { loan ->
                val customer = customerMap[loan.cid]
                val renewedToLoan = loanMap[loan.renewedTo]
                val renewedFromLoan = loanMap[loan.renewedFrom]
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .border(1.dp, CardBorder, RoundedCornerShape(12.dp)),
                    color = Slate50
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "${loan.ledger} · ${customer?.name ?: "Customer"} (${loan.renewalStatus})",
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                color = Navy800
                            )
                            Text(
                                "${BusinessLogic.formatInr(loan.amount)} · ${BusinessLogic.formatDateDisplay(loan.date)}",
                                fontSize = 10.sp,
                                color = Slate500
                            )
                            if (renewedToLoan != null) {
                                Text("Renewed as: ${renewedToLoan.ledger}", fontSize = 10.sp, color = Blue600, fontWeight = FontWeight.SemiBold)
                            }
                            if (renewedFromLoan != null) {
                                Text("Renewed from: ${renewedFromLoan.ledger}", fontSize = 10.sp, color = Teal600, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        TextButton(onClick = { onViewLoan(loan) }) {
                            Text("View", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Navy900)
                        }
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(60.dp)) }
    }
}

@Composable
private fun RenewalKpiCard(
    title: String,
    value: String,
    valueColor: Color,
    bgColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, CardBorder, RoundedCornerShape(12.dp)),
        color = bgColor
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Text(title, fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Slate600, maxLines = 1)
            Spacer(modifier = Modifier.height(4.dp))
            Text(value, fontSize = 18.sp, fontWeight = FontWeight.Black, color = valueColor)
        }
    }
}
