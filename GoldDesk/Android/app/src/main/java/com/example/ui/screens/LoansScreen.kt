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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import java.time.LocalDate
import java.time.format.DateTimeFormatter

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
    var searchQuery by remember { mutableStateOf("") }
    var statusFilter by remember { mutableStateOf("All") }

    val customerMap = remember(customers) { customers.associateBy { it.id } }
    val todayStr = remember { LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE) }

    val filteredLoans = remember(loans, searchQuery, statusFilter, customerMap) {
        val q = searchQuery.trim().lowercase()
        loans.filter { loan ->
            val cust = customerMap[loan.cid]
            val matchesQuery = if (q.isBlank()) true else {
                listOf(
                    loan.ledger,
                    loan.loanAccountNumber,
                    loan.loanType,
                    loan.bankCustomerId,
                    loan.altMobile,
                    loan.nominee,
                    loan.nomineeRelation,
                    cust?.name ?: "",
                    cust?.mobile ?: "",
                    cust?.altMobile ?: "",
                    cust?.bankCustomerId ?: "",
                    cust?.ifsc ?: "",
                    cust?.nominee ?: "",
                    cust?.nomineeRelation ?: "",
                    loan.amount.toString(),
                    loan.date,
                    BusinessLogic.formatDateDisplay(loan.date),
                    loan.renewal,
                    BusinessLogic.formatDateDisplay(loan.renewal)
                ).any { it.lowercase().contains(q) }
            }
            val matchesStatus = when (statusFilter) {
                "Active" -> !BusinessLogic.isLoanArchived(loan)
                "Renewed" -> loan.renewalStatus.equals("Renewed", ignoreCase = true)
                "Closed" -> loan.renewalStatus.equals("Closed Loan", ignoreCase = true) ||
                    loan.renewalStatus.equals("Closed", ignoreCase = true)
                else -> true
            }
            matchesQuery && matchesStatus
        }.sortedByDescending { it.date }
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
            Column(modifier = Modifier.weight(1f)) {
                Text("LOAN REGISTER", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Teal600, letterSpacing = 1.sp)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Gold Loans", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Navy800)
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Navy100
                    ) {
                        Text(
                            text = "${loans.size}",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = Navy900,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                }
                Text(
                    "Registered gold loans and appraiser charges. Settlements are managed exclusively in the Settlement page.",
                    fontSize = 11.sp,
                    color = MutedText
                )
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
                Text("＋ New Gold Loan", fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        SearchInput(
            query = searchQuery,
            onQueryChange = { searchQuery = it },
            placeholder = "Search loans..."
        )

        Spacer(modifier = Modifier.height(6.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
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

        Spacer(modifier = Modifier.height(6.dp))

        if (filteredLoans.isEmpty()) {
            Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Text(
                    text = if (searchQuery.isBlank()) "No loan records found." else "No loans matching criteria.",
                    color = Slate400,
                    fontSize = 13.sp
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(filteredLoans, key = { it.id }) { loan ->
                    val customer = customerMap[loan.cid]
                    LoanCard(
                        loan = loan,
                        customer = customer,
                        settings = settings,
                        todayStr = todayStr,
                        onView = { onViewLoan(loan) },
                        onEdit = { onEditLoan(loan) },
                        onRenew = { onRenewLoan(loan) },
                        onDelete = { onDeleteLoan(loan) }
                    )
                }
                item { Spacer(modifier = Modifier.height(16.dp)) }
            }
        }
    }
}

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
    val computedStatus = BusinessLogic.getLoanRenewalState(loan, todayStr)
    val statusColor = when (computedStatus) {
        "Overdue" -> Rose600
        "Due Today" -> Gold700
        "Upcoming" -> Emerald600
        "Renewed" -> Blue600
        else -> Slate500
    }
    val photoCount = loan.imageIds.size
    val resolvedCustomerId = loan.bankCustomerId.ifBlank {
        customer?.bankCustomerId?.ifBlank { customer.ifsc }.orEmpty()
    }
    val resolvedNominee = loan.nominee.ifBlank { customer?.nominee.orEmpty() }
    val resolvedAltMobile = loan.altMobile.ifBlank { customer?.altMobile.orEmpty() }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, CardBorder, RoundedCornerShape(12.dp))
            .clickable { onView() },
        color = Color.White
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(Navy900)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(loan.ledger.ifEmpty { "Loan" }, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 10.sp)
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = customer?.name ?: if (loan.cid.isBlank()) "Former / Unlinked" else "Unknown Customer",
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        color = Navy800,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.width(4.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    val normType = BusinessLogic.normalizeLoanType(loan.loanType)
                    if (normType.isNotBlank()) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (normType == "PA") Teal50 else Indigo50)
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = normType,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = if (normType == "PA") Teal600 else Indigo600
                            )
                        }
                    }
                    if (photoCount > 0) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(Indigo50)
                                .padding(horizontal = 5.dp, vertical = 2.dp)
                        ) {
                            Text("📷 $photoCount", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Indigo600)
                        }
                    }
                    if (loan.isBankStaff) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(Amber100)
                                .padding(horizontal = 5.dp, vertical = 2.dp)
                        ) {
                            Text("Staff", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Gold700)
                        }
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(statusColor.copy(alpha = 0.15f))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(computedStatus, color = statusColor, fontWeight = FontWeight.Bold, fontSize = 9.sp)
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${BusinessLogic.formatInr(loan.amount)} · Fee ${BusinessLogic.formatInr(loan.charge)}",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = Navy900,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "${BusinessLogic.formatDateDisplay(loan.date)} → ${BusinessLogic.formatDateDisplay(loan.renewal)}",
                    fontSize = 10.sp,
                    color = Slate500,
                    maxLines = 1
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val metaParts = listOfNotNull(
                    resolvedCustomerId.takeIf { it.isNotBlank() }?.let { "CID: $it" },
                    resolvedAltMobile.takeIf { it.isNotBlank() }?.let { "Alt: $it" },
                    resolvedNominee.takeIf { it.isNotBlank() }?.let { "Nom: $it" },
                    loan.loanAccountNumber.takeIf { it.isNotBlank() }?.let { "A/c: $it" }
                )
                val bottomLeftText = if (metaParts.isNotEmpty()) {
                    metaParts.joinToString(" · ")
                } else {
                    "${settings.appraiser1Name}: ${BusinessLogic.formatInr(loan.alloc.a1)}"
                }
                Text(
                    text = bottomLeftText,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (metaParts.isNotEmpty()) Slate500 else Teal600,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (loan.renewalStatus.equals("Active", ignoreCase = true)) {
                        FilledTonalButton(
                            onClick = onRenew,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier.height(28.dp),
                            colors = ButtonDefaults.filledTonalButtonColors(containerColor = Blue50, contentColor = Blue600)
                        ) {
                            Text("Renew", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    IconButton(
                        onClick = onEdit,
                        modifier = Modifier.minimumInteractiveComponentSize().testTag("edit_loan_${loan.id}")
                    ) {
                        Icon(Icons.Default.Edit, contentDescription = "Edit loan", tint = Slate500, modifier = Modifier.size(17.dp))
                    }
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier.minimumInteractiveComponentSize().testTag("delete_loan_${loan.id}")
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete loan", tint = Rose500, modifier = Modifier.size(17.dp))
                    }
                }
            }
        }
    }
}
