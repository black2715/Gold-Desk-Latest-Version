package com.example

import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.AuthManager
import com.example.data.GoldDeskRepository
import com.example.data.GoldRateFetcher
import com.example.model.*
import com.example.security.AppCheckInitializer
import com.example.security.InputValidator
import com.example.ui.components.*
import com.example.ui.dialogs.*
import com.example.ui.screens.*
import com.example.ui.theme.*
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter

class MainActivity : FragmentActivity() {

    private lateinit var repository: GoldDeskRepository
    private lateinit var authManager: AuthManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(
                Color.parseColor("#F4F6FA"),
                Color.parseColor("#F4F6FA")
            ),
            navigationBarStyle = SystemBarStyle.dark(
                Color.parseColor("#0E1628")
            )
        )
        applyHighestRefreshRate()

        AppCheckInitializer.configureAppCheck(this, intent)
        repository = GoldDeskRepository(applicationContext)
        authManager = AuthManager(this)

        setContent {
            GoldDeskTheme {
                GoldDeskApp(repository = repository, authManager = authManager)
            }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        applyHighestRefreshRate()
    }

    override fun onResume() {
        super.onResume()
        applyHighestRefreshRate()
        if (::authManager.isInitialized) {
            authManager.checkPendingAuthResult()
        }
    }

    private fun applyHighestRefreshRate() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        try {
            val activeDisplay = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                display
            } else {
                @Suppress("DEPRECATION")
                windowManager.defaultDisplay
            } ?: return
            val currentMode = activeDisplay.mode ?: return
            val bestMode = activeDisplay.supportedModes
                .filter {
                    it.physicalWidth == currentMode.physicalWidth &&
                        it.physicalHeight == currentMode.physicalHeight
                }
                .maxByOrNull { it.refreshRate }
                ?: activeDisplay.supportedModes.maxByOrNull { it.refreshRate }
                ?: return
            val attrs = window.attributes
            if (attrs.preferredDisplayModeId != bestMode.modeId || attrs.preferredRefreshRate != bestMode.refreshRate) {
                attrs.preferredDisplayModeId = bestMode.modeId
                attrs.preferredRefreshRate = bestMode.refreshRate
                window.attributes = attrs
            }
        } catch (_: Exception) {
        }
    }
}

