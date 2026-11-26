package com.example.ui.screens

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.AuthManager
import com.example.data.PosterGenerator
import com.example.model.BackupValidationResult
import com.example.model.BusinessLogic
import com.example.model.CloudStorageSettings
import com.example.model.DriveAuthResult
import com.example.model.Holiday
import com.example.model.Settings
import com.example.model.SyncStatus
import com.example.security.InputValidator
import com.example.ui.theme.*
import com.google.firebase.auth.FirebaseUser
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.abs

@Composable
fun SettingsScreen(
    settings: Settings,
    holidays: List<Holiday>,
    currentUser: FirebaseUser?,
    syncStatus: SyncStatus = SyncStatus.LocalOnly,
    pendingDrivePhotoCount: Int = 0,
    onSaveSettings: (Settings) -> Unit,
    onAddHoliday: (date: String, name: String) -> Unit,
    onDeleteHoliday: (String) -> Unit,
    onExportBackup: () -> String,
    onImportBackupJson: suspend (String) -> BackupValidationResult,
    onTestCloudStorage: suspend (provider: String, token: String) -> Pair<Boolean, String>,
    onConnectGoogleDrive: suspend (preferredEmail: String?) -> DriveAuthResult,
    onCompleteGoogleDriveAuth: suspend (Intent?) -> DriveAuthResult,
    onDisconnectGoogleDrive: suspend () -> Unit,
    onSyncPendingDrivePhotos: suspend () -> Pair<Int, Int>,
    onSyncNow: suspend () -> Boolean,
    onSignIn: () -> Unit,
    onSwitchAccount: () -> Unit,
    onSignOut: () -> Unit,
    initialVolatileTokens: Triple<String, String, String> = Triple("", "", ""),
    onVolatileTokensUpdated: (String, String, String) -> Unit = { _, _, _ -> },
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var a1Name by remember(settings.appraiser1Name) { mutableStateOf(settings.appraiser1Name) }
    var a2Name by remember(settings.appraiser2Name) { mutableStateOf(settings.appraiser2Name) }
    var helperName by remember(settings.helperName) { mutableStateOf(settings.helperName) }

    var split1Str by remember(settings.split1) { mutableStateOf(settings.split1.toString()) }
    var split2Str by remember(settings.split2) { mutableStateOf(settings.split2.toString()) }
    var splitHStr by remember(settings.splitHelper) { mutableStateOf(settings.splitHelper.toString()) }

    var bankShareMode by remember(settings.bankMode) { mutableStateOf(settings.bankMode.ifBlank { "percent" }) }
    var bankShareValStr by remember(settings.bankShareValue) { mutableStateOf(settings.bankShareValue.toString()) }

    var feeMode by remember(settings.feeMode) { mutableStateOf(settings.feeMode.ifBlank { "fixed" }) }
    var feeStdStr by remember(settings.feeStandard) { mutableStateOf(settings.feeStandard.toInt().toString()) }
    var feeHighStr by remember(settings.feeHigh) { mutableStateOf(settings.feeHigh.toInt().toString()) }
    var feeThresholdStr by remember(settings.feeThreshold) { mutableStateOf(settings.feeThreshold.toInt().toString()) }
    var feePercentStr by remember(settings.feePercent) { mutableStateOf(settings.feePercent.toString()) }
    var feeMinStr by remember(settings.feeMin) { mutableStateOf(settings.feeMin.toInt().toString()) }
    var feeMaxStr by remember(settings.feeMax) { mutableStateOf(settings.feeMax.toInt().toString()) }

    var packetRateStr by remember(settings.packetRate) { mutableStateOf(settings.packetRate.toInt().toString()) }
    var reminderDaysStr by remember(settings.reminderDays) { mutableStateOf(settings.reminderDays.toString()) }
    var rateWhatsapp by remember(settings.rateWhatsapp) { mutableStateOf(settings.rateWhatsapp) }
    var rateProxy by remember(settings.rateProxy) { mutableStateOf(settings.rateProxy) }
    var branchName by remember(settings.branchName) { mutableStateOf(settings.branchName) }
    var branchCode by remember(settings.branchCode) { mutableStateOf(settings.branchCode) }

    var gdriveEnabled by remember(settings.cloudStorage.googleDriveEnabled) { mutableStateOf(settings.cloudStorage.googleDriveEnabled) }
    var gdriveToken by remember(initialVolatileTokens.first) { mutableStateOf(initialVolatileTokens.first) }
    var targetDriveEmail by remember(
        settings.cloudStorage.googleDriveAccountEmail,
        currentUser?.email
    ) {
        mutableStateOf(
            settings.cloudStorage.googleDriveAccountEmail
                .ifBlank { currentUser?.email.orEmpty() }
        )
    }
    var gdriveBusy by remember { mutableStateOf(false) }
    var gdriveSyncBusy by remember { mutableStateOf(false) }
    var showManualDriveToken by remember { mutableStateOf(false) }
    var onedriveEnabled by remember(settings.cloudStorage.oneDriveEnabled) { mutableStateOf(settings.cloudStorage.oneDriveEnabled) }
    var onedriveToken by remember(initialVolatileTokens.second) { mutableStateOf(initialVolatileTokens.second) }
    var dropboxEnabled by remember(settings.cloudStorage.dropboxEnabled) { mutableStateOf(settings.cloudStorage.dropboxEnabled) }
    var dropboxToken by remember(initialVolatileTokens.third) { mutableStateOf(initialVolatileTokens.third) }
    var cloudTestStatus by remember { mutableStateOf("") }
    var cloudTestOk by remember { mutableStateOf(true) }

    var newHolidayDate by remember { mutableStateOf(LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE)) }
    var newHolidayName by remember { mutableStateOf("") }
    var holidayError by remember { mutableStateOf("") }

    var saveBanner by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var backupResultMsg by remember { mutableStateOf("") }

    val driveConsentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { activityResult ->
        scope.launch {
            gdriveBusy = true
            if (activityResult.resultCode == Activity.RESULT_OK) {
                when (val res = onCompleteGoogleDriveAuth(activityResult.data)) {
                    is DriveAuthResult.Connected -> {
                        val label = if (res.email.isNotBlank()) "${res.displayName} (${res.email})" else res.displayName
                        cloudTestOk = true
                        cloudTestStatus = "Google Drive connected: $label — auto-refresh active."
                    }
                    is DriveAuthResult.Error -> {
                        cloudTestOk = false
                        cloudTestStatus = res.message
                    }
                    is DriveAuthResult.NeedsConsent -> {
                        cloudTestOk = false
                        cloudTestStatus = "Google Drive permission was not granted."
                    }
                }
            } else {
                val chosenEmail = targetDriveEmail.trim().takeIf { it.isNotBlank() }
                val accountHint = chosenEmail ?: "the chosen approved Google account"
                cloudTestOk = false
                cloudTestStatus = "Google Drive consent was cancelled or blocked (Error 403 access_denied). " +
                    "If OAuth is in Testing mode, add $accountHint under OAuth Consent Screen → Test users " +
                    "in Google Cloud Console (project ${AuthManager.EXPECTED_PROJECT_ID}) or publish the app."
            }
            gdriveBusy = false
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                try {
                    val content = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: ""
                    val res = onImportBackupJson(content)
                    backupResultMsg = if (res.ok) {
                        "Imported ${res.customerCount} customers, ${res.loanCount} loans, ${res.inspectionCount} inspections, ${res.paymentCount} payments, ${res.photoCount} photos."
                    } else {
                        res.errors.joinToString("\n")
                    }
                } catch (_: Exception) {
                    backupResultMsg = "Failed reading backup file. Check that it is a readable GoldDesk JSON export."
                }
            }
        }
    }

    val split1 = split1Str.toDoubleOrNull() ?: 0.0
    val split2 = split2Str.toDoubleOrNull() ?: 0.0
    val splitH = splitHStr.toDoubleOrNull() ?: 0.0
    val splitTotal = BusinessLogic.roundTwoDecimals(split1 + split2 + splitH)
    val isSplitValid = split1 >= 0 && split2 >= 0 && splitH >= 0 && abs(splitTotal - 100.0) < 0.01

    val saveAllSettings = {
        val cleanA1 = InputValidator.sanitizeText(a1Name, maxLength = 80)
        val cleanA2 = InputValidator.sanitizeText(a2Name, maxLength = 80)
        val cleanHelper = InputValidator.sanitizeText(helperName, maxLength = 80)
        val cleanWhatsapp = InputValidator.sanitizeText(rateWhatsapp, maxLength = 24)
        val cleanProxy = InputValidator.sanitizeText(rateProxy, maxLength = 256)
        val cleanBranchName = InputValidator.sanitizeText(branchName, maxLength = 120)
        val cleanBranchCode = InputValidator.sanitizeText(branchCode, maxLength = 30)

        val bankShareVal = bankShareValStr.trim().toDoubleOrNull()
        val feeStd = feeStdStr.trim().toDoubleOrNull()
        val feeHigh = feeHighStr.trim().toDoubleOrNull()
        val feeThreshold = feeThresholdStr.trim().toDoubleOrNull()
        val feePercent = feePercentStr.trim().toDoubleOrNull()
        val feeMin = feeMinStr.trim().toDoubleOrNull()
        val feeMax = feeMaxStr.trim().toDoubleOrNull()
        val pktRate = packetRateStr.trim().toDoubleOrNull()
        val remDays = reminderDaysStr.trim().toIntOrNull()

        when {
            cleanA1.isBlank() || cleanA2.isBlank() || cleanHelper.isBlank() -> {
                saveBanner = false to "Appraiser 1, Appraiser 2, and Helper names cannot be empty."
            }
            !isSplitValid -> {
                saveBanner = false to "Income splits must be non-negative and total exactly 100%. Current sum: $splitTotal%"
            }
            !InputValidator.validateNonNegativeAmount(pktRate) -> {
                saveBanner = false to "Inspection amount per packet must be 0 or higher."
            }
            !InputValidator.validateNonNegativeAmount(bankShareVal) ||
                !InputValidator.validateNonNegativeAmount(feeStd) ||
                !InputValidator.validateNonNegativeAmount(feeHigh) ||
                !InputValidator.validateNonNegativeAmount(feeThreshold) ||
                !InputValidator.validateNonNegativeAmount(feePercent) ||
                !InputValidator.validateNonNegativeAmount(feeMin) ||
                !InputValidator.validateNonNegativeAmount(feeMax) -> {
                saveBanner = false to "All fee and share amounts must be valid non-negative numbers."
            }
            remDays == null || remDays !in 0..365 -> {
                saveBanner = false to "Renewal reminder days must be between 0 and 365."
            }
            !InputValidator.isValidMobile(cleanWhatsapp, required = false) -> {
                saveBanner = false to "Enter a valid Gold-Rate WhatsApp number (10–13 digits) or leave blank."
            }
            cleanProxy.isNotBlank() && !InputValidator.isAllowedGoldRateUrl(cleanProxy) -> {
                saveBanner = false to "Custom gold rate URL must use HTTPS on digigoldloan.pnb.bank.in."
            }
            else -> {
                onVolatileTokensUpdated(gdriveToken.trim(), onedriveToken.trim(), dropboxToken.trim())
                onSaveSettings(
                    settings.copy(
                        appraiser1Name = cleanA1,
                        appraiser2Name = cleanA2,
                        helperName = cleanHelper,
                        split1 = split1,
                        split2 = split2,
                        splitHelper = splitH,
                        bankMode = bankShareMode,
                        bankShareValue = bankShareVal!!,
                        feeMode = feeMode,
                        feeStandard = feeStd!!,
                        feeHigh = feeHigh!!,
                        feeThreshold = feeThreshold!!,
                        feePercent = feePercent!!,
                        feeMin = feeMin!!,
                        feeMax = feeMax!!,
                        packetRate = pktRate!!,
                        reminderDays = remDays,
                        rateWhatsapp = cleanWhatsapp,
                        rateProxy = cleanProxy,
                        branchName = cleanBranchName,
                        branchCode = cleanBranchCode,
                        cloudStorage = settings.cloudStorage.copy(
                            googleDriveEnabled = gdriveEnabled,
                            googleDriveAccessToken = "",
                            oneDriveEnabled = onedriveEnabled,
                            oneDriveAccessToken = "",
                            dropboxEnabled = dropboxEnabled,
                            dropboxAccessToken = ""
                        )
                    )
                )
                saveBanner = true to "Settings saved successfully and synchronized."
            }
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("CONFIGURATION & INTEGRATIONS", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Teal600, letterSpacing = 1.sp)
                    Text("Settings", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Navy800)
                    Text("Names, income split rules, appraiser fee structure, WhatsApp targets & cloud backups.", fontSize = 11.sp, color = MutedText)
                }
                Spacer(modifier = Modifier.width(8.dp))
                Button(
                    onClick = saveAllSettings,
                    colors = ButtonDefaults.buttonColors(containerColor = Navy900),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text("Save Settings", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        if (saveBanner != null) {
            item {
                val (ok, msg) = saveBanner!!
                Surface(
                    color = if (ok) Emerald50 else Rose50,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, if (ok) Emerald500.copy(alpha = 0.3f) else Rose500.copy(alpha = 0.3f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(msg, color = if (ok) Emerald600 else Rose600, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(10.dp))
                }
            }
        }

        // Cloud Sync Account
        item {
            var manualSyncBusy by remember { mutableStateOf(false) }
            SettingsCard("Firebase Cloud Sync & Google Sign-In") {
                Text(
                    text = if (currentUser != null) {
                        "Signed in as ${currentUser.email ?: currentUser.displayName ?: "User"}. Data syncs privately to this Google account only — other accounts stay separate."
                    } else {
                        "Running in local offline mode. Sign in with an authorized Google account to sync your own private cloud data (no data is shared across accounts)."
                    },
                    fontSize = 11.sp,
                    color = Slate500
                )

                val statusText = when (syncStatus) {
                    is SyncStatus.LocalOnly -> "Not signed in — data stored on this device only."
                    is SyncStatus.Syncing -> syncStatus.message
                    is SyncStatus.Synced -> if (syncStatus.pendingCount > 0) {
                        "Synced (${syncStatus.pendingCount} item(s) still queued)."
                    } else {
                        "All customers, loans, inspections, payments, holidays & settings synced."
                    }
                    is SyncStatus.Error -> syncStatus.message.ifBlank { "Unable to sync right now — saved locally." }
                }
                val isErr = syncStatus is SyncStatus.Error
                Surface(
                    color = if (isErr) Rose50 else Emerald50.copy(alpha = 0.7f),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, if (isErr) Rose500.copy(alpha = 0.25f) else Emerald500.copy(alpha = 0.25f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = statusText,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isErr) Rose600 else Emerald600,
                        modifier = Modifier.padding(10.dp)
                    )
                }

                if (currentUser == null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = onSignIn,
                            colors = ButtonDefaults.buttonColors(containerColor = Navy900),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("settings_signin_button")
                        ) {
                            Text("Sign In with Google", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                scope.launch {
                                    manualSyncBusy = true
                                    onSyncNow()
                                    manualSyncBusy = false
                                }
                            },
                            enabled = !manualSyncBusy && syncStatus !is SyncStatus.Syncing,
                            colors = ButtonDefaults.buttonColors(containerColor = Navy900),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("sync_now_button")
                        ) {
                            if (manualSyncBusy || syncStatus is SyncStatus.Syncing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    color = Color.White,
                                    strokeWidth = 2.dp
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Syncing...", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            } else {
                                Text("Sync All Data Now", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    gdriveToken = ""
                                    onedriveToken = ""
                                    dropboxToken = ""
                                    onSwitchAccount()
                                },
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("switch_google_account_button")
                            ) {
                                Icon(Icons.Default.SwapHoriz, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Switch Account", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                            OutlinedButton(
                                onClick = {
                                    gdriveToken = ""
                                    onedriveToken = ""
                                    dropboxToken = ""
                                    onSignOut()
                                },
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text("Sign Out", fontSize = 11.sp, color = Rose600, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }

        // Names & Income Split (Enforcing 100%)
        item {
            SettingsCard(
                title = "Names & Income Split",
                trailingBadge = {
                    Surface(color = if (isSplitValid) Emerald50 else Rose50, shape = RoundedCornerShape(8.dp)) {
                        Text(
                            "Total ${splitTotal}%",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isSplitValid) Emerald600 else Rose600,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = a1Name, onValueChange = { a1Name = it }, label = { Text("Appraiser 1 Name") }, singleLine = true, keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words), modifier = Modifier.weight(2f), shape = RoundedCornerShape(8.dp))
                    OutlinedTextField(value = split1Str, onValueChange = { split1Str = it }, label = { Text("Share %") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f), shape = RoundedCornerShape(8.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = a2Name, onValueChange = { a2Name = it }, label = { Text("Appraiser 2 Name") }, singleLine = true, keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words), modifier = Modifier.weight(2f), shape = RoundedCornerShape(8.dp))
                    OutlinedTextField(value = split2Str, onValueChange = { split2Str = it }, label = { Text("Share %") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f), shape = RoundedCornerShape(8.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = helperName, onValueChange = { helperName = it }, label = { Text("Helper Name") }, singleLine = true, keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words), modifier = Modifier.weight(2f), shape = RoundedCornerShape(8.dp))
                    OutlinedTextField(value = splitHStr, onValueChange = { splitHStr = it }, label = { Text("Share %") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f), shape = RoundedCornerShape(8.dp))
                }
            }
        }

        // Loan Appraisal Charge Rules (All 7 fields visible matching JS SO)
        item {
            SettingsCard("Loan Appraisal Charge Rules") {
                Text("Calculation Mode", fontSize = 10.sp, color = MutedText)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = feeMode == "fixed", onClick = { feeMode = "fixed" }, label = { Text("Fixed Tiered (₹)", fontSize = 10.sp) })
                    FilterChip(selected = feeMode == "percent", onClick = { feeMode = "percent" }, label = { Text("Percentage (%)", fontSize = 10.sp) })
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = feeStdStr, onValueChange = { feeStdStr = it }, label = { Text("Standard Fee (₹)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f), shape = RoundedCornerShape(8.dp))
                    OutlinedTextField(value = feeHighStr, onValueChange = { feeHighStr = it }, label = { Text("Fee Above Threshold (₹)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f), shape = RoundedCornerShape(8.dp))
                }
                OutlinedTextField(value = feeThresholdStr, onValueChange = { feeThresholdStr = it }, label = { Text("Threshold Amount (₹)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = feePercentStr, onValueChange = { feePercentStr = it }, label = { Text("Percentage (%)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f), shape = RoundedCornerShape(8.dp))
                    OutlinedTextField(value = feeMinStr, onValueChange = { feeMinStr = it }, label = { Text("Minimum Fee (₹)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f), shape = RoundedCornerShape(8.dp))
                }
                OutlinedTextField(value = feeMaxStr, onValueChange = { feeMaxStr = it }, label = { Text("Maximum Fee (₹) (0 = no cap)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp))

                HorizontalDivider(color = Slate100)
                Text("Bank Share of Inspection", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Navy800)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilterChip(selected = bankShareMode == "percent", onClick = { bankShareMode = "percent" }, label = { Text("Percent (%)", fontSize = 10.sp) })
                    FilterChip(selected = bankShareMode == "fixed", onClick = { bankShareMode = "fixed" }, label = { Text("Fixed (₹)", fontSize = 10.sp) })
                    OutlinedTextField(
                        value = bankShareValStr,
                        onValueChange = { bankShareValStr = it },
                        label = { Text(if (bankShareMode == "percent") "Share %" else "Share ₹") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(8.dp)
                    )
                }
            }
        }

        // Inspection, Branch & WhatsApp (exact labels matching JS SO)
        item {
            SettingsCard("Inspection, Branch & WhatsApp") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = packetRateStr, onValueChange = { packetRateStr = it }, label = { Text("Inspection Amount per Packet (₹) *") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f), shape = RoundedCornerShape(8.dp))
                    OutlinedTextField(value = reminderDaysStr, onValueChange = { reminderDaysStr = it }, label = { Text("Renewal Reminder Days") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f), shape = RoundedCornerShape(8.dp))
                }
                OutlinedTextField(value = rateWhatsapp, onValueChange = { rateWhatsapp = it }, label = { Text("Gold-Rate WhatsApp Number (Settings Target)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = branchName, onValueChange = { branchName = it }, label = { Text("Branch Name") }, singleLine = true, keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words), modifier = Modifier.weight(2f), shape = RoundedCornerShape(8.dp))
                    OutlinedTextField(value = branchCode, onValueChange = { branchCode = it }, label = { Text("Branch Code") }, singleLine = true, keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters), modifier = Modifier.weight(1f), shape = RoundedCornerShape(8.dp))
                }
                OutlinedTextField(value = rateProxy, onValueChange = { rateProxy = it }, label = { Text("Custom Gold Rate Proxy URL (Optional)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp))
            }
        }

        // Cloud Photo Storage (Retention)
        item {
            SettingsCard("Cloud Photo Storage (Retention)") {
                GoogleDriveBackupSection(
                    cloudStorage = settings.cloudStorage,
                    targetEmail = targetDriveEmail,
                    onTargetEmailChange = { targetDriveEmail = it },
                    signedInEmail = currentUser?.email,
                    manualToken = gdriveToken,
                    onManualTokenChange = { gdriveToken = it },
                    isBusy = gdriveBusy,
                    isSyncing = gdriveSyncBusy,
                    pendingPhotoCount = pendingDrivePhotoCount,
                    showManualFallback = showManualDriveToken,
                    onToggleManualFallback = { showManualDriveToken = !showManualDriveToken },
                    onConnectClick = {
                        scope.launch {
                            gdriveBusy = true
                            when (val res = onConnectGoogleDrive(targetDriveEmail.trim().ifBlank { null })) {
                                is DriveAuthResult.Connected -> {
                                    val label = if (res.email.isNotBlank()) "${res.displayName} (${res.email})" else res.displayName
                                    if (res.email.isNotBlank()) targetDriveEmail = res.email
                                    cloudTestOk = true
                                    cloudTestStatus = "Google Drive connected: $label — auto-refresh active."
                                    gdriveBusy = false
                                }
                                is DriveAuthResult.NeedsConsent -> {
                                    gdriveBusy = false
                                    driveConsentLauncher.launch(
                                        IntentSenderRequest.Builder(res.pendingIntent.intentSender).build()
                                    )
                                }
                                is DriveAuthResult.Error -> {
                                    cloudTestOk = false
                                    cloudTestStatus = res.message
                                    gdriveBusy = false
                                }
                            }
                        }
                    },
                    onSwitchDriveAccountClick = {
                        scope.launch {
                            gdriveBusy = true
                            gdriveEnabled = false
                            gdriveToken = ""
                            onDisconnectGoogleDrive()
                            val chosen = targetDriveEmail.trim().takeIf { it.isNotBlank() }
                            targetDriveEmail = chosen.orEmpty()
                            when (val res = onConnectGoogleDrive(chosen)) {
                                is DriveAuthResult.Connected -> {
                                    val label = if (res.email.isNotBlank()) "${res.displayName} (${res.email})" else res.displayName
                                    cloudTestOk = true
                                    cloudTestStatus = "Switched Google Drive to $label."
                                    gdriveBusy = false
                                }
                                is DriveAuthResult.NeedsConsent -> {
                                    gdriveBusy = false
                                    driveConsentLauncher.launch(
                                        IntentSenderRequest.Builder(res.pendingIntent.intentSender).build()
                                    )
                                }
                                is DriveAuthResult.Error -> {
                                    cloudTestOk = false
                                    cloudTestStatus = res.message
                                    gdriveBusy = false
                                }
                            }
                        }
                    },
                    onTestClick = {
                        scope.launch {
                            gdriveBusy = true
                            val (ok, msg) = onTestCloudStorage("gdrive", gdriveToken)
                            cloudTestOk = ok
                            cloudTestStatus = "Google Drive: $msg"
                            gdriveBusy = false
                        }
                    },
                    onSyncPendingClick = {
                        scope.launch {
                            gdriveSyncBusy = true
                            val (uploaded, total) = onSyncPendingDrivePhotos()
                            cloudTestOk = uploaded > 0 || total == 0
                            cloudTestStatus = if (total == 0) {
                                "All photos & KYC PDFs are already stored in Google Drive."
                            } else {
                                "Uploaded $uploaded of $total pending file(s) to 'GoldDesk Photos'."
                            }
                            gdriveSyncBusy = false
                        }
                    },
                    onDisconnectClick = {
                        scope.launch {
                            gdriveEnabled = false
                            gdriveToken = ""
                            onDisconnectGoogleDrive()
                            cloudTestOk = true
                            cloudTestStatus = "Google Drive disconnected."
                        }
                    },
                    onEnableManualToken = {
                        gdriveEnabled = true
                        saveAllSettings()
                    }
                )

                HorizontalDivider(color = Slate100)

                CloudProviderRow(
                    label = "OneDrive Photo Backup",
                    enabled = onedriveEnabled,
                    onToggle = { onedriveEnabled = it },
                    token = onedriveToken,
                    onTokenChange = { onedriveToken = it },
                    onTest = {
                        scope.launch {
                            val (ok, msg) = onTestCloudStorage("onedrive", onedriveToken)
                            cloudTestOk = ok
                            cloudTestStatus = "OneDrive: $msg"
                        }
                    }
                )
                CloudProviderRow(
                    label = "Dropbox Photo Backup",
                    enabled = dropboxEnabled,
                    onToggle = { dropboxEnabled = it },
                    token = dropboxToken,
                    onTokenChange = { dropboxToken = it },
                    onTest = {
                        scope.launch {
                            val (ok, msg) = onTestCloudStorage("dropbox", dropboxToken)
                            cloudTestOk = ok
                            cloudTestStatus = "Dropbox: $msg"
                        }
                    }
                )
                if (cloudTestStatus.isNotBlank()) {
                    Surface(
                        color = if (cloudTestOk) Emerald50 else Rose50,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, if (cloudTestOk) Emerald500.copy(alpha = 0.25f) else Rose500.copy(alpha = 0.25f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            cloudTestStatus,
                            fontSize = 11.sp,
                            color = if (cloudTestOk) Emerald600 else Rose600,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                Button(
                    onClick = saveAllSettings,
                    colors = ButtonDefaults.buttonColors(containerColor = Navy900),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth().testTag("save_settings_button")
                ) {
                    Text("Save All Settings", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        // Non-Working Holiday Calendar (Inline add & delete)
        item {
            SettingsCard("Non-Working Holiday Calendar") {
                if (holidayError.isNotBlank()) {
                    Text(holidayError, color = Rose600, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = newHolidayDate,
                        onValueChange = {
                            newHolidayDate = it
                            if (holidayError.isNotBlank()) holidayError = ""
                        },
                        label = { Text("Date (YYYY-MM-DD)") },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(8.dp)
                    )
                    OutlinedTextField(
                        value = newHolidayName,
                        onValueChange = {
                            newHolidayName = it
                            if (holidayError.isNotBlank()) holidayError = ""
                        },
                        label = { Text("Holiday Name") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(8.dp)
                    )
                    Button(
                        onClick = {
                            val cleanDate = InputValidator.sanitizeText(newHolidayDate, maxLength = 20)
                            val cleanName = InputValidator.sanitizeText(newHolidayName, maxLength = 80)
                            when {
                                !InputValidator.isValidIsoDate(cleanDate) -> {
                                    holidayError = "Holiday date must use YYYY-MM-DD format."
                                }
                                cleanName.isBlank() -> {
                                    holidayError = "Enter a holiday name."
                                }
                                else -> {
                                    holidayError = ""
                                    onAddHoliday(cleanDate, cleanName)
                                    newHolidayName = ""
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Navy900),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text("Add", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        items(holidays, key = { it.id }) { holiday ->
            Surface(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).border(1.dp, CardBorder, RoundedCornerShape(12.dp)),
                color = Color.White
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(holiday.name, fontWeight = FontWeight.Bold, fontSize = 12.sp, color = Navy800)
                        Text(BusinessLogic.formatDateDisplay(holiday.date), fontSize = 10.sp, color = Slate500)
                    }
                    IconButton(onClick = { onDeleteHoliday(holiday.id) }, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete", tint = Rose500, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }

        // Computer Backup & Restore
        item {
            SettingsCard("Computer Backup & Restore") {
                Text(
                    "Export a full GoldDesk JSON backup (customers, loans, inspections, settlements, holidays, settings & preserved photos) or restore from a backup file.",
                    fontSize = 11.sp,
                    color = Slate500
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            val json = onExportBackup()
                            val today = LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE)
                            scope.launch {
                                PosterGenerator.shareBackupFile(context, json, "GoldDesk_Backup_$today.json")
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Navy900),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Export Computer Backup", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = {
                            importLauncher.launch(arrayOf("application/json", "*/*"))
                        },
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Import Backup File", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
                if (backupResultMsg.isNotBlank()) {
                    Text(backupResultMsg, fontSize = 11.sp, color = Teal600, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        item { Spacer(modifier = Modifier.height(16.dp)) }
    }
}

@Composable
private fun SettingsCard(
    title: String,
    trailingBadge: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .border(1.dp, CardBorder, RoundedCornerShape(16.dp)),
        color = Color.White
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(title, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Navy800)
                trailingBadge?.invoke()
            }
            content()
        }
    }
}

@Composable
private fun GoogleDriveBackupSection(
    cloudStorage: CloudStorageSettings,
    targetEmail: String,
    onTargetEmailChange: (String) -> Unit,
    signedInEmail: String?,
    manualToken: String,
    onManualTokenChange: (String) -> Unit,
    isBusy: Boolean,
    isSyncing: Boolean,
    pendingPhotoCount: Int,
    showManualFallback: Boolean,
    onToggleManualFallback: () -> Unit,
    onConnectClick: () -> Unit,
    onSwitchDriveAccountClick: () -> Unit,
    onTestClick: () -> Unit,
    onSyncPendingClick: () -> Unit,
    onDisconnectClick: () -> Unit,
    onEnableManualToken: () -> Unit
) {
    val isConnectedOAuth = cloudStorage.googleDriveEnabled &&
        (cloudStorage.googleDriveAccountName.isNotBlank() || cloudStorage.googleDriveAccountEmail.isNotBlank())
    val isManualOnly = cloudStorage.googleDriveEnabled && !isConnectedOAuth && manualToken.isNotBlank()

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (isConnectedOAuth) Emerald50.copy(alpha = 0.55f) else Slate100.copy(alpha = 0.5f),
        border = BorderStroke(
            1.dp,
            if (isConnectedOAuth) Emerald500.copy(alpha = 0.35f) else CardBorder
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = if (isConnectedOAuth) Icons.Default.CloudDone else Icons.Default.CloudUpload,
                        contentDescription = "Google Drive Backup",
                        tint = if (isConnectedOAuth) Emerald600 else Navy800,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "Google Drive Photo Backup",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = Navy800
                    )
                }
                Surface(
                    color = when {
                        isConnectedOAuth -> Emerald50
                        isManualOnly -> Amber50
                        else -> Color.White
                    },
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, CardBorder)
                ) {
                    Text(
                        text = when {
                            isConnectedOAuth -> "Auto-Refresh"
                            isManualOnly -> "Manual Token"
                            else -> "Not Connected"
                        },
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = when {
                            isConnectedOAuth -> Emerald600
                            isManualOnly -> Gold600
                            else -> Slate500
                        },
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            if (isConnectedOAuth) {
                val accountLabel = listOf(cloudStorage.googleDriveAccountName, cloudStorage.googleDriveAccountEmail)
                    .filter { it.isNotBlank() }
                    .joinToString(" · ")
                Text(
                    text = "Connected to $accountLabel. All new loan photos, portraits & KYC PDFs auto-upload to 'GoldDesk Photos' with zero media bytes in Firestore.",
                    fontSize = 11.sp,
                    color = Slate600
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onTestClick,
                        enabled = !isBusy && !isSyncing,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.heightIn(min = 48.dp).testTag("test_gdrive_button")
                    ) {
                        if (isBusy) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Test", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    if (pendingPhotoCount > 0) {
                        Button(
                            onClick = onSyncPendingClick,
                            enabled = !isBusy && !isSyncing,
                            colors = ButtonDefaults.buttonColors(containerColor = Navy900),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("sync_pending_gdrive_button")
                        ) {
                            if (isSyncing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    color = Color.White,
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Text("Upload $pendingPhotoCount Pending File(s)", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    OutlinedButton(
                        onClick = onDisconnectClick,
                        enabled = !isBusy && !isSyncing,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.heightIn(min = 48.dp).testTag("disconnect_gdrive_button")
                    ) {
                        Icon(Icons.Default.LinkOff, contentDescription = "Disconnect Google Drive", tint = Rose600, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Disconnect", fontSize = 11.sp, color = Rose600, fontWeight = FontWeight.Bold)
                    }
                }
                OutlinedButton(
                    onClick = onSwitchDriveAccountClick,
                    enabled = !isBusy && !isSyncing,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("switch_gdrive_account_button")
                ) {
                    Icon(Icons.Default.SwapHoriz, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Switch Drive Google Account", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            } else {
                Text(
                    text = "Connect Google Drive to store all loan photos and KYC PDFs in your own Drive (Firestore holds text records & Drive links only). If your Drive space fills up later, you can archive closed-loan files or switch to another Google Drive account here.",
                    fontSize = 11.sp,
                    color = Slate600
                )
                OutlinedTextField(
                    value = targetEmail,
                    onValueChange = onTargetEmailChange,
                    label = { Text("Google Drive Account Email (Optional)") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.AccountCircle,
                            contentDescription = "Google Drive Account",
                            tint = Navy800
                        )
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth().testTag("gdrive_target_email_input")
                )
                if (!signedInEmail.isNullOrBlank() || targetEmail.isNotBlank()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (!signedInEmail.isNullOrBlank()) {
                            FilterChip(
                                selected = targetEmail.trim().equals(signedInEmail, ignoreCase = true),
                                onClick = { onTargetEmailChange(signedInEmail) },
                                label = { Text(signedInEmail, fontSize = 10.sp) }
                            )
                        }
                        if (targetEmail.isNotBlank()) {
                            FilterChip(
                                selected = false,
                                onClick = { onTargetEmailChange("") },
                                label = { Text("Ask on Device", fontSize = 10.sp) }
                            )
                        }
                    }
                }
                Button(
                    onClick = onConnectClick,
                    enabled = !isBusy,
                    colors = ButtonDefaults.buttonColors(containerColor = Navy900),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("connect_google_drive_button")
                ) {
                    if (isBusy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = Color.White,
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Connecting...", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    } else {
                        Icon(Icons.Default.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            if (isManualOnly) "Upgrade to Auto-Refresh Google Drive" else "Connect Google Drive (${targetEmail.trim().ifBlank { "Choose Account" }})",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            TextButton(
                onClick = onToggleManualFallback,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(
                    text = if (showManualFallback) "Hide Manual Token Fallback" else "Advanced: Use Manual Access Token",
                    fontSize = 11.sp,
                    color = Slate500
                )
            }

            AnimatedVisibility(visible = showManualFallback) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = manualToken,
                            onValueChange = onManualTokenChange,
                            label = { Text("Manual Access Token") },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(8.dp),
                            singleLine = true
                        )
                        OutlinedButton(
                            onClick = onTestClick,
                            modifier = Modifier.heightIn(min = 48.dp),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text("Test", fontSize = 11.sp)
                        }
                    }
                    OutlinedButton(
                        onClick = onEnableManualToken,
                        enabled = manualToken.isNotBlank(),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text("Save Manual Token", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun CloudProviderRow(
    label: String,
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
    token: String,
    onTokenChange: (String) -> Unit,
    onTest: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = enabled, onCheckedChange = onToggle)
            Spacer(modifier = Modifier.width(4.dp))
            Text(label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Navy800)
        }
        if (enabled) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = token,
                    onValueChange = onTokenChange,
                    label = { Text("Access Token") },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(8.dp),
                    singleLine = true
                )
                OutlinedButton(
                    onClick = onTest,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Test", fontSize = 11.sp)
                }
            }
        }
    }
}
