package com.example.ui.dialogs

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddAPhoto
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import com.example.model.*
import com.example.security.InputValidator
import com.example.ui.components.GoldDeskAlertDialog
import com.example.ui.components.GoldDeskDatePickerDialog
import com.example.ui.components.GoldDeskFormDialog
import com.example.ui.components.NomineeRelationDropdown
import com.example.ui.components.decodeDataUrlBitmap
import com.example.ui.theme.*
import kotlinx.coroutines.launch
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LoanDialog(
    loan: Loan?,
    customers: List<Customer>,
    existingPhotos: List<LoanPhoto> = emptyList(),
    settings: Settings,
    onDismiss: () -> Unit,
    onSave: (
        loan: Loan,
        newCustomer: Customer?,
        goldPhotoUri: Uri?,
        appPhotoUri: Uri?,
        removedPhotoIds: Set<String>
    ) -> Unit,
    onLoadDrivePhoto: (suspend (LoanPhoto) -> Boolean)? = null
) {
    val context = LocalContext.current

    var customerMode by remember(loan?.id) { mutableStateOf(if (loan != null) "existing" else "new") }
    var selectedCid by remember(loan?.id) { mutableStateOf(loan?.cid ?: (customers.firstOrNull()?.id ?: "")) }
    var customerSearch by remember { mutableStateOf("") }

    var newCustName by remember { mutableStateOf("") }
    var newCustMobile by remember { mutableStateOf("") }
    var newCustAddress by remember { mutableStateOf("") }
    var newCustAadhaar by remember { mutableStateOf("") }
    var newCustOtherId by remember { mutableStateOf("") }
    var newCustAccount by remember { mutableStateOf("") }
    var showExtraNewCustFields by remember { mutableStateOf(false) }

    val initialLinkedCustomer = remember(loan?.id, customers) {
        loan?.cid?.takeIf { it.isNotBlank() }?.let { cid -> customers.find { it.id == cid } }
    }
    var altMobile by remember(loan?.id) {
        mutableStateOf(loan?.altMobile?.ifBlank { initialLinkedCustomer?.altMobile.orEmpty() } ?: "")
    }
    var bankCustomerId by remember(loan?.id) {
        mutableStateOf(
            loan?.bankCustomerId?.ifBlank {
                initialLinkedCustomer?.let { it.bankCustomerId.ifBlank { it.ifsc } }.orEmpty()
            } ?: ""
        )
    }
    var nominee by remember(loan?.id) {
        mutableStateOf(loan?.nominee?.ifBlank { initialLinkedCustomer?.nominee.orEmpty() } ?: "")
    }
    var nomineeRelation by remember(loan?.id) {
        mutableStateOf(loan?.nomineeRelation?.ifBlank { initialLinkedCustomer?.nomineeRelation.orEmpty() } ?: "")
    }
    var nomineeAge by remember(loan?.id) {
        mutableStateOf(loan?.nomineeAge?.ifBlank { initialLinkedCustomer?.nomineeAge.orEmpty() } ?: "")
    }

    var ledger by remember(loan?.id) { mutableStateOf(loan?.ledger ?: "") }
    var loanAccountNumber by remember(loan?.id) { mutableStateOf(loan?.loanAccountNumber ?: "") }
    var loanType by remember(loan?.id) {
        mutableStateOf(if (loan == null) "PA" else BusinessLogic.normalizeLoanType(loan.loanType))
    }
    var amountStr by remember(loan?.id) { mutableStateOf(if (loan != null && loan.amount > 0) loan.amount.toInt().toString() else "") }
    var isBankStaff by remember(loan?.id) { mutableStateOf(loan?.isBankStaff ?: false) }

    val initialCharge = loan?.charge ?: BusinessLogic.calculateAppraisalFee(amountStr.toDoubleOrNull() ?: 0.0, settings)
    var chargeStr by remember(loan?.id) {
        mutableStateOf(if (loan != null) initialCharge.toInt().toString() else "")
    }
    var chargeManuallyEdited by remember(loan?.id) { mutableStateOf(loan != null) }

    var dateStr by remember(loan?.id) { mutableStateOf(loan?.date ?: LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE)) }
    var renewalStr by remember(loan?.id) {
        mutableStateOf(
            loan?.renewal ?: LocalDate.now().plusDays(365).format(DateTimeFormatter.ISO_LOCAL_DATE)
        )
    }
    var renewalManuallyEdited by remember(loan?.id) { mutableStateOf(loan != null) }
    var notes by remember(loan?.id) { mutableStateOf(loan?.notes ?: "") }
    var validationError by remember { mutableStateOf("") }

    var activeDatePickerTarget by remember { mutableStateOf<String?>(null) }

    val savedLoanPhotos = remember(loan, existingPhotos) {
        if (loan == null) emptyList() else {
            existingPhotos.filter { it.id in loan.imageIds || (it.loanId == loan.id && it.id !in loan.previousImageIds) }
        }
    }
    val initialGoldPhoto = remember(savedLoanPhotos) { savedLoanPhotos.find { it.type == "gold" } }
    val initialAppPhoto = remember(savedLoanPhotos) { savedLoanPhotos.find { it.type == "application" } }

    var goldPhotoUri by remember { mutableStateOf<Uri?>(null) }
    var appPhotoUri by remember { mutableStateOf<Uri?>(null) }
    var removedPhotoIds by remember(loan?.id) { mutableStateOf(setOf<String>()) }
    var tempCameraTarget by remember { mutableStateOf<Pair<String, Uri>?>(null) }

    val pickGoldLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            goldPhotoUri = uri
            initialGoldPhoto?.let { removedPhotoIds = removedPhotoIds - it.id }
        }
    }

    val pickAppLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            appPhotoUri = uri
            initialAppPhoto?.let { removedPhotoIds = removedPhotoIds - it.id }
        }
    }

    val takePictureLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        val target = tempCameraTarget
        if (success && target != null) {
            if (target.first == "gold") {
                goldPhotoUri = target.second
                initialGoldPhoto?.let { removedPhotoIds = removedPhotoIds - it.id }
            } else {
                appPhotoUri = target.second
                initialAppPhoto?.let { removedPhotoIds = removedPhotoIds - it.id }
            }
        }
    }

    fun launchCamera(photoType: String) {
        val dir = File(context.cacheDir, "camera_captures").apply { if (!exists()) mkdirs() }
        val file = File(dir, "capture_${photoType}_${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        tempCameraTarget = photoType to uri
        takePictureLauncher.launch(uri)
    }

    if (activeDatePickerTarget != null) {
        val currentTarget = activeDatePickerTarget!!
        val initialIso = if (currentTarget == "loan") dateStr else renewalStr
        val initialMillis = remember(initialIso) {
            val ld = BusinessLogic.parseDateOrNull(initialIso) ?: LocalDate.now()
            ld.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        }
        val datePickerState = rememberDatePickerState(initialSelectedDateMillis = initialMillis)
        GoldDeskDatePickerDialog(
            onDismissRequest = { activeDatePickerTarget = null },
            confirmButton = {
                TextButton(
                    onClick = {
                        val selectedMillis = datePickerState.selectedDateMillis
                        if (selectedMillis != null) {
                            val chosen = Instant.ofEpochMilli(selectedMillis).atZone(ZoneOffset.UTC).toLocalDate()
                            val formatted = chosen.format(DateTimeFormatter.ISO_LOCAL_DATE)
                            if (currentTarget == "loan") {
                                dateStr = formatted
                                if (!renewalManuallyEdited) {
                                    renewalStr = chosen.plusDays(365).format(DateTimeFormatter.ISO_LOCAL_DATE)
                                }
                            } else {
                                renewalStr = formatted
                                renewalManuallyEdited = true
                            }
                        }
                        activeDatePickerTarget = null
                    }
                ) {
                    Text("Select", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { activeDatePickerTarget = null }) { Text("Cancel") }
            }
        ) {
            DatePicker(state = datePickerState)
        }
    }

    val amount = amountStr.toDoubleOrNull() ?: 0.0
    val feeValue = if (isBankStaff) 0.0 else (chargeStr.toDoubleOrNull() ?: BusinessLogic.calculateAppraisalFee(amount, settings))
    val isSundayDate = remember(dateStr) { BusinessLogic.isSunday(dateStr) }

    val matchingCustomers = remember(customers, customerSearch) {
        val q = customerSearch.trim().lowercase()
        if (q.isBlank()) customers else customers.filter {
            listOf(it.name, it.mobile, it.altMobile, it.id, it.bankCustomerId, it.ifsc, it.nominee)
                .any { field -> field.lowercase().contains(q) }
        }
    }
    val selectedExistingCustomer = remember(customers, selectedCid) {
        customers.find { it.id == selectedCid }
    }

    LaunchedEffect(selectedCid, customerMode, loan?.id) {
        if (loan == null && customerMode == "existing" && selectedExistingCustomer != null) {
            altMobile = selectedExistingCustomer.altMobile
            bankCustomerId = selectedExistingCustomer.bankCustomerId.ifBlank { selectedExistingCustomer.ifsc }
            nominee = selectedExistingCustomer.nominee
            nomineeRelation = selectedExistingCustomer.nomineeRelation
            nomineeAge = selectedExistingCustomer.nomineeAge
        }
    }

    val activeSavedGold = initialGoldPhoto?.takeIf { it.id !in removedPhotoIds }
    val activeSavedApp = initialAppPhoto?.takeIf { it.id !in removedPhotoIds }

    GoldDeskFormDialog(
        title = if (loan == null) "Register Gold Loan" else "Edit Gold Loan",
        subtitle = "Borrower details, ledger, appraiser charge & appraisal photographs",
        badgeText = loan?.ledger?.takeIf { it.isNotBlank() },
        secureScreen = true,
        onDismiss = onDismiss,
        footerContent = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.minimumInteractiveComponentSize()
            ) {
                Text("Cancel", color = Slate600, fontWeight = FontWeight.SemiBold)
            }
            Button(
                onClick = {
                    val cleanAltMobile = InputValidator.sanitizeText(altMobile, maxLength = 24)
                    val cleanBankCustId = InputValidator.sanitizeText(bankCustomerId, maxLength = 40)
                    val cleanNominee = InputValidator.sanitizeText(nominee, maxLength = 120)
                    val cleanNomineeRel = InputValidator.sanitizeText(nomineeRelation, maxLength = 60)
                    val cleanNomineeAge = InputValidator.sanitizeText(nomineeAge, maxLength = 10)
                    val cleanLedger = InputValidator.sanitizeText(ledger, maxLength = 80)
                    val cleanLoanAcctNo = InputValidator.sanitizeText(loanAccountNumber, maxLength = 60)
                    val cleanDate = InputValidator.sanitizeText(dateStr, maxLength = 20)
                    val cleanRenewal = InputValidator.sanitizeText(renewalStr, maxLength = 20)
                    val cleanNotes = InputValidator.sanitizeText(notes, maxLength = 500, allowNewlines = true)

                    if (!InputValidator.isValidMobile(cleanAltMobile, required = false)) {
                        validationError = "Enter a valid Alternative Mobile Number or leave it blank."
                        return@Button
                    }
                    if (!InputValidator.isValidOptionalAge(cleanNomineeAge)) {
                        validationError = "Nominee Age must be a whole number between 1 and 120."
                        return@Button
                    }

                    val newCustomerObj = if (customerMode == "new" && loan == null) {
                        val cName = InputValidator.sanitizeText(newCustName, maxLength = 120)
                        val cMobile = InputValidator.sanitizeText(newCustMobile, maxLength = 24)
                        val cAddr = InputValidator.sanitizeText(newCustAddress, maxLength = 300, allowNewlines = true)
                        val cAadhaar = InputValidator.sanitizeText(newCustAadhaar, maxLength = 24)
                        val cOtherId = InputValidator.sanitizeText(newCustOtherId, maxLength = 60)
                        val cAccount = InputValidator.sanitizeText(newCustAccount, maxLength = 40)

                        when {
                            cName.isBlank() || cMobile.isBlank() || cAddr.isBlank() -> {
                                validationError = "Enter new borrower's Full Name, Mobile Number, and Full Address."
                                return@Button
                            }
                            !InputValidator.isValidMobile(cMobile, required = true) -> {
                                validationError = "Enter a valid 10–13 digit Mobile Number for the new borrower."
                                return@Button
                            }
                            !InputValidator.isValidOptionalAadhaar(cAadhaar) -> {
                                validationError = "Aadhaar Number must contain 12 digits or be left blank."
                                return@Button
                            }
                        }
                        Customer(
                            name = cName,
                            mobile = cMobile,
                            altMobile = cleanAltMobile,
                            address = cAddr,
                            aadhaar = cAadhaar,
                            otherId = cOtherId,
                            account = cAccount,
                            bankCustomerId = cleanBankCustId,
                            nominee = cleanNominee,
                            nomineeRelation = cleanNomineeRel,
                            nomineeAge = cleanNomineeAge
                        )
                    } else {
                        if (selectedCid.isBlank()) {
                            validationError = "Please choose an existing customer or add a new customer."
                            return@Button
                        }
                        null
                    }
                    if (cleanLedger.isBlank() || !InputValidator.validatePositiveAmount(amount)) {
                        validationError = "Enter a valid Ledger / Application No. and positive Loan Amount."
                        return@Button
                    }
                    if (!InputValidator.validateNonNegativeAmount(feeValue)) {
                        validationError = "Appraiser Charge must be 0 or higher."
                        return@Button
                    }
                    if (!InputValidator.isValidIsoDate(cleanDate) || !InputValidator.isValidIsoDate(cleanRenewal)) {
                        validationError = "Loan Date and Renewal Due Date must use YYYY-MM-DD format."
                        return@Button
                    }
                    val alloc = BusinessLogic.allocateFee(feeValue, settings)
                    val l = (loan ?: Loan()).copy(
                        cid = selectedCid,
                        ledger = cleanLedger,
                        loanAccountNumber = cleanLoanAcctNo,
                        loanType = BusinessLogic.normalizeLoanType(loanType),
                        bankCustomerId = cleanBankCustId,
                        altMobile = cleanAltMobile,
                        nominee = cleanNominee,
                        nomineeRelation = cleanNomineeRel,
                        nomineeAge = cleanNomineeAge,
                        amount = amount,
                        charge = feeValue,
                        received = feeValue,
                        isBankStaff = isBankStaff,
                        date = cleanDate,
                        renewal = cleanRenewal,
                        notes = cleanNotes,
                        alloc = alloc
                    )
                    onSave(l, newCustomerObj, goldPhotoUri, appPhotoUri, removedPhotoIds)
                },
                colors = ButtonDefaults.buttonColors(containerColor = Navy900),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("save_loan_submit")
            ) {
                Text(
                    text = if (loan == null) "Save Loan" else "Save Changes",
                    fontWeight = FontWeight.Bold
                )
            }
        }
    ) {
        if (validationError.isNotBlank()) {
            Surface(
                color = Rose50,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, Rose500.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = validationError,
                    color = Rose600,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(10.dp)
                )
            }
        }

        // Section 1: Customer Selection or New Customer Profile
        Surface(
            color = Slate50,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, CardBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Borrower Details", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Navy800)

                if (loan == null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = customerMode == "new",
                            onClick = { customerMode = "new" },
                            label = { Text("＋ Add New Customer", fontSize = 11.sp, fontWeight = FontWeight.SemiBold) },
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Navy900, selectedLabelColor = Color.White),
                            modifier = Modifier.weight(1f).testTag("loan_mode_new_customer")
                        )
                        FilterChip(
                            selected = customerMode == "existing",
                            onClick = { customerMode = "existing" },
                            label = { Text("Existing (${customers.size})", fontSize = 11.sp, fontWeight = FontWeight.SemiBold) },
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Navy900, selectedLabelColor = Color.White),
                            modifier = Modifier.weight(1f).testTag("loan_mode_existing_customer")
                        )
                    }
                }

                if (customerMode == "new" && loan == null) {
                    OutlinedTextField(
                        value = newCustName,
                        onValueChange = {
                            newCustName = it
                            if (validationError.isNotBlank()) validationError = ""
                        },
                        label = { Text("Full Name *") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                        modifier = Modifier.fillMaxWidth().testTag("loan_new_cust_name"),
                        shape = RoundedCornerShape(10.dp),
                        colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = Color.White, unfocusedContainerColor = Color.White)
                    )
                    OutlinedTextField(
                        value = newCustMobile,
                        onValueChange = {
                            newCustMobile = it
                            if (validationError.isNotBlank()) validationError = ""
                        },
                        label = { Text("Mobile Number *") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        modifier = Modifier.fillMaxWidth().testTag("loan_new_cust_mobile"),
                        shape = RoundedCornerShape(10.dp),
                        colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = Color.White, unfocusedContainerColor = Color.White)
                    )
                    OutlinedTextField(
                        value = newCustAddress,
                        onValueChange = {
                            newCustAddress = it
                            if (validationError.isNotBlank()) validationError = ""
                        },
                        label = { Text("Full Address *") },
                        minLines = 2,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                        modifier = Modifier.fillMaxWidth().testTag("loan_new_cust_address"),
                        shape = RoundedCornerShape(10.dp),
                        colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = Color.White, unfocusedContainerColor = Color.White)
                    )

                    TextButton(
                        onClick = { showExtraNewCustFields = !showExtraNewCustFields },
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                    ) {
                        Text(
                            text = if (showExtraNewCustFields) "− Hide Optional KYC & Bank Account" else "＋ Add Optional KYC & Bank Account",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Navy800
                        )
                    }

                    if (showExtraNewCustFields) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = newCustAadhaar,
                                onValueChange = { newCustAadhaar = it },
                                label = { Text("Aadhaar Number") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp),
                                colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = Color.White, unfocusedContainerColor = Color.White)
                            )
                            OutlinedTextField(
                                value = newCustOtherId,
                                onValueChange = { newCustOtherId = it },
                                label = { Text("Other ID (PAN / Voter)") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp),
                                colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = Color.White, unfocusedContainerColor = Color.White)
                            )
                        }
                        OutlinedTextField(
                            value = newCustAccount,
                            onValueChange = { newCustAccount = it },
                            label = { Text("Bank Account No.") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = Color.White, unfocusedContainerColor = Color.White)
                        )
                    }
                } else {
                    OutlinedTextField(
                        value = customerSearch,
                        onValueChange = { customerSearch = it },
                        label = { Text("Search Existing Customer") },
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                        modifier = Modifier.fillMaxWidth().testTag("select_customer_dropdown"),
                        shape = RoundedCornerShape(10.dp),
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = Color.White, unfocusedContainerColor = Color.White)
                    )

                    Surface(
                        color = Color.White,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, CardBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 150.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState())
                                .padding(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            if (matchingCustomers.isEmpty()) {
                                Text(
                                    text = if (customers.isEmpty()) "No customers registered yet. Switch to + Add New Customer." else "No matching customer.",
                                    fontSize = 11.sp,
                                    color = Slate400,
                                    modifier = Modifier.padding(8.dp)
                                )
                            } else {
                                matchingCustomers.take(50).forEach { c ->
                                    val isSelected = c.id == selectedCid
                                    Surface(
                                        color = if (isSelected) Navy900 else Slate50,
                                        shape = RoundedCornerShape(8.dp),
                                        border = BorderStroke(1.dp, if (isSelected) Navy900 else CardBorder),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable { selectedCid = c.id }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = c.name,
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = if (isSelected) Color.White else Navy800
                                                )
                                                val custMeta = c.mobile.ifBlank {
                                                    c.bankCustomerId.ifBlank { c.ifsc }.ifBlank { "Saved borrower" }
                                                }
                                                Text(
                                                    text = custMeta,
                                                    fontSize = 10.sp,
                                                    color = if (isSelected) Slate300 else Slate500
                                                )
                                            }
                                            if (isSelected) {
                                                Text("✓ Selected", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Emerald500)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (selectedExistingCustomer != null) {
                        Surface(
                            color = Color.White,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, Teal600.copy(alpha = 0.25f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    text = "Selected: ${selectedExistingCustomer.name}",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Navy900
                                )
                                if (selectedExistingCustomer.mobile.isNotBlank() || selectedExistingCustomer.altMobile.isNotBlank()) {
                                    val phones = listOfNotNull(
                                        selectedExistingCustomer.mobile.takeIf { it.isNotBlank() },
                                        selectedExistingCustomer.altMobile.takeIf { it.isNotBlank() }?.let { "Alt: $it" }
                                    ).joinToString(" · ")
                                    Text("Mobile: $phones", fontSize = 10.sp, color = Slate600)
                                }
                                if (selectedExistingCustomer.address.isNotBlank()) {
                                    Text("Address: ${selectedExistingCustomer.address}", fontSize = 10.sp, color = Slate600)
                                }
                                val idLine = listOfNotNull(
                                    selectedExistingCustomer.aadhaar.takeIf { it.isNotBlank() }?.let { "Aadhaar: $it" },
                                    selectedExistingCustomer.otherId.takeIf { it.isNotBlank() }?.let { "ID: $it" }
                                ).joinToString(" · ")
                                if (idLine.isNotBlank()) {
                                    Text(idLine, fontSize = 10.sp, color = Slate500)
                                }
                                val resolvedCid = selectedExistingCustomer.bankCustomerId.ifBlank { selectedExistingCustomer.ifsc }
                                if (selectedExistingCustomer.account.isNotBlank() || resolvedCid.isNotBlank()) {
                                    Text(
                                        "Bank A/c: ${selectedExistingCustomer.account.ifBlank { "—" }} · Customer ID: ${resolvedCid.ifBlank { "—" }}",
                                        fontSize = 10.sp,
                                        color = Slate500
                                    )
                                }
                                if (selectedExistingCustomer.nominee.isNotBlank()) {
                                    Text(
                                        "Nominee: ${selectedExistingCustomer.nominee}${if (selectedExistingCustomer.nomineeRelation.isNotBlank()) " (${selectedExistingCustomer.nomineeRelation})" else ""}",
                                        fontSize = 10.sp,
                                        color = Slate500
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Section 1b: Credentials & Nominee
        Surface(
            color = Slate50,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, CardBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Credentials & Nominee", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Navy800)

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = bankCustomerId,
                        onValueChange = { bankCustomerId = it },
                        label = { Text("Customer ID") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                        modifier = Modifier.weight(1f).testTag("loan_bank_customer_id_input"),
                        shape = RoundedCornerShape(10.dp),
                        colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = Color.White, unfocusedContainerColor = Color.White)
                    )
                    OutlinedTextField(
                        value = altMobile,
                        onValueChange = { altMobile = it },
                        label = { Text("Alt. Mobile No.") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        modifier = Modifier.weight(1f).testTag("loan_alt_mobile_input"),
                        shape = RoundedCornerShape(10.dp),
                        colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = Color.White, unfocusedContainerColor = Color.White)
                    )
                }

                OutlinedTextField(
                    value = nominee,
                    onValueChange = { nominee = it },
                    label = { Text("Nominee") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                    modifier = Modifier.fillMaxWidth().testTag("loan_nominee_input"),
                    shape = RoundedCornerShape(10.dp),
                    colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = Color.White, unfocusedContainerColor = Color.White)
                )

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    NomineeRelationDropdown(
                        selectedRelation = nomineeRelation,
                        onRelationSelected = { nomineeRelation = it },
                        modifier = Modifier.weight(1.35f),
                        testTagName = "loan_nominee_relation_input"
                    )
                    OutlinedTextField(
                        value = nomineeAge,
                        onValueChange = { nomineeAge = it },
                        label = { Text("Nominee Age") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(0.65f).testTag("loan_nominee_age_input"),
                        shape = RoundedCornerShape(10.dp),
                        colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = Color.White, unfocusedContainerColor = Color.White)
                    )
                }
            }
        }

        // Section 2: Loan & Fee Details
        Surface(
            color = Slate50,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, CardBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Loan & Appraiser Charge", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Navy800)

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = ledger,
                        onValueChange = {
                            ledger = it
                            if (validationError.isNotBlank()) validationError = ""
                        },
                        label = { Text("Ledger / App No. *") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                        modifier = Modifier.weight(1f).testTag("loan_ledger_input"),
                        shape = RoundedCornerShape(10.dp),
                        colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = Color.White, unfocusedContainerColor = Color.White)
                    )

                    OutlinedTextField(
                        value = amountStr,
                        onValueChange = { input ->
                            amountStr = input
                            if (!chargeManuallyEdited && !isBankStaff) {
                                val amt = input.toDoubleOrNull() ?: 0.0
                                val autoFee = BusinessLogic.calculateAppraisalFee(amt, settings)
                                chargeStr = if (amt > 0) autoFee.toInt().toString() else ""
                            }
                            if (validationError.isNotBlank()) validationError = ""
                        },
                        label = { Text("Loan Amount (₹) *") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f).testTag("loan_amount_input"),
                        shape = RoundedCornerShape(10.dp),
                        colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = Color.White, unfocusedContainerColor = Color.White)
                    )
                }

                OutlinedTextField(
                    value = loanAccountNumber,
                    onValueChange = { loanAccountNumber = it },
                    label = { Text("Loan Account Number") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                    modifier = Modifier.fillMaxWidth().testTag("loan_account_number_input"),
                    shape = RoundedCornerShape(10.dp),
                    colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = Color.White, unfocusedContainerColor = Color.White)
                )

                Surface(
                    color = Color.White,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, CardBorder),
                    modifier = Modifier.fillMaxWidth().testTag("loan_type_toggle")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Loan Type",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = Navy800
                        )
                        Surface(
                            color = Slate100,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, CardBorder)
                        ) {
                            Row(
                                modifier = Modifier.padding(3.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                listOf("PA" to Teal600, "PF" to Indigo600).forEach { (option, activeColor) ->
                                    val selected = loanType == option
                                    Surface(
                                        color = if (selected) activeColor else Color.Transparent,
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable { loanType = option }
                                            .defaultMinSize(minWidth = 56.dp, minHeight = 36.dp)
                                            .testTag("loan_type_${option.lowercase()}")
                                    ) {
                                        Box(
                                            contentAlignment = Alignment.Center,
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                                        ) {
                                            Text(
                                                text = option,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.ExtraBold,
                                                color = if (selected) Color.White else Slate600
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Surface(
                    color = if (isBankStaff) Amber50 else Color.White,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, if (isBankStaff) Gold400.copy(alpha = 0.6f) else CardBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                text = "Bank Staff Loan",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = Navy800
                            )
                            Text(
                                text = if (isBankStaff) {
                                    "Enabled: Appraiser charge locked to ₹0 and excluded from income calculations."
                                } else {
                                    "Toggle ON if borrower is bank staff (₹0 charge)."
                                },
                                fontSize = 10.sp,
                                color = if (isBankStaff) Gold700 else Slate500
                            )
                        }
                        Switch(
                            checked = isBankStaff,
                            onCheckedChange = { checked ->
                                isBankStaff = checked
                                if (checked) {
                                    chargeStr = "0"
                                } else {
                                    chargeManuallyEdited = false
                                    val autoFee = BusinessLogic.calculateAppraisalFee(amount, settings)
                                    chargeStr = if (amount > 0) autoFee.toInt().toString() else ""
                                }
                            },
                            modifier = Modifier.testTag("loan_bank_staff_switch")
                        )
                    }
                }

                OutlinedTextField(
                    value = if (isBankStaff) "0" else chargeStr,
                    onValueChange = {
                        chargeStr = it
                        chargeManuallyEdited = true
                    },
                    enabled = !isBankStaff,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    label = { Text("Appraiser Charge (₹)") },
                    supportingText = {
                        Text(
                            text = if (isBankStaff) {
                                "₹0 — Bank Staff Loan"
                            } else {
                                "Auto-calculated: ${BusinessLogic.formatInr(BusinessLogic.calculateAppraisalFee(amount, settings))}"
                            },
                            fontSize = 10.sp,
                            color = Slate500
                        )
                    },
                    trailingIcon = {
                        if (!isBankStaff && chargeManuallyEdited) {
                            TextButton(
                                onClick = {
                                    chargeManuallyEdited = false
                                    val autoFee = BusinessLogic.calculateAppraisalFee(amount, settings)
                                    chargeStr = if (amount > 0) autoFee.toInt().toString() else ""
                                }
                            ) {
                                Text("Auto", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Navy900)
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().testTag("loan_charge_input"),
                    shape = RoundedCornerShape(10.dp),
                    colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = Color.White, unfocusedContainerColor = Color.White)
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        value = dateStr,
                        onValueChange = { nextDate ->
                            dateStr = nextDate
                            if (!renewalManuallyEdited) {
                                BusinessLogic.parseDateOrNull(nextDate)?.let { parsed ->
                                    renewalStr = parsed.plusDays(365).format(DateTimeFormatter.ISO_LOCAL_DATE)
                                }
                            }
                        },
                        label = { Text("Loan Date") },
                        singleLine = true,
                        trailingIcon = {
                            IconButton(onClick = { activeDatePickerTarget = "loan" }) {
                                Icon(Icons.Default.CalendarMonth, contentDescription = "Pick loan date", tint = Navy800, modifier = Modifier.size(18.dp))
                            }
                        },
                        modifier = Modifier.weight(1f).testTag("loan_date_input"),
                        shape = RoundedCornerShape(10.dp),
                        colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = Color.White, unfocusedContainerColor = Color.White)
                    )
                    OutlinedTextField(
                        value = renewalStr,
                        onValueChange = {
                            renewalStr = it
                            renewalManuallyEdited = true
                        },
                        label = { Text("Renewal Due Date") },
                        singleLine = true,
                        trailingIcon = {
                            IconButton(onClick = { activeDatePickerTarget = "renewal" }) {
                                Icon(Icons.Default.CalendarMonth, contentDescription = "Pick renewal due date", tint = Navy800, modifier = Modifier.size(18.dp))
                            }
                        },
                        modifier = Modifier.weight(1f).testTag("loan_renewal_date_input"),
                        shape = RoundedCornerShape(10.dp),
                        colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = Color.White, unfocusedContainerColor = Color.White)
                    )
                }

                if (isSundayDate) {
                    Surface(
                        color = Amber50,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, Gold400.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Sunday loan date: counted in monthly/annual totals (excluded from Mon–Sat weekly bar chart).",
                            fontSize = 10.sp,
                            color = Gold700,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(8.dp)
                        )
                    }
                }
            }
        }

        // Section 3: Gold & Application Photographs
        Surface(
            color = Slate50,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, CardBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Loan Photographs", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Navy800)

                LoanPhotoPickerBlock(
                    title = "Gold / Jewel Photograph",
                    selectedUri = goldPhotoUri,
                    savedPhoto = activeSavedGold,
                    onChooseGallery = {
                        pickGoldLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                    onTakeCamera = { launchCamera("gold") },
                    onRemove = {
                        goldPhotoUri = null
                        initialGoldPhoto?.let { removedPhotoIds = removedPhotoIds + it.id }
                    },
                    onLoadDrivePhoto = onLoadDrivePhoto
                )

                LoanPhotoPickerBlock(
                    title = "Application Photograph",
                    selectedUri = appPhotoUri,
                    savedPhoto = activeSavedApp,
                    onChooseGallery = {
                        pickAppLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                    onTakeCamera = { launchCamera("application") },
                    onRemove = {
                        appPhotoUri = null
                        initialAppPhoto?.let { removedPhotoIds = removedPhotoIds + it.id }
                    },
                    onLoadDrivePhoto = onLoadDrivePhoto
                )
            }
        }

        // Section 4: Notes
        OutlinedTextField(
            value = notes,
            onValueChange = { notes = it },
            label = { Text("Notes") },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            modifier = Modifier.fillMaxWidth().testTag("loan_notes_input"),
            shape = RoundedCornerShape(10.dp),
            minLines = 2
        )
    }
}

