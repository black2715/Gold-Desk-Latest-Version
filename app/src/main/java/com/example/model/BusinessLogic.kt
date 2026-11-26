package com.example.model

import java.text.NumberFormat
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.*

object BusinessLogic {

    private val isoFormatter: DateTimeFormatter = DateTimeFormatter.ISO_LOCAL_DATE

    fun roundTwoDecimals(value: Double): Double {
        if (value.isNaN()) return 0.0
        val eps = if (value >= 0) 1e-9 else -1e-9
        return round((value + eps) * 100.0) / 100.0
    }

    fun roundInteger(value: Double): Double {
        if (value.isNaN()) return 0.0
        return if (value >= 0) floor(value + 0.5 + 1e-9) else -floor(-value + 0.5 + 1e-9)
    }

    fun roundByMode(value: Double, mode: String): Double {
        if (value.isNaN() || value <= 0) return 0.0
        return when (mode.lowercase()) {
            "up" -> ceil(value)
            "down" -> floor(value)
            "truncate" -> truncate(value)
            else -> roundInteger(value)
        }
    }

    /**
     * Original JS xE(): if local hour >= 19 (7 PM), rolls to tomorrow's date.
     */
    fun getEffectiveRateDate(now: LocalDateTime = LocalDateTime.now()): String {
        val date = if (now.hour >= 19) now.toLocalDate().plusDays(1) else now.toLocalDate()
        return date.format(isoFormatter)
    }

    fun parseDateOrNull(dateStr: String?): LocalDate? {
        if (dateStr.isNullOrBlank()) return null
        return try {
            LocalDate.parse(dateStr.take(10), isoFormatter)
        } catch (_: Exception) {
            null
        }
    }

    fun isSunday(dateStr: String?): Boolean {
        val d = parseDateOrNull(dateStr) ?: return false
        return d.dayOfWeek == DayOfWeek.SUNDAY
    }

    fun formatDateDisplay(isoDate: String?): String {
        if (isoDate.isNullOrBlank()) return "—"
        if (isoDate.length >= 10 && isoDate[4] == '-' && isoDate[7] == '-') {
            val y = isoDate.substring(0, 4)
            val m = isoDate.substring(5, 7)
            val d = isoDate.substring(8, 10)
            return "$d/$m/$y"
        }
        val parts = isoDate.take(10).split("-")
        return if (parts.size == 3) "${parts[2]}/${parts[1]}/${parts[0]}" else isoDate
    }

    private val displayDateTimeFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("dd/MM/yyyy hh:mm a", Locale.ENGLISH).withZone(ZoneId.systemDefault())

    fun formatDateTimeDisplay(isoTimestamp: String?): String {
        val raw = isoTimestamp?.trim().orEmpty()
        if (raw.isBlank()) return "—"
        return try {
            displayDateTimeFormatter.format(Instant.parse(raw))
        } catch (_: Exception) {
            formatDateDisplay(raw)
        }
    }

    private val inrFormatterThreadLocal = ThreadLocal.withInitial {
        NumberFormat.getNumberInstance(Locale("en", "IN")).apply {
            maximumFractionDigits = 2
        }
    }

    fun formatInr(amount: Double): String {
        val formatter = inrFormatterThreadLocal.get() ?: NumberFormat.getNumberInstance(Locale("en", "IN")).apply {
            maximumFractionDigits = 2
        }
        return "₹" + formatter.format(if (amount.isNaN() || amount.isInfinite()) 0.0 else amount)
    }

    fun formatInrNumberOnly(amount: Double): String {
        val formatter = inrFormatterThreadLocal.get() ?: NumberFormat.getNumberInstance(Locale("en", "IN")).apply {
            maximumFractionDigits = 2
        }
        return formatter.format(if (amount.isNaN() || amount.isInfinite()) 0.0 else amount)
    }

    fun formatEditableAmount(amount: Double): String {
        if (amount.isNaN() || amount.isInfinite()) return "0"
        val r = roundTwoDecimals(amount)
        return if (r % 1.0 == 0.0) {
            r.toLong().toString()
        } else {
            java.math.BigDecimal.valueOf(r).stripTrailingZeros().toPlainString()
        }
    }

    fun formatPhoneForWhatsApp(mobile: String): String {
        val digits = mobile.replace(Regex("[^0-9]"), "")
        return when {
            digits.length == 10 -> "91$digits"
            digits.length == 11 && digits.startsWith("0") -> "91${digits.drop(1)}"
            else -> digits
        }
    }

    /**
     * Original JS CE(): Monday to Saturday range for the week containing dateStr.
     */
    fun getWeekRangeMonToSat(dateStr: String): Pair<String, String> {
        val d = parseDateOrNull(dateStr) ?: LocalDate.now()
        val offset = (d.dayOfWeek.value + 6) % 7 // Monday = 0
        val monday = d.minusDays(offset.toLong())
        val saturday = monday.plusDays(5)
        return monday.format(isoFormatter) to saturday.format(isoFormatter)
    }

    /**
     * Original JS wE(): period date bounds for day, week (Mon-Sat), month, year.
     */
    fun getPeriodRange(period: String, dateStr: String): Pair<String, String> {
        val d = parseDateOrNull(dateStr) ?: LocalDate.now()
        return when (period.lowercase()) {
            "week" -> getWeekRangeMonToSat(d.format(isoFormatter))
            "month" -> d.withDayOfMonth(1).format(isoFormatter) to d.withDayOfMonth(d.lengthOfMonth()).format(isoFormatter)
            "year" -> "${d.year}-01-01" to "${d.year}-12-31"
            else -> {
                val s = d.format(isoFormatter)
                s to s
            }
        }
    }

    fun calculateAppraisalFee(amount: Double, settings: Settings, isBankStaff: Boolean = false): Double {
        if (isBankStaff) return 0.0
        val amt = max(0.0, amount)
        var fee = if (settings.feeMode == "percent") {
            amt * settings.feePercent / 100.0
        } else {
            if (amt > settings.feeThreshold) settings.feeHigh else settings.feeStandard
        }
        if (settings.feeMin > 0) fee = max(fee, settings.feeMin)
        if (settings.feeMax > 0) fee = min(fee, settings.feeMax)
        return roundTwoDecimals(fee)
    }

    /**
     * Exact two-decimal fee allocation without integer rounding-off adjustment.
     */
    fun allocateFee(chargeInput: Double, settings: Settings): FeeAllocation {
        val n = max(0.0, roundTwoDecimals(chargeInput))
        val a1 = roundTwoDecimals(n * settings.split1 / 100.0)
        val a2 = roundTwoDecimals(n * settings.split2 / 100.0)
        val helper = roundTwoDecimals(n * settings.splitHelper / 100.0)
        val payA1 = roundTwoDecimals(helper / 2.0)
        val payA2 = roundTwoDecimals(helper - payA1)

        return FeeAllocation(
            charge = n,
            a1 = a1,
            a2 = a2,
            helper = helper,
            payA1 = payA1,
            payA2 = payA2
        )
    }

    fun calculateBankShare(inspection: Inspection, settings: Settings): Double {
        val rec = inspection.received
        return if (settings.bankMode == "fixed") {
            min(rec, settings.bankShareValue)
        } else {
            roundTwoDecimals(rec * settings.bankShareValue / 100.0)
        }
    }

    fun calculateInspectionNet(inspection: Inspection, settings: Settings): Double {
        val bank = calculateBankShare(inspection, settings)
        return max(0.0, roundTwoDecimals(inspection.received - bank))
    }

    fun getPendingDue(charge: Double, received: Double): Double =
        max(0.0, roundTwoDecimals(charge - received))

    fun getReceiptStatus(charge: Double, received: Double): String = when {
        received <= 0.0 -> "Unpaid"
        received >= charge -> "Paid"
        else -> "Partially Paid"
    }

    data class AccountSettlement(
        val accrued: Double = 0.0,
        val paid: Double = 0.0,
        val pending: Double = 0.0,
        val advance: Double = 0.0
    )

    data class SettlementsSummary(
        val a2: AccountSettlement = AccountSettlement(),
        val hA1: AccountSettlement = AccountSettlement(),
        val hA2: AccountSettlement = AccountSettlement(),
        val helper: AccountSettlement = AccountSettlement(),
        val helperPending: Double = 0.0
    )

    fun calculateSettlements(
        loans: List<Loan>,
        payments: List<Payment>,
        settings: Settings,
        receivables: List<Receivable> = emptyList()
    ): SettlementsSummary {
        var a2Accrued = 0.0
        var hA1Accrued = 0.0
        var hA2Accrued = 0.0

        for (loan in loans) {
            if (loan.isBankStaff) continue
            val alloc = allocateFee(loan.charge, settings)
            a2Accrued += alloc.a2
            hA1Accrued += alloc.payA1
            hA2Accrued += alloc.payA2
        }

        for (rec in receivables) {
            val recAlloc = allocateFee(rec.amount, settings)
            a2Accrued -= recAlloc.a2
            hA1Accrued -= recAlloc.payA1
            hA2Accrued -= recAlloc.payA2
            for (p in rec.payments) {
                val pAlloc = allocateFee(p.amount, settings)
                a2Accrued += pAlloc.a2
                hA1Accrued += pAlloc.payA1
                hA2Accrued += pAlloc.payA2
            }
        }

        var a2Paid = 0.0
        var hA1Paid = 0.0
        var hA2Paid = 0.0

        for (payment in payments) {
            if (payment.status == "reversed") continue
            when (payment.acct) {
                "a2" -> a2Paid += payment.amount
                "hA1" -> hA1Paid += payment.amount
                "hA2" -> hA2Paid += payment.amount
            }
        }

        fun makeAccount(accrued: Double, paid: Double): AccountSettlement {
            val acc = roundTwoDecimals(accrued)
            val pd = roundTwoDecimals(paid)
            val pending = max(0.0, roundTwoDecimals(acc - pd))
            val advance = max(0.0, roundTwoDecimals(pd - acc))
            return AccountSettlement(accrued = acc, paid = pd, pending = pending, advance = advance)
        }

        val a2Acc = makeAccount(a2Accrued, a2Paid)
        val hA1Acc = makeAccount(hA1Accrued, hA1Paid)
        val hA2Acc = makeAccount(hA2Accrued, hA2Paid)
        val helperAcc = makeAccount(hA1Accrued + hA2Accrued, hA1Paid + hA2Paid)

        return SettlementsSummary(
            a2 = a2Acc,
            hA1 = hA1Acc,
            hA2 = hA2Acc,
            helper = helperAcc,
            helperPending = helperAcc.pending
        )
    }

    data class IncomeEntry(
        val date: String,
        val amount: Double,
        val type: String,
        val ref: String,
        val kind: String // "loan", "inspection", "adjust"
    )

