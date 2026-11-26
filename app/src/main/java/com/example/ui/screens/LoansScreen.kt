package com.example.ui.screens

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
private data class LoanRowModel(
    val loan: Loan,
    val ledgerLabel: String,
    val borrowerName: String,
    val computedStatus: String,
    val statusColor: Color,
    val normType: String,
    val photoCount: Int,
    val amountFeeText: String,
    val dateRangeText: String,
    val borrowerDetailText: String,
    val metaText: String,
    val isActiveLoan: Boolean
)

private fun buildLoanRowModel(
    loan: Loan,
    customer: Customer?,
    todayStr: String
): LoanRowModel {
    val computedStatus = BusinessLogic.getLoanRenewalState(loan, todayStr)
    val statusColor = when (computedStatus) {
        "Overdue" -> Rose600
        "Due Today" -> Gold700
        "Upcoming" -> Emerald600
        "Renewed" -> Blue600
        else -> Slate500
    }
    val normType = BusinessLogic.normalizeLoanType(loan.loanType)
    val resolvedCustomerId = loan.bankCustomerId.ifBlank {
        customer?.bankCustomerId?.ifBlank { customer.ifsc }.orEmpty()
    }
    val resolvedNominee = loan.nominee.ifBlank { customer?.nominee.orEmpty() }
    val resolvedAltMobile = loan.altMobile.ifBlank { customer?.altMobile.orEmpty() }

    val borrowerDetailText = buildString {
        customer?.mobile?.takeIf { it.isNotBlank() }?.let { append("Mob: ").append(it) }
        if (resolvedAltMobile.isNotBlank()) {
            if (isNotEmpty()) append(" · ")
            append("Alt: ").append(resolvedAltMobile)
        }
        customer?.otherId?.takeIf { it.isNotBlank() }?.let {
            if (isNotEmpty()) append(" · ")
            append("PAN: ").append(it)
        }
        customer?.aadhaar?.takeIf { it.isNotBlank() }?.let {
            if (isNotEmpty()) append(" · ")
            append("Aadhaar: ").append(it)
        }
        customer?.account?.takeIf { it.isNotBlank() }?.let {
            if (isNotEmpty()) append(" · ")
            append("Bank A/c: ").append(it)
        }
        customer?.address?.takeIf { it.isNotBlank() }?.let {
            if (isNotEmpty()) append(" · ")
            append(it)
        }
    }

    val metaText = buildString {
        if (resolvedCustomerId.isNotBlank()) append("CID: ").append(resolvedCustomerId)
        if (loan.loanAccountNumber.isNotBlank()) {
            if (isNotEmpty()) append(" · ")
            append("Loan A/c: ").append(loan.loanAccountNumber)
        }
        if (resolvedNominee.isNotBlank()) {
            if (isNotEmpty()) append(" · ")
            append("Nom: ").append(resolvedNominee)
        }
        if (loan.notes.isNotBlank()) {
            if (isNotEmpty()) append(" · ")
            append("Note: ").append(loan.notes)
        }
    }

    return LoanRowModel(
        loan = loan,
        ledgerLabel = loan.ledger.ifEmpty { "Loan" },
        borrowerName = customer?.name ?: if (loan.cid.isBlank()) "Former / Unlinked" else "Unknown Customer",
        computedStatus = computedStatus,
        statusColor = statusColor,
        normType = normType,
        photoCount = loan.imageIds.size,
        amountFeeText = "${BusinessLogic.formatInr(loan.amount)} · Fee ${BusinessLogic.formatInr(loan.charge)}",
        dateRangeText = "${BusinessLogic.formatDateDisplay(loan.date)} → ${BusinessLogic.formatDateDisplay(loan.renewal)}",
        borrowerDetailText = borrowerDetailText,
        metaText = metaText,
        isActiveLoan = loan.renewalStatus.equals("Active", ignoreCase = true)
    )
}

private const val LOANS_UI_PREFS = "golddesk_ui_prefs"
private const val KEY_LOAN_SORT_OPTION = "gold_loan_sort_option"

