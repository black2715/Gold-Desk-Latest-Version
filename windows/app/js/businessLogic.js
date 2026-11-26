import { createDefaultSettings } from './models.js';
import {
  isAllowedGoldRateUrl,
  isValidIsoDate,
  isValidMobile,
  isValidOptionalAadhaar,
  isValidOptionalAge,
  isValidWhatsappTarget,
  sanitizeText,
  validateGoldRate,
  validateNonNegativeAmount,
  validateOptionalPositiveInt,
  validatePositiveAmount,
  validateWeightText
} from './inputValidator.js';

export function roundTwoDecimals(value) {
  const v = Number(value);
  if (!Number.isFinite(v)) return 0;
  const eps = v >= 0 ? 1e-9 : -1e-9;
  return Math.round((v + eps) * 100) / 100;
}

export function roundInteger(value) {
  const v = Number(value);
  if (!Number.isFinite(v)) return 0;
  return v >= 0 ? Math.floor(v + 0.5 + 1e-9) : -Math.floor(-v + 0.5 + 1e-9);
}

export function roundByMode(value, mode = 'nearest') {
  const v = Number(value);
  if (!Number.isFinite(v) || v <= 0) return 0;
  switch (String(mode || 'nearest').toLowerCase()) {
    case 'up':
      return Math.ceil(v);
    case 'down':
      return Math.floor(v);
    case 'truncate':
      return Math.trunc(v);
    default:
      return roundInteger(v);
  }
}

export function toIsoDate(date) {
  const y = date.getFullYear();
  const m = String(date.getMonth() + 1).padStart(2, '0');
  const d = String(date.getDate()).padStart(2, '0');
  return `${y}-${m}-${d}`;
}

export function todayIsoDate(now = new Date()) {
  return toIsoDate(now);
}

export function addDaysIso(isoDateStr, days) {
  const d = parseDateOrNull(isoDateStr) || new Date();
  const copy = new Date(d.getFullYear(), d.getMonth(), d.getDate() + days);
  return toIsoDate(copy);
}

/**
 * If local hour >= 19 (7 PM), rolls to tomorrow's date (matching Android xE()).
 */
export function getEffectiveRateDate(now = new Date()) {
  const base = new Date(now.getFullYear(), now.getMonth(), now.getDate());
  if (now.getHours() >= 19) {
    base.setDate(base.getDate() + 1);
  }
  return toIsoDate(base);
}

export function parseDateOrNull(dateStr) {
  if (!dateStr || typeof dateStr !== 'string') return null;
  const s = dateStr.trim().slice(0, 10);
  const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(s);
  if (!m) return null;
  const y = Number(m[1]);
  const mo = Number(m[2]);
  const da = Number(m[3]);
  const d = new Date(y, mo - 1, da);
  if (d.getFullYear() !== y || d.getMonth() !== mo - 1 || d.getDate() !== da) return null;
  return d;
}

export function isSunday(dateStr) {
  const d = parseDateOrNull(dateStr);
  return d ? d.getDay() === 0 : false;
}

export function formatDateDisplay(isoDate) {
  if (!isoDate || typeof isoDate !== 'string' || !isoDate.trim()) return '—';
  const parts = isoDate.trim().slice(0, 10).split('-');
  return parts.length === 3 ? `${parts[2]}/${parts[1]}/${parts[0]}` : isoDate;
}

export function formatDateTimeDisplay(isoTimestamp) {
  const raw = String(isoTimestamp || '').trim();
  if (!raw) return '—';
  const d = new Date(raw);
  if (Number.isNaN(d.getTime())) {
    return formatDateDisplay(raw);
  }
  const dd = String(d.getDate()).padStart(2, '0');
  const mm = String(d.getMonth() + 1).padStart(2, '0');
  const yyyy = d.getFullYear();
  const hrs = d.getHours();
  const mins = String(d.getMinutes()).padStart(2, '0');
  const ampm = hrs >= 12 ? 'PM' : 'AM';
  const hr12 = String(hrs % 12 || 12).padStart(2, '0');
  return `${dd}/${mm}/${yyyy} ${hr12}:${mins} ${ampm}`;
}

const inrFormatter = new Intl.NumberFormat('en-IN', { maximumFractionDigits: 2 });

export function formatInr(amount) {
  const v = Number(amount);
  return '₹' + inrFormatter.format(Number.isFinite(v) ? v : 0);
}

export function formatInrNumberOnly(amount) {
  const v = Number(amount);
  return inrFormatter.format(Number.isFinite(v) ? v : 0);
}

export function formatEditableAmount(amount) {
  const v = Number(amount);
  if (!Number.isFinite(v)) return '0';
  return String(roundTwoDecimals(v));
}

export function formatPhoneForWhatsApp(mobile) {
  const digits = String(mobile || '').replace(/[^0-9]/g, '');
  if (digits.length === 10) return '91' + digits;
  if (digits.length === 11 && digits.startsWith('0')) return '91' + digits.slice(1);
  return digits;
}

/**
 * Monday to Saturday range for the week containing dateStr.
 */
export function getWeekRangeMonToSat(dateStr) {
  const d = parseDateOrNull(dateStr) || new Date();
  const isoDow = d.getDay() === 0 ? 7 : d.getDay(); // Mon=1 .. Sun=7
  const offset = (isoDow + 6) % 7; // Mon=0
  const monday = new Date(d.getFullYear(), d.getMonth(), d.getDate() - offset);
  const saturday = new Date(monday.getFullYear(), monday.getMonth(), monday.getDate() + 5);
  return [toIsoDate(monday), toIsoDate(saturday)];
}

export function getPeriodRange(period, dateStr) {
  const d = parseDateOrNull(dateStr) || new Date();
  switch (String(period || '').toLowerCase()) {
    case 'week':
      return getWeekRangeMonToSat(toIsoDate(d));
    case 'month': {
      const start = new Date(d.getFullYear(), d.getMonth(), 1);
      const end = new Date(d.getFullYear(), d.getMonth() + 1, 0);
      return [toIsoDate(start), toIsoDate(end)];
    }
    case 'year':
      return [`${d.getFullYear()}-01-01`, `${d.getFullYear()}-12-31`];
    default: {
      const s = toIsoDate(d);
      return [s, s];
    }
  }
}

export function calculateAppraisalFee(amount, settings, isBankStaff = false) {
  if (isBankStaff) return 0;
  const s = createDefaultSettings(settings);
  const amt = Math.max(0, Number(amount) || 0);
  let fee = s.feeMode === 'percent'
    ? (amt * s.feePercent) / 100
    : (amt > s.feeThreshold ? s.feeHigh : s.feeStandard);
  if (s.feeMin > 0) fee = Math.max(fee, s.feeMin);
  if (s.feeMax > 0) fee = Math.min(fee, s.feeMax);
  return roundTwoDecimals(fee);
}

/**
 * Exact two-decimal fee allocation without integer rounding-off adjustment.
 */
export function allocateFee(chargeInput, settings) {
  const s = createDefaultSettings(settings);
  const n = Math.max(0, roundTwoDecimals(Number(chargeInput) || 0));
  const a1 = roundTwoDecimals((n * s.split1) / 100);
  const a2 = roundTwoDecimals((n * s.split2) / 100);
  const helper = roundTwoDecimals((n * s.splitHelper) / 100);
  const payA1 = roundTwoDecimals(helper / 2);
  const payA2 = roundTwoDecimals(helper - payA1);

  return { charge: n, a1, a2, helper, payA1, payA2 };
}

export function calculateBankShare(inspection, settings) {
  const s = createDefaultSettings(settings);
  const rec = Number(inspection?.received) || 0;
  if (s.bankMode === 'fixed') {
    return Math.min(rec, s.bankShareValue);
  }
  return roundTwoDecimals((rec * s.bankShareValue) / 100);
}

export function calculateInspectionNet(inspection, settings) {
  const bank = calculateBankShare(inspection, settings);
  return Math.max(0, roundTwoDecimals((Number(inspection?.received) || 0) - bank));
}

export function getPendingDue(charge, received) {
  return Math.max(0, roundTwoDecimals((Number(charge) || 0) - (Number(received) || 0)));
}

export function getReceiptStatus(charge, received) {
  const rec = Number(received) || 0;
  const chg = Number(charge) || 0;
  if (rec <= 0) return 'Unpaid';
  if (rec >= chg) return 'Paid';
  return 'Partially Paid';
}

export function calculateSettlements(loans, payments, settings, receivables = []) {
  let a2Accrued = 0;
  let hA1Accrued = 0;
  let hA2Accrued = 0;

  for (const loan of loans || []) {
    const staff = Boolean(loan.isBankStaff ?? loan.bankStaff ?? false);
    if (staff) continue;
    const alloc = allocateFee(loan.charge, settings);
    a2Accrued += Number(alloc.a2) || 0;
    hA1Accrued += Number(alloc.payA1) || 0;
    hA2Accrued += Number(alloc.payA2) || 0;
  }

  for (const rec of receivables || []) {
    const recAlloc = allocateFee(rec.amount, settings);
    a2Accrued -= Number(recAlloc.a2) || 0;
    hA1Accrued -= Number(recAlloc.payA1) || 0;
    hA2Accrued -= Number(recAlloc.payA2) || 0;
    for (const p of rec.payments || []) {
      const pAlloc = allocateFee(p.amount, settings);
      a2Accrued += Number(pAlloc.a2) || 0;
      hA1Accrued += Number(pAlloc.payA1) || 0;
      hA2Accrued += Number(pAlloc.payA2) || 0;
    }
  }

  let a2Paid = 0;
  let hA1Paid = 0;
  let hA2Paid = 0;

  for (const payment of payments || []) {
    if (payment.status === 'reversed') continue;
    const amt = Number(payment.amount) || 0;
    if (payment.acct === 'a2') a2Paid += amt;
    else if (payment.acct === 'hA1') hA1Paid += amt;
    else if (payment.acct === 'hA2') hA2Paid += amt;
  }

  const makeAccount = (accrued, paid) => {
    const acc = roundTwoDecimals(accrued);
    const pd = roundTwoDecimals(paid);
    return {
      accrued: acc,
      paid: pd,
      pending: Math.max(0, roundTwoDecimals(acc - pd)),
      advance: Math.max(0, roundTwoDecimals(pd - acc))
    };
  };

  const a2 = makeAccount(a2Accrued, a2Paid);
  const hA1 = makeAccount(hA1Accrued, hA1Paid);
  const hA2 = makeAccount(hA2Accrued, hA2Paid);
  const helper = makeAccount(hA1Accrued + hA2Accrued, hA1Paid + hA2Paid);

  return {
    a2,
    hA1,
    hA2,
    helper,
    helperPending: helper.pending
  };
}