    fun getIncomeStream(
        loans: List<Loan>,
        inspections: List<Inspection>,
        receivables: List<Receivable>,
        settings: Settings
    ): List<IncomeEntry> {
        val stream = mutableListOf<IncomeEntry>()

        for (loan in loans) {
            if (loan.isBankStaff) continue
            val a1Income = allocateFee(loan.charge, settings).a1
            if (a1Income > 0 && loan.date.isNotBlank()) {
                stream.add(IncomeEntry(loan.date, a1Income, "Loan income", loan.ledger, "loan"))
            }
        }

        for (insp in inspections) {
            val net = calculateInspectionNet(insp, settings)
            if (net > 0 && insp.date.isNotBlank()) {
                stream.add(IncomeEntry(insp.date, net, "Inspection income", insp.branch, "inspection"))
            }
        }

        for (rec in receivables) {
            if (rec.sourceDate.isNotBlank()) {
                val recAlloc = allocateFee(rec.amount, settings)
                stream.add(IncomeEntry(rec.sourceDate, -recAlloc.a1, "Pending adjustment", rec.description.ifEmpty { rec.id }, "adjust"))
            }
            for (p in rec.payments) {
                if (p.date.isNotBlank()) {
                    val pAlloc = allocateFee(p.amount, settings)
                    stream.add(IncomeEntry(p.date, pAlloc.a1, "Pending received", rec.description.ifEmpty { rec.id }, "adjust"))
                }
            }
        }

        return stream
    }

    private fun sumIncome(stream: List<IncomeEntry>, start: String, end: String, kind: String? = null): Double {
        return roundTwoDecimals(
            stream.filter { it.date.isNotBlank() && it.date in start..end && (kind == null || it.kind == kind) }
                .sumOf { it.amount }
        )
    }

    data class DashboardStats(
        val weekTotal: Double = 0.0,
        val monthTotal: Double = 0.0,
        val yearTotal: Double = 0.0,
        val allTimeTotal: Double = 0.0,
        val avgMonthly: Double = 0.0,
        val loanPool: Double = 0.0,
        val a1LoanIncome: Double = 0.0,
        val a2Share: Double = 0.0,
        val helperAllocation: Double = 0.0,
        val a2Unpaid: Double = 0.0,
        val helperPending: Double = 0.0,
        val helperA1Share: Double = 0.0,
        val helperA2Share: Double = 0.0,
        val helperPaidWeek: Double = 0.0,
        val pendLoans: Double = 0.0,
        val pendInsp: Double = 0.0,
        val pendRec: Double = 0.0,
        val pendingToReceive: Double = 0.0,
        val inspectionsMonth: Double = 0.0,
        val inspectionTotal: Double = 0.0,
        val sundayIncome: Double = 0.0,
        val weekRange: Pair<String, String> = "" to ""
    )

    fun calculateDashboardStats(
        loans: List<Loan>,
        inspections: List<Inspection>,
        payments: List<Payment>,
        receivables: List<Receivable>,
        settings: Settings,
        today: LocalDate = LocalDate.now()
    ): DashboardStats {
        val stream = getIncomeStream(loans, inspections, receivables, settings)
        val todayStr = today.format(isoFormatter)

        val weekRange = getPeriodRange("week", todayStr)
        val monthRange = getPeriodRange("month", todayStr)
        val yearRange = getPeriodRange("year", todayStr)
        val allStart = "0000-01-01"
        val allEnd = "9999-12-31"

        val weekSum = sumIncome(stream, weekRange.first, weekRange.second)
        val monthSum = sumIncome(stream, monthRange.first, monthRange.second)
        val yearSum = sumIncome(stream, yearRange.first, yearRange.second)
        val allTimeSum = sumIncome(stream, allStart, allEnd)
        val inspMonthSum = sumIncome(stream, monthRange.first, monthRange.second, "inspection")
        val inspTotalSum = sumIncome(stream, allStart, allEnd, "inspection")

        val months = stream.mapNotNull { it.date.takeIf { d -> d.length >= 7 }?.substring(0, 7) }.toSet()
        val avgMonthly = if (months.isNotEmpty()) {
            val firstYm = months.min().split("-").mapNotNull { it.toIntOrNull() }
            if (firstYm.size == 2) {
                val mCount = (today.year - firstYm[0]) * 12 + (today.monthValue - firstYm[1]) + 1
                roundTwoDecimals(allTimeSum / max(1, mCount))
            } else 0.0
        } else 0.0

        var totalChargePool = 0.0
        var a1Pool = 0.0
        var a2Pool = 0.0
        var helperPool = 0.0
        var pendingLoans = 0.0

        for (loan in loans) {
            if (!loan.isBankStaff) {
                totalChargePool += loan.charge
                val alloc = allocateFee(loan.charge, settings)
                a1Pool += alloc.a1
                a2Pool += alloc.a2
                helperPool += alloc.helper
                pendingLoans += getPendingDue(loan.charge, loan.received)
            }
        }

        val settlements = calculateSettlements(loans, payments, settings, receivables)

        val mondayDate = parseDateOrNull(weekRange.first) ?: today
        val sundayEndStr = mondayDate.plusDays(6).format(isoFormatter)
        val helperPaidWeek = roundTwoDecimals(
            payments.filter {
                it.status != "reversed" && it.acct != "a2" && it.date in weekRange.first..sundayEndStr
            }.sumOf { it.amount }
        )

        val pendingInsp = roundTwoDecimals(inspections.sumOf { getPendingDue(it.charge, it.received) })
        val pendingRec = roundTwoDecimals(receivables.sumOf { max(0.0, it.amount - it.paid) })
        val sundayIncome = roundTwoDecimals(stream.filter { it.date.isNotBlank() && isSunday(it.date) }.sumOf { it.amount })

        val helperA1Share = roundTwoDecimals(settlements.helperPending / 2.0)
        val helperA2Share = roundTwoDecimals(settlements.helperPending - helperA1Share)

        return DashboardStats(
            weekTotal = weekSum,
            monthTotal = monthSum,
            yearTotal = yearSum,
            allTimeTotal = allTimeSum,
            avgMonthly = avgMonthly,
            loanPool = roundTwoDecimals(totalChargePool),
            a1LoanIncome = roundTwoDecimals(a1Pool),
            a2Share = roundTwoDecimals(a2Pool),
            helperAllocation = roundTwoDecimals(helperPool),
            a2Unpaid = settlements.a2.pending,
            helperPending = settlements.helperPending,
            helperA1Share = helperA1Share,
            helperA2Share = helperA2Share,
            helperPaidWeek = helperPaidWeek,
            pendLoans = roundTwoDecimals(pendingLoans),
            pendInsp = pendingInsp,
            pendRec = pendingRec,
            pendingToReceive = roundTwoDecimals(pendingLoans + pendingInsp + pendingRec),
            inspectionsMonth = inspMonthSum,
            inspectionTotal = inspTotalSum,
            sundayIncome = sundayIncome,
            weekRange = weekRange
        )
    }

    data class PeriodPoint(
        val key: String,
        val label: String,
        val value: Double,
        val isSunday: Boolean = false
    )

    fun getPeriodSeries(
        loans: List<Loan>,
        inspections: List<Inspection>,
        receivables: List<Receivable>,
        settings: Settings,
        period: String,
        refDateStr: String,
        category: AnalyticsCategory = AnalyticsCategory.APPRAISER_1
    ): List<PeriodPoint> {
        val useAttribution = category != AnalyticsCategory.APPRAISER_1
        val entries = if (useAttribution) buildAttributionEntries(loans, inspections, receivables, settings) else emptyList()
        val stream = if (!useAttribution) getIncomeStream(loans, inspections, receivables, settings) else emptyList()
        val refDate = parseDateOrNull(refDateStr) ?: LocalDate.now()

        fun valueForRange(startIso: String, endIso: String): Double {
            if (!useAttribution) return sumIncome(stream, startIso, endIso)
            val attr = sumAttribution(entries, startIso, endIso)
            return when (category) {
                AnalyticsCategory.OVERALL -> attr.total
                AnalyticsCategory.APPRAISER_1 -> attr.a1
                AnalyticsCategory.APPRAISER_2 -> attr.a2
                AnalyticsCategory.HELPER -> attr.helper
            }
        }

        if (period.lowercase() == "year") {
            val year = refDate.year
            val monthNames = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
            return (1..12).map { monthIdx ->
                val start = LocalDate.of(year, monthIdx, 1)
                val end = start.withDayOfMonth(start.lengthOfMonth())
                val sStr = start.format(isoFormatter)
                val eStr = end.format(isoFormatter)
                PeriodPoint(
                    key = sStr,
                    label = monthNames[monthIdx - 1],
                    value = valueForRange(sStr, eStr),
                    isSunday = false
                )
            }
        }

        val (startStr, endStr) = getPeriodRange(period, refDate.format(isoFormatter))
        val start = parseDateOrNull(startStr) ?: refDate
        val end = parseDateOrNull(endStr) ?: refDate
        val dayShort = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

        val points = mutableListOf<PeriodPoint>()
        var cur = start
        while (!cur.isAfter(end)) {
            val k = cur.format(isoFormatter)
            val label = if (period.lowercase() == "week") {
                dayShort[(cur.dayOfWeek.value - 1).coerceIn(0, 6)]
            } else {
                cur.dayOfMonth.toString()
            }
            points.add(
                PeriodPoint(
                    key = k,
                    label = label,
                    value = valueForRange(k, k),
                    isSunday = cur.dayOfWeek == DayOfWeek.SUNDAY
                )
            )
            cur = cur.plusDays(1)
        }
        return points
    }

    fun getWeeklyChartData(
        loans: List<Loan>,
        inspections: List<Inspection>,
        receivables: List<Receivable>,
        settings: Settings,
        refDate: LocalDate = LocalDate.now(),
        category: AnalyticsCategory = AnalyticsCategory.APPRAISER_1
    ): List<PeriodPoint> {
        return getPeriodSeries(loans, inspections, receivables, settings, "week", refDate.format(isoFormatter), category)
            .filter { !it.isSunday }
    }

    data class AppraiserIncomeTotals(
        val total: Double = 0.0,
        val a1: Double = 0.0,
        val a2: Double = 0.0,
        val helper: Double = 0.0
    )

    data class AnalyticsBreakdownPoint(
        val key: String,
        val label: String,
        val total: Double,
        val a1: Double,
        val a2: Double,
        val helper: Double
    )

    private data class AttributionEntry(
        val date: String,
        val total: Double,
        val a1: Double,
        val a2: Double,
        val helper: Double
    )

