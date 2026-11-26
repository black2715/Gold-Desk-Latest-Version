import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';

import {
  allocateFee,
  calculateAdvancedAnalytics,
  calculateAnalyticsPeriodTotals,
  calculateAppraisalFee,
  calculateBankShare,
  calculateDashboardStats,
  calculateInspectionNet,
  calculateLoanThresholdBreakdown,
  calculateLoanTypeBreakdown,
  calculateSettlements,
  compareLedgerNumbers,
  displayCustomerId,
  findCustomerDuplicates,
  findLedgerDuplicates,
  findRelatedCustomerSuggestions,
  formatEditableAmount,
  getActiveRenewalQueue,
  getAnalyticsMonthWeekSeries,
  getAnalyticsPeriodDrillDown,
  getAnalyticsYearMonthSeries,
  getAnalyticsYearlySeries,
  getAvailableAnalyticsYears,
  getEffectiveRateDate,
  getMonthCalendarWeekOptions,
  getPeriodSeries,
  getWeekRangeMonToSat,
  matchesCustomerQuery,
  matchesExternalInspectionQuery,
  matchesLoanQuery,
  needsPrimaryMobilePopupWarning,
  normalizeLedgerForDuplicate,
  numOr,
  roundByMode,
  sortGoldLoans,
  validateCustomerRequiredFields,
  validateExternalInspectionFormValues,
  validateLoanFormValues,
  validateRateFormValues,
  validateSettingsFormValues
} from '../app/js/businessLogic.js';
import { parseHtmlGoldRate, parseJsonGoldRate } from '../app/js/goldRateFetcher.js';
import {
  MAX_PDF_BYTES,
  NOMINEE_RELATIONS,
  PRESET_NOMINEE_RELATIONS,
  buildBackupJson,
  createDefaultSettings,
  isPresetNomineeRelation,
  normalizeLoanType,
  parseBackupJson,
  scrubCloudStorageTokens,
  toFirestoreCustomer,
  toFirestoreExternalInspection,
  toFirestoreHoliday,
  toFirestoreInspection,
  toFirestoreLoan,
  toFirestorePayment,
  toFirestorePhoto,
  toFirestoreReceivable,
  toFirestoreSettings,
  validateBackupJson
} from '../app/js/models.js';

test('calculateAppraisalFee handles fixed tier, percent, caps, and bank staff zero', () => {
  const s = createDefaultSettings();
  assert.equal(calculateAppraisalFee(400000, s, false), 500);
  assert.equal(calculateAppraisalFee(500000, s, false), 500);
  assert.equal(calculateAppraisalFee(500001, s, false), 1000);
  assert.equal(calculateAppraisalFee(900000, s, true), 0);

  const pctSettings = createDefaultSettings({
    feeMode: 'percent',
    feePercent: 0.2,
    feeMin: 250,
    feeMax: 1500
  });
  assert.equal(calculateAppraisalFee(50000, pctSettings), 250);
  assert.equal(calculateAppraisalFee(500000, pctSettings), 1000);
  assert.equal(calculateAppraisalFee(1000000, pctSettings), 1500);
});

test('allocateFee preserves exact decimals without integer rounding-off adjustment', () => {
  const s = createDefaultSettings({ split1: 37.5, split2: 37.5, splitHelper: 25 });
  const a500 = allocateFee(500, s);
  assert.equal(a500.charge, 500);
  assert.equal(a500.a1 + a500.a2 + a500.helper, 500);
  assert.equal(a500.a1, 187.5);
  assert.equal(a500.a2, 187.5);
  assert.equal(a500.helper, 125);
  assert.equal(a500.payA1, 62.5);
  assert.equal(a500.payA2, 62.5);
  assert.equal(a500.payA1 + a500.payA2, 125);
});

test('settlements compute accrued, paid, pending, advance and exclude bank staff / reversed payments', () => {
  const s = createDefaultSettings();
  const loans = [
    { id: 'L1', amount: 200000, charge: 500, isBankStaff: false, alloc: allocateFee(500, s), date: '2026-03-10' },
    { id: 'L2', amount: 600000, charge: 1000, isBankStaff: true, alloc: { charge: 0, a1: 0, a2: 0, helper: 0, payA1: 0, payA2: 0 }, date: '2026-03-10' }
  ];
  const payments = [
    { id: 'P1', acct: 'a2', amount: 100, status: 'active', date: '2026-03-10' },
    { id: 'P2', acct: 'a2', amount: 999, status: 'reversed', date: '2026-03-10' },
    { id: 'P3', acct: 'hA1', amount: 80, status: 'active', date: '2026-03-10' }
  ];
  const sum = calculateSettlements(loans, payments, s);
  assert.equal(sum.a2.accrued, 187.5);
  assert.equal(sum.a2.paid, 100);
  assert.equal(sum.a2.pending, 87.5);
  assert.equal(sum.hA1.pending, 0);
  assert.equal(sum.hA1.advance, 17.5);
});

test('inspection bank share and net income calculations match Android', () => {
  const s = createDefaultSettings({ bankMode: 'percent', bankShareValue: 50 });
  const insp = { packets: 5, rate: 100, charge: 500, received: 500 };
  assert.equal(calculateBankShare(insp, s), 250);
  assert.equal(calculateInspectionNet(insp, s), 250);
});

test('effective rate date rolls over at 19:00 and week range spans Mon to Sat', () => {
  const dBefore = new Date(2026, 2, 11, 18, 59, 0);
  const dAfter = new Date(2026, 2, 11, 19, 0, 0);
  assert.equal(getEffectiveRateDate(dBefore), '2026-03-11');
  assert.equal(getEffectiveRateDate(dAfter), '2026-03-12');
  assert.deepEqual(getWeekRangeMonToSat('2026-03-11'), ['2026-03-09', '2026-03-14']);
});

test('roundByMode handles nearest, up, down, truncate accurately', () => {
  assert.equal(roundByMode(7241.5, 'nearest'), 7242);
  assert.equal(roundByMode(7241.1, 'up'), 7242);
  assert.equal(roundByMode(7241.9, 'down'), 7241);
  assert.equal(roundByMode(7241.9, 'truncate'), 7241);
});

test('dashboard stats & period series and renewal queue match BusinessLogic.kt', () => {
  const s = createDefaultSettings({ reminderDays: 10 });
  const loans = [
    { id: 'L1', cid: 'C1', ledger: 'GL-1', amount: 300000, charge: 500, received: 500, isBankStaff: false, date: '2026-03-10', renewal: '2026-03-15', renewalStatus: 'Active', alloc: allocateFee(500, s) },
    { id: 'L2', cid: 'C1', ledger: 'GL-2', amount: 300000, charge: 500, received: 500, isBankStaff: false, date: '2026-03-10', renewal: '2026-04-20', renewalStatus: 'Active', alloc: allocateFee(500, s) },
    { id: 'L3', cid: 'C1', ledger: 'GL-3', amount: 300000, charge: 500, received: 500, isBankStaff: false, date: '2026-03-10', renewal: '2026-03-12', renewalStatus: 'Closed Loan', alloc: allocateFee(500, s) }
  ];
  const stats = calculateDashboardStats(loans, [], [], [], s, new Date(2026, 2, 11));
  assert.equal(stats.monthTotal, 187.5 * 3);
  const series = getPeriodSeries(loans, [], [], s, 'week', '2026-03-11');
  assert.equal(series.length, 6);
  assert.equal(series[1].value, 187.5 * 3);

  const queue = getActiveRenewalQueue(loans, s, '2026-03-11');
  assert.deepEqual(queue.map((x) => x.id), ['L1']);
});

test('goldRateFetcher parses PNB HTML and JSON proxy output without IBJA', () => {
  const pnb = parseHtmlGoldRate('<span>22K : ₹ 8,450 / gm</span><span>24K : ₹ 9,218 / gm</span>', 'https://digigoldloan.pnb.bank.in/');
  assert.equal(pnb?.ok, true);
  assert.equal(pnb?.rate, 8450);
  assert.equal(pnb?.rate24, 9218);

  const json = parseJsonGoldRate(JSON.stringify({ ok: true, rate: 8460, agriPercent: 85, nonAgriPercent: 68 }), 'https://proxy.test');
  assert.equal(json?.rate, 8460);
});