@Composable
fun LoansScreen(
    loans: List<Loan>,
    customers: List<Customer>,
    settings: Settings,
    onOpenNewLoan: () -> Unit,
    onEditLoan: (Loan) -> Unit,
    onViewLoan: (Loan) -> Unit,
    onRenewLoan: (Loan) -> Unit,
    onDeleteLoan: (Loan) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val uiPrefs = remember(context) {
        context.getSharedPreferences(LOANS_UI_PREFS, Context.MODE_PRIVATE)
    }
    var searchQuery by remember { mutableStateOf("") }
    var statusFilter by remember { mutableStateOf("All") }
    var sortOption by remember {
        val savedName = uiPrefs.getString(KEY_LOAN_SORT_OPTION, null)
        val initial = BusinessLogic.LoanSortOption.entries.firstOrNull { it.name == savedName }
            ?: BusinessLogic.LoanSortOption.LEDGER_DESC
        mutableStateOf(initial)
    }
    var sortMenuExpanded by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    val todayStr = remember { LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE) }
    val lastQuery = remember { mutableStateOf("") }

    val rowModels by produceState<List<LoanRowModel>>(
        initialValue = emptyList(),
        loans,
        customers,
        searchQuery,
        statusFilter,
        sortOption,
        settings.feeThreshold,
        todayStr
    ) {
        val prevQ = lastQuery.value
        if (searchQuery.isNotBlank() && searchQuery != prevQ) {
            delay(50)
        }
        lastQuery.value = searchQuery

        value = withContext(Dispatchers.Default) {
            val custMap = customers.associateBy { it.id }
            val matched = loans.filter { loan ->
                val matchesStatus = when (statusFilter) {
                    "Active" -> !BusinessLogic.isLoanArchived(loan)
                    "Renewed" -> loan.renewalStatus.equals("Renewed", ignoreCase = true)
                    "Closed" -> loan.renewalStatus.equals("Closed Loan", ignoreCase = true) ||
                        loan.renewalStatus.equals("Closed", ignoreCase = true)
                    else -> true
                }
                if (!matchesStatus) return@filter false
                if (searchQuery.isBlank()) return@filter true
                BusinessLogic.matchesLoanQuery(loan, custMap[loan.cid], searchQuery, todayStr)
            }
            val sorted = BusinessLogic.sortGoldLoans(matched, sortOption, settings.feeThreshold)
            sorted.map { loan -> buildLoanRowModel(loan, custMap[loan.cid], todayStr) }
        }
    }

    val sortShortLabel = when (sortOption) {
        BusinessLogic.LoanSortOption.DATE_DESC -> "Date ↓"
        BusinessLogic.LoanSortOption.DATE_ASC -> "Date ↑"
        BusinessLogic.LoanSortOption.LEDGER_ASC -> "Ledger ↑"
        BusinessLogic.LoanSortOption.LEDGER_DESC -> "Ledger ↓"
        BusinessLogic.LoanSortOption.ABOVE_THRESHOLD -> "> Threshold"
        BusinessLogic.LoanSortOption.BELOW_THRESHOLD -> "≤ Threshold"
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Gold Loans", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Navy800)
                Box(
                    modifier = Modifier
                        .background(Navy100, LoanStatusShape)
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = "${loans.size}",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = Navy900
                    )
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            Button(
                onClick = onOpenNewLoan,
                colors = ButtonDefaults.buttonColors(containerColor = Navy900),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.testTag("add_loan_button")
            ) {
                Icon(Icons.Default.Add, contentDescription = "Add", modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("New Gold Loan", fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        SearchInput(
            query = searchQuery,
            onQueryChange = { searchQuery = it },
            placeholder = "Search ledger, name, mobile, PAN, Aadhaar, A/c, amount..."
        )

        Spacer(modifier = Modifier.height(6.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf("All", "Active", "Renewed", "Closed").forEach { status ->
                    FilterChip(
                        selected = statusFilter == status,
                        onClick = { statusFilter = status },
                        label = { Text(status, fontSize = 11.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = Navy900,
                            selectedLabelColor = Color.White
                        )
                    )
                }
            }

            Box {
                OutlinedButton(
                    onClick = { sortMenuExpanded = true },
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = Color.White,
                        contentColor = Navy800
                    ),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("loans_sort_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.SwapVert,
                        contentDescription = "Sort gold loans",
                        tint = Navy800,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = sortShortLabel,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }

                DropdownMenu(
                    expanded = sortMenuExpanded,
                    onDismissRequest = { sortMenuExpanded = false }
                ) {
                    BusinessLogic.LoanSortOption.entries.forEach { option ->
                        val selected = option == sortOption
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = option.label,
                                    fontSize = 12.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                    color = if (selected) Navy900 else Slate600
                                )
                            },
                            trailingIcon = {
                                if (selected) {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = "Selected",
                                        tint = Teal600,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            },
                            onClick = {
                                sortOption = option
                                uiPrefs.edit().putString(KEY_LOAN_SORT_OPTION, option.name).apply()
                                sortMenuExpanded = false
                            },
                            modifier = Modifier.testTag("loans_sort_option_${option.name.lowercase()}")
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        if (sortOption == BusinessLogic.LoanSortOption.ABOVE_THRESHOLD ||
            sortOption == BusinessLogic.LoanSortOption.BELOW_THRESHOLD
        ) {
            val thresholdFormatted = remember(settings.feeThreshold) { BusinessLogic.formatInr(settings.feeThreshold) }
            Surface(
                color = Blue50,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp)
                    .testTag("loans_threshold_banner")
            ) {
                Text(
                    text = if (sortOption == BusinessLogic.LoanSortOption.ABOVE_THRESHOLD) {
                        "Showing ${rowModels.size} loan(s) above $thresholdFormatted threshold"
                    } else {
                        "Showing ${rowModels.size} loan(s) at or below $thresholdFormatted threshold"
                    },
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Navy800,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }

        if (rowModels.isEmpty()) {
            Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Text(
                    text = if (searchQuery.isBlank()) "No loan records found." else "No loans matching criteria.",
                    color = Slate400,
                    fontSize = 13.sp
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(rowModels, key = { it.loan.id }, contentType = { "loan_card" }) { row ->
                    LoanCardItem(
                        row = row,
                        onViewLoan = onViewLoan,
                        onEditLoan = onEditLoan,
                        onRenewLoan = onRenewLoan,
                        onDeleteLoan = onDeleteLoan
                    )
                }
                item(key = "loans_bottom_spacer", contentType = "spacer") { Spacer(modifier = Modifier.height(16.dp)) }
            }
        }
    }
}

private val LoanCardShape = RoundedCornerShape(12.dp)
private val LoanLedgerShape = RoundedCornerShape(6.dp)
private val LoanBadgeShape = RoundedCornerShape(8.dp)
private val LoanStatusShape = RoundedCornerShape(10.dp)

@Composable
fun LoanCard(
    loan: Loan,
    customer: Customer?,
    settings: Settings,
    todayStr: String = LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE),
    onView: () -> Unit,
    onEdit: () -> Unit,
    onRenew: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val row = remember(loan, customer, todayStr) {
        buildLoanRowModel(loan, customer, todayStr)
    }
    LoanCardContent(
        row = row,
        onView = onView,
        onEdit = onEdit,
        onRenew = onRenew,
        onDelete = onDelete,
        modifier = modifier
    )
}

@Composable
private fun LoanCardItem(
    row: LoanRowModel,
    onViewLoan: (Loan) -> Unit,
    onEditLoan: (Loan) -> Unit,
    onRenewLoan: (Loan) -> Unit,
    onDeleteLoan: (Loan) -> Unit,
    modifier: Modifier = Modifier
) {
    val onView = remember(row.loan, onViewLoan) { { onViewLoan(row.loan) } }
    val onEdit = remember(row.loan, onEditLoan) { { onEditLoan(row.loan) } }
    val onRenew = remember(row.loan, onRenewLoan) { { onRenewLoan(row.loan) } }
    val onDelete = remember(row.loan, onDeleteLoan) { { onDeleteLoan(row.loan) } }
    LoanCardContent(
        row = row,
        onView = onView,
        onEdit = onEdit,
        onRenew = onRenew,
        onDelete = onDelete,
        modifier = modifier
    )
}

@Composable
private fun LoanCardContent(
    row: LoanRowModel,
    onView: () -> Unit,
    onEdit: () -> Unit,
    onRenew: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(Color.White, LoanCardShape)
            .border(1.dp, CardBorder, LoanCardShape)
            .clickable(onClick = onView)
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Box(
                    modifier = Modifier
                        .background(Navy900, LoanLedgerShape)
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text(row.ledgerLabel, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = row.borrowerName,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    color = Navy800,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.width(4.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (row.normType.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .background(if (row.normType == "PA") Teal50 else Indigo50, LoanBadgeShape)
                            .padding(horizontal = 7.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = row.normType,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = if (row.normType == "PA") Teal600 else Indigo600
                        )
                    }
                }
                if (row.photoCount > 0) {
                    Box(
                        modifier = Modifier
                            .background(Indigo50, LoanBadgeShape)
                            .padding(horizontal = 6.dp, vertical = 3.dp)
                    ) {
                        Text("📷 ${row.photoCount}", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Indigo600)
                    }
                }
                if (row.loan.isBankStaff) {
                    Box(
                        modifier = Modifier
                            .background(Amber100, LoanBadgeShape)
                            .padding(horizontal = 6.dp, vertical = 3.dp)
                    ) {
                        Text("Staff", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Gold700)
                    }
                }
                Box(
                    modifier = Modifier
                        .background(row.statusColor.copy(alpha = 0.15f), LoanStatusShape)
                        .padding(horizontal = 7.dp, vertical = 3.dp)
                ) {
                    Text(row.computedStatus, color = row.statusColor, fontWeight = FontWeight.Bold, fontSize = 10.sp)
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = row.amountFeeText,
                fontSize = 14.sp,
                fontWeight = FontWeight.ExtraBold,
                color = Navy900,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = row.dateRangeText,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = Slate600,
                maxLines = 1
            )
        }

        if (row.borrowerDetailText.isNotEmpty()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = row.borrowerDetailText,
                fontSize = 12.sp,
                color = Slate600
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (row.metaText.isNotEmpty()) {
                Text(
                    text = row.metaText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = Slate600,
                    modifier = Modifier.weight(1f)
                )
            } else {
                Spacer(modifier = Modifier.weight(1f))
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                if (row.isActiveLoan) {
                    Box(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .background(Blue50, LoanBadgeShape)
                            .clickable(onClick = onRenew)
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("Renew", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Blue600)
                    }
                }
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clickable(onClick = onEdit)
                        .testTag("edit_loan_${row.loan.id}"),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Edit, contentDescription = "Edit loan", tint = Slate500, modifier = Modifier.size(19.dp))
                }
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clickable(onClick = onDelete)
                        .testTag("delete_loan_${row.loan.id}"),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Delete, contentDescription = "Delete loan", tint = Rose500, modifier = Modifier.size(19.dp))
                }
            }
        }
    }
}