@Composable
fun GoldDeskApp(
    repository: GoldDeskRepository,
    authManager: AuthManager
) {
    val scope = rememberCoroutineScope()
    var currentTab by remember { mutableStateOf(NavTab.DASHBOARD) }
    val saveableStateHolder = rememberSaveableStateHolder()

    val customers by repository.customers.collectAsStateWithLifecycle()
    val loans by repository.loans.collectAsStateWithLifecycle()
    val inspections by repository.inspections.collectAsStateWithLifecycle()
    val externalInspections by repository.externalInspections.collectAsStateWithLifecycle()
    val payments by repository.payments.collectAsStateWithLifecycle()
    val receivables by repository.receivables.collectAsStateWithLifecycle()
    val holidays by repository.holidays.collectAsStateWithLifecycle()
    val photos by repository.photos.collectAsStateWithLifecycle()
    val settings by repository.settings.collectAsStateWithLifecycle()
    val isOnline by repository.isOnline.collectAsStateWithLifecycle()
    val syncStatus by repository.syncStatus.collectAsStateWithLifecycle()
    val settingsSyncInfo by repository.settingsSyncInfo.collectAsStateWithLifecycle()
    val completedInitialSyncUid by repository.completedInitialSyncUid.collectAsStateWithLifecycle()
    val currentUser by authManager.currentUser.collectAsStateWithLifecycle()
    val authLoading by authManager.isLoading.collectAsStateWithLifecycle()
    val authError by authManager.errorMessage.collectAsStateWithLifecycle()

    // Dialog states
    var customerDialogTarget by remember { mutableStateOf<Customer?>(null) }
    var showCustomerDialog by remember { mutableStateOf(false) }
    var customerDetailTarget by remember { mutableStateOf<Customer?>(null) }

    var loanDialogTarget by remember { mutableStateOf<Loan?>(null) }
    var showLoanDialog by remember { mutableStateOf(false) }
    var loanDetailTarget by remember { mutableStateOf<Loan?>(null) }

    var deleteCustomerTarget by remember { mutableStateOf<Customer?>(null) }
    var deleteLoanTarget by remember { mutableStateOf<Loan?>(null) }

    var renewLoanTarget by remember { mutableStateOf<Loan?>(null) }
    var reminderDialogTarget by remember { mutableStateOf<Pair<Loan, Customer>?>(null) }

    var inspectionDialogTarget by remember { mutableStateOf<Inspection?>(null) }
    var showInspectionDialog by remember { mutableStateOf(false) }
    var externalInspectionDialogTarget by remember { mutableStateOf<ExternalInspection?>(null) }
    var showExternalInspectionDialog by remember { mutableStateOf(false) }

    var paymentDialogConfig by remember { mutableStateOf<Triple<Payment?, String, Double>?>(null) }
    var paymentLogTarget by remember { mutableStateOf<Payment?>(null) }

    var showAddReceivableDialog by remember { mutableStateOf(false) }
    var receiptTargetReceivable by remember { mutableStateOf<Receivable?>(null) }

    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        repository.toastEvent.collect { (msg, _) ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    // Auto-fetch rate using 7 PM cutoff when effective date isn't already fetched.
    // When signed in, wait until initial cloud sync completes so remote Gmail settings load first.
    LaunchedEffect(currentUser?.uid, completedInitialSyncUid, settings.rateProxy) {
        val signedInUid = currentUser?.uid
        if (signedInUid != null && completedInitialSyncUid != signedInUid) return@LaunchedEffect
        val effectiveDate = BusinessLogic.getEffectiveRateDate()
        val latest = repository.settings.value
        if (latest.rate <= 0 || latest.rateSavedFor != effectiveDate) {
            val liveRate = GoldRateFetcher.fetchLiveGoldRate(latest.rateProxy)
            if (liveRate.ok && !InputValidator.isRateDeviationAboveThreshold(liveRate.rate, latest.rate)) {
                repository.applyFetchedGoldRate(liveRate, effectiveDate, isAutoStartup = true)
            }
        }
    }

    BackHandler(enabled = currentTab != NavTab.DASHBOARD) {
        currentTab = NavTab.DASHBOARD
    }

    val todayStr = remember { LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE) }
    val settlementSummary = remember(loans, payments, settings, receivables) {
        BusinessLogic.calculateSettlements(loans, payments, settings, receivables)
    }
    val settlementsDueCount = remember(settlementSummary) {
        listOf(settlementSummary.a2, settlementSummary.helper).count { it.pending > 0 }
    }
    val overdueCount = remember(loans, settings, todayStr) {
        BusinessLogic.getActiveRenewalQueue(loans, settings, todayStr)
            .count { BusinessLogic.getLoanRenewalState(it, todayStr) != "Upcoming" }
    }

    // Strictly reserve navigation bar (bottom and sides in landscape) with opaque Navy950
    // and status bar / display cutout with CanvasBg so ZERO app content ever renders under system bars.
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Navy950)
            .windowInsetsPadding(WindowInsets.navigationBars)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(CanvasBg)
                .windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.displayCutout))
        ) {
            BoxWithConstraints(modifier = Modifier.fillMaxSize().background(CanvasBg)) {
                val isDesktop = maxWidth >= 720.dp

                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    containerColor = CanvasBg,
                    snackbarHost = {
                        SnackbarHost(
                            hostState = snackbarHostState,
                            modifier = Modifier.imePadding()
                        )
                    },
                    contentWindowInsets = WindowInsets(0.dp),
                    bottomBar = {
                        if (!isDesktop) {
                            MobileBottomScrollableNav(
                                currentTab = currentTab,
                                onTabSelected = { currentTab = it },
                                settlementsDue = settlementsDueCount,
                                overdueCount = overdueCount
                            )
                        }
                    }
                ) { paddingValues ->
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(paddingValues)
                            .consumeWindowInsets(paddingValues)
                    ) {
                        if (isDesktop) {
                            DesktopSidebar(
                                currentTab = currentTab,
                                onTabSelected = { currentTab = it },
                                settlementsDue = settlementsDueCount,
                                overdueCount = overdueCount,
                                appraiserName = settings.appraiser1Name,
                                userEmail = currentUser?.email,
                                isOnline = isOnline
                            )
                        }

                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .imePadding()
                        ) {
                            TopHeader(
                                currentTabTitle = currentTab.title,
                                isOnline = isOnline,
                                isAuthLoading = authLoading,
                                currentUser = currentUser,
                                syncStatus = syncStatus,
                                onSyncNowClick = {
                                    scope.launch {
                                        repository.syncNow(forceAdoptAllLocal = true, showResultToast = true)
                                    }
                                },
                                onSignInClick = {
                                    scope.launch { authManager.signInWithGoogle() }
                                },
                                onSignOutClick = {
                                    repository.clearVolatileTokens()
                                    scope.launch { authManager.signOut() }
                                }
                            )

                    if (!authError.isNullOrBlank()) {
                        Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                            AuthErrorBanner(
                                error = authError!!,
                                isLoading = authLoading,
                                onBrowserSignInClick = {
                                    scope.launch { authManager.signInWithGoogleViaBrowser() }
                                },
                                onFallbackSignInClick = {
                                    scope.launch { authManager.signInWithDeviceAccountPicker() }
                                },
                                onDismiss = { authManager.clearError() }
                            )
                        }
                    }

                    if (!authLoading && currentUser == null) {
                        Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                            CloudSyncPromoBanner(
                                isLoading = authLoading,
                                onSignInClick = {
                                    scope.launch { authManager.signInWithGoogle() }
                                }
                            )
                        }
                    }

                    val onNavigateToTab = remember<(NavTab) -> Unit> { { currentTab = it } }
                    val onOpenNewLoanDialog = remember<() -> Unit> {
                        {
                            loanDialogTarget = null
                            showLoanDialog = true
                        }
                    }
                    val onEditExistingLoan = remember<(Loan) -> Unit> {
                        { loan ->
                            loanDialogTarget = loan
                            showLoanDialog = true
                        }
                    }
                    val onViewLoanDetail = remember<(Loan) -> Unit> { { loanDetailTarget = it } }
                    val onOpenRenewLoan = remember<(Loan) -> Unit> { { renewLoanTarget = it } }
                    val onDeleteLoanConfirm = remember<(Loan) -> Unit> { { deleteLoanTarget = it } }
                    val onOpenNewCustomerDialog = remember<() -> Unit> {
                        {
                            customerDialogTarget = null
                            showCustomerDialog = true
                        }
                    }
                    val onEditExistingCustomer = remember<(Customer) -> Unit> {
                        { cust ->
                            customerDialogTarget = cust
                            showCustomerDialog = true
                        }
                    }
                    val onViewCustomerDetail = remember<(Customer) -> Unit> { { customerDetailTarget = it } }
                    val onDeleteCustomerConfirm = remember<(Customer) -> Unit> { { deleteCustomerTarget = it } }
                    val onOpenReminder = remember<(Loan, Customer) -> Unit> {
                        { loan, cust -> reminderDialogTarget = loan to cust }
                    }

                    Box(modifier = Modifier.weight(1f)) {
                        saveableStateHolder.SaveableStateProvider(key = currentTab) {
                            when (currentTab) {
                                                NavTab.DASHBOARD -> DashboardScreen(
                                                    loans = loans,
                                                    inspections = inspections,
                                                    payments = payments,
                                                    receivables = receivables,
                                                    settings = settings,
                                                    onNavigate = onNavigateToTab,
                                                    onOpenNewLoan = onOpenNewLoanDialog,
                                                    onOpenNewCustomer = onOpenNewCustomerDialog,
                                                    precomputedSettlements = settlementSummary
                                                )

                                                NavTab.CUSTOMERS -> CustomersScreen(
                                                    customers = customers,
                                                    loans = loans,
                                                    photos = photos,
                                                    onOpenNewCustomer = onOpenNewCustomerDialog,
                                                    onEditCustomer = onEditExistingCustomer,
                                                    onViewCustomerLoans = onViewCustomerDetail,
                                                    onDeleteCustomer = onDeleteCustomerConfirm
                                                )

                                                NavTab.LOANS -> LoansScreen(
                                                    loans = loans,
                                                    customers = customers,
                                                    settings = settings,
                                                    onOpenNewLoan = onOpenNewLoanDialog,
                                                    onEditLoan = onEditExistingLoan,
                                                    onViewLoan = onViewLoanDetail,
                                                    onRenewLoan = onOpenRenewLoan,
                                                    onDeleteLoan = onDeleteLoanConfirm
                                                )

                                                NavTab.INSPECTION -> InspectionScreen(
                                                    inspections = inspections,
                                                    settings = settings,
                                                    onOpenNewInspection = {
                                                        inspectionDialogTarget = null
                                                        showInspectionDialog = true
                                                    },
                                                    onEditInspection = {
                                                        inspectionDialogTarget = it
                                                        showInspectionDialog = true
                                                    },
                                                    onDeleteInspection = { scope.launch { repository.deleteInspection(it, awaitCloudSync = false) } },
                                                    onToggleInspectionStatus = { insp ->
                                                        val isCurrentlyReceived = BusinessLogic.getPendingDue(insp.charge, insp.received) <= 0.0 && insp.charge > 0.0
                                                        val nextReceived = if (isCurrentlyReceived) 0.0 else insp.charge
                                                        scope.launch {
                                                            repository.saveInspection(insp.copy(received = nextReceived), awaitCloudSync = false)
                                                        }
                                                    },
                                                    externalInspections = externalInspections,
                                                    onOpenNewExternalInspection = {
                                                        externalInspectionDialogTarget = null
                                                        showExternalInspectionDialog = true
                                                    },
                                                    onEditExternalInspection = {
                                                        externalInspectionDialogTarget = it
                                                        showExternalInspectionDialog = true
                                                    },
                                                    onDeleteExternalInspection = { scope.launch { repository.deleteExternalInspection(it, awaitCloudSync = false) } }
                                                )

                                                NavTab.SETTLEMENTS -> SettlementsScreen(
                                                    loans = loans,
                                                    payments = payments,
                                                    receivables = receivables,
                                                    settings = settings,
                                                    onOpenPaymentModal = { acct, presetAmt ->
                                                        paymentDialogConfig = Triple(null, acct, presetAmt)
                                                    },
                                                    onCorrectPayment = { existing ->
                                                        paymentDialogConfig = Triple(existing, existing.acct, existing.amount)
                                                    },
                                                    onOpenLogModal = { paymentLogTarget = it },
                                                    onReversePayment = { scope.launch { repository.reversePayment(it, awaitCloudSync = false) } }
                                                )

                                                NavTab.RENEWALS -> RenewalsScreen(
                                                    loans = loans,
                                                    customers = customers,
                                                    settings = settings,
                                                    onOpenRenewModal = onOpenRenewLoan,
                                                    onOpenReminderModal = onOpenReminder,
                                                    onViewLoan = onViewLoanDetail
                                                )

                                                NavTab.RATES -> GoldRateScreen(
                                                    settings = settings,
                                                    onSaveSettings = { scope.launch { repository.saveSettings(it, awaitCloudSync = false) } }
                                                )

                                                NavTab.ANALYTICS -> AnalyticsScreen(
                                                    customers = customers,
                                                    loans = loans,
                                                    inspections = inspections,
                                                    payments = payments,
                                                    receivables = receivables,
                                                    settings = settings,
                                                    onOpenAddReceivable = { showAddReceivableDialog = true },
                                                    onOpenRecordReceipt = { receiptTargetReceivable = it },
                                                    onExportBackup = { repository.exportBackupJson() }
                                                )

                                                NavTab.SETTINGS -> {
                                                    val pendingDriveCount = remember(photos) {
                                                        photos.count {
                                                            (it.mimeType == "image/jpeg" || it.mimeType == "application/pdf") &&
                                                                (it.storageProvider != "gdrive" || it.cloudUrl.isBlank()) &&
                                                                it.dataUrl.contains("base64,")
                                                        }
                                                    }
                                                    val sessionTokens = remember(currentUser?.uid, settings.updatedAt) {
                                                        repository.getVolatileCloudTokens()
                                                    }
                                                    SettingsScreen(
                                                        settings = settings,
                                                        holidays = holidays,
                                                        currentUser = currentUser,
                                                        syncStatus = syncStatus,
                                                        settingsSyncInfo = settingsSyncInfo,
                                                        pendingDrivePhotoCount = pendingDriveCount,
                                                        initialVolatileTokens = sessionTokens,
                                                        onVolatileTokensUpdated = { g, o, d -> repository.setVolatileCloudTokens(g, o, d) },
                                                        onSaveSettings = { scope.launch { repository.saveSettings(it, awaitCloudSync = false) } },
                                                        onAddHoliday = { date, name -> scope.launch { repository.saveHoliday(date, name, awaitCloudSync = false) } },
                                                        onDeleteHoliday = { scope.launch { repository.deleteHoliday(it, awaitCloudSync = false) } },
                                                        onExportBackup = { repository.exportBackupJson() },
                                                        onImportBackupJson = { json -> repository.importBackupJson(json) },
                                                        onTestCloudStorage = { provider, token -> repository.testCloudStorageConnection(provider, token) },
                                                        onConnectGoogleDrive = { preferredEmail -> repository.connectGoogleDrive(preferredEmail) },
                                                        onCompleteGoogleDriveAuth = { data -> repository.completeGoogleDriveAuthorization(data) },
                                                        onDisconnectGoogleDrive = { repository.disconnectGoogleDrive() },
                                                        onSyncPendingDrivePhotos = { repository.syncPendingPhotosToGoogleDrive() },
                                                        onSyncSettingsOnly = { repository.syncSettingsOnly(showResultToast = true) },
                                                        onSyncNow = { repository.syncNow(forceAdoptAllLocal = true, showResultToast = true) },
                                                        onSignIn = {
                                                            scope.launch { authManager.signInWithGoogle() }
                                                        },
                                                        onSwitchAccount = {
                                                            repository.clearVolatileTokens()
                                                            scope.launch { authManager.switchGoogleAccount() }
                                                        },
                                                        onSignOut = {
                                                            repository.clearVolatileTokens()
                                                            scope.launch { authManager.signOut() }
                                                        }
                                                    )
                                                }
                            }
                        }
                    }

                    if (!isOnline) {
                        Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                            OfflineModeBanner()
                        }
                    }
                }
            }
        }
            }
        }
    }

    if (showCustomerDialog) {
        CustomerDialog(
            customer = customerDialogTarget,
            existingPhotos = photos,
            existingCustomers = customers,
            onOpenExistingCustomer = { existingCust ->
                showCustomerDialog = false
                customerDialogTarget = null
                customerDetailTarget = existingCust
            },
            onDismiss = {
                showCustomerDialog = false
                customerDialogTarget = null
            },
            onSave = { c, photoUri, removePhoto, kycUris, removedKycIds ->
                showCustomerDialog = false
                customerDialogTarget = null
                scope.launch {
                    repository.saveCustomer(
                        customer = c,
                        newCustomerPhotoUri = photoUri,
                        removeExistingPhoto = removePhoto,
                        newKycUris = kycUris,
                        removedKycPhotoIds = removedKycIds,
                        awaitCloudSync = false
                    )
                }
            }
        )
    }

    if (customerDetailTarget != null) {
        val activeDetailCustomer = customers.find { it.id == customerDetailTarget!!.id } ?: customerDetailTarget!!
        CustomerDetailDialog(
            customer = activeDetailCustomer,
            loans = loans,
            photos = photos,
            allCustomers = customers,
            onDismiss = { customerDetailTarget = null },
            onEditCustomer = {
                customerDialogTarget = activeDetailCustomer
                customerDetailTarget = null
                showCustomerDialog = true
            },
            onDeleteCustomer = {
                deleteCustomerTarget = activeDetailCustomer
                customerDetailTarget = null
            },
            onOpenLoan = { loan ->
                customerDetailTarget = null
                loanDetailTarget = loan
            },
            onOpenLinkedCustomer = { linkedCust ->
                customerDetailTarget = linkedCust
            },
            onLinkCustomer = { targetId, reason ->
                scope.launch {
                    repository.linkCustomers(activeDetailCustomer.id, targetId, reason, awaitCloudSync = false)
                }
            },
            onUnlinkCustomer = { targetId ->
                scope.launch {
                    repository.unlinkCustomers(activeDetailCustomer.id, targetId, awaitCloudSync = false)
                }
            },
            onLoadDrivePhoto = { photo -> repository.loadDrivePhotoLocally(photo.id) }
        )
    }

    if (deleteCustomerTarget != null) {
        val impact = remember(deleteCustomerTarget, customers, loans, photos, payments, receivables, settings) {
            repository.getCustomerDeleteImpact(deleteCustomerTarget!!.id)
        }
        if (impact != null) {
            DeleteCustomerConfirmDialog(
                impact = impact,
                settings = settings,
                onDismiss = { deleteCustomerTarget = null },
                onConfirmDelete = { deleteLinkedLoans ->
                    val targetId = deleteCustomerTarget!!.id
                    deleteCustomerTarget = null
                    scope.launch {
                        repository.deleteCustomer(targetId, deleteLinkedLoans = deleteLinkedLoans, awaitCloudSync = false)
                    }
                }
            )
        } else {
            deleteCustomerTarget = null
        }
    }

    if (showLoanDialog) {
        LoanDialog(
            loan = loanDialogTarget,
            customers = customers,
            existingLoans = loans,
            existingPhotos = photos,
            settings = settings,
            onOpenExistingCustomer = { existingCust ->
                showLoanDialog = false
                loanDialogTarget = null
                customerDetailTarget = existingCust
            },
            onDismiss = {
                showLoanDialog = false
                loanDialogTarget = null
            },
            onSave = { loanObj, newCustomerObj, goldUri, appUri, removedPhotoIds ->
                showLoanDialog = false
                loanDialogTarget = null
                scope.launch {
                    val resolvedLoan = if (newCustomerObj != null) {
                        val savedCust = repository.saveCustomer(newCustomerObj, awaitCloudSync = false)
                        loanObj.copy(cid = savedCust.id)
                    } else {
                        loanObj
                    }
                    repository.saveLoan(
                        loan = resolvedLoan,
                        goldPhotoUri = goldUri,
                        appPhotoUri = appUri,
                        removedPhotoIds = removedPhotoIds,
                        awaitCloudSync = false
                    )
                }
            },
            onLoadDrivePhoto = { photo -> repository.loadDrivePhotoLocally(photo.id) }
        )
    }

    if (loanDetailTarget != null) {
        val cust = customers.find { it.id == loanDetailTarget!!.cid }
        LoanDetailDialog(
            loan = loanDetailTarget!!,
            customer = cust,
            photos = photos,
            settings = settings,
            onDismiss = { loanDetailTarget = null },
            onEditLoan = {
                loanDialogTarget = loanDetailTarget
                loanDetailTarget = null
                showLoanDialog = true
            },
            onDeleteLoan = {
                deleteLoanTarget = loanDetailTarget
                loanDetailTarget = null
            },
            onLoadDrivePhoto = { photo -> repository.loadDrivePhotoLocally(photo.id) }
        )
    }

    if (deleteLoanTarget != null) {
        val impact = remember(deleteLoanTarget, loans, customers, photos, payments, receivables, settings) {
            repository.getLoanDeleteImpact(deleteLoanTarget!!.id)
        }
        if (impact != null) {
            DeleteLoanConfirmDialog(
                impact = impact,
                settings = settings,
                onDismiss = { deleteLoanTarget = null },
                onConfirmDelete = {
                    val targetId = deleteLoanTarget!!.id
                    deleteLoanTarget = null
                    scope.launch {
                        repository.deleteLoan(targetId, awaitCloudSync = false)
                    }
                }
            )
        } else {
            deleteLoanTarget = null
        }
    }

    if (renewLoanTarget != null) {
        RenewLoanDialog(
            oldLoan = renewLoanTarget!!,
            existingLoans = loans,
            customers = customers,
            onDismiss = { renewLoanTarget = null },
            onConfirmRenew = { ledger, amt, date, renDate, applyCharge, notes ->
                val oldId = renewLoanTarget!!.id
                renewLoanTarget = null
                scope.launch {
                    repository.renewLoan(
                        oldLoanId = oldId,
                        newLedger = ledger,
                        newAmount = amt,
                        newDate = date,
                        newRenewalDate = renDate,
                        applyCharge = applyCharge,
                        notes = notes,
                        awaitCloudSync = false
                    )
                }
            },
            onConfirmClose = { note ->
                val oldId = renewLoanTarget!!.id
                renewLoanTarget = null
                scope.launch {
                    repository.closeLoan(oldId, note, awaitCloudSync = false)
                }
            }
        )
    }

    if (reminderDialogTarget != null) {
        val (targetLoan, targetCust) = reminderDialogTarget!!
        val resolvedLoan = loans.find { it.id == targetLoan.id } ?: targetLoan
        val resolvedCustomer = customers.find { it.id == resolvedLoan.cid } ?: targetCust
        ReminderNoticeDialog(
            loan = resolvedLoan,
            customer = resolvedCustomer,
            settings = settings,
            onSaveDefaultLayout = { remSettings ->
                scope.launch {
                    repository.saveSettings(settings.copy(reminder = remSettings), awaitCloudSync = false)
                }
            },
            onDismiss = { reminderDialogTarget = null }
        )
    }

    if (showInspectionDialog) {
        InspectionDialog(
            inspection = inspectionDialogTarget,
            settings = settings,
            onDismiss = {
                showInspectionDialog = false
                inspectionDialogTarget = null
            },
            onSave = { insp ->
                showInspectionDialog = false
                inspectionDialogTarget = null
                scope.launch {
                    repository.saveInspection(insp, awaitCloudSync = false)
                }
            }
        )
    }

    if (showExternalInspectionDialog) {
        ExternalInspectionDialog(
            externalInspection = externalInspectionDialogTarget,
            onDismiss = {
                showExternalInspectionDialog = false
                externalInspectionDialogTarget = null
            },
            onSave = { ext ->
                showExternalInspectionDialog = false
                externalInspectionDialogTarget = null
                scope.launch {
                    repository.saveExternalInspection(ext, awaitCloudSync = false)
                }
            }
        )
    }

    if (paymentDialogConfig != null) {
        val (existing, acct, presetAmt) = paymentDialogConfig!!
        val acctSummary = if (acct == "a2") settlementSummary.a2 else settlementSummary.helper
        RecordPaymentDialog(
            existingPayment = existing,
            presetAccount = acct,
            presetAmount = presetAmt,
            pendingLimit = acctSummary.pending,
            accruedAmount = acctSummary.accrued,
            paidAmount = acctSummary.paid,
            settings = settings,
            onDismiss = { paymentDialogConfig = null },
            onConfirmPayment = { paymentObj ->
                paymentDialogConfig = null
                scope.launch {
                    repository.recordPayment(paymentObj, awaitCloudSync = false)
                }
            }
        )
    }

    if (paymentLogTarget != null) {
        PaymentLogDialog(
            payment = paymentLogTarget!!,
            onDismiss = { paymentLogTarget = null }
        )
    }

    if (showAddReceivableDialog) {
        AddReceivableDialog(
            onDismiss = { showAddReceivableDialog = false },
            onSave = { date, amount, desc ->
                showAddReceivableDialog = false
                scope.launch {
                    repository.saveReceivable(
                        Receivable(sourceDate = date, amount = amount, description = desc),
                        awaitCloudSync = false
                    )
                }
            }
        )
    }

    if (receiptTargetReceivable != null) {
        RecordReceiptDialog(
            receivable = receiptTargetReceivable!!,
            onDismiss = { receiptTargetReceivable = null },
            onConfirm = { amount, date, ref ->
                val recId = receiptTargetReceivable!!.id
                receiptTargetReceivable = null
                scope.launch {
                    repository.recordReceivableReceipt(
                        recId = recId,
                        amount = amount,
                        date = date,
                        ref = ref,
                        awaitCloudSync = false
                    )
                }
            }
        )
    }
}