    private fun buildAttributionEntries(
        loans: List<Loan>,
        inspections: List<Inspection>,
        receivables: List<Receivable>,
        settings: Settings
    ): List<AttributionEntry> {
        val entries = mutableListOf<AttributionEntry>()
        for (loan in loans) {
            if (loan.isBankStaff || loan.date.isBlank()) continue
            val alloc = allocateFee(loan.charge, settings)
            val total = roundTwoDecimals(alloc.a1 + alloc.a2 + alloc.helper)
            entries.add(AttributionEntry(loan.date.take(10), total, roundTwoDecimals(alloc.a1), roundTwoDecimals(alloc.a2), roundTwoDecimals(alloc.helper)))
        }
        for (insp in inspections) {
            if (insp.date.isBlank()) continue
            val net = calculateInspectionNet(insp, settings)
            if (net > 0) {
                entries.add(AttributionEntry(insp.date.take(10), net, net, 0.0, 0.0))
            }
        }
        for (rec in receivables) {
            if (rec.sourceDate.isNotBlank()) {
                val recAlloc = allocateFee(rec.amount, settings)
                val totalAdj = -roundTwoDecimals(recAlloc.a1 + recAlloc.a2 + recAlloc.helper)
                entries.add(
                    AttributionEntry(
                        date = rec.sourceDate.take(10),
                        total = totalAdj,
                        a1 = -roundTwoDecimals(recAlloc.a1),
                        a2 = -roundTwoDecimals(recAlloc.a2),
                        helper = -roundTwoDecimals(recAlloc.helper)
                    )
                )
            }
            for (p in rec.payments) {
                if (p.date.isNotBlank()) {
                    val pAlloc = allocateFee(p.amount, settings)
                    val totalRec = roundTwoDecimals(pAlloc.a1 + pAlloc.a2 + pAlloc.helper)
                    entries.add(
                        AttributionEntry(
                            date = p.date.take(10),
                            total = totalRec,
                            a1 = roundTwoDecimals(pAlloc.a1),
                            a2 = roundTwoDecimals(pAlloc.a2),
                            helper = roundTwoDecimals(pAlloc.helper)
                        )
                    )
                }
            }
        }
        return entries
    }

    private fun sumAttribution(entries: List<AttributionEntry>, start: String, end: String): AppraiserIncomeTotals {
        var total = 0.0
        var a1 = 0.0
        var a2 = 0.0
        var helper = 0.0
        for (e in entries) {
            if (e.date.isNotBlank() && e.date in start..end) {
                total += e.total
                a1 += e.a1
                a2 += e.a2
                helper += e.helper
            }
        }
        return AppraiserIncomeTotals(
            total = roundTwoDecimals(total),
            a1 = roundTwoDecimals(a1),
            a2 = roundTwoDecimals(a2),
            helper = roundTwoDecimals(helper)
        )
    }

    fun calculateAnalyticsPeriodTotals(
        loans: List<Loan>,
        inspections: List<Inspection>,
        receivables: List<Receivable>,
        settings: Settings,
        startDate: String,
        endDate: String
    ): AppraiserIncomeTotals {
        val entries = buildAttributionEntries(loans, inspections, receivables, settings)
        return sumAttribution(entries, startDate, endDate)
    }

    fun getAvailableAnalyticsYears(
        loans: List<Loan>,
        inspections: List<Inspection>,
        receivables: List<Receivable>,
        fallbackYear: Int = LocalDate.now().year
    ): List<Int> {
        val years = mutableSetOf<Int>()
        years.add(fallbackYear)
        loans.forEach { parseDateOrNull(it.date)?.year?.let(years::add) }
        inspections.forEach { parseDateOrNull(it.date)?.year?.let(years::add) }
        receivables.forEach { rec ->
            parseDateOrNull(rec.sourceDate)?.year?.let(years::add)
            rec.payments.forEach { p -> parseDateOrNull(p.date)?.year?.let(years::add) }
        }
        return years.sortedDescending()
    }

    fun getAnalyticsMonthWeekSeries(
        loans: List<Loan>,
        inspections: List<Inspection>,
        receivables: List<Receivable>,
        settings: Settings,
        year: Int,
        month: Int
    ): List<AnalyticsBreakdownPoint> {
        val safeMonth = month.coerceIn(1, 12)
        val firstDay = LocalDate.of(year, safeMonth, 1)
        val daysInMonth = firstDay.lengthOfMonth()
        val entries = buildAttributionEntries(loans, inspections, receivables, settings)

        val ranges = mutableListOf(
            1 to 7,
            8 to 14,
            15 to 21,
            22 to min(28, daysInMonth)
        )
        if (daysInMonth > 28) {
            ranges.add(29 to daysInMonth)
        }

        return ranges.mapIndexed { idx, (startDay, endDay) ->
            val sStr = firstDay.withDayOfMonth(startDay).format(isoFormatter)
            val eStr = firstDay.withDayOfMonth(endDay).format(isoFormatter)
            val sums = sumAttribution(entries, sStr, eStr)
            AnalyticsBreakdownPoint(
                key = "$sStr..$eStr",
                label = "Wk ${idx + 1} ($startDay-$endDay)",
                total = sums.total,
                a1 = sums.a1,
                a2 = sums.a2,
                helper = sums.helper
            )
        }
    }

    fun getAnalyticsYearMonthSeries(
        loans: List<Loan>,
        inspections: List<Inspection>,
        receivables: List<Receivable>,
        settings: Settings,
        year: Int
    ): List<AnalyticsBreakdownPoint> {
        val monthNames = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
        val entries = buildAttributionEntries(loans, inspections, receivables, settings)
        return (1..12).map { m ->
            val start = LocalDate.of(year, m, 1)
            val end = start.withDayOfMonth(start.lengthOfMonth())
            val sStr = start.format(isoFormatter)
            val eStr = end.format(isoFormatter)
            val sums = sumAttribution(entries, sStr, eStr)
            AnalyticsBreakdownPoint(
                key = "$year-${m.toString().padStart(2, '0')}",
                label = monthNames[m - 1],
                total = sums.total,
                a1 = sums.a1,
                a2 = sums.a2,
                helper = sums.helper
            )
        }
    }

    fun getAnalyticsYearlySeries(
        loans: List<Loan>,
        inspections: List<Inspection>,
        receivables: List<Receivable>,
        settings: Settings,
        currentYear: Int = LocalDate.now().year
    ): List<AnalyticsBreakdownPoint> {
        val years = getAvailableAnalyticsYears(loans, inspections, receivables, currentYear).sorted()
        val entries = buildAttributionEntries(loans, inspections, receivables, settings)
        return years.map { yr ->
            val sums = sumAttribution(entries, "$yr-01-01", "$yr-12-31")
            AnalyticsBreakdownPoint(
                key = yr.toString(),
                label = yr.toString(),
                total = sums.total,
                a1 = sums.a1,
                a2 = sums.a2,
                helper = sums.helper
            )
        }
    }

    // --- Renewal helpers (HE, UE, WE, GE, KE, qE) ---
    private val archivedStatuses = setOf("Renewed", "Closed Loan", "Sent off / completed")

    fun normalizeRenewalStatus(status: String?): String {
        return when {
            status.isNullOrBlank() || status == "Active" -> "Active"
            status == "Closed" -> "Closed Loan"
            else -> status
        }
    }

    fun isLoanArchived(loan: Loan): Boolean =
        archivedStatuses.contains(normalizeRenewalStatus(loan.renewalStatus))

    fun getLoanRenewalState(loan: Loan, todayStr: String = LocalDate.now().format(isoFormatter)): String {
        if (isLoanArchived(loan)) return normalizeRenewalStatus(loan.renewalStatus)
        if (loan.renewal.isBlank()) return "No date"
        return when {
            loan.renewal < todayStr -> "Overdue"
            loan.renewal == todayStr -> "Due Today"
            else -> "Upcoming"
        }
    }

    fun getActiveRenewalQueue(
        loans: List<Loan>,
        settings: Settings,
        todayStr: String = LocalDate.now().format(isoFormatter)
    ): List<Loan> {
        val base = parseDateOrNull(todayStr) ?: LocalDate.now()
        val threshold = base.plusDays(settings.reminderDays.toLong().coerceAtLeast(0L)).format(isoFormatter)
        return loans.filter {
            !isLoanArchived(it) && it.renewal.isNotBlank() && it.renewal <= threshold
        }.sortedBy { it.renewal }
    }

    fun getArchivedLoans(loans: List<Loan>): List<Loan> =
        loans.filter { isLoanArchived(it) }

    fun normalizeLoanType(value: String?): String {
        return when (value?.trim()?.uppercase()) {
            "PA" -> "PA"
            "PF" -> "PF"
            else -> ""
        }
    }

    data class LoanTypeBucketStats(
        val count: Int = 0,
        val loanAmount: Double = 0.0,
        val charges: Double = 0.0
    )

    data class LoanTypeBreakdownSummary(
        val pa: LoanTypeBucketStats = LoanTypeBucketStats(),
        val pf: LoanTypeBucketStats = LoanTypeBucketStats(),
        val untagged: LoanTypeBucketStats = LoanTypeBucketStats()
    )

    fun calculateLoanTypeBreakdown(
        loans: List<Loan>,
        startDate: String? = null,
        endDate: String? = null
    ): LoanTypeBreakdownSummary {
        var paCount = 0
        var paAmt = 0.0
        var paCharge = 0.0
        var pfCount = 0
        var pfAmt = 0.0
        var pfCharge = 0.0
        var unCount = 0
        var unAmt = 0.0
        var unCharge = 0.0

        for (loan in loans) {
            if (startDate != null && endDate != null) {
                val d = loan.date.take(10)
                if (d.isBlank() || d !in startDate..endDate) continue
            }
            val effectiveCharge = if (loan.isBankStaff) 0.0 else loan.charge
            when (normalizeLoanType(loan.loanType)) {
                "PA" -> {
                    paCount++
                    paAmt += loan.amount
                    paCharge += effectiveCharge
                }
                "PF" -> {
                    pfCount++
                    pfAmt += loan.amount
                    pfCharge += effectiveCharge
                }
                else -> {
                    unCount++
                    unAmt += loan.amount
                    unCharge += effectiveCharge
                }
            }
        }

        return LoanTypeBreakdownSummary(
            pa = LoanTypeBucketStats(paCount, roundTwoDecimals(paAmt), roundTwoDecimals(paCharge)),
            pf = LoanTypeBucketStats(pfCount, roundTwoDecimals(pfAmt), roundTwoDecimals(pfCharge)),
            untagged = LoanTypeBucketStats(unCount, roundTwoDecimals(unAmt), roundTwoDecimals(unCharge))
        )
    }

    data class LoanThresholdBucketStats(
        val count: Int = 0,
        val loanAmount: Double = 0.0,
        val charges: Double = 0.0
    )

    data class LoanThresholdBreakdownSummary(
        val threshold: Double = 500000.0,
        val above: LoanThresholdBucketStats = LoanThresholdBucketStats(),
        val below: LoanThresholdBucketStats = LoanThresholdBucketStats()
    )

    fun calculateLoanThresholdBreakdown(
        loans: List<Loan>,
        threshold: Double = 500000.0,
        startDate: String? = null,
        endDate: String? = null
    ): LoanThresholdBreakdownSummary {
        val safeThresh = max(0.0, threshold)
        var aboveCount = 0
        var aboveAmt = 0.0
        var aboveCharge = 0.0
        var belowCount = 0
        var belowAmt = 0.0
        var belowCharge = 0.0

        for (loan in loans) {
            if (startDate != null && endDate != null) {
                val d = loan.date.take(10)
                if (d.isBlank() || d !in startDate..endDate) continue
            }
            val effectiveCharge = if (loan.isBankStaff) 0.0 else loan.charge
            if (loan.amount > safeThresh) {
                aboveCount++
                aboveAmt += loan.amount
                aboveCharge += effectiveCharge
            } else {
                belowCount++
                belowAmt += loan.amount
                belowCharge += effectiveCharge
            }
        }

        return LoanThresholdBreakdownSummary(
            threshold = safeThresh,
            above = LoanThresholdBucketStats(aboveCount, roundTwoDecimals(aboveAmt), roundTwoDecimals(aboveCharge)),
            below = LoanThresholdBucketStats(belowCount, roundTwoDecimals(belowAmt), roundTwoDecimals(belowCharge))
        )
    }

