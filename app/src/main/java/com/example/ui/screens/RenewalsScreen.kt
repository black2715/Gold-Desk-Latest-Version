package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import com.example.model.Customer
import com.example.model.Loan
import com.example.model.Settings
import com.example.ui.components.SearchInput
import com.example.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.format.DateTimeFormatter

@Immutable
private data class RenewalActiveRowModel(
    val loan: Loan,
    val customer: Customer,
    val state: String,
    val badgeColor: Color,
    val amountText: String,
    val loanDateText: String,
    val renewalDateText: String,
    val whatsappText: String,
    val hasMobile: Boolean
)

@Immutable
private data class RenewalArchiveRowModel(
    val loan: Loan,
    val titleText: String,
    val subtitleText: String,
    val renewedToLedger: String?,
    val renewedFromLedger: String?
)

@Immutable
private data class RenewalUiState(
    val activeTotalCount: Int = 0,
    val dueTodayCount: Int = 0,
    val upcomingCount: Int = 0,
    val overdueCount: Int = 0,
    val filteredQueue: List<RenewalActiveRowModel> = emptyList(),
    val filteredArchive: List<RenewalArchiveRowModel> = emptyList()
)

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

    val todayStr = remember { LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE) }
    val lastQuery = remember { mutableStateOf("") }

    val uiState by produceState(
        initialValue = RenewalUiState(),
        loans,
        customers,
        settings,
        stateFilter,
        searchQuery,
        todayStr
    ) {
        val prevQ = lastQuery.value
        if (searchQuery.isNotBlank() && searchQuery != prevQ) {
            delay(50)
        }
        lastQuery.value = searchQuery

        value = withContext(Dispatchers.Default) {
            val customerMap = customers.associateBy { it.id }
            val loanMap = loans.associateBy { it.id }
            val activeQueue = BusinessLogic.getActiveRenewalQueue(loans, settings, todayStr)
            val completedArchive = BusinessLogic.getArchivedLoans(loans)

            var dueTodayCount = 0
            var upcomingCount = 0
            var overdueCount = 0
            val activeModels = ArrayList<RenewalActiveRowModel>()

            for (loan in activeQueue) {
                val st = BusinessLogic.getLoanRenewalState(loan, todayStr)
                when (st) {
                    "Due Today" -> dueTodayCount++
                    "Upcoming" -> upcomingCount++
                    "Overdue" -> overdueCount++
                }
                val stateOk = when (stateFilter) {
                    "Due Today" -> st == "Due Today"
                    "Upcoming" -> st == "Upcoming"
                    "Overdue" -> st == "Overdue"
                    else -> true
                }
                if (!stateOk) continue
                val cust = customerMap[loan.cid]
                if (searchQuery.isNotBlank() && !BusinessLogic.matchesLoanQuery(loan, cust, searchQuery, todayStr)) {
                    continue
                }
                val resolvedCust = cust ?: Customer(name = "Customer")
                val badgeColor = when (st) {
                    "Overdue" -> Rose600
                    "Due Today" -> Gold700
                    else -> Blue600
                }
                activeModels.add(
                    RenewalActiveRowModel(
                        loan = loan,
                        customer = resolvedCust,
                        state = st,
                        badgeColor = badgeColor,
                        amountText = "Amount: ${BusinessLogic.formatInr(loan.amount)}",
                        loanDateText = "Loan Date: ${BusinessLogic.formatDateDisplay(loan.date)}",
                        renewalDateText = "Renewal Date: ${BusinessLogic.formatDateDisplay(loan.renewal)}",
                        whatsappText = "Customer WhatsApp: ${resolvedCust.mobile.ifBlank { "No mobile saved" }}",
                        hasMobile = resolvedCust.mobile.isNotBlank()
                    )
                )
            }

            val archiveModels = completedArchive.mapNotNull { loan ->
                val cust = customerMap[loan.cid]
                if (searchQuery.isNotBlank() && !BusinessLogic.matchesLoanQuery(loan, cust, searchQuery, todayStr)) {
                    return@mapNotNull null
                }
                RenewalArchiveRowModel(
                    loan = loan,
                    titleText = "${loan.ledger} · ${cust?.name ?: "Customer"} (${loan.renewalStatus})",
                    subtitleText = "${BusinessLogic.formatInr(loan.amount)} · ${BusinessLogic.formatDateDisplay(loan.date)}",
                    renewedToLedger = loanMap[loan.renewedTo]?.ledger,
                    renewedFromLedger = loanMap[loan.renewedFrom]?.ledger
                )
            }

            RenewalUiState(
                activeTotalCount = activeQueue.size,
                dueTodayCount = dueTodayCount,
                upcomingCount = upcomingCount,
                overdueCount = overdueCount,
                filteredQueue = activeModels,
                filteredArchive = archiveModels
            )
        }
    }

    val listState = rememberLazyListState()

    LazyColumn(
        state = listState,
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "renewals_header", contentType = "header") {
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
                    border = BorderStroke(1.dp, Blue600.copy(alpha = 0.25f))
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
        item(key = "renewals_kpi", contentType = "kpi") {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RenewalKpiCard("Due Today", "${uiState.dueTodayCount}", Gold700, Amber50, Modifier.weight(1f))
                RenewalKpiCard("Upcoming (${settings.reminderDays}d)", "${uiState.upcomingCount}", Blue600, Blue50, Modifier.weight(1f))
                RenewalKpiCard("Overdue", "${uiState.overdueCount}", Rose600, Rose50, Modifier.weight(1f))
            }
        }

        item(key = "renewals_search", contentType = "search") {
            SearchInput(
                query = searchQuery,
                onQueryChange = { searchQuery = it },
                placeholder = "Search ledger, customer, mobile, or date..."
            )
        }

        item(key = "renewals_chips", contentType = "chips") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(
                    "All Active Loans" to "All Active Loans (${uiState.activeTotalCount})",
                    "Due Today" to "Due Today (${uiState.dueTodayCount})",
                    "Upcoming" to "Upcoming (${uiState.upcomingCount})",
                    "Overdue" to "Overdue (${uiState.overdueCount})"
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

        item(key = "renewals_queue_title", contentType = "section_title") {
            Text(
                "ACTIVE RENEWAL QUEUE (${uiState.filteredQueue.size})",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = MutedText,
                letterSpacing = 0.8.sp
            )
        }

        if (uiState.filteredQueue.isEmpty()) {
            item(key = "renewals_empty_queue", contentType = "empty") {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = Color.White,
                    border = BorderStroke(1.dp, CardBorder)
                ) {
                    Box(modifier = Modifier.padding(20.dp), contentAlignment = Alignment.Center) {
                        Text("No loans in active renewal queue for this filter.", color = Slate400, fontSize = 12.sp)
                    }
                }
            }
        } else {
            items(uiState.filteredQueue, key = { it.loan.id }, contentType = { "renewal_active_card" }) { row ->
                RenewalActiveCard(
                    row = row,
                    onViewLoan = onViewLoan,
                    onOpenRenewModal = onOpenRenewModal,
                    onOpenReminderModal = onOpenReminderModal
                )
            }
        }

        // Renewed & Closed Loans Archive
        item(key = "renewals_archive_title", contentType = "section_title") {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                "RENEWED & CLOSED LOANS ARCHIVE (${uiState.filteredArchive.size})",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = MutedText,
                letterSpacing = 0.8.sp
            )
        }

        if (uiState.filteredArchive.isEmpty()) {
            item(key = "renewals_empty_archive", contentType = "empty") {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = Color.White,
                    border = BorderStroke(1.dp, CardBorder)
                ) {
                    Box(modifier = Modifier.padding(18.dp), contentAlignment = Alignment.Center) {
                        Text("No renewed or closed loans archived yet.", color = Slate400, fontSize = 11.sp)
                    }
                }
            }
        } else {
            items(uiState.filteredArchive, key = { "arch_${it.loan.id}" }, contentType = { "renewal_archive_card" }) { row ->
                RenewalArchiveCard(
                    row = row,
                    onViewLoan = onViewLoan
                )
            }
        }

        item(key = "renewals_bottom_spacer", contentType = "spacer") { Spacer(modifier = Modifier.height(60.dp)) }
    }
}

