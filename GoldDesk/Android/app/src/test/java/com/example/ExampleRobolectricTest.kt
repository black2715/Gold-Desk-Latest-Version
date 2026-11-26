package com.example

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import com.example.data.AuthManager
import com.example.data.GoldDeskRepository
import com.example.data.GoldRateFetcher
import com.example.data.PosterGenerator
import com.example.model.BusinessLogic
import com.example.model.Customer
import com.example.model.GoldDeskDefaults
import com.example.model.GoldRateResult
import com.example.model.Inspection
import com.example.model.Loan
import com.example.model.Payment
import com.example.model.Receivable
import com.example.model.ReceivableReceipt
import com.example.model.Settings
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Status
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalDateTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExampleRobolectricTest {

    @Test
    fun `read string from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("GoldDesk", appName)
    }

    @Test
    fun `test appraisal fee calculation standard threshold percent and bank staff`() {
        val fixedSettings = Settings(
            feeMode = "fixed",
            feeStandard = 500.0,
            feeHigh = 1000.0,
            feeThreshold = 500000.0
        )

        assertEquals(500.0, BusinessLogic.calculateAppraisalFee(250000.0, fixedSettings), 0.01)
        assertEquals(500.0, BusinessLogic.calculateAppraisalFee(500000.0, fixedSettings), 0.01)
        assertEquals(1000.0, BusinessLogic.calculateAppraisalFee(650000.0, fixedSettings), 0.01)
        // Bank staff loans always have Rs. 0 fee
        assertEquals(0.0, BusinessLogic.calculateAppraisalFee(650000.0, fixedSettings, isBankStaff = true), 0.01)

        val percentSettings = Settings(
            feeMode = "percent",
            feePercent = 0.25,
            feeMin = 200.0,
            feeMax = 1500.0
        )
        assertEquals(200.0, BusinessLogic.calculateAppraisalFee(40000.0, percentSettings), 0.01) // clamped to min
        assertEquals(1000.0, BusinessLogic.calculateAppraisalFee(400000.0, percentSettings), 0.01)
        assertEquals(1500.0, BusinessLogic.calculateAppraisalFee(900000.0, percentSettings), 0.01) // clamped to max
    }

    @Test
    fun `test fee allocation split and largest remainder rounding`() {
        val settings = Settings(split1 = 37.5, split2 = 37.5, splitHelper = 25.0)
        val alloc = BusinessLogic.allocateFee(1000.0, settings)
        assertEquals(1000.0, alloc.charge, 0.01)
        assertEquals(375.0, alloc.a1, 0.01)
        assertEquals(375.0, alloc.a2, 0.01)
        assertEquals(250.0, alloc.helper, 0.01)
        assertEquals(125.0, alloc.payA1, 0.01)
        assertEquals(125.0, alloc.payA2, 0.01)

        // Odd charge checking largest-remainder sum invariant (a1 + a2 + helper == charge)
        val oddAlloc = BusinessLogic.allocateFee(501.0, settings)
        assertEquals(501.0, oddAlloc.a1 + oddAlloc.a2 + oddAlloc.helper, 0.001)
    }

    @Test
    fun `test 7 PM effective rate date cutoff and rounding modes`() {
        val before7pm = LocalDateTime.of(2025, 5, 10, 18, 59)
        val at7pm = LocalDateTime.of(2025, 5, 10, 19, 0)
        assertEquals("2025-05-10", BusinessLogic.getEffectiveRateDate(before7pm))
        assertEquals("2025-05-11", BusinessLogic.getEffectiveRateDate(at7pm))

        assertEquals(7453.0, BusinessLogic.roundByMode(7452.4, "up"), 0.001)
        assertEquals(7452.0, BusinessLogic.roundByMode(7452.9, "down"), 0.001)
        assertEquals(7453.0, BusinessLogic.roundByMode(7452.5, "nearest"), 0.001)
        assertEquals(7452.0, BusinessLogic.roundByMode(7452.9, "truncate"), 0.001)
    }

    @Test
    fun `test settlements calculation excludes bank staff loans and reversed payments`() {
        val settings = Settings(split1 = 37.5, split2 = 37.5, splitHelper = 25.0)
        val loans = listOf(
            Loan(id = "L1", amount = 100000.0, charge = 1000.0, received = 1000.0, isBankStaff = false, alloc = BusinessLogic.allocateFee(1000.0, settings)),
            Loan(id = "L2", amount = 500000.0, charge = 0.0, received = 0.0, isBankStaff = true)
        )
        val payments = listOf(
            Payment(id = "P1", acct = "a2", amount = 200.0, date = "2025-05-10", status = "active"),
            Payment(id = "P2", acct = "a2", amount = 500.0, date = "2025-05-10", status = "reversed"),
            Payment(id = "P3", acct = "hA1", amount = 150.0, date = "2025-05-10", status = "active") // advance over 125
        )
        val summary = BusinessLogic.calculateSettlements(loans, payments, settings)
        assertEquals(375.0, summary.a2.accrued, 0.01)
        assertEquals(200.0, summary.a2.paid, 0.01)
        assertEquals(175.0, summary.a2.pending, 0.01)
        assertEquals(0.0, summary.a2.advance, 0.01)

        assertEquals(125.0, summary.hA1.accrued, 0.01)
        assertEquals(150.0, summary.hA1.paid, 0.01)
        assertEquals(0.0, summary.hA1.pending, 0.01)
        assertEquals(25.0, summary.hA1.advance, 0.01)
    }

    @Test
    fun `test dashboard stats avgMonthly sundayIncome and period series`() {
        val settings = Settings(split1 = 37.5, split2 = 37.5, splitHelper = 25.0, bankMode = "percent", bankShareValue = 50.0)
        val loans = listOf(
            // Sunday 2025-05-11 -> a1 = 375
            Loan(id = "L1", date = "2025-05-11", amount = 200000.0, charge = 1000.0, received = 800.0),
            // Wednesday 2025-05-14 -> a1 = 375
            Loan(id = "L2", date = "2025-05-14", amount = 100000.0, charge = 1000.0, received = 1000.0)
        )
        val inspections = listOf(
            Inspection(id = "IN1", date = "2025-05-14", branch = "CUDDALORE", packets = 4, rate = 100.0, charge = 400.0, received = 400.0) // net = 200
        )
        val receivables = listOf(
            Receivable(
                id = "REC1",
                sourceDate = "2025-05-14",
                amount = 100.0,
                paid = 40.0,
                payments = listOf(ReceivableReceipt(id = "R1", amount = 40.0, date = "2025-05-14"))
            )
        )
        val today = LocalDate.of(2025, 5, 14) // Wednesday in week 2025-05-12..2025-05-17
        val stats = BusinessLogic.calculateDashboardStats(loans, inspections, emptyList(), receivables, settings, today)

        // Week Mon-Sat (May 12..17): L2 (375) + IN1 net (200) - 100 + 40 = 515
        assertEquals(515.0, stats.weekTotal, 0.01)
        // All-time includes Sunday L1 (375): 515 + 375 = 890
        assertEquals(890.0, stats.allTimeTotal, 0.01)
        assertEquals(890.0, stats.avgMonthly, 0.01)
        assertEquals(375.0, stats.sundayIncome, 0.01)
        // Pending: Loan L1 (200) + Rec (60) = 260
        assertEquals(260.0, stats.pendingToReceive, 0.01)

        val yearSeries = BusinessLogic.getPeriodSeries(loans, inspections, receivables, settings, "year", "2025-05-14")
        assertEquals(12, yearSeries.size)
        assertEquals(890.0, yearSeries[4].value, 0.01) // May

        val weekSeries = BusinessLogic.getPeriodSeries(loans, inspections, receivables, settings, "week", "2025-05-14")
        assertEquals(6, weekSeries.size) // Mon-Sat
        assertEquals("Wed", weekSeries[2].label)
    }

    @Test
    fun `test gold rate parsing from live PNB html pattern without IBJA`() {
        val pnbHtml = """
            <html>
              <body>
                <div>22 K : &#8377; 7,450 / gm</div>
                <div>24 K : &#8377; 8,127 / gm</div>
              </body>
            </html>
        """.trimIndent()

        val pnbResult = GoldRateFetcher.parseHtml(pnbHtml, "https://digigoldloan.pnb.bank.in/")
        assertNotNull(pnbResult)
        assertTrue(pnbResult!!.ok)
        assertEquals(7450.0, pnbResult.rate, 0.01)
        assertEquals(8127.0, pnbResult.rate24, 0.01)
        assertEquals("https://digigoldloan.pnb.bank.in/", pnbResult.sourceUrl)
    }

    @Test
    fun `test repository backup export v5 validation and import`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = GoldDeskRepository(context)
        repo.saveCustomer(Customer(name = "Ravi Kumar", mobile = "9876543210", address = "Cuddalore"))
        val json = repo.exportBackupJson()
        val root = JSONObject(json)
        assertEquals("golddesk-backup", root.getString("format"))
        assertEquals(5, root.getInt("schema"))

        val validation = repo.validateBackupJson(json)
        assertTrue(validation.ok)
        assertEquals(1, validation.customerCount)

        val invalidValidation = repo.validateBackupJson("""{"format":"other"}""")
        assertFalse(invalidValidation.ok)

        val imported = repo.importBackupJson(json)
        assertTrue(imported.ok)
        assertEquals(1, imported.customerCount)
    }

    @Test
    fun `test rate and reminder poster generation produce valid non-empty bitmaps`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val rateBitmap = PosterGenerator.generateRatePoster(
            context = context,
            date = "2025-05-14",
            rate22k = 7450.0,
            agriPct = 85.0,
            nonAgriPct = 68.0,
            agriVal = 6333.0,
            nonAgriVal = 5066.0,
            roundingMode = "nearest"
        )
        assertEquals(1086, rateBitmap.width)
        assertEquals(1448, rateBitmap.height)

        val reminderBitmap = PosterGenerator.generateReminderPoster(
            context = context,
            loan = Loan(
                id = "L1",
                ledger = "GL/102/2025",
                amount = 150000.0,
                date = "2024-05-14",
                renewal = "2025-05-14"
            ),
            customer = Customer(id = "C1", name = "Senthil Nathan", mobile = "9876543210", address = "Cuddalore"),
            settings = Settings(branchName = "CUDDALORE", branchCode = "010400"),
            grossWeight = "24.500 g",
            nettWeight = "23.800 g",
            itemCount = "2 Items",
            referenceNo = "REF-01"
        )
        assertEquals(1260, reminderBitmap.width) // 420 * 3
        assertTrue(reminderBitmap.height > 1000)
    }

    @Test
    fun `test image-only share intent sends PNG only without EXTRA_TEXT and sets WhatsApp jid`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val uri = Uri.parse("content://com.aistudio.applet.eiejne.fileprovider/shared_images/test.png")

        val directIntent = PosterGenerator.buildImageOnlyShareIntent(
            context = context,
            uri = uri,
            title = "Share Gold Rate Poster",
            targetMobile = "9876543210",
            whatsappPackage = "com.whatsapp"
        )
        assertEquals(Intent.ACTION_SEND, directIntent.action)
        assertEquals("image/png", directIntent.type)
        assertEquals("com.whatsapp", directIntent.`package`)
        assertEquals("919876543210@s.whatsapp.net", directIntent.getStringExtra("jid"))
        assertFalse(directIntent.hasExtra(Intent.EXTRA_TEXT))
        assertNotNull(directIntent.clipData)
        val streamUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            directIntent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            directIntent.getParcelableExtra(Intent.EXTRA_STREAM)
        }
        assertEquals(uri, streamUri)
        assertTrue((directIntent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)

        val chooserIntent = PosterGenerator.buildImageOnlyShareIntent(
            context = context,
            uri = uri,
            title = "Share Gold Rate Poster",
            targetMobile = "9876543210",
            whatsappPackage = null
        )
        assertEquals(Intent.ACTION_CHOOSER, chooserIntent.action)
        val wrapped = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            chooserIntent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            chooserIntent.getParcelableExtra(Intent.EXTRA_INTENT)
        }
        assertNotNull(wrapped)
        assertEquals(Intent.ACTION_SEND, wrapped!!.action)
        assertEquals("image/png", wrapped.type)
        assertFalse(wrapped.hasExtra(Intent.EXTRA_TEXT))
    }

    @Test
    fun `test gold rate parsing from live PNB compact markup and api proxy json`() {
        val livePnbHtml = """
            <div class="rate-box">
              <span>22K: &#8377;11,981/gm</span>
              <span>24K: &#8377;13,070/gm</span>
            </div>
        """.trimIndent()
        val parsedHtml = GoldRateFetcher.parseHtml(livePnbHtml, "https://digigoldloan.pnb.bank.in/")
        assertNotNull(parsedHtml)
        assertTrue(parsedHtml!!.ok)
        assertEquals(11981.0, parsedHtml.rate, 0.01)
        assertEquals(13070.0, parsedHtml.rate24, 0.01)

        val apiJson = """
            {
              "ok": true,
              "rate": 11981,
              "rate24": 13070,
              "agriPercent": 85,
              "nonAgriPercent": 68,
              "sourceUrl": "https://digigoldloan.pnb.bank.in/",
              "fetchedAt": "2026-04-01T09:00:00.000Z"
            }
        """.trimIndent()
        val parsedJson = GoldRateFetcher.parseJsonRate(apiJson, "https://example.com/api/rates/pnb")
        assertNotNull(parsedJson)
        assertTrue(parsedJson!!.ok)
        assertEquals(11981.0, parsedJson.rate, 0.01)
        assertEquals(13070.0, parsedJson.rate24, 0.01)
        assertEquals("https://digigoldloan.pnb.bank.in/", parsedJson.sourceUrl)
        assertEquals("2026-04-01T09:00:00.000Z", parsedJson.fetchedAt)
    }

    @Test
    fun `test firebase resources and AuthManager distinguish OAuth Web Client ID from Android App ID`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals(AuthManager.EXPECTED_PACKAGE_NAME, context.packageName)
        assertEquals(AuthManager.EXPECTED_PROJECT_ID, context.getString(R.string.project_id))
        assertEquals(
            "ai-studio-golddeskgoldappr-5bb19d5b-2478-40d2-a90e-149654a15910",
            context.getString(R.string.firestore_database_id)
        )
        val expectedWebClientId = "387085422488-732o2cav3r6ka2j88mlhr4hlm5tvhgt4.apps.googleusercontent.com"
        assertEquals(expectedWebClientId, context.getString(R.string.default_web_client_id))

        assertEquals(
            "1:387085422488:android:28d5e9651e2145741765ed",
            context.getString(R.string.google_app_id)
        )

        val authManager = AuthManager(context)
        assertTrue(authManager.isAndroidAppIdConfigured())
        assertEquals(expectedWebClientId, authManager.resolveWebClientId())
        assertTrue(AuthManager.isValidOAuthWebClientId(expectedWebClientId))
        assertFalse(AuthManager.isValidOAuthWebClientId("1:387085422488:web:28d5e9651e2145741765ed"))
        assertFalse(AuthManager.isValidAndroidGoogleAppId("1:387085422488:web:28d5e9651e2145741765ed"))
        assertTrue(AuthManager.isValidAndroidGoogleAppId("1:387085422488:android:28d5e9651e2145741765ed"))
    }

    @Test
    fun `test loanAccountNumber persists separately from ledger and populates reminder rows and Ref No`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = GoldDeskRepository(context)
        val cust = repo.saveCustomer(Customer(name = "Aravind", mobile = "9876543210", address = "Cuddalore"))
        val savedLoan = repo.saveLoan(
            Loan(
                cid = cust.id,
                ledger = "GL/789/2026",
                loanAccountNumber = "010400GL00099881",
                amount = 125000.0,
                charge = 500.0,
                date = "2026-01-15",
                renewal = "2027-01-15"
            )
        )
        assertEquals("GL/789/2026", savedLoan.ledger)
        assertEquals("010400GL00099881", savedLoan.loanAccountNumber)

        val backupJson = repo.exportBackupJson()
        val repo2 = GoldDeskRepository(context)
        repo2.importBackupJson(backupJson)
        val restoredLoan = repo2.loans.value.find { it.id == savedLoan.id }
        assertNotNull(restoredLoan)
        assertEquals("010400GL00099881", restoredLoan!!.loanAccountNumber)
        assertEquals("GL/789/2026", restoredLoan.ledger)

        val rows = PosterGenerator.buildReminderTableRows(
            loan = restoredLoan,
            customer = cust,
            showDue = true,
            showGross = false,
            showNett = false,
            showItems = false,
            grossWeight = "",
            nettWeight = "",
            itemCount = ""
        )
        val accountRow = rows.first { it.first == "Loan A/c No." }
        assertEquals("010400GL00099881", accountRow.second)
        assertEquals("GL/789/2026", PosterGenerator.resolveReminderRefNo(restoredLoan))
        assertEquals("GL/789/2026", PosterGenerator.resolveReminderRefNo(restoredLoan, ""))

        // Never fall back to ledger for Loan A/c No. when loanAccountNumber is empty
        val rowsWithoutAcct = PosterGenerator.buildReminderTableRows(
            loan = restoredLoan.copy(loanAccountNumber = ""),
            customer = cust,
            showDue = true,
            showGross = false,
            showNett = false,
            showItems = false,
            grossWeight = "",
            nettWeight = "",
            itemCount = ""
        )
        assertEquals("", rowsWithoutAcct.first { it.first == "Loan A/c No." }.second)

        val bitmap = PosterGenerator.generateReminderPoster(
            context = context,
            loan = restoredLoan,
            customer = cust,
            settings = Settings(branchName = "CUDDALORE", branchCode = "010400")
        )
        assertEquals(1260, bitmap.width)
        assertTrue(bitmap.height > 1000)
    }

    @Test
    fun `test safe deleteCustomer preserves linked loans by default and handles cascade safely`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = GoldDeskRepository(context)

        val cust1 = repo.saveCustomer(
            Customer(
                name = "Karthik",
                mobile = "9999988888",
                address = "Pondicherry",
                aadhaar = "123412341234",
                otherId = "ABCDE1234F",
                account = "010400112233",
                ifsc = "PUNB0010400",
                photoId = "img-cust-1",
                kycPhotoIds = listOf("img-kyc-1")
            )
        )
        val loan1 = repo.saveLoan(
            Loan(
                cid = cust1.id,
                ledger = "GL/101",
                amount = 100000.0,
                charge = 500.0,
                date = "2026-01-10",
                renewal = "2027-01-10"
            )
        )
        repo.recordPayment(Payment(acct = "a2", date = "2026-01-11", amount = 100.0, note = "Part payout"))

        val impact = repo.getCustomerDeleteImpact(cust1.id)
        assertNotNull(impact)
        assertEquals(1, impact!!.linkedLoans.size)
        assertEquals(187.0, impact.a2AccruedReduction, 0.01)
        assertEquals(loan1.alloc.a2, impact.a2AccruedReduction, 0.01)

        // Safe delete without cascade preserves linked loan, payments, and settlements
        repo.deleteCustomer(cust1.id, deleteLinkedLoans = false)
        assertTrue(repo.customers.value.none { it.id == cust1.id })
        val preservedLoan = repo.loans.value.find { it.id == loan1.id }
        assertNotNull(preservedLoan)
        assertEquals("", preservedLoan!!.cid)
        assertTrue(preservedLoan.notes.contains("Karthik"))
        assertEquals(1, repo.payments.value.size)

        // Cascade delete on a second customer removes linked loan but keeps settlement payment history
        val cust2 = repo.saveCustomer(Customer(name = "Meena", mobile = "9111122222", address = "Cuddalore"))
        val loan2 = repo.saveLoan(
            Loan(cid = cust2.id, ledger = "GL/202", amount = 200000.0, charge = 500.0, date = "2026-02-01")
        )
        repo.deleteCustomer(cust2.id, deleteLinkedLoans = true)
        assertTrue(repo.customers.value.none { it.id == cust2.id })
        assertTrue(repo.loans.value.none { it.id == loan2.id })
        assertEquals(1, repo.payments.value.size)
    }

    @Test
    fun `test safe deleteLoan unlinks renewal chain without deleting renewed loan`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = GoldDeskRepository(context)

        val cust = repo.saveCustomer(Customer(name = "Sundar", mobile = "9876500001", address = "Villupuram"))
        val oldLoan = repo.saveLoan(
            Loan(cid = cust.id, ledger = "GL/301", amount = 150000.0, charge = 500.0, date = "2025-03-01")
        )
        val renewedLoan = repo.renewLoan(
            oldLoanId = oldLoan.id,
            newLedger = "GL/401",
            newAmount = 150000.0,
            newDate = "2026-03-01",
            newRenewalDate = "2027-03-01",
            applyCharge = true,
            notes = "Renewed"
        )

        val impact = repo.getLoanDeleteImpact(oldLoan.id)
        assertNotNull(impact)
        assertEquals(renewedLoan.id, impact!!.successorLoan?.id)

        repo.deleteLoan(oldLoan.id)
        assertTrue(repo.loans.value.none { it.id == oldLoan.id })
        val survivingRenewed = repo.loans.value.find { it.id == renewedLoan.id }
        assertNotNull(survivingRenewed)
        assertEquals("", survivingRenewed!!.renewedFrom)
    }

    @Test
    fun `test customer ID altMobile and nominee details persist locally in backup and through renewal`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = GoldDeskRepository(context)

        val customer = repo.saveCustomer(
            Customer(
                name = "Balaji",
                mobile = "9876543210",
                altMobile = "9876501234",
                address = "Panruti",
                bankCustomerId = "CIF778899",
                nominee = "Lakshmi",
                nomineeRelation = "Mother",
                nomineeAge = "58"
            )
        )
        assertEquals("CIF778899", customer.bankCustomerId)
        assertEquals("9876501234", customer.altMobile)
        assertEquals("Lakshmi", customer.nominee)
        assertEquals("Mother", customer.nomineeRelation)
        assertEquals("58", customer.nomineeAge)

        val loan = repo.saveLoan(
            Loan(
                cid = customer.id,
                ledger = "GL/505/2026",
                loanAccountNumber = "010400GL00055555",
                bankCustomerId = "CIF778899",
                altMobile = "9876501234",
                nominee = "Lakshmi",
                nomineeRelation = "Mother",
                nomineeAge = "58",
                amount = 180000.0,
                charge = 500.0,
                date = "2026-04-01",
                renewal = "2027-04-01"
            )
        )

        val renewed = repo.renewLoan(
            oldLoanId = loan.id,
            newLedger = "GL/505/2026-R",
            newAmount = 180000.0,
            newDate = "2027-04-01",
            newRenewalDate = "2028-04-01",
            applyCharge = true,
            notes = "Renewed"
        )
        assertEquals("CIF778899", renewed.bankCustomerId)
        assertEquals("9876501234", renewed.altMobile)
        assertEquals("Lakshmi", renewed.nominee)
        assertEquals("Mother", renewed.nomineeRelation)
        assertEquals("58", renewed.nomineeAge)

        val backupJson = repo.exportBackupJson()
        val repoRestored = GoldDeskRepository(context)
        val result = repoRestored.importBackupJson(backupJson)
        assertTrue(result.ok)

        val restoredCustomer = repoRestored.customers.value.find { it.id == customer.id }
        assertNotNull(restoredCustomer)
        assertEquals("CIF778899", restoredCustomer!!.bankCustomerId)
        assertEquals("Mother", restoredCustomer.nomineeRelation)
        assertEquals("58", restoredCustomer.nomineeAge)

        val restoredLoan = repoRestored.loans.value.find { it.id == renewed.id }
        assertNotNull(restoredLoan)
        assertEquals("CIF778899", restoredLoan!!.bankCustomerId)
        assertEquals("9876501234", restoredLoan.altMobile)
        assertEquals("Lakshmi", restoredLoan.nominee)
    }

    @Test
    fun `test Drive AuthorizationRequest binds explicit account and leaves null for device picker`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = GoldDeskRepository(context)

        val req = repo.buildDriveAuthorizationRequest("owner@gmail.com")
        assertNotNull(req.account)
        assertEquals("owner@gmail.com", req.account!!.name)
        assertEquals("com.google", req.account!!.type)

        val defaultReq = repo.buildDriveAuthorizationRequest(null)
        assertEquals(null, defaultReq.account)

        val err403 = repo.formatDriveAuthApiError(
            ApiException(Status(403, "access_denied")),
            "owner@gmail.com"
        )
        assertTrue(err403.contains("owner@gmail.com"))
        assertTrue(err403.contains(AuthManager.EXPECTED_PROJECT_ID))
    }

    @Test
    fun `test gold rate rounding mode persists across reloads and live rate auto-fetch until changed`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = GoldDeskRepository(context)

        repo.saveSettings(repo.settings.value.copy(rateRounding = "up", rate = 12310.0))
        assertEquals("up", repo.settings.value.rateRounding)

        // Simulate startup / reload
        val repoReloaded = GoldDeskRepository(context)
        assertEquals("up", repoReloaded.settings.value.rateRounding)

        // Apply live rate fetch and verify rounding mode stays "up" and rate is ceiled
        repoReloaded.applyFetchedGoldRate(
            liveRate = GoldRateResult(
                ok = true,
                rate = 12450.2,
                rate24 = 13582.0,
                agriPercent = 85.0,
                nonAgriPercent = 68.0,
                sourceUrl = "https://digigoldloan.pnb.bank.in/",
                fetchedAt = "2026-11-13T08:30:00Z"
            ),
            effectiveDate = "2026-11-13"
        )
        assertEquals("up", repoReloaded.settings.value.rateRounding)
        assertEquals(12451.0, repoReloaded.settings.value.rate, 0.001)

        // Explicit change to truncate updates and stays persisted
        repoReloaded.saveSettings(repoReloaded.settings.value.copy(rateRounding = "truncate"))
        val repoReloadedAgain = GoldDeskRepository(context)
        assertEquals("truncate", repoReloadedAgain.settings.value.rateRounding)
    }

    @Test
    fun `test nominee relation presets include spouse daughter son father mother other`() {
        assertEquals(
            listOf("Spouse", "Daughter", "Son", "Father", "Mother", "Other"),
            GoldDeskDefaults.NOMINEE_RELATIONS
        )
        assertTrue(GoldDeskDefaults.isPresetNomineeRelation("Spouse"))
        assertTrue(GoldDeskDefaults.isPresetNomineeRelation("daughter"))
        assertTrue(GoldDeskDefaults.isPresetNomineeRelation("Son"))
        assertTrue(GoldDeskDefaults.isPresetNomineeRelation("Father"))
        assertTrue(GoldDeskDefaults.isPresetNomineeRelation("Mother"))
        assertFalse(GoldDeskDefaults.isPresetNomineeRelation("Other"))
        assertFalse(GoldDeskDefaults.isPresetNomineeRelation("Brother"))
        assertFalse(GoldDeskDefaults.isPresetNomineeRelation(""))
    }

    @Test
    fun `test analytics month-week year-month yearly series and appraiser breakdown`() {
        val settings = Settings(split1 = 37.5, split2 = 37.5, splitHelper = 25.0, bankMode = "percent", bankShareValue = 50.0)
        val loans = listOf(
            Loan(id = "L1", date = "2026-03-03", amount = 200000.0, charge = 500.0, alloc = BusinessLogic.allocateFee(500.0, settings)),
            Loan(id = "L2", date = "2026-03-30", amount = 600000.0, charge = 1000.0, alloc = BusinessLogic.allocateFee(1000.0, settings)),
            Loan(id = "L3", date = "2025-11-10", amount = 100000.0, charge = 500.0, alloc = BusinessLogic.allocateFee(500.0, settings))
        )
        val inspections = listOf(
            Inspection(id = "I1", date = "2026-03-10", packets = 4, rate = 100.0, charge = 400.0, received = 400.0) // net a1 = 200
        )

        val weekSeries = BusinessLogic.getAnalyticsMonthWeekSeries(loans, inspections, emptyList(), settings, 2026, 3)
        assertEquals(5, weekSeries.size)
        assertEquals("Wk 1 (1-7)", weekSeries[0].label)
        assertEquals(500.0, weekSeries[0].total, 0.01)
        assertEquals(188.0, weekSeries[0].a1, 0.01)
        assertEquals(187.0, weekSeries[0].a2, 0.01)
        assertEquals(125.0, weekSeries[0].helper, 0.01)

        assertEquals("Wk 2 (8-14)", weekSeries[1].label)
        assertEquals(200.0, weekSeries[1].total, 0.01)
        assertEquals(200.0, weekSeries[1].a1, 0.01)

        assertEquals("Wk 5 (29-31)", weekSeries[4].label)
        assertEquals(1000.0, weekSeries[4].total, 0.01)

        val monthSeries = BusinessLogic.getAnalyticsYearMonthSeries(loans, inspections, emptyList(), settings, 2026)
        assertEquals(12, monthSeries.size)
        assertEquals("Mar", monthSeries[2].label)
        assertEquals(1700.0, monthSeries[2].total, 0.01)
        assertEquals(763.0, monthSeries[2].a1, 0.01) // 188 + 375 + 200
        assertEquals(562.0, monthSeries[2].a2, 0.01) // 187 + 375
        assertEquals(375.0, monthSeries[2].helper, 0.01) // 125 + 250

        val yearlySeries = BusinessLogic.getAnalyticsYearlySeries(loans, inspections, emptyList(), settings, 2026)
        assertTrue(yearlySeries.any { it.label == "2025" && kotlin.math.abs(it.total - 500.0) < 0.01 })
        assertTrue(yearlySeries.any { it.label == "2026" && kotlin.math.abs(it.total - 1700.0) < 0.01 })
    }

    @Test
    fun `test oauth tokens never persist to SharedPreferences or backup and clear cleanly`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("golddesk_local_store_v1", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()

        val repo = GoldDeskRepository(context)
        repo.setVolatileCloudTokens("ya29.volatile_g", "od_volatile", "dbx_volatile")
        repo.saveSettings(
            Settings(
                cloudStorage = com.example.model.CloudStorageSettings(
                    googleDriveEnabled = true,
                    googleDriveAccessToken = "ya29.should_be_stripped",
                    oneDriveEnabled = true,
                    oneDriveAccessToken = "od_should_be_stripped",
                    dropboxEnabled = true,
                    dropboxAccessToken = "dbx_should_be_stripped"
                )
            )
        )

        assertEquals("", repo.settings.value.cloudStorage.googleDriveAccessToken)
        assertEquals("", repo.settings.value.cloudStorage.oneDriveAccessToken)
        assertEquals("", repo.settings.value.cloudStorage.dropboxAccessToken)
        assertEquals("ya29.volatile_g", repo.getVolatileCloudTokens().first)

        val backupJson = repo.exportBackupJson()
        assertFalse(backupJson.contains("ya29."))
        assertFalse(backupJson.contains("od_volatile"))
        assertFalse(backupJson.contains("dbx_volatile"))

        val storedSettingsRaw = prefs.getString("settings", "") ?: ""
        assertFalse(storedSettingsRaw.contains("ya29."))
        assertFalse(storedSettingsRaw.contains("od_"))
        assertFalse(storedSettingsRaw.contains("dbx_"))

        repo.clearVolatileTokens()
        assertEquals(Triple("", "", ""), repo.getVolatileCloudTokens())
    }

    @Test
    fun `test customer IDs use UUID format instead of sequential C-1001 numbering`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = GoldDeskRepository(context)
        val c1 = repo.saveCustomer(Customer(name = "First Borrower", mobile = "9876543210", address = "Salem"))
        val c2 = repo.saveCustomer(Customer(name = "Second Borrower", mobile = "9876543211", address = "Salem"))
        assertFalse(c1.id.startsWith("C-100"))
        assertFalse(c2.id.startsWith("C-100"))
        assertTrue(c1.id.startsWith("cust-"))
        assertTrue(c2.id.startsWith("cust-"))
        assertTrue(c1.id != c2.id)
    }

    @Test
    fun `test PA and PF loanType persists across save, renew, backup roundtrip, and analytics breakdown`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("golddesk_local_store_v1", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()

        val repo = GoldDeskRepository(context)
        val cust = repo.saveCustomer(Customer(name = "Senthil", mobile = "9876543210", address = "Cuddalore"))
        val paLoan = repo.saveLoan(Loan(cid = cust.id, ledger = "GL-PA-1", loanType = "pa", amount = 100000.0, charge = 500.0, date = "2026-04-05"))
        val pfLoan = repo.saveLoan(Loan(cid = cust.id, ledger = "GL-PF-1", loanType = "PF", amount = 250000.0, charge = 500.0, date = "2026-04-12"))
        val staffPfLoan = repo.saveLoan(Loan(cid = cust.id, ledger = "GL-PF-S", loanType = "PF", amount = 50000.0, charge = 500.0, isBankStaff = true, date = "2026-03-10"))
        val legacyLoan = repo.saveLoan(Loan(cid = cust.id, ledger = "GL-LEG", loanType = "invalid", amount = 80000.0, charge = 500.0, date = "2026-04-18"))

        assertEquals("PA", paLoan.loanType)
        assertEquals("PF", pfLoan.loanType)
        assertEquals("", legacyLoan.loanType)

        val renewed = repo.renewLoan(
            oldLoanId = pfLoan.id,
            newLedger = "GL-PF-1R",
            newAmount = 260000.0,
            newDate = "2026-05-01",
            newRenewalDate = "2027-05-01",
            applyCharge = true,
            notes = "Renewed"
        )
        assertEquals("PF", renewed.loanType)

        val aprilBreakdown = BusinessLogic.calculateLoanTypeBreakdown(repo.loans.value, "2026-04-01", "2026-04-30")
        assertEquals(1, aprilBreakdown.pa.count)
        assertEquals(100000.0, aprilBreakdown.pa.loanAmount, 0.01)
        assertEquals(500.0, aprilBreakdown.pa.charges, 0.01)
        assertEquals(1, aprilBreakdown.pf.count)
        assertEquals(250000.0, aprilBreakdown.pf.loanAmount, 0.01)
        assertEquals(1, aprilBreakdown.untagged.count)

        val allTime = BusinessLogic.calculateLoanTypeBreakdown(repo.loans.value)
        assertEquals(3, allTime.pf.count) // pfLoan + staffPfLoan + renewed
        assertEquals(560000.0, allTime.pf.loanAmount, 0.01)
        assertEquals(1000.0, allTime.pf.charges, 0.01) // bank staff fee is 0

        val backupJson = repo.exportBackupJson()
        prefs.edit().clear().commit()
        val repo2 = GoldDeskRepository(context)
        val importRes = repo2.importBackupJson(backupJson)
        assertTrue(importRes.ok)
        assertEquals("PA", repo2.loans.value.find { it.id == paLoan.id }?.loanType)
        assertEquals("PF", repo2.loans.value.find { it.id == pfLoan.id }?.loanType)
        assertEquals("PF", repo2.loans.value.find { it.id == staffPfLoan.id }?.loanType)
        assertEquals("", repo2.loans.value.find { it.id == legacyLoan.id }?.loanType)
    }
}