    // =========================================================================
    // Customer Duplicate Detection & Related Customer Suggestions
    // (Excludes Customer Name & Address per specification)
    // =========================================================================

    data class CustomerDuplicateDraft(
        val id: String? = null,
        val mobile: String = "",
        val altMobile: String = "",
        val aadhaar: String = "",
        val otherId: String = "",
        val account: String = "",
        val bankCustomerId: String = "",
        val ifsc: String = ""
    )

    data class CustomerDuplicateMatch(
        val customer: Customer,
        val matchedFields: List<String>,
        val blocksSave: Boolean = false
    )

    private fun digitsOnlyFast(raw: String?): String {
        if (raw.isNullOrEmpty()) return ""
        var count = 0
        for (i in 0 until raw.length) {
            if (raw[i] in '0'..'9') count++
        }
        if (count == 0) return ""
        if (count == raw.length) return raw
        val sb = StringBuilder(count)
        for (i in 0 until raw.length) {
            val c = raw[i]
            if (c in '0'..'9') sb.append(c)
        }
        return sb.toString()
    }

    fun normalizePhoneForDuplicate(raw: String?): String {
        val digits = digitsOnlyFast(raw)
        if (digits.isEmpty()) return ""
        return when {
            digits.length == 11 && digits[0] == '0' -> digits.substring(1)
            digits.length == 12 && digits.startsWith("91") -> digits.substring(2)
            digits.length == 13 && digits.startsWith("091") -> digits.substring(3)
            else -> digits
        }
    }

    fun normalizeAadhaarForDuplicate(raw: String?): String = digitsOnlyFast(raw)

    fun normalizeIdForDuplicate(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val sb = StringBuilder(raw.length)
        for (i in 0 until raw.length) {
            val c = raw[i]
            if (!c.isWhitespace()) sb.append(c.uppercaseChar())
        }
        return sb.toString()
    }

    private fun Customer.effectiveBankCustomerId(): String =
        bankCustomerId.ifBlank { ifsc }

    fun displayCustomerId(customer: Customer): String =
        customer.bankCustomerId.ifBlank { customer.ifsc }.ifBlank { customer.id }

    private fun extractPhoneTokensForDuplicate(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        var hasDelim = false
        for (i in 0 until raw.length) {
            val c = raw[i]
            if (c == ',' || c == '/' || c == ';' || c == '&' || c == '\n') {
                hasDelim = true
                break
            }
        }
        if (!hasDelim) {
            val norm = normalizePhoneForDuplicate(raw)
            return if (norm.length >= 10) listOf(norm) else emptyList()
        }
        val parts = raw.split(',', '/', ';', '&', '\n')
        return parts.map { normalizePhoneForDuplicate(it) }.filter { it.length >= 10 }.distinct()
    }

    fun findCustomerDuplicates(
        draft: CustomerDuplicateDraft,
        existingCustomers: List<Customer>
    ): List<CustomerDuplicateMatch> {
        val dMobTokens = extractPhoneTokensForDuplicate(draft.mobile)
        val dAadhaar = normalizeAadhaarForDuplicate(draft.aadhaar)
        val dOtherId = normalizeIdForDuplicate(draft.otherId)
        val dAccount = normalizeIdForDuplicate(draft.account)
        val dBankId = normalizeIdForDuplicate(draft.bankCustomerId.ifBlank { draft.ifsc })

        val hasAnyInput = dMobTokens.isNotEmpty() ||
            dAadhaar.length == 12 ||
            dOtherId.length >= 2 ||
            dAccount.length >= 3 ||
            dBankId.length >= 2

        if (!hasAnyInput) return emptyList()

        val excludeId = draft.id?.takeIf { it.isNotBlank() }

        val matches = mutableListOf<CustomerDuplicateMatch>()
        for (cust in existingCustomers) {
            if (excludeId != null && cust.id == excludeId) continue
            val fields = mutableListOf<String>()
            var blocksSave = false

            val cMobTokens = extractPhoneTokensForDuplicate(cust.mobile)
            if (dMobTokens.isNotEmpty() && dMobTokens.any { it in cMobTokens }) {
                fields.add("Mobile Number")
                blocksSave = true
            }

            val cAadhaar = normalizeAadhaarForDuplicate(cust.aadhaar)
            if (dAadhaar.length == 12 && cAadhaar == dAadhaar) {
                fields.add("Aadhaar Number")
            }

            val cOther = normalizeIdForDuplicate(cust.otherId)
            if (dOtherId.length >= 2 && cOther == dOtherId) {
                fields.add("PAN")
            }

            val cAcc = normalizeIdForDuplicate(cust.account)
            if (dAccount.length >= 3 && cAcc == dAccount) {
                fields.add("Bank Account No.")
            }

            val cBankId = normalizeIdForDuplicate(cust.effectiveBankCustomerId())
            if (dBankId.length >= 2 && cBankId == dBankId) {
                fields.add("Customer ID (Bank CIF)")
            }

            if (fields.isNotEmpty()) {
                matches.add(CustomerDuplicateMatch(customer = cust, matchedFields = fields.distinct(), blocksSave = blocksSave))
            }
        }
        return matches
    }

    fun findRelatedCustomerSuggestions(
        customer: Customer,
        allCustomers: List<Customer>
    ): List<CustomerDuplicateMatch> {
        val alreadyLinkedIds = customer.links.map { it.targetId }.toSet()
        val draft = CustomerDuplicateDraft(
            id = customer.id,
            mobile = customer.mobile,
            altMobile = customer.altMobile,
            aadhaar = customer.aadhaar,
            otherId = customer.otherId,
            account = customer.account,
            bankCustomerId = customer.bankCustomerId,
            ifsc = customer.ifsc
        )
        return findCustomerDuplicates(draft, allCustomers)
            .filter { it.customer.id !in alreadyLinkedIds }
    }

    // =========================================================================
    // Advanced Financial Analytics (4 Categories × Mon-Sun Weekly / Monthly / Yearly)
    // =========================================================================

    enum class AnalyticsCategory(val key: String, val title: String) {
        OVERALL("overall", "Overall"),
        APPRAISER_1("appraiser1", "AP1"),
        APPRAISER_2("appraiser2", "AP2"),
        HELPER("helper", "H")
    }

    enum class AnalyticsPeriodMode(val key: String, val title: String) {
        WEEKLY("weekly", "Weekly"),
        MONTHLY("monthly", "Monthly"),
        YEARLY("yearly", "Yearly"),
        CUSTOM("custom", "Custom")
    }

    data class CalendarPeriodOption(
        val key: String, // e.g. "2026-01-01..2026-01-04", "2026-01", "2026"
        val startDate: String,
        val endDate: String,
        val label: String,
        val shortLabel: String
    )

    data class AdvancedAnalyticsPoint(
        val key: String,
        val startDate: String,
        val endDate: String,
        val label: String,
        val shortLabel: String,
        val earned: Double,
        val settled: Double,
        val pending: Double,
        val a1Earned: Double,
        val a2Earned: Double,
        val a1Settled: Double,
        val a2Settled: Double,
        val helperEarned: Double,
        val helperSettled: Double
    )

    data class CategoryHistoryItem(
        val id: String,
        val date: String,
        val kind: String, // "loan", "inspection", "adjustment", "settlement"
        val title: String,
        val subtitle: String,
        val amount: Double,
        val secondaryLabel: String = ""
    )

    data class PeriodDrillDownData(
        val option: CalendarPeriodOption,
        val earned: Double,
        val settled: Double,
        val pending: Double,
        val a1Earned: Double,
        val a2Earned: Double,
        val helperEarned: Double,
        val items: List<CategoryHistoryItem>
    )

    data class PersonComparisonMetrics(
        val key: String,
        val name: String,
        val loanEarned: Double,
        val inspectionEarned: Double,
        val adjustmentNet: Double,
        val totalEarned: Double,
        val settled: Double,
        val pending: Double,
        val helperPendingAllocation: Double = 0.0
    )

    data class PeriodComparisonMetrics(
        val previousStartDate: String,
        val previousEndDate: String,
        val previousLabel: String,
        val previousEarned: Double,
        val previousSettled: Double,
        val deltaEarned: Double,
        val deltaPercent: Double?
    )

    data class AdvancedAnalyticsSummary(
        val category: AnalyticsCategory,
        val mode: AnalyticsPeriodMode,
        val fromOption: CalendarPeriodOption,
        val toOption: CalendarPeriodOption,
        val isRangeValid: Boolean,
        val totalEarned: Double,
        val totalSettled: Double,
        val totalPending: Double,
        val a1Earned: Double,
        val a2Earned: Double,
        val a1Settled: Double,
        val a2Settled: Double,
        val a1Pending: Double,
        val a2Pending: Double,
        val helperEarned: Double,
        val helperSettled: Double,
        val helperPending: Double,
        val helperA1Allocation: Double = 0.0,
        val helperA2Allocation: Double = 0.0,
        val teamComparisons: List<PersonComparisonMetrics> = emptyList(),
        val periodComparison: PeriodComparisonMetrics? = null,
        val insights: List<String> = emptyList(),
        val series: List<AdvancedAnalyticsPoint>,
        val history: List<CategoryHistoryItem>
    )

    private val shortMonthNames = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
    private val fullMonthNames = listOf(
        "January", "February", "March", "April", "May", "June",
        "July", "August", "September", "October", "November", "December"
    )

    fun getAllAvailableAnalyticsYears(
        loans: List<Loan>,
        inspections: List<Inspection>,
        receivables: List<Receivable>,
        payments: List<Payment> = emptyList(),
        fallbackYear: Int = LocalDate.now().year
    ): List<Int> {
        val years = mutableSetOf<Int>()
        years.add(fallbackYear)
        loans.forEach { parseDateOrNull(it.date)?.year?.let(years::add) }
        inspections.forEach { parseDateOrNull(it.date)?.year?.let(years::add) }
        payments.forEach { if (it.status != "reversed") parseDateOrNull(it.date)?.year?.let(years::add) }
        receivables.forEach { rec ->
            parseDateOrNull(rec.sourceDate)?.year?.let(years::add)
            rec.payments.forEach { p -> parseDateOrNull(p.date)?.year?.let(years::add) }
        }
        return years.sorted()
    }