export function getIncomeStream(loans, inspections, receivables, settings) {
  const stream = [];

  for (const loan of loans || []) {
    const staff = Boolean(loan.isBankStaff ?? loan.bankStaff ?? false);
    if (staff) continue;
    const a1Income = allocateFee(loan.charge, settings).a1;
    if (a1Income > 0 && loan.date) {
      stream.push({ date: loan.date, amount: a1Income, type: 'Loan income', ref: loan.ledger || '', kind: 'loan' });
    }
  }

  for (const insp of inspections || []) {
    const net = calculateInspectionNet(insp, settings);
    if (net > 0 && insp.date) {
      stream.push({ date: insp.date, amount: net, type: 'Inspection income', ref: insp.branch || '', kind: 'inspection' });
    }
  }

  for (const rec of receivables || []) {
    const label = rec.description && rec.description.trim() ? rec.description : rec.id;
    const recAlloc = allocateFee(rec.amount, settings);
    if (rec.sourceDate && recAlloc.a1 > 0) {
      stream.push({ date: rec.sourceDate, amount: -recAlloc.a1, type: 'Pending adjustment', ref: label, kind: 'adjust' });
    }
    for (const p of rec.payments || []) {
      const pAlloc = allocateFee(p.amount, settings);
      if (p.date && pAlloc.a1 > 0) {
        stream.push({ date: p.date, amount: pAlloc.a1, type: 'Pending received', ref: label, kind: 'adjust' });
      }
    }
  }

  return stream;
}

function sumIncome(stream, start, end, kind = null) {
  let total = 0;
  for (const entry of stream) {
    if (entry.date && entry.date >= start && entry.date <= end && (kind === null || entry.kind === kind)) {
      total += Number(entry.amount) || 0;
    }
  }
  return roundTwoDecimals(total);
}

export function calculateDashboardStats(loans, inspections, payments, receivables, settings, today = new Date()) {
  const stream = getIncomeStream(loans, inspections, receivables, settings);
  const todayStr = toIsoDate(today);

  const weekRange = getPeriodRange('week', todayStr);
  const monthRange = getPeriodRange('month', todayStr);
  const yearRange = getPeriodRange('year', todayStr);
  const allStart = '0000-01-01';
  const allEnd = '9999-12-31';

  const weekTotal = sumIncome(stream, weekRange[0], weekRange[1]);
  const monthTotal = sumIncome(stream, monthRange[0], monthRange[1]);
  const yearTotal = sumIncome(stream, yearRange[0], yearRange[1]);
  const allTimeTotal = sumIncome(stream, allStart, allEnd);
  const inspectionsMonth = sumIncome(stream, monthRange[0], monthRange[1], 'inspection');
  const inspectionTotal = sumIncome(stream, allStart, allEnd, 'inspection');

  const months = [...new Set(stream.filter((x) => x.date && x.date.length >= 7).map((x) => x.date.slice(0, 7)))];
  let avgMonthly = 0;
  if (months.length > 0) {
    months.sort();
    const parts = months[0].split('-').map(Number);
    if (parts.length === 2 && Number.isFinite(parts[0]) && Number.isFinite(parts[1])) {
      const mCount = (today.getFullYear() - parts[0]) * 12 + (today.getMonth() + 1 - parts[1]) + 1;
      avgMonthly = roundTwoDecimals(allTimeTotal / Math.max(1, mCount));
    }
  }

  let loanPool = 0;
  let a1LoanIncome = 0;
  let a2Share = 0;
  let helperAllocation = 0;
  let pendLoans = 0;

  for (const loan of loans || []) {
    const staff = Boolean(loan.isBankStaff ?? loan.bankStaff ?? false);
    if (!staff) {
      loanPool += Number(loan.charge) || 0;
      const alloc = allocateFee(loan.charge, settings);
      a1LoanIncome += alloc.a1;
      a2Share += alloc.a2;
      helperAllocation += alloc.helper;
      pendLoans += getPendingDue(loan.charge, loan.received);
    }
  }

  const settlements = calculateSettlements(loans, payments, settings, receivables);
  const sundayEndStr = addDaysIso(weekRange[0], 6);
  const helperPaidWeek = roundTwoDecimals(
    (payments || [])
      .filter((p) => p.status !== 'reversed' && p.acct !== 'a2' && p.date >= weekRange[0] && p.date <= sundayEndStr)
      .reduce((sum, p) => sum + (Number(p.amount) || 0), 0)
  );

  const pendInsp = roundTwoDecimals(
    (inspections || []).reduce((sum, i) => sum + getPendingDue(i.charge, i.received), 0)
  );
  const pendRec = roundTwoDecimals(
    (receivables || []).reduce((sum, r) => sum + Math.max(0, (Number(r.amount) || 0) - (Number(r.paid) || 0)), 0)
  );
  const sundayIncome = roundTwoDecimals(
    stream.filter((s) => s.date && isSunday(s.date)).reduce((sum, s) => sum + (Number(s.amount) || 0), 0)
  );

  const helperA1Share = roundTwoDecimals(settlements.helperPending / 2);
  const helperA2Share = roundTwoDecimals(settlements.helperPending - helperA1Share);

  return {
    weekTotal,
    monthTotal,
    yearTotal,
    allTimeTotal,
    avgMonthly,
    loanPool: roundTwoDecimals(loanPool),
    a1LoanIncome: roundTwoDecimals(a1LoanIncome),
    a2Share: roundTwoDecimals(a2Share),
    helperAllocation: roundTwoDecimals(helperAllocation),
    a2Unpaid: settlements.a2.pending,
    helperPending: settlements.helperPending,
    helperA1Share,
    helperA2Share,
    helperPaidWeek,
    pendLoans: roundTwoDecimals(pendLoans),
    pendInsp,
    pendRec,
    pendingToReceive: roundTwoDecimals(pendLoans + pendInsp + pendRec),
    inspectionsMonth,
    inspectionTotal,
    sundayIncome,
    weekRange
  };
}

export function getPeriodSeries(loans, inspections, receivables, settings, period, refDateStr, category = 'appraiser1') {
  const normCat = category === 'total' ? 'overall' : (category || 'appraiser1');
  const useAttribution = normCat !== 'appraiser1';
  const entries = useAttribution ? buildAttributionEntries(loans, inspections, receivables, settings) : [];
  const stream = useAttribution ? [] : getIncomeStream(loans, inspections, receivables, settings);
  const refDate = parseDateOrNull(refDateStr) || new Date();

  const valueForRange = (sStr, eStr) => {
    if (!useAttribution) return sumIncome(stream, sStr, eStr);
    const attr = sumAttribution(entries, sStr, eStr);
    if (normCat === 'overall') return attr.total;
    if (normCat === 'appraiser2') return attr.a2;
    if (normCat === 'helper') return attr.helper;
    return attr.a1;
  };

  if (String(period || '').toLowerCase() === 'year') {
    const year = refDate.getFullYear();
    const monthNames = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];
    return monthNames.map((label, idx) => {
      const start = new Date(year, idx, 1);
      const end = new Date(year, idx + 1, 0);
      const sStr = toIsoDate(start);
      const eStr = toIsoDate(end);
      return {
        key: sStr,
        label,
        value: valueForRange(sStr, eStr),
        isSunday: false
      };
    });
  }

  const [startStr, endStr] = getPeriodRange(period, toIsoDate(refDate));
  const start = parseDateOrNull(startStr) || refDate;
  const end = parseDateOrNull(endStr) || refDate;
  const dayShort = ['Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat', 'Sun'];

  const points = [];
  let cur = new Date(start.getFullYear(), start.getMonth(), start.getDate());
  while (cur <= end) {
    const k = toIsoDate(cur);
    const isoIdx = (cur.getDay() === 0 ? 7 : cur.getDay()) - 1;
    const label = String(period || '').toLowerCase() === 'week'
      ? dayShort[isoIdx]
      : String(cur.getDate());
    points.push({
      key: k,
      label,
      value: valueForRange(k, k),
      isSunday: cur.getDay() === 0
    });
    cur = new Date(cur.getFullYear(), cur.getMonth(), cur.getDate() + 1);
  }
  return points;
}

export function getWeeklyChartData(loans, inspections, receivables, settings, refDate = new Date(), category = 'appraiser1') {
  return getPeriodSeries(loans, inspections, receivables, settings, 'week', toIsoDate(refDate), category)
    .filter((p) => !p.isSunday);
}

