package com.example.data

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.example.R
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.OAuthProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.security.MessageDigest

class AuthManager(private val context: Context) {

    private val auth: FirebaseAuth? by lazy {
        try {
            if (FirebaseApp.getApps(context).isEmpty()) {
                FirebaseApp.initializeApp(context)
            }
            FirebaseAuth.getInstance()
        } catch (e: Exception) {
            Log.e(TAG, "FirebaseAuth initialization failed (${e.javaClass.simpleName})")
            null
        }
    }

    private val credentialManager: CredentialManager by lazy { CredentialManager.create(context) }

    private val _currentUser = MutableStateFlow<FirebaseUser?>(null)
    val currentUser: StateFlow<FirebaseUser?> = _currentUser

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage

    private var activeBrowserAuthInFlight = false

    private fun updateCurrentUser(user: FirebaseUser?) {
        _currentUser.value = user
    }

    private val authStateListener = FirebaseAuth.AuthStateListener { fa ->
        updateCurrentUser(fa.currentUser)
    }

    companion object {
        private const val TAG = "GoldDeskAuth"
        private const val GMS_FAST_ABORT_MS = 1200L
        const val EXPECTED_PACKAGE_NAME = "com.aistudio.applet.vttwdj"
        const val EXPECTED_PROJECT_ID = "gen-lang-client-0831329296"

        internal fun isValidAndroidGoogleAppId(appId: String): Boolean {
            val trimmed = appId.trim()
            return trimmed.isNotEmpty() &&
                trimmed.contains(":android:") &&
                !trimmed.contains(":web:")
        }

        internal fun isValidOAuthWebClientId(clientId: String?): Boolean {
            val trimmed = clientId?.trim().orEmpty()
            return trimmed.contains("-") &&
                trimmed.endsWith("googleusercontent.com") &&
                !trimmed.contains(":web:") &&
                !trimmed.contains(":android:")
        }
    }

    init {
        val firebaseAuth = auth
        updateCurrentUser(firebaseAuth?.currentUser)
        firebaseAuth?.addAuthStateListener(authStateListener)
        checkPendingAuthResult()
    }

    fun checkPendingAuthResult() {
        val firebaseAuth = auth ?: return
        updateCurrentUser(firebaseAuth.currentUser)
        if (activeBrowserAuthInFlight) return
        val pendingTask = firebaseAuth.pendingAuthResult ?: return
        _isLoading.value = true
        pendingTask
            .addOnSuccessListener { result ->
                updateCurrentUser(result.user ?: firebaseAuth.currentUser)
                _errorMessage.value = null
                _isLoading.value = false
            }
            .addOnFailureListener { e ->
                Log.w(TAG, "Pending OAuth auth result failed (${e.javaClass.simpleName})")
                _errorMessage.value = formatAuthException("Browser Google Sign-In", e)
                _isLoading.value = false
            }
    }

    internal fun resolveWebClientId(): String? {
        return try {
            context.getString(R.string.default_web_client_id)
                .trim()
                .takeIf { it.isNotBlank() && isValidOAuthWebClientId(it) }
        } catch (_: Exception) {
            null
        }
    }

    internal fun readGoogleAppId(): String {
        return try {
            context.getString(R.string.google_app_id).ifBlank { "not_configured" }
        } catch (_: Exception) {
            "not_configured"
        }
    }

    internal fun isAndroidAppIdConfigured(): Boolean = isValidAndroidGoogleAppId(readGoogleAppId())

    private tailrec fun findActivity(ctx: Context?): Activity? = when (ctx) {
        is Activity -> ctx
        is ContextWrapper -> findActivity(ctx.baseContext)
        else -> null
    }

