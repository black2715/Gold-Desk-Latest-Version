package com.example.ui.screens

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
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

    var nonAgriAbove5lPctStr by remember {
        mutableStateOf(formatPctInput(settings.nonAgriAbove5lPercent))
    }
    LaunchedEffect(settings.nonAgriAbove5lPercent) {
        val parsed = nonAgriAbove5lPctStr.toDoubleOrNull()
        if (parsed != settings.nonAgriAbove5lPercent) {
            nonAgriAbove5lPctStr = formatPctInput(settings.nonAgriAbove5lPercent)
        }
    }

    var roundingMode by remember(settings.rateRounding) {
        mutableStateOf(normalizeRateRoundingMode(settings.rateRounding))
    }

    var isFetching by remember { mutableStateOf(false) }
    var fetchStatus by remember { mutableStateOf("") }
    var isFetchError by remember { mutableStateOf(false) }
    var manualRateError by remember { mutableStateOf("") }
    var rateSaveFeedback by remember { mutableStateOf("") }
    var isRateSaveError by remember { mutableStateOf(false) }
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
    val nonAgriAbove5lPct = nonAgriAbove5lPctStr.toDoubleOrNull() ?: 65.0

    val roundedRate = remember(rawRate, roundingMode) {
        BusinessLogic.roundByMode(rawRate, roundingMode)
    }
    val agriVal = remember(roundedRate, agriPct, roundingMode) {
        BusinessLogic.roundByMode(roundedRate * agriPct / 100.0, roundingMode)
    }
    val nonAgriVal = remember(roundedRate, nonAgriPct, roundingMode) {
        BusinessLogic.roundByMode(roundedRate * nonAgriPct / 100.0, roundingMode)
    }
    val nonAgriAbove5lVal = remember(roundedRate, nonAgriAbove5lPct, roundingMode) {
        BusinessLogic.roundByMode(roundedRate * nonAgriAbove5lPct / 100.0, roundingMode)
    }

    val savedRounding = normalizeRateRoundingMode(settings.rateRounding)
    val trimmedRateInput = currentRateStr.trim()
    val parsedRateInput = trimmedRateInput.toDoubleOrNull()
    val parsedAgriInput = agriPctStr.trim().toDoubleOrNull()
    val parsedNonAgriInput = nonAgriPctStr.trim().toDoubleOrNull()
    val parsedNonAgriAbove5lInput = nonAgriAbove5lPctStr.trim().toDoubleOrNull()
    val hasUnsavedChanges =
        roundingMode != savedRounding ||
        (trimmedRateInput.isEmpty() && settings.rate > 0) ||
        (parsedRateInput != null && abs(parsedRateInput - settings.rate) > 0.001) ||
        (parsedAgriInput != null && abs(parsedAgriInput - settings.agriPercent) > 0.001) ||
        (parsedNonAgriInput != null && abs(parsedNonAgriInput - settings.nonAgriPercent) > 0.001) ||
        (parsedNonAgriAbove5lInput != null && abs(parsedNonAgriAbove5lInput - settings.nonAgriAbove5lPercent) > 0.001)

    val formattedFetchedAt = remember(settings.rateFetchedAt) {
        if (settings.rateFetchedAt.isBlank()) ""
        else try {
            val fmt = DateTimeFormatter.ofPattern("dd/MM/yyyy hh:mm a").withZone(ZoneId.systemDefault())
            fmt.format(Instant.parse(settings.rateFetchedAt))
        } catch (_: Exception) {
            settings.rateFetchedAt
        }
    }

    LaunchedEffect(roundedRate, agriPct, nonAgriPct, nonAgriAbove5lPct, roundingMode, posterDate) {
        if (posterBitmap != null) {
            kotlinx.coroutines.delay(140)
        }
        isGeneratingPoster = true
        try {
            val bmp = PosterGenerator.generateRatePoster(
                context = context,
                date = posterDate,
                rate22k = roundedRate,
                agriPct = agriPct,
                nonAgriPct = nonAgriPct,
                nonAgriAbove5lPct = nonAgriAbove5lPct,
                agriVal = agriVal,
                nonAgriVal = nonAgriVal,
                nonAgriAbove5lVal = nonAgriAbove5lVal,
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
        val keepAgriPct = if (latestSettings.agriPercent > 0) latestSettings.agriPercent else result.agriPercent
        val keepNonAgriPct = if (latestSettings.nonAgriPercent > 0) latestSettings.nonAgriPercent else result.nonAgriPercent
        val keepNonAgriAbove5lPct = if (latestSettings.nonAgriAbove5lPercent > 0) latestSettings.nonAgriAbove5lPercent else result.nonAgriAbove5lPercent
        roundingMode = activeRounding
        currentRateStr = formatRateInput(appliedRate)
        agriPctStr = formatPctInput(keepAgriPct)
        nonAgriPctStr = formatPctInput(keepNonAgriPct)
        nonAgriAbove5lPctStr = formatPctInput(keepNonAgriAbove5lPct)
        manualRateError = ""
        rateSaveFeedback = ""
        isRateSaveError = false
        fetchStatus = "Live 22K rate fetched: ₹${BusinessLogic.formatInrNumberOnly(appliedRate)}/gm (source: ${result.sourceUrl})"
        isFetchError = false
        onSaveSettings(
            latestSettings.copy(
                rate = appliedRate,
                rateRounding = activeRounding,
                agriPercent = keepAgriPct,
                nonAgriPercent = keepNonAgriPct,
                nonAgriAbove5lPercent = keepNonAgriAbove5lPct,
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

    val listState = rememberLazyListState()

    LazyColumn(
        state = listState,
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Top Header + Refresh Action (UP)
        item {
            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("DAILY GOLD RATE", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Teal600, letterSpacing = 1.sp)
                        Text("Gold Rate Card", fontSize = 22.sp, fontWeight = FontWeight.Black, color = Navy800)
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

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Slate50,
                    border = BorderStroke(1.dp, CardBorder),
                    modifier = Modifier.fillMaxWidth().testTag("gold_rate_date_bar")
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Poster Date: $dottedPosterDate",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = Navy800
                        )
                        Text(
                            "Auto-switches 7:00 PM",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            color = MutedText
                        )
                    }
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
                    .testTag("gold_rate_banner_card"),
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, CardBorder),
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
                    .testTag("gold_rate_settings_card"),
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, CardBorder),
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
                            rateSaveFeedback = ""
                            val trimmed = input.trim()
                            if (trimmed.isEmpty()) {
                                manualRateError = ""
                                return@OutlinedTextField
                            }
                            val v = trimmed.toDoubleOrNull()
                            manualRateError = if (!InputValidator.validateGoldRate(v)) {
                                "Enter a valid numeric 22K rate between ₹${InputValidator.MIN_VALID_GOLD_RATE.toInt()} and ₹${InputValidator.MAX_VALID_GOLD_RATE.toInt()}/gm."
                            } else {
                                ""
                            }
                        },
                        isError = manualRateError.isNotBlank(),
                        supportingText = if (manualRateError.isNotBlank()) {
                            { Text(manualRateError, color = Rose600, fontSize = 10.sp) }
                        } else null,
                        label = { Text("Market Rate per Gram (₹) — 22 Karat *") },
                        prefix = { Text("₹ ", fontWeight = FontWeight.Bold) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, autoCorrectEnabled = false),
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
                                        rateSaveFeedback = ""
                                        val r = if (rawRate > 0) BusinessLogic.roundByMode(rawRate, mode) else latestSettings.rate
                                        if (r > 0) currentRateStr = formatRateInput(r)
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
                                        rateSaveFeedback = ""
                                        val r = if (rawRate > 0) BusinessLogic.roundByMode(rawRate, mode) else latestSettings.rate
                                        if (r > 0) currentRateStr = formatRateInput(r)
                                    },
                                    modifier = Modifier.weight(1f).testTag("rounding_option_$mode")
                                )
                            }
                        }
                    }

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(
                            value = agriPctStr,
                            onValueChange = { input ->
                                agriPctStr = input
                                rateSaveFeedback = ""
                            },
                            label = { Text("Agri (%)", fontSize = 11.sp) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, autoCorrectEnabled = false),
                            modifier = Modifier.weight(1f).testTag("gold_rate_agri_pct_input"),
                            shape = RoundedCornerShape(10.dp)
                        )
                        OutlinedTextField(
                            value = nonAgriPctStr,
                            onValueChange = { input ->
                                nonAgriPctStr = input
                                rateSaveFeedback = ""
                            },
                            label = { Text("Non-Agri ≤5L (%)", fontSize = 11.sp) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, autoCorrectEnabled = false),
                            modifier = Modifier.weight(1f).testTag("gold_rate_non_agri_pct_input"),
                            shape = RoundedCornerShape(10.dp)
                        )
                        OutlinedTextField(
                            value = nonAgriAbove5lPctStr,
                            onValueChange = { input ->
                                nonAgriAbove5lPctStr = input
                                rateSaveFeedback = ""
                            },
                            label = { Text("Non-Agri >5L (%)", fontSize = 11.sp) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, autoCorrectEnabled = false),
                            modifier = Modifier.weight(1f).testTag("gold_rate_non_agri_above5l_pct_input"),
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
                            Text("Non-Agri (≤ 5L) Advance per Gram (${formatPctInput(nonAgriPct)}%):", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Navy800)
                            Text("₹ ${BusinessLogic.formatInrNumberOnly(nonAgriVal)}/-", fontSize = 15.sp, fontWeight = FontWeight.Black, color = Navy900)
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
                            Text("Non-Agri (> 5L) Advance per Gram (${formatPctInput(nonAgriAbove5lPct)}%):", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Navy800)
                            Text("₹ ${BusinessLogic.formatInrNumberOnly(nonAgriAbove5lVal)}/-", fontSize = 15.sp, fontWeight = FontWeight.Black, color = Navy900)
                        }
                    }

                    // Explicit Save Button for Rate Settings
                    Button(
                        onClick = {
                            val trimmed = currentRateStr.trim()
                            val vRate = if (trimmed.isEmpty()) 0.0 else trimmed.toDoubleOrNull()
                            val vAgri = agriPctStr.trim().toDoubleOrNull()
                            val vNonAgri = nonAgriPctStr.trim().toDoubleOrNull()
                            val vNonAgriAbove5l = nonAgriAbove5lPctStr.trim().toDoubleOrNull()
                            when {
                                trimmed.isNotEmpty() && !InputValidator.validateGoldRate(vRate) -> {
                                    isRateSaveError = true
                                    rateSaveFeedback = "Enter a valid numeric 22K rate between ₹${InputValidator.MIN_VALID_GOLD_RATE.toInt()} and ₹${InputValidator.MAX_VALID_GOLD_RATE.toInt()}/gm."
                                }
                                vAgri == null || vAgri !in 1.0..100.0 -> {
                                    isRateSaveError = true
                                    rateSaveFeedback = "Agri advance percentage must be between 1 and 100."
                                }
                                vNonAgri == null || vNonAgri !in 1.0..100.0 -> {
                                    isRateSaveError = true
                                    rateSaveFeedback = "Non-Agri (≤ 5L) percentage must be between 1 and 100."
                                }
                                vNonAgriAbove5l == null || vNonAgriAbove5l !in 1.0..100.0 -> {
                                    isRateSaveError = true
                                    rateSaveFeedback = "Non-Agri (> 5L) percentage must be between 1 and 100."
                                }
                                else -> {
                                    val activeRounding = normalizeRateRoundingMode(roundingMode)
                                    val savedRate = if ((vRate ?: 0.0) > 0) BusinessLogic.roundByMode(vRate!!, activeRounding) else 0.0
                                    val rateChanged = abs(savedRate - latestSettings.rate) > 0.001
                                    if (savedRate > 0) {
                                        currentRateStr = formatRateInput(savedRate)
                                    }
                                    onSaveSettings(
                                        latestSettings.copy(
                                            rate = savedRate,
                                            rateRounding = activeRounding,
                                            agriPercent = vAgri,
                                            nonAgriPercent = vNonAgri,
                                            nonAgriAbove5lPercent = vNonAgriAbove5l,
                                            rateVia = if (rateChanged && savedRate > 0) "Manual Entry" else latestSettings.rateVia,
                                            rateFetchedAt = if (rateChanged && savedRate > 0) Instant.now().toString() else latestSettings.rateFetchedAt,
                                            rateSavedFor = if (savedRate > 0) posterDate else ""
                                        )
                                    )
                                    manualRateError = ""
                                    isRateSaveError = false
                                    rateSaveFeedback = "Gold rate & percentage settings saved!"
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Navy900),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("save_rate_settings_button")
                    ) {
                        Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (hasUnsavedChanges) "Save Rate Settings *" else "Save Rate Settings",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    if (rateSaveFeedback.isNotBlank()) {
                        Text(
                            text = rateSaveFeedback,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isRateSaveError) Rose600 else Emerald600
                        )
                    } else if (hasUnsavedChanges) {
                        Text(
                            text = "Preview updated — tap 'Save Rate Settings' above to store changes.",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Gold700
                        )
                    }

                    // Settings WhatsApp Target
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Amber50,
                        border = BorderStroke(1.dp, Gold400.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            val isGroupLink = InputValidator.isWhatsAppGroupUrl(settings.rateWhatsapp)
                            val isUrlTarget = InputValidator.isAllowedWhatsAppUrl(settings.rateWhatsapp)
                            Row {
                                Text("Settings WhatsApp Target: ", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Gold700)
                                Text(
                                    text = when {
                                        settings.rateWhatsapp.isBlank() -> "No number or group link saved in Settings"
                                        isGroupLink -> "WhatsApp Group Invite Link saved"
                                        else -> settings.rateWhatsapp
                                    },
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (settings.rateWhatsapp.isNotBlank()) Navy800 else Gold600
                                )
                            }
                            Text(
                                text = if (isGroupLink) {
                                    "Share on WhatsApp sends ONLY the generated PNG poster to WhatsApp so you can pick your group. Tap Open WhatsApp Group below if needed."
                                } else {
                                    "Share on WhatsApp sends ONLY the generated PNG poster image to WhatsApp (no text caption)."
                                },
                                fontSize = 10.sp,
                                color = Slate600
                            )
                            if (isUrlTarget) {
                                OutlinedButton(
                                    onClick = { PosterGenerator.openWhatsAppChat(context, settings.rateWhatsapp) },
                                    shape = RoundedCornerShape(8.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    modifier = Modifier.heightIn(min = 36.dp)
                                ) {
                                    Text(
                                        text = if (isGroupLink) "Open WhatsApp Group" else "Open WhatsApp Link",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Navy900
                                    )
                                }
                            }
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
        onClick = onClick,
        modifier = modifier.heightIn(min = 48.dp),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, if (selected) Navy900 else CardBorder),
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
