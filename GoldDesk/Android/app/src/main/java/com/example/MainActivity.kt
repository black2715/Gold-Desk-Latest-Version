package com.example

import android.graphics.Color
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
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

        AppCheckInitializer.configureAppCheck(this, intent)
        repository = GoldDeskRepository(applicationContext)
        authManager = AuthManager(this)

        setContent {
            GoldDeskTheme {
                GoldDeskApp(repository = repository, authManager = authManager)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (::authManager.isInitialized) {
            authManager.checkPendingAuthResult()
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

    val customers by repository.customers.collectAsStateWithLifecycle()
    val loans by repository.loans.collectAsStateWithLifecycle()
    val inspections by repository.inspections.collectAsStateWithLifecycle()
    val payments by repository.payments.collectAsStateWithLifecycle()
    val receivables by repository.receivables.collectAsStateWithLifecycle()
    val holidays by repository.holidays.collectAsStateWithLifecycle()
    val photos by repository.photos.collectAsStateWithLifecycle()
    val settings by repository.settings.collectAsStateWithLifecycle()
    val isOnline by repository.isOnline.collectAsStateWithLifecycle()
    val syncStatus by repository.syncStatus.collectAsStateWithLifecycle()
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

    var paymentDialogConfig by remember { mutableStateOf<Triple<Payment?, String, Double>?>(null) }
    var paymentLogTarget by remember { mutableStateOf<Payment?>(null) }

    var showAddReceivableDialog by remember { mutableStateOf(false) }
    var receiptTargetReceivable by remember { mutableStateOf<Receivable?>(null) }

    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val activity = remember(context) { context as? FragmentActivity }

    val shouldSecureWindow =
        currentTab in setOf(NavTab.CUSTOMERS, NavTab.LOANS, NavTab.RENEWALS) ||
        showCustomerDialog ||
        customerDetailTarget != null ||
        deleteCustomerTarget != null ||
        showLoanDialog ||
        loanDetailTarget != null ||
        deleteLoanTarget != null ||
        renewLoanTarget != null ||
        reminderDialogTarget != null

    DisposableEffect(activity, shouldSecureWindow) {
        val win = activity?.window
        if (win != null) {
            if (shouldSecureWindow) {
                win.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            } else {
                win.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
        onDispose { }
    }

    LaunchedEffect(Unit) {
        repository.toastEvent.collect { (msg, _) ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    // Auto-fetch rate using 7 PM cutoff when effective date isn't already fetched
    LaunchedEffect(settings.rateProxy) {
        val effectiveDate = BusinessLogic.getEffectiveRateDate()
        val latest = repository.settings.value
        if (latest.rate <= 0 || latest.rateSavedFor != effectiveDate) {
            val liveRate = GoldRateFetcher.fetchLiveGoldRate(latest.rateProxy)
            if (liveRate.ok && !InputValidator.isRateDeviationAboveThreshold(liveRate.rate, latest.rate)) {
                repository.applyFetchedGoldRate(liveRate, effectiveDate)
            }
        }
    }

    BackHandler(enabled = currentTab != NavTab.DASHBOARD) {
        currentTab = NavTab.DASHBOARD
    }

    val todayStr = remember { LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE) }
    val settlementSummary = remember(loans, payments, settings) {
        BusinessLogic.calculateSettlements(loans, payments, settings)
    }
    val settlementsDueCount = remember(settlementSummary) {
        listOf(settlementSummary.a2, settlementSummary.hA1).count { it.pending > 0 }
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

                    Box(modifier = Modifier.weight(1f)) {
                        when (currentTab) {
                            NavTab.DASHBOARD -> DashboardScreen(
                                loans = loans,
                                inspections = inspections,
                                payments = payments,
                                receivables = receivables,
                                settings = settings,
                                onNavigate = { currentTab = it },
                                onOpenNewLoan = {
                                    loanDialogTarget = null
                                    showLoanDialog = true
                                },
                                onOpenNewCustomer = {
                                    customerDialogTarget = null
                                    showCustomerDialog = true
                                }
                            )

                            NavTab.CUSTOMERS -> CustomersScreen(
                                customers = customers,
                                loans = loans,
                                photos = photos,
                                onOpenNewCustomer = {
                                    customerDialogTarget = null
                                    showCustomerDialog = true
                                },
                                onEditCustomer = {
                                    customerDialogTarget = it
                                    showCustomerDialog = true
                                },
                                onViewCustomerLoans = { customerDetailTarget = it },
                                onDeleteCustomer = { deleteCustomerTarget = it }
                            )

                            NavTab.LOANS -> LoansScreen(
                                loans = loans,
                                customers = customers,
                                settings = settings,
                                onOpenNewLoan = {
                                    loanDialogTarget = null
                                    showLoanDialog = true
                                },
                                onEditLoan = {
                                    loanDialogTarget = it
                                    showLoanDialog = true
                                },
                                onViewLoan = { loanDetailTarget = it },
                                onRenewLoan = { renewLoanTarget = it },
                                onDeleteLoan = { deleteLoanTarget = it }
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
                                onDeleteInspection = { scope.launch { repository.deleteInspection(it) } }
                            )

                            NavTab.SETTLEMENTS -> SettlementsScreen(
                                loans = loans,
                                payments = payments,
                                settings = settings,
                                onOpenPaymentModal = { acct, presetAmt ->
                                    paymentDialogConfig = Triple(null, acct, presetAmt)
                                },
                                onCorrectPayment = { existing ->
                                    paymentDialogConfig = Triple(existing, existing.acct, existing.amount)
                                },
                                onOpenLogModal = { paymentLogTarget = it },
                                onReversePayment = { scope.launch { repository.reversePayment(it) } }
                            )

                            NavTab.RENEWALS -> RenewalsScreen(
                                loans = loans,
                                customers = customers,
                                settings = settings,
                                onOpenRenewModal = { renewLoanTarget = it },
                                onOpenReminderModal = { loan, cust -> reminderDialogTarget = loan to cust },
                                onViewLoan = { loanDetailTarget = it }
                            )

                            NavTab.RATES -> GoldRateScreen(
                                settings = settings,
                                onSaveSettings = { scope.launch { repository.saveSettings(it) } }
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
                                    pendingDrivePhotoCount = pendingDriveCount,
                                    initialVolatileTokens = sessionTokens,
                                    onVolatileTokensUpdated = { g, o, d -> repository.setVolatileCloudTokens(g, o, d) },
                                    onSaveSettings = { scope.launch { repository.saveSettings(it) } },
                                    onAddHoliday = { date, name -> scope.launch { repository.saveHoliday(date, name) } },
                                    onDeleteHoliday = { scope.launch { repository.deleteHoliday(it) } },
                                    onExportBackup = { repository.exportBackupJson() },
                                    onImportBackupJson = { json -> repository.importBackupJson(json) },
                                    onTestCloudStorage = { provider, token -> repository.testCloudStorageConnection(provider, token) },
                                    onConnectGoogleDrive = { preferredEmail -> repository.connectGoogleDrive(preferredEmail) },
                                    onCompleteGoogleDriveAuth = { data -> repository.completeGoogleDriveAuthorization(data) },
                                    onDisconnectGoogleDrive = { repository.disconnectGoogleDrive() },
                                    onSyncPendingDrivePhotos = { repository.syncPendingPhotosToGoogleDrive() },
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
            onDismiss = {
                showCustomerDialog = false
                customerDialogTarget = null
            },
            onSave = { c, photoUri, removePhoto, kycUris, removedKycIds ->
                scope.launch {
                    repository.saveCustomer(
                        customer = c,
                        newCustomerPhotoUri = photoUri,
                        removeExistingPhoto = removePhoto,
                        newKycUris = kycUris,
                        removedKycPhotoIds = removedKycIds
                    )
                    showCustomerDialog = false
                    customerDialogTarget = null
                }
            }
        )
    }

    if (customerDetailTarget != null) {
        CustomerDetailDialog(
            customer = customerDetailTarget!!,
            loans = loans,
            photos = photos,
            onDismiss = { customerDetailTarget = null },
            onEditCustomer = {
                customerDialogTarget = customerDetailTarget
                customerDetailTarget = null
                showCustomerDialog = true
            },
            onDeleteCustomer = {
                deleteCustomerTarget = customerDetailTarget
                customerDetailTarget = null
            },
            onOpenLoan = { loan ->
                customerDetailTarget = null
                loanDetailTarget = loan
            },
            onLoadDrivePhoto = { photo -> repository.loadDrivePhotoLocally(photo.id) }
        )
    }

    if (deleteCustomerTarget != null) {
        val impact = remember(deleteCustomerTarget, customers, loans, photos, payments, settings) {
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
                        repository.deleteCustomer(targetId, deleteLinkedLoans = deleteLinkedLoans)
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
            existingPhotos = photos,
            settings = settings,
            onDismiss = {
                showLoanDialog = false
                loanDialogTarget = null
            },
            onSave = { loanObj, newCustomerObj, goldUri, appUri, removedPhotoIds ->
                scope.launch {
                    val resolvedLoan = if (newCustomerObj != null) {
                        val savedCust = repository.saveCustomer(newCustomerObj)
                        loanObj.copy(cid = savedCust.id)
                    } else {
                        loanObj
                    }
                    repository.saveLoan(
                        loan = resolvedLoan,
                        goldPhotoUri = goldUri,
                        appPhotoUri = appUri,
                        removedPhotoIds = removedPhotoIds
                    )
                    showLoanDialog = false
                    loanDialogTarget = null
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
        val impact = remember(deleteLoanTarget, loans, customers, photos, payments, settings) {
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
                        repository.deleteLoan(targetId)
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
            onDismiss = { renewLoanTarget = null },
            onConfirmRenew = { ledger, amt, date, renDate, applyCharge, notes ->
                scope.launch {
                    repository.renewLoan(
                        oldLoanId = renewLoanTarget!!.id,
                        newLedger = ledger,
                        newAmount = amt,
                        newDate = date,
                        newRenewalDate = renDate,
                        applyCharge = applyCharge,
                        notes = notes
                    )
                    renewLoanTarget = null
                }
            },
            onConfirmClose = { note ->
                scope.launch {
                    repository.closeLoan(renewLoanTarget!!.id, note)
                    renewLoanTarget = null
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
                    repository.saveSettings(settings.copy(reminder = remSettings))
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
                scope.launch {
                    repository.saveInspection(insp)
                    showInspectionDialog = false
                    inspectionDialogTarget = null
                }
            }
        )
    }

    if (paymentDialogConfig != null) {
        val (existing, acct, presetAmt) = paymentDialogConfig!!
        val acctSummary = if (acct == "a2") settlementSummary.a2 else settlementSummary.hA1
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
                scope.launch {
                    repository.recordPayment(paymentObj)
                    paymentDialogConfig = null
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
                scope.launch {
                    repository.saveReceivable(
                        Receivable(sourceDate = date, amount = amount, description = desc)
                    )
                    showAddReceivableDialog = false
                }
            }
        )
    }

    if (receiptTargetReceivable != null) {
        RecordReceiptDialog(
            receivable = receiptTargetReceivable!!,
            onDismiss = { receiptTargetReceivable = null },
            onConfirm = { amount, date, ref ->
                scope.launch {
                    repository.recordReceivableReceipt(
                        recId = receiptTargetReceivable!!.id,
                        amount = amount,
                        date = date,
                        ref = ref
                    )
                    receiptTargetReceivable = null
                }
            }
        )
    }
}
