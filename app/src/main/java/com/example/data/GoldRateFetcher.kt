package com.example.data

import com.example.model.GoldRateResult
import com.example.model.Settings
import com.example.security.InputValidator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URI
import java.time.Instant
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern
import kotlin.math.round

object GoldRateFetcher {

    private const val MAX_ATTEMPTS_PER_SOURCE = 2
    private const val MAX_REDIRECTS = 3

    private val client = OkHttpClient.Builder()
        .connectTimeout(9, TimeUnit.SECONDS)
        .readTimeout(9, TimeUnit.SECONDS)
        .callTimeout(12, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private val sources = listOf(
        "https://digigoldloan.pnb.bank.in/",
        "https://digigoldloan.pnb.bank.in/GoldLoan/Processor/CustomerLogin"
    )

    private val regex22K_1 = Pattern.compile(
        "22\\s*K\\s*:\\s*(?:&#8377;|&#x20B9;|&rupee;|₹|Rs\\.?)?\\s*([\\d,]+(?:\\.\\d+)?)\\s*/\\s*(?:gm|g|gram)",
        Pattern.CASE_INSENSITIVE
    )
    private val regex24K_1 = Pattern.compile(
        "24\\s*K\\s*:\\s*(?:&#8377;|&#x20B9;|&rupee;|₹|Rs\\.?)?\\s*([\\d,]+(?:\\.\\d+)?)\\s*/\\s*(?:gm|g|gram)",
        Pattern.CASE_INSENSITIVE
    )
    private val regex22K_2 = Pattern.compile(
        "22\\s*(?:carat|karat|ct|k)\\s*[=:\\-–]?\\s*(?:&#8377;|&#x20B9;|&rupee;|₹|Rs\\.?|INR)?\\s*([\\d,]+(?:\\.\\d{1,2})?)",
        Pattern.CASE_INSENSITIVE
    )
    private val regex916 = Pattern.compile(
        "Gold\\s*916[^>]*>[\\s\\r\\n]*([\\d,]+)",
        Pattern.CASE_INSENSITIVE
    )
    private val regex916Table = Pattern.compile(
        "Gold\\s*916[\\s\\S]{0,60}?<t[dh][^>]*>[\\s\\r\\n]*(?:&#8377;|₹|Rs\\.?)?\\s*([\\d,]+)",
        Pattern.CASE_INSENSITIVE
    )
    private val regex999 = Pattern.compile(
        "Gold\\s*999[^>]*>[\\s\\r\\n]*([\\d,]+)",
        Pattern.CASE_INSENSITIVE
    )
    private val regex999Table = Pattern.compile(
        "Gold\\s*999[\\s\\S]{0,60}?<t[dh][^>]*>[\\s\\r\\n]*(?:&#8377;|₹|Rs\\.?)?\\s*([\\d,]+)",
        Pattern.CASE_INSENSITIVE
    )

    fun parseHtml(html: String, sourceUrl: String): GoldRateResult? {
        if (html.isBlank()) return null

        var rate22 = 0.0
        var rate24 = 0.0

        val m22_1 = regex22K_1.matcher(html)
        if (m22_1.find()) {
            val raw = m22_1.group(1)?.replace(",", "") ?: ""
            rate22 = raw.toDoubleOrNull() ?: 0.0
        } else {
            val m22_2 = regex22K_2.matcher(html)
            if (m22_2.find()) {
                val raw = m22_2.group(1)?.replace(",", "") ?: ""
                rate22 = raw.toDoubleOrNull() ?: 0.0
            } else {
                val m916 = regex916.matcher(html)
                val m916Tbl = if (!m916.find()) regex916Table.matcher(html) else null
                val raw916 = when {
                    m916Tbl == null -> m916.group(1)
                    m916Tbl.find() -> m916Tbl.group(1)
                    else -> null
                }
                if (raw916 != null) {
                    var parsed = raw916.replace(",", "").toDoubleOrNull() ?: 0.0
                    if (parsed > 20000) parsed /= 10.0 // 10 grams to 1 gram
                    rate22 = parsed
                }
            }
        }

        val m24_1 = regex24K_1.matcher(html)
        if (m24_1.find()) {
            val raw = m24_1.group(1)?.replace(",", "") ?: ""
            rate24 = raw.toDoubleOrNull() ?: 0.0
        } else {
            val m999 = regex999.matcher(html)
            val m999Tbl = if (!m999.find()) regex999Table.matcher(html) else null
            val raw999 = when {
                m999Tbl == null -> m999.group(1)
                m999Tbl.find() -> m999Tbl.group(1)
                else -> null
            }
            if (raw999 != null) {
                var parsed = raw999.replace(",", "").toDoubleOrNull() ?: 0.0
                if (parsed > 20000) parsed /= 10.0
                rate24 = parsed
            }
        }

        if (InputValidator.validateGoldRate(rate22)) {
            val final22 = round(rate22)
            val final24 = if (InputValidator.validateGoldRate(rate24)) round(rate24) else round(final22 * 24.0 / 22.0)
            return GoldRateResult(
                ok = true,
                rate = final22,
                rate24 = final24,
                agriPercent = 85.0,
                nonAgriPercent = 68.0,
                nonAgriAbove5lPercent = 65.0,
                sourceUrl = sourceUrl,
                fetchedAt = Instant.now().toString()
            )
        }

        return null
    }

    fun parseJsonRate(jsonBody: String, defaultSource: String): GoldRateResult? {
        if (jsonBody.isBlank() || !jsonBody.trimStart().startsWith("{")) return null
        return try {
            val obj = org.json.JSONObject(jsonBody)
            val ok = obj.optBoolean("ok", true)
            val rate = obj.optDouble("rate", 0.0)
            if (ok && InputValidator.validateGoldRate(rate)) {
                val rate24 = obj.optDouble("rate24", round(rate * 24.0 / 22.0))
                val agriPct = obj.optDouble("agriPercent", 85.0).takeIf { it.isFinite() && it in 1.0..100.0 } ?: 85.0
                val nonAgriPct = obj.optDouble("nonAgriPercent", 68.0).takeIf { it.isFinite() && it in 1.0..100.0 } ?: 68.0
                val nonAgriAbove5lPct = obj.optDouble("nonAgriAbove5lPercent", 65.0).takeIf { it.isFinite() && it in 1.0..100.0 } ?: 65.0
                val rawSource = obj.optString("sourceUrl", defaultSource).ifBlank { defaultSource }
                val sourceUrl = if (InputValidator.isAllowedGoldRateUrl(rawSource)) rawSource else defaultSource
                val fetchedAt = obj.optString("fetchedAt", Instant.now().toString()).ifBlank { Instant.now().toString() }
                GoldRateResult(
                    ok = true,
                    rate = round(rate),
                    rate24 = if (InputValidator.validateGoldRate(rate24)) round(rate24) else round(rate * 24.0 / 22.0),
                    agriPercent = agriPct,
                    nonAgriPercent = nonAgriPct,
                    nonAgriAbove5lPercent = nonAgriAbove5lPct,
                    sourceUrl = sourceUrl,
                    fetchedAt = fetchedAt
                )
            } else null
        } catch (_: Exception) {
            null
        }
    }

    private fun executeAllowlistedGet(startUrl: String, userAgent: String, acceptHeader: String): Pair<String, String>? {
        var currentUrl = startUrl
        for (hop in 0..MAX_REDIRECTS) {
            if (!InputValidator.isAllowedGoldRateUrl(currentUrl)) {
                return null
            }
            val request = Request.Builder()
                .url(currentUrl)
                .header("User-Agent", userAgent)
                .header("Accept", acceptHeader)
                .header("Accept-Language", "en-US,en;q=0.9")
                .build()
            client.newCall(request).execute().use { response ->
                if (response.isRedirect) {
                    val location = response.header("Location")?.trim() ?: return null
                    val nextUrl = try {
                        URI(currentUrl).resolve(location).toString()
                    } catch (_: Exception) {
                        return null
                    }
                    if (!InputValidator.isAllowedGoldRateUrl(nextUrl)) {
                        return null
                    }
                    currentUrl = nextUrl
                    return@use
                }
                if (response.isSuccessful) {
                    val body = response.body?.string().orEmpty()
                    if (body.isNotBlank()) {
                        return currentUrl to body
                    }
                }
                return null
            }
        }
        return null
    }

    fun resolveWithLastKnownFallback(liveResult: GoldRateResult, settings: Settings): GoldRateResult {
        if (liveResult.ok && InputValidator.validateGoldRate(liveResult.rate)) {
            return liveResult
        }
        if (InputValidator.validateGoldRate(settings.rate)) {
            return GoldRateResult(
                ok = true,
                rate = settings.rate,
                rate24 = round(settings.rate * 24.0 / 22.0),
                agriPercent = if (settings.agriPercent > 0.0) settings.agriPercent else 85.0,
                nonAgriPercent = if (settings.nonAgriPercent > 0.0) settings.nonAgriPercent else 68.0,
                nonAgriAbove5lPercent = if (settings.nonAgriAbove5lPercent > 0.0) settings.nonAgriAbove5lPercent else 65.0,
                sourceUrl = settings.rateVia.ifBlank { "Last Saved Rate (Offline Fallback)" },
                fetchedAt = settings.rateFetchedAt.ifBlank { settings.updatedAt },
                error = liveResult.error,
                isFallbackLastKnown = true
            )
        }
        return liveResult
    }

    suspend fun fetchLiveGoldRate(customProxyUrl: String = ""): GoldRateResult = withContext(Dispatchers.IO) {
        val userAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36"

        val candidateUrls = buildList {
            val proxy = customProxyUrl.trim()
            if (proxy.isNotEmpty() && InputValidator.isAllowedGoldRateUrl(proxy) && proxy !in sources) {
                add(proxy)
            }
            addAll(sources)
        }

        for (url in candidateUrls) {
            for (attempt in 1..MAX_ATTEMPTS_PER_SOURCE) {
                try {
                    val accept = "text/html,application/xhtml+xml,application/xml;q=0.9,application/json;q=0.8,*/*;q=0.7"
                    val fetched = executeAllowlistedGet(url, userAgent, accept)
                    if (fetched != null) {
                        val (resolvedUrl, body) = fetched
                        parseJsonRate(body, resolvedUrl)?.let { return@withContext it }
                        parseHtml(body, resolvedUrl)?.let { return@withContext it }
                    }
                } catch (_: Exception) {
                    // Retry or try next allowlisted PNB endpoint
                }
                if (attempt < MAX_ATTEMPTS_PER_SOURCE) {
                    delay(450L)
                }
            }
        }

        GoldRateResult(
            ok = false,
            rate = 0.0,
            rate24 = 0.0,
            error = "Official PNB gold rate server could not be reached over HTTPS. Check internet or enter today’s 22K rate manually."
        )
    }
}
