package com.example.ui.dialogs

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.PosterGenerator
import com.example.model.*
import com.example.security.InputValidator
import com.example.ui.components.GoldDeskAlertDialog
import com.example.ui.components.GoldDeskDatePickerDialog
import com.example.ui.theme.*
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun InspectionDialog(
    inspection: Inspection?,
    settings: Settings,
    onDismiss: () -> Unit,
    onSave: (Inspection) -> Unit
) {
    var dateStr by remember { mutableStateOf(inspection?.date ?: LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE)) }
    var branch by remember { mutableStateOf(inspection?.branch ?: settings.branchName) }
    var packetsStr by remember { mutableStateOf(inspection?.packets?.toString() ?: "1") }
    var rateStr by remember { mutableStateOf(BusinessLogic.formatEditableAmount(inspection?.rate ?: settings.packetRate)) }
    var isReceivableMode by remember { mutableStateOf(inspection != null && inspection.received <= 0.0 && inspection.charge > 0.0) }
    var manualReceivedEdited by remember { mutableStateOf(inspection != null && inspection.received > 0.0 && inspection.received < inspection.charge) }
    var receivedStr by remember {
        mutableStateOf(
            when {
                inspection != null -> BusinessLogic.formatEditableAmount(inspection.received)
                else -> BusinessLogic.formatEditableAmount(1 * settings.packetRate)
            }
        )
    }
    var errorMsg by remember { mutableStateOf("") }

    val packets = packetsStr.toIntOrNull() ?: 1
    val rate = rateStr.toDoubleOrNull() ?: settings.packetRate
    val charge = packets * rate
    LaunchedEffect(charge, isReceivableMode, manualReceivedEdited) {
        if (!manualReceivedEdited) {
            receivedStr = if (isReceivableMode) "0" else if (charge > 0) BusinessLogic.formatEditableAmount(charge) else ""
        }
    }
    val received = receivedStr.toDoubleOrNull() ?: if (isReceivableMode) 0.0 else charge
    val tempInsp = Inspection(packets = packets, rate = rate, charge = charge, received = received)
    val bankShare = BusinessLogic.calculateBankShare(tempInsp, settings)
    val net = BusinessLogic.calculateInspectionNet(tempInsp, settings)
    val pendingDue = BusinessLogic.getPendingDue(charge, received)

    GoldDeskAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(
                    text = if (inspection == null) "Record Branch Inspection" else "Edit Inspection",
                    fontWeight = FontWeight.Bold,
                    color = Navy800
                )
                Text(
                    text = "Charge is calculated from packet rate setting.",
                    fontSize = 11.sp,
                    color = MutedText
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (errorMsg.isNotBlank()) {
                    Surface(color = Rose50, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Text(errorMsg, color = Rose600, fontSize = 11.sp, modifier = Modifier.padding(8.dp))
                    }
                }
                OutlinedTextField(
                    value = dateStr,
                    onValueChange = { dateStr = it },
                    label = { Text("Inspection Date") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp)
                )

                OutlinedTextField(
                    value = branch,
                    onValueChange = { branch = it },
                    label = { Text("Branch Name *") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp)
                )

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = packetsStr,
                        onValueChange = { packetsStr = it },
                        label = { Text("Gold Packets *") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, autoCorrectEnabled = false),
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(8.dp)
                    )
                    OutlinedTextField(
                        value = rateStr,
                        onValueChange = { rateStr = it },
                        label = { Text("Rate per Packet (₹)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, autoCorrectEnabled = false),
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(8.dp)
                    )
                }

                Text("Payment Status", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Navy800)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !isReceivableMode && pendingDue <= 0.0 && charge > 0.0,
                        onClick = {
                            isReceivableMode = false
                            manualReceivedEdited = false
                            receivedStr = if (charge > 0) BusinessLogic.formatEditableAmount(charge) else "0"
                        },
                        label = { Text("Received", fontSize = 11.sp, fontWeight = FontWeight.SemiBold) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = Emerald600,
                            selectedLabelColor = Color.White
                        ),
                        modifier = Modifier.weight(1f).testTag("inspection_mode_received")
                    )
                    FilterChip(
                        selected = isReceivableMode || received <= 0.0,
                        onClick = {
                            isReceivableMode = true
                            manualReceivedEdited = false
                            receivedStr = "0"
                        },
                        label = { Text("Receivable (Delayed)", fontSize = 11.sp, fontWeight = FontWeight.SemiBold) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = Rose600,
                            selectedLabelColor = Color.White
                        ),
                        modifier = Modifier.weight(1f).testTag("inspection_mode_receivable")
                    )
                }

                OutlinedTextField(
                    value = receivedStr,
                    onValueChange = { input ->
                        receivedStr = input
                        manualReceivedEdited = true
                        isReceivableMode = (input.trim().toDoubleOrNull() ?: 0.0) <= 0.0
                    },
                    label = { Text("Received (₹)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp)
                )

                Surface(shape = RoundedCornerShape(8.dp), color = Teal50, modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Total Charge: ${BusinessLogic.formatInr(charge)}", fontWeight = FontWeight.Bold, fontSize = 11.sp, color = Navy800)
                            Text("Bank Share: ${BusinessLogic.formatInr(bankShare)}", fontSize = 11.sp, color = Slate600)
                        }
                        Text("Net Appraiser Income: ${BusinessLogic.formatInr(net)}", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = Teal600)
                        Text(
                            text = when {
                                pendingDue <= 0.0 && charge > 0.0 -> "Status: Received"
                                received > 0.0 -> "Status: Partial (Receivable ${BusinessLogic.formatInr(pendingDue)})"
                                else -> "Status: Receivable (Pending ${BusinessLogic.formatInr(charge)})"
                            },
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 11.sp,
                            color = if (pendingDue > 0.0) Rose600 else Emerald600
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val cleanBranch = InputValidator.sanitizeText(branch, maxLength = 120)
                    val cleanDate = InputValidator.sanitizeText(dateStr, maxLength = 20)
                    val parsedPackets = packetsStr.trim().toIntOrNull()
                    val parsedRate = rateStr.trim().toDoubleOrNull() ?: settings.packetRate
                    val parsedReceived = if (receivedStr.isBlank()) {
                        (parsedPackets ?: 0) * parsedRate
                    } else {
                        receivedStr.trim().toDoubleOrNull()
                    }
                    when {
                        !InputValidator.isValidIsoDate(cleanDate) -> {
                            errorMsg = "Inspection Date must use YYYY-MM-DD format."
                            return@Button
                        }
                        cleanBranch.isBlank() -> {
                            errorMsg = "Branch Name is required."
                            return@Button
                        }
                        parsedPackets == null || parsedPackets !in 1..100_000 -> {
                            errorMsg = "Gold Packets must be a whole number of at least 1."
                            return@Button
                        }
                        !InputValidator.validateNonNegativeAmount(parsedRate) -> {
                            errorMsg = "Rate per Packet must be 0 or higher."
                            return@Button
                        }
                        !InputValidator.validateNonNegativeAmount(parsedReceived) -> {
                            errorMsg = "Received amount must be 0 or higher."
                            return@Button
                        }
                    }
                    val validPackets = parsedPackets!!
                    val validReceived = parsedReceived!!
                    val item = (inspection ?: Inspection()).copy(
                        branch = cleanBranch,
                        packets = validPackets,
                        rate = parsedRate,
                        charge = validPackets * parsedRate,
                        received = validReceived,
                        date = cleanDate
                    )
                    onSave(item)
                },
                colors = ButtonDefaults.buttonColors(containerColor = Navy900),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text("Save Inspection")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun RecordPaymentDialog(
    existingPayment: Payment? = null,
    presetAccount: String,
    presetAmount: Double,
    pendingLimit: Double,
    accruedAmount: Double = 0.0,
    paidAmount: Double = 0.0,
    settings: Settings,
    onDismiss: () -> Unit,
    onConfirmPayment: (payment: Payment) -> Unit
) {
    var account by remember { mutableStateOf(existingPayment?.acct ?: presetAccount) }
    var amountStr by remember {
        mutableStateOf(
            when {
                existingPayment != null -> BusinessLogic.formatEditableAmount(existingPayment.amount)
                presetAmount > 0 -> BusinessLogic.formatEditableAmount(presetAmount)
                else -> ""
            }
        )
    }
    var dateStr by remember {
        mutableStateOf(existingPayment?.date ?: LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE))
    }
    var note by remember { mutableStateOf(existingPayment?.note ?: "") }
    var allowOverpay by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf("") }

    GoldDeskAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(if (existingPayment == null) "Record Settlement Payment" else "Correct Settlement Payment")
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (errorMsg.isNotBlank()) {
                    Surface(color = Rose50, shape = RoundedCornerShape(8.dp)) {
                        Text(errorMsg, color = Rose600, fontSize = 11.sp, modifier = Modifier.padding(8.dp))
                    }
                }

                // 3-Column Account Balance Summary Bar (matching JS KO)
                Surface(
                    color = Slate50,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, CardBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Accrued", fontSize = 9.sp, color = MutedText)
                            Text(BusinessLogic.formatInr(accruedAmount), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Navy800)
                        }
                        Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("Paid", fontSize = 9.sp, color = MutedText)
                            Text(BusinessLogic.formatInr(paidAmount), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Emerald600)
                        }
                        Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                            Text("Pending", fontSize = 9.sp, color = MutedText)
                            Text(BusinessLogic.formatInr(pendingLimit), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Rose600)
                        }
                    }
                }

                Text("Settlement Account", fontSize = 11.sp, color = MutedText)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        "a2" to "${settings.appraiser2Name} (Appraiser 2)",
                        "hA1" to "${settings.helperName} (Helper)"
                    ).forEach { (acctKey, acctLabel) ->
                        FilterChip(
                            selected = account == acctKey,
                            onClick = { if (existingPayment == null) account = acctKey },
                            label = { Text(acctLabel, fontSize = 10.sp) },
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Navy900, selectedLabelColor = Color.White)
                        )
                    }
                }

                OutlinedTextField(
                    value = amountStr,
                    onValueChange = { amountStr = it },
                    label = { Text("Amount Actually Paid (₹) *") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp)
                )

                OutlinedTextField(
                    value = dateStr,
                    onValueChange = { dateStr = it },
                    label = { Text("Payment Date *") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp)
                )

                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text(if (allowOverpay) "Note / Reference (Required for Advance) *" else "Note / Reference") },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp)
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = allowOverpay, onCheckedChange = { allowOverpay = it })
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Allow more than pending (Advance)", fontSize = 11.sp, color = Navy800)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val amt = amountStr.trim().toDoubleOrNull()
                    val cleanDate = InputValidator.sanitizeText(dateStr, maxLength = 20)
                    val cleanNote = InputValidator.sanitizeText(note, maxLength = 240, allowNewlines = true)
                    if (!InputValidator.validatePositiveAmount(amt)) {
                        errorMsg = "Enter a valid positive amount."
                        return@Button
                    }
                    if (!InputValidator.isValidIsoDate(cleanDate)) {
                        errorMsg = "Payment Date must use YYYY-MM-DD format."
                        return@Button
                    }
                    val validAmt = amt!!
                    if (!allowOverpay && pendingLimit > 0 && validAmt > pendingLimit + 0.01 && existingPayment == null) {
                        errorMsg = "Amount exceeds pending balance (${BusinessLogic.formatInr(pendingLimit)}). Enable Advance checkbox to proceed."
                        return@Button
                    }
                    if (allowOverpay && cleanNote.isBlank()) {
                        errorMsg = "Please enter an explanatory note for advance payment."
                        return@Button
                    }
                    val p = (existingPayment ?: Payment()).copy(
                        acct = account,
                        amount = validAmt,
                        date = cleanDate,
                        note = cleanNote
                    )
                    onConfirmPayment(p)
                },
                colors = ButtonDefaults.buttonColors(containerColor = Navy900),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(if (existingPayment == null) "Record Payment" else "Save Correction")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun PaymentLogDialog(
    payment: Payment,
    onDismiss: () -> Unit
) {
    val dtFmt = remember { DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm").withZone(ZoneId.systemDefault()) }
    GoldDeskAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text("Payment Audit Log", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Navy800)
                Text(
                    "Payment ID: ${payment.id} · Current: ${BusinessLogic.formatInr(payment.amount)} on ${BusinessLogic.formatDateDisplay(payment.date)}",
                    fontSize = 11.sp,
                    color = MutedText
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (payment.history.isEmpty()) {
                    Text("No history entries recorded.", fontSize = 12.sp, color = Slate400)
                } else {
                    payment.history.forEach { h ->
                        val atText = try {
                            dtFmt.format(Instant.parse(h.at))
                        } catch (_: Exception) {
                            h.at
                        }
                        Surface(
                            color = Slate50,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, CardBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(h.action, fontWeight = FontWeight.Bold, fontSize = 12.sp, color = Navy800)
                                    Text(atText, fontSize = 10.sp, color = Slate400)
                                }
                                if (h.from != null && h.to != null) {
                                    Text(
                                        "From: ${BusinessLogic.formatInr(h.from.amount)} (${BusinessLogic.formatDateDisplay(h.from.date)}) → To: ${BusinessLogic.formatInr(h.to.amount)} (${BusinessLogic.formatDateDisplay(h.to.date)})",
                                        fontSize = 10.sp,
                                        color = Slate600
                                    )
                                } else {
                                    Text(
                                        "${BusinessLogic.formatInr(h.amount ?: 0.0)} on ${BusinessLogic.formatDateDisplay(h.date)}",
                                        fontSize = 10.sp,
                                        color = Slate600
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

private data class PendingRenewConfirmDraft(
    val newLedger: String,
    val newAmount: Double,
    val newDate: String,
    val newRenewalDate: String,
    val applyCharge: Boolean,
    val notes: String
)

@Composable
fun RenewLoanDialog(
    oldLoan: Loan,
    existingLoans: List<Loan> = emptyList(),
    customers: List<Customer> = emptyList(),
    onDismiss: () -> Unit,
    onConfirmRenew: (newLedger: String, newAmount: Double, newDate: String, newRenewalDate: String, applyCharge: Boolean, notes: String) -> Unit,
    onConfirmClose: (note: String) -> Unit
) {
    var mode by remember { mutableStateOf("renew") }
    var newLedger by remember { mutableStateOf("${oldLoan.ledger}-R") }
    var newAmountStr by remember { mutableStateOf(BusinessLogic.formatEditableAmount(oldLoan.amount)) }
    var newDateStr by remember { mutableStateOf(LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE)) }
    var newRenewalStr by remember { mutableStateOf(LocalDate.now().plusDays(365).format(DateTimeFormatter.ISO_LOCAL_DATE)) }
    var applyCharge by remember { mutableStateOf(true) }
    var notes by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf("") }
    var pendingRenewConfirm by remember { mutableStateOf<PendingRenewConfirmDraft?>(null) }

    val customerMap = remember(customers) { customers.associateBy { it.id } }
    val ledgerDuplicates = remember(newLedger, mode, existingLoans) {
        if (mode == "renew") BusinessLogic.findLedgerDuplicates(newLedger, existingLoans) else emptyList()
    }

    if (pendingRenewConfirm != null && ledgerDuplicates.isNotEmpty()) {
        GoldDeskAlertDialog(
            onDismissRequest = { pendingRenewConfirm = null },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(
                        Icons.Default.Warning,
                        contentDescription = null,
                        tint = Rose600,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        "Duplicate Ledger Number Warning",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = Navy800
                    )
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(
                        color = Rose50,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, Rose500.copy(alpha = 0.55f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            "The Ledger Number (${pendingRenewConfirm!!.newLedger}) already exists in stored records. Duplicate ledger entries are not recommended — go back to edit, or tap Proceed Anyway if this duplicate is intentional.",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = Rose600,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                    DuplicateLedgerWarningCard(
                        matches = ledgerDuplicates,
                        customerMap = customerMap
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val draft = pendingRenewConfirm ?: return@Button
                        pendingRenewConfirm = null
                        onConfirmRenew(
                            draft.newLedger,
                            draft.newAmount,
                            draft.newDate,
                            draft.newRenewalDate,
                            draft.applyCharge,
                            draft.notes
                        )
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Navy900),
                    modifier = Modifier.testTag("confirm_renew_duplicate_proceed_button")
                ) {
                    Text("Proceed Anyway", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { pendingRenewConfirm = null },
                    modifier = Modifier.testTag("cancel_renew_duplicate_go_back_button")
                ) {
                    Text("Cancel / Go Back")
                }
            }
        )
    }

    GoldDeskAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text("Manage Loan Renewal", fontWeight = FontWeight.Bold, color = Navy800)
                Text(
                    "Ledger: ${oldLoan.ledger} · Due Date: ${BusinessLogic.formatDateDisplay(oldLoan.renewal)}",
                    fontSize = 11.sp,
                    color = MutedText
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (errorMsg.isNotBlank()) {
                    Surface(color = Rose50, shape = RoundedCornerShape(8.dp)) {
                        Text(errorMsg, color = Rose600, fontSize = 11.sp, modifier = Modifier.padding(8.dp))
                    }
                }

                Text("Select Action (Renew or Close Only) *", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Navy800)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = { mode = "renew" },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (mode == "renew") Navy900 else Slate100,
                            contentColor = if (mode == "renew") Color.White else Navy800
                        ),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("🔄 Renew Loan", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                    Button(
                        onClick = { mode = "closed" },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (mode == "closed") Rose600 else Slate100,
                            contentColor = if (mode == "closed") Color.White else Navy800
                        ),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("🔒 Close Loan", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }

                if (mode == "renew") {
                    OutlinedTextField(
                        value = newLedger,
                        onValueChange = { newLedger = it },
                        label = { Text("New Ledger Number *") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false),
                        modifier = Modifier.fillMaxWidth().testTag("renew_ledger_input"),
                        shape = RoundedCornerShape(8.dp)
                    )

                    if (ledgerDuplicates.isNotEmpty()) {
                        DuplicateLedgerWarningCard(
                            matches = ledgerDuplicates,
                            customerMap = customerMap,
                            modifier = Modifier.testTag("renew_ledger_duplicate_banner")
                        )
                    }

                    OutlinedTextField(
                        value = newAmountStr,
                        onValueChange = { newAmountStr = it },
                        label = { Text("New Loan Amount (₹) *") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, autoCorrectEnabled = false),
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(8.dp)
                    )

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = newDateStr,
                            onValueChange = { newDateStr = it },
                            label = { Text("Renewal Date (New Date)") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(8.dp)
                        )
                        OutlinedTextField(
                            value = newRenewalStr,
                            onValueChange = { newRenewalStr = it },
                            label = { Text("Next Renewal Due Date") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(8.dp)
                        )
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = applyCharge, onCheckedChange = { applyCharge = it })
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            "Appraiser charge applies to this renewal (creates income & helper settlement)",
                            fontSize = 11.sp,
                            color = Navy800
                        )
                    }
                } else {
                    Surface(color = Rose50, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Text(
                            "Marking this loan as Closed Loan removes it from the active renewal queue while preserving its historical records.",
                            fontSize = 11.sp,
                            color = Rose600,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Notes / Closure Remarks") },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp)
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val cleanNotes = InputValidator.sanitizeText(notes, maxLength = 500, allowNewlines = true)
                    if (mode == "renew") {
                        val cleanLedger = InputValidator.sanitizeText(newLedger, maxLength = 80)
                        val cleanDate = InputValidator.sanitizeText(newDateStr, maxLength = 20)
                        val cleanRenewal = InputValidator.sanitizeText(newRenewalStr, maxLength = 20)
                        val amt = newAmountStr.trim().toDoubleOrNull()
                        if (cleanLedger.isBlank()) {
                            errorMsg = "Enter the new ledger / application number."
                            return@Button
                        }
                        if (!InputValidator.validatePositiveAmount(amt)) {
                            errorMsg = "Enter a valid positive new loan amount."
                            return@Button
                        }
                        if (!InputValidator.isValidIsoDate(cleanDate) || !InputValidator.isValidIsoDate(cleanRenewal)) {
                            errorMsg = "Renewal dates must use YYYY-MM-DD format."
                            return@Button
                        }
                        if (ledgerDuplicates.isNotEmpty()) {
                            pendingRenewConfirm = PendingRenewConfirmDraft(
                                newLedger = cleanLedger,
                                newAmount = amt!!,
                                newDate = cleanDate,
                                newRenewalDate = cleanRenewal,
                                applyCharge = applyCharge,
                                notes = cleanNotes
                            )
                            return@Button
                        }
                        onConfirmRenew(cleanLedger, amt!!, cleanDate, cleanRenewal, applyCharge, cleanNotes)
                    } else {
                        onConfirmClose(cleanNotes)
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = if (mode == "renew") Navy900 else Rose600),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(if (mode == "renew") "Confirm Renewal" else "Confirm Close")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun ReminderNoticeDialog(
    loan: Loan,
    customer: Customer,
    settings: Settings,
    onSaveDefaultLayout: (ReminderSettings) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var showDue by remember(loan.id, settings.reminder.due) { mutableStateOf(settings.reminder.due) }
    var showGross by remember(loan.id, settings.reminder.gross) { mutableStateOf(settings.reminder.gross) }
    var showNett by remember(loan.id, settings.reminder.nett) { mutableStateOf(settings.reminder.nett) }
    var showItems by remember(loan.id, settings.reminder.items) { mutableStateOf(settings.reminder.items) }

    var grossWeight by remember(loan.id, customer.id) { mutableStateOf("") }
    var nettWeight by remember(loan.id, customer.id) { mutableStateOf("") }
    var itemCount by remember(loan.id, customer.id) { mutableStateOf("") }
    var fontScale by remember(loan.id, settings.reminder.fontScale) {
        mutableFloatStateOf(settings.reminder.fontScale.toFloat().coerceIn(0.8f, 1.25f))
    }

    var customNotice by remember(loan.id, settings.reminder.notice) {
        mutableStateOf(settings.reminder.notice.ifBlank { GoldDeskDefaults.DEFAULT_REMINDER_NOTICE })
    }
    var posterBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var isRendering by remember { mutableStateOf(true) }
    var statusMsg by remember { mutableStateOf("") }
    var isStatusError by remember { mutableStateOf(false) }

    val resolvedRefNo = loan.ledger.trim()

    LaunchedEffect(
        loan.id,
        loan.loanAccountNumber,
        loan.ledger,
        customer.id,
        customer.name,
        customNotice,
        showDue,
        showGross,
        showNett,
        showItems,
        grossWeight,
        nettWeight,
        itemCount,
        fontScale
    ) {
        isRendering = true
        try {
            val bmp = PosterGenerator.generateReminderPoster(
                context = context,
                loan = loan,
                customer = customer,
                settings = settings,
                customNotice = InputValidator.sanitizeText(customNotice, maxLength = 800, allowNewlines = true),
                showDue = showDue,
                showGross = showGross,
                showNett = showNett,
                showItems = showItems,
                grossWeight = if (InputValidator.validateWeightText(grossWeight)) grossWeight.trim() else "",
                nettWeight = if (InputValidator.validateWeightText(nettWeight)) nettWeight.trim() else "",
                itemCount = itemCount.trim(),
                referenceNo = resolvedRefNo,
                fontScale = fontScale
            )
            posterBitmap = bmp
        } catch (_: Exception) {
        } finally {
            isRendering = false
        }
    }

    fun validateReminderInputs(): Boolean {
        if (showGross && !InputValidator.validateWeightText(grossWeight)) {
            isStatusError = true
            statusMsg = "Gross weight must be a valid positive number (e.g. 24.500 g)."
            return false
        }
        if (showNett && !InputValidator.validateWeightText(nettWeight)) {
            isStatusError = true
            statusMsg = "Nett weight must be a valid positive number (e.g. 23.800 g)."
            return false
        }
        if (showItems && itemCount.isNotBlank()) {
            val count = itemCount.trim().toIntOrNull()
            if (count == null || count !in 1..1000) {
                isStatusError = true
                statusMsg = "Number of items must be a whole number between 1 and 1000."
                return false
            }
        }
        return true
    }

    GoldDeskAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text("PNB Renewal Reminder Card", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Navy800)
                Text(
                    "WhatsApp: ${customer.mobile.ifBlank { "No Mobile Saved" }} · A/c: ${loan.loanAccountNumber.ifBlank { "—" }} · Ref/Ledger: ${loan.ledger}",
                    fontSize = 10.sp,
                    color = MutedText
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (isRendering) {
                    Box(modifier = Modifier.height(160.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = Maroon)
                    }
                } else if (posterBitmap != null) {
                    Image(
                        bitmap = posterBitmap!!.asImageBitmap(),
                        contentDescription = "PNB Renewal Notice",
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 300.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .border(1.dp, CardBorder, RoundedCornerShape(8.dp))
                    )
                }

                // Toggles Matching JS YO
                Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Checkbox(checked = showDue, onCheckedChange = { showDue = it })
                            Text("Due Date Row", fontSize = 10.sp)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Checkbox(checked = showGross, onCheckedChange = { showGross = it })
                            Text("Gross Weight", fontSize = 10.sp)
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Checkbox(checked = showNett, onCheckedChange = { showNett = it })
                            Text("Nett Weight", fontSize = 10.sp)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Checkbox(checked = showItems, onCheckedChange = { showItems = it })
                            Text("No. of Items", fontSize = 10.sp)
                        }
                    }
                }

                if (showGross || showNett || showItems) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (showGross) {
                            OutlinedTextField(
                                value = grossWeight,
                                onValueChange = { grossWeight = it },
                                label = { Text("Gross Wt") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, autoCorrectEnabled = false),
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(8.dp)
                            )
                        }
                        if (showNett) {
                            OutlinedTextField(
                                value = nettWeight,
                                onValueChange = { nettWeight = it },
                                label = { Text("Nett Wt") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, autoCorrectEnabled = false),
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(8.dp)
                            )
                        }
                        if (showItems) {
                            OutlinedTextField(
                                value = itemCount,
                                onValueChange = { itemCount = it },
                                label = { Text("Items") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, autoCorrectEnabled = false),
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(8.dp)
                            )
                        }
                    }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(
                        0.85f to "85% (Compact)",
                        1.0f to "100% (Standard)",
                        1.15f to "115% (Large)"
                    ).forEach { (sc, lbl) ->
                        FilterChip(
                            selected = kotlin.math.abs(fontScale - sc) < 0.03f,
                            onClick = { fontScale = sc },
                            label = { Text(lbl, fontSize = 9.sp) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                OutlinedTextField(
                    value = customNotice,
                    onValueChange = { customNotice = it },
                    label = { Text("Notice Message (Tamil / English)") },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                    minLines = 3
                )

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(
                        onClick = {
                            onSaveDefaultLayout(
                                settings.reminder.copy(
                                    due = showDue,
                                    gross = showGross,
                                    nett = showNett,
                                    items = showItems,
                                    fontScale = fontScale,
                                    notice = InputValidator.sanitizeText(customNotice, maxLength = 800, allowNewlines = true)
                                )
                            )
                            isStatusError = false
                            statusMsg = "Reminder card default options saved!"
                        },
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)
                    ) {
                        Text("Save as Default Layout", fontSize = 10.sp)
                    }
                    OutlinedButton(
                        onClick = {
                            if (!validateReminderInputs()) return@OutlinedButton
                            val bmp = posterBitmap
                            if (bmp != null) {
                                scope.launch {
                                    val saved = PosterGenerator.saveBitmapToDownloads(context, bmp, "PNB_Reminder_${loan.ledger}.png")
                                    isStatusError = !saved
                                    statusMsg = if (saved) "Saved to Downloads/GoldDesk" else "Failed saving PNG"
                                }
                            }
                        },
                        enabled = posterBitmap != null,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)
                    ) {
                        Text("Download Image", fontSize = 10.sp)
                    }
                }

                Text(
                    "Share on WhatsApp sends ONLY the PNG reminder card image (no text caption). If WhatsApp prompts for recipient confirmation, pick the borrower chat in WhatsApp.",
                    fontSize = 9.sp,
                    color = Slate500
                )

                if (statusMsg.isNotBlank()) {
                    Text(
                        statusMsg,
                        fontSize = 10.sp,
                        color = if (isStatusError) Rose600 else Emerald600,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (!validateReminderInputs()) return@Button
                    val bmp = posterBitmap
                    if (bmp != null) {
                        scope.launch {
                            val uri = PosterGenerator.saveBitmapToCache(context, bmp, "pnb_reminder_${loan.ledger}.png")
                            PosterGenerator.shareImageOnly(
                                context = context,
                                uri = uri,
                                title = "PNB Renewal Notice Card",
                                targetMobile = customer.mobile
                            )
                        }
                    }
                },
                enabled = posterBitmap != null,
                colors = ButtonDefaults.buttonColors(containerColor = Maroon),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.testTag("share_reminder_whatsapp_button")
            ) {
                Icon(Icons.Default.Share, contentDescription = "Share on WhatsApp", modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Share on WhatsApp")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

@Composable
fun AddReceivableDialog(
    onDismiss: () -> Unit,
    onSave: (sourceDate: String, amount: Double, description: String) -> Unit
) {
    var desc by remember { mutableStateOf("") }
    var amountStr by remember { mutableStateOf("") }
    var dateStr by remember { mutableStateOf(LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE)) }
    var errorMsg by remember { mutableStateOf("") }

    GoldDeskAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Income Adjustment") },
        text = {
            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (errorMsg.isNotBlank()) {
                    Surface(color = Rose50, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Text(errorMsg, color = Rose600, fontSize = 11.sp, modifier = Modifier.padding(8.dp))
                    }
                }
                OutlinedTextField(
                    value = amountStr,
                    onValueChange = { amountStr = it },
                    label = { Text("Amount to Mark Pending (₹) *") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp)
                )
                OutlinedTextField(
                    value = dateStr,
                    onValueChange = { dateStr = it },
                    label = { Text("Original Income Date *") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp)
                )
                OutlinedTextField(
                    value = desc,
                    onValueChange = { desc = it },
                    label = { Text("Reason / Reference *") },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp)
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val amt = amountStr.trim().toDoubleOrNull()
                    val cleanDate = InputValidator.sanitizeText(dateStr, maxLength = 20)
                    val cleanDesc = InputValidator.sanitizeText(desc, maxLength = 240, allowNewlines = true)
                    when {
                        !InputValidator.validatePositiveAmount(amt) -> {
                            errorMsg = "Enter a valid positive adjustment amount."
                            return@Button
                        }
                        !InputValidator.isValidIsoDate(cleanDate) -> {
                            errorMsg = "Original Income Date must use YYYY-MM-DD format."
                            return@Button
                        }
                        cleanDesc.isBlank() -> {
                            errorMsg = "Reason / Reference is required."
                            return@Button
                        }
                    }
                    onSave(cleanDate, amt!!, cleanDesc)
                },
                colors = ButtonDefaults.buttonColors(containerColor = Navy900),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text("Save Adjustment")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun RecordReceiptDialog(
    receivable: Receivable,
    onDismiss: () -> Unit,
    onConfirm: (amount: Double, date: String, ref: String) -> Unit
) {
    var amountStr by remember { mutableStateOf(BusinessLogic.formatEditableAmount((receivable.amount - receivable.paid).coerceAtLeast(0.0))) }
    var dateStr by remember { mutableStateOf(LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE)) }
    var ref by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf("") }

    GoldDeskAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Record Adjustment Receipt") },
        text = {
            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (errorMsg.isNotBlank()) {
                    Surface(color = Rose50, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Text(errorMsg, color = Rose600, fontSize = 11.sp, modifier = Modifier.padding(8.dp))
                    }
                }
                Text(receivable.description, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Navy800)
                Text("Pending: ${BusinessLogic.formatInr(receivable.amount - receivable.paid)}", fontSize = 11.sp, color = Rose600)

                OutlinedTextField(
                    value = amountStr,
                    onValueChange = { amountStr = it },
                    label = { Text("Received Amount (₹) *") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp)
                )
                OutlinedTextField(
                    value = dateStr,
                    onValueChange = { dateStr = it },
                    label = { Text("Receipt Date") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp)
                )
                OutlinedTextField(
                    value = ref,
                    onValueChange = { ref = it },
                    label = { Text("Reference / Note") },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp)
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val amt = amountStr.trim().toDoubleOrNull()
                    val cleanDate = InputValidator.sanitizeText(dateStr, maxLength = 20)
                    val cleanRef = InputValidator.sanitizeText(ref, maxLength = 240, allowNewlines = true)
                    when {
                        !InputValidator.validatePositiveAmount(amt) -> {
                            errorMsg = "Enter a valid positive received amount."
                            return@Button
                        }
                        !InputValidator.isValidIsoDate(cleanDate) -> {
                            errorMsg = "Receipt Date must use YYYY-MM-DD format."
                            return@Button
                        }
                    }
                    onConfirm(amt!!, cleanDate, cleanRef)
                },
                colors = ButtonDefaults.buttonColors(containerColor = Navy900),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text("Record Receipt")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ExternalInspectionDialog(
    externalInspection: ExternalInspection?,
    onDismiss: () -> Unit,
    onSave: (ExternalInspection) -> Unit
) {
    var appraiserName by remember(externalInspection?.id) { mutableStateOf(externalInspection?.appraiserName ?: "") }
    var managerName by remember(externalInspection?.id) { mutableStateOf(externalInspection?.managerName ?: "") }
    var packetsStr by remember(externalInspection?.id) { mutableStateOf(externalInspection?.packets?.toString() ?: "") }
    var dates by remember(externalInspection?.id) {
        mutableStateOf(
            externalInspection?.dates?.takeIf { it.isNotEmpty() }
                ?: listOf(LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE))
        )
    }
    var newDateInput by remember { mutableStateOf(LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE)) }
    var showDatePicker by remember { mutableStateOf(false) }
    var notes by remember(externalInspection?.id) { mutableStateOf(externalInspection?.notes ?: "") }
    var errorMsg by remember { mutableStateOf("") }

    if (showDatePicker) {
        val initialMillis = remember(newDateInput) {
            val ld = BusinessLogic.parseDateOrNull(newDateInput) ?: LocalDate.now()
            ld.atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
        }
        val dpState = rememberDatePickerState(initialSelectedDateMillis = initialMillis)
        GoldDeskDatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    dpState.selectedDateMillis?.let { ms ->
                        val iso = Instant.ofEpochMilli(ms).atZone(java.time.ZoneOffset.UTC).toLocalDate()
                            .format(DateTimeFormatter.ISO_LOCAL_DATE)
                        newDateInput = iso
                        if (iso !in dates) {
                            dates = (dates + iso).distinct().sortedDescending()
                        }
                    }
                    showDatePicker = false
                }) {
                    Text("Add Date", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) { Text("Cancel") }
            }
        ) {
            DatePicker(state = dpState)
        }
    }

    GoldDeskAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(
                    if (externalInspection == null) "Record External Bank Inspection" else "Edit External Bank Inspection",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = Navy800
                )
                Text(
                    "Non-financial visit log · Zero impact on income, settlements, or analytics",
                    fontSize = 10.sp,
                    color = Slate500
                )
            }
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (errorMsg.isNotBlank()) {
                    Surface(color = Rose50, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Text(errorMsg, color = Rose600, fontSize = 11.sp, modifier = Modifier.padding(8.dp))
                    }
                }

                OutlinedTextField(
                    value = appraiserName,
                    onValueChange = {
                        appraiserName = it
                        if (errorMsg.isNotBlank()) errorMsg = ""
                    },
                    label = { Text("External Bank Appraiser Name *") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth().testTag("ext_insp_appraiser_input"),
                    shape = RoundedCornerShape(8.dp)
                )

                OutlinedTextField(
                    value = managerName,
                    onValueChange = { managerName = it },
                    label = { Text("Accompanying Bank Manager Name") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth().testTag("ext_insp_manager_input"),
                    shape = RoundedCornerShape(8.dp)
                )

                OutlinedTextField(
                    value = packetsStr,
                    onValueChange = { packetsStr = it },
                    label = { Text("Packets Evaluated *") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth().testTag("ext_insp_packets_input"),
                    shape = RoundedCornerShape(8.dp)
                )

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Inspection Dates", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Navy800)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = newDateInput,
                            onValueChange = { newDateInput = it },
                            label = { Text("Date (YYYY-MM-DD)") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                            trailingIcon = {
                                IconButton(onClick = { showDatePicker = true }) {
                                    Icon(Icons.Default.CalendarMonth, contentDescription = "Pick inspection date", tint = Navy800, modifier = Modifier.size(18.dp))
                                }
                            },
                            modifier = Modifier.weight(1f).testTag("ext_insp_date_input"),
                            shape = RoundedCornerShape(8.dp)
                        )
                        Button(
                            onClick = {
                                val cleanDate = InputValidator.sanitizeText(newDateInput, 20)
                                if (!InputValidator.isValidIsoDate(cleanDate)) {
                                    errorMsg = "Enter a valid YYYY-MM-DD inspection date."
                                } else {
                                    if (cleanDate !in dates) {
                                        dates = (dates + cleanDate).distinct().sortedDescending()
                                    }
                                    errorMsg = ""
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Navy900),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.height(50.dp).testTag("ext_insp_add_date_button")
                        ) {
                            Icon(Icons.Default.Add, contentDescription = "Add date", modifier = Modifier.size(16.dp))
                        }
                    }

                    if (dates.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            dates.forEach { d ->
                                InputChip(
                                    selected = true,
                                    onClick = { dates = dates.filter { it != d } },
                                    label = { Text(BusinessLogic.formatDateDisplay(d), fontSize = 10.sp) },
                                    trailingIcon = {
                                        Icon(Icons.Default.Close, contentDescription = "Remove date $d", modifier = Modifier.size(14.dp))
                                    }
                                )
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Notes / Remarks") },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, autoCorrectEnabled = false),
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth().testTag("ext_insp_notes_input"),
                    shape = RoundedCornerShape(8.dp)
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val cleanAppraiser = InputValidator.sanitizeText(appraiserName, 160)
                    val cleanManager = InputValidator.sanitizeText(managerName, 160)
                    val cleanNotes = InputValidator.sanitizeText(notes, 2000, allowNewlines = true)
                    val pkt = packetsStr.trim().toIntOrNull()
                    if (pkt == null) {
                        errorMsg = "Enter a valid whole number for Packets Evaluated."
                        return@Button
                    }
                    val err = BusinessLogic.validateExternalInspection(cleanAppraiser, pkt, dates)
                    if (err.isNotBlank()) {
                        errorMsg = err
                        return@Button
                    }
                    onSave(
                        (externalInspection ?: ExternalInspection()).copy(
                            appraiserName = cleanAppraiser,
                            managerName = cleanManager,
                            packets = pkt,
                            dates = dates,
                            notes = cleanNotes
                        )
                    )
                },
                colors = ButtonDefaults.buttonColors(containerColor = Navy900),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.testTag("ext_insp_save_button")
            ) {
                Text(if (externalInspection == null) "Save Record" else "Save Changes")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