    /**
     * Generates standard Monday-to-Sunday calendar weeks numbered separately inside a given month,
     * allowing partial first and last weeks, matching e.g.:
     * "Week 1 (01 Jan – 04 Jan 2026)", "Week 2 (05 Jan – 11 Jan 2026)".
     */
    fun getMonthCalendarWeekOptions(year: Int, month: Int): List<CalendarPeriodOption> {
        val safeMonth = month.coerceIn(1, 12)
        val firstOfMonth = LocalDate.of(year, safeMonth, 1)
        val daysInMonth = firstOfMonth.lengthOfMonth()
        val mShort = shortMonthNames[safeMonth - 1]
        val list = mutableListOf<CalendarPeriodOption>()
        var day = 1
        var weekNum = 1
        while (day <= daysInMonth) {
            val start = LocalDate.of(year, safeMonth, day)
            val daysToSunday = 7 - start.dayOfWeek.value // Mon=1 -> 6, Sun=7 -> 0
            val endDay = min(daysInMonth, day + daysToSunday)
            val end = LocalDate.of(year, safeMonth, endDay)
            val sIso = start.format(isoFormatter)
            val eIso = end.format(isoFormatter)
            val d1 = start.dayOfMonth.toString().padStart(2, '0')
            val d2 = end.dayOfMonth.toString().padStart(2, '0')
            list.add(
                CalendarPeriodOption(
                    key = "$sIso..$eIso",
                    startDate = sIso,
                    endDate = eIso,
                    label = "Week $weekNum ($d1 $mShort – $d2 $mShort $year)",
                    shortLabel = "W$weekNum $mShort '${(year % 100).toString().padStart(2, '0')}\n$d1–$d2"
                )
            )
            day = endDay + 1
            weekNum++
        }
        return list
    }

    fun getCalendarWeekOptions(years: List<Int>): List<CalendarPeriodOption> {
        val sortedYears = if (years.isEmpty()) listOf(LocalDate.now().year) else years.distinct().sorted()
        val options = mutableListOf<CalendarPeriodOption>()
        for (yr in sortedYears) {
            for (m in 1..12) {
                options.addAll(getMonthCalendarWeekOptions(yr, m))
            }
        }
        return options
    }

    fun getCalendarMonthOptions(years: List<Int>): List<CalendarPeriodOption> {
        val sortedYears = if (years.isEmpty()) listOf(LocalDate.now().year) else years.distinct().sorted()
        val options = mutableListOf<CalendarPeriodOption>()
        for (yr in sortedYears) {
            for (m in 1..12) {
                val start = LocalDate.of(yr, m, 1)
                val end = start.withDayOfMonth(start.lengthOfMonth())
                val key = "$yr-${m.toString().padStart(2, '0')}"
                options.add(
                    CalendarPeriodOption(
                        key = key,
                        startDate = start.format(isoFormatter),
                        endDate = end.format(isoFormatter),
                        label = "${fullMonthNames[m - 1]} $yr",
                        shortLabel = "${shortMonthNames[m - 1]} '${(yr % 100).toString().padStart(2, '0')}"
                    )
                )
            }
        }
        return options
    }

    fun getCalendarYearOptions(years: List<Int>): List<CalendarPeriodOption> {
        val sortedYears = if (years.isEmpty()) listOf(LocalDate.now().year) else years.distinct().sorted()
        return sortedYears.map { yr ->
            CalendarPeriodOption(
                key = yr.toString(),
                startDate = "$yr-01-01",
                endDate = "$yr-12-31",
                label = yr.toString(),
                shortLabel = yr.toString()
            )
        }
    }

    fun getCustomRangePeriodOptions(startDate: LocalDate, endDate: LocalDate): List<CalendarPeriodOption> {
        if (startDate.isAfter(endDate)) return emptyList()
        val spanDays = ChronoUnit.DAYS.between(startDate, endDate) + 1
        val out = mutableListOf<CalendarPeriodOption>()
        if (spanDays <= 31L) {
            var d = startDate
            while (!d.isAfter(endDate)) {
                val iso = d.format(isoFormatter)
                val dayPad = d.dayOfMonth.toString().padStart(2, '0')
                val mShort = shortMonthNames[d.monthValue - 1]
                out.add(
                    CalendarPeriodOption(
                        key = "$iso..$iso",
                        startDate = iso,
                        endDate = iso,
                        label = "$dayPad $mShort ${d.year}",
                        shortLabel = "$dayPad $mShort"
                    )
                )
                d = d.plusDays(1)
            }
        } else if (spanDays <= 120L) {
            var cur = startDate
            var idx = 1
            while (!cur.isAfter(endDate)) {
                val daysToSunday = 7 - cur.dayOfWeek.value
                val candidateEnd = cur.plusDays(daysToSunday.toLong())
                val bucketEnd = if (candidateEnd.isAfter(endDate)) endDate else candidateEnd
                val sIso = cur.format(isoFormatter)
                val eIso = bucketEnd.format(isoFormatter)
                val d1 = cur.dayOfMonth.toString().padStart(2, '0')
                val m1 = shortMonthNames[cur.monthValue - 1]
                val d2 = bucketEnd.dayOfMonth.toString().padStart(2, '0')
                val m2 = shortMonthNames[bucketEnd.monthValue - 1]
                out.add(
                    CalendarPeriodOption(
                        key = "$sIso..$eIso",
                        startDate = sIso,
                        endDate = eIso,
                        label = "Wk $idx ($d1 $m1 – $d2 $m2)",
                        shortLabel = "$d1 $m1–$d2"
                    )
                )
                cur = bucketEnd.plusDays(1)
                idx++
            }
        } else {
            var cur = startDate
            while (!cur.isAfter(endDate)) {
                val monthEnd = cur.withDayOfMonth(cur.lengthOfMonth())
                val bucketEnd = if (monthEnd.isAfter(endDate)) endDate else monthEnd
                val sIso = cur.format(isoFormatter)
                val eIso = bucketEnd.format(isoFormatter)
                val mShort = shortMonthNames[cur.monthValue - 1]
                val mFull = fullMonthNames[cur.monthValue - 1]
                out.add(
                    CalendarPeriodOption(
                        key = "$sIso..$eIso",
                        startDate = sIso,
                        endDate = eIso,
                        label = "$mFull ${cur.year}",
                        shortLabel = "$mShort '${(cur.year % 100).toString().padStart(2, '0')}"
                    )
                )
                cur = bucketEnd.plusDays(1)
            }
        }
        return out
    }

    private data class PeriodBreakdownTotals(
        val a1Earned: Double,
        val a1Settled: Double,
        val a1Pending: Double,
        val a2Earned: Double,
        val a2Settled: Double,
        val a2Pending: Double,
        val helperEarned: Double,
        val helperSettled: Double,
        val helperPending: Double,
        val a1LoanIncome: Double = 0.0,
        val a1InspectionIncome: Double = 0.0,
        val a1AdjustmentNet: Double = 0.0,
        val a2LoanIncome: Double = 0.0,
        val a2AdjustmentNet: Double = 0.0,
        val helperLoanIncome: Double = 0.0,
        val helperAdjustmentNet: Double = 0.0
    )

    private fun computePeriodBreakdown(
        startDate: String,
        endDate: String,
        loans: List<Loan>,
        inspections: List<Inspection>,
        payments: List<Payment>,
        receivables: List<Receivable>,
        settings: Settings
    ): PeriodBreakdownTotals {
        var a1LoanIncome = 0.0
        var a1InspectionIncome = 0.0
        var a1AdjustmentNet = 0.0
        var a1DirectCollected = 0.0
        var a2LoanIncome = 0.0
        var a2AdjustmentNet = 0.0
        var helperLoanIncome = 0.0
        var helperAdjustmentNet = 0.0

        for (loan in loans) {
            if (loan.isBankStaff) continue
            val d = loan.date.take(10)
            if (d.isBlank() || d !in startDate..endDate) continue
            val alloc = allocateFee(loan.charge, settings)
            a1LoanIncome += alloc.a1
            val ratio = if (loan.charge > 0) (min(loan.charge, max(0.0, loan.received)) / loan.charge).coerceIn(0.0, 1.0) else 1.0
            a1DirectCollected += roundTwoDecimals(alloc.a1 * ratio)
            a2LoanIncome += alloc.a2
            helperLoanIncome += alloc.helper
        }

        for (insp in inspections) {
            val d = insp.date.take(10)
            if (d.isBlank() || d !in startDate..endDate) continue
            val net = calculateInspectionNet(insp, settings)
            a1InspectionIncome += net
            a1DirectCollected += net
        }

        var recDeductA1 = 0.0
        var recPaidA1 = 0.0
        for (rec in receivables) {
            val sd = rec.sourceDate.take(10)
            val recAlloc = allocateFee(rec.amount, settings)
            if (sd.isNotBlank() && sd in startDate..endDate) {
                a1AdjustmentNet -= recAlloc.a1
                recDeductA1 += recAlloc.a1
                a2AdjustmentNet -= recAlloc.a2
                helperAdjustmentNet -= recAlloc.helper
            }
            for (p in rec.payments) {
                val pd = p.date.take(10)
                if (pd.isNotBlank() && pd in startDate..endDate) {
                    val pAlloc = allocateFee(p.amount, settings)
                    a1AdjustmentNet += pAlloc.a1
                    recPaidA1 += pAlloc.a1
                    a2AdjustmentNet += pAlloc.a2
                    helperAdjustmentNet += pAlloc.helper
                }
            }
        }

        var a2Settled = 0.0
        var helperSettled = 0.0
        for (payment in payments) {
            if (payment.status == "reversed") continue
            val d = payment.date.take(10)
            if (d.isBlank() || d !in startDate..endDate) continue
            when (payment.acct) {
                "a2" -> a2Settled += payment.amount
                "hA1", "hA2" -> helperSettled += payment.amount
            }
        }

        val rA1Loan = roundTwoDecimals(a1LoanIncome)
        val rA1Insp = roundTwoDecimals(a1InspectionIncome)
        val rA1Adj = roundTwoDecimals(a1AdjustmentNet)
        val rA1Earned = roundTwoDecimals(a1LoanIncome + a1InspectionIncome + a1AdjustmentNet)
        val rawA1Settled = roundTwoDecimals(a1DirectCollected - recDeductA1 + recPaidA1)
        val rA1Settled = max(0.0, min(max(0.0, rA1Earned), rawA1Settled))
        val rA1Pending = max(0.0, roundTwoDecimals(rA1Earned - rA1Settled))

        val rA2Loan = roundTwoDecimals(a2LoanIncome)
        val rA2Adj = roundTwoDecimals(a2AdjustmentNet)
        val rA2Earned = roundTwoDecimals(a2LoanIncome + a2AdjustmentNet)
        val rA2Settled = roundTwoDecimals(a2Settled)
        val rA2Pending = max(0.0, roundTwoDecimals(rA2Earned - rA2Settled))

        val rHelperLoan = roundTwoDecimals(helperLoanIncome)
        val rHelperAdj = roundTwoDecimals(helperAdjustmentNet)
        val rHelperEarned = roundTwoDecimals(helperLoanIncome + helperAdjustmentNet)
        val rHelperSettled = roundTwoDecimals(helperSettled)
        val rHelperPending = max(0.0, roundTwoDecimals(rHelperEarned - rHelperSettled))

        return PeriodBreakdownTotals(
            a1Earned = rA1Earned,
            a1Settled = rA1Settled,
            a1Pending = rA1Pending,
            a2Earned = rA2Earned,
            a2Settled = rA2Settled,
            a2Pending = rA2Pending,
            helperEarned = rHelperEarned,
            helperSettled = rHelperSettled,
            helperPending = rHelperPending,
            a1LoanIncome = rA1Loan,
            a1InspectionIncome = rA1Insp,
            a1AdjustmentNet = rA1Adj,
            a2LoanIncome = rA2Loan,
            a2AdjustmentNet = rA2Adj,
            helperLoanIncome = rHelperLoan,
            helperAdjustmentNet = rHelperAdj
        )
    }