private val RenewalCardShape = RoundedCornerShape(14.dp)
private val RenewalArchiveCardShape = RoundedCornerShape(12.dp)
private val RenewalLedgerShape = RoundedCornerShape(6.dp)
private val RenewalStatusShape = RoundedCornerShape(10.dp)
private val RenewalButtonShape = RoundedCornerShape(8.dp)

@Composable
private fun RenewalActiveCard(
    row: RenewalActiveRowModel,
    onViewLoan: (Loan) -> Unit,
    onOpenRenewModal: (Loan) -> Unit,
    onOpenReminderModal: (Loan, Customer) -> Unit
) {
    val onView = remember(row.loan, onViewLoan) { { onViewLoan(row.loan) } }
    val onRenew = remember(row.loan, onOpenRenewModal) { { onOpenRenewModal(row.loan) } }
    val onRemind = remember(row.loan, row.customer, onOpenReminderModal) { { onOpenReminderModal(row.loan, row.customer) } }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color.White, RenewalCardShape)
            .border(1.dp, CardBorder, RenewalCardShape)
            .clickable(onClick = onView)
            .padding(14.dp)
    ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .background(Navy900, RenewalLedgerShape)
                            .padding(horizontal = 7.dp, vertical = 2.dp)
                    ) {
                        Text(row.loan.ledger, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(row.customer.name, fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Navy800)
                }
                Box(
                    modifier = Modifier
                        .background(row.badgeColor.copy(alpha = 0.14f), RenewalStatusShape)
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(row.state, color = row.badgeColor, fontWeight = FontWeight.Bold, fontSize = 10.sp)
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column {
                    Text(row.amountText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Navy900)
                    Text(row.loanDateText, fontSize = 10.sp, color = Slate500)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(row.renewalDateText, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Maroon)
                    Text(
                        text = row.whatsappText,
                        fontSize = 10.sp,
                        color = if (row.hasMobile) Slate600 else Slate400
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider(color = Slate100)
            Spacer(modifier = Modifier.height(8.dp))

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onRenew,
                    colors = ButtonDefaults.buttonColors(containerColor = Navy900),
                    shape = RenewalButtonShape,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier.weight(1f).height(32.dp)
                ) {
                    Text("Renew / Close", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
                Button(
                    onClick = onRemind,
                    colors = ButtonDefaults.buttonColors(containerColor = Maroon),
                    shape = RenewalButtonShape,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier.weight(1f).height(32.dp).testTag("reminder_button_${row.loan.id}")
                ) {
                    Text("💬 Reminder", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }

@Composable
private fun RenewalArchiveCard(
    row: RenewalArchiveRowModel,
    onViewLoan: (Loan) -> Unit
) {
    val onView = remember(row.loan, onViewLoan) { { onViewLoan(row.loan) } }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Slate50, RenewalArchiveCardShape)
            .border(1.dp, CardBorder, RenewalArchiveCardShape)
            .padding(12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                row.titleText,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp,
                color = Navy800
            )
            Text(
                row.subtitleText,
                fontSize = 10.sp,
                color = Slate500
            )
            if (row.renewedToLedger != null) {
                Text("Renewed as: ${row.renewedToLedger}", fontSize = 10.sp, color = Blue600, fontWeight = FontWeight.SemiBold)
            }
            if (row.renewedFromLedger != null) {
                Text("Renewed from: ${row.renewedFromLedger}", fontSize = 10.sp, color = Teal600, fontWeight = FontWeight.SemiBold)
            }
        }
        TextButton(onClick = onView) {
            Text("View", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Navy900)
        }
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
    Column(
        modifier = modifier
            .background(bgColor, RenewalArchiveCardShape)
            .border(1.dp, CardBorder, RenewalArchiveCardShape)
            .padding(10.dp)
    ) {
        Text(title, fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Slate600, maxLines = 1)
        Spacer(modifier = Modifier.height(4.dp))
        Text(value, fontSize = 18.sp, fontWeight = FontWeight.Black, color = valueColor)
    }
}
