package com.example.base

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.MemoryCacheSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
abstract class FirestoreEmulatorTestBase {

    protected lateinit var firestore: FirebaseFirestore
    protected lateinit var auth: FirebaseAuth
    protected lateinit var databaseId: String

    private val emulatorHttp = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()

    @Before
    open fun setUpFirebase() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val resId = context.resources.getIdentifier("firestore_database_id", "string", context.packageName)
        databaseId = if (resId != 0) context.getString(resId) else "ai-studio-golddeskgoldappr-5bb19d5b-2478-40d2-a90e-149654a15910"

        val app = if (FirebaseApp.getApps(context).isEmpty()) {
            val newApp = FirebaseApp.initializeApp(
                context,
                FirebaseOptions.Builder()
                    .setApplicationId("com.aistudio.applet.vttwdj")
                    .setProjectId(PROJECT_ID)
                    .setApiKey("fake-api-key-for-emulator")
                    .build()
            )
            val newFirestore = FirebaseFirestore.getInstance(newApp, databaseId)
            newFirestore.useEmulator(EMULATOR_HOST, FIRESTORE_PORT)
            newFirestore.firestoreSettings = FirebaseFirestoreSettings.Builder()
                .setLocalCacheSettings(MemoryCacheSettings.newBuilder().build())
                .build()

            val newAuth = FirebaseAuth.getInstance(newApp)
            newAuth.useEmulator(EMULATOR_HOST, AUTH_PORT)
            newApp
        } else {
            FirebaseApp.getInstance()
        }

        firestore = FirebaseFirestore.getInstance(app, databaseId)
        auth = FirebaseAuth.getInstance(app)
    }

    @After
    open fun tearDownFirebase() {
        auth.signOut()
    }

    protected suspend fun clearFirestoreEmulator() = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url("http://$EMULATOR_HOST:$FIRESTORE_PORT/emulator/v1/projects/$PROJECT_ID/databases/$databaseId/documents")
            .addHeader("Authorization", "Bearer owner")
            .delete()
            .build()
        emulatorHttp.newCall(req).execute().use { resp ->
            check(resp.isSuccessful) { "Failed to clear Firestore emulator: ${resp.code} ${resp.body?.string()}" }
        }
    }

    protected suspend fun seedApprovedEmails(emails: List<String>) = seedAccessDoc("config", emails)

    protected suspend fun seedApprovedEmailsAtUsersAccess(emails: List<String>) = seedAccessDoc("users", emails)

    private suspend fun seedAccessDoc(collection: String, emails: List<String>) = withContext(Dispatchers.IO) {
        val values = JSONArray().apply {
            emails.forEach { email ->
                put(JSONObject().put("stringValue", email.trim().lowercase()))
            }
        }
        val bodyJson = JSONObject().put(
            "fields",
            JSONObject().put(
                "approvedEmails",
                JSONObject().put("arrayValue", JSONObject().put("values", values))
            )
        )
        val url = "http://$EMULATOR_HOST:$FIRESTORE_PORT/v1/projects/$PROJECT_ID/databases/$databaseId/documents/$collection/access"
        val req = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer owner")
            .patch(bodyJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        emulatorHttp.newCall(req).execute().use { resp ->
            check(resp.isSuccessful) { "Failed to seed /$collection/access: ${resp.code} ${resp.body?.string()}" }
        }
    }

    protected suspend fun seedLegacyCustomerAsAdmin(uid: String, customerId: String, name: String) = withContext(Dispatchers.IO) {
        val fields = JSONObject()
            .put("id", JSONObject().put("stringValue", customerId))
            .put("userId", JSONObject().put("stringValue", uid))
            .put("name", JSONObject().put("stringValue", name))
            .put("mobile", JSONObject().put("stringValue", "9876543210"))
            .put("address", JSONObject().put("stringValue", "Cuddalore"))
            .put("updatedAt", JSONObject().put("stringValue", "2026-04-01T10:00:00Z"))
        val bodyJson = JSONObject().put("fields", fields)
        val url = "http://$EMULATOR_HOST:$FIRESTORE_PORT/v1/projects/$PROJECT_ID/databases/$databaseId/documents/users/$uid/customers/$customerId"
        val req = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer owner")
            .patch(bodyJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        emulatorHttp.newCall(req).execute().use { resp ->
            check(resp.isSuccessful) { "Failed to seed legacy customer: ${resp.code} ${resp.body?.string()}" }
        }
    }

    protected suspend fun seedSharedWorkspaceCustomerAsAdmin(ownerUid: String, customerId: String, name: String) = withContext(Dispatchers.IO) {
        val fields = JSONObject()
            .put("id", JSONObject().put("stringValue", customerId))
            .put("userId", JSONObject().put("stringValue", ownerUid))
            .put("name", JSONObject().put("stringValue", name))
            .put("mobile", JSONObject().put("stringValue", "9876543210"))
            .put("address", JSONObject().put("stringValue", "Cuddalore"))
            .put("updatedAt", JSONObject().put("stringValue", "2026-04-01T10:00:00Z"))
        val bodyJson = JSONObject().put("fields", fields)
        val url = "http://$EMULATOR_HOST:$FIRESTORE_PORT/v1/projects/$PROJECT_ID/databases/$databaseId/documents/workspaces/shared/customers/$customerId"
        val req = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer owner")
            .patch(bodyJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        emulatorHttp.newCall(req).execute().use { resp ->
            check(resp.isSuccessful) { "Failed to seed shared workspace customer: ${resp.code} ${resp.body?.string()}" }
        }
    }

    protected suspend fun signInTestUser(email: String, emailVerified: Boolean = true): String = withContext(Dispatchers.IO) {
        withTimeout(AUTH_TIMEOUT_MS) {
            val result = try {
                auth.signInWithEmailAndPassword(email, DEFAULT_PASSWORD).await()
            } catch (unused: FirebaseAuthInvalidUserException) {
                auth.createUserWithEmailAndPassword(email, DEFAULT_PASSWORD).await()
            }
            val user = checkNotNull(result.user) { "User auth failed" }
            if (emailVerified) {
                val payload = JSONObject()
                    .put("localId", user.uid)
                    .put("emailVerified", true)
                val req = Request.Builder()
                    .url("http://$EMULATOR_HOST:$AUTH_PORT/identitytoolkit.googleapis.com/v1/projects/$PROJECT_ID/accounts:update")
                    .addHeader("Authorization", "Bearer owner")
                    .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()
                emulatorHttp.newCall(req).execute().use { resp ->
                    check(resp.isSuccessful) { "Failed to mark test user verified: ${resp.code} ${resp.body?.string()}" }
                }
                user.getIdToken(true).await()
            }
            user.uid
        }
    }

    protected fun Throwable.unwrapFirestoreException(): FirebaseFirestoreException? {
        var current: Throwable? = this
        while (current != null) {
            if (current is FirebaseFirestoreException) return current
            current = current.cause
        }
        return null
    }

    private companion object {
        const val EMULATOR_HOST = "127.0.0.1"
        const val FIRESTORE_PORT = 8085
        const val AUTH_PORT = 9099
        const val PROJECT_ID = "demo-no-project"
        const val DEFAULT_PASSWORD = "password123"
        const val AUTH_TIMEOUT_MS = 8000L
    }
}
