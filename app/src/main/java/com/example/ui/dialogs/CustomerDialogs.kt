package com.example.ui.dialogs

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddAPhoto
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Share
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import com.example.data.PosterGenerator
import com.example.model.*
import com.example.security.InputValidator
import com.example.ui.components.GoldDeskAlertDialog
import com.example.ui.components.GoldDeskFormDialog
import com.example.ui.components.NomineeRelationDropdown
import com.example.ui.components.decodeDataUrlBytes
import com.example.ui.components.rememberDecodedDataUrlBitmap
import com.example.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter

@Composable
fun CustomerDialog(
    customer: Customer?,
    existingPhotos: List<LoanPhoto> = emptyList(),
    existingCustomers: List<Customer> = emptyList(),
    onOpenExistingCustomer: (Customer) -> Unit = {},
    onDismiss: () -> Unit,
    onSave: (
        customer: Customer,
        newCustomerPhotoUri: Uri?,
        removeExistingPhoto: Boolean,
        newKycUris: List<Uri>,
        removedKycPhotoIds: List<String>
    ) -> Unit
) {
    val context = LocalContext.current

    var name by remember(customer?.id) { mutableStateOf(customer?.name ?: "") }
    var mobile by remember(customer?.id) { mutableStateOf(customer?.mobile ?: "") }
    var altMobile by remember(customer?.id) { mutableStateOf(customer?.altMobile ?: "") }
    var address by remember(customer?.id) { mutableStateOf(customer?.address ?: "") }
    var aadhaar by remember(customer?.id) { mutableStateOf(customer?.aadhaar ?: "") }
    var otherId by remember(customer?.id) { mutableStateOf(customer?.otherId ?: "") }
    var account by remember(customer?.id) { mutableStateOf(customer?.account ?: "") }
    var bankCustomerId by remember(customer?.id) {
        mutableStateOf(customer?.let { it.bankCustomerId.ifBlank { it.ifsc } } ?: "")
    }
    var nominee by remember(customer?.id) { mutableStateOf(customer?.nominee ?: "") }
    var nomineeRelation by remember(customer?.id) { mutableStateOf(customer?.nomineeRelation ?: "") }
    var nomineeAge by remember(customer?.id) { mutableStateOf(customer?.nomineeAge ?: "") }
    var validationError by remember { mutableStateOf("") }
    var pendingDuplicateSaveCustomer by remember { mutableStateOf<Customer?>(null) }

    val duplicateMatches = remember(
        customer?.id,
        mobile,
        aadhaar,
        otherId,
        account,
        bankCustomerId,
        existingCustomers
    ) {
        BusinessLogic.findCustomerDuplicates(
            BusinessLogic.CustomerDuplicateDraft(
                id = customer?.id,
                mobile = mobile,
                aadhaar = aadhaar,
                otherId = otherId,
                account = account,
                bankCustomerId = bankCustomerId
            ),
            existingCustomers
        )
    }

    val existingPortrait = remember(customer, existingPhotos) {
        if (customer == null) null else {
            existingPhotos.find { it.id == customer.photoId }
                ?: existingPhotos.find { it.customerId == customer.id && it.type == "customer_photo" }
        }
    }
    var newCustomerPhotoUri by remember { mutableStateOf<Uri?>(null) }
    var removeExistingPhoto by remember { mutableStateOf(false) }

    val existingKycAttachments = remember(customer, existingPhotos) {
        if (customer == null) emptyList() else {
            existingPhotos.filter {
                it.id in customer.kycPhotoIds || (it.customerId == customer.id && it.type == "customer_kyc")
            }.distinctBy { it.id }
        }
    }
    var removedKycIds by remember { mutableStateOf(setOf<String>()) }
    var newKycUris by remember { mutableStateOf(listOf<Uri>()) }
    var tempCameraTarget by remember { mutableStateOf<Pair<String, Uri>?>(null) }

    val pickPortraitLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            newCustomerPhotoUri = uri
            removeExistingPhoto = false
        }
    }

    val pickKycImageLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null && uri !in newKycUris) {
            newKycUris = newKycUris + uri
        }
    }

    val pickKycDocumentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null && uri !in newKycUris) {
            newKycUris = newKycUris + uri
        }
    }

    val takePictureLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        val target = tempCameraTarget
        if (success && target != null) {
            if (target.first == "portrait") {
                newCustomerPhotoUri = target.second
                removeExistingPhoto = false
            } else {
                newKycUris = newKycUris + target.second
            }
        }
    }

    fun launchCamera(targetType: String) {
        val dir = File(context.cacheDir, "camera_captures").apply { if (!exists()) mkdirs() }
        val file = File(dir, "cust_${targetType}_${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        tempCameraTarget = targetType to uri
        takePictureLauncher.launch(uri)
    }

    val visibleExistingKyc = existingKycAttachments.filter { it.id !in removedKycIds }
    val hasActivePortrait = newCustomerPhotoUri != null || (!removeExistingPhoto && existingPortrait != null)

    val hasPendingMobileWarning = pendingDuplicateSaveCustomer != null &&
        !InputValidator.isValidMobile(pendingDuplicateSaveCustomer!!.mobile, required = true)

    if (pendingDuplicateSaveCustomer != null && (duplicateMatches.isNotEmpty() || hasPendingMobileWarning)) {
        val hasPrimaryMobileConflict = hasPendingMobileWarning || duplicateMatches.any { it.blocksSave }
        GoldDeskAlertDialog(
            onDismissRequest = { pendingDuplicateSaveCustomer = null },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(
                        Icons.Default.Warning,
                        contentDescription = null,
                        tint = if (hasPrimaryMobileConflict) Rose600 else Gold700,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        if (hasPrimaryMobileConflict) "Mobile Number Notice" else "Matching Customer Information",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = Navy800
                    )
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (hasPendingMobileWarning) {
                        Surface(
                            color = Rose50,
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, Rose500.copy(alpha = 0.55f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                "Primary Mobile Number appears to contain multiple or non-standard numbers (${pendingDuplicateSaveCustomer?.mobile.orEmpty()}). It is recommended to enter one number here and use Alternative Mobile Number for extra numbers — or tap Continue & Save to proceed anyway.",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = Rose600,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                    if (duplicateMatches.isNotEmpty()) {
                        Text(
                            if (duplicateMatches.any { it.blocksSave }) {
                                "This primary Mobile Number already matches an existing customer record (${duplicateMatches.size} match). Records stay separate and will never be merged — you can open an existing profile or continue anyway."
                            } else {
                                "The entered identifying details match ${duplicateMatches.size} existing customer record(s). Records remain completely separate and will never be merged or overwritten."
                            },
                            fontSize = 12.sp,
                            color = Slate600
                        )
                        duplicateMatches.forEach { match ->
                            val custId = BusinessLogic.displayCustomerId(match.customer)
                            Surface(
                                color = if (match.blocksSave) Rose50 else Amber50,
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, (if (match.blocksSave) Rose500 else Gold400).copy(alpha = 0.55f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(match.customer.name, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Navy800)
                                        Text("ID: $custId", fontSize = 10.sp, color = Slate600)
                                        Text(
                                            "Matched: ${match.matchedFields.joinToString(", ")}",
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (match.blocksSave) Rose600 else Gold700
                                        )
                                    }
                                    TextButton(
                                        onClick = {
                                            pendingDuplicateSaveCustomer = null
                                            onOpenExistingCustomer(match.customer)
                                        },
                                        modifier = Modifier.minimumInteractiveComponentSize()
                                    ) {
                                        Text("Open Profile", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Navy900)
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val toSave = pendingDuplicateSaveCustomer ?: return@Button
                        pendingDuplicateSaveCustomer = null
                        onSave(
                            toSave,
                            newCustomerPhotoUri,
                            removeExistingPhoto,
                            newKycUris,
                            removedKycIds.toList()
                        )
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Navy900),
                    modifier = Modifier.testTag("confirm_save_separate_customer")
                ) {
                    Text("Continue & Save", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDuplicateSaveCustomer = null }) {
                    Text("Go Back")
                }
            }
        )
    }

    GoldDeskFormDialog(
        title = if (customer == null) "Add Customer Profile" else "Edit Customer Profile",
        subtitle = if (customer == null) {
            "Create a complete borrower & KYC profile linked across all gold loans."
        } else {
            "Updating borrower profile"
        },
        badgeText = null,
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
                    val cleanName = InputValidator.sanitizeText(name, maxLength = 120)
                    val cleanMobile = InputValidator.sanitizeText(mobile, maxLength = 40)
                    val cleanAltMobile = InputValidator.sanitizeText(altMobile, maxLength = 80)
                    val cleanAddress = InputValidator.sanitizeText(address, maxLength = 300, allowNewlines = true)
                    val cleanAadhaar = InputValidator.sanitizeText(aadhaar, maxLength = 24)
                    val cleanOtherId = InputValidator.sanitizeText(otherId, maxLength = 60).uppercase()
                    val cleanAccount = InputValidator.sanitizeText(account, maxLength = 40)
                    val cleanBankCustId = InputValidator.sanitizeText(bankCustomerId, maxLength = 40).uppercase()
                    val cleanNominee = InputValidator.sanitizeText(nominee, maxLength = 120)
                    val cleanNomineeRel = InputValidator.sanitizeText(nomineeRelation, maxLength = 60)
                    val cleanNomineeAge = InputValidator.sanitizeText(nomineeAge, maxLength = 10)

                    when {
                        cleanName.isBlank() || cleanMobile.isBlank() || cleanAddress.isBlank() -> {
                            validationError = "Full Name, Mobile Number, and Full Address are required."
                            return@Button
                        }
                        !InputValidator.isValidOptionalAadhaar(cleanAadhaar) -> {
                            validationError = "Aadhaar Number must contain 12 digits or be left blank."
                            return@Button
                        }
                        !InputValidator.isValidOptionalAge(cleanNomineeAge) -> {
                            validationError = "Nominee Age must be a whole number between 1 and 120."
                            return@Button
                        }
                    }

                    val updated = (customer ?: Customer()).copy(
                        name = cleanName,
                        mobile = cleanMobile,
                        altMobile = cleanAltMobile,
                        address = cleanAddress,
                        aadhaar = cleanAadhaar,
                        otherId = cleanOtherId,
                        account = cleanAccount,
                        ifsc = "",
                        bankCustomerId = cleanBankCustId,
                        nominee = cleanNominee,
                        nomineeRelation = cleanNomineeRel,
                        nomineeAge = cleanNomineeAge,
                        photoId = if (removeExistingPhoto) "" else (customer?.photoId ?: existingPortrait?.id ?: ""),
                        kycPhotoIds = visibleExistingKyc.map { it.id }
                    )
                    val needsMobileFormatConfirm = !InputValidator.isValidMobile(cleanMobile, required = true)
                    if (duplicateMatches.isNotEmpty() || needsMobileFormatConfirm) {
                        pendingDuplicateSaveCustomer = updated
                    } else {
                        onSave(
                            updated,
                            newCustomerPhotoUri,
                            removeExistingPhoto,
                            newKycUris,
                            removedKycIds.toList()
                        )
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = Navy900),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("save_customer_submit")
            ) {
                Text(
                    text = if (customer == null) "Save Customer" else "Save Changes",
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

        if (duplicateMatches.isNotEmpty()) {
            DuplicateMatchesWarningCard(
                matches = duplicateMatches,
                onOpenExistingCustomer = onOpenExistingCustomer,
                modifier = Modifier.testTag("customer_duplicate_warning_banner")
            )
        }

        // Section 1: Customer Photograph
        Surface(
            color = Slate50,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, CardBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Customer Photograph", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Navy800)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(68.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.White)
                            .border(1.dp, CardBorder, RoundedCornerShape(12.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        when {
                            newCustomerPhotoUri != null -> AsyncImage(
                                model = newCustomerPhotoUri,
                                contentDescription = "Selected customer photograph",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                            !removeExistingPhoto && existingPortrait != null -> {
                                val bmp = rememberDecodedDataUrlBitmap(existingPortrait.dataUrl, maxDimensionPx = 256, cacheId = existingPortrait.id)
                                if (bmp != null) {
                                    Image(
                                        bitmap = bmp.asImageBitmap(),
                                        contentDescription = "Saved customer photograph",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                } else if (existingPortrait.cloudUrl.isNotBlank()) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Icon(Icons.Default.CloudDone, contentDescription = "Stored in Google Drive", tint = Teal600, modifier = Modifier.size(24.dp))
                                        Text("In Drive", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Teal600)
                                    }
                                } else {
                                    Icon(Icons.Default.Person, contentDescription = null, tint = Slate400, modifier = Modifier.size(32.dp))
                                }
                            }
                            else -> Icon(Icons.Default.Person, contentDescription = null, tint = Slate400, modifier = Modifier.size(32.dp))
                        }
                    }

                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = if (hasActivePortrait) "Customer photo attached" else "Optional borrower portrait photo",
                            fontSize = 11.sp,
                            color = if (hasActivePortrait) Emerald600 else Slate500,
                            fontWeight = FontWeight.SemiBold
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(
                                onClick = { launchCamera("portrait") },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.height(34.dp).testTag("customer_photo_camera_button")
                            ) {
                                Icon(Icons.Default.AddAPhoto, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Camera", fontSize = 11.sp)
                            }
                            OutlinedButton(
                                onClick = {
                                    pickPortraitLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.height(34.dp).testTag("customer_photo_gallery_button")
                            ) {
                                Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Gallery", fontSize = 11.sp)
                            }
                            if (hasActivePortrait) {
                                OutlinedButton(
                                    onClick = {
                                        newCustomerPhotoUri = null
                                        if (existingPortrait != null) removeExistingPhoto = true
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                    modifier = Modifier.height(34.dp).testTag("customer_photo_remove_button")
                                ) {
                                    Text("Remove", fontSize = 11.sp, color = Rose600)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Section 2: Identity & Contact
        Surface(
            color = Slate50,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, CardBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Borrower Identity & Contact", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Navy800)

                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it
                        if (validationError.isNotBlank()) validationError = ""
                    },
                    label = { Text("Full Name *") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth().testTag("customer_name_input"),
                    shape = RoundedCornerShape(10.dp),
                    colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = Color.White, unfocusedContainerColor = Color.White)
                )

                OutlinedTextField(
                    value = mobile,
                    onValueChange = {
                        mobile = it
                        if (validationError.isNotBlank()) validationError = ""
                    },
                    label = { Text("Mobile Number *") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth().testTag("customer_mobile_input"),
                    shape = RoundedCornerShape(10.dp),
                    colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = Color.White, unfocusedContainerColor = Color.White)
                )

                OutlinedTextField(
                    value = altMobile,
                    onValueChange = { altMobile = it },
                    label = { Text("Alternative Mobile Number") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth().testTag("customer_alt_mobile_input"),
                    shape = RoundedCornerShape(10.dp),
                    colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = Color.White, unfocusedContainerColor = Color.White)
                )

                OutlinedTextField(
                    value = address,
                    onValueChange = {
                        address = it
                        if (validationError.isNotBlank()) validationError = ""
                    },
                    label = { Text("Full Address *") },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth().testTag("customer_address_input"),
                    shape = RoundedCornerShape(10.dp),
                    minLines = 2,
                    colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = Color.White, unfocusedContainerColor = Color.White)
                )
            }
        }

        // Section 3: KYC & Identity Numbers
        Surface(
            color = Slate50,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, CardBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("KYC & Identity Numbers", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Navy800)

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = aadhaar,
                        onValueChange = { aadhaar = it },
                        label = { Text("Aadhaar Number") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, autoCorrectEnabled = false),
                        modifier = Modifier.weight(1f).testTag("customer_aadhaar_input"),
                        shape = RoundedCornerShape(10.dp),
                        colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = Color.White, unfocusedContainerColor = Color.White)
                    )
                    OutlinedTextField(
                        value = otherId,
                        onValueChange = { otherId = it.uppercase() },
                        label = { Text("PAN") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false),
                        modifier = Modifier.weight(1f).testTag("customer_other_id_input"),
                        shape = RoundedCornerShape(10.dp),
                        colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = Color.White, unfocusedContainerColor = Color.White)
                    )
                }
            }
        }

        // Section 4: Bank Account & Customer ID
        Surface(
            color = Slate50,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, CardBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Credentials & Bank Details", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Navy800)

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = account,
                        onValueChange = { account = it },
                        label = { Text("Bank Account Number") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, autoCorrectEnabled = false),
                        modifier = Modifier.weight(1f).testTag("customer_account_input"),
                        shape = RoundedCornerShape(10.dp),
                        colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = Color.White, unfocusedContainerColor = Color.White)
                    )
                    OutlinedTextField(
                        value = bankCustomerId,
                        onValueChange = { bankCustomerId = it.uppercase() },
                        label = { Text("Customer ID") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false),
                        modifier = Modifier.weight(1f).testTag("customer_bank_customer_id_input"),
                        shape = RoundedCornerShape(10.dp),
                        colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = Color.White, unfocusedContainerColor = Color.White)
                    )
                }
            }
        }

        // Section 4b: Nominee Details
        Surface(
            color = Slate50,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, CardBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Nominee Details", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Navy800)

                OutlinedTextField(
                    value = nominee,
                    onValueChange = { nominee = it },
                    label = { Text("Nominee") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth().testTag("customer_nominee_input"),
                    shape = RoundedCornerShape(10.dp),
                    colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = Color.White, unfocusedContainerColor = Color.White)
                )

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    NomineeRelationDropdown(
                        selectedRelation = nomineeRelation,
                        onRelationSelected = { nomineeRelation = it },
                        modifier = Modifier.weight(1.35f),
                        testTagName = "customer_nominee_relation_input"
                    )
                    OutlinedTextField(
                        value = nomineeAge,
                        onValueChange = { nomineeAge = it },
                        label = { Text("Nominee Age") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, autoCorrectEnabled = false),
                        modifier = Modifier.weight(0.65f).testTag("customer_nominee_age_input"),
                        shape = RoundedCornerShape(10.dp),
                        colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = Color.White, unfocusedContainerColor = Color.White)
                    )
                }
            }
        }

        // Section 5: KYC Document & ID Attachments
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
                    Column(modifier = Modifier.weight(1f)) {
                        Text("KYC Attachments", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Navy800)
                        Text("Attach Aadhaar, PAN, Voter ID images or PDFs", fontSize = 10.sp, color = Slate500)
                    }
                    Text(
                        text = "${visibleExistingKyc.size + newKycUris.size} file(s)",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = Teal600
                    )
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(
                        onClick = { launchCamera("kyc") },
                        modifier = Modifier.weight(1f).height(36.dp).testTag("customer_kyc_camera_button"),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)
                    ) {
                        Icon(Icons.Default.AddAPhoto, contentDescription = null, modifier = Modifier.size(13.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Camera", fontSize = 10.sp)
                    }
                    OutlinedButton(
                        onClick = {
                            pickKycImageLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        },
                        modifier = Modifier.weight(1f).height(36.dp).testTag("customer_kyc_gallery_button"),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)
                    ) {
                        Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(13.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Photo", fontSize = 10.sp)
                    }
                    OutlinedButton(
                        onClick = {
                            pickKycDocumentLauncher.launch(arrayOf("image/*", "application/pdf"))
                        },
                        modifier = Modifier.weight(1f).height(36.dp).testTag("customer_kyc_doc_button"),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)
                    ) {
                        Icon(Icons.Default.AttachFile, contentDescription = null, modifier = Modifier.size(13.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("PDF / File", fontSize = 10.sp)
                    }
                }

                visibleExistingKyc.forEach { photo ->
                    val isPdf = photo.mimeType == "application/pdf" || photo.dataUrl.startsWith("data:application/pdf")
                    val bmp = rememberDecodedDataUrlBitmap(photo.dataUrl, maxDimensionPx = 160, cacheId = photo.id)
                    Surface(
                        color = Color.White,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, CardBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (bmp != null) {
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = photo.filename,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(40.dp).clip(RoundedCornerShape(6.dp))
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(if (isPdf) Rose50 else Indigo50),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        Icons.Default.Description,
                                        contentDescription = null,
                                        tint = if (isPdf) Rose600 else Indigo600,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = photo.filename.ifBlank { photo.id },
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Navy800,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (isPdf) "Saved KYC PDF" else "Saved KYC Photo",
                                    fontSize = 9.sp,
                                    color = Emerald600
                                )
                            }
                            IconButton(
                                onClick = { removedKycIds = removedKycIds + photo.id },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = "Remove KYC attachment", tint = Rose500, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }

                newKycUris.forEach { uri ->
                    val isPdf = remember(uri) {
                        val mime = context.contentResolver.getType(uri)?.lowercase().orEmpty()
                        mime == "application/pdf" || (uri.lastPathSegment ?: "").lowercase().endsWith(".pdf")
                    }
                    Surface(
                        color = Color.White,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, Emerald500.copy(alpha = 0.4f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (!isPdf) {
                                AsyncImage(
                                    model = uri,
                                    contentDescription = "Queued KYC attachment",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(40.dp).clip(RoundedCornerShape(6.dp))
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(Rose50),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.Default.Description, contentDescription = null, tint = Rose600, modifier = Modifier.size(20.dp))
                                }
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = uri.lastPathSegment?.substringAfterLast('/') ?: "KYC File",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Navy800,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text("Ready to upload", fontSize = 9.sp, color = Gold700, fontWeight = FontWeight.SemiBold)
                            }
                            IconButton(
                                onClick = { newKycUris = newKycUris.filter { it != uri } },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = "Remove queued KYC file", tint = Rose500, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun DuplicateMatchesWarningCard(
    matches: List<BusinessLogic.CustomerDuplicateMatch>,
    onOpenExistingCustomer: (Customer) -> Unit,
    modifier: Modifier = Modifier
) {
    val hasPrimaryBlock = matches.any { it.blocksSave }
    Surface(
        color = if (hasPrimaryBlock) Rose50 else Amber50,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, if (hasPrimaryBlock) Rose500.copy(alpha = 0.65f) else Gold400.copy(alpha = 0.7f)),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Default.Warning, contentDescription = null, tint = if (hasPrimaryBlock) Rose600 else Gold700, modifier = Modifier.size(16.dp))
                Text(
                    text = if (hasPrimaryBlock) {
                        "Duplicate Mobile Number Notice"
                    } else {
                        "Possible Matching Customer${if (matches.size > 1) "s (${matches.size})" else ""}"
                    },
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (hasPrimaryBlock) Rose600 else Gold700
                )
            }
            Text(
                text = if (hasPrimaryBlock) {
                    "This Mobile Number already belongs to an existing customer. You can use Alternative Mobile Number or confirm to continue on Save."
                } else {
                    "Non-blocking notice: you can inspect an existing profile or continue creating a separate record."
                },
                fontSize = 10.sp,
                color = Slate600
            )
            matches.forEach { match ->
                val custId = BusinessLogic.displayCustomerId(match.customer)
                Surface(
                    color = Color.White,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, Gold400.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(match.customer.name, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Navy800)
                            Text("Customer ID: $custId", fontSize = 10.sp, color = Slate500)
                            Text(
                                "Matched: ${match.matchedFields.joinToString(", ")}",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Gold700
                            )
                        }
                        TextButton(
                            onClick = { onOpenExistingCustomer(match.customer) },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("open_duplicate_customer_${match.customer.id}")
                        ) {
                            Text("Open Profile", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Navy900)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun CustomerDetailDialog(
    customer: Customer,
    loans: List<Loan>,
    photos: List<LoanPhoto>,
    allCustomers: List<Customer> = emptyList(),
    onDismiss: () -> Unit,
    onEditCustomer: () -> Unit,
    onDeleteCustomer: () -> Unit = {},
    onOpenLoan: (Loan) -> Unit,
    onOpenLinkedCustomer: (Customer) -> Unit = {},
    onLinkCustomer: (targetId: String, reason: String) -> Unit = { _, _ -> },
    onUnlinkCustomer: (targetId: String) -> Unit = {},
    onLoadDrivePhoto: (suspend (LoanPhoto) -> Boolean)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val todayStr = remember { LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE) }
    val customerLoans = remember(customer.id, loans) {
        loans.filter { it.cid == customer.id }.sortedByDescending { it.date }
    }
    var showManualLinkPicker by remember(customer.id) { mutableStateOf(false) }
    var manualLinkSearch by remember(customer.id) { mutableStateOf("") }
    var manualLinkSelectedTargetId by remember(customer.id) { mutableStateOf("") }
    var manualLinkReason by remember(customer.id) { mutableStateOf("Family / Household") }

    val resolvedLinkedRecords = remember(customer.links, allCustomers) {
        val custMap = allCustomers.associateBy { it.id }
        customer.links.mapNotNull { link ->
            val target = custMap[link.targetId] ?: return@mapNotNull null
            link to target
        }
    }
    val suggestedLinks = remember(customer, allCustomers) {
        BusinessLogic.findRelatedCustomerSuggestions(customer, allCustomers)
    }
    val alreadyLinkedIds = remember(customer.links) { customer.links.map { it.targetId }.toSet() }
    val linkCandidateCustomers = remember(customer.id, alreadyLinkedIds, allCustomers, manualLinkSearch) {
        allCustomers.filter { cand ->
            cand.id != customer.id &&
                cand.id !in alreadyLinkedIds &&
                BusinessLogic.matchesCustomerQuery(cand, manualLinkSearch)
        }
    }
    val customerPortrait = remember(customer, photos) {
        photos.find { it.id == customer.photoId }
            ?: photos.find { it.customerId == customer.id && it.type == "customer_photo" }
    }
    val kycAttachments = remember(customer, photos) {
        photos.filter {
            it.id in customer.kycPhotoIds || (it.customerId == customer.id && it.type == "customer_kyc")
        }.distinctBy { it.id }
    }
    val loanIdSet = remember(customerLoans) { customerLoans.map { it.id }.toSet() }
    val customerLoanPhotos = remember(customerLoans, photos) {
        val idOrder = customerLoans.flatMap { it.imageIds + it.previousImageIds }.toSet()
        photos.filter { it.id in idOrder || it.loanId in loanIdSet }.distinctBy { it.id }
    }
    var expandedPhotoId by remember { mutableStateOf<String?>(null) }
    val expandedPhoto = remember(expandedPhotoId, photos) {
        expandedPhotoId?.let { id -> photos.find { it.id == id } }
    }

    if (expandedPhoto != null) {
        PhotoLightboxDialog(
            photo = expandedPhoto,
            onDismiss = { expandedPhotoId = null },
            onLoadDrivePhoto = onLoadDrivePhoto
        )
    }

    GoldDeskAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (customerPortrait != null) {
                    val portraitBmp = rememberDecodedDataUrlBitmap(customerPortrait.dataUrl, maxDimensionPx = 192, cacheId = customerPortrait.id)
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(CircleShape)
                            .background(Navy100)
                            .border(1.dp, CardBorder, CircleShape)
                            .clickable { expandedPhotoId = customerPortrait.id },
                        contentAlignment = Alignment.Center
                    ) {
                        if (portraitBmp != null) {
                            Image(
                                bitmap = portraitBmp.asImageBitmap(),
                                contentDescription = "Customer photo",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else if (customerPortrait.cloudUrl.isNotBlank()) {
                            Icon(
                                Icons.Default.CloudDownload,
                                contentDescription = "Load customer photo from Google Drive",
                                tint = Navy800,
                                modifier = Modifier.size(22.dp)
                            )
                        } else {
                            Icon(
                                Icons.Default.Person,
                                contentDescription = "Customer photo",
                                tint = Navy800,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(customer.name, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Navy800)
                    Text(
                        text = buildString {
                            append("ID: ${BusinessLogic.displayCustomerId(customer)}")
                            if (customer.mobile.isNotBlank()) append(" · ${customer.mobile}")
                        },
                        fontSize = 11.sp,
                        color = MutedText
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Slate50,
                    border = BorderStroke(1.dp, CardBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (customer.altMobile.isNotBlank()) {
                            Text("Alt. Mobile: ${customer.altMobile}", fontSize = 11.sp, color = Navy800)
                        }
                        Text("Address: ${customer.address.ifBlank { "—" }}", fontSize = 11.sp, color = Navy800)
                        if (customer.aadhaar.isNotBlank()) {
                            Text("Aadhaar Number: ${customer.aadhaar}", fontSize = 11.sp, color = Slate600)
                        }
                        if (customer.otherId.isNotBlank()) {
                            Text("PAN: ${customer.otherId}", fontSize = 11.sp, color = Slate600)
                        }
                        val resolvedBankCustId = customer.bankCustomerId.ifBlank { customer.ifsc }
                        if (customer.account.isNotBlank() || resolvedBankCustId.isNotBlank()) {
                            Text(
                                "Bank A/c: ${customer.account.ifBlank { "—" }} · Customer ID: ${resolvedBankCustId.ifBlank { "—" }}",
                                fontSize = 11.sp,
                                color = Slate600
                            )
                        }
                        if (customer.nominee.isNotBlank() || customer.nomineeRelation.isNotBlank() || customer.nomineeAge.isNotBlank()) {
                            val relAge = listOfNotNull(
                                customer.nomineeRelation.takeIf { it.isNotBlank() },
                                customer.nomineeAge.takeIf { it.isNotBlank() }?.let { "Age $it" }
                            ).joinToString(", ")
                            val nomineeDisplay = buildString {
                                append(customer.nominee.ifBlank { "—" })
                                if (relAge.isNotBlank()) append(" ($relAge)")
                            }
                            Text("Nominee: $nomineeDisplay", fontSize = 11.sp, color = Slate600)
                        }
                    }
                }

                if (kycAttachments.isNotEmpty()) {
                    Text(
                        "KYC Attachments (${kycAttachments.size})",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = Navy800
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        kycAttachments.forEach { att ->
                            PhotoThumbnailCard(
                                photo = att,
                                onClick = {
                                    val isPdf = att.mimeType == "application/pdf" || att.dataUrl.startsWith("data:application/pdf")
                                    if (isPdf) {
                                        if (att.dataUrl.isNotBlank() || onLoadDrivePhoto == null || att.cloudUrl.isBlank()) {
                                            openPdfAttachment(context, att)
                                        } else {
                                            scope.launch {
                                                Toast.makeText(context, "Loading KYC PDF from Google Drive...", Toast.LENGTH_SHORT).show()
                                                onLoadDrivePhoto(att)
                                                val refreshed = photos.find { it.id == att.id } ?: att
                                                openPdfAttachment(context, refreshed)
                                            }
                                        }
                                    } else {
                                        expandedPhotoId = att.id
                                    }
                                }
                            )
                        }
                    }
                }

                // Related Linked Customers (Bidirectional, financially independent)
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Slate50,
                    border = BorderStroke(1.dp, CardBorder),
                    modifier = Modifier.fillMaxWidth().testTag("linked_customers_section")
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(Icons.Default.Link, contentDescription = null, tint = Teal600, modifier = Modifier.size(15.dp))
                                Column {
                                    Text(
                                        "Related Customers (${resolvedLinkedRecords.size})",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Navy800
                                    )
                                    Text(
                                        "Linked profiles keep separate loans & financial history.",
                                        fontSize = 9.sp,
                                        color = Slate500
                                    )
                                }
                            }
                            if (allCustomers.size > 1) {
                                TextButton(
                                    onClick = { showManualLinkPicker = !showManualLinkPicker },
                                    modifier = Modifier.minimumInteractiveComponentSize().testTag("toggle_manual_link_button")
                                ) {
                                    Icon(
                                        if (showManualLinkPicker) Icons.Default.Close else Icons.Default.Add,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text(
                                        if (showManualLinkPicker) "Close" else "Link Customer",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }

                        if (resolvedLinkedRecords.isEmpty()) {
                            Text("No linked related customers yet.", fontSize = 11.sp, color = Slate400)
                        } else {
                            resolvedLinkedRecords.forEach { (link, linkedCust) ->
                                Surface(
                                    color = Color.White,
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(1.dp, Teal500.copy(alpha = 0.35f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(linkedCust.name, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Navy800)
                                                Text(
                                                    "ID: ${BusinessLogic.displayCustomerId(linkedCust)}${if (linkedCust.mobile.isNotBlank()) " · ${linkedCust.mobile}" else ""}",
                                                    fontSize = 10.sp,
                                                    color = Slate500
                                                )
                                            }
                                            Surface(color = Teal50, shape = RoundedCornerShape(6.dp)) {
                                                Text(
                                                    link.reason.ifBlank { "Manual Link" },
                                                    fontSize = 9.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = Teal600,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            OutlinedButton(
                                                onClick = { onOpenLinkedCustomer(linkedCust) },
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                                modifier = Modifier.height(32.dp).testTag("open_linked_customer_${linkedCust.id}")
                                            ) {
                                                Text("Open Profile", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Navy900)
                                            }
                                            TextButton(
                                                onClick = { onUnlinkCustomer(linkedCust.id) },
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                                modifier = Modifier.height(32.dp).testTag("unlink_customer_${linkedCust.id}")
                                            ) {
                                                Text("Unlink", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Rose600)
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        if (suggestedLinks.isNotEmpty()) {
                            Surface(
                                color = Amber50,
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, Gold400.copy(alpha = 0.5f)),
                                modifier = Modifier.fillMaxWidth().testTag("suggested_links_box")
                            ) {
                                Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        "Suggested Links (Approval Required)",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Gold700
                                    )
                                    suggestedLinks.forEach { sugg ->
                                        val reasonText = "Shared ${sugg.matchedFields.joinToString(", ")}"
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(sugg.customer.name, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Navy800)
                                                Text(
                                                    "ID: ${BusinessLogic.displayCustomerId(sugg.customer)} · $reasonText",
                                                    fontSize = 10.sp,
                                                    color = Slate600
                                                )
                                            }
                                            Button(
                                                onClick = { onLinkCustomer(sugg.customer.id, reasonText) },
                                                colors = ButtonDefaults.buttonColors(containerColor = Navy900),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                                modifier = Modifier.height(32.dp).testTag("approve_link_${sugg.customer.id}")
                                            ) {
                                                Text("Approve Link", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        if (showManualLinkPicker) {
                            Surface(
                                color = Color.White,
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, Navy800.copy(alpha = 0.25f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("Manually Link Customer", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Navy800)
                                    OutlinedTextField(
                                        value = manualLinkSearch,
                                        onValueChange = { manualLinkSearch = it },
                                        label = { Text("Search customer to link") },
                                        singleLine = true,
                                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(8.dp)
                                    )
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        if (linkCandidateCustomers.isEmpty()) {
                                            Text("No eligible customers available.", fontSize = 10.sp, color = Slate400)
                                        } else {
                                            linkCandidateCustomers.take(8).forEach { cand ->
                                                val sel = cand.id == manualLinkSelectedTargetId
                                                Surface(
                                                    color = if (sel) Navy900 else Slate50,
                                                    shape = RoundedCornerShape(8.dp),
                                                    border = BorderStroke(1.dp, if (sel) Navy900 else CardBorder),
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clip(RoundedCornerShape(8.dp))
                                                        .clickable { manualLinkSelectedTargetId = cand.id }
                                                ) {
                                                    Row(
                                                        modifier = Modifier.padding(8.dp),
                                                        horizontalArrangement = Arrangement.SpaceBetween,
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        Column(modifier = Modifier.weight(1f)) {
                                                            Text(cand.name, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = if (sel) Color.White else Navy800)
                                                            val candDetails = listOfNotNull(
                                                                "ID: ${BusinessLogic.displayCustomerId(cand)}",
                                                                cand.mobile.takeIf { it.isNotBlank() },
                                                                cand.altMobile.takeIf { it.isNotBlank() }?.let { "Alt: $it" },
                                                                cand.otherId.takeIf { it.isNotBlank() }?.let { "PAN: $it" },
                                                                cand.aadhaar.takeIf { it.isNotBlank() }?.let { "Aadhaar: $it" },
                                                                cand.account.takeIf { it.isNotBlank() }?.let { "A/c: $it" },
                                                                cand.address.takeIf { it.isNotBlank() }
                                                            ).joinToString(" · ")
                                                            Text(
                                                                candDetails,
                                                                fontSize = 10.sp,
                                                                color = if (sel) Slate300 else Slate500
                                                            )
                                                        }
                                                        if (sel) Text("✓", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Emerald500)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    OutlinedTextField(
                                        value = manualLinkReason,
                                        onValueChange = { manualLinkReason = it },
                                        label = { Text("Relationship / Reason") },
                                        singleLine = true,
                                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, autoCorrectEnabled = false),
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(8.dp)
                                    )
                                    Button(
                                        onClick = {
                                            if (manualLinkSelectedTargetId.isNotBlank()) {
                                                onLinkCustomer(manualLinkSelectedTargetId, manualLinkReason.ifBlank { "Manual Link" })
                                                manualLinkSelectedTargetId = ""
                                                showManualLinkPicker = false
                                            }
                                        },
                                        enabled = manualLinkSelectedTargetId.isNotBlank(),
                                        colors = ButtonDefaults.buttonColors(containerColor = Navy900),
                                        modifier = Modifier.fillMaxWidth().testTag("confirm_manual_link_button")
                                    ) {
                                        Text("Confirm Bidirectional Link", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                }

                Text(
                    "Gold Loans Linked to Customer (${customerLoans.size})",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = Navy800
                )

                if (customerLoans.isEmpty()) {
                    Text("No gold loans linked to this customer yet.", color = Slate400, fontSize = 11.sp)
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        customerLoans.forEach { loan ->
                            val loanState = BusinessLogic.getLoanRenewalState(loan, todayStr)
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = Slate50,
                                border = BorderStroke(1.dp, CardBorder),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            "${loan.ledger} · $loanState",
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 12.sp,
                                            color = Navy800
                                        )
                                        Text(
                                            "Loan Date: ${BusinessLogic.formatDateDisplay(loan.date)} • Renewal: ${BusinessLogic.formatDateDisplay(loan.renewal)} • ${BusinessLogic.formatInr(loan.amount)}",
                                            fontSize = 10.sp,
                                            color = Slate500
                                        )
                                    }
                                    TextButton(
                                        onClick = { onOpenLoan(loan) },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                    ) {
                                        Text("View", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Navy900)
                                    }
                                }
                            }
                        }
                    }
                }

                if (customerLoanPhotos.isNotEmpty()) {
                    Text(
                        "Preserved Appraisal Photographs (${customerLoanPhotos.size})",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = Navy800
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        customerLoanPhotos.forEach { photo ->
                            PhotoThumbnailCard(
                                photo = photo,
                                onClick = { expandedPhotoId = photo.id }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onDeleteCustomer,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Rose600),
                    border = BorderStroke(1.dp, Rose500.copy(alpha = 0.45f)),
                    modifier = Modifier.testTag("detail_delete_customer_button")
                ) {
                    Text("Delete")
                }
                Button(
                    onClick = onEditCustomer,
                    colors = ButtonDefaults.buttonColors(containerColor = Navy900)
                ) {
                    Text("Edit Profile")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

@Composable
fun DeleteCustomerConfirmDialog(
    impact: CustomerDeleteImpact,
    settings: Settings,
    onDismiss: () -> Unit,
    onConfirmDelete: (deleteLinkedLoans: Boolean) -> Unit
) {
    val hasLoans = impact.linkedLoans.isNotEmpty()
    var deleteLinkedLoans by remember(impact.customer.id) { mutableStateOf(false) }
    var cascadeAcknowledged by remember(impact.customer.id) { mutableStateOf(false) }

    val totalPhotosOnCascade = impact.customerPhotos.size + impact.exclusiveLoanPhotos.size
    val a2Overpaid = (impact.currentA2Paid - impact.remainingA2AccruedAfterCascade).coerceAtLeast(0.0)
    val hA1Overpaid = (impact.currentHelperA1Paid - impact.remainingHelperA1AccruedAfterCascade).coerceAtLeast(0.0)

    GoldDeskAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.Warning, contentDescription = null, tint = Rose600, modifier = Modifier.size(22.dp))
                Text("Delete Customer Record", fontWeight = FontWeight.Bold, color = Navy900, fontSize = 17.sp)
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "You are about to delete \"${impact.customer.name}\".",
                    fontSize = 12.sp,
                    color = Navy800,
                    fontWeight = FontWeight.SemiBold
                )

                if (impact.customerPhotos.isNotEmpty()) {
                    Text(
                        text = "• ${impact.customerPhotos.size} customer photo / KYC attachment(s) will also be removed.",
                        fontSize = 11.sp,
                        color = Slate600
                    )
                }

                if (!hasLoans) {
                    Surface(
                        color = Slate50,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, CardBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "No gold loans are linked to this customer. Settlements and loan registers will not be affected.",
                            fontSize = 11.sp,
                            color = Slate600,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                } else {
                    Surface(
                        color = Amber50,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, Gold400.copy(alpha = 0.6f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = "${impact.linkedLoans.size} Linked Gold Loan(s) Found",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = Gold700
                            )
                            impact.linkedLoans.take(4).forEach { loan ->
                                Text(
                                    text = "• Ledger ${loan.ledger}: ${BusinessLogic.formatInr(loan.amount)} (Fee ${BusinessLogic.formatInr(loan.charge)} · ${loan.renewalStatus})",
                                    fontSize = 10.sp,
                                    color = Navy800
                                )
                            }
                            if (impact.linkedLoans.size > 4) {
                                Text(
                                    text = "• …and ${impact.linkedLoans.size - 4} more linked loan(s)",
                                    fontSize = 10.sp,
                                    color = Slate600
                                )
                            }
                        }
                    }

                    Text("Choose how to handle linked gold loans:", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Navy800)

                    Surface(
                        color = if (!deleteLinkedLoans) Emerald50 else Color.White,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, if (!deleteLinkedLoans) Emerald500 else CardBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                deleteLinkedLoans = false
                                cascadeAcknowledged = false
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            RadioButton(
                                selected = !deleteLinkedLoans,
                                onClick = {
                                    deleteLinkedLoans = false
                                    cascadeAcknowledged = false
                                }
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Delete customer only (Preserve linked loans)", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Navy900)
                                Text(
                                    "Safe option: preserves all ${impact.linkedLoans.size} gold loan(s), appraisal photos, and settlement totals; notes former borrower name.",
                                    fontSize = 10.sp,
                                    color = Slate600
                                )
                            }
                        }
                    }

                    Surface(
                        color = if (deleteLinkedLoans) Rose50 else Color.White,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, if (deleteLinkedLoans) Rose500 else CardBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { deleteLinkedLoans = true }
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                RadioButton(
                                    selected = deleteLinkedLoans,
                                    onClick = { deleteLinkedLoans = true }
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        "Also delete ${impact.linkedLoans.size} linked gold loan(s)",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Rose600
                                    )
                                    Text(
                                        "Removes linked loans and $totalPhotosOnCascade exclusive photo(s) from device & cloud. Recorded settlement payments remain preserved in history.",
                                        fontSize = 10.sp,
                                        color = Slate600
                                    )
                                }
                            }

                            if (deleteLinkedLoans) {
                                if (impact.a2AccruedReduction > 0 || impact.helperA1AccruedReduction > 0) {
                                    Surface(
                                        color = Color.White,
                                        shape = RoundedCornerShape(8.dp),
                                        border = BorderStroke(1.dp, Rose500.copy(alpha = 0.3f)),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                            Text("Settlement Impact", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Rose600)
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
                                        }
                                    }
                                }

                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { cascadeAcknowledged = !cascadeAcknowledged }
                                ) {
                                    Checkbox(
                                        checked = cascadeAcknowledged,
                                        onCheckedChange = { cascadeAcknowledged = it }
                                    )
                                    Text(
                                        text = "I confirm deleting all ${impact.linkedLoans.size} linked loan(s) and recalculating settlements.",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Rose600
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirmDelete(hasLoans && deleteLinkedLoans) },
                enabled = !hasLoans || !deleteLinkedLoans || cascadeAcknowledged,
                colors = ButtonDefaults.buttonColors(containerColor = Rose600),
                modifier = Modifier.testTag("confirm_delete_customer_button")
            ) {
                Text(
                    if (hasLoans && deleteLinkedLoans) {
                        "Delete Customer & ${impact.linkedLoans.size} Loans"
                    } else {
                        "Delete Customer"
                    }
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun PhotoThumbnailCard(
    photo: LoanPhoto,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onShareClick: (() -> Unit)? = null
) {
    val isPdf = photo.mimeType == "application/pdf" || photo.dataUrl.startsWith("data:application/pdf")
    val bmp = rememberDecodedDataUrlBitmap(photo.dataUrl, maxDimensionPx = 280, cacheId = photo.id)
    Column(
        modifier = modifier
            .width(100.dp)
            .border(1.dp, CardBorder, RoundedCornerShape(10.dp))
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = "${photo.type} photo",
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(86.dp).clip(RoundedCornerShape(8.dp))
            )
        } else if (isPdf) {
            Box(
                modifier = Modifier
                    .size(86.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Rose50),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.Description, contentDescription = "PDF document", tint = Rose600, modifier = Modifier.size(28.dp))
                    Text(
                        if (photo.dataUrl.isNotBlank()) "PDF" else "PDF · Drive",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = Rose600
                    )
                }
            }
        } else if (photo.cloudUrl.isNotBlank()) {
            Box(
                modifier = Modifier
                    .size(86.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Indigo50),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Icon(Icons.Default.CloudDownload, contentDescription = "Stored in Google Drive", tint = Indigo600, modifier = Modifier.size(24.dp))
                    Text("In Drive", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Indigo600)
                    Text("Tap to load", fontSize = 8.sp, color = Slate500)
                }
            }
        } else {
            Box(
                modifier = Modifier
                    .size(86.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Slate100),
                contentAlignment = Alignment.Center
            ) {
                Text("Photo", fontSize = 10.sp, color = Slate400)
            }
        }
        Spacer(modifier = Modifier.height(3.dp))
        val labelType = when (photo.type) {
            "customer_photo" -> "PHOTO"
            "customer_kyc" -> "KYC"
            else -> photo.type.uppercase()
        }
        Text(
            text = if (photo.ledger.isNotBlank()) "$labelType · ${photo.ledger}" else photo.filename.ifBlank { labelType },
            fontSize = 9.sp,
            color = Slate500,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (onShareClick != null) {
            Spacer(modifier = Modifier.height(4.dp))
            Surface(
                onClick = onShareClick,
                shape = RoundedCornerShape(7.dp),
                color = Teal50,
                border = BorderStroke(1.dp, Teal600.copy(alpha = 0.35f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(28.dp)
                    .testTag("share_photo_thumb_${photo.id}")
            ) {
                Row(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 6.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Share, contentDescription = "Share photo", tint = Teal600, modifier = Modifier.size(12.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Share", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Teal600)
                }
            }
        }
    }
}

@Composable
fun PhotoLightboxDialog(
    photo: LoanPhoto,
    onDismiss: () -> Unit,
    onLoadDrivePhoto: (suspend (LoanPhoto) -> Boolean)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isPdf = photo.mimeType == "application/pdf" || photo.dataUrl.startsWith("data:application/pdf")
    val bmp = rememberDecodedDataUrlBitmap(photo.dataUrl, maxDimensionPx = 1440, cacheId = photo.id)
    var saveStatus by remember(photo.id) { mutableStateOf("") }
    var isLoadingDrive by remember(photo.id) { mutableStateOf(false) }
    var driveLoadAttempted by remember(photo.id) { mutableStateOf(false) }

    LaunchedEffect(photo.id, photo.dataUrl, photo.cloudUrl) {
        if (!isPdf && bmp == null && photo.dataUrl.isBlank() && photo.cloudUrl.isNotBlank() &&
            onLoadDrivePhoto != null && !driveLoadAttempted
        ) {
            isLoadingDrive = true
            driveLoadAttempted = true
            val loaded = onLoadDrivePhoto(photo)
            isLoadingDrive = false
            if (!loaded) {
                saveStatus = "Connect Google Drive in Settings or open the link directly."
            }
        }
    }

    GoldDeskAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                "${photo.type.replace('_', ' ').replaceFirstChar { it.uppercase() }} — ${photo.ledger.ifBlank { photo.filename.ifBlank { photo.id } }}",
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (isPdf) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Rose50),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Default.Description, contentDescription = "PDF Document", tint = Rose600, modifier = Modifier.size(44.dp))
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(photo.filename.ifBlank { "KYC Document.pdf" }, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Navy800)
                        }
                    }
                } else if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "Appraisal photo preview",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 380.dp)
                            .clip(RoundedCornerShape(10.dp))
                    )
                } else if (photo.cloudUrl.isNotBlank()) {
                    Surface(
                        color = Indigo50.copy(alpha = 0.7f),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, Indigo600.copy(alpha = 0.2f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (isLoadingDrive) {
                                CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp, color = Indigo600)
                                Text("Loading image from Google Drive...", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Navy800)
                            } else {
                                Icon(Icons.Default.CloudDownload, contentDescription = null, tint = Indigo600, modifier = Modifier.size(36.dp))
                                Text("Stored in Google Drive", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Navy800)
                                Text(
                                    "Connect Google Drive in Settings to load full resolution inside GoldDesk, or open it in Google Drive.",
                                    fontSize = 11.sp,
                                    color = Slate600
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (onLoadDrivePhoto != null) {
                                        Button(
                                            onClick = {
                                                scope.launch {
                                                    isLoadingDrive = true
                                                    val ok = onLoadDrivePhoto(photo)
                                                    isLoadingDrive = false
                                                    saveStatus = if (ok) "Loaded from Google Drive" else "Could not load — check Drive connection in Settings"
                                                }
                                            },
                                            colors = ButtonDefaults.buttonColors(containerColor = Navy900),
                                            shape = RoundedCornerShape(8.dp),
                                            modifier = Modifier.testTag("lightbox_load_drive_button")
                                        ) {
                                            Text("Load from Drive", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                    OutlinedButton(
                                        onClick = { openDriveUrlExternally(context, photo.cloudUrl) },
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier.testTag("lightbox_open_drive_button")
                                    ) {
                                        Icon(Icons.Default.OpenInNew, contentDescription = null, modifier = Modifier.size(14.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Open in Drive", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Amber50, RoundedCornerShape(12.dp))
                            .border(1.dp, Gold400.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                            .padding(14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            "Not yet uploaded to Google Drive",
                            color = Gold700,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            "This file is still saved only on the device where it was added. Open Settings on that device → Reconnect Google Drive & tap Upload Pending Files, then Sync.",
                            color = Slate600,
                            fontSize = 11.sp
                        )
                    }
                }
                Text(
                    "Storage: ${photo.storageProvider.uppercase()}",
                    fontSize = 10.sp,
                    color = Slate500
                )
                if (saveStatus.isNotBlank()) {
                    Text(
                        saveStatus,
                        fontSize = 10.sp,
                        color = if (saveStatus.startsWith("Loaded") || saveStatus.startsWith("Saved")) Emerald600 else Slate600,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        },
        confirmButton = {
            if (isPdf) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (photo.dataUrl.isNotBlank()) {
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    val bytes = withContext(Dispatchers.Default) { decodeDataUrlBytes(photo.dataUrl) }
                                    if (bytes == null || bytes.isEmpty()) {
                                        saveStatus = "PDF unavailable to share"
                                    } else {
                                        val ok = PosterGenerator.sharePdfBytes(
                                            context = context,
                                            bytes = bytes,
                                            fileName = photo.filename.ifBlank { "${photo.ledger.ifBlank { photo.id }}.pdf" },
                                            title = "Share Document"
                                        )
                                        if (!ok) saveStatus = "Unable to open share chooser"
                                    }
                                }
                            },
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.testTag("lightbox_share_photo_button")
                        ) {
                            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Share", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    Button(
                        onClick = {
                            if (photo.dataUrl.isNotBlank() || onLoadDrivePhoto == null || photo.cloudUrl.isBlank()) {
                                openPdfAttachment(context, photo)
                            } else {
                                scope.launch {
                                    isLoadingDrive = true
                                    val loaded = onLoadDrivePhoto(photo)
                                    isLoadingDrive = false
                                    if (!loaded && photo.cloudUrl.isNotBlank()) {
                                        openDriveUrlExternally(context, photo.cloudUrl)
                                    } else {
                                        openPdfAttachment(context, photo)
                                    }
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Navy900),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(if (photo.dataUrl.isNotBlank()) "Open PDF" else "Load / Open PDF", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            } else if (bmp != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            scope.launch {
                                val ok = PosterGenerator.sharePhotoBitmap(
                                    context = context,
                                    bitmap = bmp,
                                    fileNameBase = "GoldDesk_${photo.ledger.ifBlank { photo.id }}_${photo.type}",
                                    title = "Share Gold Loan Photo"
                                )
                                if (!ok) saveStatus = "Share failed"
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Teal600),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.testTag("lightbox_share_photo_button")
                    ) {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Share", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                val ok = PosterGenerator.saveBitmapToDownloads(
                                    context,
                                    bmp,
                                    "GoldDesk_${photo.ledger.ifBlank { photo.id }}_${photo.type}.png"
                                )
                                saveStatus = if (ok) "Saved to Downloads/GoldDesk" else "Download failed"
                            }
                        },
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text("↓ Download", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

private fun openDriveUrlExternally(context: Context, url: String) {
    val trimmed = url.trim()
    if (trimmed.isBlank()) return
    if (!InputValidator.isAllowedExternalDriveUrl(trimmed)) {
        Toast.makeText(context, "Blocked invalid or non-HTTPS Google Drive link.", Toast.LENGTH_SHORT).show()
        return
    }
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(trimmed)))
    } catch (_: Exception) {
        Toast.makeText(context, "Unable to open Google Drive link on this device.", Toast.LENGTH_SHORT).show()
    }
}

private fun openPdfAttachment(context: Context, photo: LoanPhoto) {
    val bytes = decodeDataUrlBytes(photo.dataUrl)
    if (bytes == null || bytes.isEmpty()) {
        if (photo.cloudUrl.isNotBlank()) {
            openDriveUrlExternally(context, photo.cloudUrl)
        } else {
            Toast.makeText(context, "PDF file data is unavailable offline.", Toast.LENGTH_SHORT).show()
        }
        return
    }
    try {
        val dir = File(context.cacheDir, "shared_docs").apply { if (!exists()) mkdirs() }
        val safeName = photo.filename.ifBlank { "${photo.id}.pdf" }.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val file = File(dir, if (safeName.lowercase().endsWith(".pdf")) safeName else "$safeName.pdf")
        file.writeBytes(bytes)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/pdf")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(viewIntent, "Open KYC Document"))
    } catch (_: Exception) {
        Toast.makeText(context, "No PDF viewer app found on device.", Toast.LENGTH_SHORT).show()
    }
}
