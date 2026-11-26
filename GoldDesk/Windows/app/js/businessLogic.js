import { createDefaultSettings } from './models.js';
import {
  isAllowedGoldRateUrl,
  isValidIsoDate,
  isValidMobile,
  isValidOptionalAadhaar,
  isValidOptionalAge,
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

const inrFormatter = new Intl.NumberFormat('en-IN', { maximumFractionDigits: 2 });

export function formatInr(amount) {
  const v = Number(amount);
  return '₹' + inrFormatter.format(Number.isFinite(v) ? v : 0);
}

export function formatInrNumberOnly(amount) {
  const v = Number(amount);
  return inrFormatter.format(Number.isFinite(v) ? v : 0);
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
  return roundInteger(fee);
}

/**
 * Largest remainder integer rupee allocation matching Android kE() / allocateFee().
 */
export function allocateFee(chargeInput, settings) {
  const s = createDefaultSettings(settings);
  const n = Math.max(0, roundInteger(Number(chargeInput) || 0));
  const rawParts = [
    (n * s.split1) / 100,
    (n * s.split2) / 100,
    (n * s.splitHelper) / 100
  ];
  const intParts = rawParts.map((x) => Math.floor(x));
  let rem = Math.trunc(n - (intParts[0] + intParts[1] + intParts[2]));

  const indices = [0, 1, 2].sort((i, j) => {
    const diffJ = Math.round((rawParts[j] - intParts[j]) * 1000000);
    const diffI = Math.round((rawParts[i] - intParts[i]) * 1000000);
    const cmp = diffJ - diffI;
    return cmp !== 0 ? cmp : i - j;
  });

  for (const idx of indices) {
    if (rem > 0) {
      intParts[idx] += 1;
      rem--;
    }
  }

  const a1 = intParts[0];
  const a2 = intParts[1];
  const helper = intParts[2];
  const payA1 = roundInteger(helper / 2);
  const payA2 = helper - payA1;

  return { charge: n, a1, a2, helper, payA1, payA2 };
}

export function calculateBankShare(inspection, settings) {
  const s = createDefaultSettings(settings);
  const rec = Number(inspection?.received) || 0;
  if (s.bankMode === 'fixed') {
    return Math.min(rec, s.bankShareValue);
  }
  return roundInteger((rec * s.bankShareValue) / 100);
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

export function calculateSettlements(loans, payments, settings) {
  let a2Accrued = 0;
  let hA1Accrued = 0;
  let hA2Accrued = 0;

  for (const loan of loans || []) {
    const staff = Boolean(loan.isBankStaff ?? loan.bankStaff ?? false);
    if (staff) continue;
    const alloc = loan.alloc && Number(loan.alloc.charge) > 0
      ? loan.alloc
      : allocateFee(loan.charge, settings);
    a2Accrued += Number(alloc.a2) || 0;
    hA1Accrued += Number(alloc.payA1) || 0;
    hA2Accrued += Number(alloc.payA2) || 0;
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

  return {
    a2,
    hA1,
    hA2,
    helperPending: roundTwoDecimals(hA1.pending + hA2.pending)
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
    if (rec.sourceDate) {
      stream.push({ date: rec.sourceDate, amount: -(Number(rec.amount) || 0), type: 'Pending adjustment', ref: label, kind: 'adjust' });
    }
    for (const p of rec.payments || []) {
      if (p.date) {
        stream.push({ date: p.date, amount: Number(p.amount) || 0, type: 'Pending received', ref: label, kind: 'adjust' });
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

  const settlements = calculateSettlements(loans, payments, settings);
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

export function getPeriodSeries(loans, inspections, receivables, settings, period, refDateStr) {
  const stream = getIncomeStream(loans, inspections, receivables, settings);
  const refDate = parseDateOrNull(refDateStr) || new Date();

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
        value: sumIncome(stream, sStr, eStr),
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
      value: sumIncome(stream, k, k),
      isSunday: cur.getDay() === 0
    });
    cur = new Date(cur.getFullYear(), cur.getMonth(), cur.getDate() + 1);
  }
  return points;
}

export function getWeeklyChartData(loans, inspections, receivables, settings, refDate = new Date()) {
  return getPeriodSeries(loans, inspections, receivables, settings, 'week', toIsoDate(refDate))
    .filter((p) => !p.isSunday);
}

function buildAttributionEntries(loans, inspections, receivables, settings) {
  const entries = [];
  for (const loan of loans || []) {
    const staff = Boolean(loan.isBankStaff ?? loan.bankStaff ?? false);
    if (staff || !loan.date) continue;
    const alloc = loan.alloc?.charge > 0 ? loan.alloc : allocateFee(loan.charge, settings);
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
      const amt = Number(rec.amount) || 0;
      entries.push({
        date: String(rec.sourceDate).slice(0, 10),
        total: -amt,
        a1: -amt,
        a2: 0,
        helper: 0
      });
    }
    for (const p of rec.payments || []) {
      if (p.date) {
        const amt = Number(p.amount) || 0;
        entries.push({
          date: String(p.date).slice(0, 10),
          total: amt,
          a1: amt,
          a2: 0,
          helper: 0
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

export function matchesCustomerQuery(cust, query) {
  const q = String(query || '').trim().toLowerCase();
  if (!q) return true;
  if (!cust) return false;
  return [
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
    cust.nomineeRelation
  ].some((f) => String(f || '').toLowerCase().includes(q));
}

export function matchesLoanQuery(loan, cust, query) {
  const q = String(query || '').trim().toLowerCase();
  if (!q) return true;
  if (!loan) return false;
  return [
    loan.ledger,
    loan.loanAccountNumber,
    loan.loanType,
    loan.bankCustomerId,
    loan.altMobile,
    loan.nominee,
    loan.nomineeRelation,
    loan.notes,
    String(loan.amount ?? ''),
    loan.date,
    loan.renewal,
    formatDateDisplay(loan.date),
    formatDateDisplay(loan.renewal),
    cust?.name,
    cust?.mobile,
    cust?.altMobile,
    cust?.id,
    cust?.bankCustomerId,
    cust?.ifsc,
    cust?.nominee,
    cust?.nomineeRelation
  ].some((f) => String(f || '').toLowerCase().includes(q));
}

export function validateCustomerRequiredFields({ name, mobile, address, altMobile = '', aadhaar = '', nomineeAge = '' }) {
  const cleanName = sanitizeText(name, 120);
  const cleanMob = sanitizeText(mobile, 24);
  const cleanAddr = sanitizeText(address, 400, { allowNewlines: true });
  if (!cleanName || !cleanMob || !cleanAddr) {
    return 'Full Name, Mobile Number, and Full Address are required.';
  }
  if (!isValidMobile(cleanMob, true)) {
    return 'Enter a valid 10 to 13 digit mobile number.';
  }
  if (!isValidMobile(altMobile, false)) {
    return 'Alternative mobile number must be 10 to 13 digits.';
  }
  if (!isValidOptionalAadhaar(aadhaar)) {
    return 'Aadhaar number must be exactly 12 digits.';
  }
  if (!isValidOptionalAge(nomineeAge)) {
    return 'Nominee age must be a whole number between 1 and 120.';
  }
  return '';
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
  if (!isValidMobile(form?.altMobile, false)) {
    return 'Alternative mobile number must be 10 to 13 digits.';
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
  if (!Number.isFinite(agri) || agri < 1 || agri > 100 || !Number.isFinite(nonAgri) || nonAgri < 1 || nonAgri > 100) {
    return 'Agri and Non-Agri advance percentages must be between 1 and 100.';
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
  const waDigits = String(form?.rateWhatsapp || '').replace(/\D/g, '');
  if (waDigits.length > 0 && !isValidMobile(form.rateWhatsapp, true)) {
    return 'Enter a valid Gold-Rate WhatsApp number (10 to 13 digits).';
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