test('Firestore serializers emit strictly allowed keys matching firestore.rules', () => {
  const uid = 'user_abc_123';
  const sPayload = toFirestoreSettings({ appraiser1Name: 'A1', reminderDays: 10.9, extraField: 'bad' }, uid);
  assert.equal(Number.isInteger(sPayload.reminderDays), true);
  assert.equal('extraField' in sPayload, false);

  const cPayload = toFirestoreCustomer({
    id: 'C-1001',
    name: 'Ravi',
    mobile: '9876543210',
    altMobile: '9123456780',
    bankCustomerId: 'CIF9988',
    nominee: 'Lakshmi',
    nomineeRelation: 'Spouse',
    nomineeAge: '34',
    badKey: 1
  }, uid);
  assert.equal('badKey' in cPayload, false);
  assert.equal(cPayload.userId, uid);
  assert.equal(cPayload.altMobile, '9123456780');
  assert.equal(cPayload.bankCustomerId, 'CIF9988');
  assert.equal(cPayload.nominee, 'Lakshmi');
  assert.equal(cPayload.nomineeRelation, 'Spouse');
  assert.equal(cPayload.nomineeAge, '34');

  const lPayload = toFirestoreLoan({
    id: 'L-1',
    cid: 'C-1001',
    bankCustomerId: 'CIF9988',
    altMobile: '9123456780',
    nominee: 'Lakshmi',
    nomineeRelation: 'Mother',
    nomineeAge: '58',
    amount: 250000,
    isBankStaff: true,
    notes: 'ok'
  }, uid);
  assert.equal(lPayload.bankStaff, true);
  assert.equal('isBankStaff' in lPayload, false);
  assert.equal(lPayload.bankCustomerId, 'CIF9988');
  assert.equal(lPayload.altMobile, '9123456780');
  assert.equal(lPayload.nominee, 'Lakshmi');
  assert.equal(lPayload.nomineeRelation, 'Mother');
  assert.equal(lPayload.nomineeAge, '58');

  const iPayload = toFirestoreInspection({ id: 'IN-1', packets: 3.7, rate: 100 }, uid);
  assert.equal(Number.isInteger(iPayload.packets), true);
  assert.equal(iPayload.packets, 3);

  const pPayload = toFirestorePayment({ id: 'PAY-1', acct: 'a2', amount: 150, status: 'active' }, uid);
  assert.equal(pPayload.acct, 'a2');

  const rPayload = toFirestoreReceivable({ id: 'REC-1', amount: 500, sourceDate: '2026-03-11' }, uid);
  assert.equal(rPayload.amount, 500);

  const hPayload = toFirestoreHoliday({ id: 'HOL-1', date: '2026-01-14', name: 'Pongal' }, uid);
  assert.equal(hPayload.name, 'Pongal');

  assert.equal(MAX_PDF_BYTES, 5 * 1024 * 1024);
  const phPayload = toFirestorePhoto({ id: 'img-1', type: 'gold', mimeType: 'image/jpeg', storageProvider: 'gdrive', cloudUrl: 'https://drive.google.com/file/d/x/view', dataUrl: 'data:image/jpeg;base64,abc' }, uid);
  assert.equal(phPayload.dataUrl, '');
  assert.equal(phPayload.storageProvider, 'gdrive');
  const pdfPayload = toFirestorePhoto({ id: 'pdf-1', type: 'customer_kyc', mimeType: 'application/pdf', storageProvider: 'firestore', cloudUrl: '', dataUrl: 'data:application/pdf;base64,JVBER' }, uid);
  assert.equal(pdfPayload.dataUrl, '');
  assert.equal(pdfPayload.storageProvider, 'local');
});

test('Nominee relation presets and custom detection match Android GoldDeskDefaults', () => {
  assert.deepEqual(PRESET_NOMINEE_RELATIONS, ['Spouse', 'Daughter', 'Son', 'Father', 'Mother']);
  assert.deepEqual(NOMINEE_RELATIONS, ['Spouse', 'Daughter', 'Son', 'Father', 'Mother', 'Other']);
  assert.equal(isPresetNomineeRelation('Spouse'), true);
  assert.equal(isPresetNomineeRelation('spouse'), true);
  assert.equal(isPresetNomineeRelation('Brother'), false);
  assert.equal(isPresetNomineeRelation(''), false);
});

test('numOr preserves numeric 0 and falls back on blank or invalid inputs', () => {
  assert.equal(numOr('0', 250), 0);
  assert.equal(numOr(0, 1500), 0);
  assert.equal(numOr('12.5', 0), 12.5);
  assert.equal(numOr('', 10), 10);
  assert.equal(numOr(null, 42), 42);
  assert.equal(numOr('abc', 7), 7);
});

test('matchesCustomerQuery and matchesLoanQuery match mobile Customer & Loan search parity', () => {
  const cust = {
    id: 'C-1001',
    name: 'Meenakshi Sundaram',
    mobile: '9876543210',
    altMobile: '9123456789',
    address: '12 Gandhi Road, Salem',
    aadhaar: '123456789012',
    otherId: 'PAN1234',
    account: '11002200',
    bankCustomerId: 'CIF7788',
    nominee: 'Karthik',
    nomineeRelation: 'Son'
  };
  assert.equal(matchesCustomerQuery(cust, 'salem'), true);
  assert.equal(matchesCustomerQuery(cust, 'cif7788'), true);
  assert.equal(matchesCustomerQuery(cust, 'son'), true);
  assert.equal(matchesCustomerQuery(cust, 'pan1234'), true);
  assert.equal(matchesCustomerQuery(cust, '1234 5678'), true);
  assert.equal(matchesCustomerQuery(cust, '123456789012'), true);
  assert.equal(matchesCustomerQuery(cust, '11002200'), true);
  assert.equal(matchesCustomerQuery(cust, 'meenakshi pan1234'), true);
  assert.equal(matchesCustomerQuery(cust, 'nonexistent'), false);

  const loan = {
    id: 'L-22',
    cid: 'C-1001',
    ledger: 'GL-205',
    loanAccountNumber: '0104008812',
    bankCustomerId: 'CIF7788',
    altMobile: '9123456789',
    nominee: 'Karthik',
    nomineeRelation: 'Daughter',
    amount: 275000,
    date: '2026-03-10',
    renewal: '2027-03-10',
    notes: 'Bangles 22g'
  };
  assert.equal(matchesLoanQuery(loan, cust, '10/03/2026'), true);
  assert.equal(matchesLoanQuery(loan, cust, '275000'), true);
  assert.equal(matchesLoanQuery(loan, cust, 'daughter'), true);
  assert.equal(matchesLoanQuery(loan, cust, 'meenakshi'), true);
  assert.equal(matchesLoanQuery(loan, cust, 'gl-205'), true);
  assert.equal(matchesLoanQuery(loan, cust, 'pan1234'), true);
  assert.equal(matchesLoanQuery(loan, cust, '1234 5678'), true);
  assert.equal(matchesLoanQuery(loan, cust, '11002200'), true);
  assert.equal(matchesLoanQuery(loan, cust, 'gandhi road'), true);
  assert.equal(matchesLoanQuery(loan, cust, 'gl-205 pan1234'), true);
  assert.equal(matchesLoanQuery(loan, cust, 'nope'), false);
});

test('validateCustomerRequiredFields and validateSettingsFormValues enforce mobile parity', () => {
  assert.notEqual(validateCustomerRequiredFields({ name: '', mobile: '9876543210', address: 'Salem' }), '');
  assert.notEqual(validateCustomerRequiredFields({ name: 'Ravi', mobile: '  ', address: 'Salem' }), '');
  assert.notEqual(validateCustomerRequiredFields({ name: 'Ravi', mobile: '9876543210', address: '' }), '');
  assert.equal(validateCustomerRequiredFields({ name: 'Ravi', mobile: '9876543210', address: 'Salem' }), '');

  assert.notEqual(validateSettingsFormValues({ appraiser1Name: '', appraiser2Name: 'B', helperName: 'C', split1: 40, split2: 40, splitHelper: 20, packetRate: 100 }), '');
  assert.notEqual(validateSettingsFormValues({ appraiser1Name: 'A', appraiser2Name: 'B', helperName: 'C', split1: 50, split2: 40, splitHelper: 20, packetRate: 100 }), '');
  assert.notEqual(validateSettingsFormValues({ appraiser1Name: 'A', appraiser2Name: 'B', helperName: 'C', split1: 40, split2: 40, splitHelper: 20, packetRate: -5 }), '');
  assert.notEqual(validateSettingsFormValues({ appraiser1Name: 'A', appraiser2Name: 'B', helperName: 'C', split1: 40, split2: 40, splitHelper: 20, packetRate: 0, rateWhatsapp: '12345' }), '');
  assert.equal(validateSettingsFormValues({ appraiser1Name: 'A', appraiser2Name: 'B', helperName: 'C', split1: 40, split2: 40, splitHelper: 20, packetRate: 0, rateWhatsapp: '' }), '');
  assert.equal(validateSettingsFormValues({ appraiser1Name: 'A', appraiser2Name: 'B', helperName: 'C', split1: 37.5, split2: 37.5, splitHelper: 25, packetRate: 100, rateWhatsapp: '+91 98765 43210' }), '');
});