@Composable
private fun LoanPhotoPickerBlock(
    title: String,
    selectedUri: Uri?,
    savedPhoto: LoanPhoto?,
    onChooseGallery: () -> Unit,
    onTakeCamera: () -> Unit,
    onRemove: () -> Unit,
    onLoadDrivePhoto: (suspend (LoanPhoto) -> Boolean)? = null
) {
    val scope = rememberCoroutineScope()
    val savedBmp = remember(savedPhoto?.dataUrl) { savedPhoto?.let { decodeDataUrlBitmap(it.dataUrl) } }
    val hasPhoto = selectedUri != null || savedPhoto != null
    var loadingDrive by remember(savedPhoto?.id) { mutableStateOf(false) }

    Surface(
        color = Color.White,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, CardBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(title, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Navy800)
                if (selectedUri != null) {
                    Text("New Capture", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Gold700)
                } else if (savedPhoto != null) {
                    Text(
                        if (savedBmp != null) "Saved" else "Stored in Drive",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (savedBmp != null) Emerald600 else Indigo600
                    )
                }
            }

            if (selectedUri != null) {
                AsyncImage(
                    model = selectedUri,
                    contentDescription = title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(120.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .border(1.dp, CardBorder, RoundedCornerShape(8.dp))
                )
            } else if (savedPhoto != null) {
                if (savedBmp != null) {
                    Image(
                        bitmap = savedBmp.asImageBitmap(),
                        contentDescription = title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(120.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .border(1.dp, CardBorder, RoundedCornerShape(8.dp))
                    )
                } else if (savedPhoto.cloudUrl.isNotBlank()) {
                    Surface(
                        color = Indigo50.copy(alpha = 0.7f),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, Indigo600.copy(alpha = 0.25f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(92.dp)
                    ) {
                        Column(
                            modifier = Modifier.fillMaxSize().padding(8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            if (loadingDrive) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = Indigo600)
                                Spacer(modifier = Modifier.height(4.dp))
                                Text("Loading from Google Drive...", fontSize = 10.sp, color = Navy800)
                            } else {
                                Icon(Icons.Default.CloudDownload, contentDescription = null, tint = Indigo600, modifier = Modifier.size(20.dp))
                                Spacer(modifier = Modifier.height(4.dp))
                                Text("Photo stored in Google Drive", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = Navy800)
                                if (onLoadDrivePhoto != null) {
                                    TextButton(
                                        onClick = {
                                            scope.launch {
                                                loadingDrive = true
                                                onLoadDrivePhoto(savedPhoto)
                                                loadingDrive = false
                                            }
                                        },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                        modifier = Modifier.height(26.dp)
                                    ) {
                                        Text("Load Preview", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Indigo600)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(
                    onClick = onTakeCamera,
                    modifier = Modifier.weight(1f).height(36.dp),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)
                ) {
                    Icon(Icons.Default.AddAPhoto, contentDescription = null, modifier = Modifier.size(13.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(if (hasPhoto) "Retake" else "Camera", fontSize = 10.sp)
                }
                OutlinedButton(
                    onClick = onChooseGallery,
                    modifier = Modifier.weight(1f).height(36.dp),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)
                ) {
                    Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(13.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(if (hasPhoto) "Replace" else "Choose File", fontSize = 10.sp)
                }
                if (hasPhoto) {
                    OutlinedButton(
                        onClick = onRemove,
                        modifier = Modifier.height(36.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text("Remove", fontSize = 10.sp, color = Rose600)
                    }
                }
            }
        }
    }
}

@Composable
fun LoanDetailDialog(
    loan: Loan,
    customer: Customer?,
    photos: List<LoanPhoto>,
    settings: Settings,
    onDismiss: () -> Unit,
    onEditLoan: () -> Unit,
    onDeleteLoan: () -> Unit = {},
    onLoadDrivePhoto: (suspend (LoanPhoto) -> Boolean)? = null
) {
    val todayStr = remember { LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE) }
    val loanState = remember(loan, todayStr) { BusinessLogic.getLoanRenewalState(loan, todayStr) }
    val allIds = remember(loan) { (loan.imageIds + loan.previousImageIds).toSet() }
    val loanPhotos = remember(allIds, photos, loan.id) {
        photos.filter { it.id in allIds || it.loanId == loan.id }.distinctBy { it.id }
    }
    var enlargedPhotoId by remember { mutableStateOf<String?>(null) }
    val enlargedPhoto = remember(enlargedPhotoId, photos) {
        enlargedPhotoId?.let { id -> photos.find { it.id == id } }
    }

    if (enlargedPhoto != null) {
        PhotoLightboxDialog(
            photo = enlargedPhoto,
            onDismiss = { enlargedPhotoId = null },
            onLoadDrivePhoto = onLoadDrivePhoto
        )
    }

    GoldDeskAlertDialog(
        onDismissRequest = onDismiss,
        secureScreen = true,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Gold Loan: ${loan.ledger}", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Navy800, modifier = Modifier.weight(1f))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    val normType = BusinessLogic.normalizeLoanType(loan.loanType)
                    if (normType.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (normType == "PA") Teal50 else Indigo50
                        ) {
                            Text(
                                text = normType,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = if (normType == "PA") Teal600 else Indigo600,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (loanState == "Overdue") Rose50 else Teal50
                    ) {
                        Text(
                            text = loanState,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (loanState == "Overdue") Rose600 else Teal600,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    "Borrower: ${customer?.name ?: "Unlinked / Deleted Profile"} · ${customer?.mobile?.ifBlank { "No mobile" } ?: "—"}",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Navy800
                )
                if (loan.loanAccountNumber.isNotBlank()) {
                    Text(
                        "Loan A/c No.: ${loan.loanAccountNumber}",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = Slate600
                    )
                }
                val resolvedCustomerId = loan.bankCustomerId.ifBlank {
                    customer?.bankCustomerId?.ifBlank { customer.ifsc }.orEmpty()
                }
                val resolvedAltMobile = loan.altMobile.ifBlank { customer?.altMobile.orEmpty() }
                val resolvedNominee = loan.nominee.ifBlank { customer?.nominee.orEmpty() }
                val resolvedNomineeRelation = loan.nomineeRelation.ifBlank { customer?.nomineeRelation.orEmpty() }
                val resolvedNomineeAge = loan.nomineeAge.ifBlank { customer?.nomineeAge.orEmpty() }

                if (resolvedCustomerId.isNotBlank() || resolvedAltMobile.isNotBlank() ||
                    resolvedNominee.isNotBlank() || resolvedNomineeRelation.isNotBlank() || resolvedNomineeAge.isNotBlank()
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Slate50,
                        border = BorderStroke(1.dp, CardBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            if (resolvedCustomerId.isNotBlank()) {
                                Text("Customer ID: $resolvedCustomerId", fontSize = 11.sp, color = Navy800, fontWeight = FontWeight.Medium)
                            }
                            if (resolvedAltMobile.isNotBlank()) {
                                Text("Alt. Mobile: $resolvedAltMobile", fontSize = 11.sp, color = Slate600)
                            }
                            if (resolvedNominee.isNotBlank() || resolvedNomineeRelation.isNotBlank() || resolvedNomineeAge.isNotBlank()) {
                                val relAge = listOfNotNull(
                                    resolvedNomineeRelation.takeIf { it.isNotBlank() },
                                    resolvedNomineeAge.takeIf { it.isNotBlank() }?.let { "Age $it" }
                                ).joinToString(", ")
                                val nomineeText = buildString {
                                    append(resolvedNominee.ifBlank { "—" })
                                    if (relAge.isNotBlank()) append(" ($relAge)")
                                }
                                Text("Nominee: $nomineeText", fontSize = 11.sp, color = Slate600)
                            }
                        }
                    }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatMiniTile("Loan Amount", BusinessLogic.formatInr(loan.amount), Modifier.weight(1f))
                    StatMiniTile("Appraiser Charge", BusinessLogic.formatInr(loan.charge), Modifier.weight(1f))
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatMiniTile("Loan Date", BusinessLogic.formatDateDisplay(loan.date), Modifier.weight(1f))
                    StatMiniTile("Renewal Due", BusinessLogic.formatDateDisplay(loan.renewal), Modifier.weight(1f))
                }

                // Income Split Calculation Card
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Emerald50.copy(alpha = 0.45f),
                    border = BorderStroke(1.dp, Emerald500.copy(alpha = 0.25f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "Income Split Calculation (100% Pool = ${BusinessLogic.formatInr(loan.charge)})",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = Navy800
                        )
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            StatMiniTile(
                                "${settings.appraiser1Name} (${formatSplitPct(settings.split1)}%)",
                                BusinessLogic.formatInr(loan.alloc.a1),
                                Modifier.weight(1f)
                            )
                            StatMiniTile(
                                "${settings.appraiser2Name} (${formatSplitPct(settings.split2)}%)",
                                BusinessLogic.formatInr(loan.alloc.a2),
                                Modifier.weight(1f)
                            )
                            StatMiniTile(
                                "${settings.helperName} (${formatSplitPct(settings.splitHelper)}%)",
                                BusinessLogic.formatInr(loan.alloc.helper),
                                Modifier.weight(1f)
                            )
                        }
                        Text(
                            "* Note: Both appraisers bear ${settings.helperName}'s ${BusinessLogic.formatInr(loan.alloc.helper)} equally (${BusinessLogic.formatInr(loan.alloc.helper / 2.0)} each). Partial and full payouts are logged in the Settlement page.",
                            fontSize = 10.sp,
                            color = Slate600
                        )
                    }
                }

                if (loan.notes.isNotBlank()) {
                    Surface(
                        color = Slate50,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, CardBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Notes: ${loan.notes}", fontSize = 11.sp, color = Slate600, modifier = Modifier.padding(8.dp))
                    }
                }

                if (loanPhotos.isNotEmpty()) {
                    Text(
                        "Attached Appraisal Photos (${loanPhotos.size})",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = Navy800
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        loanPhotos.forEach { photo ->
                            PhotoThumbnailCard(photo = photo, onClick = { enlargedPhotoId = photo.id })
                        }
                    }
                }

                if (loan.renewalHistory.isNotEmpty()) {
                    Text("Audit History Log", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Slate500)
                    loan.renewalHistory.forEach { h ->
                        Text(
                            "• ${BusinessLogic.formatDateDisplay(h.date)}: ${h.action} ${if (!h.note.isNullOrBlank()) "(${h.note})" else ""}",
                            fontSize = 10.sp,
                            color = Slate500
                        )
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onDeleteLoan,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Rose600),
                    border = BorderStroke(1.dp, Rose500.copy(alpha = 0.45f)),
                    modifier = Modifier.testTag("detail_delete_loan_button")
                ) {
                    Text("Delete")
                }
                Button(onClick = onEditLoan, colors = ButtonDefaults.buttonColors(containerColor = Navy900)) {
                    Text("✎ Edit Loan")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

@Composable
fun DeleteLoanConfirmDialog(
    impact: LoanDeleteImpact,
    settings: Settings,
    onDismiss: () -> Unit,
    onConfirmDelete: () -> Unit
) {
    val a2Overpaid = (impact.currentA2Paid - impact.remainingA2AccruedAfterDelete).coerceAtLeast(0.0)
    val hA1Overpaid = (impact.currentHelperA1Paid - impact.remainingHelperA1AccruedAfterDelete).coerceAtLeast(0.0)

    GoldDeskAlertDialog(
        onDismissRequest = onDismiss,
        secureScreen = true,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.Warning, contentDescription = null, tint = Rose600, modifier = Modifier.size(22.dp))
                Text("Delete Gold Loan Record", fontWeight = FontWeight.Bold, color = Navy900, fontSize = 17.sp)
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    color = Slate50,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, CardBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            "Ledger: ${impact.loan.ledger} (${impact.loan.renewalStatus})",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = Navy900
                        )
                        Text(
                            "Borrower: ${impact.customer?.name ?: "Unlinked"} · Loan Amount: ${BusinessLogic.formatInr(impact.loan.amount)}",
                            fontSize = 11.sp,
                            color = Slate600
                        )
                        Text(
                            "Appraiser Charge: ${BusinessLogic.formatInr(impact.loan.charge)}",
                            fontSize = 11.sp,
                            color = Slate600
                        )
                    }
                }

                if (impact.predecessorLoan != null || impact.successorLoan != null) {
                    Surface(
                        color = Amber50,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, Gold400.copy(alpha = 0.6f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text("Linked Renewal Chain", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Gold700)
                            if (impact.predecessorLoan != null) {
                                Text(
                                    "• Renewed from Ledger ${impact.predecessorLoan.ledger} — that older loan will NOT be deleted and its renewal link will be safely cleared.",
                                    fontSize = 10.sp,
                                    color = Navy800
                                )
                            }
                            if (impact.successorLoan != null) {
                                Text(
                                    "• Renewed to Ledger ${impact.successorLoan.ledger} — that newer loan will NOT be deleted and its link will be safely updated.",
                                    fontSize = 10.sp,
                                    color = Navy800
                                )
                            }
                        }
                    }
                }

                if (impact.exclusivePhotos.isNotEmpty() || impact.sharedPhotoCount > 0) {
                    Text(
                        text = buildString {
                            if (impact.exclusivePhotos.isNotEmpty()) {
                                append("• ${impact.exclusivePhotos.size} exclusive loan photo(s) will be removed.")
                            }
                            if (impact.sharedPhotoCount > 0) {
                                if (isNotEmpty()) append("\n")
                                append("• ${impact.sharedPhotoCount} photo(s) shared with linked renewals will remain preserved.")
                            }
                        },
                        fontSize = 11.sp,
                        color = Slate600
                    )
                }

                if (impact.a2AccruedReduction > 0 || impact.helperA1AccruedReduction > 0) {
                    Surface(
                        color = Rose50,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, Rose500.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Settlement & Payment Impact", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Rose600)
                            Text(
                                "• ${settings.appraiser2Name} accrued share drops by ${BusinessLogic.formatInr(impact.a2AccruedReduction)}" +
                                    if (a2Overpaid > 0) " (${BusinessLogic.formatInr(a2Overpaid)} paid becomes advance)" else "",
                                fontSize = 10.sp,
                                color = Navy800
                            )
                            Text(
                                "• ${settings.helperName} (from ${settings.appraiser1Name}) drops by ${BusinessLogic.formatInr(impact.helperA1AccruedReduction)}" +
                                    if (hA1Overpaid > 0) " (${BusinessLogic.formatInr(hA1Overpaid)} paid becomes advance)" else "",
                                fontSize = 10.sp,
                                color = Navy800
                            )
                            Text(
                                "• Existing recorded settlement payments are preserved in Settlements history (never silently deleted).",
                                fontSize = 10.sp,
                                color = Slate600
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirmDelete,
                colors = ButtonDefaults.buttonColors(containerColor = Rose600),
                modifier = Modifier.testTag("confirm_delete_loan_button")
            ) {
                Text("Delete Gold Loan")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun StatMiniTile(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = Color.White,
        border = BorderStroke(1.dp, CardBorder)
    ) {
        Column(modifier = Modifier.padding(8.dp)) {
            Text(label, fontSize = 9.sp, color = MutedText, maxLines = 1)
            Text(value, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Navy800, maxLines = 1)
        }
    }
}

private fun formatSplitPct(pct: Double): String {
    return if (pct == pct.toLong().toDouble()) pct.toLong().toString() else pct.toString()
}