function buildAttributionEntries(loans, inspections, receivables, settings) {
  const entries = [];
  for (const loan of loans || []) {
    const staff = Boolean(loan.isBankStaff ?? loan.bankStaff ?? false);
    if (staff || !loan.date) continue;
    const alloc = allocateFee(loan.charge, settings);
    const a1 = roundTwoDecimals(alloc.a1);
    const a2 = roundTwoDecimals(alloc.a2);
    const helper = roundTwoDecimals(alloc.helper);
    entries.push({
      date: String(loan.date).slice(0, 10),
      total: roundTwoDecimals(a1 + a2 + helper),
      a1,
      a2,
      helper
    });
  }
  for (const insp of inspections || []) {
    if (!insp.date) continue;
    const net = calculateInspectionNet(insp, settings);
    if (net > 0) {
      entries.push({
        date: String(insp.date).slice(0, 10),
        total: net,
        a1: net,
        a2: 0,
        helper: 0
      });
    }
  }
  for (const rec of receivables || []) {
    if (rec.sourceDate) {
      const recAlloc = allocateFee(rec.amount, settings);
      const a1 = roundTwoDecimals(recAlloc.a1);
      const a2 = roundTwoDecimals(recAlloc.a2);
      const helper = roundTwoDecimals(recAlloc.helper);
      entries.push({
        date: String(rec.sourceDate).slice(0, 10),
        total: -roundTwoDecimals(a1 + a2 + helper),
        a1: -a1,
        a2: -a2,
        helper: -helper
      });
    }
    for (const p of rec.payments || []) {
      if (p.date) {
        const pAlloc = allocateFee(p.amount, settings);
        const a1 = roundTwoDecimals(pAlloc.a1);
        const a2 = roundTwoDecimals(pAlloc.a2);
        const helper = roundTwoDecimals(pAlloc.helper);
        entries.push({
          date: String(p.date).slice(0, 10),
          total: roundTwoDecimals(a1 + a2 + helper),
          a1,
          a2,
          helper
        });
      }
    }
  }
  return entries;
}

function sumAttribution(entries, start, end) {
  let total = 0;
  let a1 = 0;
  let a2 = 0;
  let helper = 0;
  for (const e of entries) {
    if (e.date && e.date >= start && e.date <= end) {
      total += e.total;
      a1 += e.a1;
      a2 += e.a2;
      helper += e.helper;
    }
  }
  return {
    total: roundTwoDecimals(total),
    a1: roundTwoDecimals(a1),
    a2: roundTwoDecimals(a2),
    helper: roundTwoDecimals(helper)
  };
}

export function calculateAnalyticsPeriodTotals(loans, inspections, receivables, settings, startDate, endDate) {
  const entries = buildAttributionEntries(loans, inspections, receivables, settings);
  return sumAttribution(entries, startDate, endDate);
}

export function getAvailableAnalyticsYears(loans, inspections, receivables, fallbackYear = new Date().getFullYear()) {
  const years = new Set([fallbackYear]);
  const addYear = (dateStr) => {
    const d = parseDateOrNull(dateStr);
    if (d) years.add(d.getFullYear());
  };
  for (const l of loans || []) addYear(l.date);
  for (const i of inspections || []) addYear(i.date);
  for (const r of receivables || []) {
    addYear(r.sourceDate);
    for (const p of r.payments || []) addYear(p.date);
  }
  return [...years].sort((a, b) => b - a);
}

export function getAnalyticsMonthWeekSeries(loans, inspections, receivables, settings, year, month) {
  const safeMonth = Math.min(12, Math.max(1, Math.trunc(Number(month) || 1)));
  const daysInMonth = new Date(year, safeMonth, 0).getDate();
  const entries = buildAttributionEntries(loans, inspections, receivables, settings);
  const ranges = [
    [1, 7],
    [8, 14],
    [15, 21],
    [22, Math.min(28, daysInMonth)]
  ];
  if (daysInMonth > 28) {
    ranges.push([29, daysInMonth]);
  }
  const pad = (n) => String(n).padStart(2, '0');
  const mm = pad(safeMonth);
  return ranges.map(([startDay, endDay], idx) => {
    const sStr = `${year}-${mm}-${pad(startDay)}`;
    const eStr = `${year}-${mm}-${pad(endDay)}`;
    const sums = sumAttribution(entries, sStr, eStr);
    return {
      key: `${sStr}..${eStr}`,
      label: `Wk ${idx + 1} (${startDay}-${endDay})`,
      ...sums
    };
  });
}

export function getAnalyticsYearMonthSeries(loans, inspections, receivables, settings, year) {
  const monthNames = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];
  const entries = buildAttributionEntries(loans, inspections, receivables, settings);
  return monthNames.map((label, idx) => {
    const sStr = toIsoDate(new Date(year, idx, 1));
    const eStr = toIsoDate(new Date(year, idx + 1, 0));
    const sums = sumAttribution(entries, sStr, eStr);
    return {
      key: `${year}-${String(idx + 1).padStart(2, '0')}`,
      label,
      ...sums
    };
  });
}

export function getAnalyticsYearlySeries(loans, inspections, receivables, settings, currentYear = new Date().getFullYear()) {
  const years = getAvailableAnalyticsYears(loans, inspections, receivables, currentYear).sort((a, b) => a - b);
  const entries = buildAttributionEntries(loans, inspections, receivables, settings);
  return years.map((yr) => {
    const sums = sumAttribution(entries, `${yr}-01-01`, `${yr}-12-31`);
    return {
      key: String(yr),
      label: String(yr),
      ...sums
    };
  });
}

const ARCHIVED_STATUSES = new Set(['Renewed', 'Closed Loan', 'Sent off / completed']);

export function normalizeRenewalStatus(status) {
  if (!status || !String(status).trim() || status === 'Active') return 'Active';
  if (status === 'Closed') return 'Closed Loan';
  return String(status);
}

export function isLoanArchived(loan) {
  return ARCHIVED_STATUSES.has(normalizeRenewalStatus(loan?.renewalStatus));
}

export function getLoanRenewalState(loan, todayStr = todayIsoDate()) {
  if (isLoanArchived(loan)) return normalizeRenewalStatus(loan.renewalStatus);
  if (!loan?.renewal || !String(loan.renewal).trim()) return 'No date';
  if (loan.renewal < todayStr) return 'Overdue';
  if (loan.renewal === todayStr) return 'Due Today';
  return 'Upcoming';
}

export function getActiveRenewalQueue(loans, settings, todayStr = todayIsoDate()) {
  const s = createDefaultSettings(settings);
  const threshold = addDaysIso(todayStr, Math.max(0, s.reminderDays));
  return (loans || [])
    .filter((l) => !isLoanArchived(l) && l.renewal && l.renewal.trim() && l.renewal <= threshold)
    .sort((a, b) => a.renewal.localeCompare(b.renewal));
}

export function getArchivedLoans(loans) {
  return (loans || []).filter((l) => isLoanArchived(l));
}

export function numOr(val, fallback) {
  if (val === null || val === undefined || String(val).trim() === '') return fallback;
  const n = Number(val);
  return Number.isFinite(n) ? n : fallback;
}

function matchesSearchFields(fields, query) {
  const q = String(query || '').trim().toLowerCase();
  if (!q) return true;
  const rawFields = fields
    .map((f) => String(f ?? '').trim().toLowerCase())
    .filter(Boolean);
  if (rawFields.length === 0) return false;
  const compactFields = rawFields.map((f) => f.replace(/[\s-]+/g, ''));
  const qCompact = q.replace(/[\s-]+/g, '');
  if (rawFields.some((f) => f.includes(q)) || (qCompact && compactFields.some((f) => f.includes(qCompact)))) {
    return true;
  }
  const tokens = q.split(/\s+/).filter(Boolean);
  if (tokens.length <= 1) return false;
  return tokens.every((tok) => {
    const tokCompact = tok.replace(/[\s-]+/g, '');
    return rawFields.some((f) => f.includes(tok)) || (tokCompact && compactFields.some((f) => f.includes(tokCompact)));
  });
}

export function matchesCustomerQuery(cust, query) {
  if (!String(query || '').trim()) return true;
  if (!cust) return false;
  return matchesSearchFields([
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
  ], query);
}

export function matchesLoanQuery(loan, cust, query, todayStr = todayIsoDate()) {
  if (!String(query || '').trim()) return true;
  if (!loan) return false;
  return matchesSearchFields([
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
    loan.amount,
    formatInr(loan.amount),
    loan.charge,
    formatInr(loan.charge),
    loan.date,
    loan.renewal,
    formatDateDisplay(loan.date),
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
  ], query);
}

export function validateCustomerRequiredFields({ name, mobile, address, altMobile = '', aadhaar = '', nomineeAge = '' }) {
  const cleanName = sanitizeText(name, 120);
  const cleanMob = sanitizeText(mobile, 40);
  const cleanAddr = sanitizeText(address, 400, { allowNewlines: true });
  if (!cleanName || !cleanMob || !cleanAddr) {
    return 'Full Name, Mobile Number, and Full Address are required.';
  }
  if (!isValidOptionalAadhaar(aadhaar)) {
    return 'Aadhaar number must be exactly 12 digits.';
  }
  if (!isValidOptionalAge(nomineeAge)) {
    return 'Nominee age must be a whole number between 1 and 120.';
  }
  return '';
}

export function needsPrimaryMobilePopupWarning(mobile) {
  const cleanMob = sanitizeText(mobile, 40);
  return Boolean(cleanMob) && !isValidMobile(cleanMob, true);
}

export function validateLoanFormValues(form) {
  if (!sanitizeText(form?.ledger, 80)) {
    return 'Ledger number is required.';
  }
  if (!validatePositiveAmount(form?.amount)) {
    return 'Enter a valid loan amount greater than 0.';
  }
  if (!form?.isBankStaff && form?.chargeTouched && !validateNonNegativeAmount(form?.charge)) {
    return 'Appraisal fee must be 0 or higher.';
  }
  if (form?.date && !isValidIsoDate(form.date)) {
    return 'Enter a valid Loan Date (YYYY-MM-DD).';
  }
  if (form?.renewal && !isValidIsoDate(form.renewal)) {
    return 'Enter a valid Due / Renewal Date (YYYY-MM-DD).';
  }
  if (!isValidOptionalAge(form?.nomineeAge)) {
    return 'Nominee age must be a whole number between 1 and 120.';
  }
  if (!form?.createNewCust && !form?.cid) {
    return 'Select a borrower or create a new borrower inline.';
  }
  if (form?.createNewCust) {
    const custErr = validateCustomerRequiredFields({
      name: form.newCustName,
      mobile: form.newCustMobile,
      address: form.newCustAddress,
      altMobile: form.altMobile,
      aadhaar: form.newCustAadhaar,
      nomineeAge: form.nomineeAge
    });
    if (custErr) return custErr;
  }
  return '';
}

