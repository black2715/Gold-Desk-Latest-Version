package com.example.security

import java.net.URI
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import kotlin.math.abs

object InputValidator {

    private val CONTROL_CHARS_REGEX = Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F\\u007F]")
    private val MULTI_SPACE_REGEX = Regex("[ \\t]{2,}")
    private val ISO_DATE_FORMATTER = DateTimeFormatter.ofPattern("uuuu-MM-dd")
        .withResolverStyle(ResolverStyle.STRICT)

    private val ALLOWED_GOLD_RATE_HOSTS = setOf(
        "digigoldloan.pnb.bank.in"
    )

    const val MIN_VALID_GOLD_RATE = 1000.0
    const val MAX_VALID_GOLD_RATE = 200000.0
    const val RATE_DEVIATION_THRESHOLD = 0.10

    fun sanitizeText(input: String, maxLength: Int = 200, allowNewlines: Boolean = false): String {
        val noControl = CONTROL_CHARS_REGEX.replace(input, "")
        val normalized = if (allowNewlines) {
            noControl.replace("\r\n", "\n").replace("\r", "\n")
        } else {
            noControl.replace(Regex("[\\r\\n]+"), " ")
        }
        val collapsed = MULTI_SPACE_REGEX.replace(normalized, " ").trim()
        return if (collapsed.length > maxLength) collapsed.take(maxLength) else collapsed
    }

    fun normalizeDigits(input: String): String = input.replace(Regex("\\D"), "")

    fun isValidMobile(mobile: String, required: Boolean): Boolean {
        val trimmed = mobile.trim()
        if (trimmed.isEmpty()) return !required
        var digits = normalizeDigits(trimmed)
        if (digits.length == 12 && digits.startsWith("91")) {
            digits = digits.substring(2)
        } else if (digits.length == 11 && digits.startsWith("0")) {
            digits = digits.substring(1)
        }
        return digits.length in 10..13 && !digits.all { it == '0' }
    }

    fun isValidOptionalAadhaar(aadhaar: String): Boolean {
        val trimmed = aadhaar.trim()
        if (trimmed.isEmpty()) return true
        val digits = normalizeDigits(trimmed)
        return digits.length == 12 && !digits.all { it == '0' }
    }

    fun isValidOptionalAge(age: String): Boolean {
        val trimmed = age.trim()
        if (trimmed.isEmpty()) return true
        val parsed = trimmed.toIntOrNull() ?: return false
        return parsed in 1..120
    }

    fun isValidIsoDate(dateStr: String): Boolean {
        val trimmed = dateStr.trim()
        if (trimmed.isEmpty()) return false
        return try {
            LocalDate.parse(trimmed, ISO_DATE_FORMATTER)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun validatePositiveAmount(value: Double?, maxAmount: Double = 100_000_000.0): Boolean =
        value != null && value.isFinite() && value > 0.0 && value <= maxAmount

    fun validateNonNegativeAmount(value: Double?, maxAmount: Double = 100_000_000.0): Boolean =
        value != null && value.isFinite() && value >= 0.0 && value <= maxAmount

    fun validateWeightText(weightText: String): Boolean {
        val trimmed = weightText.trim()
        if (trimmed.isEmpty()) return true
        val match = Regex("^([0-9]+(?:\\.[0-9]{1,4})?)\\s*(?:g|gm|gms|gram|grams)?$", RegexOption.IGNORE_CASE)
            .matchEntire(trimmed) ?: return false
        val num = match.groupValues[1].toDoubleOrNull() ?: return false
        return num > 0.0 && num <= 100_000.0
    }

    fun validateGoldRate(rate: Double?): Boolean =
        rate != null && rate.isFinite() && rate in MIN_VALID_GOLD_RATE..MAX_VALID_GOLD_RATE

    fun isRateDeviationAboveThreshold(
        fetchedRate: Double,
        lastSavedRate: Double,
        threshold: Double = RATE_DEVIATION_THRESHOLD
    ): Boolean {
        if (!validateGoldRate(fetchedRate) || !validateGoldRate(lastSavedRate)) return false
        return abs(fetchedRate - lastSavedRate) / lastSavedRate > threshold
    }

    fun isAllowedGoldRateUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty() || trimmed.length > 512) return false
        return try {
            val uri = URI(trimmed)
            val scheme = uri.scheme?.lowercase() ?: return false
            val host = uri.host?.lowercase() ?: return false
            if (scheme != "https") return false
            if (!uri.userInfo.isNullOrEmpty()) return false
            if (uri.port != -1 && uri.port != 443) return false
            host in ALLOWED_GOLD_RATE_HOSTS
        } catch (_: Exception) {
            false
        }
    }

    private val ALLOWED_WHATSAPP_HOSTS = setOf(
        "chat.whatsapp.com",
        "wa.me",
        "api.whatsapp.com"
    )

    fun isWhatsAppGroupUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty() || trimmed.length > 200) return false
        return try {
            val uri = URI(trimmed)
            val scheme = uri.scheme?.lowercase() ?: return false
            val host = uri.host?.lowercase() ?: return false
            if (scheme != "https" || host != "chat.whatsapp.com") return false
            if (!uri.userInfo.isNullOrEmpty()) return false
            if (uri.port != -1 && uri.port != 443) return false
            val path = uri.path ?: return false
            Regex("^/[A-Za-z0-9_-]{10,128}/?$").matches(path)
        } catch (_: Exception) {
            false
        }
    }

    fun isAllowedWhatsAppUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty() || trimmed.length > 200) return false
        return try {
            val uri = URI(trimmed)
            val scheme = uri.scheme?.lowercase() ?: return false
            val host = uri.host?.lowercase() ?: return false
            if (scheme != "https" || host !in ALLOWED_WHATSAPP_HOSTS) return false
            if (!uri.userInfo.isNullOrEmpty()) return false
            if (uri.port != -1 && uri.port != 443) return false
            if (host == "chat.whatsapp.com") {
                isWhatsAppGroupUrl(trimmed)
            } else {
                val path = uri.path.orEmpty()
                path.isNotBlank() && path != "/"
            }
        } catch (_: Exception) {
            false
        }
    }

    fun isValidWhatsappTarget(input: String, required: Boolean = false): Boolean {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return !required
        if (trimmed.length > 200) return false
        if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
            return isWhatsAppGroupUrl(trimmed) || isAllowedWhatsAppUrl(trimmed)
        }
        return isValidMobile(trimmed, true)
    }

    fun isAllowedExternalDriveUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty() || trimmed.length > 1024) return false
        return try {
            val uri = URI(trimmed)
            val scheme = uri.scheme?.lowercase() ?: return false
            val host = uri.host?.lowercase() ?: return false
            if (scheme != "https") return false
            if (!uri.userInfo.isNullOrEmpty()) return false
            host == "drive.google.com" || host == "docs.google.com"
        } catch (_: Exception) {
            false
        }
    }

    fun sanitizeErrorMessage(raw: String?, fallback: String): String {
        if (raw.isNullOrBlank()) return fallback
        var cleaned = raw
            .replace(Regex("https?://[^\\s)]+", RegexOption.IGNORE_CASE), "[external-endpoint]")
            .replace(Regex("\\bat\\s+[A-Za-z0-9_.$]+\\([^)]*\\)"), "")
            .replace(Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}"), "[account]")
            .trim()
        if (cleaned.contains("Exception") || cleaned.contains("Stack") || cleaned.length > 220) {
            return fallback
        }
        return cleaned.ifBlank { fallback }
    }
}