    @Suppress("DEPRECATION")
    private fun readSigningFingerprint(algorithm: String): String {
        return try {
            val pm = context.packageManager
            val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val info = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                val signingInfo = info.signingInfo ?: return "unknown"
                if (signingInfo.hasMultipleSigners()) signingInfo.apkContentsSigners else signingInfo.signingCertificateHistory
            } else {
                val info = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
                info.signatures
            }
            val certBytes = signatures?.firstOrNull()?.toByteArray() ?: return "unknown"
            val digest = MessageDigest.getInstance(algorithm).digest(certBytes)
            digest.joinToString(":") { "%02X".format(it) }
        } catch (_: Exception) {
            "unknown"
        }
    }

    internal fun readSigningSha1(): String = readSigningFingerprint("SHA-1")

    internal fun readSigningSha256(): String = readSigningFingerprint("SHA-256")

    private fun isPlayServicesAvailable(): Boolean {
        return try {
            GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS
        } catch (_: Exception) {
            false
        }
    }

    private fun isTechnicalCredentialCancellation(error: GetCredentialCancellationException, elapsedMs: Long): Boolean {
        if (elapsedMs < GMS_FAST_ABORT_MS) return true
        val msg = (error.message ?: "").lowercase()
        val technicalMarkers = listOf(
            "developer", "caller", "284", "16:", "10:", "reauth", "unavailable",
            "sync", "misconfigured", "sha", "signature", "internal", "network",
            "cannot find", "not found", "api", "play services"
        )
        return technicalMarkers.any { msg.contains(it) }
    }

    /**
     * Primary Google Sign-In flow: Jetpack Credential Manager (GetSignInWithGoogleOption),
     * supporting authorized Google accounts signed in on the device without browser OAuth Testing-mode blocks.
     * Falls back to browser OAuth only when Google Play Services / Credential Manager is unavailable.
     */
    suspend fun signInWithGoogle(): Boolean {
        return signInWithDeviceAccountPicker(fallbackToBrowserWhenUnavailable = true)
    }

    suspend fun switchGoogleAccount(): Boolean {
        signOut()
        return signInWithDeviceAccountPicker(fallbackToBrowserWhenUnavailable = true)
    }

    suspend fun signInWithGoogleViaBrowser(loginHint: String? = null): Boolean {
        val firebaseAuth = auth
        if (firebaseAuth == null) {
            _errorMessage.value = "Firebase Authentication is not initialized. Local device storage remains active."
            return false
        }
        val activity = findActivity(context)
        if (activity == null) {
            _errorMessage.value = "Unable to resolve Android Activity for browser Google Sign-In."
            return false
        }
        _isLoading.value = true
        _errorMessage.value = null
        return signInWithGoogleProvider(activity, firebaseAuth, loginHint)
    }

    /**
     * Interactive Credential Manager Google Sign-In (one option per GetCredentialRequest).
     */
    suspend fun signInWithDeviceAccountPicker(fallbackToBrowserWhenUnavailable: Boolean = false): Boolean {
        val firebaseAuth = auth
        if (firebaseAuth == null) {
            _errorMessage.value = "Firebase Authentication is not initialized. Local device storage remains active."
            return false
        }
        val activity = findActivity(context)
        if (activity == null) {
            _errorMessage.value = "Unable to resolve Android Activity for Google Sign-In."
            return false
        }
        val webClientId = resolveWebClientId()
        if (webClientId == null) {
            _errorMessage.value = "Valid OAuth Web Client ID is missing from google-services.json."
            return false
        }
        if (!isPlayServicesAvailable()) {
            return if (fallbackToBrowserWhenUnavailable) {
                signInWithGoogleViaBrowser()
            } else {
                _errorMessage.value = "Google Play Services is unavailable on this device. Please use Browser Google Sign-In."
                false
            }
        }

        _isLoading.value = true
        _errorMessage.value = null

        val startPrimaryMs = System.currentTimeMillis()
        try {
            val signInWithGoogleOption = GetSignInWithGoogleOption.Builder(webClientId).build()
            val primaryRequest = GetCredentialRequest.Builder()
                .addCredentialOption(signInWithGoogleOption)
                .build()

            val result = credentialManager.getCredential(activity, primaryRequest)
            return completeCredentialManagerResult(firebaseAuth, result.credential)
        } catch (e: CancellationException) {
            throw e
        } catch (e: GetCredentialCancellationException) {
            val elapsed = System.currentTimeMillis() - startPrimaryMs
            Log.w(TAG, "GetSignInWithGoogleOption cancelled after ${elapsed}ms")
            if (!isTechnicalCredentialCancellation(e, elapsed)) {
                _errorMessage.value = "Google Sign-In was cancelled before selecting an account."
                _isLoading.value = false
                return false
            }
        } catch (_: NoCredentialException) {
            Log.w(TAG, "NoCredentialException on GetSignInWithGoogleOption")
        } catch (e: GetCredentialException) {
            Log.w(TAG, "GetCredentialException on GetSignInWithGoogleOption (${e.type})")
        } catch (e: Exception) {
            Log.w(TAG, "Unexpected exception on GetSignInWithGoogleOption (${e.javaClass.simpleName})")
        }

        // Secondary Credential Manager attempt in a separate GetCredentialRequest
        val startSecondaryMs = System.currentTimeMillis()
        try {
            val googleIdOption = GetGoogleIdOption.Builder()
                .setFilterByAuthorizedAccounts(false)
                .setServerClientId(webClientId)
                .setAutoSelectEnabled(false)
                .build()
            val secondaryRequest = GetCredentialRequest.Builder()
                .addCredentialOption(googleIdOption)
                .build()

            val result = credentialManager.getCredential(activity, secondaryRequest)
            return completeCredentialManagerResult(firebaseAuth, result.credential)
        } catch (e: CancellationException) {
            throw e
        } catch (_: NoCredentialException) {
            Log.w(TAG, "NoCredentialException on GetGoogleIdOption")
            if (fallbackToBrowserWhenUnavailable) {
                return signInWithGoogleViaBrowser()
            }
            _errorMessage.value =
                "No Google account is signed in on this device yet. Add a Google account in device Settings or use Browser Google Sign-In."
            _isLoading.value = false
            return false
        } catch (e: GetCredentialCancellationException) {
            val elapsed = System.currentTimeMillis() - startSecondaryMs
            Log.w(TAG, "GetGoogleIdOption cancelled after ${elapsed}ms")
            if (!isTechnicalCredentialCancellation(e, elapsed)) {
                _errorMessage.value = "Google Sign-In was cancelled before completion."
                _isLoading.value = false
                return false
            }
            if (fallbackToBrowserWhenUnavailable) {
                return signInWithGoogleViaBrowser()
            }
            _errorMessage.value =
                "Device Account Picker could not complete. Use Browser Google Sign-In instead."
            _isLoading.value = false
            return false
        } catch (e: Exception) {
            Log.w(TAG, "GetGoogleIdOption failed (${e.javaClass.simpleName})")
            if (fallbackToBrowserWhenUnavailable) {
                return signInWithGoogleViaBrowser()
            }
            _errorMessage.value = formatAuthException("Google Sign-In", e)
            _isLoading.value = false
            return false
        }
    }

    private suspend fun completeCredentialManagerResult(
        firebaseAuth: FirebaseAuth,
        credential: androidx.credentials.Credential
    ): Boolean {
        return try {
            if (credential is CustomCredential &&
                credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
            ) {
                val googleIdTokenCredential = GoogleIdTokenCredential.createFrom(credential.data)
                val firebaseCredential = GoogleAuthProvider.getCredential(googleIdTokenCredential.idToken, null)
                val authResult = firebaseAuth.signInWithCredential(firebaseCredential).await()
                updateCurrentUser(authResult.user ?: firebaseAuth.currentUser)
                _errorMessage.value = null
                _isLoading.value = false
                true
            } else {
                _errorMessage.value = "Unexpected credential type returned (${credential.type})."
                _isLoading.value = false
                false
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Firebase signInWithCredential failed (${e.javaClass.simpleName})")
            _errorMessage.value = formatAuthException("Credential exchange", e)
            _isLoading.value = false
            false
        }
    }

    private suspend fun signInWithGoogleProvider(
        activity: Activity,
        firebaseAuth: FirebaseAuth,
        loginHint: String? = null
    ): Boolean {
        activeBrowserAuthInFlight = true
        return try {
            val builder = OAuthProvider.newBuilder("google.com")
                .setScopes(listOf("email", "profile"))
                .addCustomParameter("prompt", "select_account")
            val cleanHint = loginHint?.trim().orEmpty()
            if (cleanHint.contains("@")) {
                builder.addCustomParameter("login_hint", cleanHint)
            }
            val provider = builder.build()
            val authResult = firebaseAuth.startActivityForSignInWithProvider(activity, provider).await()
            updateCurrentUser(authResult.user ?: firebaseAuth.currentUser)
            _errorMessage.value = null
            _isLoading.value = false
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Firebase startActivityForSignInWithProvider failed (${e.javaClass.simpleName})")
            _errorMessage.value = formatAuthException("Browser Google Sign-In", e)
            _isLoading.value = false
            false
        } finally {
            activeBrowserAuthInFlight = false
        }
    }

    private fun formatAuthException(stage: String, e: Exception): String {
        val rawMsg = e.localizedMessage ?: e.message ?: "Unknown authentication error"
        val lower = rawMsg.lowercase()
        return when {
            e is FirebaseAuthUserCollisionException ->
                "$stage failed: This email is already linked to another sign-in method."
            lower.contains("access_denied") || lower.contains("testing") || lower.contains("403") ->
                "$stage returned 'Access Denied' because Google Cloud OAuth Consent Screen for project $EXPECTED_PROJECT_ID " +
                    "is in 'Testing' mode. Tap 'Try Device Account Picker' with an authorized Google account, " +
                    "or add your authorized Google accounts under Test users in Google Cloud Console."
            lower.contains("invalid_app_id") || lower.contains("invalid app id") -> {
                if (!isAndroidAppIdConfigured()) {
                    "$stage failed (INVALID_APP_ID): Android App ID is not configured in Firebase project $EXPECTED_PROJECT_ID."
                } else {
                    "$stage failed (INVALID_APP_ID). Verify Android app registration, SHA fingerprints, and Google provider in Firebase Console."
                }
            }
            lower.contains("web_context_canceled") || lower.contains("canceled") || lower.contains("cancelled") ->
                "Google Sign-In was cancelled before completion. Local storage remains active."
            lower.contains("unauthorized") || lower.contains("invalid_client") || lower.contains("redirect_uri") || lower.contains("sha") || lower.contains("10:") ->
                "$stage configuration mismatch. Ensure app signing SHA fingerprints and Google OAuth are configured in Firebase Console."
            e is FirebaseAuthException ->
                "$stage could not be completed (${e.errorCode}). Please try again."
            else ->
                "$stage could not be completed. Check your connection and try again."
        }
    }

    suspend fun signOut() {
        withContext(NonCancellable) {
            try {
                credentialManager.clearCredentialState(ClearCredentialStateRequest())
            } catch (e: Exception) {
                Log.w(TAG, "Failed to clear credential state (${e.javaClass.simpleName})")
            } finally {
                auth?.signOut()
                updateCurrentUser(null)
            }
        }
    }

    fun clearError() {
        _errorMessage.value = null
    }
}