    private fun extractCategoryTotals(category: AnalyticsCategory, b: PeriodBreakdownTotals): Triple<Double, Double, Double> {
        return when (category) {
            // Overall = Total Income (AP1 + AP2 + H)
            AnalyticsCategory.OVERALL -> Triple(
                roundTwoDecimals(b.a1Earned + b.a2Earned + b.helperEarned),
                roundTwoDecimals(b.a1Settled + b.a2Settled + b.helperSettled),
                roundTwoDecimals(b.a1Pending + b.a2Pending + b.helperPending)
            )
            AnalyticsCategory.APPRAISER_1 -> Triple(b.a1Earned, b.a1Settled, b.a1Pending)
            AnalyticsCategory.APPRAISER_2 -> Triple(b.a2Earned, b.a2Settled, b.a2Pending)
            AnalyticsCategory.HELPER -> Triple(b.helperEarned, b.helperSettled, b.helperPending)
        }
    }

    fun getAnalyticsPeriodDrillDown(
        category: AnalyticsCategory,
        option: CalendarPeriodOption,
        loans: List<Loan>,
        inspections: List<Inspection>,
        payments: List<Payment>,
        receivables: List<Receivable>,
        customers: List<Customer>,
        settings: Settings
    ): PeriodDrillDownData {
        val custMap = customers.associateBy { it.id }
        val items = mutableListOf<CategoryHistoryItem>()
        val start = option.startDate
        val end = option.endDate

        for (loan in loans) {
            if (loan.isBankStaff) continue
            val d = loan.date.take(10)
            if (d.isBlank() || d !in start..end) continue
            val alloc = allocateFee(loan.charge, settings)
            val amt = when (category) {
                AnalyticsCategory.OVERALL -> roundTwoDecimals(alloc.a1 + alloc.a2 + alloc.helper)
                AnalyticsCategory.APPRAISER_1 -> alloc.a1
                AnalyticsCategory.APPRAISER_2 -> alloc.a2
                AnalyticsCategory.HELPER -> alloc.helper
            }
            val custName = custMap[loan.cid]?.name ?: "Customer"
            val tag = normalizeLoanType(loan.loanType).ifBlank { "Loan" }
            items.add(
                CategoryHistoryItem(
                    id = "loan_${loan.id}",
                    date = d,
                    kind = "loan",
                    title = "${loan.ledger.ifBlank { "Gold Loan" }} · $custName",
                    subtitle = "$tag · Principal ${formatInr(loan.amount)} · Fee ${formatInr(loan.charge)}",
                    amount = amt,
                    secondaryLabel = if (category == AnalyticsCategory.OVERALL) {
                        "AP1 ${formatInr(alloc.a1)} + AP2 ${formatInr(alloc.a2)} + H ${formatInr(alloc.helper)}"
                    } else ""
                )
            )
        }

        if (category == AnalyticsCategory.OVERALL || category == AnalyticsCategory.APPRAISER_1) {
            for (insp in inspections) {
                val d = insp.date.take(10)
                if (d.isBlank() || d !in start..end) continue
                val net = calculateInspectionNet(insp, settings)
                if (net <= 0 && insp.charge <= 0) continue
                items.add(
                    CategoryHistoryItem(
                        id = "insp_${insp.id}",
                        date = d,
                        kind = "inspection",
                        title = "Inspection · ${insp.branch.ifBlank { "Branch" }}",
                        subtitle = "${insp.packets} pkts · Received ${formatInr(insp.received)} / ${formatInr(insp.charge)}",
                        amount = net,
                        secondaryLabel = if (insp.received < insp.charge) "Receivable due" else "Received"
                    )
                )
            }
        }

        for (rec in receivables) {
            val sd = rec.sourceDate.take(10)
            val label = rec.description.ifBlank { rec.id }
            if (sd.isNotBlank() && sd in start..end) {
                val recAlloc = allocateFee(rec.amount, settings)
                val amt = -when (category) {
                    AnalyticsCategory.OVERALL -> roundTwoDecimals(recAlloc.a1 + recAlloc.a2 + recAlloc.helper)
                    AnalyticsCategory.APPRAISER_1 -> recAlloc.a1
                    AnalyticsCategory.APPRAISER_2 -> recAlloc.a2
                    AnalyticsCategory.HELPER -> recAlloc.helper
                }
                if (amt != 0.0) {
                    items.add(
                        CategoryHistoryItem(
                            id = "rec_src_${rec.id}",
                            date = sd,
                            kind = "adjustment",
                            title = "Income Adjustment · $label",
                            subtitle = "Unreceived adjustment (${formatInr(rec.amount)} total)",
                            amount = amt,
                            secondaryLabel = "Deducted"
                        )
                    )
                }
            }
            for (p in rec.payments) {
                val pd = p.date.take(10)
                if (pd.isNotBlank() && pd in start..end) {
                    val pAlloc = allocateFee(p.amount, settings)
                    val amt = when (category) {
                        AnalyticsCategory.OVERALL -> roundTwoDecimals(pAlloc.a1 + pAlloc.a2 + pAlloc.helper)
                        AnalyticsCategory.APPRAISER_1 -> pAlloc.a1
                        AnalyticsCategory.APPRAISER_2 -> pAlloc.a2
                        AnalyticsCategory.HELPER -> pAlloc.helper
                    }
                    if (amt != 0.0) {
                        items.add(
                            CategoryHistoryItem(
                                id = "rec_pay_${rec.id}_${p.id}",
                                date = pd,
                                kind = "adjustment",
                                title = "Adjustment Received · $label",
                                subtitle = p.reference.ifBlank { "Pending collection received" },
                                amount = amt,
                                secondaryLabel = "Recovered"
                            )
                        )
                    }
                }
            }
        }

        for (payment in payments) {
            if (payment.status == "reversed") continue
            val d = payment.date.take(10)
            if (d.isBlank() || d !in start..end) continue
            val include = when (category) {
                AnalyticsCategory.OVERALL -> payment.acct == "a2" || payment.acct == "hA1" || payment.acct == "hA2"
                AnalyticsCategory.APPRAISER_1 -> false
                AnalyticsCategory.APPRAISER_2 -> payment.acct == "a2"
                AnalyticsCategory.HELPER -> payment.acct == "hA1" || payment.acct == "hA2"
            }
            if (include) {
                val acctLabel = when (payment.acct) {
                    "a2" -> settings.appraiser2Name
                    "hA1" -> "${settings.helperName} (via ${settings.appraiser1Name})"
                    else -> "${settings.helperName} (via ${settings.appraiser2Name})"
                }
                items.add(
                    CategoryHistoryItem(
                        id = "pay_${payment.id}",
                        date = d,
                        kind = "settlement",
                        title = "Settlement · $acctLabel",
                        subtitle = payment.note.ifBlank { "Settlement payment recorded" },
                        amount = payment.amount,
                        secondaryLabel = "Paid"
                    )
                )
            }
        }

        val breakdown = computePeriodBreakdown(start, end, loans, inspections, payments, receivables, settings)
        val (earned, settled, pending) = extractCategoryTotals(category, breakdown)

        return PeriodDrillDownData(
            option = option,
            earned = earned,
            settled = settled,
            pending = pending,
            a1Earned = breakdown.a1Earned,
            a2Earned = breakdown.a2Earned,
            helperEarned = breakdown.helperEarned,
            items = items.sortedByDescending { it.date }
        )
    }