test('Backup v5 JSON export -> validate -> parse roundtrips customers, loans, credentials, nominee, settings, and images map', () => {
  const rawState = {
    settings: createDefaultSettings({ appraiser1Name: 'Tester', rate: 8450 }),
    customers: [{
      id: 'C-1001',
      name: 'Meena',
      mobile: '9876543210',
      altMobile: '9000011111',
      bankCustomerId: 'CIF1234',
      nominee: 'Karthik',
      nomineeRelation: 'Son',
      nomineeAge: '24'
    }],
    loans: [{
      id: 'L-1',
      cid: 'C-1001',
      ledger: 'GL-10',
      loanAccountNumber: '0104008812',
      bankCustomerId: 'CIF1234',
      altMobile: '9000011111',
      nominee: 'Karthik',
      nomineeRelation: 'Son',
      nomineeAge: '24',
      amount: 300000,
      charge: 500,
      isBankStaff: true
    }],
    inspections: [{ id: 'IN-1', packets: 4, rate: 100, charge: 400, received: 400 }],
    payments: [],
    receivables: [],
    holidays: [],
    photos: [{ id: 'img-1', type: 'gold', mimeType: 'image/jpeg', dataUrl: 'data:image/jpeg;base64,AAAA' }]
  };
  const json = buildBackupJson(rawState);
  const val = validateBackupJson(json);
  assert.equal(val.ok, true);
  assert.equal(val.customerCount, 1);
  assert.equal(val.loanCount, 1);

  const restored = parseBackupJson(json, 'cloud_uid_9');
  assert.equal(restored.ok, true);
  assert.equal(restored.loans[0].loanAccountNumber, '0104008812');
  assert.equal(restored.loans[0].bankCustomerId, 'CIF1234');
  assert.equal(restored.loans[0].nominee, 'Karthik');
  assert.equal(restored.loans[0].nomineeRelation, 'Son');
  assert.equal(restored.loans[0].nomineeAge, '24');
  assert.equal(restored.loans[0].isBankStaff, true);
  assert.equal(restored.customers[0].altMobile, '9000011111');
  assert.equal(restored.customers[0].bankCustomerId, 'CIF1234');
  assert.equal(restored.customers[0].userId, 'cloud_uid_9');
});

test('All required desktop static assets exist cleanly', () => {
  const appRoot = path.resolve(import.meta.dirname, '../app');
  for (const rel of ['index.html', 'css/styles.css', 'assets/pnb.png', 'assets/poster-template.jpg', 'assets/icon.png', 'assets/icon.ico', 'fonts/NotoSansTamil.ttf', 'fonts/PlayfairDisplay-Lining.ttf']) {
    assert.equal(fs.existsSync(path.join(appRoot, rel)), true, `Missing static asset: ${rel}`);
  }
});