export function validateInspectionFormValues(form) {
  if (!isValidIsoDate(form?.date)) {
    return 'Enter a valid inspection date.';
  }
  if (!sanitizeText(form?.branch, 120)) {
    return 'Branch name is required.';
  }
  const packetsRaw = String(form?.packets ?? '').trim();
  if (!/^\d+$/.test(packetsRaw) || parseInt(packetsRaw, 10) < 0 || parseInt(packetsRaw, 10) > 100000) {
    return 'Number of packets must be a valid whole number (0 or more).';
  }
  if (!validateNonNegativeAmount(form?.rate)) {
    return 'Rate per packet must be 0 or higher.';
  }
  if (!validateNonNegativeAmount(form?.received)) {
    return 'Received amount must be 0 or higher.';
  }
  return '';
}

export function validateRenewFormValues(form) {
  if (form?.mode === 'renew') {
    if (!sanitizeText(form?.newLedger, 80)) {
      return 'New Ledger Number is required.';
    }
    if (!validatePositiveAmount(form?.newAmount)) {
      return 'Enter a valid renewal loan amount greater than 0.';
    }
    if (form?.newDate && !isValidIsoDate(form.newDate)) {
      return 'Enter a valid renewal date.';
    }
    if (form?.newRenewalDate && !isValidIsoDate(form.newRenewalDate)) {
      return 'Enter a valid next renewal due date.';
    }
  }
  return '';
}

export function validateReminderFormValues(form) {
  if (!validateWeightText(form?.grossWeight)) {
    return 'Gross weight must be a positive number (optional "g" / "gm" unit).';
  }
  if (!validateWeightText(form?.nettWeight)) {
    return 'Nett weight must be a positive number (optional "g" / "gm" unit).';
  }
  if (!validateOptionalPositiveInt(form?.itemCount, 500)) {
    return 'Number of items must be a positive whole number.';
  }
  return '';
}

export function validateRateFormValues(rateForm) {
  if (rateForm?.rateDate && !isValidIsoDate(rateForm.rateDate)) {
    return 'Enter a valid Rate Date.';
  }
  if (!validateGoldRate(rateForm?.rate22)) {
    return '22K Gold Rate must be a valid number between ₹1,000 and ₹2,00,000 per gram.';
  }
  const agri = Number(rateForm?.agriPct);
  const nonAgri = Number(rateForm?.nonAgriPct);
  const hasAbove5l = rateForm?.nonAgriAbove5lPct !== undefined;
  const nonAgriAbove5l = hasAbove5l ? Number(rateForm?.nonAgriAbove5lPct) : 65;
  if (
    !Number.isFinite(agri) || agri < 1 || agri > 100 ||
    !Number.isFinite(nonAgri) || nonAgri < 1 || nonAgri > 100 ||
    (hasAbove5l && (!Number.isFinite(nonAgriAbove5l) || nonAgriAbove5l < 1 || nonAgriAbove5l > 100))
  ) {
    return 'Agri, Non-Agri (≤5L), and Non-Agri (>5L) advance percentages must be between 1 and 100.';
  }
  return '';
}

export function validateReceivableFormValues(form) {
  if (!validatePositiveAmount(form?.amount)) {
    return 'Enter a valid adjustment amount greater than 0.';
  }
  if (!sanitizeText(form?.description, 200)) {
    return 'Description / Party is required.';
  }
  if (form?.sourceDate && !isValidIsoDate(form.sourceDate)) {
    return 'Enter a valid Source Date.';
  }
  return '';
}

export function validateSettingsFormValues(form) {
  const a1 = sanitizeText(form?.appraiser1Name, 80);
  const a2 = sanitizeText(form?.appraiser2Name, 80);
  const h = sanitizeText(form?.helperName, 80);
  if (!a1 || !a2 || !h) {
    return 'Appraiser 1, Appraiser 2, and Helper names cannot be empty.';
  }
  const s1 = numOr(form?.split1, 0);
  const s2 = numOr(form?.split2, 0);
  const sH = numOr(form?.splitHelper, 0);
  if (s1 < 0 || s2 < 0 || sH < 0) {
    return 'Income split percentages cannot be negative.';
  }
  const total = roundTwoDecimals(s1 + s2 + sH);
  if (Math.abs(total - 100) >= 0.01) {
    return `Income splits must total exactly 100%. Current sum: ${total}%`;
  }
  const pktRaw = String(form?.packetRate ?? '').trim();
  const pkt = pktRaw === '' ? NaN : Number(pktRaw);
  if (!Number.isFinite(pkt) || pkt < 0 || pkt > 100000) {
    return 'Inspection amount per packet must be 0 or higher.';
  }
  if (form?.reminderDays !== undefined && String(form.reminderDays).trim() !== '') {
    const rd = Number(form.reminderDays);
    if (!Number.isFinite(rd) || rd < 0 || rd > 365) {
      return 'Renewal reminder window must be between 0 and 365 days.';
    }
  }
  const waTarget = String(form?.rateWhatsapp || '').trim();
  if (waTarget && !isValidWhatsappTarget(waTarget, false)) {
    return 'Enter a valid WhatsApp number (10 to 13 digits) or https://chat.whatsapp.com/... group invite link.';
  }
  const rateProxy = String(form?.rateProxy || '').trim();
  if (rateProxy && !isAllowedGoldRateUrl(rateProxy)) {
    return 'Custom gold rate URL must use HTTPS on digigoldloan.pnb.bank.in.';
  }
  return '';
}

export function calculateLoanTypeBreakdown(loans, startDate = null, endDate = null) {
  const mk = () => ({ count: 0, loanAmount: 0, charges: 0 });
  const pa = mk();
  const pf = mk();
  const untagged = mk();

  for (const loan of loans || []) {
    if (startDate && endDate) {
      const d = String(loan?.date || '').slice(0, 10);
      if (!d || d < startDate || d > endDate) continue;
    }
    const staff = Boolean(loan?.isBankStaff ?? loan?.bankStaff ?? false);
    const fee = staff ? 0 : (Number(loan?.charge) || 0);
    const amt = Number(loan?.amount) || 0;
    const t = String(loan?.loanType || '').trim().toUpperCase();
    const bucket = t === 'PA' ? pa : t === 'PF' ? pf : untagged;
    bucket.count += 1;
    bucket.loanAmount += amt;
    bucket.charges += fee;
  }

  for (const b of [pa, pf, untagged]) {
    b.loanAmount = roundTwoDecimals(b.loanAmount);
    b.charges = roundTwoDecimals(b.charges);
  }
  return { pa, pf, untagged };
}

export function calculateLoanThresholdBreakdown(loans = [], threshold = 500000, startDate = null, endDate = null) {
  const thresh = Math.max(0, Number(threshold) || 0);
  const above = { count: 0, loanAmount: 0, charges: 0 };
  const below = { count: 0, loanAmount: 0, charges: 0 };

  for (const loan of loans || []) {
    if (startDate && endDate) {
      const d = String(loan?.date || '').slice(0, 10);
      if (!d || d < startDate || d > endDate) continue;
    }
    const staff = Boolean(loan?.isBankStaff ?? loan?.bankStaff ?? false);
    const fee = staff ? 0 : (Number(loan?.charge) || 0);
    const amt = Number(loan?.amount) || 0;
    const bucket = amt > thresh ? above : below;
    bucket.count += 1;
    bucket.loanAmount += amt;
    bucket.charges += fee;
  }

  for (const b of [above, below]) {
    b.loanAmount = roundTwoDecimals(b.loanAmount);
    b.charges = roundTwoDecimals(b.charges);
  }
  return { threshold: thresh, above, below };
}

// =========================================================================
// Customer Duplicate Detection & Related Customer Suggestions
// (Excludes Customer Name & Address per specification)
// =========================================================================

export function normalizePhoneForDuplicate(raw) {
  const digits = String(raw || '').replace(/[^0-9]/g, '');
  if (!digits) return '';
  if (digits.length === 11 && digits.startsWith('0')) return digits.slice(1);
  if (digits.length === 12 && digits.startsWith('91')) return digits.slice(2);
  if (digits.length === 13 && digits.startsWith('091')) return digits.slice(3);
  return digits;
}

export function normalizeAadhaarForDuplicate(raw) {
  return String(raw || '').replace(/[^0-9]/g, '');
}

export function normalizeIdForDuplicate(raw) {
  return String(raw || '').trim().replace(/\s+/g, '').toUpperCase();
}

export function displayCustomerId(customer) {
  if (!customer) return '';
  return String(customer.bankCustomerId || customer.ifsc || customer.id || '').trim();
}

function extractPhoneTokensForDuplicate(raw) {
  const tokens = String(raw || '')
    .split(/[,/;&\n]+/)
    .map((p) => normalizePhoneForDuplicate(p))
    .filter((d) => d.length >= 10);
  return [...new Set(tokens)];
}

