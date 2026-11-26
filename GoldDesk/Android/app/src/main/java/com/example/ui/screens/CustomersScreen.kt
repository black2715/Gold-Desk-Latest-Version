package com.example.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.model.Customer
import com.example.model.Loan
import com.example.model.LoanPhoto
import com.example.ui.components.SearchInput
import com.example.ui.components.decodeDataUrlBitmap
import com.example.ui.theme.*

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

    val filteredCustomers = remember(customers, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isBlank()) customers else {
            customers.filter { c ->
                listOf(
                    c.name,
                    c.mobile,
                    c.altMobile,
                    c.id,
                    c.address,
                    c.aadhaar,
                    c.otherId,
                    c.account,
                    c.bankCustomerId,
                    c.ifsc,
                    c.nominee,
                    c.nomineeRelation
                ).any { it.lowercase().contains(q) }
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
            Column(modifier = Modifier.weight(1f)) {
                Text("CUSTOMER DATABASE", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Teal600, letterSpacing = 1.sp)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Customers", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Navy800)
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Navy100
                    ) {
                        Text(
                            text = "${customers.size}",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = Navy900,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                }
                Text(
                    "One profile per borrower, with KYC attachments and all gold loans linked.",
                    fontSize = 11.sp,
                    color = MutedText
                )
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

        Spacer(modifier = Modifier.height(8.dp))

        SearchInput(
            query = searchQuery,
            onQueryChange = { searchQuery = it },
            placeholder = "Search customers..."
        )

        Spacer(modifier = Modifier.height(8.dp))

        if (filteredCustomers.isEmpty()) {
            Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Text(
                    text = if (searchQuery.isBlank()) "No customers registered yet." else "No matching customers found.",
                    color = Slate400,
                    fontSize = 13.sp
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(filteredCustomers, key = { it.id }) { customer ->
                    val customerLoanCount = remember(customer.id, loans) {
                        loans.count { it.cid == customer.id }
                    }
                    val portrait = remember(customer.photoId, customer.id, photos) {
                        photos.find { it.id == customer.photoId }
                            ?: photos.find { it.customerId == customer.id && it.type == "customer_photo" }
                    }
                    val kycCount = remember(customer.kycPhotoIds, customer.id, photos) {
                        photos.count {
                            it.id in customer.kycPhotoIds || (it.customerId == customer.id && it.type == "customer_kyc")
                        }
                    }
                    CustomerCard(
                        customer = customer,
                        loanCount = customerLoanCount,
                        portraitPhoto = portrait,
                        kycCount = kycCount,
                        onViewLoans = { onViewCustomerLoans(customer) },
                        onEdit = { onEditCustomer(customer) },
                        onDelete = { onDeleteCustomer(customer) }
                    )
                }
                item { Spacer(modifier = Modifier.height(16.dp)) }
            }
        }
    }
}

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
    val portraitBmp = remember(portraitPhoto?.dataUrl) {
        portraitPhoto?.let { decodeDataUrlBitmap(it.dataUrl) }
    }

    val resolvedBankCustId = customer.bankCustomerId.ifBlank { customer.ifsc }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, CardBorder, RoundedCornerShape(12.dp))
            .clickable { onViewLoans() },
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
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(Navy100),
                        contentAlignment = Alignment.Center
                    ) {
                        if (portraitBmp != null) {
                            Image(
                                bitmap = portraitBmp.asImageBitmap(),
                                contentDescription = "${customer.name} photo",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Text(
                                text = customer.name.take(1).uppercase(),
                                color = Navy800,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = customer.name,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = Navy800,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )
                        if (resolvedBankCustId.isNotBlank()) {
                            Text(
                                text = "CID: $resolvedBankCustId",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Slate400,
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(6.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (kycCount > 0) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = Emerald50
                        ) {
                            Text(
                                text = "$kycCount KYC",
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                color = Emerald600,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Blue50,
                        modifier = Modifier.clickable { onViewLoans() }
                    ) {
                        Text(
                            text = "$loanCount ${if (loanCount == 1) "Loan" else "Loans"}",
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            color = Blue600,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(3.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    val phoneSummary = listOfNotNull(
                        customer.mobile.takeIf { it.isNotBlank() },
                        customer.altMobile.takeIf { it.isNotBlank() }?.let { "Alt: $it" }
                    ).joinToString(" · ")
                    if (phoneSummary.isNotBlank()) {
                        Text(
                            text = phoneSummary,
                            fontSize = 11.sp,
                            color = Navy800,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )
                    }
                    val secondarySummary = listOfNotNull(
                        customer.nominee.takeIf { it.isNotBlank() }?.let { nom ->
                            val rel = customer.nomineeRelation.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""
                            "Nominee: $nom$rel"
                        },
                        customer.aadhaar.takeIf { it.isNotBlank() }?.let { "Aadhaar: $it" },
                        customer.address.takeIf { it.isNotBlank() }
                    ).joinToString(" · ")
                    if (secondarySummary.isNotBlank()) {
                        Text(
                            text = secondarySummary,
                            fontSize = 10.sp,
                            color = Slate500,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onEdit,
                        modifier = Modifier.minimumInteractiveComponentSize().testTag("edit_customer_${customer.id}")
                    ) {
                        Icon(Icons.Default.Edit, contentDescription = "Edit customer", tint = Slate500, modifier = Modifier.size(17.dp))
                    }
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier.minimumInteractiveComponentSize().testTag("delete_customer_${customer.id}")
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete customer", tint = Rose500, modifier = Modifier.size(17.dp))
                    }
                }
            }
        }
    }
}
