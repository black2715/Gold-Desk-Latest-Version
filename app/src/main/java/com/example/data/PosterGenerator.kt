package com.example.data

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.example.R
import com.example.model.BusinessLogic
import com.example.model.Customer
import com.example.model.GoldDeskDefaults
import com.example.model.Loan
import com.example.model.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

object PosterGenerator {

    private data class PosterField(
        val cx: Float = 0f,
        val left: Float = 0f,
        val right: Float = 0f,
        val base: Float,
        val size: Float,
        val maxWidth: Float,
        val color: Int
    )

    private const val RATE_POSTER_WIDTH = 1086
    private const val RATE_POSTER_HEIGHT = 1448
    private val COLOR_MAROON_RATE = Color.parseColor("#8B0118")
    private val COLOR_MAROON_REMINDER = Color.parseColor("#800020")
    private val COLOR_NOTICE_BG = Color.parseColor("#FDF8F8")

    private fun loadTypeface(context: Context, assetPath: String, fallback: Typeface): Typeface {
        return try {
            Typeface.createFromAsset(context.assets, assetPath)
        } catch (_: Exception) {
            fallback
        }
    }

    private fun drawPosterText(
        canvas: Canvas,
        text: String,
        field: PosterField,
        align: String,
        displayTypeface: Typeface,
        rupeeTypeface: Typeface
    ) {
        val hasRupee = text.startsWith("₹")
        val hasDash = text.endsWith("/-")
        var core = text
        if (hasRupee) core = core.drop(1).trimStart()
        if (hasDash) core = core.dropLast(1) // keep '/' attached cleanly, draw '-' bar manually

        val s = field.size
        val displayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = field.color
            textSize = s
            typeface = Typeface.create(displayTypeface, Typeface.BOLD)
            style = Paint.Style.FILL
            textAlign = Paint.Align.LEFT
        }
        val strokePaint = Paint(displayPaint).apply {
            style = Paint.Style.STROKE
            strokeWidth = max(1f, s * 0.02f)
            strokeJoin = Paint.Join.ROUND
        }
        val rupeePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = field.color
            textSize = s * 0.96f
            typeface = Typeface.create(rupeeTypeface, Typeface.BOLD)
            style = Paint.Style.FILL
            textAlign = Paint.Align.LEFT
        }

        val coreWidth = displayPaint.measureText(core)
        val rupeeWidth = if (hasRupee) rupeePaint.measureText("₹") else 0f
        val rupeeGap = if (hasRupee) s * 0.22f else 0f
        val dashGap = if (hasDash) s * 0.04f else 0f
        val dashBarWidth = if (hasDash) s * 0.42f else 0f
        val totalWidth = max(1f, rupeeWidth + rupeeGap + coreWidth + dashGap + dashBarWidth)
        val scaleX = min(1f, field.maxWidth / totalWidth)

        val originX = when (align) {
            "center" -> field.cx - (totalWidth * scaleX) / 2f
            "left" -> field.left
            else -> field.right - (totalWidth * scaleX)
        }

        canvas.save()
        canvas.translate(originX, field.base)
        canvas.scale(scaleX, 1f)

        var cursorX = 0f
        if (hasRupee) {
            canvas.drawText("₹", 0f, 0f, rupeePaint)
            cursorX += rupeeWidth + rupeeGap
        }
        canvas.drawText(core, cursorX, 0f, displayPaint)
        canvas.drawText(core, cursorX, 0f, strokePaint)
        cursorX += coreWidth + dashGap
        if (hasDash) {
            canvas.drawRect(
                cursorX,
                -s * 0.40f,
                cursorX + dashBarWidth,
                -s * 0.40f + s * 0.095f,
                displayPaint
            )
        }
        canvas.restore()
    }

    private fun formatPercentLabel(pct: Double): String {
        val rounded = (pct * 100).toInt() / 100.0
        return if (rounded == rounded.toLong().toDouble()) {
            "${rounded.toLong()}%"
        } else {
            "${rounded}%"
        }
    }

    suspend fun generateRatePoster(
        context: Context,
        date: String,
        rate22k: Double,
        agriPct: Double,
        nonAgriPct: Double,
        agriVal: Double,
        nonAgriVal: Double,
        roundingMode: String = "nearest",
        nonAgriAbove5lPct: Double = 65.0,
        nonAgriAbove5lVal: Double = 0.0
    ): Bitmap = withContext(Dispatchers.IO) {
        val decoded = BitmapFactory.decodeResource(context.resources, R.drawable.poster_template)
            ?: throw IllegalStateException("Cannot load poster template")

        val resultBitmap = if (decoded.width != RATE_POSTER_WIDTH || decoded.height != RATE_POSTER_HEIGHT) {
            Bitmap.createScaledBitmap(decoded, RATE_POSTER_WIDTH, RATE_POSTER_HEIGHT, true)
        } else {
            decoded.copy(Bitmap.Config.ARGB_8888, true)
        }
        val canvas = Canvas(resultBitmap)

        val displayTf = loadTypeface(context, "fonts/PlayfairDisplay-Lining.ttf", Typeface.SERIF)
        val rupeeTf = loadTypeface(context, "fonts/NotoSansTamil.ttf", Typeface.DEFAULT)

        val parts = date.split("-")
        val formattedDate = if (parts.size == 3) "${parts[2]}.${parts[1]}.${parts[0].takeLast(2)}" else date

        val roundedRate = BusinessLogic.roundByMode(rate22k, roundingMode)
        val computedAgri = if (agriVal > 0) agriVal else BusinessLogic.roundByMode(roundedRate * agriPct / 100.0, roundingMode)
        val computedNonAgri = if (nonAgriVal > 0) nonAgriVal else BusinessLogic.roundByMode(roundedRate * nonAgriPct / 100.0, roundingMode)
        val computedNonAgriAbove5l = if (nonAgriAbove5lVal > 0) {
            nonAgriAbove5lVal
        } else {
            BusinessLogic.roundByMode(roundedRate * nonAgriAbove5lPct / 100.0, roundingMode)
        }

        // Header date (white on maroon, left-aligned symmetrically 50px right of pipe x=412)
        drawPosterText(
            canvas = canvas,
            text = formattedDate,
            field = PosterField(left = 462f, base = 618f, size = 72f, maxWidth = 540f, color = Color.WHITE),
            align = "left",
            displayTypeface = displayTf,
            rupeeTypeface = rupeeTf
        )
        // Row 1: Market Rate (white inside maroon pill x=655..1035, y=656..759)
        drawPosterText(
            canvas = canvas,
            text = "₹ ${BusinessLogic.formatInrNumberOnly(roundedRate)}/-",
            field = PosterField(cx = 845f, base = 734f, size = 74f, maxWidth = 335f, color = Color.WHITE),
            align = "center",
            displayTypeface = displayTf,
            rupeeTypeface = rupeeTf
        )
        // Row 2: Agri % (box x=475..626, y=772..914) and Rate (x=628..1047)
        drawPosterText(
            canvas = canvas,
            text = formatPercentLabel(agriPct),
            field = PosterField(cx = 551f, base = 865f, size = 62f, maxWidth = 128f, color = COLOR_MAROON_RATE),
            align = "center",
            displayTypeface = displayTf,
            rupeeTypeface = rupeeTf
        )
        drawPosterText(
            canvas = canvas,
            text = "₹ ${BusinessLogic.formatInrNumberOnly(computedAgri)}/-",
            field = PosterField(right = 1020f, base = 869f, size = 74f, maxWidth = 360f, color = COLOR_MAROON_RATE),
            align = "right",
            displayTypeface = displayTf,
            rupeeTypeface = rupeeTf
        )
        // Row 3: Non Agri (<= 5 L) % (box x=475..626, y=916..1055) and Rate (x=628..1047)
        drawPosterText(
            canvas = canvas,
            text = formatPercentLabel(nonAgriPct),
            field = PosterField(cx = 551f, base = 1008f, size = 62f, maxWidth = 128f, color = COLOR_MAROON_RATE),
            align = "center",
            displayTypeface = displayTf,
            rupeeTypeface = rupeeTf
        )
        drawPosterText(
            canvas = canvas,
            text = "₹ ${BusinessLogic.formatInrNumberOnly(computedNonAgri)}/-",
            field = PosterField(right = 1020f, base = 1012f, size = 74f, maxWidth = 360f, color = COLOR_MAROON_RATE),
            align = "right",
            displayTypeface = displayTf,
            rupeeTypeface = rupeeTf
        )
        // Row 4: Non Agri (> 5 L) % (box x=475..626, y=1057..1191) and Rate (x=628..1047)
        drawPosterText(
            canvas = canvas,
            text = formatPercentLabel(nonAgriAbove5lPct),
            field = PosterField(cx = 551f, base = 1146f, size = 62f, maxWidth = 128f, color = COLOR_MAROON_RATE),
            align = "center",
            displayTypeface = displayTf,
            rupeeTypeface = rupeeTf
        )
        drawPosterText(
            canvas = canvas,
            text = "₹ ${BusinessLogic.formatInrNumberOnly(computedNonAgriAbove5l)}/-",
            field = PosterField(right = 1020f, base = 1150f, size = 74f, maxWidth = 360f, color = COLOR_MAROON_RATE),
            align = "right",
            displayTypeface = displayTf,
            rupeeTypeface = rupeeTf
        )

        resultBitmap
    }

    internal fun buildReminderTableRows(
        loan: Loan,
        customer: Customer,
        showDue: Boolean,
        showGross: Boolean,
        showNett: Boolean,
        showItems: Boolean,
        grossWeight: String,
        nettWeight: String,
        itemCount: String
    ): List<Pair<String, String>> {
        val rows = mutableListOf<Pair<String, String>>()
        rows.add("Name of the Borrower" to customer.name)
        rows.add("Loan A/c No." to loan.loanAccountNumber.trim())
        rows.add("Loan Amount" to BusinessLogic.formatInrNumberOnly(loan.amount))
        rows.add("Date of Loan" to BusinessLogic.formatDateDisplay(loan.date))
        if (showDue) rows.add("Due Date" to BusinessLogic.formatDateDisplay(loan.renewal))
        if (showGross && grossWeight.isNotBlank()) rows.add("Gross Weight" to grossWeight.trim())
        if (showNett && nettWeight.isNotBlank()) rows.add("Nett Weight" to nettWeight.trim())
        if (showItems && itemCount.isNotBlank()) rows.add("No. of Items" to itemCount.trim())
        return rows
    }

    internal fun resolveReminderRefNo(loan: Loan, referenceNo: String = loan.ledger.trim()): String {
        return referenceNo.trim().ifBlank { loan.ledger.trim() }
    }

    suspend fun generateReminderPoster(
        context: Context,
        loan: Loan,
        customer: Customer,
        settings: Settings,
        customNotice: String? = null,
        showDue: Boolean = settings.reminder.due,
        showGross: Boolean = settings.reminder.gross,
        showNett: Boolean = settings.reminder.nett,
        showItems: Boolean = settings.reminder.items,
        grossWeight: String = "",
        nettWeight: String = "",
        itemCount: String = "",
        referenceNo: String = loan.ledger.trim(),
        fontScale: Float = settings.reminder.fontScale.toFloat().coerceIn(0.75f, 1.35f)
    ): Bitmap = withContext(Dispatchers.IO) {
        val logoBitmap = BitmapFactory.decodeResource(context.resources, R.drawable.pnb)
        val tamilTf = loadTypeface(context, "fonts/NotoSansTamil.ttf", Typeface.DEFAULT)

        val logicalW = 420f
        val scale = 3f
        val outerBorder = 3f
        val footerGap = 12f
        val contentW = 390f

        val rows = buildReminderTableRows(
            loan = loan,
            customer = customer,
            showDue = showDue,
            showGross = showGross,
            showNett = showNett,
            showItems = showItems,
            grossWeight = grossWeight,
            nettWeight = nettWeight,
            itemCount = itemCount
        )

        val rowHeight = max(38f, ceil(14f * fontScale * 1.2f + 12f))
        val tableHeight = rows.size * rowHeight + 1.5f

        val noticeRaw = (customNotice ?: settings.reminder.notice)
            .ifBlank { GoldDeskDefaults.DEFAULT_REMINDER_NOTICE }
        val noticePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_MAROON_REMINDER
            textSize = 12f * fontScale
            typeface = Typeface.create(tamilTf, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val noticeLines = wrapParagraphText(noticeRaw, noticePaint, 372f)
        val noticeLineHeight = 12f * fontScale * 1.62f
        val noticeBoxHeight = 18f + max(1, noticeLines.size) * noticeLineHeight

        val branchFontSize = 16f * fontScale
        val branchBoxHeight = ceil(branchFontSize * 1.15f)
        val logoHeight = if (logoBitmap != null && logoBitmap.width > 0) {
            contentW * logoBitmap.height / logoBitmap.width.toFloat()
        } else 60f

        val refText = resolveReminderRefNo(loan, referenceNo)
        val refHeight = if (refText.isNotEmpty()) 19f else 0f
        val logicalH = 15f + (if (refText.isNotEmpty()) refHeight + 6f else 0f) +
            logoHeight + 10f + branchBoxHeight + 10f + tableHeight + 15f + noticeBoxHeight + footerGap + outerBorder

        val pxW = (logicalW * scale).toInt()
        val pxH = ceil(logicalH * scale).toInt()
        val bitmap = Bitmap.createBitmap(pxW, pxH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.scale(scale, scale)

        val bgPaint = Paint().apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        canvas.drawRect(0f, 0f, logicalW, logicalH + 1f, bgPaint)

        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_MAROON_REMINDER
            style = Paint.Style.STROKE
            strokeWidth = outerBorder
        }
        canvas.drawRect(outerBorder / 2f, outerBorder / 2f, logicalW - outerBorder, logicalH - outerBorder, borderPaint)

        var y = 15f
        if (refText.isNotEmpty()) {
            val refPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                textSize = 13f * fontScale
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                textAlign = Paint.Align.RIGHT
            }
            val fm = refPaint.fontMetrics
            val midOffset = -(fm.ascent + fm.descent) / 2f
            canvas.drawText(refText, 405f, y + refHeight / 2f + midOffset, refPaint)
            y += refHeight + 6f
        }

        if (logoBitmap != null) {
            val destRect = RectF(15f, y, 15f + contentW, y + logoHeight)
            val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
            canvas.drawBitmap(logoBitmap, null, destRect, bmpPaint)
        }
        y += logoHeight + 10f

        val branchDisplay = buildString {
            append(settings.branchName.trim())
            if (settings.branchCode.isNotBlank()) {
                append(" ( ${settings.branchCode.trim()} )")
            }
        }.trim()
        val branchPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_MAROON_REMINDER
            textSize = branchFontSize
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val bFm = branchPaint.fontMetrics
        canvas.drawText(branchDisplay, logicalW / 2f, y + branchBoxHeight / 2f - (bFm.ascent + bFm.descent) / 2f, branchPaint)
        y += branchBoxHeight + 10f

        val tableTop = y
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 14f * fontScale
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textAlign = Paint.Align.LEFT
        }
        val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 14f * fontScale
            typeface = Typeface.create(tamilTf, Typeface.NORMAL)
            textAlign = Paint.Align.LEFT
        }
        val lFm = labelPaint.fontMetrics
        val vFm = valuePaint.fontMetrics
        val lMid = -(lFm.ascent + lFm.descent) / 2f
        val vMid = -(vFm.ascent + vFm.descent) / 2f

        for ((idx, pair) in rows.withIndex()) {
            val rowTop = tableTop + idx * rowHeight + 0.75f
            val cy = rowTop + rowHeight / 2f
            canvas.drawText(pair.first, 21f, cy + lMid, labelPaint)
            var vText = pair.second
            while (valuePaint.measureText(vText) > 202.5f && vText.length > 1) {
                vText = vText.dropLast(1)
            }
            canvas.drawText(vText, 196.5f, cy + vMid, valuePaint)
        }

        val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            style = Paint.Style.STROKE
            strokeWidth = 1.5f
        }
        for (i in 0..rows.size) {
            val ly = tableTop + i * rowHeight + 0.75f
            canvas.drawLine(15f, ly, 405f, ly, gridPaint)
        }
        val gridBottom = tableTop + tableHeight - 0.75f
        canvas.drawLine(15.75f, tableTop, 15.75f, gridBottom, gridPaint)
        canvas.drawLine(190.5f, tableTop, 190.5f, gridBottom, gridPaint)
        canvas.drawLine(404.25f, tableTop, 404.25f, gridBottom, gridPaint)

        y = tableTop + tableHeight + 15f

        val noticeRect = RectF(15f, y, 15f + contentW, y + noticeBoxHeight)
        val noticeBgPaint = Paint().apply {
            color = COLOR_NOTICE_BG
            style = Paint.Style.FILL
        }
        canvas.drawRect(noticeRect, noticeBgPaint)

        val noticeBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_MAROON_REMINDER
            style = Paint.Style.STROKE
            strokeWidth = 1f
            pathEffect = DashPathEffect(floatArrayOf(4f, 3f), 0f)
        }
        canvas.drawRect(15.5f, y + 0.5f, 15.5f + 389f, y + 0.5f + noticeBoxHeight - 1f, noticeBorderPaint)

        val nFm = noticePaint.fontMetrics
        val nMid = -(nFm.ascent + nFm.descent) / 2f
        noticeLines.forEachIndexed { idx, line ->
            if (line.isNotEmpty()) {
                val cy = y + 9f + (idx + 0.5f) * noticeLineHeight
                canvas.drawText(line, logicalW / 2f, cy + nMid, noticePaint)
            }
        }

        bitmap
    }

    private fun wrapParagraphText(text: String, paint: Paint, maxWidth: Float): List<String> {
        val result = mutableListOf<String>()
        text.split("\n").forEach { paragraph ->
            if (paragraph.isBlank()) {
                result.add("")
                return@forEach
            }
            var currentLine = ""
            paragraph.trim().split(Regex("\\s+")).forEach { word ->
                val test = if (currentLine.isEmpty()) word else "$currentLine $word"
                if (paint.measureText(test) > maxWidth && currentLine.isNotEmpty()) {
                    result.add(currentLine)
                    currentLine = word
                } else {
                    currentLine = test
                }
            }
            if (currentLine.isNotEmpty()) result.add(currentLine)
        }
        return result
    }

    suspend fun saveBitmapToCache(context: Context, bitmap: Bitmap, fileName: String): Uri = withContext(Dispatchers.IO) {
        val cachePath = File(context.cacheDir, "shared_images")
        if (!cachePath.exists()) cachePath.mkdirs()

        val file = File(cachePath, fileName)
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }

    suspend fun saveBitmapToDownloads(context: Context, bitmap: Bitmap, fileName: String): Boolean = withContext(Dispatchers.IO) {
        return@withContext try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, "image/png")
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/GoldDesk")
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return@withContext false
                resolver.openOutputStream(uri)?.use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                } ?: return@withContext false
                true
            } else {
                saveBitmapToCache(context, bitmap, fileName)
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    suspend fun shareBackupFile(context: Context, jsonContent: String, fileName: String) = withContext(Dispatchers.IO) {
        val cachePath = File(context.cacheDir, "backups")
        if (!cachePath.exists()) cachePath.mkdirs()
        val file = File(cachePath, fileName)
        file.writeText(jsonContent)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/json"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, fileName)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, "Export GoldDesk Backup").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    fun findInstalledWhatsAppPackage(context: Context): String? {
        val pm = context.packageManager
        for (pkg in listOf("com.whatsapp", "com.whatsapp.w4b")) {
            try {
                pm.getPackageInfo(pkg, 0)
                return pkg
            } catch (_: Exception) {
                // Try next package
            }
        }
        return null
    }

    fun buildImageOnlyShareIntent(
        context: Context,
        uri: Uri,
        title: String,
        targetMobile: String = "",
        whatsappPackage: String? = findInstalledWhatsAppPackage(context)
    ): Intent {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = android.content.ClipData.newUri(context.contentResolver, title, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            val trimmedTarget = targetMobile.trim()
            if (trimmedTarget.isNotEmpty() && !com.example.security.InputValidator.isAllowedWhatsAppUrl(trimmedTarget)) {
                val cleanPhone = BusinessLogic.formatPhoneForWhatsApp(trimmedTarget)
                if (cleanPhone.isNotBlank()) {
                    putExtra("jid", "$cleanPhone@s.whatsapp.net")
                }
            }
        }

        return if (whatsappPackage != null) {
            sendIntent.apply {
                setPackage(whatsappPackage)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            Intent.createChooser(sendIntent, title).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
    }

    /**
     * Shares ONLY the generated PNG image (zero EXTRA_TEXT, zero wa.me fallback).
     * Targets WhatsApp directly if installed; falls back to Android's share chooser otherwise.
     */
    fun shareImageOnly(
        context: Context,
        uri: Uri,
        title: String,
        targetMobile: String = ""
    ) {
        val whatsappPkg = findInstalledWhatsAppPackage(context)
        val primaryIntent = buildImageOnlyShareIntent(
            context = context,
            uri = uri,
            title = title,
            targetMobile = targetMobile,
            whatsappPackage = whatsappPkg
        )
        try {
            context.startActivity(primaryIntent)
        } catch (_: Exception) {
            val fallbackChooser = buildImageOnlyShareIntent(
                context = context,
                uri = uri,
                title = title,
                targetMobile = targetMobile,
                whatsappPackage = null
            )
            context.startActivity(fallbackChooser)
        }
    }

    fun buildGeneralImageShareChooser(
        context: Context,
        uri: Uri,
        mimeType: String = "image/jpeg",
        title: String = "Share Gold Loan Photo"
    ): Intent {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType.ifBlank { "image/jpeg" }
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, title)
            clipData = android.content.ClipData.newUri(context.contentResolver, title, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(sendIntent, title).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    suspend fun sharePhotoBitmap(
        context: Context,
        bitmap: Bitmap,
        fileNameBase: String,
        title: String = "Share Gold Loan Photo"
    ): Boolean = withContext(Dispatchers.IO) {
        return@withContext try {
            val cachePath = File(context.cacheDir, "shared_images").apply { if (!exists()) mkdirs() }
            val safeBase = fileNameBase.ifBlank { "GoldDesk_Photo" }.replace(Regex("[^A-Za-z0-9._-]"), "_")
            val file = File(cachePath, "${safeBase}_${System.currentTimeMillis()}.jpg")
            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)
            }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val chooser = buildGeneralImageShareChooser(context, uri, "image/jpeg", title)
            withContext(Dispatchers.Main) {
                context.startActivity(chooser)
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    suspend fun shareImageUri(
        context: Context,
        sourceUri: Uri,
        fileNameBase: String,
        title: String = "Share Gold Loan Photo"
    ): Boolean = withContext(Dispatchers.IO) {
        return@withContext try {
            val resolver = context.contentResolver
            val detectedMime = resolver.getType(sourceUri)?.takeIf { it.startsWith("image/") } ?: "image/jpeg"
            val ext = when {
                detectedMime.contains("png", ignoreCase = true) -> "png"
                detectedMime.contains("webp", ignoreCase = true) -> "webp"
                else -> "jpg"
            }
            val cachePath = File(context.cacheDir, "shared_images").apply { if (!exists()) mkdirs() }
            val safeBase = fileNameBase.ifBlank { "GoldDesk_Photo" }.replace(Regex("[^A-Za-z0-9._-]"), "_")
            val outFile = File(cachePath, "${safeBase}_${System.currentTimeMillis()}.$ext")
            resolver.openInputStream(sourceUri)?.use { input ->
                FileOutputStream(outFile).use { output ->
                    input.copyTo(output, bufferSize = 16 * 1024)
                }
            } ?: return@withContext false
            val shareUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
            val chooser = buildGeneralImageShareChooser(context, shareUri, detectedMime, title)
            withContext(Dispatchers.Main) {
                context.startActivity(chooser)
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    suspend fun sharePdfBytes(
        context: Context,
        bytes: ByteArray,
        fileName: String,
        title: String = "Share KYC Document"
    ): Boolean = withContext(Dispatchers.IO) {
        if (bytes.isEmpty()) return@withContext false
        return@withContext try {
            val cachePath = File(context.cacheDir, "shared_docs").apply { if (!exists()) mkdirs() }
            val safeName = fileName.ifBlank { "document.pdf" }.replace(Regex("[^A-Za-z0-9._-]"), "_")
            val finalName = if (safeName.lowercase().endsWith(".pdf")) safeName else "$safeName.pdf"
            val file = File(cachePath, finalName)
            file.writeBytes(bytes)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val chooser = buildGeneralImageShareChooser(context, uri, "application/pdf", title)
            withContext(Dispatchers.Main) {
                context.startActivity(chooser)
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    fun openWhatsAppChat(context: Context, mobileOrLink: String, prefilledText: String = "") {
        val trimmed = mobileOrLink.trim()
        if (trimmed.isEmpty()) return
        val url = if (com.example.security.InputValidator.isAllowedWhatsAppUrl(trimmed)) {
            trimmed
        } else {
            val formattedNumber = BusinessLogic.formatPhoneForWhatsApp(trimmed)
            if (formattedNumber.isBlank()) return
            if (prefilledText.isNotBlank()) {
                "https://wa.me/$formattedNumber?text=${Uri.encode(prefilledText)}"
            } else {
                "https://wa.me/$formattedNumber"
            }
        }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}
