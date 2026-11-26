package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.GoldDeskRepository
import com.example.data.GoldRateFetcher
import com.example.model.Customer
import com.example.model.GoldRateResult
import com.example.model.Settings
import com.example.security.InputValidator
import com.example.security.SecureStorage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SecurityHardeningTest {

    @Test
    fun `gold rate url allowlist accepts official PNB https only and blocks cors proxies and cleartext`() {
        assertTrue(InputValidator.isAllowedGoldRateUrl("https://digigoldloan.pnb.bank.in/"))
        assertTrue(InputValidator.isAllowedGoldRateUrl("https://digigoldloan.pnb.bank.in/GoldLoan/Processor/CustomerLogin"))

        assertFalse(InputValidator.isAllowedGoldRateUrl("http://digigoldloan.pnb.bank.in/"))
        assertFalse(InputValidator.isAllowedGoldRateUrl("https://corsproxy.io/?https://digigoldloan.pnb.bank.in/"))
        assertFalse(InputValidator.isAllowedGoldRateUrl("https://api.allorigins.win/raw?url=https://digigoldloan.pnb.bank.in/"))
        assertFalse(InputValidator.isAllowedGoldRateUrl("https://digigoldloan.pnb.bank.in.evil.com/"))
        assertFalse(InputValidator.isAllowedGoldRateUrl("https://user:pass@digigoldloan.pnb.bank.in/"))
        assertFalse(InputValidator.isAllowedGoldRateUrl("file:///etc/passwd"))
        assertFalse(InputValidator.isAllowedGoldRateUrl("javascript:alert(1)"))
    }

    @Test
    fun `external drive and whatsapp url allowlists permit only safe https destinations`() {
        assertTrue(InputValidator.isAllowedExternalDriveUrl("https://drive.google.com/file/d/abc/view"))
        assertTrue(InputValidator.isAllowedExternalDriveUrl("https://docs.google.com/document/d/abc"))

        assertFalse(InputValidator.isAllowedExternalDriveUrl("http://drive.google.com/file/d/abc/view"))
        assertFalse(InputValidator.isAllowedExternalDriveUrl("https://drive.google.com.evil.org/phish"))
        assertFalse(InputValidator.isAllowedExternalDriveUrl("javascript:alert(1)"))

        assertTrue(InputValidator.isWhatsAppGroupUrl("https://chat.whatsapp.com/AbCdEfGhIjKlMnOp"))
        assertFalse(InputValidator.isWhatsAppGroupUrl("http://chat.whatsapp.com/AbCdEfGhIjKlMnOp"))
        assertFalse(InputValidator.isWhatsAppGroupUrl("https://chat.whatsapp.com/"))
        assertFalse(InputValidator.isWhatsAppGroupUrl("https://chat.whatsapp.com.evil.com/AbCdEfGhIjKl"))
        assertFalse(InputValidator.isWhatsAppGroupUrl("https://user:pass@chat.whatsapp.com/AbCdEfGhIjKl"))

        assertTrue(InputValidator.isAllowedWhatsAppUrl("https://wa.me/919876543210"))
        assertTrue(InputValidator.isAllowedWhatsAppUrl("https://chat.whatsapp.com/AbCdEfGhIjKlMnOp"))
        assertFalse(InputValidator.isAllowedWhatsAppUrl("https://evil.example.org/group"))

        assertTrue(InputValidator.isValidWhatsappTarget("", required = false))
        assertTrue(InputValidator.isValidWhatsappTarget("9876543210"))
        assertTrue(InputValidator.isValidWhatsappTarget("https://chat.whatsapp.com/AbCdEfGhIjKlMnOp"))
        assertFalse(InputValidator.isValidWhatsappTarget("https://evil.example.org/group"))
        assertFalse(InputValidator.isValidWhatsappTarget("12345"))
    }

    @Test
    fun `gold rate range and 10 percent deviation validation`() {
        assertTrue(InputValidator.validateGoldRate(7450.0))
        assertTrue(InputValidator.validateGoldRate(12500.0))
        assertFalse(InputValidator.validateGoldRate(999.0))
        assertFalse(InputValidator.validateGoldRate(250000.0))
        assertFalse(InputValidator.validateGoldRate(Double.NaN))
        assertFalse(InputValidator.validateGoldRate(Double.POSITIVE_INFINITY))

        // Deviation threshold: >10% flags confirmation
        assertFalse(InputValidator.isRateDeviationAboveThreshold(7450.0, 7200.0)) // ~3.5%
        assertFalse(InputValidator.isRateDeviationAboveThreshold(7700.0, 7000.0)) // exactly 10%
        assertTrue(InputValidator.isRateDeviationAboveThreshold(7800.0, 7000.0))  // ~11.4%
        assertTrue(InputValidator.isRateDeviationAboveThreshold(6200.0, 7000.0))  // ~11.4% down
        // No previous saved rate (0.0) should not trigger deviation prompt
        assertFalse(InputValidator.isRateDeviationAboveThreshold(7450.0, 0.0))

        // parseHtml also rejects absurd values outside sane bounds
        assertNull(
            GoldRateFetcher.parseHtml(
                "<div>22 K : ₹ 950 / gm</div>",
                "https://digigoldloan.pnb.bank.in/"
            )
        )
        assertNull(
            GoldRateFetcher.parseHtml(
                "<div>22 K : ₹ 295000 / gm</div>",
                "https://digigoldloan.pnb.bank.in/"
            )
        )
    }

    @Test
    fun `gold rate last known fallback returns saved rate cleanly when live fetch fails`() {
        val failedLive = GoldRateResult(
            ok = false,
            rate = 0.0,
            rate24 = 0.0,
            error = "Official PNB gold rate server could not be reached over HTTPS."
        )
        val savedSettings = Settings(
            rate = 7580.0,
            agriPercent = 85.0,
            nonAgriPercent = 68.0,
            rateVia = "https://digigoldloan.pnb.bank.in/",
            rateFetchedAt = "2026-11-15T09:00:00Z"
        )
        val fallback = GoldRateFetcher.resolveWithLastKnownFallback(failedLive, savedSettings)
        assertTrue(fallback.ok)
        assertTrue(fallback.isFallbackLastKnown)
        assertEquals(7580.0, fallback.rate, 0.01)
        assertEquals("https://digigoldloan.pnb.bank.in/", fallback.sourceUrl)
        assertEquals("2026-11-15T09:00:00Z", fallback.fetchedAt)
    }

    @Test
    fun `secure storage encryption round-trip and repository encrypts at rest while displaying full customer data`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("golddesk_local_store_v1", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        File(context.filesDir, "golddesk_photos_v1.enc").delete()
        File(context.filesDir, "golddesk_photos_v1.json").delete()

        val plainPayload = """{"name":"Muthuvel Pandian","aadhaar":"123456789012","mobile":"9876543210"}"""
        val encrypted = SecureStorage.encryptString(plainPayload)
        assertTrue(encrypted.startsWith("GDENC1:"))
        assertFalse(encrypted.contains("123456789012"))
        assertFalse(encrypted.contains("Muthuvel"))
        assertEquals(plainPayload, SecureStorage.decryptString(encrypted))

        // Save customer via repository and inspect raw persistence on disk
        val repo = GoldDeskRepository(context)
        val saved = repo.saveCustomer(
            Customer(
                name = "Sivakumar Natarajan",
                mobile = "9876543210",
                altMobile = "9123456789",
                address = "42 Bharathi Road, Cuddalore",
                aadhaar = "987654321098",
                account = "01040099887766",
                bankCustomerId = "CIF998877"
            )
        )

        // Displayed / StateFlow values remain 100% unmasked
        val liveCustomer = repo.customers.value.first { it.id == saved.id }
        assertEquals("Sivakumar Natarajan", liveCustomer.name)
        assertEquals("9876543210", liveCustomer.mobile)
        assertEquals("987654321098", liveCustomer.aadhaar)
        assertEquals("01040099887766", liveCustomer.account)

        // Raw SharedPreferences on disk must be encrypted (no plaintext Aadhaar / phone / name)
        val rawStoredCustomers = prefs.getString("customers", "") ?: ""
        assertTrue(rawStoredCustomers.startsWith("GDENC1:"))
        assertFalse(rawStoredCustomers.contains("987654321098"))
        assertFalse(rawStoredCustomers.contains("Sivakumar"))
        assertFalse(rawStoredCustomers.contains("01040099887766"))

        // Reload in fresh repository instance and verify transparent decryption without masking
        val repoReloaded = GoldDeskRepository(context)
        val reloadedCustomer = repoReloaded.customers.value.firstOrNull { it.id == saved.id }
        assertNotNull(reloadedCustomer)
        assertEquals("Sivakumar Natarajan", reloadedCustomer!!.name)
        assertEquals("987654321098", reloadedCustomer.aadhaar)
        assertEquals("01040099887766", reloadedCustomer.account)
        assertEquals("42 Bharathi Road, Cuddalore", reloadedCustomer.address)
    }

    @Test
    fun `legacy plaintext preferences migrate transparently to encrypted storage`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("golddesk_local_store_v1", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()

        val legacyCustomersJson = """[{"id":"cust-legacy","name":"Lakshmi Narayanan","mobile":"9876501234","address":"Neyveli","aadhaar":"445566778899"}]"""
        prefs.edit().putString("customers", legacyCustomersJson).commit()

        val repo = GoldDeskRepository(context)
        val migratedCustomer = repo.customers.value.firstOrNull { it.id == "cust-legacy" }
        assertNotNull(migratedCustomer)
        assertEquals("445566778899", migratedCustomer!!.aadhaar)

        // After load + migration, raw SharedPreferences value is encrypted
        val afterMigrationRaw = prefs.getString("customers", "") ?: ""
        assertNotEquals(legacyCustomersJson, afterMigrationRaw)
        assertTrue(afterMigrationRaw.startsWith("GDENC1:"))
        assertFalse(afterMigrationRaw.contains("445566778899"))
    }

    @Test
    fun `input validator enforces mobile, aadhaar, weight, iso date, and scrubs internal URLs from errors`() {
        assertTrue(InputValidator.isValidMobile("9876543210", required = true))
        assertTrue(InputValidator.isValidMobile("+91 9876543210", required = true))
        assertFalse(InputValidator.isValidMobile("12345", required = true))
        assertTrue(InputValidator.isValidMobile("", required = false))

        assertTrue(InputValidator.isValidOptionalAadhaar(""))
        assertTrue(InputValidator.isValidOptionalAadhaar("1234 5678 9012"))
        assertFalse(InputValidator.isValidOptionalAadhaar("123456"))

        assertTrue(InputValidator.isValidIsoDate("2026-11-15"))
        assertFalse(InputValidator.isValidIsoDate("2026-02-30"))
        assertFalse(InputValidator.isValidIsoDate("15/11/2026"))

        assertTrue(InputValidator.validateWeightText("24.500 g"))
        assertFalse(InputValidator.validateWeightText("-5 g"))
        assertFalse(InputValidator.validateWeightText("abc"))

        val sanitizedErr = InputValidator.sanitizeErrorMessage(
            "Failed connecting to https://internal.example.local/api for user owner@bank.in",
            "Request failed."
        )
        assertFalse(sanitizedErr.contains("internal.example.local"))
        assertFalse(sanitizedErr.contains("owner@bank.in"))
    }
}
