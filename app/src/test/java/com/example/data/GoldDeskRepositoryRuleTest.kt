package com.example.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.base.FirestoreEmulatorTestBase
import com.example.model.CloudStorageSettings
import com.example.model.Customer
import com.example.model.Inspection
import com.example.model.Loan
import com.example.model.LoanPhoto
import com.example.model.Payment
import com.example.model.Receivable
import com.example.model.Settings
import com.example.model.SyncStatus
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.shadows.ShadowLog
import java.util.UUID

class GoldDeskRepositoryRuleTest : FirestoreEmulatorTestBase() {

    private val approved1 = "approved1@gmail.com"
    private val approved2 = "approved2@gmail.com"
    private val approved3 = "approved3@gmail.com"
    private val approved4 = "approved4@gmail.com"
    private val approved5 = "approved5@gmail.com"
    private val approved6 = "approved6@gmail.com"
    private val unapproved = "unapproved_${UUID.randomUUID().toString().take(6)}@gmail.com"

    @Before
    fun resetEmulatorAndSeedAllowlist() = runBlocking {
        ShadowLog.stream = System.out
        clearFirestoreEmulator()
        seedApprovedEmails(listOf(approved1, approved2, approved3, approved4, approved5, approved6))
    }

    private fun freshContext(): Context = ApplicationProvider.getApplicationContext()

