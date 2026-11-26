package com.example.data

import android.accounts.Account
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import com.example.R
import com.example.model.*
import com.example.security.InputValidator
import com.example.security.SecureStorage
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.min

enum class OperationType(val value: String) {
    CREATE("create"),
    UPDATE("update"),
    DELETE("delete"),
    LIST("list"),
    GET("get"),
    WRITE("write"),
}

class GoldDeskRepository internal constructor(
    private val context: Context,
    private val firestoreProvider: () -> FirebaseFirestore,
    private val injectedAuth: FirebaseAuth? = null,
    attachAuthListenerOnInit: Boolean = true
) {
    constructor(context: Context) : this(
        context = context.applicationContext,
        firestoreProvider = {
            val appCtx = context.applicationContext
            val app = if (FirebaseApp.getApps(appCtx).isEmpty()) {
                FirebaseApp.initializeApp(appCtx) ?: FirebaseApp.getInstance()
            } else {
                FirebaseApp.getInstance()
            }
            val dbId = appCtx.getString(R.string.firestore_database_id)
            FirebaseFirestore.getInstance(app, dbId)
        },
        injectedAuth = null,
        attachAuthListenerOnInit = true
    )

    internal constructor(
        context: Context,
        db: FirebaseFirestore,
        auth: FirebaseAuth
    ) : this(
        context = context.applicationContext,
        firestoreProvider = { db },
        injectedAuth = auth,
        attachAuthListenerOnInit = false
    )

    private val prefs: SharedPreferences =
        context.getSharedPreferences("golddesk_local_store_v1", Context.MODE_PRIVATE)
    private val legacyPhotosFile = File(context.filesDir, "golddesk_photos_v1.json")
    private val encryptedPhotosFile = File(context.filesDir, "golddesk_photos_v1.enc")
    private val moshi: Moshi = Moshi.Builder().add(KotlinJsonAdapterFactory()).build()
    private val settingsAdapter by lazy { moshi.adapter(Settings::class.java) }
    private val customersAdapter by lazy { moshi.adapter<List<Customer>>(Types.newParameterizedType(List::class.java, Customer::class.java)) }
    private val loansAdapter by lazy { moshi.adapter<List<Loan>>(Types.newParameterizedType(List::class.java, Loan::class.java)) }
    private val inspectionsAdapter by lazy { moshi.adapter<List<Inspection>>(Types.newParameterizedType(List::class.java, Inspection::class.java)) }
    private val externalInspectionsAdapter by lazy { moshi.adapter<List<ExternalInspection>>(Types.newParameterizedType(List::class.java, ExternalInspection::class.java)) }
    private val paymentsAdapter by lazy { moshi.adapter<List<Payment>>(Types.newParameterizedType(List::class.java, Payment::class.java)) }
    private val receivablesAdapter by lazy { moshi.adapter<List<Receivable>>(Types.newParameterizedType(List::class.java, Receivable::class.java)) }
    private val holidaysAdapter by lazy { moshi.adapter<List<Holiday>>(Types.newParameterizedType(List::class.java, Holiday::class.java)) }
    private val photosAdapter by lazy { moshi.adapter<List<LoanPhoto>>(Types.newParameterizedType(List::class.java, LoanPhoto::class.java)) }
    private val backupMapAdapter by lazy { moshi.adapter(Map::class.java) }

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    private val _settings = MutableStateFlow(Settings())
    val settings: StateFlow<Settings> = _settings

    private val _customers = MutableStateFlow<List<Customer>>(emptyList())
    val customers: StateFlow<List<Customer>> = _customers

    private val _loans = MutableStateFlow<List<Loan>>(emptyList())
    val loans: StateFlow<List<Loan>> = _loans

    private val _inspections = MutableStateFlow<List<Inspection>>(emptyList())
    val inspections: StateFlow<List<Inspection>> = _inspections

    private val _externalInspections = MutableStateFlow<List<ExternalInspection>>(emptyList())
    val externalInspections: StateFlow<List<ExternalInspection>> = _externalInspections

    private val _payments = MutableStateFlow<List<Payment>>(emptyList())
    val payments: StateFlow<List<Payment>> = _payments

    private val _receivables = MutableStateFlow<List<Receivable>>(emptyList())
    val receivables: StateFlow<List<Receivable>> = _receivables

    private val _holidays = MutableStateFlow<List<Holiday>>(emptyList())
    val holidays: StateFlow<List<Holiday>> = _holidays

    private val _photos = MutableStateFlow<List<LoanPhoto>>(emptyList())
    val photos: StateFlow<List<LoanPhoto>> = _photos

    private val _isOnline = MutableStateFlow(checkCurrentConnectivity())
    val isOnline: StateFlow<Boolean> = _isOnline

    private val _syncStatus = MutableStateFlow<SyncStatus>(SyncStatus.LocalOnly)
    val syncStatus: StateFlow<SyncStatus> = _syncStatus

    private val _settingsSyncInfo = MutableStateFlow(SettingsSyncInfo())
    val settingsSyncInfo: StateFlow<SettingsSyncInfo> = _settingsSyncInfo

    private val _completedInitialSyncUid = MutableStateFlow<String?>(null)
    val completedInitialSyncUid: StateFlow<String?> = _completedInitialSyncUid

    private val _toastEvent = MutableSharedFlow<Pair<String, String>>(extraBufferCapacity = 12)
    val toastEvent: SharedFlow<Pair<String, String>> = _toastEvent

    private var activeListeners = mutableListOf<ListenerRegistration>()
    private var activeUserId: String? = null
    private val scope = CoroutineScope(Dispatchers.IO)
    private val firestoreListenerExecutor = Executors.newSingleThreadExecutor()
    private val syncMutex = Mutex()
    private val persistMutex = Mutex()
    private val persistScheduled = AtomicBoolean(false)
    private val persistLock = Any()
    private val driveHydrateMutex = Mutex()
    private val queueLock = Any()
    private var cachedPendingUpserts: MutableSet<String>? = null
    private var cachedPendingDeletes: MutableSet<String>? = null
    private val failedDriveHydrateIds = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    @Volatile private var lastPersistedSettingsRef: Settings? = null
    @Volatile private var lastPersistedCustomersRef: List<Customer>? = null
    @Volatile private var lastPersistedLoansRef: List<Loan>? = null
    @Volatile private var lastPersistedInspectionsRef: List<Inspection>? = null
    @Volatile private var lastPersistedExternalInspectionsRef: List<ExternalInspection>? = null
    @Volatile private var lastPersistedPaymentsRef: List<Payment>? = null
    @Volatile private var lastPersistedReceivablesRef: List<Receivable>? = null
    @Volatile private var lastPersistedHolidaysRef: List<Holiday>? = null
    @Volatile private var lastPersistedPhotosRef: List<LoanPhoto>? = null

    @Volatile
    private var cachedDriveToken: String? = null
    @Volatile
    private var cachedDriveTokenExpiresAtMs: Long = 0L
    @Volatile
    private var volatileManualDriveToken: String = ""
    @Volatile
    private var volatileManualDriveExpiresAtMs: Long = 0L
    @Volatile
    private var volatileOneDriveToken: String = ""
    @Volatile
    private var volatileOneDriveExpiresAtMs: Long = 0L
    @Volatile
    private var volatileDropboxToken: String = ""
    @Volatile
    private var volatileDropboxExpiresAtMs: Long = 0L

    private val firestore: FirebaseFirestore by lazy { firestoreProvider() }

    companion object {
        private const val TAG = "GoldDeskRepository"
        private const val DRIVE_FILE_SCOPE = "https://www.googleapis.com/auth/drive.file"
        private const val DRIVE_FOLDER_NAME = "GoldDesk Photos"
        private const val DRIVE_TOKEN_TTL_MS = 45L * 60_000L
        private const val KEY_LAST_SYNCED_UID = "last_synced_uid_v1"
        private const val KEY_PENDING_UPSERTS = "pending_sync_upserts_v1"
        private const val KEY_PENDING_DELETES = "pending_sync_deletes_v1"
        private const val KEY_RATE_ROUNDING = "saved_rate_rounding_v1"
        private val VALID_ROUNDING_MODES = setOf("up", "down", "nearest", "truncate")
        private const val MAX_KYC_PDF_BYTES = 5_000_000
    }

    private fun userDoc(uid: String) = firestore.collection("users").document(uid)

    private fun userPath(uid: String) = "users/$uid"

    private fun stripCloudTokens(s: Settings): Settings {
        val cs = s.cloudStorage
        if (cs.googleDriveAccessToken.isBlank() && cs.oneDriveAccessToken.isBlank() && cs.dropboxAccessToken.isBlank()) {
            return s
        }
        return s.copy(
            cloudStorage = cs.copy(
                googleDriveAccessToken = "",
                oneDriveAccessToken = "",
                dropboxAccessToken = ""
            )
        )
    }

    internal fun toFirestoreSettingsMap(settings: Settings): Map<String, Any> {
        val clean = stripCloudTokens(settings)
        val cs = clean.cloudStorage
        return mapOf(
            "userId" to clean.userId,
            "appraiser1Name" to clean.appraiser1Name.ifBlank { "Appraiser 1" },
            "appraiser2Name" to clean.appraiser2Name.ifBlank { "Appraiser 2" },
            "helperName" to clean.helperName.ifBlank { "Helper" },
            "split1" to clean.split1,
            "split2" to clean.split2,
            "splitHelper" to clean.splitHelper,
            "bankMode" to (if (clean.bankMode == "fixed") "fixed" else "percent"),
            "bankShareValue" to clean.bankShareValue,
            "feeMode" to (if (clean.feeMode == "percent") "percent" else "fixed"),
            "feeStandard" to clean.feeStandard,
            "feeHigh" to clean.feeHigh,
            "feeThreshold" to clean.feeThreshold,
            "feePercent" to clean.feePercent,
            "feeMin" to clean.feeMin,
            "feeMax" to clean.feeMax,
            "packetRate" to clean.packetRate,
            "reminderDays" to clean.reminderDays,
            "rateWhatsapp" to clean.rateWhatsapp,
            "rateProxy" to clean.rateProxy,
            "rateFetchedAt" to clean.rateFetchedAt,
            "rateVia" to clean.rateVia,
            "agriPercent" to clean.agriPercent,
            "nonAgriPercent" to clean.nonAgriPercent,
            "nonAgriAbove5lPercent" to clean.nonAgriAbove5lPercent,
            "rate" to clean.rate,
            "rateSavedFor" to clean.rateSavedFor,
            "rateRounding" to normalizeRoundingMode(clean.rateRounding),
            "branchName" to clean.branchName,
            "branchCode" to clean.branchCode,
            "reminder" to mapOf(
                "gross" to clean.reminder.gross,
                "nett" to clean.reminder.nett,
                "items" to clean.reminder.items,
                "due" to clean.reminder.due,
                "fontScale" to clean.reminder.fontScale,
                "notice" to clean.reminder.notice
            ),
            "cloudStorage" to mapOf(
                "googleDriveEnabled" to cs.googleDriveEnabled,
                "googleDriveAccessToken" to "",
                "googleDriveAccountName" to cs.googleDriveAccountName,
                "googleDriveAccountEmail" to cs.googleDriveAccountEmail,
                "googleDriveFolderId" to cs.googleDriveFolderId,
                "oneDriveEnabled" to cs.oneDriveEnabled,
                "oneDriveAccessToken" to "",
                "dropboxEnabled" to cs.dropboxEnabled,
                "dropboxAccessToken" to ""
            ),
            "updatedAt" to clean.updatedAt
        )
    }

    fun clearVolatileTokens() {
        cachedDriveToken = null
        cachedDriveTokenExpiresAtMs = 0L
        volatileManualDriveToken = ""
        volatileManualDriveExpiresAtMs = 0L
        volatileOneDriveToken = ""
        volatileOneDriveExpiresAtMs = 0L
        volatileDropboxToken = ""
        volatileDropboxExpiresAtMs = 0L
        failedDriveHydrateIds.clear()
    }

    fun setVolatileCloudTokens(gdrive: String, onedrive: String, dropbox: String) {
        val now = System.currentTimeMillis()
        val cleanG = gdrive.trim()
        val cleanO = onedrive.trim()
        val cleanD = dropbox.trim()
        if (cleanG.isNotEmpty()) {
            volatileManualDriveToken = cleanG
            volatileManualDriveExpiresAtMs = now + DRIVE_TOKEN_TTL_MS
            failedDriveHydrateIds.clear()
        } else {
            volatileManualDriveToken = ""
            volatileManualDriveExpiresAtMs = 0L
        }
        if (cleanO.isNotEmpty()) {
            volatileOneDriveToken = cleanO
            volatileOneDriveExpiresAtMs = now + DRIVE_TOKEN_TTL_MS
        } else {
            volatileOneDriveToken = ""
            volatileOneDriveExpiresAtMs = 0L
        }
        if (cleanD.isNotEmpty()) {
            volatileDropboxToken = cleanD
            volatileDropboxExpiresAtMs = now + DRIVE_TOKEN_TTL_MS
        } else {
            volatileDropboxToken = ""
            volatileDropboxExpiresAtMs = 0L
        }
    }

    fun getVolatileCloudTokens(): Triple<String, String, String> {
        val now = System.currentTimeMillis()
        val g = if (now < volatileManualDriveExpiresAtMs) volatileManualDriveToken else ""
        val o = if (now < volatileOneDriveExpiresAtMs) volatileOneDriveToken else ""
        val d = if (now < volatileDropboxExpiresAtMs) volatileDropboxToken else ""
        return Triple(g, o, d)
    }

    private fun authOrNull(): FirebaseAuth? {
        if (injectedAuth != null) return injectedAuth
        return try {
            if (FirebaseApp.getApps(context).isEmpty()) {
                FirebaseApp.initializeApp(context)
            }
            FirebaseAuth.getInstance()
        } catch (_: Exception) {
            null
        }
    }

    init {
        loadLocalData()
        registerNetworkMonitor()
        if (attachAuthListenerOnInit) {
            authOrNull()?.addAuthStateListener { auth ->
                val user = auth.currentUser
                if (user != null) {
                    if (activeUserId != user.uid) {
                        setupFirestoreSync(user.uid)
                    }
                } else {
                    detachFirestoreSync()
                    clearVolatileTokens()
                    _syncStatus.value = SyncStatus.LocalOnly
                    _settingsSyncInfo.value = SettingsSyncInfo(
                        state = SettingsSyncState.LOCAL_ONLY,
                        lastSettingsUpdatedAt = _settings.value.updatedAt,
                        statusMessage = "Not signed in — preferences stored on this device only."
                    )
                }
            }
        }
    }

    internal fun handleFirestoreError(
        exception: Throwable,
        operationType: OperationType,
        @Suppress("UNUSED_PARAMETER") path: String?
    ): String {
        val causes = generateSequence(exception) { it.cause }
        val rootError = causes.firstOrNull { it is FirebaseFirestoreException }
            ?: causes.firstOrNull { it !is CancellationException }
            ?: exception

        val ffeCode = (rootError as? FirebaseFirestoreException)?.code?.name ?: "UNKNOWN"
        Log.e("FirestoreError", "Firestore ${operationType.value} failed ($ffeCode, ${rootError.javaClass.simpleName})")
        return friendlyFirestoreErrorMessage(rootError)
    }

    private fun friendlyFirestoreErrorMessage(error: Throwable): String {
        val ffe = error as? FirebaseFirestoreException
        val msg = error.message.orEmpty()
        return when {
            ffe?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED ||
                msg.contains("PERMISSION_DENIED", ignoreCase = true) -> {
                clearVolatileTokens()
                "Access denied. Your Google account is not authorized to sync with this workspace."
            }
            ffe?.code == FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED ||
                msg.contains("Quota exceeded", ignoreCase = true) ->
                "Firestore daily free-tier quota exceeded. Changes saved locally."
            ffe?.code == FirebaseFirestoreException.Code.UNAVAILABLE ||
                msg.contains("UNAVAILABLE", ignoreCase = true) ||
                msg.contains("Unable to resolve host", ignoreCase = true) ->
                "Cloud unreachable — saved locally and queued for sync."
            else -> "Cloud sync interrupted — saved locally."
        }
    }

    private fun queueSetLocked(prefKey: String): MutableSet<String> {
        return when (prefKey) {
            KEY_PENDING_UPSERTS -> cachedPendingUpserts ?: (prefs.getStringSet(prefKey, emptySet()) ?: emptySet())
                .toMutableSet()
                .also { cachedPendingUpserts = it }
            KEY_PENDING_DELETES -> cachedPendingDeletes ?: (prefs.getStringSet(prefKey, emptySet()) ?: emptySet())
                .toMutableSet()
                .also { cachedPendingDeletes = it }
            else -> (prefs.getStringSet(prefKey, emptySet()) ?: emptySet()).toMutableSet()
        }
    }

    private fun getQueueSet(prefKey: String): Set<String> = synchronized(queueLock) {
        queueSetLocked(prefKey).toSet()
    }

    private fun saveQueueSet(prefKey: String, values: Set<String>) = synchronized(queueLock) {
        val copy = values.toMutableSet()
        if (prefKey == KEY_PENDING_UPSERTS) cachedPendingUpserts = copy
        else if (prefKey == KEY_PENDING_DELETES) cachedPendingDeletes = copy
        prefs.edit().putStringSet(prefKey, copy.toSet()).apply()
    }

    private fun markPendingUpsert(collection: String, id: String) = synchronized(queueLock) {
        val key = "$collection:$id"
        val upserts = queueSetLocked(KEY_PENDING_UPSERTS)
        if (upserts.add(key)) {
            prefs.edit().putStringSet(KEY_PENDING_UPSERTS, upserts.toSet()).apply()
        }
        val deletes = queueSetLocked(KEY_PENDING_DELETES)
        if (deletes.remove(key)) {
            prefs.edit().putStringSet(KEY_PENDING_DELETES, deletes.toSet()).apply()
        }
    }

    private fun clearPendingUpsert(collection: String, id: String) = synchronized(queueLock) {
        val key = "$collection:$id"
        val upserts = queueSetLocked(KEY_PENDING_UPSERTS)
        if (upserts.remove(key)) {
            prefs.edit().putStringSet(KEY_PENDING_UPSERTS, upserts.toSet()).apply()
        }
    }

    private fun markPendingDelete(collection: String, id: String) = synchronized(queueLock) {
        val key = "$collection:$id"
        val deletes = queueSetLocked(KEY_PENDING_DELETES)
        if (deletes.add(key)) {
            prefs.edit().putStringSet(KEY_PENDING_DELETES, deletes.toSet()).apply()
        }
        val upserts = queueSetLocked(KEY_PENDING_UPSERTS)
        if (upserts.remove(key)) {
            prefs.edit().putStringSet(KEY_PENDING_UPSERTS, upserts.toSet()).apply()
        }
    }

    private fun clearPendingDelete(collection: String, id: String) = synchronized(queueLock) {
        val key = "$collection:$id"
        val deletes = queueSetLocked(KEY_PENDING_DELETES)
        if (deletes.remove(key)) {
            prefs.edit().putStringSet(KEY_PENDING_DELETES, deletes.toSet()).apply()
        }
    }

    private fun pendingSyncCount(): Int = synchronized(queueLock) {
        queueSetLocked(KEY_PENDING_UPSERTS).size + queueSetLocked(KEY_PENDING_DELETES).size
    }

    private fun checkCurrentConnectivity(): Boolean {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return true
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (_: Exception) {
            true
        }
    }

    private fun registerNetworkMonitor() {
        try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            val req = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm.registerNetworkCallback(req, object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    val wasOffline = !_isOnline.value
                    _isOnline.value = true
                    if (authOrNull()?.currentUser != null) {
                        scope.launch {
                            syncNow(forceAdoptAllLocal = false, showResultToast = false)
                        }
                    }
                    if (wasOffline) {
                        scope.launch {
                            showToast("Internet connection restored — syncing cloud data", "info")
                        }
                    }
                }

                override fun onLost(network: Network) {
                    val online = checkCurrentConnectivity()
                    if (!online && _isOnline.value) {
                        _isOnline.value = false
                        scope.launch {
                            showToast("Offline mode — saving locally to device", "info")
                        }
                    }
                }
            })
        } catch (_: Exception) {
        }
    }

    private fun loadLocalData() {
        try {
            var needsEncryptionMigration = false
            val stickyRounding = prefs.getString(KEY_RATE_ROUNDING, null)?.takeIf { it in VALID_ROUNDING_MODES }
            val (settingsJson, settingsLegacy) = SecureStorage.getDecryptedStringWithMigrationFlag(prefs, "settings")
            if (settingsLegacy) needsEncryptionMigration = true
            settingsJson?.let { json ->
                settingsAdapter.fromJson(json)?.let { loaded ->
                    val resolvedRounding = when {
                        loaded.rateRounding in VALID_ROUNDING_MODES -> loaded.rateRounding
                        stickyRounding != null -> stickyRounding
                        else -> "nearest"
                    }
                    val hadPersistedToken = loaded.cloudStorage.googleDriveAccessToken.isNotBlank() ||
                        loaded.cloudStorage.oneDriveAccessToken.isNotBlank() ||
                        loaded.cloudStorage.dropboxAccessToken.isNotBlank()
                    val cleaned = normalizeSettings(
                        loaded.copy(
                            rateRounding = resolvedRounding
                        )
                    )
                    _settings.value = cleaned
                    if (hadPersistedToken) {
                        needsEncryptionMigration = true
                    }
                }
            } ?: run {
                if (stickyRounding != null) {
                    _settings.value = _settings.value.copy(
                        rateRounding = stickyRounding
                    )
                }
            }

            val (custJson, custLegacy) = SecureStorage.getDecryptedStringWithMigrationFlag(prefs, "customers")
            if (custLegacy) needsEncryptionMigration = true
            custJson?.let { json ->
                _customers.value = customersAdapter.fromJson(json) ?: emptyList()
            }

            val (loansJson, loansLegacy) = SecureStorage.getDecryptedStringWithMigrationFlag(prefs, "loans")
            if (loansLegacy) needsEncryptionMigration = true
            loansJson?.let { json ->
                _loans.value = loansAdapter.fromJson(json) ?: emptyList()
            }

            val (inspJson, inspLegacy) = SecureStorage.getDecryptedStringWithMigrationFlag(prefs, "inspections")
            if (inspLegacy) needsEncryptionMigration = true
            inspJson?.let { json ->
                _inspections.value = inspectionsAdapter.fromJson(json) ?: emptyList()
            }

            val (extInspJson, extInspLegacy) = SecureStorage.getDecryptedStringWithMigrationFlag(prefs, "external_inspections")
            if (extInspLegacy) needsEncryptionMigration = true
            extInspJson?.let { json ->
                _externalInspections.value = externalInspectionsAdapter.fromJson(json) ?: emptyList()
            }

            val (payJson, payLegacy) = SecureStorage.getDecryptedStringWithMigrationFlag(prefs, "payments")
            if (payLegacy) needsEncryptionMigration = true
            payJson?.let { json ->
                _payments.value = paymentsAdapter.fromJson(json) ?: emptyList()
            }

            val (recJson, recLegacy) = SecureStorage.getDecryptedStringWithMigrationFlag(prefs, "receivables")
            if (recLegacy) needsEncryptionMigration = true
            recJson?.let { json ->
                _receivables.value = receivablesAdapter.fromJson(json) ?: emptyList()
            }

            val (holJson, holLegacy) = SecureStorage.getDecryptedStringWithMigrationFlag(prefs, "holidays")
            if (holLegacy) needsEncryptionMigration = true
            holJson?.let { json ->
                _holidays.value = holidaysAdapter.fromJson(json) ?: emptyList()
            }

            if (encryptedPhotosFile.exists()) {
                val pJson = SecureStorage.readEncryptedFile(encryptedPhotosFile)
                if (!pJson.isNullOrBlank()) {
                    _photos.value = photosAdapter.fromJson(pJson) ?: emptyList()
                }
                if (legacyPhotosFile.exists()) {
                    legacyPhotosFile.delete()
                }
            } else if (legacyPhotosFile.exists()) {
                val pJson = legacyPhotosFile.readText()
                _photos.value = photosAdapter.fromJson(pJson) ?: emptyList()
                needsEncryptionMigration = true
            } else {
                val (photosPrefJson, photosPrefLegacy) = SecureStorage.getDecryptedStringWithMigrationFlag(prefs, "photos")
                if (photosPrefLegacy) needsEncryptionMigration = true
                photosPrefJson?.let { json ->
                    _photos.value = photosAdapter.fromJson(json) ?: emptyList()
                    needsEncryptionMigration = true
                }
            }

            val (uidDecrypted, uidLegacy) = SecureStorage.getDecryptedStringWithMigrationFlag(prefs, KEY_LAST_SYNCED_UID)
            if (uidLegacy && !uidDecrypted.isNullOrBlank()) {
                prefs.edit().apply {
                    SecureStorage.putEncryptedString(this, KEY_LAST_SYNCED_UID, uidDecrypted)
                }.apply()
            }

            if (needsEncryptionMigration) {
                saveLocalData(forceAll = true)
            } else {
                lastPersistedSettingsRef = _settings.value
                lastPersistedCustomersRef = _customers.value
                lastPersistedLoansRef = _loans.value
                lastPersistedInspectionsRef = _inspections.value
                lastPersistedExternalInspectionsRef = _externalInspections.value
                lastPersistedPaymentsRef = _payments.value
                lastPersistedReceivablesRef = _receivables.value
                lastPersistedHolidaysRef = _holidays.value
                lastPersistedPhotosRef = _photos.value
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error loading local data (${e.javaClass.simpleName})")
        }
    }

    private fun scheduleBackgroundPersist() {
        if (!persistScheduled.compareAndSet(false, true)) return
        scope.launch {
            try {
                persistMutex.withLock {
                    persistScheduled.set(false)
                    saveLocalData()
                }
            } finally {
                if (persistScheduled.get()) {
                    persistScheduled.set(false)
                    persistMutex.withLock { saveLocalData() }
                }
            }
        }
    }

    private fun saveLocalData(forceAll: Boolean = false) {
        synchronized(persistLock) {
            try {
                val sRef = _settings.value
                val cRef = _customers.value
                val lRef = _loans.value
                val iRef = _inspections.value
                val eiRef = _externalInspections.value
                val pRef = _payments.value
                val rRef = _receivables.value
                val hRef = _holidays.value
                val phRef = _photos.value

                var prefsDirty = false
                val editor = prefs.edit()

                if (forceAll || sRef !== lastPersistedSettingsRef) {
                    val sanitizedSettings = stripCloudTokens(sRef)
                    SecureStorage.putEncryptedString(editor, "settings", settingsAdapter.toJson(sanitizedSettings))
                    lastPersistedSettingsRef = sRef
                    prefsDirty = true
                }
                if (forceAll || cRef !== lastPersistedCustomersRef) {
                    SecureStorage.putEncryptedString(editor, "customers", customersAdapter.toJson(cRef))
                    lastPersistedCustomersRef = cRef
                    prefsDirty = true
                }
                if (forceAll || lRef !== lastPersistedLoansRef) {
                    SecureStorage.putEncryptedString(editor, "loans", loansAdapter.toJson(lRef))
                    lastPersistedLoansRef = lRef
                    prefsDirty = true
                }
                if (forceAll || iRef !== lastPersistedInspectionsRef) {
                    SecureStorage.putEncryptedString(editor, "inspections", inspectionsAdapter.toJson(iRef))
                    lastPersistedInspectionsRef = iRef
                    prefsDirty = true
                }
                if (forceAll || eiRef !== lastPersistedExternalInspectionsRef) {
                    SecureStorage.putEncryptedString(editor, "external_inspections", externalInspectionsAdapter.toJson(eiRef))
                    lastPersistedExternalInspectionsRef = eiRef
                    prefsDirty = true
                }
                if (forceAll || pRef !== lastPersistedPaymentsRef) {
                    SecureStorage.putEncryptedString(editor, "payments", paymentsAdapter.toJson(pRef))
                    lastPersistedPaymentsRef = pRef
                    prefsDirty = true
                }
                if (forceAll || rRef !== lastPersistedReceivablesRef) {
                    SecureStorage.putEncryptedString(editor, "receivables", receivablesAdapter.toJson(rRef))
                    lastPersistedReceivablesRef = rRef
                    prefsDirty = true
                }
                if (forceAll || hRef !== lastPersistedHolidaysRef) {
                    SecureStorage.putEncryptedString(editor, "holidays", holidaysAdapter.toJson(hRef))
                    lastPersistedHolidaysRef = hRef
                    prefsDirty = true
                }
                if (forceAll && prefs.contains("photos")) {
                    editor.remove("photos")
                    prefsDirty = true
                }
                if (prefsDirty) {
                    editor.apply()
                }

                if (forceAll || phRef !== lastPersistedPhotosRef) {
                    val photosJson = photosAdapter.toJson(phRef)
                    SecureStorage.writeEncryptedFile(encryptedPhotosFile, photosJson)
                    lastPersistedPhotosRef = phRef
                    if (legacyPhotosFile.exists()) {
                        legacyPhotosFile.delete()
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error saving local data (${e.javaClass.simpleName})")
            }
        }
    }

    internal fun preparePhotoForFirestore(photo: LoanPhoto, uid: String): LoanPhoto =
        photo.copy(
            userId = uid,
            dataUrl = "",
            storageProvider = if (photo.storageProvider == "gdrive") "gdrive" else "local"
        )

    private fun resetLocalStateIfSwitchedAccount(uid: String) {
        val (decryptedUid, _) = SecureStorage.getDecryptedStringWithMigrationFlag(prefs, KEY_LAST_SYNCED_UID)
        val lastSyncedUid = decryptedUid?.takeIf { it.isNotBlank() }
        val switchedFromAnotherUid = lastSyncedUid != null && lastSyncedUid != "local" && lastSyncedUid != uid
        val hasForeignRecord =
            _settings.value.userId.let { it.isNotBlank() && it != "local" && it != uid } ||
                _customers.value.any { it.userId.isNotBlank() && it.userId != "local" && it.userId != uid } ||
                _loans.value.any { it.userId.isNotBlank() && it.userId != "local" && it.userId != uid } ||
                _inspections.value.any { it.userId.isNotBlank() && it.userId != "local" && it.userId != uid } ||
                _externalInspections.value.any { it.userId.isNotBlank() && it.userId != "local" && it.userId != uid } ||
                _payments.value.any { it.userId.isNotBlank() && it.userId != "local" && it.userId != uid } ||
                _receivables.value.any { it.userId.isNotBlank() && it.userId != "local" && it.userId != uid } ||
                _holidays.value.any { it.userId.isNotBlank() && it.userId != "local" && it.userId != uid } ||
                _photos.value.any { it.userId.isNotBlank() && it.userId != "local" && it.userId != uid }

        if (switchedFromAnotherUid || hasForeignRecord) {
            val stickyRounding = normalizeRoundingMode(_settings.value.rateRounding)
            _settings.value = Settings(rateRounding = stickyRounding)
            _customers.value = emptyList()
            _loans.value = emptyList()
            _inspections.value = emptyList()
            _externalInspections.value = emptyList()
            _payments.value = emptyList()
            _receivables.value = emptyList()
            _holidays.value = emptyList()
            _photos.value = emptyList()
            synchronized(queueLock) {
                saveQueueSet(KEY_PENDING_UPSERTS, emptySet())
                saveQueueSet(KEY_PENDING_DELETES, emptySet())
            }
            failedDriveHydrateIds.clear()
            saveLocalData()
        }
        prefs.edit().apply {
            SecureStorage.putEncryptedString(this, KEY_LAST_SYNCED_UID, uid)
        }.apply()
    }

    private suspend fun fetchServerOrDefault(collectionPath: com.google.firebase.firestore.CollectionReference) =
        try {
            collectionPath.get(Source.SERVER).await()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            collectionPath.get().await()
        }

    private suspend fun fetchServerOrDefault(docRef: com.google.firebase.firestore.DocumentReference): DocumentSnapshot =
        try {
            docRef.get(Source.SERVER).await()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            docRef.get().await()
        }

    /**
     * Immediate bidirectional cloud synchronization.
     * Pushes all queued local creations/updates/deletions + any device records not yet on cloud,
     * and pulls latest cloud state across all 8 subcollections.
     */
    suspend fun syncNow(
        forceAdoptAllLocal: Boolean = true,
        showResultToast: Boolean = true
    ): Boolean = withContext(Dispatchers.IO) {
        val user = authOrNull()?.currentUser
        if (user == null) {
            _syncStatus.value = SyncStatus.LocalOnly
            if (showResultToast) {
                showToast("Sign in with Google to sync data with cloud", "info")
            }
            return@withContext false
        }
        val uid = user.uid
        syncMutex.withLock {
            resetLocalStateIfSwitchedAccount(uid)
            _syncStatus.value = SyncStatus.Syncing("Syncing all data with Firebase...")
            val uDoc = userDoc(uid)
            try {
                // 1. Flush pending deletions first so deleted items do not resurrect
                val pendingDeletes = getQueueSet(KEY_PENDING_DELETES).toList()
                pendingDeletes.chunked(150).forEach { chunk ->
                    val batch = firestore.batch()
                    chunk.forEach { key ->
                        val col = key.substringBefore(":")
                        val docId = key.substringAfter(":")
                        if (col.isNotBlank() && docId.isNotBlank()) {
                            batch.delete(uDoc.collection(col).document(docId))
                        }
                    }
                    batch.commit().await()
                    chunk.forEach { key ->
                        val col = key.substringBefore(":")
                        val docId = key.substringAfter(":")
                        clearPendingDelete(col, docId)
                    }
                }

                // 2. Fetch current isolated user account state
                var settingsSnap = fetchServerOrDefault(uDoc.collection("settings").document("main"))
                var customersSnap = fetchServerOrDefault(uDoc.collection("customers"))
                var loansSnap = fetchServerOrDefault(uDoc.collection("loans"))
                var inspectionsSnap = fetchServerOrDefault(uDoc.collection("inspections"))
                val externalInspectionsSnap = fetchServerOrDefault(uDoc.collection("externalInspections"))
                var paymentsSnap = fetchServerOrDefault(uDoc.collection("payments"))
                var receivablesSnap = fetchServerOrDefault(uDoc.collection("receivables"))
                var holidaysSnap = fetchServerOrDefault(uDoc.collection("holidays"))
                var photosSnap = fetchServerOrDefault(uDoc.collection("photos"))

                val userWorkspaceIsEmpty = !settingsSnap.exists() &&
                    customersSnap.isEmpty &&
                    loansSnap.isEmpty &&
                    inspectionsSnap.isEmpty &&
                    externalInspectionsSnap.isEmpty &&
                    paymentsSnap.isEmpty &&
                    receivablesSnap.isEmpty &&
                    holidaysSnap.isEmpty &&
                    photosSnap.isEmpty

                // One-time own-record migration fallback from legacy /workspaces/shared (strictly where userId == uid)
                var adoptedFromLegacyShared = false
                if (userWorkspaceIsEmpty) {
                    try {
                        val sharedDoc = firestore.collection("workspaces").document("shared")
                        val legSettings = try {
                            fetchServerOrDefault(sharedDoc.collection("settings").document("main"))
                        } catch (_: Exception) {
                            null
                        }
                        val legCustomers = sharedDoc.collection("customers").whereEqualTo("userId", uid).get().await()
                        val legLoans = sharedDoc.collection("loans").whereEqualTo("userId", uid).get().await()
                        val legInspections = sharedDoc.collection("inspections").whereEqualTo("userId", uid).get().await()
                        val legPayments = sharedDoc.collection("payments").whereEqualTo("userId", uid).get().await()
                        val legReceivables = sharedDoc.collection("receivables").whereEqualTo("userId", uid).get().await()
                        val legHolidays = sharedDoc.collection("holidays").whereEqualTo("userId", uid).get().await()
                        val legPhotos = sharedDoc.collection("photos").whereEqualTo("userId", uid).get().await()

                        val legSettingsOwn = legSettings?.takeIf { it.exists() && it.getString("userId") == uid }
                        val hasLegacyData = legSettingsOwn != null || !legCustomers.isEmpty || !legLoans.isEmpty ||
                            !legInspections.isEmpty || !legPayments.isEmpty || !legReceivables.isEmpty ||
                            !legHolidays.isEmpty || !legPhotos.isEmpty
                        if (hasLegacyData) {
                            if (legSettingsOwn != null) settingsSnap = legSettingsOwn
                            customersSnap = legCustomers
                            loansSnap = legLoans
                            inspectionsSnap = legInspections
                            paymentsSnap = legPayments
                            receivablesSnap = legReceivables
                            holidaysSnap = legHolidays
                            photosSnap = legPhotos
                            adoptedFromLegacyShared = true
                        }
                    } catch (_: Exception) {
                    }
                }

                val pendingUpserts = getQueueSet(KEY_PENDING_UPSERTS)
                val deletedSet = getQueueSet(KEY_PENDING_DELETES)

                val remoteCustomers = customersSnap.documents.mapNotNull { doc ->
                    doc.toObject(Customer::class.java)?.let { if (it.id.isBlank()) it.copy(id = doc.id) else it }
                }
                val remoteLoans = loansSnap.documents.mapNotNull { doc ->
                    doc.toObject(Loan::class.java)?.let { if (it.id.isBlank()) it.copy(id = doc.id) else it }
                }
                val remoteInspections = inspectionsSnap.documents.mapNotNull { doc ->
                    doc.toObject(Inspection::class.java)?.let { if (it.id.isBlank()) it.copy(id = doc.id) else it }
                }
                val remoteExternalInspections = externalInspectionsSnap.documents.mapNotNull { doc ->
                    doc.toObject(ExternalInspection::class.java)?.let { if (it.id.isBlank()) it.copy(id = doc.id) else it }
                }
                val remotePayments = paymentsSnap.documents.mapNotNull { doc ->
                    doc.toObject(Payment::class.java)?.let { if (it.id.isBlank()) it.copy(id = doc.id) else it }
                }
                val remoteReceivables = receivablesSnap.documents.mapNotNull { doc ->
                    doc.toObject(Receivable::class.java)?.let { if (it.id.isBlank()) it.copy(id = doc.id) else it }
                }
                val remoteHolidays = holidaysSnap.documents.mapNotNull { doc ->
                    doc.toObject(Holiday::class.java)?.let { if (it.id.isBlank()) it.copy(id = doc.id) else it }
                }
                val remotePhotos = photosSnap.documents.mapNotNull { doc ->
                    doc.toObject(LoanPhoto::class.java)?.let { if (it.id.isBlank()) it.copy(id = doc.id) else it }
                }

                // 3. Merge & determine items to push
                val pushOps = mutableListOf<Triple<String, String, Any>>() // collection, docId, payload

                val remoteSettings = if (settingsSnap.exists()) settingsSnap.toObject(Settings::class.java)?.let(::normalizeSettings) else null
                val localSettings = normalizeSettings(_settings.value)
                val settingsResolution = resolveSyncedSettings(
                    uid = uid,
                    localSettings = localSettings,
                    remoteSettings = remoteSettings,
                    hasPendingSettingsUpsert = "settings:main" in pendingUpserts,
                    adoptedFromLegacyShared = adoptedFromLegacyShared
                )
                val mergedSettings = settingsResolution.merged
                if (settingsResolution.clearPendingUpsert) {
                    clearPendingUpsert("settings", "main")
                }
                if (settingsResolution.shouldPush) {
                    pushOps.add(Triple("settings", "main", toFirestoreSettingsMap(mergedSettings)))
                }
                prefs.edit().putString(KEY_RATE_ROUNDING, normalizeRoundingMode(mergedSettings.rateRounding)).apply()
                _settingsSyncInfo.value = SettingsSyncInfo(
                    state = settingsResolution.syncState,
                    accountEmail = user.email.orEmpty(),
                    lastSyncedAt = Instant.now().toString(),
                    lastSettingsUpdatedAt = mergedSettings.updatedAt,
                    statusMessage = when (settingsResolution.syncState) {
                        SettingsSyncState.RESTORED_FROM_CLOUD -> "Settings restored from ${user.email ?: "Google account"}."
                        SettingsSyncState.CONFLICT_RESOLVED -> "Settings sync conflict resolved with ${user.email ?: "Google account"}."
                        else -> "Settings synchronized with ${user.email ?: "Google account"}."
                    },
                    conflictNote = settingsResolution.conflictNote
                )

                if (adoptedFromLegacyShared) {
                    remoteCustomers.forEach { pushOps.add(Triple("customers", it.id, it.copy(userId = uid))) }
                    remoteLoans.forEach { pushOps.add(Triple("loans", it.id, it.copy(userId = uid))) }
                    remoteInspections.forEach { pushOps.add(Triple("inspections", it.id, it.copy(userId = uid))) }
                    remotePayments.forEach { pushOps.add(Triple("payments", it.id, it.copy(userId = uid))) }
                    remoteReceivables.forEach { pushOps.add(Triple("receivables", it.id, it.copy(userId = uid))) }
                    remoteHolidays.forEach { pushOps.add(Triple("holidays", it.id, it.copy(userId = uid))) }
                }

                fun <T> mergeAndCollectPush(
                    collection: String,
                    localList: List<T>,
                    remoteList: List<T>,
                    idOf: (T) -> String,
                    userIdOf: (T) -> String,
                    updatedAtOf: (T) -> String,
                    adoptUid: (T) -> T,
                    shouldPush: Boolean = true
                ): List<T> {
                    val remoteMap = remoteList.associateBy(idOf)
                    val localMap = localList.associateBy(idOf)
                    val allIds = (localMap.keys + remoteMap.keys).distinct()
                    val result = mutableListOf<T>()
                    for (id in allIds) {
                        if ("$collection:$id" in deletedSet) continue
                        val local = localMap[id]
                        val remote = remoteMap[id]
                        when {
                            local != null && remote == null -> {
                                val adopted = adoptUid(local)
                                val needsPush = forceAdoptAllLocal ||
                                    userIdOf(local) != uid ||
                                    "$collection:$id" in pendingUpserts
                                if (shouldPush && needsPush) {
                                    pushOps.add(Triple(collection, id, adopted as Any))
                                }
                                result.add(adopted)
                            }
                            local == null && remote != null -> {
                                result.add(remote)
                            }
                            local != null && remote != null -> {
                                val localPending = "$collection:$id" in pendingUpserts || userIdOf(local) != uid
                                val localNewer = updatedAtOf(local) > updatedAtOf(remote)
                                if (localPending || localNewer) {
                                    val adopted = adoptUid(local)
                                    if (shouldPush) {
                                        pushOps.add(Triple(collection, id, adopted as Any))
                                    }
                                    result.add(adopted)
                                } else {
                                    result.add(remote)
                                }
                            }
                        }
                    }
                    return result
                }

                val mergedCustomers = mergeAndCollectPush(
                    "customers", _customers.value, remoteCustomers,
                    { it.id }, { it.userId }, { it.updatedAt },
                    { it.copy(userId = uid) }
                )
                val mergedLoans = mergeAndCollectPush(
                    "loans", _loans.value, remoteLoans,
                    { it.id }, { it.userId }, { it.updatedAt },
                    { it.copy(userId = uid) }
                )
                val mergedInspections = mergeAndCollectPush(
                    "inspections", _inspections.value, remoteInspections,
                    { it.id }, { it.userId }, { it.updatedAt },
                    { it.copy(userId = uid) }
                )
                val mergedExternalInspections = mergeAndCollectPush(
                    "externalInspections", _externalInspections.value, remoteExternalInspections,
                    { it.id }, { it.userId }, { it.updatedAt },
                    { it.copy(userId = uid) }
                )
                val mergedPayments = mergeAndCollectPush(
                    "payments", _payments.value, remotePayments,
                    { it.id }, { it.userId }, { it.updatedAt },
                    { it.copy(userId = uid) }
                )
                val mergedReceivables = mergeAndCollectPush(
                    "receivables", _receivables.value, remoteReceivables,
                    { it.id }, { it.userId }, { it.updatedAt },
                    { it.copy(userId = uid) }
                )
                val mergedHolidays = mergeAndCollectPush(
                    "holidays", _holidays.value, remoteHolidays,
                    { it.id }, { it.userId }, { it.updatedAt },
                    { it.copy(userId = uid) }
                )
                val localPhotoCache = _photos.value.associateBy { it.id }
                val mergedPhotos = mergeAndCollectPush(
                    "photos", _photos.value, remotePhotos,
                    { it.id }, { it.userId }, { it.createdAt },
                    { it.copy(userId = uid) },
                    shouldPush = false // push metadata-only photos individually below
                ).map { ph ->
                    val cached = localPhotoCache[ph.id]
                    if (ph.dataUrl.isBlank() && cached != null && cached.dataUrl.isNotBlank()) {
                        ph.copy(dataUrl = cached.dataUrl)
                    } else {
                        ph
                    }
                }

                // Update local reactive flows & device cache immediately
                _settings.value = mergedSettings
                _customers.value = mergedCustomers
                _loans.value = mergedLoans
                _inspections.value = mergedInspections
                _externalInspections.value = mergedExternalInspections
                _payments.value = mergedPayments
                _receivables.value = mergedReceivables
                _holidays.value = mergedHolidays
                _photos.value = mergedPhotos
                saveLocalData()

                // 4. Push non-photo records in chunked batches
                var syncedCount = 0
                pushOps.chunked(150).forEach { chunk ->
                    val batch = firestore.batch()
                    chunk.forEach { (col, docId, payload) ->
                        batch.set(uDoc.collection(col).document(docId), payload, SetOptions.merge())
                    }
                    batch.commit().await()
                    chunk.forEach { (col, docId, _) ->
                        clearPendingUpsert(col, docId)
                    }
                    syncedCount += chunk.size
                }

                // 5. Push missing/dirty photo metadata individually (dataUrl is stripped before Firestore)
                val remotePhotoIds = if (adoptedFromLegacyShared) emptySet() else remotePhotos.map { it.id }.toSet()
                val photosToPush = mergedPhotos.filter { ph ->
                    val key = "photos:${ph.id}"
                    key in pendingUpserts || ph.id !in remotePhotoIds || ph.userId != uid
                }
                photosToPush.forEach { ph ->
                    val payload = preparePhotoForFirestore(ph, uid)
                    val ref = uDoc.collection("photos").document(ph.id)
                    try {
                        ref.set(payload, SetOptions.merge()).await()
                        clearPendingUpsert("photos", ph.id)
                        syncedCount++
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        handleFirestoreError(e, OperationType.WRITE, ref.path)
                    }
                }

                val now = Instant.now().toString()
                val remaining = pendingSyncCount()
                _syncStatus.value = SyncStatus.Synced(lastSyncedAt = now, pendingCount = remaining)
                if (showResultToast) {
                    val msg = if (syncedCount > 0) {
                        "Synced $syncedCount item(s) — all cloud data up to date"
                    } else {
                        "All cloud & device data is up to date"
                    }
                    showToast(msg, "success")
                }
                scope.launch {
                    hydrateDrivePhotosIfNeeded()
                    if (mergedSettings.cloudStorage.googleDriveEnabled &&
                        (!cachedDriveToken.isNullOrBlank() || volatileManualDriveToken.isNotBlank())
                    ) {
                        syncPendingPhotosToGoogleDrive()
                    }
                }
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val friendly = handleFirestoreError(e, OperationType.WRITE, userPath(uid))
                _syncStatus.value = SyncStatus.Error(friendly, pendingSyncCount())
                if (showResultToast) {
                    showToast(friendly, "error")
                }
                false
            }
        }
    }

    private fun <T> mergeSnapshotWithPending(
        collection: String,
        remoteList: List<T>,
        localList: List<T>,
        idOf: (T) -> String
    ): List<T> {
        val pendingUpserts = getQueueSet(KEY_PENDING_UPSERTS)
        val pendingDeletes = getQueueSet(KEY_PENDING_DELETES)
        val filteredRemote = remoteList.filter { "$collection:${idOf(it)}" !in pendingDeletes }
        val remoteIds = filteredRemote.map(idOf).toSet()
        val localDirty = localList.filter { item ->
            val id = idOf(item)
            val key = "$collection:$id"
            key !in pendingDeletes && (key in pendingUpserts || id !in remoteIds && key in pendingUpserts)
        }
        if (localDirty.isEmpty()) return filteredRemote
        val dirtyMap = localDirty.associateBy(idOf)
        val replaced = filteredRemote.map { dirtyMap[idOf(it)] ?: it }
        val extras = localDirty.filter { idOf(it) !in remoteIds }
        return extras + replaced
    }

    private fun setupFirestoreSync(userId: String) {
        detachFirestoreSync()
        activeUserId = userId

        scope.launch {
            // Perform an immediate bidirectional sync on sign-in
            syncNow(forceAdoptAllLocal = true, showResultToast = true)
            if (authOrNull()?.currentUser?.uid == userId) {
                _completedInitialSyncUid.value = userId
            }

            if (authOrNull()?.currentUser?.uid != userId) return@launch

            val uDoc = userDoc(userId)

            val settingsRef = uDoc.collection("settings").document("main")
            activeListeners.add(settingsRef.addSnapshotListener(firestoreListenerExecutor) { snapshot, error ->
                if (error != null) {
                    val msg = handleFirestoreError(error, OperationType.GET, settingsRef.path)
                    _syncStatus.value = SyncStatus.Error(msg, pendingSyncCount())
                    _settingsSyncInfo.value = _settingsSyncInfo.value.copy(
                        state = SettingsSyncState.ERROR,
                        statusMessage = msg
                    )
                    return@addSnapshotListener
                }
                if (snapshot == null) return@addSnapshotListener
                if (snapshot.exists()) {
                    if ("settings:main" !in getQueueSet(KEY_PENDING_UPSERTS)) {
                        snapshot.toObject(Settings::class.java)?.let { s ->
                            val incoming = normalizeSettings(s).copy(userId = userId)
                            val currentUpdated = _settings.value.updatedAt
                            val incomingMs = parseEpochMillis(incoming.updatedAt)
                            val currentMs = parseEpochMillis(currentUpdated)
                            val shouldApply = when {
                                currentUpdated.isBlank() || incoming.updatedAt.isBlank() -> true
                                incomingMs != null && currentMs != null -> incomingMs >= currentMs
                                else -> incoming.updatedAt >= currentUpdated
                            }
                            if (shouldApply) {
                                if (_settings.value != incoming) {
                                    _settings.value = incoming
                                    prefs.edit().putString(KEY_RATE_ROUNDING, normalizeRoundingMode(incoming.rateRounding)).apply()
                                    scheduleBackgroundPersist()
                                }
                                val email = authOrNull()?.currentUser?.email.orEmpty()
                                val syncedNow = Instant.now().toString()
                                _settingsSyncInfo.value = SettingsSyncInfo(
                                    state = if (incoming.updatedAt != currentUpdated && currentUpdated.isNotBlank()) {
                                        SettingsSyncState.RESTORED_FROM_CLOUD
                                    } else {
                                        SettingsSyncState.SYNCED
                                    },
                                    accountEmail = email,
                                    lastSyncedAt = syncedNow,
                                    lastSettingsUpdatedAt = incoming.updatedAt,
                                    statusMessage = "Settings synchronized with ${email.ifBlank { "Google account" }}."
                                )
                            }
                        }
                    }
                }
            })

            val customersRef = uDoc.collection("customers")
            activeListeners.add(customersRef.addSnapshotListener(firestoreListenerExecutor) { snapshot, error ->
                if (error != null) {
                    val msg = handleFirestoreError(error, OperationType.LIST, customersRef.path)
                    _syncStatus.value = SyncStatus.Error(msg, pendingSyncCount())
                    return@addSnapshotListener
                }
                if (snapshot == null) return@addSnapshotListener
                if (snapshot.isEmpty && snapshot.metadata.isFromCache && _customers.value.isNotEmpty()) return@addSnapshotListener
                val remote = snapshot.documents.mapNotNull { doc ->
                    doc.toObject(Customer::class.java)?.let { if (it.id.isBlank()) it.copy(id = doc.id) else it }
                }
                val merged = mergeSnapshotWithPending("customers", remote, _customers.value) { it.id }
                if (merged != _customers.value) {
                    _customers.value = merged
                    scheduleBackgroundPersist()
                }
            })

            val loansRef = uDoc.collection("loans")
            activeListeners.add(loansRef.addSnapshotListener(firestoreListenerExecutor) { snapshot, error ->
                if (error != null) {
                    val msg = handleFirestoreError(error, OperationType.LIST, loansRef.path)
                    _syncStatus.value = SyncStatus.Error(msg, pendingSyncCount())
                    return@addSnapshotListener
                }
                if (snapshot == null) return@addSnapshotListener
                if (snapshot.isEmpty && snapshot.metadata.isFromCache && _loans.value.isNotEmpty()) return@addSnapshotListener
                val remote = snapshot.documents.mapNotNull { doc ->
                    doc.toObject(Loan::class.java)?.let { if (it.id.isBlank()) it.copy(id = doc.id) else it }
                }
                val merged = mergeSnapshotWithPending("loans", remote, _loans.value) { it.id }
                if (merged != _loans.value) {
                    _loans.value = merged
                    scheduleBackgroundPersist()
                }
            })

            val inspRef = uDoc.collection("inspections")
            activeListeners.add(inspRef.addSnapshotListener(firestoreListenerExecutor) { snapshot, error ->
                if (error != null) {
                    val msg = handleFirestoreError(error, OperationType.LIST, inspRef.path)
                    _syncStatus.value = SyncStatus.Error(msg, pendingSyncCount())
                    return@addSnapshotListener
                }
                if (snapshot == null) return@addSnapshotListener
                if (snapshot.isEmpty && snapshot.metadata.isFromCache && _inspections.value.isNotEmpty()) return@addSnapshotListener
                val remote = snapshot.documents.mapNotNull { doc ->
                    doc.toObject(Inspection::class.java)?.let { if (it.id.isBlank()) it.copy(id = doc.id) else it }
                }
                val merged = mergeSnapshotWithPending("inspections", remote, _inspections.value) { it.id }
                if (merged != _inspections.value) {
                    _inspections.value = merged
                    scheduleBackgroundPersist()
                }
            })

            val extInspRef = uDoc.collection("externalInspections")
            activeListeners.add(extInspRef.addSnapshotListener(firestoreListenerExecutor) { snapshot, error ->
                if (error != null) {
                    val msg = handleFirestoreError(error, OperationType.LIST, extInspRef.path)
                    _syncStatus.value = SyncStatus.Error(msg, pendingSyncCount())
                    return@addSnapshotListener
                }
                if (snapshot == null) return@addSnapshotListener
                if (snapshot.isEmpty && snapshot.metadata.isFromCache && _externalInspections.value.isNotEmpty()) return@addSnapshotListener
                val remote = snapshot.documents.mapNotNull { doc ->
                    doc.toObject(ExternalInspection::class.java)?.let { if (it.id.isBlank()) it.copy(id = doc.id) else it }
                }
                val merged = mergeSnapshotWithPending("externalInspections", remote, _externalInspections.value) { it.id }
                if (merged != _externalInspections.value) {
                    _externalInspections.value = merged
                    scheduleBackgroundPersist()
                }
            })

            val payRef = uDoc.collection("payments")
            activeListeners.add(payRef.addSnapshotListener(firestoreListenerExecutor) { snapshot, error ->
                if (error != null) {
                    val msg = handleFirestoreError(error, OperationType.LIST, payRef.path)
                    _syncStatus.value = SyncStatus.Error(msg, pendingSyncCount())
                    return@addSnapshotListener
                }
                if (snapshot == null) return@addSnapshotListener
                if (snapshot.isEmpty && snapshot.metadata.isFromCache && _payments.value.isNotEmpty()) return@addSnapshotListener
                val remote = snapshot.documents.mapNotNull { doc ->
                    doc.toObject(Payment::class.java)?.let { if (it.id.isBlank()) it.copy(id = doc.id) else it }
                }
                val merged = mergeSnapshotWithPending("payments", remote, _payments.value) { it.id }
                if (merged != _payments.value) {
                    _payments.value = merged
                    scheduleBackgroundPersist()
                }
            })

            val recRef = uDoc.collection("receivables")
            activeListeners.add(recRef.addSnapshotListener(firestoreListenerExecutor) { snapshot, error ->
                if (error != null) {
                    val msg = handleFirestoreError(error, OperationType.LIST, recRef.path)
                    _syncStatus.value = SyncStatus.Error(msg, pendingSyncCount())
                    return@addSnapshotListener
                }
                if (snapshot == null) return@addSnapshotListener
                if (snapshot.isEmpty && snapshot.metadata.isFromCache && _receivables.value.isNotEmpty()) return@addSnapshotListener
                val remote = snapshot.documents.mapNotNull { doc ->
                    doc.toObject(Receivable::class.java)?.let { if (it.id.isBlank()) it.copy(id = doc.id) else it }
                }
                val merged = mergeSnapshotWithPending("receivables", remote, _receivables.value) { it.id }
                if (merged != _receivables.value) {
                    _receivables.value = merged
                    scheduleBackgroundPersist()
                }
            })

            val holRef = uDoc.collection("holidays")
            activeListeners.add(holRef.addSnapshotListener(firestoreListenerExecutor) { snapshot, error ->
                if (error != null) {
                    val msg = handleFirestoreError(error, OperationType.LIST, holRef.path)
                    _syncStatus.value = SyncStatus.Error(msg, pendingSyncCount())
                    return@addSnapshotListener
                }
                if (snapshot == null) return@addSnapshotListener
                if (snapshot.isEmpty && snapshot.metadata.isFromCache && _holidays.value.isNotEmpty()) return@addSnapshotListener
                val remote = snapshot.documents.mapNotNull { doc ->
                    doc.toObject(Holiday::class.java)?.let { if (it.id.isBlank()) it.copy(id = doc.id) else it }
                }
                val merged = mergeSnapshotWithPending("holidays", remote, _holidays.value) { it.id }
                if (merged != _holidays.value) {
                    _holidays.value = merged
                    scheduleBackgroundPersist()
                }
            })

            val photoRef = uDoc.collection("photos")
            activeListeners.add(photoRef.addSnapshotListener(firestoreListenerExecutor) { snapshot, error ->
                if (error != null) {
                    val msg = handleFirestoreError(error, OperationType.LIST, photoRef.path)
                    _syncStatus.value = SyncStatus.Error(msg, pendingSyncCount())
                    return@addSnapshotListener
                }
                if (snapshot == null) return@addSnapshotListener
                if (snapshot.isEmpty && snapshot.metadata.isFromCache && _photos.value.isNotEmpty()) return@addSnapshotListener
                val existingLocalMap = _photos.value.associateBy { it.id }
                val remote = snapshot.documents.mapNotNull { doc ->
                    doc.toObject(LoanPhoto::class.java)?.let { raw ->
                        val normalized = if (raw.id.isBlank()) raw.copy(id = doc.id) else raw
                        val cached = existingLocalMap[normalized.id]
                        if (normalized.dataUrl.isBlank() && cached != null && cached.dataUrl.isNotBlank() &&
                            (normalized.cloudUrl.isBlank() || cached.cloudUrl.isBlank() || cached.cloudUrl == normalized.cloudUrl)
                        ) {
                            normalized.copy(dataUrl = cached.dataUrl)
                        } else {
                            normalized
                        }
                    }
                }
                val merged = mergeSnapshotWithPending("photos", remote, _photos.value) { it.id }
                if (merged != _photos.value) {
                    _photos.value = merged
                    scheduleBackgroundPersist()
                }
                if (merged.any { it.dataUrl.isBlank() && it.cloudUrl.isNotBlank() && it.id !in failedDriveHydrateIds }) {
                    scope.launch { hydrateDrivePhotosIfNeeded() }
                }
            })
        }
    }

    private fun detachFirestoreSync() {
        for (reg in activeListeners) {
            reg.remove()
        }
        activeListeners.clear()
        activeUserId = null
        _completedInitialSyncUid.value = null
    }

    suspend fun showToast(message: String, type: String = "info") {
        _toastEvent.emit(message to type)
    }

    // --- Photos & KYC Attachments ---
    private fun resolveDisplayName(uri: Uri): String {
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else null
            } ?: uri.lastPathSegment?.substringAfterLast('/') ?: ""
        } catch (_: Exception) {
            uri.lastPathSegment?.substringAfterLast('/') ?: ""
        }
    }

    suspend fun compressAndSavePhoto(
        uri: Uri,
        type: String,
        loanId: String,
        ledger: String,
        filename: String = "",
        customerId: String = "",
        awaitCloudSync: Boolean = true
    ): LoanPhoto? = withContext(Dispatchers.IO) {
        val detectedMime = context.contentResolver.getType(uri)?.lowercase().orEmpty()
        val displayName = filename.ifBlank { resolveDisplayName(uri) }
        val isPdf = detectedMime == "application/pdf" || displayName.lowercase().endsWith(".pdf")

        val rawBytes: ByteArray
        val mimeType: String
        if (isPdf) {
            val pdfBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: return@withContext null
            if (pdfBytes.size > MAX_KYC_PDF_BYTES) {
                showToast("KYC PDF exceeds 5 MB limit for Google Drive storage", "error")
                return@withContext null
            }
            rawBytes = pdfBytes
            mimeType = "application/pdf"
        } else {
            val maxDim = if (type == "customer_photo") 1200 else 1600
            rawBytes = compressImageUriToJpeg(uri, maxSize = maxDim) ?: return@withContext null
            mimeType = "image/jpeg"
        }

        val base64Str = Base64.encodeToString(rawBytes, Base64.NO_WRAP)
        val dataUrl = "data:$mimeType;base64,$base64Str"

        val user = authOrNull()?.currentUser
        val uid = user?.uid ?: "local"
        val now = Instant.now().toString()
        val id = "img-${UUID.randomUUID().toString().take(8)}"

        val defaultExt = if (mimeType == "application/pdf") "pdf" else "jpg"
        val photo = LoanPhoto(
            id = id,
            userId = uid,
            loanId = loanId,
            customerId = customerId,
            ledger = ledger,
            type = type,
            mimeType = mimeType,
            dataUrl = dataUrl,
            storageProvider = "local",
            cloudUrl = "",
            filename = displayName.ifBlank { "$type-$id.$defaultExt" },
            createdAt = now
        )

        _photos.value = listOf(photo) + _photos.value
        markPendingUpsert("photos", id)

        val cs = _settings.value.cloudStorage
        val shouldUploadDrive = cs.googleDriveEnabled && (mimeType == "image/jpeg" || mimeType == "application/pdf")

        val finishCloudAndDrive: suspend () -> Unit = {
            var currentPhoto = photo
            if (shouldUploadDrive) {
                val prefix = ledger.ifBlank { customerId.ifBlank { "Photo" } }
                val uploadName = "GoldDesk_${prefix}_${type}_$id.$defaultExt"
                val driveUrl = uploadBytesToGoogleDriveWithAutoRefresh(uploadName, rawBytes, mimeType)
                if (!driveUrl.isNullOrBlank()) {
                    currentPhoto = currentPhoto.copy(storageProvider = "gdrive", cloudUrl = driveUrl)
                    _photos.value = _photos.value.map { if (it.id == id) currentPhoto else it }
                    markPendingUpsert("photos", id)
                    scheduleBackgroundPersist()
                }
            }
            if (user != null) {
                val docRef = userDoc(uid).collection("photos").document(id)
                try {
                    docRef.set(preparePhotoForFirestore(currentPhoto, uid), SetOptions.merge()).await()
                    clearPendingUpsert("photos", id)
                    _syncStatus.value = SyncStatus.Synced(Instant.now().toString(), pendingSyncCount())
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val msg = handleFirestoreError(e, OperationType.WRITE, docRef.path)
                    _syncStatus.value = SyncStatus.Error(msg, pendingSyncCount())
                }
            }
        }

        if (awaitCloudSync) {
            saveLocalData()
            finishCloudAndDrive()
        } else {
            scheduleBackgroundPersist()
            scope.launch { finishCloudAndDrive() }
        }
        photo
    }

    private fun isPhotoReferencedElsewhere(
        photoId: String,
        excludeLoanIds: Set<String> = emptySet(),
        excludeCustomerIds: Set<String> = emptySet()
    ): Boolean {
        val usedByLoans = _loans.value.any { loan ->
            loan.id !in excludeLoanIds && (photoId in loan.imageIds || photoId in loan.previousImageIds)
        }
        if (usedByLoans) return true
        return _customers.value.any { c ->
            c.id !in excludeCustomerIds && (c.photoId == photoId || photoId in c.kycPhotoIds)
        }
    }

    private fun compressImageUriToJpeg(uri: Uri, maxSize: Int = 1600): ByteArray? {
        return try {
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, boundsOpts)
            }
            var sampleSize = 1
            val rawMax = max(boundsOpts.outWidth, boundsOpts.outHeight)
            while (rawMax > maxSize * sampleSize * 2) {
                sampleSize *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            val original = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            } ?: return null

            val ratio = min(1f, maxSize.toFloat() / max(original.width, original.height).toFloat())
            val outW = max(1, (original.width * ratio).toInt())
            val outH = max(1, (original.height * ratio).toInt())

            val baos = ByteArrayOutputStream(64 * 1024)
            if (outW == original.width && outH == original.height) {
                original.compress(Bitmap.CompressFormat.JPEG, 85, baos)
                original.recycle()
            } else {
                val output = Bitmap.createBitmap(outW, outH, Bitmap.Config.RGB_565)
                val canvas = Canvas(output)
                canvas.drawColor(Color.WHITE)
                val paint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
                canvas.drawBitmap(original, null, android.graphics.Rect(0, 0, outW, outH), paint)
                original.recycle()
                output.compress(Bitmap.CompressFormat.JPEG, 85, baos)
                output.recycle()
            }
            baos.toByteArray()
        } catch (e: Exception) {
            Log.e(TAG, "Failed compressing image (${e.javaClass.simpleName})")
            null
        }
    }

    internal fun resolveTargetDriveEmail(preferredEmail: String? = null): String? {
        val candidates = listOf(
            preferredEmail,
            _settings.value.cloudStorage.googleDriveAccountEmail
        )
        return candidates
            .mapNotNull { it?.trim()?.lowercase() }
            .firstOrNull { it.contains("@") && it.contains(".") }
    }

    internal fun buildDriveAuthorizationRequest(preferredEmail: String? = null): AuthorizationRequest {
        val builder = AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope(DRIVE_FILE_SCOPE)))
        val targetEmail = resolveTargetDriveEmail(preferredEmail)
        if (!targetEmail.isNullOrBlank()) {
            builder.setAccount(Account(targetEmail, "com.google"))
        }
        return builder.build()
    }

    suspend fun connectGoogleDrive(preferredEmail: String? = null): DriveAuthResult = withContext(Dispatchers.IO) {
        if (authOrNull()?.currentUser == null) {
            clearVolatileTokens()
            return@withContext DriveAuthResult.Error("Sign in with an approved Google account first before connecting Google Drive.")
        }
        val explicitEmail = preferredEmail?.trim()?.lowercase()?.takeIf { it.contains("@") }
        val resolvedEmail = resolveTargetDriveEmail(explicitEmail)
        if (explicitEmail != null && !explicitEmail.equals(_settings.value.cloudStorage.googleDriveAccountEmail, ignoreCase = true)) {
            clearVolatileTokens()
        }
        try {
            val request = buildDriveAuthorizationRequest(resolvedEmail)
            val result = Identity.getAuthorizationClient(context.applicationContext)
                .authorize(request)
                .await()

            if (result.hasResolution()) {
                val pendingIntent: PendingIntent? = result.pendingIntent
                if (pendingIntent != null) {
                    return@withContext DriveAuthResult.NeedsConsent(pendingIntent)
                }
                return@withContext DriveAuthResult.Error("Google Drive authorization requires user consent, but no consent prompt was returned.")
            }

            val token = result.accessToken
            if (token.isNullOrBlank()) {
                return@withContext DriveAuthResult.Error("Google did not return an access token. Please try again.")
            }
            finalizeGoogleDriveConnection(token)
        } catch (e: ApiException) {
            Log.w(TAG, "Google Drive authorize ApiException (${e.statusCode})")
            DriveAuthResult.Error(formatDriveAuthApiError(e, resolvedEmail))
        } catch (e: Exception) {
            Log.e(TAG, "Google Drive connect failed (${e.javaClass.simpleName})")
            DriveAuthResult.Error("Failed to connect Google Drive.")
        }
    }

    suspend fun completeGoogleDriveAuthorization(data: Intent?): DriveAuthResult = withContext(Dispatchers.IO) {
        if (authOrNull()?.currentUser == null) {
            clearVolatileTokens()
            return@withContext DriveAuthResult.Error("Sign in with an approved Google account first.")
        }
        if (data == null) {
            return@withContext DriveAuthResult.Error("Google Drive authorization was cancelled.")
        }
        try {
            val result = Identity.getAuthorizationClient(context.applicationContext)
                .getAuthorizationResultFromIntent(data)
            val token = result.accessToken
            if (token.isNullOrBlank()) {
                return@withContext DriveAuthResult.Error("No Google Drive access token received after consent.")
            }
            finalizeGoogleDriveConnection(token)
        } catch (e: ApiException) {
            Log.w(TAG, "Google Drive consent result ApiException (${e.statusCode})")
            DriveAuthResult.Error(formatDriveAuthApiError(e, resolveTargetDriveEmail()))
        } catch (e: Exception) {
            Log.e(TAG, "Failed processing Google Drive consent result (${e.javaClass.simpleName})")
            DriveAuthResult.Error("Google Drive authorization failed.")
        }
    }

    suspend fun disconnectGoogleDrive(clearCredentialCache: Boolean = true) = withContext(Dispatchers.IO) {
        clearVolatileTokens()
        if (clearCredentialCache) {
            try {
                CredentialManager.create(context).clearCredentialState(ClearCredentialStateRequest())
            } catch (e: Exception) {
                Log.w(TAG, "Optional credential state clear skipped (${e.javaClass.simpleName})")
            }
        }
        val current = _settings.value
        saveSettings(
            current.copy(
                cloudStorage = current.cloudStorage.copy(
                    googleDriveEnabled = false,
                    googleDriveAccessToken = "",
                    googleDriveAccountName = "",
                    googleDriveAccountEmail = "",
                    googleDriveFolderId = ""
                )
            )
        )
    }

    private suspend fun finalizeGoogleDriveConnection(accessToken: String): DriveAuthResult {
        cachedDriveToken = accessToken
        cachedDriveTokenExpiresAtMs = System.currentTimeMillis() + DRIVE_TOKEN_TTL_MS
        failedDriveHydrateIds.clear()

        val (ok, info) = fetchDriveUserInfo(accessToken)
        if (!ok) {
            return DriveAuthResult.Error(info.first)
        }
        val displayName = info.first.ifBlank { "Google Drive" }
        val email = info.second
        val folderId = findOrCreateDriveFolder(accessToken) ?: _settings.value.cloudStorage.googleDriveFolderId

        val current = _settings.value
        saveSettings(
            current.copy(
                cloudStorage = current.cloudStorage.copy(
                    googleDriveEnabled = true,
                    googleDriveAccountName = displayName,
                    googleDriveAccountEmail = email,
                    googleDriveFolderId = folderId
                )
            )
        )
        scope.launch {
            hydrateDrivePhotosIfNeeded()
            syncPendingPhotosToGoogleDrive()
        }
        return DriveAuthResult.Connected(displayName = displayName, email = email)
    }

    internal fun formatDriveAuthApiError(e: ApiException, targetEmail: String? = null): String {
        val msg = e.localizedMessage ?: "Google Play Services error (${e.statusCode})"
        val acctNote = targetEmail?.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
        return when {
            msg.contains("access_denied", ignoreCase = true) || e.statusCode == 403 ->
                "Google Drive returned 403 Access Denied$acctNote because the OAuth consent screen is in 'Testing' mode. " +
                    "In Google Cloud Console (project ${AuthManager.EXPECTED_PROJECT_ID}), add " +
                    "${targetEmail ?: "this approved Google account"} under OAuth consent screen → Test users (or publish to In production)."
            e.statusCode == 16 ->
                "Google Drive consent was cancelled before completion."
            e.statusCode == 10 || msg.contains("DEVELOPER_ERROR", ignoreCase = true) ->
                "OAuth configuration mismatch (code 10). Check Drive OAuth client setup or use session Manual Token fallback."
            msg.contains("network", ignoreCase = true) ->
                "Network error connecting to Google Drive. Check internet and try again."
            msg.contains("account", ignoreCase = true) || e.statusCode == 4 || e.statusCode == 5 ->
                "Google account${acctNote} is not signed in on this Android device yet. Add ${targetEmail ?: "the approved Google account"} in Android Settings → Accounts (or switch account) and retry."
            else ->
                "Google Drive sign-in error (code ${e.statusCode}). Please check connection and try again."
        }
    }

    private suspend fun resolveValidDriveToken(forceRefresh: Boolean = false): String? {
        if (authOrNull()?.currentUser == null) {
            clearVolatileTokens()
            return null
        }
        val now = System.currentTimeMillis()
        if (!forceRefresh) {
            val existing = cachedDriveToken
            if (!existing.isNullOrBlank() && now < cachedDriveTokenExpiresAtMs) {
                return existing
            }
        } else {
            cachedDriveToken = null
            cachedDriveTokenExpiresAtMs = 0L
        }

        try {
            val request = buildDriveAuthorizationRequest()
            val result = Identity.getAuthorizationClient(context.applicationContext)
                .authorize(request)
                .await()
            if (!result.hasResolution() && !result.accessToken.isNullOrBlank()) {
                val fresh = result.accessToken!!
                cachedDriveToken = fresh
                cachedDriveTokenExpiresAtMs = System.currentTimeMillis() + DRIVE_TOKEN_TTL_MS
                return fresh
            }
        } catch (e: Exception) {
            Log.w(TAG, "Silent Drive token refresh unavailable (${e.javaClass.simpleName})")
        }

        return volatileManualDriveToken.trim().takeIf {
            it.isNotBlank() && System.currentTimeMillis() < volatileManualDriveExpiresAtMs
        }
    }

    private fun fetchDriveUserInfo(accessToken: String): Pair<Boolean, Pair<String, String>> {
        return try {
            val req = Request.Builder()
                .url("https://www.googleapis.com/drive/v3/about?fields=user")
                .addHeader("Authorization", "Bearer $accessToken")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    if (resp.code == 401 || resp.code == 403) {
                        clearVolatileTokens()
                    }
                    val errHint = if (resp.code == 403) {
                        "Google Drive API permission denied (HTTP 403). Ensure Drive API is enabled and consent screen allows this approved Google account."
                    } else {
                        "Drive verification failed (HTTP ${resp.code})"
                    }
                    return false to (errHint to "")
                }
                val obj = JSONObject(resp.body?.string().orEmpty())
                val userObj = obj.optJSONObject("user")
                val name = userObj?.optString("displayName").orEmpty().ifBlank { "Google Drive" }
                val email = userObj?.optString("emailAddress").orEmpty()
                true to (name to email)
            }
        } catch (_: Exception) {
            false to ("Network error contacting Google Drive" to "")
        }
    }

    private fun findOrCreateDriveFolder(accessToken: String): String? {
        return try {
            val query = java.net.URLEncoder.encode(
                "name = '$DRIVE_FOLDER_NAME' and mimeType = 'application/vnd.google-apps.folder' and trashed = false",
                "UTF-8"
            )
            val listReq = Request.Builder()
                .url("https://www.googleapis.com/drive/v3/files?q=$query&fields=files(id,name)&pageSize=1")
                .addHeader("Authorization", "Bearer $accessToken")
                .get()
                .build()
            httpClient.newCall(listReq).execute().use { resp ->
                if (resp.isSuccessful) {
                    val files = JSONObject(resp.body?.string().orEmpty()).optJSONArray("files")
                    if (files != null && files.length() > 0) {
                        val existingId = files.getJSONObject(0).optString("id")
                        if (existingId.isNotBlank()) return existingId
                    }
                }
            }

            val createBody = JSONObject().apply {
                put("name", DRIVE_FOLDER_NAME)
                put("mimeType", "application/vnd.google-apps.folder")
            }.toString().toRequestBody("application/json; charset=utf-8".toMediaType())

            val createReq = Request.Builder()
                .url("https://www.googleapis.com/drive/v3/files?fields=id")
                .addHeader("Authorization", "Bearer $accessToken")
                .post(createBody)
                .build()
            httpClient.newCall(createReq).execute().use { resp ->
                if (!resp.isSuccessful) return null
                JSONObject(resp.body?.string().orEmpty()).optString("id").ifBlank { null }
            }
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun uploadBytesToGoogleDriveWithAutoRefresh(
        fileName: String,
        bytes: ByteArray,
        mimeType: String = "image/jpeg"
    ): String? {
        val token = resolveValidDriveToken(forceRefresh = false) ?: return null
        val cs = _settings.value.cloudStorage
        var folderId = cs.googleDriveFolderId.ifBlank {
            findOrCreateDriveFolder(token)?.also { newId ->
                _settings.value = _settings.value.copy(
                    cloudStorage = _settings.value.cloudStorage.copy(googleDriveFolderId = newId)
                )
                saveLocalData()
            }.orEmpty()
        }

        val firstAttempt = executeDriveMultipartUpload(token, fileName, bytes, folderId, mimeType)
        if (firstAttempt.first != null) return firstAttempt.first

        if (firstAttempt.second == 401) {
            val freshToken = resolveValidDriveToken(forceRefresh = true) ?: return null
            if (folderId.isBlank()) {
                folderId = findOrCreateDriveFolder(freshToken).orEmpty()
            }
            val retry = executeDriveMultipartUpload(freshToken, fileName, bytes, folderId, mimeType)
            if (retry.first != null) return retry.first
            if (retry.second == 401) {
                showToast("Google Drive access needs reconnect in Settings", "info")
            }
        } else if (firstAttempt.second == 404 && folderId.isNotBlank()) {
            val recreatedId = findOrCreateDriveFolder(token).orEmpty()
            if (recreatedId.isNotBlank()) {
                _settings.value = _settings.value.copy(
                    cloudStorage = _settings.value.cloudStorage.copy(googleDriveFolderId = recreatedId)
                )
                saveLocalData()
                return executeDriveMultipartUpload(token, fileName, bytes, recreatedId, mimeType).first
            }
        }
        return null
    }

    private fun executeDriveMultipartUpload(
        accessToken: String,
        fileName: String,
        bytes: ByteArray,
        folderId: String,
        mimeType: String = "image/jpeg"
    ): Pair<String?, Int> {
        return try {
            val resolvedMime = mimeType.ifBlank { "image/jpeg" }
            val metaJson = JSONObject().apply {
                put("name", fileName)
                put("mimeType", resolvedMime)
                if (folderId.isNotBlank()) {
                    put("parents", JSONArray().put(folderId))
                }
            }.toString()
            val multipart = MultipartBody.Builder()
                .setType("multipart/related".toMediaType())
                .addPart(metaJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .addPart(bytes.toRequestBody(resolvedMime.toMediaType()))
                .build()
            val req = Request.Builder()
                .url("https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id,name,webViewLink")
                .addHeader("Authorization", "Bearer $accessToken")
                .post(multipart)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    if (resp.code == 401 || resp.code == 403) {
                        clearVolatileTokens()
                    }
                    return null to resp.code
                }
                val json = JSONObject(resp.body?.string() ?: "{}")
                val link = json.optString("webViewLink").ifBlank {
                    json.optString("id").takeIf { it.isNotBlank() }?.let { "https://drive.google.com/file/d/$it/view" }
                }
                link to resp.code
            }
        } catch (_: Exception) {
            null to 0
        }
    }

    internal fun extractDriveFileId(cloudUrl: String): String? {
        if (cloudUrl.isBlank()) return null
        val dMatch = Regex("""/d/([^/?#]+)""").find(cloudUrl)
        if (dMatch != null) return dMatch.groupValues[1]
        val idMatch = Regex("""[?&]id=([^&]+)""").find(cloudUrl)
        return idMatch?.groupValues?.getOrNull(1)
    }

    private fun executeDriveFileDownload(accessToken: String, fileId: String): Pair<ByteArray?, Int> {
        return try {
            val req = Request.Builder()
                .url("https://www.googleapis.com/drive/v3/files/$fileId?alt=media")
                .addHeader("Authorization", "Bearer $accessToken")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    if (resp.code == 401 || resp.code == 403) {
                        clearVolatileTokens()
                    }
                    return null to resp.code
                }
                val bytes = resp.body?.bytes()
                if (bytes == null || bytes.isEmpty()) null to resp.code else bytes to resp.code
            }
        } catch (_: Exception) {
            null to 0
        }
    }

    private suspend fun downloadBytesFromGoogleDriveWithAutoRefresh(fileId: String): ByteArray? {
        val token = resolveValidDriveToken(forceRefresh = false) ?: return null
        val firstAttempt = executeDriveFileDownload(token, fileId)
        if (firstAttempt.first != null) return firstAttempt.first

        if (firstAttempt.second == 401) {
            val freshToken = resolveValidDriveToken(forceRefresh = true) ?: return null
            val retry = executeDriveFileDownload(freshToken, fileId)
            if (retry.first != null) return retry.first
        }
        return null
    }

    suspend fun loadDrivePhotoLocally(photoId: String): Boolean = withContext(Dispatchers.IO) {
        val target = _photos.value.find { it.id == photoId } ?: return@withContext false
        if (target.dataUrl.isNotBlank()) return@withContext true
        val fileId = extractDriveFileId(target.cloudUrl) ?: return@withContext false
        val bytes = downloadBytesFromGoogleDriveWithAutoRefresh(fileId)
        if (bytes == null || bytes.isEmpty()) {
            failedDriveHydrateIds.add(photoId)
            return@withContext false
        }
        val mime = target.mimeType.ifBlank { "image/jpeg" }
        val encoded = "data:$mime;base64,${Base64.encodeToString(bytes, Base64.NO_WRAP)}"
        var updatedAny = false
        _photos.value = _photos.value.map { ph ->
            if (ph.id == photoId) {
                updatedAny = true
                ph.copy(dataUrl = encoded)
            } else {
                ph
            }
        }
        failedDriveHydrateIds.remove(photoId)
        if (updatedAny) {
            saveLocalData()
        }
        true
    }

    suspend fun hydrateDrivePhotosIfNeeded() = withContext(Dispatchers.IO) {
        if (authOrNull()?.currentUser == null || !_settings.value.cloudStorage.googleDriveEnabled) {
            return@withContext
        }
        driveHydrateMutex.withLock {
            val missing = _photos.value.filter {
                it.dataUrl.isBlank() &&
                    it.cloudUrl.isNotBlank() &&
                    it.id !in failedDriveHydrateIds &&
                    extractDriveFileId(it.cloudUrl) != null
            }
            if (missing.isEmpty()) return@withLock

            val token = resolveValidDriveToken(forceRefresh = false) ?: return@withLock
            if (token.isBlank()) return@withLock

            val hydratedMap = mutableMapOf<String, String>()
            missing.take(25).forEach { ph ->
                val fileId = extractDriveFileId(ph.cloudUrl) ?: return@forEach
                val bytes = downloadBytesFromGoogleDriveWithAutoRefresh(fileId)
                if (bytes != null && bytes.isNotEmpty()) {
                    val mime = ph.mimeType.ifBlank { "image/jpeg" }
                    hydratedMap[ph.id] = "data:$mime;base64,${Base64.encodeToString(bytes, Base64.NO_WRAP)}"
                    failedDriveHydrateIds.remove(ph.id)
                } else {
                    failedDriveHydrateIds.add(ph.id)
                }
            }
            if (hydratedMap.isNotEmpty()) {
                _photos.value = _photos.value.map { ph ->
                    val dataUrl = hydratedMap[ph.id]
                    if (dataUrl != null && ph.dataUrl.isBlank()) ph.copy(dataUrl = dataUrl) else ph
                }
                saveLocalData()
            }
        }
    }

    suspend fun syncPendingPhotosToGoogleDrive(): Pair<Int, Int> = withContext(Dispatchers.IO) {
        val isPendingDrive: (LoanPhoto) -> Boolean = { ph ->
            (ph.mimeType == "image/jpeg" || ph.mimeType == "application/pdf") &&
                (ph.storageProvider != "gdrive" || ph.cloudUrl.isBlank()) &&
                ph.dataUrl.contains("base64,")
        }
        if (authOrNull()?.currentUser == null) {
            clearVolatileTokens()
            showToast("Sign in with an approved Google account first", "info")
            return@withContext 0 to _photos.value.count(isPendingDrive)
        }
        val pending = _photos.value.filter(isPendingDrive)
        if (pending.isEmpty()) return@withContext 0 to 0

        val token = resolveValidDriveToken(forceRefresh = false)
        if (token.isNullOrBlank()) {
            showToast("Connect Google Drive in Settings to back up pending photos & PDFs", "info")
            return@withContext 0 to pending.size
        }

        var uploaded = 0
        val updatedMap = mutableMapOf<String, LoanPhoto>()
        val user = authOrNull()?.currentUser

        pending.forEach { ph ->
            val b64 = ph.dataUrl.substringAfter("base64,", "")
            val bytes = try {
                Base64.decode(b64, Base64.DEFAULT)
            } catch (_: Exception) {
                null
            }
            if (bytes != null && bytes.isNotEmpty()) {
                val ext = if (ph.mimeType == "application/pdf") "pdf" else "jpg"
                val prefix = ph.ledger.ifBlank { ph.customerId.ifBlank { "Photo" } }
                val uploadName = ph.filename.ifBlank { "GoldDesk_${prefix}_${ph.type}_${ph.id}.$ext" }
                val driveUrl = uploadBytesToGoogleDriveWithAutoRefresh(uploadName, bytes, ph.mimeType.ifBlank { "image/jpeg" })
                if (!driveUrl.isNullOrBlank()) {
                    val updated = ph.copy(storageProvider = "gdrive", cloudUrl = driveUrl)
                    updatedMap[ph.id] = updated
                    uploaded++
                    if (user != null) {
                        val ref = userDoc(user.uid).collection("photos").document(ph.id)
                        try {
                            ref.set(preparePhotoForFirestore(updated, user.uid), SetOptions.merge()).await()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            handleFirestoreError(e, OperationType.UPDATE, ref.path)
                        }
                    }
                }
            }
        }

        if (updatedMap.isNotEmpty()) {
            _photos.value = _photos.value.map { updatedMap[it.id] ?: it }
            saveLocalData()
        }
        if (uploaded > 0) {
            showToast("Backed up $uploaded file(s) to Google Drive", "success")
        }
        uploaded to pending.size
    }

    suspend fun testCloudStorageConnection(provider: String, accessToken: String): Pair<Boolean, String> =
        withContext(Dispatchers.IO) {
            if (provider == "gdrive") {
                if (authOrNull()?.currentUser == null) {
                    clearVolatileTokens()
                    return@withContext false to "Sign in with an approved Google account first."
                }
                val resolvedToken = resolveValidDriveToken(forceRefresh = true)
                    ?: accessToken.trim().takeIf { it.isNotBlank() }?.also { manual ->
                        volatileManualDriveToken = manual
                        volatileManualDriveExpiresAtMs = System.currentTimeMillis() + DRIVE_TOKEN_TTL_MS
                    }
                    ?: return@withContext false to "Tap 'Connect Google Drive' first."
                val (ok, info) = fetchDriveUserInfo(resolvedToken)
                return@withContext if (ok) {
                    val label = if (info.second.isNotBlank()) "${info.first} · ${info.second}" else info.first
                    true to "Connected ($label)"
                } else {
                    false to info.first
                }
            }

            if (accessToken.isBlank()) return@withContext false to "Enter an access token first."
            try {
                val request = when (provider) {
                    "onedrive" -> Request.Builder()
                        .url("https://graph.microsoft.com/v1.0/me")
                        .addHeader("Authorization", "Bearer $accessToken")
                        .get()
                        .build()
                    else -> Request.Builder()
                        .url("https://api.dropboxapi.com/2/users/get_current_account")
                        .addHeader("Authorization", "Bearer $accessToken")
                        .post("null".toRequestBody("application/json".toMediaType()))
                        .build()
                }
                httpClient.newCall(request).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val body = resp.body?.string().orEmpty()
                        val userName = try {
                            val obj = JSONObject(body)
                            when (provider) {
                                "onedrive" -> obj.optString("displayName").ifBlank { obj.optString("userPrincipalName") }
                                else -> obj.optJSONObject("name")?.optString("display_name") ?: "Dropbox"
                            }
                        } catch (_: Exception) {
                            provider.uppercase()
                        }
                        true to "Connected ($userName)"
                    } else {
                        if (resp.code == 401 || resp.code == 403) {
                            if (provider == "onedrive") {
                                volatileOneDriveToken = ""
                                volatileOneDriveExpiresAtMs = 0L
                            } else {
                                volatileDropboxToken = ""
                                volatileDropboxExpiresAtMs = 0L
                            }
                        }
                        false to "Connection failed (HTTP ${resp.code})"
                    }
                }
            } catch (_: Exception) {
                false to "Network error testing connection"
            }
        }

    // --- Customers ---
    suspend fun saveCustomer(
        customer: Customer,
        newCustomerPhotoUri: Uri? = null,
        removeExistingPhoto: Boolean = false,
        newKycUris: List<Uri> = emptyList(),
        removedKycPhotoIds: List<String> = emptyList(),
        awaitCloudSync: Boolean = true
    ): Customer = withContext(Dispatchers.IO) {
        val user = authOrNull()?.currentUser
        val uid = user?.uid ?: "local"
        val now = Instant.now().toString()

        val id = if (customer.id.isNotBlank()) customer.id else "cust-${UUID.randomUUID().toString().take(8)}"

        val existingCustomer = _customers.value.find { it.id == id }
        val photoIdsToDelete = mutableSetOf<String>()

        var resolvedPhotoId = customer.photoId
        if (removeExistingPhoto && resolvedPhotoId.isNotBlank()) {
            photoIdsToDelete.add(resolvedPhotoId)
            resolvedPhotoId = ""
        }
        if (newCustomerPhotoUri != null) {
            if (resolvedPhotoId.isNotBlank()) {
                photoIdsToDelete.add(resolvedPhotoId)
            }
            val savedPortrait = compressAndSavePhoto(
                uri = newCustomerPhotoUri,
                type = "customer_photo",
                loanId = "",
                ledger = customer.name.trim(),
                customerId = id,
                awaitCloudSync = awaitCloudSync
            )
            if (savedPortrait != null) {
                resolvedPhotoId = savedPortrait.id
            }
        }

        val removedSet = removedKycPhotoIds.toSet()
        photoIdsToDelete.addAll(removedSet)
        val retainedKycIds = (customer.kycPhotoIds.ifEmpty { existingCustomer?.kycPhotoIds.orEmpty() })
            .filter { it !in removedSet }
            .toMutableList()

        newKycUris.forEach { kycUri ->
            val savedKyc = compressAndSavePhoto(
                uri = kycUri,
                type = "customer_kyc",
                loanId = "",
                ledger = customer.name.trim(),
                customerId = id,
                awaitCloudSync = awaitCloudSync
            )
            if (savedKyc != null) {
                retainedKycIds.add(savedKyc.id)
            }
        }

        val item = customer.copy(
            id = id,
            userId = uid,
            name = InputValidator.sanitizeText(customer.name, 120),
            mobile = InputValidator.sanitizeText(customer.mobile, 40),
            altMobile = InputValidator.sanitizeText(customer.altMobile, 80),
            address = InputValidator.sanitizeText(customer.address, 300, allowNewlines = true),
            aadhaar = InputValidator.sanitizeText(customer.aadhaar, 24),
            otherId = InputValidator.sanitizeText(customer.otherId, 40).uppercase(),
            account = InputValidator.sanitizeText(customer.account, 40),
            ifsc = InputValidator.sanitizeText(customer.ifsc, 24),
            bankCustomerId = InputValidator.sanitizeText(customer.bankCustomerId, 40).uppercase(),
            nominee = InputValidator.sanitizeText(customer.nominee, 120),
            nomineeRelation = InputValidator.sanitizeText(customer.nomineeRelation, 60),
            nomineeAge = InputValidator.sanitizeText(customer.nomineeAge, 10),
            photoId = resolvedPhotoId,
            kycPhotoIds = retainedKycIds.distinct(),
            links = customer.links.ifEmpty { existingCustomer?.links.orEmpty() },
            createdAt = customer.createdAt.ifBlank { now },
            updatedAt = now
        )

        val current = _customers.value.toMutableList()
        val idx = current.indexOfFirst { it.id == id }
        if (idx >= 0) current[idx] = item else current.add(0, item)
        _customers.value = current

        val deletablePhotos = photoIdsToDelete.filter { pid ->
            pid != resolvedPhotoId &&
                pid !in item.kycPhotoIds &&
                !isPhotoReferencedElsewhere(pid, excludeCustomerIds = setOf(id))
        }.toSet()
        if (deletablePhotos.isNotEmpty()) {
            _photos.value = _photos.value.filter { it.id !in deletablePhotos }
            deletablePhotos.forEach { markPendingDelete("photos", it) }
        }
        markPendingUpsert("customers", id)

        val syncRemote: suspend () -> Unit = {
            if (user != null) {
                val custPath = "${userPath(uid)}/customers/$id"
                try {
                    val uDoc = userDoc(uid)
                    val batch = firestore.batch()
                    batch.set(
                        uDoc.collection("customers").document(id),
                        item,
                        SetOptions.merge()
                    )
                    deletablePhotos.forEach { pid ->
                        batch.delete(uDoc.collection("photos").document(pid))
                    }
                    batch.commit().await()
                    clearPendingUpsert("customers", id)
                    deletablePhotos.forEach { clearPendingDelete("photos", it) }
                    _syncStatus.value = SyncStatus.Synced(Instant.now().toString(), pendingSyncCount())
                    if (awaitCloudSync) {
                        showToast("Customer saved & synced to cloud", "success")
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val msg = handleFirestoreError(e, OperationType.WRITE, custPath)
                    _syncStatus.value = SyncStatus.Error(msg, pendingSyncCount())
                    showToast("Saved on device — $msg", "info")
                }
            } else if (awaitCloudSync) {
                showToast("Customer saved to device (local mode)", "info")
            }
        }

        if (awaitCloudSync) {
            saveLocalData()
            syncRemote()
        } else {
            scheduleBackgroundPersist()
            showToast(if (user != null) "Customer saved" else "Customer saved to device", "success")
            scope.launch { syncRemote() }
        }

        item
    }

    fun getCustomerDeleteImpact(customerId: String): CustomerDeleteImpact? {
        val customer = _customers.value.find { it.id == customerId } ?: return null
        val linkedLoans = _loans.value.filter { it.cid == customerId }
        val linkedLoanIds = linkedLoans.map { it.id }.toSet()

        val customerPhotoIds = buildSet {
            if (customer.photoId.isNotBlank()) add(customer.photoId)
            addAll(customer.kycPhotoIds)
        }
        val customerPhotos = _photos.value.filter { p ->
            p.customerId == customerId || p.id in customerPhotoIds
        }
        val exclusiveLoanPhotos = _photos.value.filter { p ->
            (p.loanId in linkedLoanIds || linkedLoans.any { p.id in it.imageIds }) &&
                !isPhotoReferencedElsewhere(
                    p.id,
                    excludeLoanIds = linkedLoanIds,
                    excludeCustomerIds = setOf(customerId)
                )
        }

        val currentSummary = BusinessLogic.calculateSettlements(_loans.value, _payments.value, _settings.value, _receivables.value)
        val remainingLoans = _loans.value.filter { it.cid != customerId }
        val afterSummary = BusinessLogic.calculateSettlements(remainingLoans, _payments.value, _settings.value, _receivables.value)

        return CustomerDeleteImpact(
            customer = customer,
            linkedLoans = linkedLoans,
            customerPhotos = customerPhotos,
            exclusiveLoanPhotos = exclusiveLoanPhotos,
            a2AccruedReduction = (currentSummary.a2.accrued - afterSummary.a2.accrued).coerceAtLeast(0.0),
            helperA1AccruedReduction = (currentSummary.helper.accrued - afterSummary.helper.accrued).coerceAtLeast(0.0),
            currentA2Paid = currentSummary.a2.paid,
            remainingA2AccruedAfterCascade = afterSummary.a2.accrued,
            currentHelperA1Paid = currentSummary.helper.paid,
            remainingHelperA1AccruedAfterCascade = afterSummary.helper.accrued
        )
    }

    suspend fun deleteCustomer(
        id: String,
        deleteLinkedLoans: Boolean = false,
        awaitCloudSync: Boolean = true
    ) = withContext(Dispatchers.IO) {
        val customer = _customers.value.find { it.id == id } ?: return@withContext
        val user = authOrNull()?.currentUser
        val uid = user?.uid ?: "local"

        val linkedLoans = _loans.value.filter { it.cid == id }
        val linkedLoanIds = linkedLoans.map { it.id }.toSet()
        val preservedTag = "[Customer deleted: ${customer.name}${if (customer.mobile.isNotBlank()) " · ${customer.mobile}" else ""}]"

        val customerOnlyPhotoIds = _photos.value.filter { p ->
            (p.customerId == id || p.id == customer.photoId || p.id in customer.kycPhotoIds) &&
                !isPhotoReferencedElsewhere(
                    p.id,
                    excludeLoanIds = if (deleteLinkedLoans) linkedLoanIds else emptySet(),
                    excludeCustomerIds = setOf(id)
                )
        }.map { it.id }.toSet()

        val loanPhotosToDelete = if (deleteLinkedLoans) {
            _photos.value.filter { p ->
                (p.loanId in linkedLoanIds || linkedLoans.any { p.id in it.imageIds }) &&
                    !isPhotoReferencedElsewhere(
                        p.id,
                        excludeLoanIds = linkedLoanIds,
                        excludeCustomerIds = setOf(id)
                    )
            }.map { it.id }.toSet()
        } else {
            emptySet()
        }

        val allPhotosToDelete = customerOnlyPhotoIds + loanPhotosToDelete
        val updatedLoansToPush = mutableListOf<Loan>()
        val updatedLinkedCustomersToPush = mutableListOf<Customer>()
        val nowCleanup = Instant.now().toString()

        _customers.value = _customers.value
            .filter { it.id != id }
            .map { existing ->
                if (existing.links.any { it.targetId == id }) {
                    val cleaned = existing.copy(
                        userId = if (uid != "local") uid else existing.userId,
                        links = existing.links.filter { it.targetId != id },
                        updatedAt = nowCleanup
                    )
                    updatedLinkedCustomersToPush.add(cleaned)
                    cleaned
                } else {
                    existing
                }
            }
        markPendingDelete("customers", id)
        updatedLinkedCustomersToPush.forEach { markPendingUpsert("customers", it.id) }

        if (deleteLinkedLoans) {
            val now = Instant.now().toString()
            _loans.value = _loans.value
                .filter { it.cid != id }
                .map { existing ->
                    var modified = existing
                    var changed = false
                    if (existing.renewedTo in linkedLoanIds) {
                        modified = modified.copy(renewedTo = "", updatedAt = now)
                        changed = true
                    }
                    if (existing.renewedFrom in linkedLoanIds) {
                        modified = modified.copy(renewedFrom = "", updatedAt = now)
                        changed = true
                    }
                    if (changed) {
                        updatedLoansToPush.add(modified)
                    }
                    modified
                }
            linkedLoans.forEach { markPendingDelete("loans", it.id) }
        } else {
            val now = Instant.now().toString()
            _loans.value = _loans.value.map { existing ->
                if (existing.cid == id) {
                    val nextNotes = if (existing.notes.contains(preservedTag)) {
                        existing.notes
                    } else {
                        listOf(existing.notes, preservedTag).filter { it.isNotBlank() }.joinToString("\n")
                    }
                    val updated = existing.copy(
                        cid = "",
                        userId = if (uid != "local") uid else existing.userId,
                        notes = nextNotes,
                        updatedAt = now
                    )
                    updatedLoansToPush.add(updated)
                    updated
                } else {
                    existing
                }
            }
        }

        updatedLoansToPush.forEach { markPendingUpsert("loans", it.id) }
        if (allPhotosToDelete.isNotEmpty()) {
            _photos.value = _photos.value.filter { it.id !in allPhotosToDelete }
            allPhotosToDelete.forEach { markPendingDelete("photos", it) }
        }

        val syncRemote: suspend () -> Unit = {
            if (user != null) {
                try {
                    val ops = mutableListOf<Pair<String, Any?>>()
                    ops.add("customers/$id" to null)
                    updatedLinkedCustomersToPush.forEach { c -> ops.add("customers/${c.id}" to c.copy(userId = uid)) }
                    if (deleteLinkedLoans) {
                        linkedLoans.forEach { loan -> ops.add("loans/${loan.id}" to null) }
                    }
                    updatedLoansToPush.forEach { loan -> ops.add("loans/${loan.id}" to loan.copy(userId = uid)) }
                    allPhotosToDelete.forEach { pid -> ops.add("photos/$pid" to null) }

                    val uDoc = userDoc(uid)
                    ops.chunked(200).forEach { chunk ->
                        val batch = firestore.batch()
                        chunk.forEach { (relPath, payload) ->
                            val parts = relPath.split("/")
                            val ref = uDoc.collection(parts[0]).document(parts[1])
                            if (payload == null) batch.delete(ref) else batch.set(ref, payload, SetOptions.merge())
                        }
                        batch.commit().await()
                    }
                    clearPendingDelete("customers", id)
                    updatedLinkedCustomersToPush.forEach { clearPendingUpsert("customers", it.id) }
                    if (deleteLinkedLoans) linkedLoans.forEach { clearPendingDelete("loans", it.id) }
                    updatedLoansToPush.forEach { clearPendingUpsert("loans", it.id) }
                    allPhotosToDelete.forEach { clearPendingDelete("photos", it) }
                    _syncStatus.value = SyncStatus.Synced(Instant.now().toString(), pendingSyncCount())
                    if (awaitCloudSync) {
                        showToast(
                            if (deleteLinkedLoans && linkedLoans.isNotEmpty()) {
                                "Customer & ${linkedLoans.size} linked loan(s) deleted from cloud & device"
                            } else {
                                "Customer profile deleted from cloud & device"
                            },
                            "success"
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val msg = handleFirestoreError(e, OperationType.DELETE, "${userPath(uid)}/customers/$id")
                    _syncStatus.value = SyncStatus.Error(msg, pendingSyncCount())
                    showToast("Deleted on device — $msg", "info")
                }
            } else if (awaitCloudSync) {
                showToast(
                    if (deleteLinkedLoans && linkedLoans.isNotEmpty()) {
                        "Customer & ${linkedLoans.size} linked loan(s) deleted from device"
                    } else {
                        "Customer deleted from device (linked loans preserved)"
                    },
                    "info"
                )
            }
        }

        if (awaitCloudSync) {
            saveLocalData()
            syncRemote()
        } else {
            scheduleBackgroundPersist()
            showToast(
                if (deleteLinkedLoans && linkedLoans.isNotEmpty()) {
                    "Customer & ${linkedLoans.size} linked loan(s) deleted"
                } else {
                    "Customer profile deleted"
                },
                "info"
            )
            scope.launch { syncRemote() }
        }
    }

    suspend fun linkCustomers(sourceId: String, targetId: String, reason: String, awaitCloudSync: Boolean = true): Boolean = withContext(Dispatchers.IO) {
        if (sourceId.isBlank() || targetId.isBlank() || sourceId == targetId) return@withContext false
        val src = _customers.value.find { it.id == sourceId } ?: return@withContext false
        val tgt = _customers.value.find { it.id == targetId } ?: return@withContext false

        val user = authOrNull()?.currentUser
        val uid = user?.uid ?: "local"
        val now = Instant.now().toString()
        val cleanReason = InputValidator.sanitizeText(reason, 120).ifBlank { "Manual Link" }

        val updatedSrc = src.copy(
            userId = uid,
            links = (src.links.filter { it.targetId != targetId } + CustomerLink(targetId = targetId, reason = cleanReason, createdAt = now)),
            updatedAt = now
        )
        val updatedTgt = tgt.copy(
            userId = uid,
            links = (tgt.links.filter { it.targetId != sourceId } + CustomerLink(targetId = sourceId, reason = cleanReason, createdAt = now)),
            updatedAt = now
        )

        _customers.value = _customers.value.map {
            when (it.id) {
                sourceId -> updatedSrc
                targetId -> updatedTgt
                else -> it
            }
        }
        markPendingUpsert("customers", sourceId)
        markPendingUpsert("customers", targetId)

        val syncRemote: suspend () -> Unit = {
            if (user != null) {
                try {
                    val uDoc = userDoc(uid)
                    val batch = firestore.batch()
                    batch.set(uDoc.collection("customers").document(sourceId), updatedSrc, SetOptions.merge())
                    batch.set(uDoc.collection("customers").document(targetId), updatedTgt, SetOptions.merge())
                    batch.commit().await()
                    clearPendingUpsert("customers", sourceId)
                    clearPendingUpsert("customers", targetId)
                    _syncStatus.value = SyncStatus.Synced(Instant.now().toString(), pendingSyncCount())
                    if (awaitCloudSync) showToast("Customers linked & synced", "success")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val msg = handleFirestoreError(e, OperationType.WRITE, "${userPath(uid)}/customers/$sourceId")
                    _syncStatus.value = SyncStatus.Error(msg, pendingSyncCount())
                    showToast("Linked on device — $msg", "info")
                }
            } else if (awaitCloudSync) {
                showToast("Customers linked on device", "info")
            }
        }

        if (awaitCloudSync) {
            saveLocalData()
            syncRemote()
        } else {
            scheduleBackgroundPersist()
            showToast("Customers linked", "success")
            scope.launch { syncRemote() }
        }
        true
    }

    suspend fun unlinkCustomers(sourceId: String, targetId: String, awaitCloudSync: Boolean = true): Boolean = withContext(Dispatchers.IO) {
        if (sourceId.isBlank() || targetId.isBlank()) return@withContext false
        val src = _customers.value.find { it.id == sourceId }
        val tgt = _customers.value.find { it.id == targetId }
        if (src == null && tgt == null) return@withContext false

        val user = authOrNull()?.currentUser
        val uid = user?.uid ?: "local"
        val now = Instant.now().toString()

        val updatedSrc = src?.copy(
            userId = uid,
            links = src.links.filter { it.targetId != targetId },
            updatedAt = now
        )
        val updatedTgt = tgt?.copy(
            userId = uid,
            links = tgt.links.filter { it.targetId != sourceId },
            updatedAt = now
        )

        _customers.value = _customers.value.map { c ->
            when {
                updatedSrc != null && c.id == sourceId -> updatedSrc
                updatedTgt != null && c.id == targetId -> updatedTgt
                else -> c
            }
        }
        if (updatedSrc != null) markPendingUpsert("customers", sourceId)
        if (updatedTgt != null) markPendingUpsert("customers", targetId)

        val syncRemote: suspend () -> Unit = {
            if (user != null) {
                try {
                    val uDoc = userDoc(uid)
                    val batch = firestore.batch()
                    if (updatedSrc != null) batch.set(uDoc.collection("customers").document(sourceId), updatedSrc, SetOptions.merge())
                    if (updatedTgt != null) batch.set(uDoc.collection("customers").document(targetId), updatedTgt, SetOptions.merge())
                    batch.commit().await()
                    if (updatedSrc != null) clearPendingUpsert("customers", sourceId)
                    if (updatedTgt != null) clearPendingUpsert("customers", targetId)
                    _syncStatus.value = SyncStatus.Synced(Instant.now().toString(), pendingSyncCount())
                    if (awaitCloudSync) showToast("Customer link removed & synced", "success")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val msg = handleFirestoreError(e, OperationType.UPDATE, "${userPath(uid)}/customers/$sourceId")
                    _syncStatus.value = SyncStatus.Error(msg, pendingSyncCount())
                    showToast("Unlinked on device — $msg", "info")
                }
            } else if (awaitCloudSync) {
                showToast("Customer link removed on device", "info")
            }
        }

        if (awaitCloudSync) {
            saveLocalData()
            syncRemote()
        } else {
            scheduleBackgroundPersist()
            showToast("Customer link removed", "info")
            scope.launch { syncRemote() }
        }
        true
    }

    // --- Loans ---
    suspend fun saveLoan(
        loan: Loan,
        goldPhotoUri: Uri? = null,
        appPhotoUri: Uri? = null,
        removedPhotoIds: Set<String> = emptySet(),
        awaitCloudSync: Boolean = true
    ): Loan = withContext(Dispatchers.IO) {
        val user = authOrNull()?.currentUser
        val uid = user?.uid ?: "local"
        val now = Instant.now().toString()
        val todayStr = LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE)

        val id = if (loan.id.isNotBlank()) loan.id else "L-${UUID.randomUUID().toString().take(8)}"
        val charge = if (loan.isBankStaff) 0.0 else loan.charge
        val alloc = BusinessLogic.allocateFee(charge, _settings.value)

        val updatedImageIds = loan.imageIds.filter { it !in removedPhotoIds }.toMutableList()
        val replacedPhotoIds = mutableSetOf<String>().apply { addAll(removedPhotoIds) }

        if (goldPhotoUri != null) {
            val oldGoldIds = _photos.value.filter { it.id in updatedImageIds && it.type == "gold" }.map { it.id }.toSet()
            replacedPhotoIds.addAll(oldGoldIds)
            updatedImageIds.removeAll(oldGoldIds)
            compressAndSavePhoto(goldPhotoUri, "gold", id, loan.ledger.trim(), awaitCloudSync = awaitCloudSync)?.let {
                updatedImageIds.add(it.id)
            }
        }
        if (appPhotoUri != null) {
            val oldAppIds = _photos.value.filter { it.id in updatedImageIds && it.type == "application" }.map { it.id }.toSet()
            replacedPhotoIds.addAll(oldAppIds)
            updatedImageIds.removeAll(oldAppIds)
            compressAndSavePhoto(appPhotoUri, "application", id, loan.ledger.trim(), awaitCloudSync = awaitCloudSync)?.let {
                updatedImageIds.add(it.id)
            }
        }

        val item = loan.copy(
            id = id,
            userId = uid,
            cid = InputValidator.sanitizeText(loan.cid, 64),
            ledger = InputValidator.sanitizeText(loan.ledger, 60),
            loanAccountNumber = InputValidator.sanitizeText(loan.loanAccountNumber, 60),
            loanType = BusinessLogic.normalizeLoanType(loan.loanType),
            bankCustomerId = InputValidator.sanitizeText(loan.bankCustomerId, 40).uppercase(),
            altMobile = InputValidator.sanitizeText(loan.altMobile, 80),
            nominee = InputValidator.sanitizeText(loan.nominee, 120),
            nomineeRelation = InputValidator.sanitizeText(loan.nomineeRelation, 60),
            nomineeAge = InputValidator.sanitizeText(loan.nomineeAge, 10),
            amount = loan.amount.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
            charge = charge.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
            received = charge.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
            isBankStaff = loan.isBankStaff,
            date = InputValidator.sanitizeText(loan.date, 20).ifBlank { todayStr },
            renewal = InputValidator.sanitizeText(loan.renewal, 20),
            renewalStatus = InputValidator.sanitizeText(loan.renewalStatus, 40).ifBlank { "Active" },
            notes = InputValidator.sanitizeText(loan.notes, 500, allowNewlines = true),
            imageIds = updatedImageIds.distinct(),
            alloc = alloc,
            renewalHistory = loan.renewalHistory.ifEmpty {
                listOf(RenewalHistoryEntry(date = todayStr, action = "Loan registered"))
            },
            createdAt = loan.createdAt.ifBlank { now },
            updatedAt = now
        )

        val current = _loans.value.toMutableList()
        val idx = current.indexOfFirst { it.id == id }
        if (idx >= 0) current[idx] = item else current.add(0, item)
        _loans.value = current

        val deletablePhotos = replacedPhotoIds.filter { pid ->
            pid !in item.imageIds && !isPhotoReferencedElsewhere(pid, excludeLoanIds = setOf(id))
        }.toSet()
        if (deletablePhotos.isNotEmpty()) {
            _photos.value = _photos.value.filter { it.id !in deletablePhotos }
            deletablePhotos.forEach { markPendingDelete("photos", it) }
        }
        markPendingUpsert("loans", id)

        val syncRemote: suspend () -> Unit = {
            if (user != null) {
                val loanPath = "${userPath(uid)}/loans/$id"
                try {
                    val uDoc = userDoc(uid)
                    val batch = firestore.batch()
                    batch.set(
                        uDoc.collection("loans").document(id),
                        item,
                        SetOptions.merge()
                    )
                    deletablePhotos.forEach { pid ->
                        batch.delete(uDoc.collection("photos").document(pid))
                    }
                    batch.commit().await()
                    clearPendingUpsert("loans", id)
                    deletablePhotos.forEach { clearPendingDelete("photos", it) }
                    _syncStatus.value = SyncStatus.Synced(Instant.now().toString(), pendingSyncCount())
                    if (awaitCloudSync) {
                        showToast("Loan saved & synced to cloud", "success")
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val msg = handleFirestoreError(e, OperationType.WRITE, loanPath)
                    _syncStatus.value = SyncStatus.Error(msg, pendingSyncCount())
                    showToast("Loan saved on device — $msg", "info")
                }
            } else if (awaitCloudSync) {
                showToast("Loan saved to device (local mode)", "info")
            }
        }

        if (awaitCloudSync) {
            saveLocalData()
            syncRemote()
        } else {
            scheduleBackgroundPersist()
            showToast(if (user != null) "Loan saved" else "Loan saved to device", "success")
            scope.launch { syncRemote() }
        }

        item
    }

    fun getLoanDeleteImpact(loanId: String): LoanDeleteImpact? {
        val loan = _loans.value.find { it.id == loanId } ?: return null
        val customer = _customers.value.find { it.id == loan.cid }
        val allLoanPhotos = _photos.value.filter { p -> p.loanId == loanId || p.id in loan.imageIds }
        val exclusivePhotos = allLoanPhotos.filter { p ->
            !isPhotoReferencedElsewhere(p.id, excludeLoanIds = setOf(loanId))
        }
        val sharedPhotoCount = (allLoanPhotos.size - exclusivePhotos.size).coerceAtLeast(0)
        val predecessor = if (loan.renewedFrom.isNotBlank()) _loans.value.find { it.id == loan.renewedFrom } else null
        val successor = if (loan.renewedTo.isNotBlank()) _loans.value.find { it.id == loan.renewedTo } else null

        val currentSummary = BusinessLogic.calculateSettlements(_loans.value, _payments.value, _settings.value, _receivables.value)
        val remainingLoans = _loans.value.filter { it.id != loanId }
        val afterSummary = BusinessLogic.calculateSettlements(remainingLoans, _payments.value, _settings.value, _receivables.value)

        return LoanDeleteImpact(
            loan = loan,
            customer = customer,
            exclusivePhotos = exclusivePhotos,
            sharedPhotoCount = sharedPhotoCount,
            predecessorLoan = predecessor,
            successorLoan = successor,
            a2AccruedReduction = (currentSummary.a2.accrued - afterSummary.a2.accrued).coerceAtLeast(0.0),
            helperA1AccruedReduction = (currentSummary.helper.accrued - afterSummary.helper.accrued).coerceAtLeast(0.0),
            currentA2Paid = currentSummary.a2.paid,
            remainingA2AccruedAfterDelete = afterSummary.a2.accrued,
            currentHelperA1Paid = currentSummary.helper.paid,
            remainingHelperA1AccruedAfterDelete = afterSummary.helper.accrued
        )
    }

    suspend fun deleteLoan(id: String, awaitCloudSync: Boolean = true) = withContext(Dispatchers.IO) {
        val loan = _loans.value.find { it.id == id } ?: return@withContext
        val user = authOrNull()?.currentUser
        val uid = user?.uid ?: "local"
        val now = Instant.now().toString()
        val todayStr = LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE)

        val exclusivePhotoIds = _photos.value.filter { p ->
            (p.loanId == id || p.id in loan.imageIds) &&
                !isPhotoReferencedElsewhere(p.id, excludeLoanIds = setOf(id))
        }.map { it.id }.toSet()

        val updatedLinkedLoans = mutableListOf<Loan>()
        _loans.value = _loans.value
            .filter { it.id != id }
            .map { existing ->
                var modified = existing
                var changed = false
                if (existing.renewedTo == id) {
                    modified = modified.copy(
                        renewedTo = "",
                        userId = if (uid != "local") uid else existing.userId,
                        renewalHistory = existing.renewalHistory + RenewalHistoryEntry(
                            date = todayStr,
                            action = "Linked renewal (${loan.ledger}) deleted"
                        ),
                        updatedAt = now
                    )
                    changed = true
                }
                if (existing.renewedFrom == id) {
                    modified = modified.copy(
                        renewedFrom = "",
                        userId = if (uid != "local") uid else existing.userId,
                        renewalHistory = existing.renewalHistory + RenewalHistoryEntry(
                            date = todayStr,
                            action = "Previous loan (${loan.ledger}) deleted"
                        ),
                        updatedAt = now
                    )
                    changed = true
                }
                if (changed) {
                    updatedLinkedLoans.add(modified)
                }
                modified
            }

        markPendingDelete("loans", id)
        updatedLinkedLoans.forEach { markPendingUpsert("loans", it.id) }
        if (exclusivePhotoIds.isNotEmpty()) {
            _photos.value = _photos.value.filter { it.id !in exclusivePhotoIds }
            exclusivePhotoIds.forEach { markPendingDelete("photos", it) }
        }

        val syncRemote: suspend () -> Unit = {
            if (user != null) {
                try {
                    val batch = firestore.batch()
                    val uDoc = userDoc(uid)
                    batch.delete(uDoc.collection("loans").document(id))
                    updatedLinkedLoans.forEach { linked ->
                        batch.set(uDoc.collection("loans").document(linked.id), linked.copy(userId = uid), SetOptions.merge())
                    }
                    exclusivePhotoIds.forEach { pid ->
                        batch.delete(uDoc.collection("photos").document(pid))
                    }
                    batch.commit().await()
                    clearPendingDelete("loans", id)
                    updatedLinkedLoans.forEach { clearPendingUpsert("loans", it.id) }
                    exclusivePhotoIds.forEach { clearPendingDelete("photos", it) }
                    _syncStatus.value = SyncStatus.Synced(Instant.now().toString(), pendingSyncCount())
                    if (awaitCloudSync) showToast("Loan deleted from cloud & device", "success")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val msg = handleFirestoreError(e, OperationType.DELETE, "${userPath(uid)}/loans/$id")
                    _syncStatus.value = SyncStatus.Error(msg, pendingSyncCount())
                    showToast("Loan deleted on device — $msg", "info")
                }
            } else if (awaitCloudSync) {
                showToast("Loan deleted from device", "info")
            }
        }

        if (awaitCloudSync) {
            saveLocalData()
            syncRemote()
        } else {
            scheduleBackgroundPersist()
            showToast("Loan deleted", "info")
            scope.launch { syncRemote() }
        }
    }

    suspend fun renewLoan(
        oldLoanId: String,
        newLedger: String,
        newAmount: Double,
        newDate: String,
        newRenewalDate: String,
        applyCharge: Boolean,
        notes: String,
        awaitCloudSync: Boolean = true
    ): Loan = withContext(Dispatchers.IO) {
        val oldLoan = _loans.value.find { it.id == oldLoanId }
            ?: throw IllegalArgumentException("Old loan not found")
        val user = authOrNull()?.currentUser
        val uid = user?.uid ?: "local"
        val now = Instant.now().toString()
        val todayStr = LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE)

        val newId = "L-${UUID.randomUUID().toString().take(8)}"
        val fee = if (applyCharge) BusinessLogic.calculateAppraisalFee(newAmount, _settings.value) else 0.0
        val alloc = BusinessLogic.allocateFee(fee, _settings.value)

        val newLoan = Loan(
            id = newId,
            userId = uid,
            cid = oldLoan.cid,
            ledger = newLedger.trim(),
            loanAccountNumber = oldLoan.loanAccountNumber,
            loanType = BusinessLogic.normalizeLoanType(oldLoan.loanType),
            bankCustomerId = oldLoan.bankCustomerId,
            altMobile = oldLoan.altMobile,
            nominee = oldLoan.nominee,
            nomineeRelation = oldLoan.nomineeRelation,
            nomineeAge = oldLoan.nomineeAge,
            amount = newAmount,
            charge = fee,
            received = fee,
            date = newDate.ifBlank { todayStr },
            renewal = newRenewalDate,
            renewalStatus = "Active",
            renewedFrom = oldLoan.id,
            imageIds = emptyList(),
            previousImageIds = oldLoan.imageIds,
            notes = notes,
            alloc = alloc,
            renewalHistory = listOf(
                RenewalHistoryEntry(date = todayStr, action = "Renewal of ${oldLoan.ledger}", note = notes)
            ),
            createdAt = now,
            updatedAt = now
        )

        val updatedOldLoan = oldLoan.copy(
            userId = uid,
            renewalStatus = "Renewed",
            renewedTo = newId,
            renewalHistory = oldLoan.renewalHistory + RenewalHistoryEntry(
                date = todayStr,
                previousDate = oldLoan.renewal,
                action = "Renewed as ${newLedger.trim()}",
                note = notes
            ),
            updatedAt = now
        )

        val current = _loans.value.toMutableList()
        val oldIdx = current.indexOfFirst { it.id == oldLoanId }
        if (oldIdx >= 0) current[oldIdx] = updatedOldLoan
        current.add(0, newLoan)
        _loans.value = current
        markPendingUpsert("loans", oldLoanId)
        markPendingUpsert("loans", newId)

        val syncRemote: suspend () -> Unit = {
            if (user != null) {
                try {
                    val batch = firestore.batch()
                    val uDoc = userDoc(uid)
                    val oldRef = uDoc.collection("loans").document(oldLoanId)
                    val newRef = uDoc.collection("loans").document(newId)
                    batch.set(oldRef, updatedOldLoan, SetOptions.merge())
                    batch.set(newRef, newLoan, SetOptions.merge())
                    batch.commit().await()
                    clearPendingUpsert("loans", oldLoanId)
                    clearPendingUpsert("loans", newId)
                    _syncStatus.value = SyncStatus.Synced(Instant.now().toString(), pendingSyncCount())
                    if (awaitCloudSync) showToast("Loan renewed & synced to cloud", "success")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val msg = handleFirestoreError(e, OperationType.WRITE, "${userPath(uid)}/loans/$newId")
                    _syncStatus.value = SyncStatus.Error(msg, pendingSyncCount())
                    showToast("Loan renewed on device — $msg", "info")
                }
            } else if (awaitCloudSync) {
                showToast("Loan renewed locally on device", "info")
            }
        }

        if (awaitCloudSync) {
            saveLocalData()
            syncRemote()
        } else {
            scheduleBackgroundPersist()
            showToast("Loan renewed", "success")
            scope.launch { syncRemote() }
        }

        newLoan
    }

    suspend fun closeLoan(loanId: String, note: String, awaitCloudSync: Boolean = true) = withContext(Dispatchers.IO) {
        val loan = _loans.value.find { it.id == loanId } ?: return@withContext
        val user = authOrNull()?.currentUser
        val uid = user?.uid ?: "local"
        val now = Instant.now().toString()
        val todayStr = LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE)

        val updated = loan.copy(
            userId = uid,
            renewalStatus = "Closed Loan",
            renewalHistory = loan.renewalHistory + RenewalHistoryEntry(
                date = todayStr,
                previousDate = loan.renewal,
                action = "Closed Loan",
                note = note
            ),
            updatedAt = now
        )

        val current = _loans.value.toMutableList()
        val idx = current.indexOfFirst { it.id == loanId }
        if (idx >= 0) current[idx] = updated
        _loans.value = current
        markPendingUpsert("loans", loanId)

        val syncRemote: suspend () -> Unit = {
            if (user != null) {
                val docRef = userDoc(uid).collection("loans").document(loanId)
                try {
                    docRef.set(updated, SetOptions.merge()).await()
                    clearPendingUpsert("loans", loanId)
                    _syncStatus.value = SyncStatus.Synced(Instant.now().toString(), pendingSyncCount())
                    if (awaitCloudSync) showToast("Loan closed & synced to cloud", "success")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val msg = handleFirestoreError(e, OperationType.UPDATE, docRef.path)
                    _syncStatus.value = SyncStatus.Error(msg, pendingSyncCount())
                    showToast("Loan closed on device — $msg", "info")
                }
            } else if (awaitCloudSync) {
                showToast("Loan closed locally on device", "info")
            }
        }

        if (awaitCloudSync) {
            saveLocalData()
            syncRemote()
        } else {
            scheduleBackgroundPersist()
            showToast("Loan closed", "success")
            scope.launch { syncRemote() }
        }
    }

    // --- Inspections ---
    suspend fun saveInspection(inspection: Inspection, awaitCloudSync: Boolean = true): Inspection = withContext(Dispatchers.IO) {
        val user = authOrNull()?.currentUser
        val uid = user?.uid ?: "local"
        val now = Instant.now().toString()
        val todayStr = LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE)

        val id = if (inspection.id.isNotBlank()) inspection.id else "IN-${UUID.randomUUID().toString().take(8)}"
        val cleanRate = (if (inspection.rate >= 0) inspection.rate else _settings.value.packetRate)
            .takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        val cleanPackets = inspection.packets.coerceAtLeast(1)
        val charge = cleanPackets * cleanRate

        val item = inspection.copy(
            id = id,
            userId = uid,
            date = InputValidator.sanitizeText(inspection.date, 20).ifBlank { todayStr },
            branch = InputValidator.sanitizeText(inspection.branch, 100),
            packets = cleanPackets,
            rate = cleanRate,
            charge = charge,
            received = inspection.received.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
            createdAt = inspection.createdAt.ifBlank { now },
            updatedAt = now
        )

        val current = _inspections.value.toMutableList()
        val idx = current.indexOfFirst { it.id == id }
        if (idx >= 0) current[idx] = item else current.add(0, item)
        _inspections.value = current
        markPendingUpsert("inspections", id)

        val syncRemote: suspend () -> Unit = {
            if (user != null) {
                val docRef = userDoc(uid).collection("inspections").document(id)
                try {
                    docRef.set(item, SetOptions.merge()).await()
                    clearPendingUpsert("inspections", id)
                    _syncStatus.value = SyncStatus.Synced(Instant.now().toString(), pendingSyncCount())
                    if (awaitCloudSync) showToast("Inspection saved & synced to cloud", "success")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val msg = handleFirestoreError(e, OperationType.WRITE, docRef.path)
                    _syncStatus.value = SyncStatus.Error(msg, pendingSyncCount())
                    showToast("Inspection saved on device — $msg", "info")
                }
            } else if (awaitCloudSync) {
                showToast("Inspection saved to device", "info")
            }
        }

        if (awaitCloudSync) {
            saveLocalData()
            syncRemote()
        } else {
            scheduleBackgroundPersist()
            showToast("Inspection saved", "success")
            scope.launch { syncRemote() }
        }

        item
    }

    suspend fun deleteInspection(id: String, awaitCloudSync: Boolean = true) = withContext(Dispatchers.IO) {
        val user = authOrNull()?.currentUser
        val uid = user?.uid ?: "local"

        _inspections.value = _inspections.value.filter { it.id != id }
        markPendingDelete("inspections", id)

        val syncRemote: suspend () -> Unit = {
            if (user != null) {
                val docRef = userDoc(uid).collection("inspections").document(id)
                try {
                    docRef.delete().await()
                    clearPendingDelete("inspections", id)
                    _syncStatus.value = SyncStatus.Synced(Instant.now().toString(), pendingSyncCount())
                    if (awaitCloudSync) showToast("Inspection deleted from cloud & device", "success")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val msg = handleFirestoreError(e, OperationType.DELETE, docRef.path)
                    _syncStatus.value = SyncStatus.Error(msg, pendingSyncCount())
                    showToast("Deleted on device — $msg", "info")
                }
            } else if (awaitCloudSync) {
                showToast("Inspection deleted from device", "info")
            }
        }

        if (awaitCloudSync) {
            saveLocalData()
            syncRemote()
        } else {
            scheduleBackgroundPersist()
            showToast("Inspection deleted", "info")
            scope.launch { syncRemote() }
        }
    }

    // --- External Bank Appraiser Inspections (Non-Financial Tracker) ---
    suspend fun saveExternalInspection(ext: ExternalInspection, awaitCloudSync: Boolean = true): ExternalInspection = withContext(Dispatchers.IO) {
        val user = authOrNull()?.currentUser
        val uid = user?.uid ?: "local"
        val now = Instant.now().toString()

        val id = if (ext.id.isNotBlank()) ext.id else "EXT-${UUID.randomUUID().toString().take(8)}"
        val cleanDates = ext.dates
            .map { InputValidator.sanitizeText(it, 20).take(10) }
            .filter { BusinessLogic.parseDateOrNull(it) != null }
            .distinct()
            .sorted()

        val item = ext.copy(
            id = id,
            userId = uid,
            appraiserName = InputValidator.sanitizeText(ext.appraiserName, 160),
            managerName = InputValidator.sanitizeText(ext.managerName, 160),
            packets = ext.packets.coerceAtLeast(0),
            dates = cleanDates,
            notes = InputValidator.sanitizeText(ext.notes, 2000, allowNewlines = true),
            createdAt = ext.createdAt.ifBlank { now },
            updatedAt = now
        )

        val current = _externalInspections.value.toMutableList()
        val idx = current.indexOfFirst { it.id == id }
        if (idx >= 0) current[idx] = item else current.add(0, item)
        _externalInspections.value = current
        markPendingUpsert("externalInspections", id)

        val syncRemote: suspend () -> Unit = {
            if (user != null) {
                val docRef = userDoc(uid).collection("externalInspections").document(id)
                try {
                    docRef.set(item, SetOptions.merge()).await()
                    clearPendingUpsert("externalInspections", id)
                    _syncStatus.value = SyncStatus.Synced(Instant.now().toString(), pendingSyncCount())
                    if (awaitCloudSync) showToast("External bank inspection saved & synced", "success")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val msg = handleFirestoreError(e, OperationType.WRITE, docRef.path)
                    _syncStatus.value = SyncStatus.Error(msg, pendingSyncCount())
                    showToast("Saved on device — $msg", "info")
                }
            } else if (awaitCloudSync) {
                showToast("External bank inspection saved to device", "info")
            }
        }

        if (awaitCloudSync) {
            saveLocalData()
            syncRemote()
        } else {
            scheduleBackgroundPersist()
            showToast("External bank inspection saved", "success")
            scope.launch { syncRemote() }
        }

        item
    }

    suspend fun deleteExternalInspection(id: String, awaitCloudSync: Boolean = true) = withContext(Dispatchers.IO) {
        val user = authOrNull()?.currentUser
        val uid = user?.uid ?: "local"

        _externalInspections.value = _externalInspections.value.filter { it.id != id }
        markPendingDelete("externalInspections", id)

        val syncRemote: suspend () -> Unit = {
            if (user != null) {
                val docRef = userDoc(uid).collection("externalInspections").document(id)
                try {
                    docRef.delete().await()
                    clearPendingDelete("externalInspections", id)
                    _syncStatus.value = SyncStatus.Synced(Instant.now().toString(), pendingSyncCount())
                    if (awaitCloudSync) showToast("External inspection deleted from cloud & device", "success")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val msg = handleFirestoreError(e, OperationType.DELETE, docRef.path)
                    _syncStatus.value = SyncStatus.Error(msg, pendingSyncCount())
                    showToast("Deleted on device — $msg", "info")
                }
            } else if (awaitCloudSync) {
                showToast("External inspection deleted from device", "info")
            }
        }

        if (awaitCloudSync) {
            saveLocalData()
            syncRemote()
        } else {
            scheduleBackgroundPersist()
            showToast("External inspection deleted", "info")
            scope.launch { syncRemote() }
        }
    }

    // --- Payments / Settlements ---
    suspend fun recordPayment(payment: Payment, awaitCloudSync: Boolean = true): Payment = withContext(Dispatchers.IO) {
        val user = authOrNull()?.currentUser
        val uid = user?.uid ?: "local"
        val now = Instant.now().toString()
        val todayStr = LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE)
        val cleanDate = payment.date.ifBlank { todayStr }
        val cleanNote = payment.note.trim()

        val id = if (payment.id.isNotBlank()) payment.id else "PAY-${UUID.randomUUID().toString().take(8)}"
        val existing = if (payment.id.isNotBlank()) _payments.value.find { it.id == payment.id } else null

        val newHistory = if (existing != null) {
            existing.history + PaymentHistoryEntry(
                at = now,
                action = "Corrected",
                from = PaymentChangeSnapshot(amount = existing.amount, date = existing.date, note = existing.note),
                to = PaymentChangeSnapshot(amount = payment.amount, date = cleanDate, note = cleanNote)
            )
        } else {
            listOf(PaymentHistoryEntry(at = now, action = "Recorded", amount = payment.amount, date = cleanDate))
        }

        val item = payment.copy(
            id = id,
            userId = uid,
            acct = payment.acct,
            date = cleanDate,
            amount = payment.amount,
            note = cleanNote,
            status = "active",
            createdAt = existing?.createdAt?.ifBlank { now } ?: payment.createdAt.ifBlank { now },
            updatedAt = now,
            history = newHistory
        )

        val current = _payments.value.toMutableList()
        val idx = current.indexOfFirst { it.id == id }
        if (idx >= 0) current[idx] = item else current.add(0, item)
        _payments.value = current
        markPendingUpsert("payments", id)

        val syncRemote: suspend () -> Unit = {
            if (user != null) {
                val docRef = userDoc(uid).collection("payments").document(id)
                try {
                    docRef.set(item, SetOptions.merge()).await()
                    clearPendingUpsert("payments", id)
                    _syncStatus.value = SyncStatus.Synced(Instant.now().toString(), pendingSyncCount())
                    if (awaitCloudSync) showToast("Payment recorded & synced to cloud", "success")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val msg = handleFirestoreError(e, OperationType.WRITE, docRef.path)
                    _syncStatus.value = SyncStatus.Error(msg, pendingSyncCount())
                    showToast("Payment recorded on device — $msg", "info")
                }
            } else if (awaitCloudSync) {
                showToast("Payment recorded on device", "info")
            }
        }

        if (awaitCloudSync) {
            saveLocalData()
            syncRemote()
        } else {
            scheduleBackgroundPersist()
            showToast("Payment recorded", "success")
            scope.launch { syncRemote() }
        }

        item
    }

    suspend fun reversePayment(id: String, awaitCloudSync: Boolean = true) = withContext(Dispatchers.IO) {
        val item = _payments.value.find { it.id == id } ?: return@withContext
        val user = authOrNull()?.currentUser
        val uid = user?.uid ?: "local"
        val now = Instant.now().toString()

        val updated = item.copy(
            userId = uid,
            status = "reversed",
            updatedAt = now,
            history = item.history + PaymentHistoryEntry(at = now, action = "Reversed", amount = item.amount, date = item.date)
        )

        val current = _payments.value.toMutableList()
        val idx = current.indexOfFirst { it.id == id }
        if (idx >= 0) current[idx] = updated
        _payments.value = current
        markPendingUpsert("payments", id)

        val syncRemote: suspend () -> Unit = {
            if (user != null) {
                val docRef = userDoc(uid).collection("payments").document(id)
                try {
                    docRef.set(updated, SetOptions.merge()).await()
                    clearPendingUpsert("payments", id)
                    _syncStatus.value = SyncStatus.Synced(Instant.now().toString(), pendingSyncCount())
                    if (awaitCloudSync) showToast("Payment reversed & synced to cloud", "success")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val msg = handleFirestoreError(e, OperationType.UPDATE, docRef.path)
                    _syncStatus.value = SyncStatus.Error(msg, pendingSyncCount())
                    showToast("Payment reversed on device — $msg", "info")
                }
            } else if (awaitCloudSync) {
                showToast("Payment reversed on device", "info")
            }
        }

        if (awaitCloudSync) {
            saveLocalData()
            syncRemote()
        } else {
            scheduleBackgroundPersist()
            showToast("Payment reversed", "info")
            scope.launch { syncRemote() }
        }
    }

    // --- Receivables / Adjustments ---
    suspend fun saveReceivable(receivable: Receivable, awaitCloudSync: Boolean = true): Receivable = withContext(Dispatchers.IO) {
        val user = authOrNull()?.currentUser
        val uid = user?.uid ?: "local"
        val now = Instant.now().toString()

        val id = if (receivable.id.isNotBlank()) receivable.id else "REC-${UUID.randomUUID().toString().take(8)}"
        val item = receivable.copy(
            id = id,
            userId = uid,
            sourceDate = receivable.sourceDate,
            amount = receivable.amount,
            description = receivable.description.trim(),
            paid = receivable.paid,
            createdAt = receivable.createdAt.ifBlank { now },
            updatedAt = now
        )

        val current = _receivables.value.toMutableList()
        val idx = current.indexOfFirst { it.id == id }
        if (idx >= 0) current[idx] = item else current.add(0, item)
        _receivables.value = current
        markPendingUpsert("receivables", id)

        val syncRemote: suspend () -> Unit = {
            if (user != null) {
                val docRef = userDoc(uid).collection("receivables").document(id)
                try {
                    docRef.set(item, SetOptions.merge()).await()
                    clearPendingUpsert("receivables", id)
                    _syncStatus.value = SyncStatus.Synced(Instant.now().toString(), pendingSyncCount())
                    if (awaitCloudSync) showToast("Adjustment saved & synced to cloud", "success")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val msg = handleFirestoreError(e, OperationType.WRITE, docRef.path)
                    _syncStatus.value = SyncStatus.Error(msg, pendingSyncCount())
                    showToast("Adjustment saved on device — $msg", "info")
                }
            } else if (awaitCloudSync) {
                showToast("Adjustment saved on device", "info")
            }
        }

        if (awaitCloudSync) {
            saveLocalData()
            syncRemote()
        } else {
            scheduleBackgroundPersist()
            showToast("Adjustment saved", "success")
            scope.launch { syncRemote() }
        }

        item
    }

    suspend fun recordReceivableReceipt(recId: String, amount: Double, date: String, ref: String, awaitCloudSync: Boolean = true) = withContext(Dispatchers.IO) {
        val rec = _receivables.value.find { it.id == recId } ?: return@withContext
        val user = authOrNull()?.currentUser
        val uid = user?.uid ?: "local"
        val now = Instant.now().toString()

        val newReceipt = ReceivableReceipt(
            id = "RCP-${UUID.randomUUID().toString().take(6)}",
            amount = amount,
            date = date,
            reference = ref
        )
        val newPayments = rec.payments + newReceipt
        val newPaid = newPayments.sumOf { it.amount }

        val updated = rec.copy(
            userId = uid,
            paid = newPaid,
            payments = newPayments,
            updatedAt = now
        )

        val current = _receivables.value.toMutableList()
        val idx = current.indexOfFirst { it.id == recId }
        if (idx >= 0) current[idx] = updated
        _receivables.value = current
        markPendingUpsert("receivables", recId)

        val syncRemote: suspend () -> Unit = {
            if (user != null) {
                val docRef = userDoc(uid).collection("receivables").document(recId)
                try {
                    docRef.set(updated, SetOptions.merge()).await()
                    clearPendingUpsert("receivables", recId)
                    _syncStatus.value = SyncStatus.Synced(Instant.now().toString(), pendingSyncCount())
                    if (awaitCloudSync) showToast("Adjustment receipt synced to cloud", "success")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val msg = handleFirestoreError(e, OperationType.UPDATE, docRef.path)
                    _syncStatus.value = SyncStatus.Error(msg, pendingSyncCount())
                    showToast("Saved on device — $msg", "info")
                }
            } else if (awaitCloudSync) {
                showToast("Adjustment receipt saved on device", "info")
            }
        }

        if (awaitCloudSync) {
            saveLocalData()
            syncRemote()
        } else {
            scheduleBackgroundPersist()
            showToast("Adjustment receipt recorded", "success")
            scope.launch { syncRemote() }
        }
    }

    // --- Holidays ---
    suspend fun saveHoliday(date: String, name: String, awaitCloudSync: Boolean = true): Holiday = withContext(Dispatchers.IO) {
        val user = authOrNull()?.currentUser
        val uid = user?.uid ?: "local"
        val now = Instant.now().toString()

        val id = "HOL-${UUID.randomUUID().toString().take(8)}"
        val item = Holiday(
            id = id,
            userId = uid,
            date = date,
            name = name.trim().ifBlank { "Holiday" },
            createdAt = now,
            updatedAt = now
        )

        val current = _holidays.value.toMutableList()
        current.add(item)
        _holidays.value = current
        markPendingUpsert("holidays", id)

        val syncRemote: suspend () -> Unit = {
            if (user != null) {
                val docRef = userDoc(uid).collection("holidays").document(id)
                try {
                    docRef.set(item, SetOptions.merge()).await()
                    clearPendingUpsert("holidays", id)
                    _syncStatus.value = SyncStatus.Synced(Instant.now().toString(), pendingSyncCount())
                    if (awaitCloudSync) showToast("Holiday saved & synced to cloud", "success")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val msg = handleFirestoreError(e, OperationType.WRITE, docRef.path)
                    _syncStatus.value = SyncStatus.Error(msg, pendingSyncCount())
                    showToast("Holiday saved on device — $msg", "info")
                }
            } else if (awaitCloudSync) {
                showToast("Holiday saved to device", "info")
            }
        }

        if (awaitCloudSync) {
            saveLocalData()
            syncRemote()
        } else {
            scheduleBackgroundPersist()
            showToast("Holiday saved", "success")
            scope.launch { syncRemote() }
        }

        item
    }

    suspend fun deleteHoliday(id: String, awaitCloudSync: Boolean = true) = withContext(Dispatchers.IO) {
        val user = authOrNull()?.currentUser
        val uid = user?.uid ?: "local"

        _holidays.value = _holidays.value.filter { it.id != id }
        markPendingDelete("holidays", id)

        val syncRemote: suspend () -> Unit = {
            if (user != null) {
                val docRef = userDoc(uid).collection("holidays").document(id)
                try {
                    docRef.delete().await()
                    clearPendingDelete("holidays", id)
                    _syncStatus.value = SyncStatus.Synced(Instant.now().toString(), pendingSyncCount())
                    if (awaitCloudSync) showToast("Holiday deleted from cloud & device", "success")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val msg = handleFirestoreError(e, OperationType.DELETE, docRef.path)
                    _syncStatus.value = SyncStatus.Error(msg, pendingSyncCount())
                    showToast("Deleted on device — $msg", "info")
                }
            } else if (awaitCloudSync) {
                showToast("Holiday deleted from device", "info")
            }
        }

        if (awaitCloudSync) {
            saveLocalData()
            syncRemote()
        } else {
            scheduleBackgroundPersist()
            showToast("Holiday deleted", "info")
            scope.launch { syncRemote() }
        }
    }

    private fun normalizeSettings(s: Settings): Settings {
        val stripped = stripCloudTokens(s)
        return stripped.copy(
            agriPercent = if (stripped.agriPercent > 0.0) stripped.agriPercent else 85.0,
            nonAgriPercent = if (stripped.nonAgriPercent > 0.0) stripped.nonAgriPercent else 68.0,
            nonAgriAbove5lPercent = if (stripped.nonAgriAbove5lPercent > 0.0) stripped.nonAgriAbove5lPercent else 65.0
        )
    }

    private fun normalizeRoundingMode(mode: String?, fallback: String = _settings.value.rateRounding): String {
        val candidate = mode?.trim()?.lowercase()
        if (candidate in VALID_ROUNDING_MODES) return candidate!!
        val fb = fallback.trim().lowercase()
        if (fb in VALID_ROUNDING_MODES) return fb
        val saved = prefs.getString(KEY_RATE_ROUNDING, null)?.trim()?.lowercase()
        return if (saved in VALID_ROUNDING_MODES) saved!! else "nearest"
    }

    private fun parseEpochMillis(iso: String): Long? {
        val clean = iso.trim()
        if (clean.isBlank()) return null
        return try {
            Instant.parse(clean).toEpochMilli()
        } catch (_: Exception) {
            null
        }
    }

    internal fun hasCustomNonRateSettings(s: Settings): Boolean {
        val def = Settings()
        val norm = normalizeSettings(s)
        return norm.appraiser1Name != def.appraiser1Name ||
            norm.appraiser2Name != def.appraiser2Name ||
            norm.helperName != def.helperName ||
            kotlin.math.abs(norm.split1 - def.split1) > 0.001 ||
            kotlin.math.abs(norm.split2 - def.split2) > 0.001 ||
            kotlin.math.abs(norm.splitHelper - def.splitHelper) > 0.001 ||
            norm.bankMode != def.bankMode ||
            kotlin.math.abs(norm.bankShareValue - def.bankShareValue) > 0.001 ||
            norm.feeMode != def.feeMode ||
            kotlin.math.abs(norm.feeStandard - def.feeStandard) > 0.001 ||
            kotlin.math.abs(norm.feeHigh - def.feeHigh) > 0.001 ||
            kotlin.math.abs(norm.feeThreshold - def.feeThreshold) > 0.001 ||
            kotlin.math.abs(norm.feePercent - def.feePercent) > 0.001 ||
            kotlin.math.abs(norm.feeMin - def.feeMin) > 0.001 ||
            kotlin.math.abs(norm.feeMax - def.feeMax) > 0.001 ||
            kotlin.math.abs(norm.packetRate - def.packetRate) > 0.001 ||
            norm.reminderDays != def.reminderDays ||
            norm.rateWhatsapp != def.rateWhatsapp ||
            norm.rateProxy != def.rateProxy ||
            norm.rateRounding != def.rateRounding ||
            norm.branchName != def.branchName ||
            norm.branchCode != def.branchCode ||
            norm.reminder != def.reminder ||
            norm.cloudStorage.googleDriveEnabled ||
            norm.cloudStorage.oneDriveEnabled ||
            norm.cloudStorage.dropboxEnabled
    }

    internal data class SettingsSyncResolution(
        val merged: Settings,
        val shouldPush: Boolean,
        val clearPendingUpsert: Boolean,
        val syncState: SettingsSyncState = SettingsSyncState.SYNCED,
        val conflictNote: String = ""
    )

    internal fun resolveSyncedSettings(
        uid: String,
        localSettings: Settings,
        remoteSettings: Settings?,
        hasPendingSettingsUpsert: Boolean,
        adoptedFromLegacyShared: Boolean = false,
        nowIso: String = Instant.now().toString(),
        effectiveDate: String = BusinessLogic.getEffectiveRateDate()
    ): SettingsSyncResolution {
        val localNorm = normalizeSettings(localSettings)
        val remoteNorm = remoteSettings?.let { normalizeSettings(it).copy(userId = uid) }

        if (remoteNorm == null) {
            return SettingsSyncResolution(
                merged = localNorm.copy(
                    userId = uid,
                    updatedAt = localNorm.updatedAt.ifBlank { nowIso }
                ),
                shouldPush = true,
                clearPendingUpsert = false,
                syncState = SettingsSyncState.SYNCED
            )
        }

        val localUpdated = localNorm.updatedAt
        val remoteUpdated = remoteNorm.updatedAt
        val localMs = parseEpochMillis(localUpdated)
        val remoteMs = parseEpochMillis(remoteUpdated)
        val localStrictlyNewer = localUpdated.isNotBlank() && when {
            remoteUpdated.isBlank() -> true
            localMs != null && remoteMs != null -> localMs > remoteMs
            else -> localUpdated > remoteUpdated
        }
        val localNotOlder = localUpdated.isNotBlank() && when {
            remoteUpdated.isBlank() -> true
            localMs != null && remoteMs != null -> localMs >= remoteMs
            else -> localUpdated >= remoteUpdated
        }

        val shouldCarryAutoRate = effectiveDate.isNotBlank() &&
            localNorm.rate > 0.0 &&
            localNorm.rateSavedFor == effectiveDate &&
            remoteNorm.rateSavedFor != effectiveDate

        if (adoptedFromLegacyShared) {
            val useLocal = (hasPendingSettingsUpsert && (localNorm.userId == uid || hasCustomNonRateSettings(localNorm))) ||
                (if (localNorm.userId == uid) localNotOlder else localStrictlyNewer && hasCustomNonRateSettings(localNorm))
            val chosen = if (useLocal) localNorm else remoteNorm
            val preserveDrive = useLocal &&
                localNorm.userId == "local" &&
                !localNorm.cloudStorage.googleDriveEnabled &&
                remoteNorm.cloudStorage.googleDriveEnabled
            val resolvedCloud = if (preserveDrive) remoteNorm.cloudStorage else chosen.cloudStorage
            return SettingsSyncResolution(
                merged = normalizeSettings(chosen).copy(
                    cloudStorage = resolvedCloud,
                    userId = uid,
                    updatedAt = chosen.updatedAt.ifBlank { nowIso }
                ),
                shouldPush = true,
                clearPendingUpsert = false,
                syncState = if (useLocal) SettingsSyncState.SYNCED else SettingsSyncState.RESTORED_FROM_CLOUD
            )
        }

        val localUntouchedLocalDefaults = localNorm.userId == "local" && !hasCustomNonRateSettings(localNorm)
        if (localUntouchedLocalDefaults) {
            if (shouldCarryAutoRate) {
                return SettingsSyncResolution(
                    merged = remoteNorm.copy(
                        rate = localNorm.rate,
                        rateSavedFor = localNorm.rateSavedFor,
                        rateFetchedAt = localNorm.rateFetchedAt.ifBlank { remoteNorm.rateFetchedAt },
                        rateVia = localNorm.rateVia.ifBlank { remoteNorm.rateVia },
                        userId = uid,
                        updatedAt = nowIso
                    ),
                    shouldPush = true,
                    clearPendingUpsert = hasPendingSettingsUpsert,
                    syncState = SettingsSyncState.RESTORED_FROM_CLOUD
                )
            }
            return SettingsSyncResolution(
                merged = remoteNorm.copy(userId = uid),
                shouldPush = false,
                clearPendingUpsert = hasPendingSettingsUpsert,
                syncState = SettingsSyncState.RESTORED_FROM_CLOUD
            )
        }

        val localShouldOverride = if (hasPendingSettingsUpsert) {
            remoteUpdated.isBlank() || localUpdated.isBlank() || localNotOlder
        } else {
            localNorm.userId == uid && localStrictlyNewer
        }

        if (localShouldOverride) {
            val preserveDrive = localNorm.userId == "local" &&
                !localNorm.cloudStorage.googleDriveEnabled &&
                remoteNorm.cloudStorage.googleDriveEnabled
            val resolvedCloud = if (preserveDrive) remoteNorm.cloudStorage else localNorm.cloudStorage
            val conflictResolved = hasPendingSettingsUpsert && remoteUpdated.isNotBlank() && localNorm.userId == "local"
            return SettingsSyncResolution(
                merged = normalizeSettings(localNorm).copy(
                    cloudStorage = resolvedCloud,
                    userId = uid,
                    updatedAt = localUpdated.ifBlank { nowIso }
                ),
                shouldPush = true,
                clearPendingUpsert = false,
                syncState = if (conflictResolved) SettingsSyncState.CONFLICT_RESOLVED else SettingsSyncState.SYNCED,
                conflictNote = if (conflictResolved) {
                    "Newer local device preferences were kept and synchronized; financial & loan records were not altered."
                } else ""
            )
        }

        val cloudWonConflict = hasPendingSettingsUpsert && remoteUpdated.isNotBlank() && !localNotOlder
        if (shouldCarryAutoRate) {
            return SettingsSyncResolution(
                merged = remoteNorm.copy(
                    rate = localNorm.rate,
                    rateSavedFor = localNorm.rateSavedFor,
                    rateFetchedAt = localNorm.rateFetchedAt.ifBlank { remoteNorm.rateFetchedAt },
                    rateVia = localNorm.rateVia.ifBlank { remoteNorm.rateVia },
                    userId = uid,
                    updatedAt = nowIso
                ),
                shouldPush = true,
                clearPendingUpsert = hasPendingSettingsUpsert,
                syncState = if (cloudWonConflict) SettingsSyncState.CONFLICT_RESOLVED else SettingsSyncState.RESTORED_FROM_CLOUD,
                conflictNote = if (cloudWonConflict) {
                    "Newer cloud settings from your Google account were restored while keeping today's fetched gold rate; financial records unaffected."
                } else ""
            )
        }

        return SettingsSyncResolution(
            merged = remoteNorm.copy(userId = uid),
            shouldPush = false,
            clearPendingUpsert = hasPendingSettingsUpsert,
            syncState = when {
                cloudWonConflict -> SettingsSyncState.CONFLICT_RESOLVED
                localNorm.userId != uid || localUpdated != remoteUpdated -> SettingsSyncState.RESTORED_FROM_CLOUD
                else -> SettingsSyncState.SYNCED
            },
            conflictNote = if (cloudWonConflict) {
                "Newer settings on your Google account were restored over older offline edits; financial records unaffected."
            } else ""
        )
    }

    suspend fun syncSettingsOnly(showResultToast: Boolean = true): Boolean = withContext(Dispatchers.IO) {
        val user = authOrNull()?.currentUser
        if (user == null) {
            _settingsSyncInfo.value = SettingsSyncInfo(
                state = SettingsSyncState.LOCAL_ONLY,
                lastSettingsUpdatedAt = _settings.value.updatedAt,
                statusMessage = "Not signed in — settings saved on device only."
            )
            if (showResultToast) {
                showToast("Sign in with Google to sync settings", "info")
            }
            return@withContext false
        }
        val uid = user.uid
        val email = user.email.orEmpty()
        _settingsSyncInfo.value = _settingsSyncInfo.value.copy(
            state = SettingsSyncState.SYNCING,
            accountEmail = email,
            statusMessage = "Synchronizing settings with ${email.ifBlank { "Google account" }}..."
        )
        syncMutex.withLock {
            val docRef = userDoc(uid).collection("settings").document("main")
            try {
                val settingsSnap = fetchServerOrDefault(docRef)
                val remoteSettings = if (settingsSnap.exists()) {
                    settingsSnap.toObject(Settings::class.java)?.let(::normalizeSettings)
                } else null
                val pendingUpserts = getQueueSet(KEY_PENDING_UPSERTS)
                val resolution = resolveSyncedSettings(
                    uid = uid,
                    localSettings = normalizeSettings(_settings.value),
                    remoteSettings = remoteSettings,
                    hasPendingSettingsUpsert = "settings:main" in pendingUpserts
                )
                val merged = resolution.merged
                if (resolution.clearPendingUpsert) {
                    clearPendingUpsert("settings", "main")
                }
                _settings.value = merged
                prefs.edit().putString(KEY_RATE_ROUNDING, normalizeRoundingMode(merged.rateRounding)).apply()
                saveLocalData()

                if (resolution.shouldPush) {
                    docRef.set(toFirestoreSettingsMap(merged), SetOptions.merge()).await()
                    clearPendingUpsert("settings", "main")
                }
                val now = Instant.now().toString()
                val msg = when (resolution.syncState) {
                    SettingsSyncState.RESTORED_FROM_CLOUD -> "Settings restored from ${email.ifBlank { "Google account" }}."
                    SettingsSyncState.CONFLICT_RESOLVED -> "Settings conflict resolved & synced with ${email.ifBlank { "Google account" }}."
                    else -> "All settings synchronized with ${email.ifBlank { "Google account" }}."
                }
                _settingsSyncInfo.value = SettingsSyncInfo(
                    state = resolution.syncState,
                    accountEmail = email,
                    lastSyncedAt = now,
                    lastSettingsUpdatedAt = merged.updatedAt,
                    statusMessage = msg,
                    conflictNote = resolution.conflictNote
                )
                if (showResultToast) {
                    showToast(msg, "success")
                }
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val err = handleFirestoreError(e, OperationType.WRITE, docRef.path)
                _settingsSyncInfo.value = _settingsSyncInfo.value.copy(
                    state = SettingsSyncState.ERROR,
                    accountEmail = email,
                    statusMessage = err
                )
                if (showResultToast) {
                    showToast("Settings sync error — $err", "error")
                }
                false
            }
        }
    }

    suspend fun applyFetchedGoldRate(
        liveRate: GoldRateResult,
        effectiveDate: String,
        isAutoStartup: Boolean = false
    ) {
        if (!liveRate.ok) return
        val latest = _settings.value
        val activeRounding = normalizeRoundingMode(latest.rateRounding)
        val appliedRate = BusinessLogic.roundByMode(liveRate.rate, activeRounding)
        val updatedRateSettings = latest.copy(
            rate = appliedRate,
            rateRounding = activeRounding,
            rateSavedFor = effectiveDate,
            rateFetchedAt = liveRate.fetchedAt,
            rateVia = liveRate.sourceUrl,
            agriPercent = if (latest.agriPercent > 0.0) latest.agriPercent else liveRate.agriPercent,
            nonAgriPercent = if (latest.nonAgriPercent > 0.0) latest.nonAgriPercent else liveRate.nonAgriPercent,
            nonAgriAbove5lPercent = if (latest.nonAgriAbove5lPercent > 0.0) latest.nonAgriAbove5lPercent else liveRate.nonAgriAbove5lPercent
        )
        if (isAutoStartup && authOrNull()?.currentUser == null) {
            _settings.value = normalizeSettings(updatedRateSettings)
            saveLocalData()
            return
        }
        saveSettings(updatedRateSettings)
    }

    // --- Settings ---
    suspend fun saveSettings(newSettings: Settings, awaitCloudSync: Boolean = true) = withContext(Dispatchers.IO) {
        val user = authOrNull()?.currentUser
        val uid = user?.uid ?: "local"
        val email = user?.email.orEmpty()
        val now = Instant.now().toString()
        val resolvedRounding = normalizeRoundingMode(newSettings.rateRounding)
        val cleanProxy = newSettings.rateProxy.trim().let {
            if (it.isNotEmpty() && InputValidator.isAllowedGoldRateUrl(it)) it else ""
        }
        val cleanWhatsapp = InputValidator.sanitizeText(newSettings.rateWhatsapp, 200).let {
            if (it.isEmpty() || InputValidator.isValidWhatsappTarget(it, required = false)) it else InputValidator.sanitizeText(it, 24)
        }

        val updated = normalizeSettings(newSettings).copy(
            userId = uid,
            appraiser1Name = InputValidator.sanitizeText(newSettings.appraiser1Name, 80).ifBlank { "Appraiser 1" },
            appraiser2Name = InputValidator.sanitizeText(newSettings.appraiser2Name, 80).ifBlank { "Appraiser 2" },
            helperName = InputValidator.sanitizeText(newSettings.helperName, 80).ifBlank { "Helper" },
            branchName = InputValidator.sanitizeText(newSettings.branchName, 80),
            branchCode = InputValidator.sanitizeText(newSettings.branchCode, 24),
            rateWhatsapp = cleanWhatsapp,
            rateProxy = cleanProxy,
            rateRounding = resolvedRounding,
            updatedAt = now
        )
        _settings.value = updated
        markPendingUpsert("settings", "main")
        prefs.edit()
            .putString(KEY_RATE_ROUNDING, resolvedRounding)
            .apply()

        val syncRemote: suspend () -> Unit = {
            if (user != null) {
                val docRef = userDoc(uid).collection("settings").document("main")
                _settingsSyncInfo.value = _settingsSyncInfo.value.copy(
                    state = SettingsSyncState.SYNCING,
                    accountEmail = email,
                    lastSettingsUpdatedAt = updated.updatedAt,
                    statusMessage = "Syncing settings to ${email.ifBlank { "Google account" }}...",
                    conflictNote = ""
                )
                try {
                    docRef.set(toFirestoreSettingsMap(updated), SetOptions.merge()).await()
                    clearPendingUpsert("settings", "main")
                    val syncedAt = Instant.now().toString()
                    _syncStatus.value = SyncStatus.Synced(syncedAt, pendingSyncCount())
                    _settingsSyncInfo.value = SettingsSyncInfo(
                        state = SettingsSyncState.SYNCED,
                        accountEmail = email,
                        lastSyncedAt = syncedAt,
                        lastSettingsUpdatedAt = updated.updatedAt,
                        statusMessage = "All settings saved & synchronized with ${email.ifBlank { "Google account" }}."
                    )
                    if (awaitCloudSync) {
                        showToast("Settings saved & synced to cloud", "success")
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val msg = handleFirestoreError(e, OperationType.WRITE, docRef.path)
                    _syncStatus.value = SyncStatus.Error(msg, pendingSyncCount())
                    _settingsSyncInfo.value = SettingsSyncInfo(
                        state = SettingsSyncState.PENDING_UPLOAD,
                        accountEmail = email,
                        lastSyncedAt = _settingsSyncInfo.value.lastSyncedAt,
                        lastSettingsUpdatedAt = updated.updatedAt,
                        statusMessage = "Saved on device — queued to sync with ${email.ifBlank { "Google account" }}.",
                        conflictNote = msg
                    )
                    showToast("Settings saved on device — $msg", "info")
                }
            } else {
                _settingsSyncInfo.value = SettingsSyncInfo(
                    state = SettingsSyncState.LOCAL_ONLY,
                    lastSettingsUpdatedAt = updated.updatedAt,
                    statusMessage = "Saved on device only — sign in with Google to sync settings."
                )
                if (awaitCloudSync) {
                    showToast("Settings saved locally to device", "info")
                }
            }
        }

        if (awaitCloudSync) {
            saveLocalData()
            syncRemote()
        } else {
            scheduleBackgroundPersist()
            showToast("Settings saved", "success")
            scope.launch { syncRemote() }
        }
    }

    // --- JSON Backup Export / Import (Schema v5) ---
    fun exportBackupJson(): String {
        val imagesMap = _photos.value
            .filter { it.dataUrl.isNotBlank() }
            .associate { it.id to it.dataUrl }

        val backupMap = mapOf(
            "format" to "golddesk-backup",
            "schema" to 5,
            "exportedAt" to Instant.now().toString(),
            "app" to "GoldDesk Professional",
            "data" to mapOf(
                "customers" to _customers.value,
                "loans" to _loans.value,
                "inspections" to _inspections.value,
                "externalInspections" to _externalInspections.value,
                "payments" to _payments.value,
                "settlements" to emptyList<Map<String, Any>>(),
                "receivables" to _receivables.value,
                "holidays" to _holidays.value,
                "settings" to stripCloudTokens(_settings.value),
                "photos" to _photos.value
            ),
            "images" to imagesMap
        )
        return backupMapAdapter.toJson(backupMap)
    }

    suspend fun importBackupJson(jsonString: String): BackupValidationResult = withContext(Dispatchers.IO) {
        val validation = validateBackupJson(jsonString)
        if (!validation.ok) return@withContext validation

        try {
            val rootObj = JSONObject(jsonString)
            val dataObj = rootObj.optJSONObject("data") ?: return@withContext BackupValidationResult(
                ok = false,
                errors = listOf("Missing 'data' object in GoldDesk backup.")
            )
            val user = authOrNull()?.currentUser
            val uid = user?.uid ?: "local"
            val now = Instant.now().toString()

            val parsedSettings = dataObj.optJSONObject("settings")?.toString()?.let {
                settingsAdapter.fromJson(it)
            } ?: _settings.value

            val parsedCustomers = (dataObj.optJSONArray("customers")?.toString()?.let {
                customersAdapter.fromJson(it)
            } ?: emptyList()).map { it.copy(userId = uid) }

            val parsedLoans = (dataObj.optJSONArray("loans")?.toString()?.let {
                loansAdapter.fromJson(it)
            } ?: emptyList()).map { it.copy(userId = uid, loanType = BusinessLogic.normalizeLoanType(it.loanType)) }

            val parsedInspections = (dataObj.optJSONArray("inspections")?.toString()?.let {
                inspectionsAdapter.fromJson(it)
            } ?: emptyList()).map { it.copy(userId = uid) }

            val parsedExternalInspections = (dataObj.optJSONArray("externalInspections")?.toString()?.let {
                externalInspectionsAdapter.fromJson(it)
            } ?: emptyList()).map { it.copy(userId = uid) }

            val parsedPayments = (dataObj.optJSONArray("payments")?.toString()?.let {
                paymentsAdapter.fromJson(it)
            } ?: emptyList()).map { it.copy(userId = uid) }

            val parsedReceivables = (dataObj.optJSONArray("receivables")?.toString()?.let {
                receivablesAdapter.fromJson(it)
            } ?: emptyList()).map { it.copy(userId = uid) }

            val parsedHolidays = (dataObj.optJSONArray("holidays")?.toString()?.let {
                holidaysAdapter.fromJson(it)
            } ?: emptyList()).map { it.copy(userId = uid) }

            val parsedPhotos = (dataObj.optJSONArray("photos")?.toString()?.let {
                photosAdapter.fromJson(it)
            } ?: emptyList()).map { it.copy(userId = uid) }.toMutableList()

            val imagesObj = rootObj.optJSONObject("images")
            if (imagesObj != null) {
                val keys = imagesObj.keys()
                while (keys.hasNext()) {
                    val photoId = keys.next()
                    val dataUrl = imagesObj.optString(photoId)
                    if (dataUrl.isNotBlank() && parsedPhotos.none { it.id == photoId }) {
                        parsedPhotos.add(
                            LoanPhoto(
                                id = photoId,
                                userId = uid,
                                type = "imported",
                                dataUrl = dataUrl,
                                storageProvider = "local",
                                createdAt = now
                            )
                        )
                    }
                }
            }

            _settings.value = normalizeSettings(parsedSettings).copy(userId = uid, updatedAt = now)
            _customers.value = parsedCustomers
            _loans.value = parsedLoans
            _inspections.value = parsedInspections
            _externalInspections.value = parsedExternalInspections
            _payments.value = parsedPayments
            _receivables.value = parsedReceivables
            _holidays.value = parsedHolidays
            _photos.value = parsedPhotos

            markPendingUpsert("settings", "main")
            parsedCustomers.forEach { markPendingUpsert("customers", it.id) }
            parsedLoans.forEach { markPendingUpsert("loans", it.id) }
            parsedInspections.forEach { markPendingUpsert("inspections", it.id) }
            parsedExternalInspections.forEach { markPendingUpsert("externalInspections", it.id) }
            parsedPayments.forEach { markPendingUpsert("payments", it.id) }
            parsedReceivables.forEach { markPendingUpsert("receivables", it.id) }
            parsedHolidays.forEach { markPendingUpsert("holidays", it.id) }
            parsedPhotos.forEach { markPendingUpsert("photos", it.id) }
            saveLocalData()

            if (user != null) {
                syncNow(forceAdoptAllLocal = true, showResultToast = false)
                showToast("Backup imported and synced to cloud!", "success")
            } else {
                showToast("Backup imported locally on device", "info")
            }

            BackupValidationResult(
                ok = true,
                customerCount = parsedCustomers.size,
                loanCount = parsedLoans.size,
                inspectionCount = parsedInspections.size,
                externalInspectionCount = parsedExternalInspections.size,
                paymentCount = parsedPayments.size,
                receivableCount = parsedReceivables.size,
                holidayCount = parsedHolidays.size,
                photoCount = parsedPhotos.size
            )
        } catch (_: Exception) {
            BackupValidationResult(ok = false, errors = listOf("Failed to import backup file. Please verify it is a valid GoldDesk backup."))
        }
    }

    fun validateBackupJson(jsonString: String): BackupValidationResult {
        return try {
            val trimmed = jsonString.trim()
            if (trimmed.length > 25_000_000) {
                return BackupValidationResult(
                    ok = false,
                    errors = listOf("Backup file exceeds maximum supported size (25 MB).")
                )
            }
            if (!trimmed.startsWith("{")) {
                return BackupValidationResult(
                    ok = false,
                    errors = listOf("The file is not a GoldDesk backup (expected JSON object).")
                )
            }
            val rootObj = JSONObject(trimmed)
            if (rootObj.optString("format") != "golddesk-backup") {
                return BackupValidationResult(
                    ok = false,
                    errors = listOf("This is not a valid GoldDesk backup file.")
                )
            }
            val dataObj = rootObj.optJSONObject("data") ?: JSONObject()
            BackupValidationResult(
                ok = true,
                customerCount = dataObj.optJSONArray("customers")?.length() ?: 0,
                loanCount = dataObj.optJSONArray("loans")?.length() ?: 0,
                inspectionCount = dataObj.optJSONArray("inspections")?.length() ?: 0,
                externalInspectionCount = dataObj.optJSONArray("externalInspections")?.length() ?: 0,
                paymentCount = dataObj.optJSONArray("payments")?.length() ?: 0,
                receivableCount = dataObj.optJSONArray("receivables")?.length() ?: 0,
                holidayCount = dataObj.optJSONArray("holidays")?.length() ?: 0,
                photoCount = dataObj.optJSONArray("photos")?.length() ?: 0
            )
        } catch (_: Exception) {
            BackupValidationResult(ok = false, errors = listOf("Invalid JSON backup format."))
        }
    }
}
