package com.example.ui.screens

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.GoldRateFetcher
import com.example.data.PosterGenerator
import com.example.model.BusinessLogic
import com.example.model.GoldRateResult
import com.example.model.Settings
import com.example.security.InputValidator
import com.example.ui.components.GoldDeskAlertDialog
import com.example.ui.theme.*
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun GoldRateScreen(
    settings: Settings,
    onSaveSettings: (Settings) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val latestSettings by rememberUpdatedState(settings)

    var currentRateStr by remember {
        mutableStateOf(formatRateInput(settings.rate))
    }
    LaunchedEffect(settings.rate) {
        val parsed = currentRateStr.toDoubleOrNull()
        if (settings.rate > 0 && parsed != settings.rate) {
            currentRateStr = formatRateInput(settings.rate)
        } else if (settings.rate <= 0 && currentRateStr.isNotEmpty() && parsed != null) {
            currentRateStr = ""
        }
    }

    var agriPctStr by remember {
        mutableStateOf(formatPctInput(settings.agriPercent))
    }
    LaunchedEffect(settings.agriPercent) {
        val parsed = agriPctStr.toDoubleOrNull()
        if (parsed != settings.agriPercent) {
            agriPctStr = formatPctInput(settings.agriPercent)
        }
    }

    var nonAgriPctStr by remember {
        mutableStateOf(formatPctInput(settings.nonAgriPercent))
    }
    LaunchedEffect(settings.nonAgriPercent) {
        val parsed = nonAgriPctStr.toDoubleOrNull()
        if (parsed != settings.nonAgriPercent) {
            nonAgriPctStr = formatPctInput(settings.nonAgriPercent)
        }
    }

    var roundingMode by remember(settings.rateRounding) {
        mutableStateOf(normalizeRateRoundingMode(settings.rateRounding))
    }

    var isFetching by remember { mutableStateOf(false) }
    var fetchStatus by remember { mutableStateOf("") }
    var isFetchError by remember { mutableStateOf(false) }
    var manualRateError by remember { mutableStateOf("") }
    var pendingRateConfirmation by remember { mutableStateOf<Pair<GoldRateResult, Double>?>(null) }
    var downloadMessage by remember { mutableStateOf("") }
    var posterBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var isGeneratingPoster by remember { mutableStateOf(false) }

    val posterDate = remember { BusinessLogic.getEffectiveRateDate() }
    val dottedPosterDate = remember(posterDate) {
        val p = posterDate.split("-")
        if (p.size == 3) "${p[2]}.${p[1]}.${p[0]}" else posterDate
    }

    val rawRate = currentRateStr.toDoubleOrNull() ?: 0.0
    val agriPct = agriPctStr.toDoubleOrNull() ?: 85.0
    val nonAgriPct = nonAgriPctStr.toDoubleOrNull() ?: 68.0

    val roundedRate = remember(rawRate, roundingMode) {
        BusinessLogic.roundByMode(rawRate, roundingMode)
    }
    val agriVal = remember(roundedRate, agriPct, roundingMode) {
        BusinessLogic.roundByMode(roundedRate * agriPct / 100.0, roundingMode)
    }
    val nonAgriVal = remember(roundedRate, nonAgriPct, roundingMode) {
        BusinessLogic.roundByMode(roundedRate * nonAgriPct / 100.0, roundingMode)
    }

    val formattedFetchedAt = remember(settings.rateFetchedAt) {
        if (settings.rateFetchedAt.isBlank()) ""
        else try {
            val fmt = DateTimeFormatter.ofPattern("dd/MM/yyyy hh:mm a").withZone(ZoneId.systemDefault())
            fmt.format(Instant.parse(settings.rateFetchedAt))
        } catch (_: Exception) {
            settings.rateFetchedAt
        }
    }

    LaunchedEffect(roundedRate, agriPct, nonAgriPct, roundingMode, posterDate) {
        isGeneratingPoster = true
        try {
            val bmp = PosterGenerator.generateRatePoster(
                context = context,
                date = posterDate,
                rate22k = roundedRate,
                agriPct = agriPct,
                nonAgriPct = nonAgriPct,
                agriVal = agriVal,
                nonAgriVal = nonAgriVal,
                roundingMode = roundingMode
            )
            posterBitmap = bmp
        } catch (_: Exception) {
        } finally {
            isGeneratingPoster = false
        }
    }

    fun applyFetchedRate(result: GoldRateResult, appliedRate: Double) {
        val activeRounding = normalizeRateRoundingMode(roundingMode.ifBlank { latestSettings.rateRounding })
        roundingMode = activeRounding
        currentRateStr = formatRateInput(appliedRate)
        agriPctStr = formatPctInput(result.agriPercent)
        nonAgriPctStr = formatPctInput(result.nonAgriPercent)
        manualRateError = ""
        fetchStatus = "Live 22K rate fetched: ₹${BusinessLogic.formatInrNumberOnly(appliedRate)}/gm (source: ${result.sourceUrl})"
        isFetchError = false
        onSaveSettings(
            latestSettings.copy(
                rate = appliedRate,
                rateRounding = activeRounding,
                agriPercent = result.agriPercent,
                nonAgriPercent = result.nonAgriPercent,
                rateFetchedAt = result.fetchedAt,
                rateVia = result.sourceUrl,
                rateSavedFor = posterDate
            )
        )
    }

    if (pendingRateConfirmation != null) {
        val (candidateResult, appliedCandidateRate) = pendingRateConfirmation!!
        val previousRate = latestSettings.rate
        val pctChange = if (previousRate > 0) {
            ((abs(appliedCandidateRate - previousRate) / previousRate) * 100.0).roundToInt()
        } else 0
        GoldDeskAlertDialog(
            onDismissRequest = { pendingRateConfirmation = null },
            title = {
                Text(
                    "Confirm Unusual Gold Rate Change (>10%)",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = Navy900
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "The newly fetched PNB 22K rate differs by approximately $pctChange% from your last saved rate.",
                        fontSize = 12.sp,
                        color = Slate600
                    )
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Amber50,
                        border = BorderStroke(1.dp, Gold400.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Previous Rate: ₹${BusinessLogic.formatInrNumberOnly(previousRate)}/gm", fontSize = 11.sp, color = Navy800)
                            Text("Fetched Rate: ₹${BusinessLogic.formatInrNumberOnly(appliedCandidateRate)}/gm", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Gold700)
                            Text("Source: ${candidateResult.sourceUrl}", fontSize = 10.sp, color = Slate600)
                        }
                    }
                    Text(
                        "Apply only if you have verified today’s official PNB gold rate.",
                        fontSize = 11.sp,
                        color = Slate500
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingRateConfirmation = null
                        applyFetchedRate(candidateResult, appliedCandidateRate)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Navy900),
                    modifier = Modifier.testTag("confirm_rate_deviation_button")
                ) {
                    Text("Apply Rate", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        pendingRateConfirmation = null
                        fetchStatus = "Kept previous saved rate (₹${BusinessLogic.formatInrNumberOnly(previousRate)}/gm)."
                        isFetchError = false
                    }
                ) {
                    Text("Keep Previous", color = Slate600)
                }
            }
        )
    }

    val performFetch = {
        scope.launch {
            isFetching = true
            isFetchError = false
            fetchStatus = "Connecting directly to official PNB server (https://digigoldloan.pnb.bank.in)..."
            val proxyAtStart = latestSettings.rateProxy
            val result = GoldRateFetcher.fetchLiveGoldRate(proxyAtStart)
            isFetching = false
            if (result.ok) {
                val activeRounding = normalizeRateRoundingMode(roundingMode.ifBlank { latestSettings.rateRounding })
                val appliedRate = BusinessLogic.roundByMode(result.rate, activeRounding)
                if (InputValidator.isRateDeviationAboveThreshold(appliedRate, latestSettings.rate)) {
                    pendingRateConfirmation = result to appliedRate
                    isFetchError = true
                    fetchStatus = "Fetched rate ₹${BusinessLogic.formatInrNumberOnly(appliedRate)}/gm differs by >10% from last saved rate. Confirmation required."
                } else {
                    applyFetchedRate(result, appliedRate)
                }
            } else {
                val fallback = GoldRateFetcher.resolveWithLastKnownFallback(result, latestSettings)
                isFetchError = true
                fetchStatus = if (fallback.ok && fallback.isFallbackLastKnown) {
                    "${result.error ?: "Official PNB server unreachable."} Using last known rate: ₹${BusinessLogic.formatInrNumberOnly(fallback.rate)}/gm (source: ${fallback.sourceUrl})."
                } else {
                    result.error ?: "Auto-fetch unavailable. Please enter today’s 22K rate manually below."
                }
            }
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Top Header + Refresh Action (UP)
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("DAILY GOLD RATE", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Teal600, letterSpacing = 1.sp)
                    Text("Gold Rate Card", fontSize = 22.sp, fontWeight = FontWeight.Black, color = Navy800)
                    Text(
                        "Poster Date: $dottedPosterDate (auto-switches after 7:00 PM)",
                        fontSize = 11.sp,
                        color = MutedText
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                Button(
                    onClick = { performFetch() },
                    enabled = !isFetching,
                    colors = ButtonDefaults.buttonColors(containerColor = Teal600),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier.heightIn(min = 48.dp).testTag("fetch_rate_button")
                ) {
                    if (isFetching) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), color = Color.White, strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Default.Refresh, contentDescription = "Fetch", modifier = Modifier.size(16.dp))
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (isFetching) "Fetching..." else "Refresh from PNB", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        if (fetchStatus.isNotBlank()) {
            item {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (isFetching) Blue50 else if (isFetchError) Rose50 else Teal50,
                    border = BorderStroke(1.dp, if (isFetchError) Rose500.copy(alpha = 0.3f) else Teal500.copy(alpha = 0.3f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = fetchStatus,
                        fontSize = 11.sp,
                        color = if (isFetchError) Rose600 else Teal600,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }
        }

        // Gold Rate Banner Card Preview (UP — above settings)
        item {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .border(1.dp, CardBorder, RoundedCornerShape(16.dp))
                    .testTag("gold_rate_banner_card"),
                color = Color.White
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (isGeneratingPoster) {
                        Box(modifier = Modifier.height(220.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = Navy900)
                        }
                    } else if (posterBitmap != null) {
                        Image(
                            bitmap = posterBitmap!!.asImageBitmap(),
                            contentDescription = "PNB 22K Gold Rate Poster",
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 440.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .border(1.dp, CardBorder, RoundedCornerShape(12.dp))
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(180.dp)
                                .background(Slate100, RoundedCornerShape(12.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("Rendering PNB Poster...", color = Slate400, fontSize = 12.sp)
                        }
                    }

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                val bmp = posterBitmap
                                if (bmp != null) {
                                    scope.launch {
                                        val ok = PosterGenerator.saveBitmapToDownloads(context, bmp, "PNB-Gold-Loan-Rates-$posterDate.png")
                                        downloadMessage = if (ok) "Saved PNG to Downloads/GoldDesk" else "Download failed"
                                    }
                                }
                            },
                            enabled = posterBitmap != null,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        ) {
                            Text("↓ Download Image", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Navy800)
                        }

                        Button(
                            onClick = {
                                val bmp = posterBitmap
                                if (bmp != null) {
                                    scope.launch {
                                        val uri = PosterGenerator.saveBitmapToCache(context, bmp, "PNB-Gold-Loan-Rates-$posterDate.png")
                                        PosterGenerator.shareImageOnly(
                                            context = context,
                                            uri = uri,
                                            title = "PNB Gold Loan Rates Poster",
                                            targetMobile = latestSettings.rateWhatsapp
                                        )
                                    }
                                }
                            },
                            enabled = posterBitmap != null,
                            colors = ButtonDefaults.buttonColors(containerColor = Emerald600),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("share_poster_button")
                        ) {
                            Icon(Icons.Default.Share, contentDescription = "Share on WhatsApp", modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Share on WhatsApp", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    if (downloadMessage.isNotBlank()) {
                        Text(downloadMessage, fontSize = 10.sp, color = Emerald600, fontWeight = FontWeight.SemiBold)
                    }

                    Text(
                        "Poster Resolution: 1086 × 1448 px PNG (Lining Figures & Tamil Font)",
                        fontSize = 10.sp,
                        color = MutedText
                    )
                }
            }
        }

        // All Other Settings & Calculations Card (DOWN — below the banner)
        item {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .border(1.dp, CardBorder, RoundedCornerShape(16.dp))
                    .testTag("gold_rate_settings_card"),
                color = Color.White
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column {
                        Text("Rate Settings & Calculations", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Navy800)
                        Text(
                            "Configure manual 22K rate, persistent rounding option, advance % and WhatsApp target.",
                            fontSize = 10.sp,
                            color = MutedText
                        )
                    }

                    HorizontalDivider(color = CardBorder)

                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Slate50,
                        border = BorderStroke(1.dp, CardBorder),
                        modifier = Modifier.fillMaxWidth().testTag("rate_source_metadata_card")
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                "Rate Source: ${settings.rateVia.ifBlank { "Manual Entry / Not yet fetched" }}",
                                fontSize = 10.sp,
                                color = Navy800,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                "Last Fetched Time: ${formattedFetchedAt.ifBlank { "Not yet fetched" }}",
                                fontSize = 10.sp,
                                color = Slate500
                            )
                        }
                    }

                    OutlinedTextField(
                        value = currentRateStr,
                        onValueChange = { input ->
                            currentRateStr = input
                            val trimmed = input.trim()
                            if (trimmed.isEmpty()) {
                                manualRateError = ""
                                return@OutlinedTextField
                            }
                            val v = trimmed.toDoubleOrNull()
                            if (!InputValidator.validateGoldRate(v)) {
                                manualRateError = "Enter a valid numeric 22K rate between ₹${InputValidator.MIN_VALID_GOLD_RATE.toInt()} and ₹${InputValidator.MAX_VALID_GOLD_RATE.toInt()}/gm."
                            } else {
                                manualRateError = ""
                                val validRate = v!!
                                val activeRounding = normalizeRateRoundingMode(roundingMode)
                                onSaveSettings(
                                    latestSettings.copy(
                                        rate = validRate,
                                        rateRounding = activeRounding,
                                        agriPercent = agriPct,
                                        nonAgriPercent = nonAgriPct,
                                        rateVia = "Manual Entry",
                                        rateFetchedAt = Instant.now().toString(),
                                        rateSavedFor = posterDate
                                    )
                                )
                            }
                        },
                        isError = manualRateError.isNotBlank(),
                        supportingText = if (manualRateError.isNotBlank()) {
                            { Text(manualRateError, color = Rose600, fontSize = 10.sp) }
                        } else null,
                        label = { Text("Market Rate per Gram (₹) — 22 Karat *") },
                        prefix = { Text("₹ ", fontWeight = FontWeight.Bold) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth().testTag("gold_rate_input"),
                        shape = RoundedCornerShape(10.dp)
                    )

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Gold Rate Rounding Option (Saved Until Changed)", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Navy800)
                        val roundingOptions = listOf(
                            Triple("up", "Round Up", "Ceil"),
                            Triple("down", "Round Down", "Floor"),
                            Triple("nearest", "Nearest Integer", "Standard"),
                            Triple("truncate", "Remove Decimal", "Truncate")
                        )
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            roundingOptions.take(2).forEach { (mode, label, desc) ->
                                RoundingOptionTile(
                                    label = label,
                                    desc = desc,
                                    selected = roundingMode == mode,
                                    onClick = {
                                        roundingMode = mode
                                        val r = if (rawRate > 0) BusinessLogic.roundByMode(rawRate, mode) else latestSettings.rate
                                        if (r > 0) currentRateStr = formatRateInput(r)
                                        onSaveSettings(
                                            latestSettings.copy(
                                                rate = r,
                                                rateRounding = mode,
                                                agriPercent = agriPct,
                                                nonAgriPercent = nonAgriPct,
                                                rateSavedFor = if (r > 0) posterDate else latestSettings.rateSavedFor
                                            )
                                        )
                                    },
                                    modifier = Modifier.weight(1f).testTag("rounding_option_$mode")
                                )
                            }
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            roundingOptions.drop(2).forEach { (mode, label, desc) ->
                                RoundingOptionTile(
                                    label = label,
                                    desc = desc,
                                    selected = roundingMode == mode,
                                    onClick = {
                                        roundingMode = mode
                                        val r = if (rawRate > 0) BusinessLogic.roundByMode(rawRate, mode) else latestSettings.rate
                                        if (r > 0) currentRateStr = formatRateInput(r)
                                        onSaveSettings(
                                            latestSettings.copy(
                                                rate = r,
                                                rateRounding = mode,
                                                agriPercent = agriPct,
                                                nonAgriPercent = nonAgriPct,
                                                rateSavedFor = if (r > 0) posterDate else latestSettings.rateSavedFor
                                            )
                                        )
                                    },
                                    modifier = Modifier.weight(1f).testTag("rounding_option_$mode")
                                )
                            }
                        }
                    }

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = agriPctStr,
                            onValueChange = { input ->
                                agriPctStr = input
                                input.toDoubleOrNull()?.let { v ->
                                    if (v in 1.0..100.0) {
                                        onSaveSettings(
                                            latestSettings.copy(
                                                agriPercent = v,
                                                rateRounding = normalizeRateRoundingMode(roundingMode)
                                            )
                                        )
                                    }
                                }
                            },
                            label = { Text("Agri Advance (%)") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp)
                        )
                        OutlinedTextField(
                            value = nonAgriPctStr,
                            onValueChange = { input ->
                                nonAgriPctStr = input
                                input.toDoubleOrNull()?.let { v ->
                                    if (v in 1.0..100.0) {
                                        onSaveSettings(
                                            latestSettings.copy(
                                                nonAgriPercent = v,
                                                rateRounding = normalizeRateRoundingMode(roundingMode)
                                            )
                                        )
                                    }
                                }
                            },
                            label = { Text("Non-Agri Advance (%)") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp)
                        )
                    }

                    // Advance per Gram Summary Rows
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Slate50,
                        border = BorderStroke(1.dp, CardBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Agri Advance per Gram (${formatPctInput(agriPct)}%):", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Navy800)
                            Text("₹ ${BusinessLogic.formatInrNumberOnly(agriVal)}/-", fontSize = 15.sp, fontWeight = FontWeight.Black, color = Navy900)
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Slate50,
                        border = BorderStroke(1.dp, CardBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Non-Agri Advance per Gram (${formatPctInput(nonAgriPct)}%):", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Navy800)
                            Text("₹ ${BusinessLogic.formatInrNumberOnly(nonAgriVal)}/-", fontSize = 15.sp, fontWeight = FontWeight.Black, color = Navy900)
                        }
                    }

                    // Settings WhatsApp Target
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Amber50,
                        border = BorderStroke(1.dp, Gold400.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row {
                                Text("Settings WhatsApp Target: ", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Gold700)
                                Text(
                                    text = settings.rateWhatsapp.ifBlank { "No number saved in Settings" },
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (settings.rateWhatsapp.isNotBlank()) Navy800 else Gold600
                                )
                            }
                            Text(
                                text = "Share on WhatsApp sends ONLY the generated PNG poster image to WhatsApp (no text caption).",
                                fontSize = 10.sp,
                                color = Slate600
                            )
                        }
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(60.dp)) }
    }
}

@Composable
private fun RoundingOptionTile(
    label: String,
    desc: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .border(1.dp, if (selected) Navy900 else CardBorder, RoundedCornerShape(10.dp)),
        color = if (selected) Navy900 else Slate50
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Text(label, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = if (selected) Color.White else Navy800)
            Text(desc, fontSize = 9.sp, color = if (selected) Slate300 else Slate400)
        }
    }
}

private fun normalizeRateRoundingMode(mode: String?): String {
    return when (mode?.trim()?.lowercase()) {
        "up", "down", "nearest", "truncate" -> mode.trim().lowercase()
        else -> "nearest"
    }
}

private fun formatRateInput(value: Double): String {
    if (value <= 0) return ""
    return if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()
}

private fun formatPctInput(value: Double): String {
    return if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()
}