    private fun clearPrefs(context: Context) {
        context.getSharedPreferences("golddesk_local_store_v1", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    @Test
    fun syncNow_approvedUser_pushesAllCollectionsToIsolatedUserWorkspace_stripsTokens_andStripsPhotoBytes() = runBlocking {
        val ctx = freshContext()
        clearPrefs(ctx)
        auth.signOut()

        // Create local offline records + volatile session tokens while unauthenticated
        val repo = GoldDeskRepository(ctx, firestore, auth)
        repo.setVolatileCloudTokens("ya29.secret_drive", "od.secret", "dbx.secret")
        val localCust = repo.saveCustomer(
            Customer(
                name = "Kavin",
                mobile = "9876543210",
                altMobile = "9876500000",
                address = "Cuddalore",
                bankCustomerId = "CIF009182",
                nominee = "Revathi",
                nomineeRelation = "Wife",
                nomineeAge = "34"
            )
        )
        val localLoan = repo.saveLoan(
            Loan(
                cid = localCust.id,
                ledger = "GL/100/2026",
                loanType = "PA",
                bankCustomerId = "CIF009182",
                altMobile = "9876500000",
                nominee = "Revathi",
                nomineeRelation = "Wife",
                nomineeAge = "34",
                amount = 100000.0,
                charge = 500.0,
                isBankStaff = false
            )
        )
        val staffLoan = repo.saveLoan(
            Loan(cid = localCust.id, ledger = "GL/101/2026", loanType = "PF", amount = 200000.0, charge = 500.0, isBankStaff = true)
        )
        repo.saveInspection(Inspection(date = "2026-04-01", branch = "CUDDALORE", packets = 3, rate = 100.0))
        repo.recordPayment(Payment(acct = "a2", date = "2026-04-01", amount = 150.0, note = "Part"))
        repo.saveReceivable(Receivable(sourceDate = "2026-04-01", amount = 200.0, description = "Adj"))
        repo.saveHoliday("2026-04-14", "Tamil New Year")
        repo.saveSettings(
            Settings(
                branchName = "CHIDAMBARAM",
                cloudStorage = CloudStorageSettings(
                    googleDriveEnabled = true,
                    googleDriveAccessToken = "ya29.must_be_stripped",
                    oneDriveAccessToken = "od_must_be_stripped",
                    dropboxAccessToken = "dbx_must_be_stripped"
                )
            )
        )

        // Verify pure Drive Firestore serializer strips dataUrl while keeping local photo payload intact
        val rawPhoto = LoanPhoto(
            id = "img-drive-1",
            userId = "local",
            loanId = localLoan.id,
            customerId = localCust.id,
            ledger = "GL/100/2026",
            type = "gold",
            mimeType = "image/jpeg",
            dataUrl = "data:image/jpeg;base64,/9j/4AAQ",
            storageProvider = "gdrive",
            cloudUrl = "https://drive.google.com/file/d/driveFile123/view",
            filename = "gold.jpg",
            createdAt = "2026-04-01T10:00:00Z"
        )
        val strippedPhoto = repo.preparePhotoForFirestore(rawPhoto, "local")
        assertEquals("", strippedPhoto.dataUrl)
        assertEquals("gdrive", strippedPhoto.storageProvider)

        assertEquals("local", localCust.userId)
        assertEquals("local", localLoan.userId)
        assertFalse(localCust.id.startsWith("C-100"))

        val uid1 = signInTestUser(approved1)
        val syncedOk = withTimeout(TIMEOUT_MS) { repo.syncNow(forceAdoptAllLocal = true, showResultToast = false) }
        assertTrue(syncedOk)
        assertTrue(repo.syncStatus.value is SyncStatus.Synced)
        assertEquals(uid1, repo.customers.value.first().userId)

        // Push a Drive photo metadata doc and assert Firestore allows it ONLY with empty dataUrl
        val userDoc = firestore.collection("users").document(uid1)
        withTimeout(TIMEOUT_MS) {
            userDoc.collection("photos").document(rawPhoto.id).set(repo.preparePhotoForFirestore(rawPhoto, uid1)).await()
        }
        val cloudPhoto = withTimeout(TIMEOUT_MS) {
            userDoc.collection("photos").document(rawPhoto.id).get().await()
        }
        assertTrue(cloudPhoto.exists())
        assertEquals("", cloudPhoto.getString("dataUrl"))
        assertEquals("gdrive", cloudPhoto.getString("storageProvider"))

        var nonEmptyDataUrlDenied = false
        try {
            withTimeout(TIMEOUT_MS) {
                userDoc.collection("photos").document("img-bad-bytes")
                    .set(rawPhoto.copy(id = "img-bad-bytes", userId = uid1)).await()
            }
        } catch (e: FirebaseFirestoreException) {
            nonEmptyDataUrlDenied = e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED
        }
        assertTrue("Firestore rules must reject non-empty dataUrl in photos", nonEmptyDataUrlDenied)

        val cloudCust = withTimeout(TIMEOUT_MS) {
            userDoc.collection("customers").document(localCust.id).get().await()
        }
        assertTrue(cloudCust.exists())
        assertEquals("Kavin", cloudCust.getString("name"))
        assertEquals("CIF009182", cloudCust.getString("bankCustomerId"))
        assertEquals("9876500000", cloudCust.getString("altMobile"))
        assertEquals("Revathi", cloudCust.getString("nominee"))
        assertEquals("Wife", cloudCust.getString("nomineeRelation"))
        assertEquals("34", cloudCust.getString("nomineeAge"))

        // Shared workspace must remain untouched
        val sharedCust = withTimeout(TIMEOUT_MS) {
            firestore.collection("workspaces").document("shared")
                .collection("customers").document(localCust.id).get().await()
        }
        assertFalse("Must NOT push data into /workspaces/shared", sharedCust.exists())

        val cloudLocalLoan = withTimeout(TIMEOUT_MS) {
            userDoc.collection("loans").document(localLoan.id).get().await()
        }
        assertTrue(cloudLocalLoan.exists())
        assertEquals("CIF009182", cloudLocalLoan.getString("bankCustomerId"))
        assertEquals("PA", cloudLocalLoan.getString("loanType"))

        val cloudStaffLoan = withTimeout(TIMEOUT_MS) {
            userDoc.collection("loans").document(staffLoan.id).get().await()
        }
        assertTrue(cloudStaffLoan.exists())
        assertEquals(true, cloudStaffLoan.getBoolean("bankStaff"))
        assertEquals("PF", cloudStaffLoan.getString("loanType"))

        val cloudSettings = withTimeout(TIMEOUT_MS) {
            userDoc.collection("settings").document("main").get().await()
        }
        assertEquals("CHIDAMBARAM", cloudSettings.getString("branchName"))
        @Suppress("UNCHECKED_CAST")
        val cloudStorageMap = cloudSettings.get("cloudStorage") as? Map<String, Any?>
        assertEquals("", cloudStorageMap?.get("googleDriveAccessToken"))
        assertEquals("", cloudStorageMap?.get("oneDriveAccessToken"))
        assertEquals("", cloudStorageMap?.get("dropboxAccessToken"))
    }

    @Test
    fun separateApprovedAccounts_haveIsolatedData_andWipeLocalCacheOnAccountSwitch() = runBlocking {
        val ctx = freshContext()
        clearPrefs(ctx)
        val uid1 = signInTestUser(approved1)

        val repo1 = GoldDeskRepository(ctx, firestore, auth)
        val cust1 = withTimeout(TIMEOUT_MS) {
            repo1.saveCustomer(Customer(name = "Account One Customer", mobile = "9123456780", address = "Neyveli"))
        }
        assertEquals(uid1, cust1.userId)
        assertTrue("Expected Synced after saveCustomer, got ${repo1.syncStatus.value}", repo1.syncStatus.value is SyncStatus.Synced)

        // Sign in with 6th authorized account on the SAME device WITHOUT clearing prefs
        // Cache from uid1 must be wiped so it never leaks into uid6
        val uid6 = signInTestUser(approved6)
        val repo2 = GoldDeskRepository(ctx, firestore, auth)
        val ok = withTimeout(TIMEOUT_MS) { repo2.syncNow(forceAdoptAllLocal = true, showResultToast = false) }
        assertTrue("Expected syncNow true for 6th authorized account, got status=${repo2.syncStatus.value}", ok)
        assertNull("Account 1 customer must NOT leak into Account 6 after account switch", repo2.customers.value.find { it.id == cust1.id })

        val cust6InFirestore = withTimeout(TIMEOUT_MS) {
            firestore.collection("users").document(uid6).collection("customers").get().await()
        }
        assertTrue("Expected Account 6 Firestore space to contain zero docs from Account 1", cust6InFirestore.isEmpty)

        val cust6Saved = withTimeout(TIMEOUT_MS) {
            repo2.saveCustomer(Customer(name = "Account Six Customer", mobile = "9000099999", address = "Chennai"))
        }
        assertEquals(uid6, cust6Saved.userId)

        // Account 6 CANNOT read Account 1's /users/{uid1}
        var crossAccountDenied = false
        try {
            withTimeout(TIMEOUT_MS) {
                firestore.collection("users").document(uid1).collection("customers").document(cust1.id).get().await()
            }
        } catch (e: FirebaseFirestoreException) {
            crossAccountDenied = e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED
        }
        assertTrue("Expected PERMISSION_DENIED for cross-user read between approved accounts", crossAccountDenied)
    }

    @Test
    fun unauthorizedAndRemovedAccounts_failWithPermissionDenied() = runBlocking {
        val ctx = freshContext()
        clearPrefs(ctx)
        val uid1 = signInTestUser(approved1)
        val repo1 = GoldDeskRepository(ctx, firestore, auth)
        val user1Cust = withTimeout(TIMEOUT_MS) {
            repo1.saveCustomer(Customer(name = "Private Record", mobile = "9000011111", address = "Cuddalore"))
        }

        // Unapproved verified Google user CANNOT read or write their own or uid1's /users path
        val rogueUid = signInTestUser(unapproved)
        var unapprovedReadDenied = false
        try {
            withTimeout(TIMEOUT_MS) {
                firestore.collection("users").document(uid1)
                    .collection("customers").document(user1Cust.id).get().await()
            }
        } catch (e: FirebaseFirestoreException) {
            unapprovedReadDenied = e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED
        }
        assertTrue("Expected PERMISSION_DENIED for unapproved account read", unapprovedReadDenied)

        var unapprovedWriteDenied = false
        try {
            withTimeout(TIMEOUT_MS) {
                firestore.collection("users").document(rogueUid)
                    .collection("customers").document("cust-rogue")
                    .set(mapOf("id" to "cust-rogue", "userId" to rogueUid, "name" to "Rogue")).await()
            }
        } catch (e: FirebaseFirestoreException) {
            unapprovedWriteDenied = e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED
        }
        assertTrue("Expected PERMISSION_DENIED for unapproved account write", unapprovedWriteDenied)

        // Approved2 succeeds in own /users/{uid2} before removal, then is IMMEDIATELY denied after removal from /config/access
        val uid2 = signInTestUser(approved2)
        withTimeout(TIMEOUT_MS) {
            firestore.collection("users").document(uid2)
                .collection("customers").document("cust-u2").set(
                    mapOf("id" to "cust-u2", "userId" to uid2, "name" to "User Two", "mobile" to "9876543210", "address" to "Town")
                ).await()
        }
        val beforeSnap = withTimeout(TIMEOUT_MS) {
            firestore.collection("users").document(uid2).collection("customers").document("cust-u2").get().await()
        }
        assertTrue(beforeSnap.exists())

        seedApprovedEmails(listOf(approved1, approved3, approved4, approved5))
        var revokedDenied = false
        try {
            withTimeout(TIMEOUT_MS) {
                firestore.collection("users").document(uid2).collection("customers").document("cust-u2").get().await()
            }
        } catch (e: FirebaseFirestoreException) {
            revokedDenied = e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED
        }
        assertTrue("Expected immediate PERMISSION_DENIED after removing account from /config/access", revokedDenied)

        // Unauthenticated caller fails
        auth.signOut()
        var unauthDenied = false
        try {
            withTimeout(TIMEOUT_MS) {
                firestore.collection("users").document(uid1).collection("customers").get().await()
            }
        } catch (e: FirebaseFirestoreException) {
            unauthDenied = e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED
        }
        assertTrue("Expected PERMISSION_DENIED for unauthenticated read", unauthDenied)
    }

    @Test
    fun legacySharedWorkspace_migratesOnlyOwnRecords_whenUserWorkspaceEmpty() = runBlocking {
        val ctx = freshContext()
        clearPrefs(ctx)
        val uid1 = signInTestUser(approved1)
        seedSharedWorkspaceCustomerAsAdmin(uid1, "cust-own-legacy", "My Legacy Borrower")
        seedSharedWorkspaceCustomerAsAdmin("uid_someone_else", "cust-foreign-legacy", "Foreign Borrower")

        val repo = GoldDeskRepository(ctx, firestore, auth)
        val ok = withTimeout(TIMEOUT_MS) { repo.syncNow(forceAdoptAllLocal = true, showResultToast = false) }
        assertTrue("Expected migration syncNow to succeed, status=${repo.syncStatus.value}", ok)
        assertNotNull("Own legacy record should migrate", repo.customers.value.find { it.id == "cust-own-legacy" })
        assertNull("Foreign legacy record must NOT migrate", repo.customers.value.find { it.id == "cust-foreign-legacy" })

        val migratedSnap = withTimeout(TIMEOUT_MS) {
            firestore.collection("users").document(uid1)
                .collection("customers").document("cust-own-legacy").get().await()
        }
        assertTrue("Own legacy record should migrate into /users/{uid}", migratedSnap.exists())
        assertEquals("My Legacy Borrower", migratedSnap.getString("name"))
    }

    @Test
    fun usersAccessDoc_authorizesListedEmails_whenConfigAccessAbsent() = runBlocking {
        clearFirestoreEmulator()
        seedApprovedEmailsAtUsersAccess(listOf(approved1, approved6))

        val ctx = freshContext()
        clearPrefs(ctx)
        val uid6 = signInTestUser(approved6)

        val repo = GoldDeskRepository(ctx, firestore, auth)
        val ok = withTimeout(TIMEOUT_MS) { repo.syncNow(forceAdoptAllLocal = true, showResultToast = false) }
        assertTrue("Expected syncNow true using /users/access allowlist, got ${repo.syncStatus.value}", ok)

        // Unauthorized email is still rejected
        val rogueUid = signInTestUser(unapproved)
        var denied = false
        try {
            withTimeout(TIMEOUT_MS) {
                firestore.collection("users").document(rogueUid).collection("customers").get().await()
            }
        } catch (e: FirebaseFirestoreException) {
            denied = e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED
        }
        assertTrue("Expected PERMISSION_DENIED for unlisted email when using /users/access", denied)

        var crossDenied = false
        try {
            withTimeout(TIMEOUT_MS) {
                firestore.collection("users").document(uid6).collection("customers").get().await()
            }
        } catch (e: FirebaseFirestoreException) {
            crossDenied = e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED
        }
        assertTrue("Expected PERMISSION_DENIED for cross-user read when unlisted", crossDenied)
    }

    private companion object {
        const val TIMEOUT_MS = 8000L
    }
}