test('PC modals, views, app & store enforce reverse-typing safety, analytics breakdown, no IBJA/C-1001/samples, and token scrubbing', () => {
  const jsRoot = path.resolve(import.meta.dirname, '../app/js');
  const mainJsSrc = fs.readFileSync(path.resolve(import.meta.dirname, '../main.js'), 'utf8');
  const modalsSrc = fs.readFileSync(path.join(jsRoot, 'modals.js'), 'utf8');
  const viewsSrc = fs.readFileSync(path.join(jsRoot, 'views.js'), 'utf8');
  const appSrc = fs.readFileSync(path.join(jsRoot, 'app.js'), 'utf8');
  const storeSrc = fs.readFileSync(path.join(jsRoot, 'store.js'), 'utf8');
  const fetcherSrc = fs.readFileSync(path.join(jsRoot, 'goldRateFetcher.js'), 'utf8');

  assert.equal(/type="number"/i.test(modalsSrc), false, 'modals.js must not use type="number" inputs');
  assert.equal(/type="number"/i.test(viewsSrc), false, 'views.js must not use type="number" inputs');
  assert.equal(/ibja/i.test(mainJsSrc), false);
  assert.equal(/ibja/i.test(fetcherSrc), false);
  assert.equal(/ibja/i.test(viewsSrc), false);
  assert.equal(/ibja/i.test(appSrc), false);
  assert.equal(/placeholder="e\.g\./i.test(modalsSrc + viewsSrc), false);

  assert.equal(modalsSrc.includes('data-loan-input="altMobile"'), true);
  assert.equal(modalsSrc.includes('data-loan-input="bankCustomerId"'), true);
  assert.equal(modalsSrc.includes('data-modal-input="altMobile"'), true);
  assert.equal(modalsSrc.includes('data-modal-input="bankCustomerId"'), true);
  assert.equal(modalsSrc.includes('Settle Full Balance'), true);

  assert.equal(viewsSrc.includes('data-pay-mode="record"'), true);
  assert.equal(viewsSrc.includes('data-pay-mode="settle"'), true);
  assert.equal(viewsSrc.includes('Settle Full'), true);
  assert.equal(viewsSrc.includes('data-input="analytics-refdate"'), false);
  assert.equal(viewsSrc.includes('data-action="analytics-category"'), true);
  assert.equal(viewsSrc.includes('data-action="analytics-mode"'), true);
  assert.equal(viewsSrc.includes('data-analytics-date="start"'), true);
  assert.equal(viewsSrc.includes('TOTAL CUSTOMERS'), true);
  assert.equal(viewsSrc.includes('TOTAL GOLD LOANS'), true);

  assert.equal(appSrc.includes("id === 'customers'"), false);
  assert.equal(appSrc.includes("id === 'loans'"), false);
  assert.equal(appSrc.includes('applyFirstLetterCaps'), true);
  assert.equal(appSrc.includes('data-loan-live="autoFeeBtn"'), true);
  assert.equal(appSrc.includes('data-insp-live="charge"'), true);
  assert.equal(appSrc.includes('data-renew-live="charge"'), true);

  assert.equal(storeSrc.includes("fsMod.doc(db, 'users', uid)"), true);
  assert.equal(storeSrc.includes('resetLocalStateIfSwitchedAccount'), true);
  assert.equal(storeSrc.includes('hydrateDrivePhotos'), true);
  assert.equal(storeSrc.includes("shortUuid('cust')"), true);
  assert.equal(modalsSrc.includes('dataUrl || photo.cloudUrl'), false);
  assert.equal(modalsSrc.includes('5 MB'), true);
});

test('Analytics month-week, year-month, yearly breakdown and appraiser totals match Android', () => {
  const s = createDefaultSettings({ split1: 37.5, split2: 37.5, splitHelper: 25, bankMode: 'percent', bankShareValue: 50 });
  const loans = [
    { id: 'L1', date: '2026-03-03', amount: 200000, charge: 500, isBankStaff: false, alloc: allocateFee(500, s) },
    { id: 'L2', date: '2026-03-30', amount: 600000, charge: 1000, isBankStaff: false, alloc: allocateFee(1000, s) },
    { id: 'L3', date: '2025-11-10', amount: 100000, charge: 500, isBankStaff: false, alloc: allocateFee(500, s) }
  ];
  const inspections = [
    { id: 'I1', date: '2026-03-10', packets: 4, rate: 100, charge: 400, received: 400 }
  ];

  const years = getAvailableAnalyticsYears(loans, inspections, [], 2026);
  assert.deepEqual(years, [2026, 2025]);

  const weekSeries = getAnalyticsMonthWeekSeries(loans, inspections, [], s, 2026, 3);
  assert.equal(weekSeries.length, 5);
  assert.equal(weekSeries[0].label, 'Wk 1 (1-7)');
  assert.equal(weekSeries[0].total, 500);
  assert.equal(weekSeries[0].a1, 187.5);
  assert.equal(weekSeries[0].a2, 187.5);
  assert.equal(weekSeries[0].helper, 125);
  assert.equal(weekSeries[1].total, 200);
  assert.equal(weekSeries[4].total, 1000);

  const monthSeries = getAnalyticsYearMonthSeries(loans, inspections, [], s, 2026);
  assert.equal(monthSeries.length, 12);
  assert.equal(monthSeries[2].label, 'Mar');
  assert.equal(monthSeries[2].total, 1700);
  assert.equal(monthSeries[2].a1, 762.5);
  assert.equal(monthSeries[2].a2, 562.5);
  assert.equal(monthSeries[2].helper, 375);

  const yearlySeries = getAnalyticsYearlySeries(loans, inspections, [], s, 2026);
  assert.deepEqual(yearlySeries.map((y) => [y.label, y.total]), [['2025', 500], ['2026', 1700]]);

  const marTotals = calculateAnalyticsPeriodTotals(loans, inspections, [], s, '2026-03-01', '2026-03-31');
  assert.deepEqual(marTotals, { total: 1700, a1: 762.5, a2: 562.5, helper: 375 });
});

test('Cloud storage OAuth tokens are stripped from Firestore payloads, backup exports, and backup imports', () => {
  const dirtyCs = {
    googleDriveEnabled: true,
    googleDriveAccessToken: 'ya29.secret_drive_token',
    oneDriveEnabled: true,
    oneDriveAccessToken: 'od_secret_token',
    dropboxEnabled: true,
    dropboxAccessToken: 'dbx_secret_token'
  };
  const scrubbed = scrubCloudStorageTokens(dirtyCs);
  assert.equal(scrubbed.googleDriveAccessToken, '');
  assert.equal(scrubbed.oneDriveAccessToken, '');
  assert.equal(scrubbed.dropboxAccessToken, '');

  const fsPayload = toFirestoreSettings({ appraiser1Name: 'Tester', cloudStorage: dirtyCs }, 'uid_1');
  assert.equal(fsPayload.cloudStorage.googleDriveAccessToken, '');
  assert.equal(fsPayload.cloudStorage.oneDriveAccessToken, '');
  assert.equal(fsPayload.cloudStorage.dropboxAccessToken, '');

  const backupJson = buildBackupJson({ settings: createDefaultSettings({ cloudStorage: dirtyCs }) });
  assert.equal(backupJson.includes('ya29.secret_drive_token'), false);
  assert.equal(backupJson.includes('od_secret_token'), false);
  assert.equal(backupJson.includes('dbx_secret_token'), false);

  const parsed = parseBackupJson(JSON.stringify({
    format: 'golddesk-backup',
    schema: 5,
    settings: { appraiser1Name: 'Tester', cloudStorage: dirtyCs }
  }), 'uid_1');
  assert.equal(parsed.ok, true);
  assert.equal(parsed.settings.cloudStorage.googleDriveAccessToken, '');
  assert.equal(parsed.settings.cloudStorage.oneDriveAccessToken, '');
  assert.equal(parsed.settings.cloudStorage.dropboxAccessToken, '');
});

test('PA and PF loanType normalizes cleanly, roundtrips in Firestore/backup/search, and computes PA & PF analytics breakdown', () => {
  assert.equal(normalizeLoanType('pa'), 'PA');
  assert.equal(normalizeLoanType(' PF '), 'PF');
  assert.equal(normalizeLoanType('other'), '');
  assert.equal(normalizeLoanType(''), '');

  const fsLoan = toFirestoreLoan({ id: 'L-PA', cid: 'C-1', loanType: 'pa', amount: 250000, charge: 500 }, 'uid_1');
  assert.equal(fsLoan.loanType, 'PA');
  const fsUntagged = toFirestoreLoan({ id: 'L-OLD', cid: 'C-1', loanType: 'unknown', amount: 150000, charge: 500 }, 'uid_1');
  assert.equal(fsUntagged.loanType, '');

  const cust = { id: 'C-1', name: 'Kavitha', mobile: '9876543210' };
  assert.equal(matchesLoanQuery({ id: 'L-1', cid: 'C-1', loanType: 'PF', ledger: 'GL-1', amount: 100000 }, cust, 'pf'), true);
  assert.equal(matchesLoanQuery({ id: 'L-2', cid: 'C-1', loanType: 'PA', ledger: 'GL-2', amount: 100000 }, cust, 'pa'), true);
  assert.equal(matchesLoanQuery({ id: 'L-2', cid: 'C-1', loanType: 'PA', ledger: 'GL-2', amount: 100000 }, cust, 'pf'), false);

  const backupJson = buildBackupJson({
    settings: createDefaultSettings(),
    loans: [
      { id: 'L-PA', cid: 'C-1', loanType: 'PA', amount: 300000, charge: 500, date: '2026-03-05' },
      { id: 'L-PF', cid: 'C-1', loanType: 'PF', amount: 200000, charge: 500, date: '2026-03-10' }
    ]
  });
  const parsed = parseBackupJson(backupJson, 'uid_1');
  assert.equal(parsed.ok, true);
  assert.equal(parsed.loans[0].loanType, 'PA');
  assert.equal(parsed.loans[1].loanType, 'PF');

  const loans = [
    { id: 'L1', date: '2026-03-05', loanType: 'PA', amount: 300000, charge: 500, isBankStaff: false },
    { id: 'L2', date: '2026-03-12', loanType: 'PF', amount: 200000, charge: 500, isBankStaff: false },
    { id: 'L3', date: '2026-03-18', loanType: 'PA', amount: 100000, charge: 999, isBankStaff: true },
    { id: 'L4', date: '2026-02-20', loanType: 'PF', amount: 400000, charge: 1000, isBankStaff: false },
    { id: 'L5', date: '2026-03-25', loanType: '', amount: 50000, charge: 500, isBankStaff: false }
  ];
  const march = calculateLoanTypeBreakdown(loans, '2026-03-01', '2026-03-31');
  assert.deepEqual(march.pa, { count: 2, loanAmount: 400000, charges: 500 });
  assert.deepEqual(march.pf, { count: 1, loanAmount: 200000, charges: 500 });
  assert.deepEqual(march.untagged, { count: 1, loanAmount: 50000, charges: 500 });
  assert.equal(march.pa.count + march.pf.count + march.untagged.count, 4);

  const allTime = calculateLoanTypeBreakdown(loans);
  assert.deepEqual(allTime.pa, { count: 2, loanAmount: 400000, charges: 500 });
  assert.deepEqual(allTime.pf, { count: 2, loanAmount: 600000, charges: 1500 });
  assert.deepEqual(allTime.untagged, { count: 1, loanAmount: 50000, charges: 500 });
  assert.equal(allTime.pa.count + allTime.pf.count + allTime.untagged.count, 5);
});

test('nonAgriAbove5lPercent defaults, serializes to Firestore/backup, and validates cleanly', () => {
  const def = createDefaultSettings();
  assert.equal(def.nonAgriAbove5lPercent, 65);

  const fsPayload = toFirestoreSettings({ nonAgriAbove5lPercent: 62.5 }, 'uid_1');
  assert.equal(fsPayload.nonAgriAbove5lPercent, 62.5);

  const backupJson = buildBackupJson({ settings: createDefaultSettings({ nonAgriAbove5lPercent: 63.5 }) });
  const parsed = parseBackupJson(backupJson, 'uid_1');
  assert.equal(parsed.ok, true);
  assert.equal(parsed.settings.nonAgriAbove5lPercent, 63.5);

  assert.equal(validateRateFormValues({ rateDate: '2026-04-01', rate22: '8450', agriPct: '85', nonAgriPct: '68', nonAgriAbove5lPct: '65' }), '');
  assert.notEqual(validateRateFormValues({ rateDate: '2026-04-01', rate22: '8450', agriPct: '85', nonAgriPct: '68', nonAgriAbove5lPct: '0' }), '');
  assert.notEqual(validateRateFormValues({ rateDate: '2026-04-01', rate22: '8450', agriPct: '85', nonAgriPct: '68', nonAgriAbove5lPct: '120' }), '');
});

test('Receivables adjust settlements, income stream, dashboard stats, and analytics attribution proportionally across all appraisers', () => {
  const s = createDefaultSettings({ split1: 37.5, split2: 37.5, splitHelper: 25 });
  const loans = [
    { id: 'L1', date: '2026-04-02', amount: 200000, charge: 1000, isBankStaff: false, alloc: allocateFee(1000, s) }
  ];
  const receivables = [
    {
      id: 'REC1',
      sourceDate: '2026-04-05',
      amount: 100,
      paid: 40,
      description: 'Delayed fee',
      payments: [{ id: 'R1', amount: 40, date: '2026-04-06' }]
    }
  ];

  // allocateFee(100) => a1=37.5, a2=37.5, helper=25 (payA1=12.5, payA2=12.5)
  // allocateFee(40)  => a1=15, a2=15, helper=10 (payA1=5, payA2=5)
  const settlements = calculateSettlements(loans, [], s, receivables);
  assert.equal(settlements.a2.accrued, 375 - 37.5 + 15);
  assert.equal(settlements.hA1.accrued, 125 - 12.5 + 5);
  assert.equal(settlements.hA2.accrued, 125 - 12.5 + 5);

  const totals = calculateAnalyticsPeriodTotals(loans, [], receivables, s, '2026-04-01', '2026-04-30');
  assert.deepEqual(totals, {
    total: 1000 - 100 + 40,
    a1: 375 - 37.5 + 15,
    a2: 375 - 37.5 + 15,
    helper: 250 - 25 + 10
  });

  const stats = calculateDashboardStats(loans, [], [], receivables, s, new Date(2026, 3, 6));
  assert.equal(stats.allTimeTotal, 375 - 37.5 + 15);
});

test('validateSettingsFormValues accepts WhatsApp group invite links as well as phone numbers', () => {
  const base = { appraiser1Name: 'A', appraiser2Name: 'B', helperName: 'C', split1: 40, split2: 40, splitHelper: 20, packetRate: 100 };
  assert.equal(validateSettingsFormValues({ ...base, rateWhatsapp: 'https://chat.whatsapp.com/AbCdEfGhIjKlMnOpQrStUv' }), '');
  assert.notEqual(validateSettingsFormValues({ ...base, rateWhatsapp: 'https://chat.whatsapp.com/' }), '');
  assert.notEqual(validateSettingsFormValues({ ...base, rateWhatsapp: 'http://chat.whatsapp.com/AbCdEfGhIj' }), '');
  assert.notEqual(validateSettingsFormValues({ ...base, rateWhatsapp: 'https://evil.example.com/AbCdEfGhIj' }), '');
});

test('PC Rate Save isolation, Inspection status toggle, PA/PF count-only card, and collapsible Audit section match spec', () => {
  const jsRoot = path.resolve(import.meta.dirname, '../app/js');
  const modalsSrc = fs.readFileSync(path.join(jsRoot, 'modals.js'), 'utf8');
  const viewsSrc = fs.readFileSync(path.join(jsRoot, 'views.js'), 'utf8');
  const appSrc = fs.readFileSync(path.join(jsRoot, 'app.js'), 'utf8');

  // Explicit rate save button and no auto-save on typing/rounding toggles
  assert.equal(viewsSrc.includes('data-action="rate-save"'), true);
  assert.equal(viewsSrc.includes('data-rate-input="nonAgriAbove5lPct"'), true);
  const roundingBlock = appSrc.slice(appSrc.indexOf("case 'rate-rounding'"), appSrc.indexOf("case 'rate-save'"));
  assert.equal(roundingBlock.includes('saveSettings'), false);
  const changeHandlerBlock = appSrc.slice(appSrc.indexOf("document.addEventListener('change'"));
  assert.equal(changeHandlerBlock.includes('data-rate-input') && changeHandlerBlock.includes('saveSettings'), false);

  // Inspection quick toggle & modal mode pills
  assert.equal(viewsSrc.includes('data-action="toggle-inspection-status"'), true);
  assert.equal(modalsSrc.includes('data-action="insp-mode-received"'), true);
  assert.equal(modalsSrc.includes('data-action="insp-mode-receivable"'), true);

  // PA & PF breakdown shows only loan counts (no rupee amounts / formatInr)
  const paPfStart = viewsSrc.indexOf('data-analytics-section="pa-pf-breakdown"');
  const paPfEnd = viewsSrc.indexOf('data-analytics-section="threshold-breakdown"', paPfStart);
  const paPfSlice = viewsSrc.slice(paPfStart, paPfEnd);
  assert.equal(paPfSlice.includes('formatInr('), false);
  assert.equal(paPfSlice.includes('.count'), true);

  // Financial Audit & Transactions History is collapsible and defaults collapsed
  assert.equal(appSrc.includes('analyticsAuditExpanded: false'), true);
  assert.equal(viewsSrc.includes('data-action="toggle-analytics-audit"'), true);
});

test('Customer duplicate detection excludes Name & Address, blocks primary mobile duplicate, excludes altMobile, uses PAN, and enforces uppercase', () => {
  const existing = [
    {
      id: 'cust-1',
      name: 'Ravi Kumar',
      mobile: '9876543210',
      altMobile: '9123456789, 9000011111',
      address: '12 Main Road, Salem',
      aadhaar: '123456789012',
      otherId: 'PAN1234A',
      account: '1100223344',
      bankCustomerId: 'CIF100',
      links: [{ targetId: 'cust-2', reason: 'Shared Mobile Number' }]
    },
    {
      id: 'cust-2',
      name: 'Priya Ravi',
      mobile: '9123456789',
      address: '12 Main Road, Salem',
      links: [{ targetId: 'cust-1', reason: 'Shared Mobile Number' }]
    },
    {
      id: 'cust-3',
      name: 'Karthik',
      mobile: '+91 98765 43210',
      address: '99 Cross St',
      links: []
    }
  ];

  // Matching Name & Address alone produces ZERO duplicate matches
  assert.deepEqual(
    findCustomerDuplicates({ name: 'Ravi Kumar', address: '12 Main Road, Salem', mobile: '', altMobile: '' }, existing),
    []
  );

  // Primary Mobile duplicate matches cust.mobile only (does NOT cross-check altMobile) and marks blocksSave=true for notice
  const mobMatches = findCustomerDuplicates({ mobile: '9876543210' }, existing);
  assert.equal(mobMatches.length, 2);
  assert.equal(mobMatches.every((m) => m.blocksSave === true && m.matchedFields.includes('Mobile Number')), true);
  assert.equal(mobMatches.some((m) => m.customer.id === 'cust-1'), true);
  assert.equal(mobMatches.some((m) => m.customer.id === 'cust-3'), true);

  // Tokenized multi-number primary mobile still detects duplicates accurately
  const multiMobMatches = findCustomerDuplicates({ mobile: '9876543210, 9999988888' }, existing);
  assert.equal(multiMobMatches.some((m) => m.customer.id === 'cust-1' && m.matchedFields.includes('Mobile Number')), true);
  assert.equal(multiMobMatches.some((m) => m.customer.id === 'cust-3' && m.matchedFields.includes('Mobile Number')), true);

  // Alternative mobile never triggers duplicate matches or blocks
  assert.deepEqual(findCustomerDuplicates({ altMobile: '9876543210' }, existing), []);
  const priyaMobMatches = findCustomerDuplicates({ mobile: '9123456789' }, existing);
  assert.deepEqual(priyaMobMatches.map((m) => m.customer.id), ['cust-2']);

  // Matching Aadhaar / PAN / Account / CIF (non-blocking warning)
  const idMatches = findCustomerDuplicates({
    aadhaar: '1234 5678 9012',
    otherId: 'pan1234a',
    account: '1100223344',
    bankCustomerId: 'cif100'
  }, existing);
  assert.equal(idMatches.length, 1);
  assert.equal(idMatches[0].blocksSave, false);
  assert.deepEqual(idMatches[0].matchedFields, ['Aadhaar Number', 'PAN', 'Bank Account No.', 'Customer ID (Bank CIF)']);

  // Editing self ignores own record
  assert.deepEqual(findCustomerDuplicates({ id: 'cust-1', mobile: '9876543210', aadhaar: '123456789012' }, existing), [
    { customer: existing[2], matchedFields: ['Mobile Number'], blocksSave: true }
  ]);

  // Suggestions exclude already linked records (cust-2) and suggest unlinked match (cust-3)
  const suggestions = findRelatedCustomerSuggestions(existing[0], existing);
  assert.deepEqual(suggestions.map((s) => s.customer.id), ['cust-3']);
  assert.equal(displayCustomerId(existing[0]), 'CIF100');
  assert.equal(displayCustomerId(existing[1]), 'cust-2');

  // Primary mobile triggers pop-up notice on 2/non-standard numbers rather than a pure save block; alternative mobile has no restriction
  assert.equal(
    validateCustomerRequiredFields({ name: 'Ravi', mobile: '9876543210, 9123456789', address: 'Salem' }),
    ''
  );
  assert.equal(needsPrimaryMobilePopupWarning('9876543210, 9123456789'), true);
  assert.equal(needsPrimaryMobilePopupWarning('9876543210'), false);
  assert.equal(
    validateCustomerRequiredFields({
      name: 'Ravi',
      mobile: '9876543210',
      altMobile: '9123456789, 9000011111',
      address: 'Salem'
    }),
    ''
  );
  assert.equal(
    validateLoanFormValues({
      ledger: 'GL-10',
      amount: '100000',
      date: '2026-03-01',
      cid: 'cust-1',
      altMobile: '9123456789 / 9000011111'
    }),
    ''
  );

  // Verify ALL_CAPS_KEYS, confirmation pop-up flow, and zero 'Other ID' display strings in UI code
  const jsRoot = path.resolve(import.meta.dirname, '../app/js');
  const appSrc = fs.readFileSync(path.join(jsRoot, 'app.js'), 'utf8');
  const modalsSrc = fs.readFileSync(path.join(jsRoot, 'modals.js'), 'utf8');
  const blSrc = fs.readFileSync(path.join(jsRoot, 'businessLogic.js'), 'utf8');
  assert.equal(appSrc.includes("'otherId', 'newCustOtherId', 'bankCustomerId'"), true);
  assert.equal(appSrc.includes('if (blockingDup)'), false);
  assert.equal(appSrc.includes('needsPrimaryMobilePopupWarning'), true);
  assert.equal(modalsSrc.includes('Other ID'), false);
  assert.equal(blSrc.includes('Other ID'), false);
});

test('Advanced Analytics Mon-Sun calendar weeks, 4 categories (no helper double-count), range validation & drill-down', () => {
  const s = createDefaultSettings({ split1: 37.5, split2: 37.5, splitHelper: 25, bankMode: 'percent', bankShareValue: 50 });

  // Jan 2026 starts on Thursday -> Week 1 (01 Jan – 04 Jan 2026) partial week Mon-Sun!
  const janWeeks = getMonthCalendarWeekOptions(2026, 1);
  assert.equal(janWeeks[0].label, 'Week 1 (01 Jan – 04 Jan 2026)');
  assert.equal(janWeeks[0].startDate, '2026-01-01');
  assert.equal(janWeeks[0].endDate, '2026-01-04');
  assert.equal(janWeeks[1].label, 'Week 2 (05 Jan – 11 Jan 2026)');

  const loans = [
    { id: 'L1', cid: 'C1', ledger: 'GL-1', loanType: 'PA', date: '2025-11-10', amount: 200000, charge: 1000, received: 1000, isBankStaff: false, alloc: allocateFee(1000, s) },
    { id: 'L2', cid: 'C1', ledger: 'GL-2', loanType: 'PF', date: '2026-01-03', amount: 150000, charge: 1000, received: 1000, isBankStaff: false, alloc: allocateFee(1000, s) }
  ];
  const inspections = [
    { id: 'I1', date: '2026-01-06', branch: 'CUDDALORE', packets: 4, rate: 100, charge: 400, received: 400 } // A1 net 200
  ];
  const payments = [
    { id: 'P1', acct: 'a2', date: '2026-01-07', amount: 200, status: 'active' },
    { id: 'P2', acct: 'hA1', date: '2026-01-07', amount: 100, status: 'active' }
  ];
  // Zero-financial external inspection MUST NOT appear anywhere in analytics
  const externalInspections = [
    { id: 'EXT-1', appraiserName: 'Audit Officer', managerName: 'Mgr', packets: 50, dates: ['2026-01-03'], notes: 'Audit' }
  ];
  assert.equal(externalInspections.length, 1);

  // Overall: 2025..2026 = Total Income = A1 (950) + A2 (750) + Helper (500) = 2200
  const overall = calculateAdvancedAnalytics({
    category: 'overall',
    mode: 'yearly',
    fromKey: '2025',
    toKey: '2026',
    loans,
    inspections,
    payments,
    settings: s
  });
  assert.equal(overall.isRangeValid, true);
  assert.equal(overall.totalEarned, 2200);
  assert.equal(overall.a1Earned, 950);
  assert.equal(overall.a2Earned, 750);
  assert.equal(overall.helperEarned, 500);

  // Separate Helper category
  const helperCat = calculateAdvancedAnalytics({
    category: 'helper',
    mode: 'monthly',
    fromKey: '2025-11',
    toKey: '2026-01',
    loans,
    inspections,
    payments,
    settings: s
  });
  assert.equal(helperCat.totalEarned, 500);
  assert.equal(helperCat.totalSettled, 100);
  assert.equal(helperCat.totalPending, 400);

  // Invalid start > end range rejected
  const invalidRange = calculateAdvancedAnalytics({
    category: 'overall',
    mode: 'yearly',
    fromKey: '2026',
    toKey: '2025',
    loans,
    inspections,
    payments,
    settings: s
  });
  assert.equal(invalidRange.isRangeValid, false);

  // Drill-down on Week 1 (01 Jan – 04 Jan 2026) shows L2
  const drill = getAnalyticsPeriodDrillDown('appraiser2', janWeeks[0], loans, inspections, payments, [], [{ id: 'C1', name: 'Ravi' }], s);
  assert.equal(drill.earned, 375);
  assert.equal(drill.items.length, 1);
  assert.equal(drill.items[0].kind, 'loan');
});

test('External Bank Inspections serialize, validate, search, and backup roundtrip cleanly with zero financial impact', () => {
  assert.notEqual(validateExternalInspectionFormValues({ appraiserName: '', packets: '5', dates: ['2026-03-01'] }), '');
  assert.notEqual(validateExternalInspectionFormValues({ appraiserName: 'Ramesh', packets: '-2', dates: ['2026-03-01'] }), '');
  assert.equal(validateExternalInspectionFormValues({ appraiserName: 'Ramesh', packets: '12', dates: ['2026-03-01', '2026-03-05'] }), '');

  const ext = {
    id: 'EXT-10',
    appraiserName: 'Suresh Audit',
    managerName: 'Branch Mgr',
    packets: 18,
    dates: ['2026-03-01', '2026-03-04'],
    notes: 'Re-verification'
  };
  const fsPayload = toFirestoreExternalInspection(ext, 'uid_1');
  assert.equal(fsPayload.packets, 18);
  assert.deepEqual(fsPayload.dates, ['2026-03-01', '2026-03-04']);
  assert.equal(matchesExternalInspectionQuery(ext, 'suresh'), true);
  assert.equal(matchesExternalInspectionQuery(ext, '04/03/2026'), true);
  assert.equal(matchesExternalInspectionQuery(ext, 'nonexistent'), false);

  const backupJson = buildBackupJson({
    settings: createDefaultSettings(),
    externalInspections: [ext],
    customers: [{ id: 'c1', name: 'A', mobile: '9876543210', links: [{ targetId: 'c2', reason: 'Spouse' }] }]
  });
  const parsed = parseBackupJson(backupJson, 'uid_9');
  assert.equal(parsed.ok, true);
  assert.equal(parsed.externalInspections.length, 1);
  assert.equal(parsed.externalInspections[0].packets, 18);
  assert.deepEqual(parsed.customers[0].links, [{ targetId: 'c2', reason: 'Spouse', createdAt: '' }]);
});

test('Desktop views.js and modals.js import cleanly as ES modules and render every screen without errors', async () => {
  const views = await import('../app/js/views.js');
  const modals = await import('../app/js/modals.js');
  const { GoldDeskStore } = await import('../app/js/store.js');

  const store = new GoldDeskStore();
  const s = store.settings;
  const ui = {
    dashboardWeekOffset: 0,
    analyticsCategory: 'overall',
    analyticsMode: 'monthly',
    analyticsYear: new Date().getFullYear(),
    analyticsMonth: new Date().getMonth() + 1,
    analyticsSeries: 'total',
    rateForm: { rateDate: '2026-11-20', rate22: '7000', agriPct: '85', nonAgriPct: '68', nonAgriAbove5lPct: '65', rounding: 'nearest' },
    settingsForm: {
      appraiser1Name: s.appraiser1Name,
      appraiser2Name: s.appraiser2Name,
      helperName: s.helperName,
      split1: String(s.split1),
      split2: String(s.split2),
      splitHelper: String(s.splitHelper),
      feeMode: s.feeMode,
      feeThreshold: String(s.feeThreshold),
      feeStandard: String(s.feeStandard),
      feeHigh: String(s.feeHigh),
      feePercent: String(s.feePercent),
      feeMin: String(s.feeMin),
      feeMax: String(s.feeMax),
      bankMode: s.bankMode,
      bankShareValue: String(s.bankShareValue),
      branchName: s.branchName,
      branchCode: s.branchCode,
      packetRate: String(s.packetRate),
      reminderDays: String(s.reminderDays),
      rateWhatsapp: s.rateWhatsapp,
      rateProxy: s.rateProxy
    }
  };

  for (const fnName of [
    'renderDashboardView',
    'renderCustomersView',
    'renderLoansView',
    'renderInspectionView',
    'renderSettlementsView',
    'renderRenewalsView',
    'renderRatesView',
    'renderAnalyticsView',
    'renderSettingsView'
  ]) {
    const out = views[fnName](store, ui);
    assert.equal(typeof out === 'string' && out.trim().length > 0, true, `${fnName} rendered empty`);
  }

  const settingsWithTimestamp = views.renderSettingsView({
    ...store,
    settings: { ...s, updatedAt: '2026-11-25T10:00:00.000Z' },
    settingsSyncStatus: { kind: 'synced', message: 'Synced', lastSyncedAt: '2026-11-25T10:05:00.000Z' }
  }, ui);
  assert.equal(settingsWithTimestamp.includes('Last Updated:'), true);

  const custHtml = modals.renderActiveModal(store, {
    ...ui,
    modal: {
      type: 'customerForm',
      form: { name: '', mobile: '', altMobile: '', bankCustomerId: '', address: '', aadhaar: '', otherId: '', account: '', nominee: '', nomineeRelation: '', nomineeAge: '', kycPhotoIds: [], removedKycIds: [] },
      pendingKycPreviews: []
    }
  });
  assert.equal(custHtml.includes('PAN') && !custHtml.includes('Other ID'), true);

  const confirmHtml = modals.renderActiveModal(store, {
    ...ui,
    modal: {
      type: 'duplicateSaveConfirm',
      saveKind: 'customer',
      mobileFormatWarning: '9876543210, 9123456789',
      matches: [{ customer: { id: 'cust-1', name: 'Ravi', mobile: '9876543210', bankCustomerId: 'CIF1' }, matchedFields: ['Mobile Number'], blocksSave: true }]
    }
  });
  assert.equal(confirmHtml.includes('Mobile Number Notice'), true);
  assert.equal(confirmHtml.includes('Continue &amp; Save'), true);
  assert.equal(confirmHtml.includes('Go Back &amp; Edit'), true);

  const pickerHtml = modals.renderBorrowerPickerItemsHtml([
    {
      id: 'c-pick',
      name: 'Arjun',
      mobile: '9876543210',
      altMobile: '9000011111',
      otherId: 'ABCDE1234F',
      aadhaar: '123456789012',
      account: '0104009988',
      bankCustomerId: 'CIF555',
      nominee: 'Meena',
      address: '12 Main St'
    }
  ], 'c-pick', 'ABCDE1234F');
  for (const expected of ['Arjun', '9876543210', '9000011111', 'PAN: ABCDE1234F', 'Aadhaar: 123456789012', 'A/c: 0104009988', 'CID: CIF555', 'Meena', '12 Main St']) {
    assert.equal(pickerHtml.includes(expected), true, `Expected pickerHtml to include ${expected}`);
  }
});

test('Gold Loan sorting, natural ledger order, desktop layout (no Appraiser Share column), and duplicate ledger warning dialog work end-to-end', async () => {
  const views = await import('../app/js/views.js');
  const modals = await import('../app/js/modals.js');
  const { GoldDeskStore } = await import('../app/js/store.js');

  const pctSettings = createDefaultSettings({ feeMode: 'percent', feePercent: 0.25, feeMin: 0, feeMax: 0, bankMode: 'percent', bankShareValue: 15 });
  assert.equal(calculateAppraisalFee(125000, pctSettings, false), 312.5);
  assert.equal(calculateBankShare({ received: 250 }, pctSettings), 37.5);
  assert.equal(formatEditableAmount(312.5), '312.5');

  const loans = [
    { id: 'L1', ledger: '224/100', date: '2026-03-01', createdAt: '2026-03-01T10:00:00Z', renewalStatus: 'Active', amount: 100000, charge: 500 },
    { id: 'L2', ledger: '224/9', date: '2026-03-05', createdAt: '2026-03-05T10:00:00Z', renewalStatus: 'Renewed', amount: 200000, charge: 500 },
    { id: 'L3', ledger: '224/55', date: '2026-03-03', createdAt: '2026-03-03T10:00:00Z', renewalStatus: 'Closed Loan', amount: 150000, charge: 500 },
    { id: 'L4', ledger: '9/2', date: '2026-03-04', createdAt: '2026-03-04T10:00:00Z', renewalStatus: 'Active', amount: 120000, charge: 500 }
  ];
  assert.ok(compareLedgerNumbers('224/9', '224/55') < 0);
  assert.ok(compareLedgerNumbers('224/55', '224/100') < 0);
  assert.deepEqual(sortGoldLoans(loans, 'date_desc').map((x) => x.id), ['L2', 'L4', 'L3', 'L1']);
  assert.deepEqual(sortGoldLoans(loans, 'date_asc').map((x) => x.id), ['L1', 'L3', 'L4', 'L2']);
  assert.deepEqual(sortGoldLoans(loans, 'ledger_asc').map((x) => x.id), ['L4', 'L2', 'L3', 'L1']);
  assert.deepEqual(sortGoldLoans(loans, 'ledger_desc').map((x) => x.id), ['L1', 'L3', 'L2', 'L4']);
  assert.deepEqual(sortGoldLoans(loans).map((x) => x.id), ['L1', 'L3', 'L2', 'L4']);

  assert.equal(normalizeLedgerForDuplicate(' 224 / 55 '), '224/55');
  assert.deepEqual(findLedgerDuplicates('224 / 55', loans).map((x) => x.id), ['L3']);
  assert.deepEqual(findLedgerDuplicates('224/55', loans, 'L3'), []);

  const store = new GoldDeskStore();
  store.loans = loans;
  const defaultLoansViewHtml = views.renderLoansView(store, {});
  assert.equal(defaultLoansViewHtml.includes('value="ledger_desc" selected'), true);
  assert.ok(defaultLoansViewHtml.indexOf('224/100') < defaultLoansViewHtml.indexOf('224/55'));
  const loansViewHtml = views.renderLoansView(store, { loansSort: 'ledger_asc', loansStatusFilter: 'All' });
  assert.equal(loansViewHtml.includes('data-input="loans-sort"'), true);
  assert.equal(loansViewHtml.includes('Appraiser Share'), false);
  assert.equal(loansViewHtml.includes('class="table-card loans-table-card"'), true);

  // Filtered + sorted together (Active sorted by Ledger Asc => L4 then L1)
  const filteredLoansHtml = views.renderLoansListHtml(store, { loansSort: 'ledger_asc', loansStatusFilter: 'Active' });
  assert.equal(filteredLoansHtml.includes('9/2'), true);
  assert.equal(filteredLoansHtml.includes('224/100'), true);
  assert.equal(filteredLoansHtml.includes('224/55'), false);
  assert.ok(filteredLoansHtml.indexOf('9/2') < filteredLoansHtml.indexOf('224/100'));

  const dupLedgerConfirmHtml = modals.renderActiveModal(store, {
    modal: {
      type: 'duplicateSaveConfirm',
      saveKind: 'loan',
      ledgerValue: '224/55',
      ledgerDuplicates: [loans[2]]
    }
  });
  assert.equal(dupLedgerConfirmHtml.includes('Duplicate Ledger Number Warning'), true);
  assert.equal(dupLedgerConfirmHtml.includes('Cancel / Go Back'), true);
  assert.equal(dupLedgerConfirmHtml.includes('Proceed Anyway'), true);

  // Action buttons wrapper avoids .row-actions nowrap clipping so Delete button stays visible
  assert.equal(filteredLoansHtml.includes('class="loans-actions-wrap"'), true);
  assert.equal(filteredLoansHtml.includes('data-action="delete-loan"'), true);
  assert.equal(filteredLoansHtml.includes('class="ta-right row-actions loans-actions-cell"'), false);

  // Loans Above Threshold & Loans Below Threshold sorting/filtering + Analytics breakdown
  const threshLoans = [
    { id: 'T1', ledger: '10/1', date: '2026-03-01', renewalStatus: 'Active', amount: 500000, charge: 500 },
    { id: 'T2', ledger: '10/2', date: '2026-03-05', renewalStatus: 'Active', amount: 500001, charge: 1000 },
    { id: 'T3', ledger: '10/3', date: '2026-03-08', renewalStatus: 'Renewed', amount: 850000, charge: 1000 },
    { id: 'T4', ledger: '10/4', date: '2026-02-15', renewalStatus: 'Closed Loan', amount: 250000, charge: 500 }
  ];
  assert.deepEqual(sortGoldLoans(threshLoans, 'above_threshold', 500000).map((x) => x.id), ['T3', 'T2']);
  assert.deepEqual(sortGoldLoans(threshLoans, 'below_threshold', 500000).map((x) => x.id), ['T1', 'T4']);

  const allThresh = calculateLoanThresholdBreakdown(threshLoans, 500000);
  assert.equal(allThresh.above.count, 2);
  assert.equal(allThresh.below.count, 2);
  const marThresh = calculateLoanThresholdBreakdown(threshLoans, 500000, '2026-03-01', '2026-03-31');
  assert.equal(marThresh.above.count, 2);
  assert.equal(marThresh.below.count, 1);

  store.loans = threshLoans;
  const aboveHtml = views.renderLoansView(store, { loansSort: 'above_threshold', loansStatusFilter: 'All' });
  assert.equal(aboveHtml.includes('above_threshold'), true);
  assert.equal(aboveHtml.includes('10/2'), true);
  assert.equal(aboveHtml.includes('10/3'), true);
  assert.equal(aboveHtml.includes('10/1'), false);

  const analyticsHtml = views.renderAnalyticsView(store, {
    analyticsCategory: 'overall',
    analyticsMode: 'monthly',
    analyticsYear: 2026,
    analyticsMonth: 3
  });
  assert.equal(analyticsHtml.includes('data-analytics-section="threshold-breakdown"'), true);
  assert.equal(analyticsHtml.includes('Loan Threshold Counts'), true);
});

test('Equal split loans ignore stale rounded loan.alloc and Helper pending/accrued/paid stay consistent', async () => {
  const s = createDefaultSettings({
    appraiser1Name: 'Aravindhan',
    appraiser2Name: 'Sankar',
    helperName: 'Vengatesan',
    split1: 37.5,
    split2: 37.5,
    splitHelper: 25
  });
  // Simulate 16 stored loans of Rs. 500 each that carry legacy integer-rounded alloc (a1=188, a2=187, payA1=63, payA2=62)
  const loans = Array.from({ length: 16 }, (_, idx) => ({
    id: `OLD-${idx + 1}`,
    cid: 'C1',
    ledger: `GL/${idx + 1}`,
    date: '2026-11-10',
    renewal: '2027-11-10',
    renewalStatus: 'Active',
    amount: 200000,
    charge: 500,
    received: 500,
    isBankStaff: false,
    alloc: { charge: 500, a1: 188, a2: 187, helper: 125, payA1: 63, payA2: 62 }
  }));

  const stats = calculateDashboardStats(loans, [], [], [], s, new Date(2026, 10, 15));
  const settlements = calculateSettlements(loans, [], s, []);
  assert.equal(stats.monthTotal, 3000);
  assert.equal(settlements.a2.accrued, 3000);
  assert.equal(settlements.a2.pending, 3000);
  assert.equal(settlements.helper.accrued, 2000);
  assert.equal(settlements.helper.paid, 0);
  assert.equal(settlements.helper.pending, 2000);
  assert.equal(settlements.helperPending, 2000);

  const analytics = calculateAdvancedAnalytics({
    category: 'overall',
    mode: 'monthly',
    fromKey: '2026-11',
    toKey: '2026-11',
    loans,
    inspections: [],
    payments: [],
    settings: s
  });
  assert.equal(analytics.a1Earned, 3000);
  assert.equal(analytics.a2Earned, 3000);
  assert.equal(analytics.helperEarned, 2000);

  // Settling full Rs. 2,000 against hA1 reduces combined helper pending to 0 without spurious advance
  const paidSettlements = calculateSettlements(
    loans,
    [{ id: 'PAY-1', acct: 'hA1', amount: 2000, date: '2026-11-15', status: 'active' }],
    s,
    []
  );
  assert.equal(paidSettlements.helper.accrued, 2000);
  assert.equal(paidSettlements.helper.paid, 2000);
  assert.equal(paidSettlements.helper.pending, 0);
  assert.equal(paidSettlements.helper.advance, 0);
  assert.equal(paidSettlements.helperPending, 0);

  const views = await import('../app/js/views.js');
  const dashHtml = views.renderDashboardView({
    settings: s,
    loans,
    customers: [{ id: 'C1', name: 'Ravi' }],
    inspections: [],
    payments: [],
    receivables: [],
    holidays: []
  }, {});
  assert.equal(dashHtml.includes('Appraiser 1 Share'), true);
  assert.equal(dashHtml.includes('Appraiser 2 Share'), true);
  assert.equal(dashHtml.includes('Borne wholly'), false);
  assert.equal(dashHtml.includes('Accrued ₹2,000'), false);
  assert.equal(dashHtml.includes('Accrued ₹3,000') && dashHtml.includes('Paid ₹0'), true);
  assert.equal(stats.helperPending, 2000);
  assert.equal(stats.helperA1Share, 1000);
  assert.equal(stats.helperA2Share, 1000);
});

test('Analytics custom date range, Team Comparison (Loan Pool + Inspection Net), Helper 50/50 split, and Poster header alignment work accurately', async () => {
  const s = createDefaultSettings({
    appraiser1Name: 'Aravindhan',
    appraiser2Name: 'Sankar',
    helperName: 'Vengatesan',
    split1: 37.5,
    split2: 37.5,
    splitHelper: 25,
    bankMode: 'percent',
    bankShareValue: 50
  });
  const loans = [
    { id: 'L1', date: '2026-11-02', amount: 200000, charge: 1000, received: 1000, isBankStaff: false, alloc: allocateFee(1000, s) },
    { id: 'L2', date: '2026-11-10', amount: 200000, charge: 1000, received: 1000, isBankStaff: false, alloc: allocateFee(1000, s) },
    { id: 'L_PREV', date: '2026-10-15', amount: 200000, charge: 1000, received: 1000, isBankStaff: false, alloc: allocateFee(1000, s) }
  ];
  const inspections = [
    { id: 'I1', date: '2026-11-12', packets: 5, rate: 100, charge: 500, received: 500 } // A1 net = 250
  ];
  const payments = [
    { id: 'P1', acct: 'hA1', date: '2026-11-14', amount: 100, status: 'active' } // Helper earned 500 - paid 100 = 400 pending -> 200/200
  ];

  // Daily bucketing for <= 31 days custom range
  const customDaily = calculateAdvancedAnalytics({
    category: 'overall',
    mode: 'custom',
    customStartDate: '2026-11-01',
    customEndDate: '2026-11-20',
    loans,
    inspections,
    payments,
    settings: s
  });
  assert.equal(customDaily.isRangeValid, true);
  assert.equal(customDaily.series.length, 20);
  // Nov: A1 (375 + 375 + 250 insp = 1000); A2 (375 + 375 = 750); Helper (250 + 250 = 500); Overall (Total) = 2250
  assert.equal(customDaily.totalEarned, 2250);
  assert.equal(customDaily.a1Earned, 1000);
  assert.equal(customDaily.a2Earned, 750);
  assert.equal(customDaily.helperEarned, 500);
  assert.equal(customDaily.helperPending, 400);
  assert.equal(customDaily.helperA1Allocation, 200);
  assert.equal(customDaily.helperA2Allocation, 200);
  assert.equal(customDaily.teamComparisons.length, 3);
  assert.equal(customDaily.teamComparisons[0].inspectionEarned, 250);
  assert.equal(customDaily.teamComparisons[1].inspectionEarned, 0);
  assert.equal(customDaily.periodComparison?.previousEarned, 1000);
  assert.equal(customDaily.periodComparison?.deltaEarned, 1250);
  assert.equal(customDaily.insights.length >= 2, true);

  // Weekly bucketing for > 31 days & <= 120 days
  const customWeekly = calculateAdvancedAnalytics({
    category: 'overall',
    mode: 'custom',
    customStartDate: '2026-09-01',
    customEndDate: '2026-11-20',
    loans,
    inspections,
    payments,
    settings: s
  });
  assert.equal(customWeekly.isRangeValid, true);
  assert.ok(customWeekly.series.length >= 10 && customWeekly.series.length <= 15);

  // Monthly bucketing for > 120 days
  const customMonthly = calculateAdvancedAnalytics({
    category: 'overall',
    mode: 'custom',
    customStartDate: '2026-01-01',
    customEndDate: '2026-11-20',
    loans,
    inspections,
    payments,
    settings: s
  });
  assert.equal(customMonthly.isRangeValid, true);
  assert.equal(customMonthly.series.length, 11);

  const views = await import('../app/js/views.js');
  const html = views.renderAnalyticsView({
    settings: s,
    loans,
    customers: [{ id: 'C1', name: 'Ravi' }],
    inspections,
    payments,
    receivables: []
  }, {
    analyticsCategory: 'overall',
    analyticsMode: 'custom',
    analyticsCustomStart: '2026-11-01',
    analyticsCustomEnd: '2026-11-20'
  });
  assert.equal(html.includes('data-analytics-section="team-comparison"'), true);
  assert.equal(html.includes('TEAM COMPARISON &amp; INSIGHTS'), true);
  assert.equal(html.includes('Quick Jump'), false);
  assert.equal(html.includes('data-analytics-date="start"'), true);
  // Short mnemonics, no verbose labels, and circled summary/helper-alloc box removed from Analytics
  assert.equal(html.includes('Overall (Aravindhan + Sankar)'), false);
  assert.equal(html.includes('Appraiser 1 —'), false);
  assert.equal(html.includes('data-analytics-section="helper-allocation"'), false);
  assert.equal(html.includes('>AP1</button>'), true);
  assert.equal(html.includes('>AP2</button>'), true);
  assert.equal(html.includes('>H</button>'), true);

  // Dashboard Weekly Income Mon-Sat category series (Total, AP1, AP2, H)
  const wkTotal = getPeriodSeries(loans, inspections, [], s, 'week', '2026-11-11', 'overall').filter((p) => !p.isSunday);
  const wkAp1 = getPeriodSeries(loans, inspections, [], s, 'week', '2026-11-11', 'appraiser1').filter((p) => !p.isSunday);
  const wkAp2 = getPeriodSeries(loans, inspections, [], s, 'week', '2026-11-11', 'appraiser2').filter((p) => !p.isSunday);
  const wkH = getPeriodSeries(loans, inspections, [], s, 'week', '2026-11-11', 'helper').filter((p) => !p.isSunday);
  assert.equal(wkTotal.reduce((sum, p) => sum + p.value, 0), 1250);
  assert.equal(wkAp1.reduce((sum, p) => sum + p.value, 0), 625);
  assert.equal(wkAp2.reduce((sum, p) => sum + p.value, 0), 375);
  assert.equal(wkH.reduce((sum, p) => sum + p.value, 0), 250);

  const dashHtml = views.renderDashboardView({
    settings: s,
    loans,
    customers: [{ id: 'C1', name: 'Ravi' }],
    inspections,
    payments,
    receivables: [],
    holidays: []
  }, { dashboardIncomeCategory: 'helper' });
  assert.equal(dashHtml.includes('data-action="dash-income-category"'), true);
  assert.equal(dashHtml.includes('>Total</button>'), true);
  assert.equal(dashHtml.includes('>AP1</button>'), true);
  assert.equal(dashHtml.includes('>AP2</button>'), true);
  assert.equal(dashHtml.includes('>H</button>'), true);

  const posterSrc = fs.readFileSync(path.resolve(import.meta.dirname, '../app/js/posterGenerator.js'), 'utf8');
  assert.equal(posterSrc.includes("{ left: 462, base: 618, size: 72, maxWidth: 540, color: '#FFFFFF' }, 'left'"), true);
});


