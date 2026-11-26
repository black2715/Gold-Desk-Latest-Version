package com.example.model

import java.text.NumberFormat
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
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
        val parts = isoDate.take(10).split("-")
        return if (parts.size == 3) "${parts[2]}/${parts[1]}/${parts[0]}" else isoDate
    }

    fun formatInr(amount: Double): String {
        val formatter = NumberFormat.getNumberInstance(Locale("en", "IN")).apply {
            maximumFractionDigits = 2
        }
        return "₹" + formatter.format(amount)
    }

    fun formatInrNumberOnly(amount: Double): String {
        val formatter = NumberFormat.getNumberInstance(Locale("en", "IN")).apply {
            maximumFractionDigits = 2
        }
        return formatter.format(amount)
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
        return roundInteger(fee)
    }

    /**
     * Original JS kE(): largest remainder integer rupee allocation.
     */
    fun allocateFee(chargeInput: Double, settings: Settings): FeeAllocation {
        val n = max(0.0, roundInteger(chargeInput))
        val rawParts = listOf(
            n * settings.split1 / 100.0,
            n * settings.split2 / 100.0,
            n * settings.splitHelper / 100.0
        )
        val intParts = rawParts.map { floor(it) }.toMutableList()
        var rem = (n - intParts.sum()).toInt()

        val indices = (0..2).sortedWith { i, j ->
            val diffJ = round((rawParts[j] - intParts[j]) * 1_000_000.0)
            val diffI = round((rawParts[i] - intParts[i]) * 1_000_000.0)
            val cmp = diffJ.compareTo(diffI)
            if (cmp != 0) cmp else i.compareTo(j)
        }

        for (idx in indices) {
            if (rem > 0) {
                intParts[idx] += 1.0
                rem--
            }
        }

        val a1 = intParts[0]
        val a2 = intParts[1]
        val helper = intParts[2]
        val payA1 = roundInteger(helper / 2.0)
        val payA2 = helper - payA1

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
            roundInteger(rec * settings.bankShareValue / 100.0)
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
        val helperPending: Double = 0.0
    )

    fun calculateSettlements(
        loans: List<Loan>,
        payments: List<Payment>,
        settings: Settings
    ): SettlementsSummary {
        var a2Accrued = 0.0
        var hA1Accrued = 0.0
        var hA2Accrued = 0.0

        for (loan in loans) {
            if (loan.isBankStaff) continue
            val alloc = if (loan.alloc.charge > 0) loan.alloc else allocateFee(loan.charge, settings)
            a2Accrued += alloc.a2
            hA1Accrued += alloc.payA1
            hA2Accrued += alloc.payA2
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

        return SettlementsSummary(
            a2 = a2Acc,
            hA1 = hA1Acc,
            hA2 = hA2Acc,
            helperPending = roundTwoDecimals(hA1Acc.pending + hA2Acc.pending)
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
                stream.add(IncomeEntry(rec.sourceDate, -rec.amount, "Pending adjustment", rec.description.ifEmpty { rec.id }, "adjust"))
            }
            for (p in rec.payments) {
                if (p.date.isNotBlank()) {
                    stream.add(IncomeEntry(p.date, p.amount, "Pending received", rec.description.ifEmpty { rec.id }, "adjust"))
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

        val settlements = calculateSettlements(loans, payments, settings)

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
        refDateStr: String
    ): List<PeriodPoint> {
        val stream = getIncomeStream(loans, inspections, receivables, settings)
        val refDate = parseDateOrNull(refDateStr) ?: LocalDate.now()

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
                    value = sumIncome(stream, sStr, eStr),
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
                    value = sumIncome(stream, k, k),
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
        refDate: LocalDate = LocalDate.now()
    ): List<PeriodPoint> {
        return getPeriodSeries(loans, inspections, receivables, settings, "week", refDate.format(isoFormatter))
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
            val alloc = if (loan.alloc.charge > 0) loan.alloc else allocateFee(loan.charge, settings)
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
                entries.add(AttributionEntry(rec.sourceDate.take(10), -rec.amount, -rec.amount, 0.0, 0.0))
            }
            for (p in rec.payments) {
                if (p.date.isNotBlank()) {
                    entries.add(AttributionEntry(p.date.take(10), p.amount, p.amount, 0.0, 0.0))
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
}