    fun calculateAdvancedAnalytics(
        category: AnalyticsCategory,
        mode: AnalyticsPeriodMode,
        fromKey: String?,
        toKey: String?,
        loans: List<Loan>,
        inspections: List<Inspection>,
        payments: List<Payment>,
        receivables: List<Receivable>,
        customers: List<Customer>,
        settings: Settings,
        today: LocalDate = LocalDate.now(),
        customStartDate: String? = null,
        customEndDate: String? = null
    ): AdvancedAnalyticsSummary {
        val years = getAllAvailableAnalyticsYears(loans, inspections, receivables, payments, today.year)
        val fromOption: CalendarPeriodOption
        val toOption: CalendarPeriodOption
        val selectedOptions: List<CalendarPeriodOption>
        val isRangeValid: Boolean

        if (mode == AnalyticsPeriodMode.CUSTOM) {
            val defaultStart = today.withDayOfMonth(1)
            val parsedStart = parseDateOrNull(customStartDate) ?: defaultStart
            val parsedEnd = parseDateOrNull(customEndDate) ?: today
            val sIso = parsedStart.format(isoFormatter)
            val eIso = parsedEnd.format(isoFormatter)
            fromOption = CalendarPeriodOption(
                key = sIso,
                startDate = sIso,
                endDate = sIso,
                label = formatDateDisplay(sIso),
                shortLabel = formatDateDisplay(sIso)
            )
            toOption = CalendarPeriodOption(
                key = eIso,
                startDate = eIso,
                endDate = eIso,
                label = formatDateDisplay(eIso),
                shortLabel = formatDateDisplay(eIso)
            )
            isRangeValid = !parsedStart.isAfter(parsedEnd)
            selectedOptions = if (isRangeValid) getCustomRangePeriodOptions(parsedStart, parsedEnd) else emptyList()
        } else {
            val allOptions = when (mode) {
                AnalyticsPeriodMode.WEEKLY -> getCalendarWeekOptions(years)
                AnalyticsPeriodMode.MONTHLY -> getCalendarMonthOptions(years)
                AnalyticsPeriodMode.YEARLY -> getCalendarYearOptions(years)
                AnalyticsPeriodMode.CUSTOM -> emptyList()
            }
            val fallbackOpt = allOptions.lastOrNull() ?: CalendarPeriodOption(
                key = today.year.toString(),
                startDate = "${today.year}-01-01",
                endDate = "${today.year}-12-31",
                label = today.year.toString(),
                shortLabel = today.year.toString()
            )
            val defaultStartIdx = when (mode) {
                AnalyticsPeriodMode.WEEKLY -> {
                    val ymPrefix = "${today.year}-${today.monthValue.toString().padStart(2, '0')}"
                    allOptions.indexOfFirst { it.startDate.startsWith(ymPrefix) }.takeIf { it >= 0 } ?: 0
                }
                AnalyticsPeriodMode.MONTHLY -> {
                    val yPrefix = "${today.year}-01"
                    allOptions.indexOfFirst { it.key == yPrefix }.takeIf { it >= 0 } ?: 0
                }
                AnalyticsPeriodMode.YEARLY, AnalyticsPeriodMode.CUSTOM -> 0
            }
            val defaultEndIdx = when (mode) {
                AnalyticsPeriodMode.WEEKLY -> {
                    val ymPrefix = "${today.year}-${today.monthValue.toString().padStart(2, '0')}"
                    allOptions.indexOfLast { it.startDate.startsWith(ymPrefix) }.takeIf { it >= 0 } ?: (allOptions.lastIndex)
                }
                AnalyticsPeriodMode.MONTHLY -> {
                    val yPrefix = "${today.year}-12"
                    allOptions.indexOfLast { it.key == yPrefix }.takeIf { it >= 0 } ?: (allOptions.lastIndex)
                }
                AnalyticsPeriodMode.YEARLY, AnalyticsPeriodMode.CUSTOM -> allOptions.lastIndex
            }

            val fromIdx = fromKey?.let { k -> allOptions.indexOfFirst { it.key == k } }?.takeIf { it >= 0 } ?: defaultStartIdx
            val toIdx = toKey?.let { k -> allOptions.indexOfFirst { it.key == k } }?.takeIf { it >= 0 } ?: defaultEndIdx

            fromOption = allOptions.getOrElse(fromIdx) { fallbackOpt }
            toOption = allOptions.getOrElse(toIdx) { fallbackOpt }
            isRangeValid = fromOption.startDate <= toOption.startDate
            selectedOptions = if (isRangeValid && fromIdx <= toIdx) allOptions.subList(fromIdx, toIdx + 1) else emptyList()
        }

        if (!isRangeValid) {
            return AdvancedAnalyticsSummary(
                category = category,
                mode = mode,
                fromOption = fromOption,
                toOption = toOption,
                isRangeValid = false,
                totalEarned = 0.0,
                totalSettled = 0.0,
                totalPending = 0.0,
                a1Earned = 0.0,
                a2Earned = 0.0,
                a1Settled = 0.0,
                a2Settled = 0.0,
                a1Pending = 0.0,
                a2Pending = 0.0,
                helperEarned = 0.0,
                helperSettled = 0.0,
                helperPending = 0.0,
                series = emptyList(),
                history = emptyList()
            )
        }

        val series = selectedOptions.map { opt ->
            val b = computePeriodBreakdown(opt.startDate, opt.endDate, loans, inspections, payments, receivables, settings)
            val (earned, settled, pending) = extractCategoryTotals(category, b)
            AdvancedAnalyticsPoint(
                key = opt.key,
                startDate = opt.startDate,
                endDate = opt.endDate,
                label = opt.label,
                shortLabel = opt.shortLabel,
                earned = earned,
                settled = settled,
                pending = pending,
                a1Earned = b.a1Earned,
                a2Earned = b.a2Earned,
                a1Settled = b.a1Settled,
                a2Settled = b.a2Settled,
                helperEarned = b.helperEarned,
                helperSettled = b.helperSettled
            )
        }

        val totalBreakdown = computePeriodBreakdown(
            fromOption.startDate,
            toOption.endDate,
            loans,
            inspections,
            payments,
            receivables,
            settings
        )
        val (totEarned, totSettled, totPending) = extractCategoryTotals(category, totalBreakdown)

        val helperA1Share = roundTwoDecimals(totalBreakdown.helperPending / 2.0)
        val helperA2Share = roundTwoDecimals(totalBreakdown.helperPending - helperA1Share)

        val teamComparisons = listOf(
            PersonComparisonMetrics(
                key = "appraiser1",
                name = settings.appraiser1Name,
                loanEarned = totalBreakdown.a1LoanIncome,
                inspectionEarned = totalBreakdown.a1InspectionIncome,
                adjustmentNet = totalBreakdown.a1AdjustmentNet,
                totalEarned = totalBreakdown.a1Earned,
                settled = totalBreakdown.a1Settled,
                pending = totalBreakdown.a1Pending,
                helperPendingAllocation = helperA1Share
            ),
            PersonComparisonMetrics(
                key = "appraiser2",
                name = settings.appraiser2Name,
                loanEarned = totalBreakdown.a2LoanIncome,
                inspectionEarned = 0.0,
                adjustmentNet = totalBreakdown.a2AdjustmentNet,
                totalEarned = totalBreakdown.a2Earned,
                settled = totalBreakdown.a2Settled,
                pending = totalBreakdown.a2Pending,
                helperPendingAllocation = helperA2Share
            ),
            PersonComparisonMetrics(
                key = "helper",
                name = settings.helperName,
                loanEarned = totalBreakdown.helperLoanIncome,
                inspectionEarned = 0.0,
                adjustmentNet = totalBreakdown.helperAdjustmentNet,
                totalEarned = totalBreakdown.helperEarned,
                settled = totalBreakdown.helperSettled,
                pending = totalBreakdown.helperPending,
                helperPendingAllocation = totalBreakdown.helperPending
            )
        )

        val rangeStartDate = parseDateOrNull(fromOption.startDate) ?: today
        val rangeEndDate = parseDateOrNull(toOption.endDate) ?: today
        val periodComparison = run {
            val prevRange = computePreviousPeriodRange(mode, rangeStartDate, rangeEndDate)
            val prevBreakdown = computePeriodBreakdown(
                prevRange.first.format(isoFormatter),
                prevRange.second.format(isoFormatter),
                loans,
                inspections,
                payments,
                receivables,
                settings
            )
            val (prevEarned, prevSettled, _) = extractCategoryTotals(category, prevBreakdown)
            val delta = roundTwoDecimals(totEarned - prevEarned)
            val pct = if (abs(prevEarned) > 0.001) roundTwoDecimals((delta / abs(prevEarned)) * 100.0) else null
            val prevStartStr = prevRange.first.format(isoFormatter)
            val prevEndStr = prevRange.second.format(isoFormatter)
            PeriodComparisonMetrics(
                previousStartDate = prevStartStr,
                previousEndDate = prevEndStr,
                previousLabel = "${formatDateDisplay(prevStartStr)} – ${formatDateDisplay(prevEndStr)}",
                previousEarned = prevEarned,
                previousSettled = prevSettled,
                deltaEarned = delta,
                deltaPercent = pct
            )
        }

        val insights = buildAnalyticsInsights(
            category = category,
            settings = settings,
            totalEarned = totEarned,
            totalSettled = totSettled,
            totalPending = totPending,
            breakdown = totalBreakdown,
            helperA1Share = helperA1Share,
            helperA2Share = helperA2Share,
            periodComparison = periodComparison,
            series = series
        )

        val overallRangeOpt = CalendarPeriodOption(
            key = "${fromOption.startDate}..${toOption.endDate}",
            startDate = fromOption.startDate,
            endDate = toOption.endDate,
            label = "${fromOption.label} to ${toOption.label}",
            shortLabel = ""
        )
        val drill = getAnalyticsPeriodDrillDown(
            category = category,
            option = overallRangeOpt,
            loans = loans,
            inspections = inspections,
            payments = payments,
            receivables = receivables,
            customers = customers,
            settings = settings
        )

        return AdvancedAnalyticsSummary(
            category = category,
            mode = mode,
            fromOption = fromOption,
            toOption = toOption,
            isRangeValid = true,
            totalEarned = totEarned,
            totalSettled = totSettled,
            totalPending = totPending,
            a1Earned = totalBreakdown.a1Earned,
            a2Earned = totalBreakdown.a2Earned,
            a1Settled = totalBreakdown.a1Settled,
            a2Settled = totalBreakdown.a2Settled,
            a1Pending = totalBreakdown.a1Pending,
            a2Pending = totalBreakdown.a2Pending,
            helperEarned = totalBreakdown.helperEarned,
            helperSettled = totalBreakdown.helperSettled,
            helperPending = totalBreakdown.helperPending,
            helperA1Allocation = helperA1Share,
            helperA2Allocation = helperA2Share,
            teamComparisons = teamComparisons,
            periodComparison = periodComparison,
            insights = insights,
            series = series,
            history = drill.items
        )
    }

    private fun computePreviousPeriodRange(
        mode: AnalyticsPeriodMode,
        start: LocalDate,
        end: LocalDate
    ): Pair<LocalDate, LocalDate> {
        if (mode == AnalyticsPeriodMode.YEARLY && start.monthValue == 1 && start.dayOfMonth == 1 && end.monthValue == 12 && end.dayOfMonth == 31) {
            val yearSpan = (end.year - start.year + 1).coerceAtLeast(1)
            return LocalDate.of(start.year - yearSpan, 1, 1) to LocalDate.of(start.year - 1, 12, 31)
        }
        if (mode == AnalyticsPeriodMode.MONTHLY && start.dayOfMonth == 1 && end.dayOfMonth == end.lengthOfMonth()) {
            val months = ((end.year - start.year) * 12 + (end.monthValue - start.monthValue) + 1).coerceAtLeast(1)
            val prevStart = start.minusMonths(months.toLong())
            val prevEnd = start.minusDays(1)
            return prevStart to prevEnd
        }
        val days = ChronoUnit.DAYS.between(start, end).coerceAtLeast(0) + 1
        val prevEnd = start.minusDays(1)
        val prevStart = prevEnd.minusDays(days - 1)
        return prevStart to prevEnd
    }

    private fun buildAnalyticsInsights(
        category: AnalyticsCategory,
        settings: Settings,
        totalEarned: Double,
        totalSettled: Double,
        totalPending: Double,
        breakdown: PeriodBreakdownTotals,
        helperA1Share: Double,
        helperA2Share: Double,
        periodComparison: PeriodComparisonMetrics,
        series: List<AdvancedAnalyticsPoint>
    ): List<String> {
        val list = mutableListOf<String>()
        if (breakdown.a1Earned != breakdown.a2Earned) {
            val diff = roundTwoDecimals(abs(breakdown.a1Earned - breakdown.a2Earned))
            if (breakdown.a1InspectionIncome != 0.0) {
                list.add(
                    "${settings.appraiser1Name} earned ${formatInr(breakdown.a1Earned)} vs ${settings.appraiser2Name}'s ${formatInr(breakdown.a2Earned)} (${formatInr(diff)} difference): loan fee pools earned ${formatInr(breakdown.a1LoanIncome)} and ${formatInr(breakdown.a2LoanIncome)}, while Inspection income (${formatInr(breakdown.a1InspectionIncome)}) goes 100% to ${settings.appraiser1Name}."
                )
            } else {
                list.add(
                    "${settings.appraiser1Name} earned ${formatInr(breakdown.a1Earned)} vs ${settings.appraiser2Name}'s ${formatInr(breakdown.a2Earned)} based on configured fee split (${settings.split1}% / ${settings.split2}%)."
                )
            }
        } else if (breakdown.a1Earned > 0) {
            list.add(
                "${settings.appraiser1Name} and ${settings.appraiser2Name} earned equal income (${formatInr(breakdown.a1Earned)} each) with no inspection income in this range."
            )
        }

        if (totalEarned > 0) {
            val pct = roundTwoDecimals((totalSettled / totalEarned) * 100.0)
            list.add(
                "Collection rate is $pct% (${formatInr(totalSettled)} settled of ${formatInr(totalEarned)} earned; ${formatInr(totalPending)} pending)."
            )
        }

        if (periodComparison.previousEarned > 0 || totalEarned > 0) {
            val dir = if (periodComparison.deltaEarned >= 0) "up" else "down"
            val pctTxt = periodComparison.deltaPercent?.let { " (${if (it >= 0) "+" else ""}$it%)" } ?: ""
            list.add(
                "Earned income is $dir by ${formatInr(abs(periodComparison.deltaEarned))}$pctTxt compared to the prior period (${periodComparison.previousLabel}: ${formatInr(periodComparison.previousEarned)})."
            )
        }

        if (breakdown.helperPending > 0 && (category == AnalyticsCategory.OVERALL || category == AnalyticsCategory.HELPER)) {
            list.add(
                "${settings.helperName}'s full unpaid pending (${formatInr(breakdown.helperPending)}) is shared equally for responsibility: ${formatInr(helperA1Share)} (${settings.appraiser1Name}) + ${formatInr(helperA2Share)} (${settings.appraiser2Name})."
            )
        }

        val peak = series.maxByOrNull { it.earned }
        if (series.size > 1 && peak != null && peak.earned > 0) {
            list.add("Highest sub-period was ${peak.label} with ${formatInr(peak.earned)} earned.")
        }
        return list
    }

