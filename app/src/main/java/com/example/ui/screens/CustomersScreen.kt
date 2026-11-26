package com.example.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.BusinessLogic
import com.example.model.Customer
import com.example.model.Loan
import com.example.model.LoanPhoto
import com.example.ui.components.SearchInput
import com.example.ui.components.rememberDecodedDataUrlBitmap
import com.example.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Immutable
private data class CustomerRowModel(
    val customer: Customer,
    val loanCount: Int,
    val portraitPhoto: LoanPhoto?,
    val kycCount: Int,
    val resolvedBankCustId: String,
    val phoneSummary: String,
    val idBankSummary: String,
    val secondarySummary: String,
    val initialChar: String,
    val loanBadgeText: String,
    val linksBadgeText: String,
    val kycBadgeText: String
)

private fun buildCustomerRowModel(
    customer: Customer,
    loanCount: Int,
    portraitPhoto: LoanPhoto?,
    kycCount: Int
): CustomerRowModel {
    val resolvedBankCustId = customer.bankCustomerId.ifBlank { customer.ifsc }
    val phoneSummary = buildString {
        if (customer.mobile.isNotBlank()) append("Mob: ").append(customer.mobile)
        if (customer.altMobile.isNotBlank()) {
            if (isNotEmpty()) append(" · ")
            append("Alt: ").append(customer.altMobile)
        }
    }
    val idBankSummary = buildString {
        if (customer.otherId.isNotBlank()) append("PAN: ").append(customer.otherId)
        if (customer.aadhaar.isNotBlank()) {
            if (isNotEmpty()) append(" · ")
            append("Aadhaar: ").append(customer.aadhaar)
        }
        if (customer.account.isNotBlank()) {
            if (isNotEmpty()) append(" · ")
            append("A/c: ").append(customer.account)
        }
    }
    val secondarySummary = buildString {
        if (customer.nominee.isNotBlank()) {
            append("Nominee: ").append(customer.nominee)
            if (customer.nomineeRelation.isNotBlank()) {
                append(" (").append(customer.nomineeRelation).append(')')
            }
        }
        if (customer.address.isNotBlank()) {
            if (isNotEmpty()) append(" · ")
            append(customer.address)
        }
    }
    return CustomerRowModel(
        customer = customer,
        loanCount = loanCount,
        portraitPhoto = portraitPhoto,
        kycCount = kycCount,
        resolvedBankCustId = resolvedBankCustId,
        phoneSummary = phoneSummary,
        idBankSummary = idBankSummary,
        secondarySummary = secondarySummary,
        initialChar = customer.name.take(1).uppercase(),
        loanBadgeText = "$loanCount ${if (loanCount == 1) "Loan" else "Loans"}",
        linksBadgeText = if (customer.links.isNotEmpty()) "${customer.links.size} Linked" else "",
        kycBadgeText = if (kycCount > 0) "$kycCount KYC" else ""
    )
}