export function findCustomerDuplicates(draft = {}, existingCustomers = []) {
  const dMobTokens = extractPhoneTokensForDuplicate(draft.mobile);
  const dAadhaar = normalizeAadhaarForDuplicate(draft.aadhaar);
  const dOtherId = normalizeIdForDuplicate(draft.otherId);
  const dAccount = normalizeIdForDuplicate(draft.account);
  const dBankId = normalizeIdForDuplicate(draft.bankCustomerId || draft.ifsc);

  const hasAnyInput =
    dMobTokens.length > 0 ||
    dAadhaar.length === 12 ||
    dOtherId.length >= 2 ||
    dAccount.length >= 3 ||
    dBankId.length >= 2;

  if (!hasAnyInput) return [];

  const excludeId = draft.id ? String(draft.id) : '';
  const matches = [];

  for (const cust of existingCustomers || []) {
    if (!cust || (excludeId && cust.id === excludeId)) continue;
    const matchedFields = [];
    let blocksSave = false;

    const cMobTokens = extractPhoneTokensForDuplicate(cust.mobile);
    if (dMobTokens.length > 0 && dMobTokens.some((t) => cMobTokens.includes(t))) {
      matchedFields.push('Mobile Number');
      blocksSave = true;
    }

    const cAadhaar = normalizeAadhaarForDuplicate(cust.aadhaar);
    if (dAadhaar.length === 12 && cAadhaar === dAadhaar) {
      matchedFields.push('Aadhaar Number');
    }

    const cOther = normalizeIdForDuplicate(cust.otherId);
    if (dOtherId.length >= 2 && cOther === dOtherId) {
      matchedFields.push('PAN');
    }

    const cAcc = normalizeIdForDuplicate(cust.account);
    if (dAccount.length >= 3 && cAcc === dAccount) {
      matchedFields.push('Bank Account No.');
    }

    const cBankId = normalizeIdForDuplicate(cust.bankCustomerId || cust.ifsc);
    if (dBankId.length >= 2 && cBankId === dBankId) {
      matchedFields.push('Customer ID (Bank CIF)');
    }

    if (matchedFields.length > 0) {
      matches.push({ customer: cust, matchedFields: [...new Set(matchedFields)], blocksSave });
    }
  }
  return matches;
}

export function findRelatedCustomerSuggestions(customer, allCustomers = []) {
  if (!customer) return [];
  const linkedIds = new Set((customer.links || []).map((lk) => lk.targetId));
  return findCustomerDuplicates(
    {
      id: customer.id,
      mobile: customer.mobile,
      altMobile: customer.altMobile,
      aadhaar: customer.aadhaar,
      otherId: customer.otherId,
      account: customer.account,
      bankCustomerId: customer.bankCustomerId,
      ifsc: customer.ifsc
    },
    allCustomers
  ).filter((m) => !linkedIds.has(m.customer.id));
}

// =========================================================================
// Advanced Financial Analytics (4 Categories × Mon-Sun Weekly / Monthly / Yearly)
// =========================================================================

const SHORT_MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];
const FULL_MONTHS = [
  'January', 'February', 'March', 'April', 'May', 'June',
  'July', 'August', 'September', 'October', 'November', 'December'
];

export function getAllAvailableAnalyticsYears(loans, inspections, receivables, payments = [], fallbackYear = new Date().getFullYear()) {
  const years = new Set([fallbackYear]);
  const addYr = (dStr) => {
    const d = parseDateOrNull(dStr);
    if (d) years.add(d.getFullYear());
  };
  for (const l of loans || []) addYr(l.date);
  for (const i of inspections || []) addYr(i.date);
  for (const p of payments || []) {
    if (p.status !== 'reversed') addYr(p.date);
  }
  for (const r of receivables || []) {
    addYr(r.sourceDate);
    for (const p of r.payments || []) addYr(p.date);
  }
  return [...years].sort((a, b) => a - b);
}

/**
 * Generates standard Monday-to-Sunday calendar weeks numbered separately per month,
 * allowing partial first and last weeks, e.g. "Week 1 (01 Jan – 04 Jan 2026)".
 */
export function getMonthCalendarWeekOptions(year, month) {
  const safeMonth = Math.min(12, Math.max(1, Math.trunc(Number(month) || 1)));
  const daysInMonth = new Date(year, safeMonth, 0).getDate();
  const mShort = SHORT_MONTHS[safeMonth - 1];
  const yy = String(year % 100).padStart(2, '0');
  const pad2 = (n) => String(n).padStart(2, '0');
  const list = [];
  let day = 1;
  let wk = 1;

  while (day <= daysInMonth) {
    const start = new Date(year, safeMonth - 1, day);
    const isoDow = start.getDay() === 0 ? 7 : start.getDay(); // Mon=1 .. Sun=7
    const daysToSunday = 7 - isoDow;
    const endDay = Math.min(daysInMonth, day + daysToSunday);
    const end = new Date(year, safeMonth - 1, endDay);
    const sIso = toIsoDate(start);
    const eIso = toIsoDate(end);
    const d1 = pad2(day);
    const d2 = pad2(endDay);
    list.push({
      key: `${sIso}..${eIso}`,
      startDate: sIso,
      endDate: eIso,
      label: `Week ${wk} (${d1} ${mShort} – ${d2} ${mShort} ${year})`,
      shortLabel: `W${wk} ${mShort} '${yy} (${d1}-${d2})`
    });
    day = endDay + 1;
    wk += 1;
  }
  return list;
}

export function getCalendarWeekOptions(years = []) {
  const sortedYears = years.length ? [...new Set(years)].sort((a, b) => a - b) : [new Date().getFullYear()];
  const out = [];
  for (const yr of sortedYears) {
    for (let m = 1; m <= 12; m++) {
      out.push(...getMonthCalendarWeekOptions(yr, m));
    }
  }
  return out;
}

export function getCalendarMonthOptions(years = []) {
  const sortedYears = years.length ? [...new Set(years)].sort((a, b) => a - b) : [new Date().getFullYear()];
  const out = [];
  for (const yr of sortedYears) {
    const yy = String(yr % 100).padStart(2, '0');
    for (let m = 1; m <= 12; m++) {
      const start = new Date(yr, m - 1, 1);
      const end = new Date(yr, m, 0);
      out.push({
        key: `${yr}-${String(m).padStart(2, '0')}`,
        startDate: toIsoDate(start),
        endDate: toIsoDate(end),
        label: `${FULL_MONTHS[m - 1]} ${yr}`,
        shortLabel: `${SHORT_MONTHS[m - 1]} '${yy}`
      });
    }
  }
  return out;
}

export function getCalendarYearOptions(years = []) {
  const sortedYears = years.length ? [...new Set(years)].sort((a, b) => a - b) : [new Date().getFullYear()];
  return sortedYears.map((yr) => ({
    key: String(yr),
    startDate: `${yr}-01-01`,
    endDate: `${yr}-12-31`,
    label: String(yr),
    shortLabel: String(yr)
  }));
}

export function getCustomRangePeriodOptions(startDateStr, endDateStr) {
  const start = parseDateOrNull(startDateStr);
  const end = parseDateOrNull(endDateStr);
  if (!start || !end || start.getTime() > end.getTime()) return [];
  const spanDays = Math.round((end.getTime() - start.getTime()) / 86400000) + 1;
  const out = [];
  if (spanDays <= 31) {
    let cur = new Date(start.getFullYear(), start.getMonth(), start.getDate());
    while (cur.getTime() <= end.getTime()) {
      const iso = toIsoDate(cur);
      const dayPad = String(cur.getDate()).padStart(2, '0');
      const mShort = SHORT_MONTHS[cur.getMonth()];
      out.push({
        key: `${iso}..${iso}`,
        startDate: iso,
        endDate: iso,
        label: `${dayPad} ${mShort} ${cur.getFullYear()}`,
        shortLabel: `${dayPad} ${mShort}`
      });
      cur = new Date(cur.getFullYear(), cur.getMonth(), cur.getDate() + 1);
    }
  } else if (spanDays <= 120) {
    let cur = new Date(start.getFullYear(), start.getMonth(), start.getDate());
    let idx = 1;
    while (cur.getTime() <= end.getTime()) {
      const dow = cur.getDay() === 0 ? 7 : cur.getDay();
      const daysToSun = 7 - dow;
      const cand = new Date(cur.getFullYear(), cur.getMonth(), cur.getDate() + daysToSun);
      const bucketEnd = cand.getTime() > end.getTime() ? end : cand;
      const sIso = toIsoDate(cur);
      const eIso = toIsoDate(bucketEnd);
      const d1 = String(cur.getDate()).padStart(2, '0');
      const m1 = SHORT_MONTHS[cur.getMonth()];
      const d2 = String(bucketEnd.getDate()).padStart(2, '0');
      const m2 = SHORT_MONTHS[bucketEnd.getMonth()];
      out.push({
        key: `${sIso}..${eIso}`,
        startDate: sIso,
        endDate: eIso,
        label: `Wk ${idx} (${d1} ${m1} – ${d2} ${m2})`,
        shortLabel: `${d1} ${m1}–${d2}`
      });
      cur = new Date(bucketEnd.getFullYear(), bucketEnd.getMonth(), bucketEnd.getDate() + 1);
      idx += 1;
    }
  } else {
    let cur = new Date(start.getFullYear(), start.getMonth(), start.getDate());
    while (cur.getTime() <= end.getTime()) {
      const monthEnd = new Date(cur.getFullYear(), cur.getMonth() + 1, 0);
      const bucketEnd = monthEnd.getTime() > end.getTime() ? end : monthEnd;
      const sIso = toIsoDate(cur);
      const eIso = toIsoDate(bucketEnd);
      const mShort = SHORT_MONTHS[cur.getMonth()];
      const mFull = FULL_MONTHS[cur.getMonth()];
      const yy = String(cur.getFullYear() % 100).padStart(2, '0');
      out.push({
        key: `${sIso}..${eIso}`,
        startDate: sIso,
        endDate: eIso,
        label: `${mFull} ${cur.getFullYear()}`,
        shortLabel: `${mShort} '${yy}`
      });
      cur = new Date(bucketEnd.getFullYear(), bucketEnd.getMonth(), bucketEnd.getDate() + 1);
    }
  }
  return out;
}