    fun validateExternalInspection(appraiserName: String, packets: Int, dates: List<String>): String {
        if (appraiserName.trim().isEmpty()) {
            return "External Bank Appraiser Name is required."
        }
        if (packets < 0 || packets > 100_000) {
            return "Number of packets must be between 0 and 1,00,000."
        }
        if (dates.any { parseDateOrNull(it) == null }) {
            return "All inspection dates must be valid YYYY-MM-DD dates."
        }
        return ""
    }

    // =========================================================================
    // Unified Normal Search (Customers, Gold Loans, Existing Customer Picker)
    // =========================================================================

    private fun stripCharsLower(s: String, stripSeparators: Boolean): String {
        val sb = StringBuilder(s.length)
        for (i in 0 until s.length) {
            val c = s[i]
            val skip = if (stripSeparators) {
                c.isWhitespace() || c == '.' || c == ',' || c == '/' || c == '-'
            } else {
                c.isWhitespace() || c == '-'
            }
            if (!skip) sb.append(c.lowercaseChar())
        }
        return sb.toString()
    }

    private fun fieldMatchesNeedle(
        fieldLower: String,
        needleLower: String,
        needleCompact: String,
        needleStripped: String
    ): Boolean {
        if (fieldLower.contains(needleLower)) return true
        if (needleCompact.isNotEmpty() && stripCharsLower(fieldLower, false).contains(needleCompact)) return true
        if (needleStripped.isNotEmpty() && stripCharsLower(fieldLower, true).contains(needleStripped)) return true
        return false
    }

    fun matchesSearchFields(fields: List<String?>, query: String?): Boolean {
        val q = (query ?: "").trim().lowercase()
        if (q.isEmpty()) return true

        val rawFields = ArrayList<String>(fields.size)
        for (f in fields) {
            val clean = f?.trim()
            if (!clean.isNullOrEmpty()) {
                rawFields.add(clean.lowercase())
            }
        }
        if (rawFields.isEmpty()) return false

        val qCompact = stripCharsLower(q, false)
        val qStripped = stripCharsLower(q, true)
        for (rf in rawFields) {
            if (fieldMatchesNeedle(rf, q, qCompact, qStripped)) return true
        }

        val tokens = q.split(' ', '\t', '\n').filter { it.isNotEmpty() }
        if (tokens.size <= 1) return false
        for (tok in tokens) {
            val tokCompact = stripCharsLower(tok, false)
            val tokStripped = stripCharsLower(tok, true)
            var tokMatched = false
            for (rf in rawFields) {
                if (fieldMatchesNeedle(rf, tok, tokCompact, tokStripped)) {
                    tokMatched = true
                    break
                }
            }
            if (!tokMatched) return false
        }
        return true
    }

    fun matchesCustomerQuery(cust: Customer?, query: String?): Boolean {
        if ((query ?: "").trim().isEmpty()) return true
        if (cust == null) return false
        return matchesSearchFields(
            listOf(
                cust.name,
                cust.mobile,
                cust.altMobile,
                cust.id,
                cust.address,
                cust.aadhaar,
                cust.otherId,
                cust.account,
                cust.bankCustomerId,
                cust.ifsc,
                cust.nominee,
                cust.nomineeRelation,
                cust.nomineeAge
            ),
            query
        )
    }

    fun matchesLoanQuery(
        loan: Loan?,
        cust: Customer?,
        query: String?,
        todayStr: String = LocalDate.now().format(isoFormatter)
    ): Boolean {
        if ((query ?: "").trim().isEmpty()) return true
        if (loan == null) return false
        val amtWhole = if (loan.amount % 1.0 == 0.0) loan.amount.toLong().toString() else loan.amount.toString()
        val chgWhole = if (loan.charge % 1.0 == 0.0) loan.charge.toLong().toString() else loan.charge.toString()
        return matchesSearchFields(
            listOf(
                loan.ledger,
                loan.loanAccountNumber,
                loan.loanType,
                loan.bankCustomerId,
                loan.altMobile,
                loan.nominee,
                loan.nomineeRelation,
                loan.nomineeAge,
                loan.notes,
                loan.id,
                loan.renewalStatus,
                getLoanRenewalState(loan, todayStr),
                amtWhole,
                loan.amount.toString(),
                formatInr(loan.amount),
                chgWhole,
                formatInr(loan.charge),
                loan.date,
                formatDateDisplay(loan.date),
                loan.renewal,
                formatDateDisplay(loan.renewal),
                cust?.name,
                cust?.mobile,
                cust?.altMobile,
                cust?.id,
                cust?.address,
                cust?.aadhaar,
                cust?.otherId,
                cust?.account,
                cust?.bankCustomerId,
                cust?.ifsc,
                cust?.nominee,
                cust?.nomineeRelation,
                cust?.nomineeAge
            ),
            query
        )
    }

    // =========================================================================
    // Gold Loan Natural Ledger Sorting & Duplicate Ledger Detection
    // =========================================================================

    enum class LoanSortOption(val label: String) {
        DATE_DESC("Date — Newest to Oldest"),
        DATE_ASC("Date — Oldest to Newest"),
        LEDGER_ASC("Ledger Number — Ascending"),
        LEDGER_DESC("Ledger Number — Descending"),
        ABOVE_THRESHOLD("Loans Above Threshold"),
        BELOW_THRESHOLD("Loans Below Threshold")
    }

    private val nonAlphaNumSplitRegex = Regex("[^A-Z0-9]+")

    fun compareLedgerNumbers(aRaw: String?, bRaw: String?): Int {
        val a = (aRaw ?: "").trim()
        val b = (bRaw ?: "").trim()
        if (a.isEmpty() && b.isEmpty()) return 0
        if (a.isEmpty()) return 1
        if (b.isEmpty()) return -1

        var ia = 0
        var ib = 0
        val lenA = a.length
        val lenB = b.length
        while (ia < lenA && ib < lenB) {
            val aIsDigit = a[ia] in '0'..'9'
            val bIsDigit = b[ib] in '0'..'9'
            if (aIsDigit && bIsDigit) {
                val startA = ia
                while (ia < lenA && a[ia] in '0'..'9') ia++
                val startB = ib
                while (ib < lenB && b[ib] in '0'..'9') ib++

                var nzA = startA
                while (nzA < ia && a[nzA] == '0') nzA++
                var nzB = startB
                while (nzB < ib && b[nzB] == '0') nzB++

                val sigLenA = ia - nzA
                val sigLenB = ib - nzB
                if (sigLenA != sigLenB) return sigLenA.compareTo(sigLenB)
                for (k in 0 until sigLenA) {
                    val cmp = a[nzA + k].compareTo(b[nzB + k])
                    if (cmp != 0) return cmp
                }
                val rawLenA = ia - startA
                val rawLenB = ib - startB
                if (rawLenA != rawLenB) return rawLenA.compareTo(rawLenB)
            } else if (aIsDigit != bIsDigit) {
                return if (aIsDigit) -1 else 1
            } else {
                val ca = a[ia].lowercaseChar()
                val cb = b[ib].lowercaseChar()
                if (ca != cb) return ca.compareTo(cb)
                ia++
                ib++
            }
        }
        if (ia != lenA || ib != lenB) return (lenA - ia).compareTo(lenB - ib)
        return a.compareTo(b, ignoreCase = true)
    }

    fun sortGoldLoans(
        loans: List<Loan>,
        sortBy: LoanSortOption = LoanSortOption.DATE_DESC,
        feeThreshold: Double = 500000.0
    ): List<Loan> {
        val safeThreshold = max(0.0, feeThreshold)
        val filtered = when (sortBy) {
            LoanSortOption.ABOVE_THRESHOLD -> loans.filter { it.amount > safeThreshold }
            LoanSortOption.BELOW_THRESHOLD -> loans.filter { it.amount <= safeThreshold }
            else -> loans
        }
        val dateDescComparator = Comparator<Loan> { a, b ->
            val dCmp = b.date.compareTo(a.date)
            if (dCmp != 0) dCmp else b.createdAt.compareTo(a.createdAt)
        }
        val dateAscComparator = Comparator<Loan> { a, b ->
            val dCmp = a.date.compareTo(b.date)
            if (dCmp != 0) dCmp else a.createdAt.compareTo(b.createdAt)
        }
        return when (sortBy) {
            LoanSortOption.DATE_ASC -> filtered.sortedWith { a, b ->
                val d = dateAscComparator.compare(a, b)
                if (d != 0) d else compareLedgerNumbers(a.ledger, b.ledger)
            }
            LoanSortOption.LEDGER_ASC -> filtered.sortedWith { a, b ->
                val l = compareLedgerNumbers(a.ledger, b.ledger)
                if (l != 0) l else dateDescComparator.compare(a, b)
            }
            LoanSortOption.LEDGER_DESC -> filtered.sortedWith { a, b ->
                val l = compareLedgerNumbers(b.ledger, a.ledger)
                if (l != 0) l else dateDescComparator.compare(a, b)
            }
            LoanSortOption.ABOVE_THRESHOLD,
            LoanSortOption.BELOW_THRESHOLD -> filtered.sortedWith { a, b ->
                val d = dateDescComparator.compare(a, b)
                if (d != 0) d else {
                    val amtCmp = b.amount.compareTo(a.amount)
                    if (amtCmp != 0) amtCmp else compareLedgerNumbers(b.ledger, a.ledger)
                }
            }
            LoanSortOption.DATE_DESC -> filtered.sortedWith { a, b ->
                val d = dateDescComparator.compare(a, b)
                if (d != 0) d else compareLedgerNumbers(b.ledger, a.ledger)
            }
        }
    }

    fun normalizeLedgerForDuplicate(raw: String?): String {
        val upper = (raw ?: "").trim().uppercase()
        if (upper.isEmpty()) return ""
        val tokens = upper.split(nonAlphaNumSplitRegex).filter { it.isNotEmpty() }
        return if (tokens.isNotEmpty()) tokens.joinToString("/") else upper.replace(Regex("\\s+"), "")
    }

    fun findLedgerDuplicates(ledger: String?, existingLoans: List<Loan>, excludeLoanId: String? = null): List<Loan> {
        val targetNorm = normalizeLedgerForDuplicate(ledger)
        if (targetNorm.isEmpty()) return emptyList()
        val excl = excludeLoanId?.trim()?.takeIf { it.isNotEmpty() }
        val matches = existingLoans.filter { loan ->
            (excl == null || loan.id != excl) && normalizeLedgerForDuplicate(loan.ledger) == targetNorm
        }
        return sortGoldLoans(matches, LoanSortOption.DATE_DESC)
    }
}