@Composable
fun CustomersScreen(
    customers: List<Customer>,
    loans: List<Loan>,
    photos: List<LoanPhoto> = emptyList(),
    onOpenNewCustomer: () -> Unit,
    onEditCustomer: (Customer) -> Unit,
    onViewCustomerLoans: (Customer) -> Unit,
    onDeleteCustomer: (Customer) -> Unit,
    modifier: Modifier = Modifier
) {
    var searchQuery by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    val lastQuery = remember { mutableStateOf("") }

    val rowModels by produceState<List<CustomerRowModel>>(
        initialValue = emptyList(),
        customers,
        loans,
        photos,
        searchQuery
    ) {
        val prevQ = lastQuery.value
        if (searchQuery.isNotBlank() && searchQuery != prevQ) {
            delay(50)
        }
        lastQuery.value = searchQuery

        value = withContext(Dispatchers.Default) {
            val loanCountByCustomer = loans.groupingBy { it.cid }.eachCount()
            val photosById = photos.associateBy { it.id }
            val portraitByCustomerId = HashMap<String, LoanPhoto>()
            val kycIdsByCustomerId = HashMap<String, MutableList<String>>()
            for (p in photos) {
                if (p.customerId.isNotBlank()) {
                    if (p.type == "customer_photo") {
                        portraitByCustomerId[p.customerId] = p
                    } else if (p.type == "customer_kyc") {
                        kycIdsByCustomerId.getOrPut(p.customerId) { mutableListOf() }.add(p.id)
                    }
                }
            }

            val filtered = if (searchQuery.isBlank()) {
                customers
            } else {
                customers.filter { c -> BusinessLogic.matchesCustomerQuery(c, searchQuery) }
            }

            filtered.map { c ->
                val byCust = kycIdsByCustomerId[c.id].orEmpty()
                val kycCount = if (byCust.isEmpty()) {
                    c.kycPhotoIds.count { it in photosById }
                } else if (c.kycPhotoIds.isEmpty()) {
                    byCust.distinct().size
                } else {
                    (c.kycPhotoIds.filter { it in photosById } + byCust).distinct().size
                }
                buildCustomerRowModel(
                    customer = c,
                    loanCount = loanCountByCustomer[c.id] ?: 0,
                    portraitPhoto = photosById[c.photoId] ?: portraitByCustomerId[c.id],
                    kycCount = kycCount
                )
            }
        }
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
                Text("Customers", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Navy800)
                Box(
                    modifier = Modifier
                        .background(Navy100, CustomerBadgeShape)
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = "${customers.size}",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = Navy900
                    )
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            Button(
                onClick = onOpenNewCustomer,
                colors = ButtonDefaults.buttonColors(containerColor = Navy900),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.testTag("add_customer_button")
            ) {
                Icon(Icons.Default.Add, contentDescription = "Add", modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Add Customer", fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        SearchInput(
            query = searchQuery,
            onQueryChange = { searchQuery = it },
            placeholder = "Search name, mobile, PAN, Aadhaar, A/c, CID, address..."
        )

        Spacer(modifier = Modifier.height(8.dp))

        if (rowModels.isEmpty()) {
            Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Text(
                    text = if (searchQuery.isBlank()) "No customers registered yet." else "No matching customers found.",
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
                items(rowModels, key = { it.customer.id }, contentType = { "customer_card" }) { row ->
                    CustomerCardItem(
                        row = row,
                        onViewCustomerLoans = onViewCustomerLoans,
                        onEditCustomer = onEditCustomer,
                        onDeleteCustomer = onDeleteCustomer
                    )
                }
                item(key = "customers_bottom_spacer", contentType = "spacer") { Spacer(modifier = Modifier.height(16.dp)) }
            }
        }
    }
}

private val CustomerCardShape = RoundedCornerShape(12.dp)
private val CustomerBadgeShape = RoundedCornerShape(10.dp)

@Composable
fun CustomerCard(
    customer: Customer,
    loanCount: Int,
    portraitPhoto: LoanPhoto? = null,
    kycCount: Int = 0,
    onViewLoans: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val row = remember(customer, loanCount, portraitPhoto, kycCount) {
        buildCustomerRowModel(customer, loanCount, portraitPhoto, kycCount)
    }
    CustomerCardContent(
        row = row,
        onViewLoans = onViewLoans,
        onEdit = onEdit,
        onDelete = onDelete,
        modifier = modifier
    )
}

@Composable
private fun CustomerCardItem(
    row: CustomerRowModel,
    onViewCustomerLoans: (Customer) -> Unit,
    onEditCustomer: (Customer) -> Unit,
    onDeleteCustomer: (Customer) -> Unit,
    modifier: Modifier = Modifier
) {
    val onView = remember(row.customer, onViewCustomerLoans) { { onViewCustomerLoans(row.customer) } }
    val onEdit = remember(row.customer, onEditCustomer) { { onEditCustomer(row.customer) } }
    val onDelete = remember(row.customer, onDeleteCustomer) { { onDeleteCustomer(row.customer) } }
    CustomerCardContent(
        row = row,
        onViewLoans = onView,
        onEdit = onEdit,
        onDelete = onDelete,
        modifier = modifier
    )
}

@Composable
private fun CustomerCardContent(
    row: CustomerRowModel,
    onViewLoans: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val portraitBmp = rememberDecodedDataUrlBitmap(
        dataUrl = row.portraitPhoto?.dataUrl,
        maxDimensionPx = 160,
        cacheId = row.portraitPhoto?.id
    )
    val portraitImageBmp = remember(portraitBmp) { portraitBmp?.asImageBitmap() }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(Color.White, CustomerCardShape)
            .border(1.dp, CardBorder, CustomerCardShape)
            .clickable(onClick = onViewLoans)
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
                        .size(36.dp)
                        .background(Navy100, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    if (portraitImageBmp != null) {
                        Image(
                            bitmap = portraitImageBmp,
                            contentDescription = "${row.customer.name} photo",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize().clip(CircleShape)
                        )
                    } else {
                        Text(
                            text = row.initialChar,
                            color = Navy800,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                    }
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = row.customer.name,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        color = Navy800,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (row.resolvedBankCustId.isNotBlank()) {
                        Text(
                            text = "CID: ${row.resolvedBankCustId}",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Slate500,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(6.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (row.linksBadgeText.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .background(Teal50, CustomerBadgeShape)
                            .padding(horizontal = 7.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = row.linksBadgeText,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = Teal600
                        )
                    }
                }
                if (row.kycBadgeText.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .background(Emerald50, CustomerBadgeShape)
                            .padding(horizontal = 7.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = row.kycBadgeText,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = Emerald600
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .background(Blue50, CustomerBadgeShape)
                        .padding(horizontal = 7.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = row.loanBadgeText,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = Blue600
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                if (row.phoneSummary.isNotBlank()) {
                    Text(
                        text = row.phoneSummary,
                        fontSize = 13.sp,
                        color = Navy800,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                if (row.idBankSummary.isNotBlank()) {
                    Text(
                        text = row.idBankSummary,
                        fontSize = 12.sp,
                        color = Slate600,
                        fontWeight = FontWeight.Medium
                    )
                }
                if (row.secondarySummary.isNotBlank()) {
                    Text(
                        text = row.secondarySummary,
                        fontSize = 12.sp,
                        color = Slate600
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clickable(onClick = onEdit)
                        .testTag("edit_customer_${row.customer.id}"),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Edit, contentDescription = "Edit customer", tint = Slate500, modifier = Modifier.size(19.dp))
                }
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clickable(onClick = onDelete)
                        .testTag("delete_customer_${row.customer.id}"),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Delete, contentDescription = "Delete customer", tint = Rose500, modifier = Modifier.size(19.dp))
                }
            }
        }
    }
}