function computePeriodBreakdown(startDate, endDate, loans, inspections, payments, receivables, settings) {
  let a1LoanIncome = 0;
  let a1InspectionIncome = 0;
  let a1AdjustmentNet = 0;
  let a1DirectCollected = 0;
  let a2LoanIncome = 0;
  let a2AdjustmentNet = 0;
  let helperLoanIncome = 0;
  let helperAdjustmentNet = 0;

  for (const loan of loans || []) {
    const staff = Boolean(loan.isBankStaff ?? loan.bankStaff ?? false);
    if (staff) continue;
    const d = String(loan.date || '').slice(0, 10);
    if (!d || d < startDate || d > endDate) continue;
    const alloc = allocateFee(loan.charge, settings);
    const chg = Number(loan.charge) || 0;
    const rec = Math.max(0, Number(loan.received) || 0);
    const ratio = chg > 0 ? Math.min(1, Math.max(0, Math.min(chg, rec) / chg)) : 1;

    a1LoanIncome += Number(alloc.a1) || 0;
    a1DirectCollected += roundTwoDecimals((Number(alloc.a1) || 0) * ratio);
    a2LoanIncome += Number(alloc.a2) || 0;
    helperLoanIncome += Number(alloc.helper) || 0;
  }

  for (const insp of inspections || []) {
    const d = String(insp.date || '').slice(0, 10);
    if (!d || d < startDate || d > endDate) continue;
    const net = calculateInspectionNet(insp, settings);
    a1InspectionIncome += net;
    a1DirectCollected += net;
  }

  let recDeductA1 = 0;
  let recPaidA1 = 0;
  for (const rec of receivables || []) {
    const sd = String(rec.sourceDate || '').slice(0, 10);
    const recAlloc = allocateFee(rec.amount, settings);
    if (sd && sd >= startDate && sd <= endDate) {
      a1AdjustmentNet -= recAlloc.a1;
      recDeductA1 += recAlloc.a1;
      a2AdjustmentNet -= recAlloc.a2;
      helperAdjustmentNet -= recAlloc.helper;
    }
    for (const p of rec.payments || []) {
      const pd = String(p.date || '').slice(0, 10);
      if (pd && pd >= startDate && pd <= endDate) {
        const pAlloc = allocateFee(p.amount, settings);
        a1AdjustmentNet += pAlloc.a1;
        recPaidA1 += pAlloc.a1;
        a2AdjustmentNet += pAlloc.a2;
        helperAdjustmentNet += pAlloc.helper;
      }
    }
  }

  let a2Settled = 0;
  let helperSettled = 0;
  for (const payment of payments || []) {
    if (payment.status === 'reversed') continue;
    const d = String(payment.date || '').slice(0, 10);
    if (!d || d < startDate || d > endDate) continue;
    const amt = Number(payment.amount) || 0;
    if (payment.acct === 'a2') a2Settled += amt;
    else if (payment.acct === 'hA1' || payment.acct === 'hA2') helperSettled += amt;
  }

  const rA1Loan = roundTwoDecimals(a1LoanIncome);
  const rA1Insp = roundTwoDecimals(a1InspectionIncome);
  const rA1Adj = roundTwoDecimals(a1AdjustmentNet);
  const rA1Earned = roundTwoDecimals(a1LoanIncome + a1InspectionIncome + a1AdjustmentNet);
  const rawA1Settled = roundTwoDecimals(a1DirectCollected - recDeductA1 + recPaidA1);
  const rA1Settled = Math.max(0, Math.min(Math.max(0, rA1Earned), rawA1Settled));
  const rA1Pending = Math.max(0, roundTwoDecimals(rA1Earned - rA1Settled));

  const rA2Loan = roundTwoDecimals(a2LoanIncome);
  const rA2Adj = roundTwoDecimals(a2AdjustmentNet);
  const rA2Earned = roundTwoDecimals(a2LoanIncome + a2AdjustmentNet);
  const rA2Settled = roundTwoDecimals(a2Settled);
  const rA2Pending = Math.max(0, roundTwoDecimals(rA2Earned - rA2Settled));

  const rHelperLoan = roundTwoDecimals(helperLoanIncome);
  const rHelperAdj = roundTwoDecimals(helperAdjustmentNet);
  const rHelperEarned = roundTwoDecimals(helperLoanIncome + helperAdjustmentNet);
  const rHelperSettled = roundTwoDecimals(helperSettled);
  const rHelperPending = Math.max(0, roundTwoDecimals(rHelperEarned - rHelperSettled));

  return {
    a1Earned: rA1Earned,
    a1Settled: rA1Settled,
    a1Pending: rA1Pending,
    a2Earned: rA2Earned,
    a2Settled: rA2Settled,
    a2Pending: rA2Pending,
    helperEarned: rHelperEarned,
    helperSettled: rHelperSettled,
    helperPending: rHelperPending,
    a1LoanIncome: rA1Loan,
    a1InspectionIncome: rA1Insp,
    a1AdjustmentNet: rA1Adj,
    a2LoanIncome: rA2Loan,
    a2AdjustmentNet: rA2Adj,
    helperLoanIncome: rHelperLoan,
    helperAdjustmentNet: rHelperAdj
  };
}

function extractCategoryTotals(category, b) {
  switch (category) {
    case 'appraiser1':
      return { earned: b.a1Earned, settled: b.a1Settled, pending: b.a1Pending };
    case 'appraiser2':
      return { earned: b.a2Earned, settled: b.a2Settled, pending: b.a2Pending };
    case 'helper':
      return { earned: b.helperEarned, settled: b.helperSettled, pending: b.helperPending };
    default: // 'overall' = Total Income (AP1 + AP2 + H)
      return {
        earned: roundTwoDecimals(b.a1Earned + b.a2Earned + b.helperEarned),
        settled: roundTwoDecimals(b.a1Settled + b.a2Settled + b.helperSettled),
        pending: roundTwoDecimals(b.a1Pending + b.a2Pending + b.helperPending)
      };
  }
}

export function getAnalyticsPeriodDrillDown(category, option, loans, inspections, payments, receivables, customers, settings) {
  const s = createDefaultSettings(settings);
  const custMap = new Map((customers || []).map((c) => [c.id, c]));
  const items = [];
  const start = option.startDate;
  const end = option.endDate;

  for (const loan of loans || []) {
    const staff = Boolean(loan.isBankStaff ?? loan.bankStaff ?? false);
    if (staff) continue;
    const d = String(loan.date || '').slice(0, 10);
    if (!d || d < start || d > end) continue;
    const alloc = allocateFee(loan.charge, s);
    const amt = category === 'appraiser1'
      ? alloc.a1
      : category === 'appraiser2'
      ? alloc.a2
      : category === 'helper'
      ? alloc.helper
      : roundTwoDecimals(alloc.a1 + alloc.a2 + alloc.helper);
    const custName = custMap.get(loan.cid)?.name || 'Customer';
    const tag = String(loan.loanType || '').trim().toUpperCase() || 'Loan';
    items.push({
      id: `loan_${loan.id}`,
      date: d,
      kind: 'loan',
      title: `${loan.ledger || 'Gold Loan'} · ${custName}`,
      subtitle: `${tag} · Principal ${formatInr(loan.amount)} · Fee ${formatInr(loan.charge)}`,
      amount: amt,
      secondaryLabel: category === 'overall' ? `AP1 ${formatInr(alloc.a1)} + AP2 ${formatInr(alloc.a2)} + H ${formatInr(alloc.helper)}` : ''
    });
  }

  if (category === 'overall' || category === 'appraiser1') {
    for (const insp of inspections || []) {
      const d = String(insp.date || '').slice(0, 10);
      if (!d || d < start || d > end) continue;
      const net = calculateInspectionNet(insp, s);
      if (net <= 0 && (Number(insp.charge) || 0) <= 0) continue;
      items.push({
        id: `insp_${insp.id}`,
        date: d,
        kind: 'inspection',
        title: `Inspection · ${insp.branch || 'Branch'}`,
        subtitle: `${insp.packets || 0} pkts · Received ${formatInr(insp.received)} / ${formatInr(insp.charge)}`,
        amount: net,
        secondaryLabel: Number(insp.received) < Number(insp.charge) ? 'Receivable due' : 'Received'
      });
    }
  }

  for (const rec of receivables || []) {
    const label = rec.description && rec.description.trim() ? rec.description : rec.id;
    const sd = String(rec.sourceDate || '').slice(0, 10);
    if (sd && sd >= start && sd <= end) {
      const recAlloc = allocateFee(rec.amount, s);
      const amt = -(category === 'appraiser1'
        ? recAlloc.a1
        : category === 'appraiser2'
        ? recAlloc.a2
        : category === 'helper'
        ? recAlloc.helper
        : roundTwoDecimals(recAlloc.a1 + recAlloc.a2 + recAlloc.helper));
      if (amt !== 0) {
        items.push({
          id: `rec_src_${rec.id}`,
          date: sd,
          kind: 'adjustment',
          title: `Income Adjustment · ${label}`,
          subtitle: `Unreceived adjustment (${formatInr(rec.amount)} total)`,
          amount: amt,
          secondaryLabel: 'Deducted'
        });
      }
    }
    for (const p of rec.payments || []) {
      const pd = String(p.date || '').slice(0, 10);
      if (pd && pd >= start && pd <= end) {
        const pAlloc = allocateFee(p.amount, s);
        const amt = category === 'appraiser1'
          ? pAlloc.a1
          : category === 'appraiser2'
          ? pAlloc.a2
          : category === 'helper'
          ? pAlloc.helper
          : roundTwoDecimals(pAlloc.a1 + pAlloc.a2 + pAlloc.helper);
        if (amt !== 0) {
          items.push({
            id: `rec_pay_${rec.id}_${p.id}`,
            date: pd,
            kind: 'adjustment',
            title: `Adjustment Received · ${label}`,
            subtitle: p.reference || 'Pending collection received',
            amount: amt,
            secondaryLabel: 'Recovered'
          });
        }
      }
    }
  }

  for (const payment of payments || []) {
    if (payment.status === 'reversed') continue;
    const d = String(payment.date || '').slice(0, 10);
    if (!d || d < start || d > end) continue;
    const include =
      (category === 'overall' && (payment.acct === 'a2' || payment.acct === 'hA1' || payment.acct === 'hA2')) ||
      (category === 'appraiser2' && payment.acct === 'a2') ||
      (category === 'helper' && (payment.acct === 'hA1' || payment.acct === 'hA2'));
    if (include) {
      const acctLabel =
        payment.acct === 'a2'
          ? s.appraiser2Name
          : payment.acct === 'hA1'
          ? `${s.helperName} (via ${s.appraiser1Name})`
          : `${s.helperName} (via ${s.appraiser2Name})`;
      items.push({
        id: `pay_${payment.id}`,
        date: d,
        kind: 'settlement',
        title: `Settlement · ${acctLabel}`,
        subtitle: payment.note || 'Settlement payment recorded',
        amount: Number(payment.amount) || 0,
        secondaryLabel: 'Paid'
      });
    }
  }

  items.sort((a, b) => b.date.localeCompare(a.date));
  const b = computePeriodBreakdown(start, end, loans, inspections, payments, receivables, s);
  const { earned, settled, pending } = extractCategoryTotals(category, b);
  return {
    option,
    earned,
    settled,
    pending,
    a1Earned: b.a1Earned,
    a2Earned: b.a2Earned,
    helperEarned: b.helperEarned,
    items
  };
}

function computePreviousPeriodRangeJs(mode, startIso, endIso) {
  const start = parseDateOrNull(startIso);
  const end = parseDateOrNull(endIso);
  if (!start || !end) return { prevStart: startIso, prevEnd: endIso };

  if (mode === 'yearly' && start.getMonth() === 0 && start.getDate() === 1 && end.getMonth() === 11 && end.getDate() === 31) {
    const yearSpan = Math.max(1, end.getFullYear() - start.getFullYear() + 1);
    return {
      prevStart: `${start.getFullYear() - yearSpan}-01-01`,
      prevEnd: `${start.getFullYear() - 1}-12-31`
    };
  }
  const endMonthDays = new Date(end.getFullYear(), end.getMonth() + 1, 0).getDate();
  if (mode === 'monthly' && start.getDate() === 1 && end.getDate() === endMonthDays) {
    const months = Math.max(1, (end.getFullYear() - start.getFullYear()) * 12 + (end.getMonth() - start.getMonth()) + 1);
    const pStart = new Date(start.getFullYear(), start.getMonth() - months, 1);
    const pEnd = new Date(start.getFullYear(), start.getMonth(), 0);
    return { prevStart: toIsoDate(pStart), prevEnd: toIsoDate(pEnd) };
  }
  const days = Math.max(1, Math.round((end.getTime() - start.getTime()) / 86400000) + 1);
  const pEnd = new Date(start.getFullYear(), start.getMonth(), start.getDate() - 1);
  const pStart = new Date(pEnd.getFullYear(), pEnd.getMonth(), pEnd.getDate() - (days - 1));
  return { prevStart: toIsoDate(pStart), prevEnd: toIsoDate(pEnd) };
}

function buildAnalyticsInsightsJs({
  category,
  settings,
  totalEarned,
  totalSettled,
  totalPending,
  tb,
  helperA1Allocation,
  helperA2Allocation,
  periodComparison,
  series
}) {
  const insights = [];
  if (tb.a1Earned !== tb.a2Earned) {
    const diff = roundTwoDecimals(Math.abs(tb.a1Earned - tb.a2Earned));
    if (tb.a1InspectionIncome !== 0) {
      insights.push(
        `${settings.appraiser1Name} earned ${formatInr(tb.a1Earned)} vs ${settings.appraiser2Name}'s ${formatInr(tb.a2Earned)} (${formatInr(diff)} difference): loan fee pools earned ${formatInr(tb.a1LoanIncome)} and ${formatInr(tb.a2LoanIncome)}, while Inspection income (${formatInr(tb.a1InspectionIncome)}) goes 100% to ${settings.appraiser1Name}.`
      );
    } else {
      insights.push(
        `${settings.appraiser1Name} earned ${formatInr(tb.a1Earned)} vs ${settings.appraiser2Name}'s ${formatInr(tb.a2Earned)} based on configured fee split (${settings.split1}% / ${settings.split2}%).`
      );
    }
  } else if (tb.a1Earned > 0) {
    insights.push(
      `${settings.appraiser1Name} and ${settings.appraiser2Name} earned equal income (${formatInr(tb.a1Earned)} each) with no inspection income in this range.`
    );
  }

  if (totalEarned > 0) {
    const pct = roundTwoDecimals((totalSettled / totalEarned) * 100);
    insights.push(
      `Collection rate is ${pct}% (${formatInr(totalSettled)} settled of ${formatInr(totalEarned)} earned; ${formatInr(totalPending)} pending).`
    );
  }

  if (periodComparison.previousEarned > 0 || totalEarned > 0) {
    const dir = periodComparison.deltaEarned >= 0 ? 'up' : 'down';
    const pctTxt = periodComparison.deltaPercent !== null ? ` (${periodComparison.deltaPercent >= 0 ? '+' : ''}${periodComparison.deltaPercent}%)` : '';
    insights.push(
      `Earned income is ${dir} by ${formatInr(Math.abs(periodComparison.deltaEarned))}${pctTxt} compared to the prior period (${periodComparison.previousLabel}: ${formatInr(periodComparison.previousEarned)}).`
    );
  }

  if (tb.helperPending > 0 && (category === 'overall' || category === 'helper')) {
    insights.push(
      `${settings.helperName}'s full unpaid pending (${formatInr(tb.helperPending)}) is shared equally for responsibility: ${formatInr(helperA1Allocation)} (${settings.appraiser1Name}) + ${formatInr(helperA2Allocation)} (${settings.appraiser2Name}).`
    );
  }

  let peak = null;
  for (const pt of series || []) {
    if (!peak || pt.earned > peak.earned) peak = pt;
  }
  if ((series || []).length > 1 && peak && peak.earned > 0) {
    insights.push(`Highest sub-period was ${peak.label} with ${formatInr(peak.earned)} earned.`);
  }
  return insights;
}

export function calculateAdvancedAnalytics({
  category = 'overall',
  mode = 'monthly',
  fromKey = '',
  toKey = '',
  customStartDate = '',
  customEndDate = '',
  loans = [],
  inspections = [],
  payments = [],
  receivables = [],
  customers = [],
  settings = {},
  today = new Date()
} = {}) {
  const s = createDefaultSettings(settings);
  const curYr = today.getFullYear();
  const years = getAllAvailableAnalyticsYears(loans, inspections, receivables, payments, curYr);

  let allOptions = [];
  let fromOption;
  let toOption;
  let isRangeValid;
  let selectedOptions = [];

  if (mode === 'custom') {
    const defStart = toIsoDate(new Date(today.getFullYear(), today.getMonth(), 1));
    const defEnd = toIsoDate(today);
    const sDate = parseDateOrNull(customStartDate) ? String(customStartDate).slice(0, 10) : defStart;
    const eDate = parseDateOrNull(customEndDate) ? String(customEndDate).slice(0, 10) : defEnd;
    fromOption = {
      key: sDate,
      startDate: sDate,
      endDate: sDate,
      label: formatDateDisplay(sDate),
      shortLabel: formatDateDisplay(sDate)
    };
    toOption = {
      key: eDate,
      startDate: eDate,
      endDate: eDate,
      label: formatDateDisplay(eDate),
      shortLabel: formatDateDisplay(eDate)
    };
    isRangeValid = sDate <= eDate;
    selectedOptions = isRangeValid ? getCustomRangePeriodOptions(sDate, eDate) : [];
    allOptions = selectedOptions;
  } else {
    allOptions =
      mode === 'weekly'
        ? getCalendarWeekOptions(years)
        : mode === 'yearly'
        ? getCalendarYearOptions(years)
        : getCalendarMonthOptions(years);

    const fallbackOpt = allOptions[allOptions.length - 1] || {
      key: String(curYr),
      startDate: `${curYr}-01-01`,
      endDate: `${curYr}-12-31`,
      label: String(curYr),
      shortLabel: String(curYr)
    };

    const curYm = `${curYr}-${String(today.getMonth() + 1).padStart(2, '0')}`;
    let defaultFromIdx = 0;
    let defaultToIdx = allOptions.length - 1;
    if (mode === 'weekly') {
      const first = allOptions.findIndex((o) => o.startDate.startsWith(curYm));
      const last = allOptions.findLastIndex((o) => o.startDate.startsWith(curYm));
      if (first >= 0) defaultFromIdx = first;
      if (last >= 0) defaultToIdx = last;
    } else if (mode === 'monthly') {
      const first = allOptions.findIndex((o) => o.key === `${curYr}-01`);
      const last = allOptions.findLastIndex((o) => o.key === `${curYr}-12`);
      if (first >= 0) defaultFromIdx = first;
      if (last >= 0) defaultToIdx = last;
    }

    let fromIdx = fromKey ? allOptions.findIndex((o) => o.key === fromKey) : -1;
    if (fromIdx < 0) fromIdx = defaultFromIdx;
    let toIdx = toKey ? allOptions.findIndex((o) => o.key === toKey) : -1;
    if (toIdx < 0) toIdx = defaultToIdx;

    fromOption = allOptions[fromIdx] || fallbackOpt;
    toOption = allOptions[toIdx] || fallbackOpt;
    isRangeValid = fromOption.startDate <= toOption.startDate;
    selectedOptions = isRangeValid && fromIdx <= toIdx ? allOptions.slice(fromIdx, toIdx + 1) : [];
  }

  if (!isRangeValid) {
    return {
      category,
      mode,
      options: allOptions,
      fromOption,
      toOption,
      isRangeValid: false,
      totalEarned: 0,
      totalSettled: 0,
      totalPending: 0,
      a1Earned: 0,
      a2Earned: 0,
      a1Settled: 0,
      a2Settled: 0,
      a1Pending: 0,
      a2Pending: 0,
      helperEarned: 0,
      helperSettled: 0,
      helperPending: 0,
      helperA1Allocation: 0,
      helperA2Allocation: 0,
      teamComparisons: [],
      periodComparison: null,
      insights: [],
      series: [],
      history: []
    };
  }

  const series = selectedOptions.map((opt) => {
    const b = computePeriodBreakdown(opt.startDate, opt.endDate, loans, inspections, payments, receivables, s);
    const { earned, settled, pending } = extractCategoryTotals(category, b);
    return {
      key: opt.key,
      startDate: opt.startDate,
      endDate: opt.endDate,
      label: opt.label,
      shortLabel: opt.shortLabel,
      earned,
      settled,
      pending,
      a1Earned: b.a1Earned,
      a2Earned: b.a2Earned,
      a1Settled: b.a1Settled,
      a2Settled: b.a2Settled,
      helperEarned: b.helperEarned,
      helperSettled: b.helperSettled
    };
  });

  const tb = computePeriodBreakdown(fromOption.startDate, toOption.endDate, loans, inspections, payments, receivables, s);
  const { earned: totalEarned, settled: totalSettled, pending: totalPending } = extractCategoryTotals(category, tb);
  const helperA1Allocation = roundTwoDecimals(tb.helperPending / 2);
  const helperA2Allocation = roundTwoDecimals(tb.helperPending - helperA1Allocation);

  const teamComparisons = [
    {
      key: 'appraiser1',
      name: s.appraiser1Name,
      loanEarned: tb.a1LoanIncome,
      inspectionEarned: tb.a1InspectionIncome,
      adjustmentNet: tb.a1AdjustmentNet,
      totalEarned: tb.a1Earned,
      settled: tb.a1Settled,
      pending: tb.a1Pending,
      helperPendingAllocation: helperA1Allocation
    },
    {
      key: 'appraiser2',
      name: s.appraiser2Name,
      loanEarned: tb.a2LoanIncome,
      inspectionEarned: 0,
      adjustmentNet: tb.a2AdjustmentNet,
      totalEarned: tb.a2Earned,
      settled: tb.a2Settled,
      pending: tb.a2Pending,
      helperPendingAllocation: helperA2Allocation
    },
    {
      key: 'helper',
      name: s.helperName,
      loanEarned: tb.helperLoanIncome,
      inspectionEarned: 0,
      adjustmentNet: tb.helperAdjustmentNet,
      totalEarned: tb.helperEarned,
      settled: tb.helperSettled,
      pending: tb.helperPending,
      helperPendingAllocation: tb.helperPending
    }
  ];

  const { prevStart, prevEnd } = computePreviousPeriodRangeJs(mode, fromOption.startDate, toOption.endDate);
  const prevTb = computePeriodBreakdown(prevStart, prevEnd, loans, inspections, payments, receivables, s);
  const { earned: prevEarned, settled: prevSettled } = extractCategoryTotals(category, prevTb);
  const deltaEarned = roundTwoDecimals(totalEarned - prevEarned);
  const deltaPercent = Math.abs(prevEarned) > 0.001 ? roundTwoDecimals((deltaEarned / Math.abs(prevEarned)) * 100) : null;
  const periodComparison = {
    previousStartDate: prevStart,
    previousEndDate: prevEnd,
    previousLabel: `${formatDateDisplay(prevStart)} – ${formatDateDisplay(prevEnd)}`,
    previousEarned: prevEarned,
    previousSettled: prevSettled,
    deltaEarned,
    deltaPercent
  };

  const insights = buildAnalyticsInsightsJs({
    category,
    settings: s,
    totalEarned,
    totalSettled,
    totalPending,
    tb,
    helperA1Allocation,
    helperA2Allocation,
    periodComparison,
    series
  });

  const drill = getAnalyticsPeriodDrillDown(
    category,
    {
      key: `${fromOption.startDate}..${toOption.endDate}`,
      startDate: fromOption.startDate,
      endDate: toOption.endDate,
      label: `${fromOption.label} to ${toOption.label}`,
      shortLabel: ''
    },
    loans,
    inspections,
    payments,
    receivables,
    customers,
    s
  );

  return {
    category,
    mode,
    options: allOptions,
    fromOption,
    toOption,
    isRangeValid: true,
    totalEarned,
    totalSettled,
    totalPending,
    ...tb,
    helperA1Allocation,
    helperA2Allocation,
    teamComparisons,
    periodComparison,
    insights,
    series,
    history: drill.items
  };
}

export function validateExternalInspectionFormValues(form = {}) {
  if (!sanitizeText(form.appraiserName, 160)) {
    return 'External Bank Appraiser Name is required.';
  }
  const packetsRaw = String(form.packets ?? '').trim();
  if (!/^\d+$/.test(packetsRaw) || parseInt(packetsRaw, 10) < 0 || parseInt(packetsRaw, 10) > 100000) {
    return 'Number of packets must be a valid whole number (0 or more).';
  }
  const dates = Array.isArray(form.dates) ? form.dates : [];
  for (const d of dates) {
    if (!isValidIsoDate(d)) {
      return `Invalid inspection date: ${d}`;
    }
  }
  return '';
}

export function matchesExternalInspectionQuery(ext, query) {
  const q = String(query || '').trim().toLowerCase();
  if (!q) return true;
  if (!ext) return false;
  return [
    ext.appraiserName,
    ext.managerName,
    ext.notes,
    String(ext.packets ?? ''),
    ...(ext.dates || []),
    ...(ext.dates || []).map((d) => formatDateDisplay(d))
  ].some((f) => String(f || '').toLowerCase().includes(q));
}

// =========================================================================
// Gold Loan Natural Ledger Sorting & Duplicate Ledger Detection
// =========================================================================

export const LOAN_SORT_OPTIONS = [
  { value: 'date_desc', label: 'Date — Newest to Oldest' },
  { value: 'date_asc', label: 'Date — Oldest to Newest' },
  { value: 'ledger_asc', label: 'Ledger Number — Ascending' },
  { value: 'ledger_desc', label: 'Ledger Number — Descending' },
  { value: 'above_threshold', label: 'Loans Above Threshold' },
  { value: 'below_threshold', label: 'Loans Below Threshold' }
];

function tokenizeNaturalLedger(raw) {
  const s = String(raw || '').trim();
  if (!s) return [];
  return s.match(/\d+|\D+/g) || [];
}

export function compareLedgerNumbers(aRaw, bRaw) {
  const a = String(aRaw || '').trim();
  const b = String(bRaw || '').trim();
  if (!a && !b) return 0;
  if (!a) return 1;
  if (!b) return -1;

  const chunksA = tokenizeNaturalLedger(a);
  const chunksB = tokenizeNaturalLedger(b);
  const len = Math.min(chunksA.length, chunksB.length);

  for (let i = 0; i < len; i++) {
    const ca = chunksA[i];
    const cb = chunksB[i];
    const aIsNum = /^\d+$/.test(ca);
    const bIsNum = /^\d+$/.test(cb);
    if (aIsNum && bIsNum) {
      const na = ca.replace(/^0+/, '') || '0';
      const nb = cb.replace(/^0+/, '') || '0';
      if (na.length !== nb.length) return na.length - nb.length;
      if (na !== nb) return na < nb ? -1 : 1;
      if (ca.length !== cb.length) return ca.length - cb.length;
    } else if (aIsNum !== bIsNum) {
      return aIsNum ? -1 : 1;
    } else {
      const la = ca.toLowerCase();
      const lb = cb.toLowerCase();
      if (la !== lb) return la < lb ? -1 : 1;
    }
  }
  if (chunksA.length !== chunksB.length) return chunksA.length - chunksB.length;
  return a.toLowerCase().localeCompare(b.toLowerCase());
}

export function sortGoldLoans(loans = [], sortBy = 'ledger_desc', threshold = 500000) {
  const mode = String(sortBy || 'ledger_desc');
  const thresh = Math.max(0, Number(threshold) || 0);
  const base = mode === 'above_threshold'
    ? (loans || []).filter((l) => (Number(l?.amount) || 0) > thresh)
    : mode === 'below_threshold'
    ? (loans || []).filter((l) => (Number(l?.amount) || 0) <= thresh)
    : [...(loans || [])];
  const cmpDateDesc = (a, b) =>
    (b.date || '').localeCompare(a.date || '') ||
    (b.createdAt || '').localeCompare(a.createdAt || '');
  const cmpDateAsc = (a, b) =>
    (a.date || '').localeCompare(b.date || '') ||
    (a.createdAt || '').localeCompare(b.createdAt || '');

  switch (mode) {
    case 'date_asc':
      return base.sort((a, b) => cmpDateAsc(a, b) || compareLedgerNumbers(a.ledger, b.ledger));
    case 'ledger_asc':
      return base.sort((a, b) => compareLedgerNumbers(a.ledger, b.ledger) || cmpDateDesc(a, b));
    case 'ledger_desc':
      return base.sort((a, b) => compareLedgerNumbers(b.ledger, a.ledger) || cmpDateDesc(a, b));
    case 'above_threshold':
    case 'below_threshold':
      return base.sort((a, b) => cmpDateDesc(a, b) || ((Number(b?.amount) || 0) - (Number(a?.amount) || 0)) || compareLedgerNumbers(b.ledger, a.ledger));
    case 'date_desc':
    default:
      return base.sort((a, b) => cmpDateDesc(a, b) || compareLedgerNumbers(b.ledger, a.ledger));
  }
}

export function normalizeLedgerForDuplicate(raw) {
  const upper = String(raw || '').trim().toUpperCase();
  if (!upper) return '';
  const tokens = upper.split(/[^A-Z0-9]+/).filter(Boolean);
  if (tokens.length > 0) return tokens.join('/');
  return upper.replace(/\s+/g, '');
}

export function findLedgerDuplicates(ledger, existingLoans = [], excludeLoanId = '') {
  const targetNorm = normalizeLedgerForDuplicate(ledger);
  if (!targetNorm) return [];
  const excl = excludeLoanId ? String(excludeLoanId) : '';
  const matches = [];
  for (const loan of existingLoans || []) {
    if (!loan || (excl && loan.id === excl)) continue;
    if (normalizeLedgerForDuplicate(loan.ledger) === targetNorm) {
      matches.push(loan);
    }
  }
  return sortGoldLoans(matches, 'date_desc');
}



