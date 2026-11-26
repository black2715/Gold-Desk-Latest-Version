import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';

import {
  allocateFee,
  calculateAnalyticsPeriodTotals,
  calculateAppraisalFee,
  calculateBankShare,
  calculateDashboardStats,
  calculateInspectionNet,
  calculateLoanTypeBreakdown,
  calculateSettlements,
  getActiveRenewalQueue,
  getAnalyticsMonthWeekSeries,
  getAnalyticsYearMonthSeries,
  getAnalyticsYearlySeries,
  getAvailableAnalyticsYears,
  getEffectiveRateDate,
  getPeriodSeries,
  getWeekRangeMonToSat,
  matchesCustomerQuery,
  matchesLoanQuery,
  numOr,
  roundByMode,
  validateCustomerRequiredFields,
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

test('allocateFee uses largest remainder rounding and sums cleanly', () => {
  const s = createDefaultSettings({ split1: 37.5, split2: 37.5, splitHelper: 25 });
  const a500 = allocateFee(500, s);
  assert.equal(a500.charge, 500);
  assert.equal(a500.a1 + a500.a2 + a500.helper, 500);
  assert.equal(a500.a1, 188);
  assert.equal(a500.a2, 187);
  assert.equal(a500.helper, 125);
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
  assert.equal(sum.a2.accrued, 187);
  assert.equal(sum.a2.paid, 100);
  assert.equal(sum.a2.pending, 87);
  assert.equal(sum.hA1.pending, 0);
  assert.equal(sum.hA1.advance, 17);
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
  assert.equal(stats.monthTotal, 188 * 3);
  const series = getPeriodSeries(loans, [], [], s, 'week', '2026-03-11');
  assert.equal(series.length, 6);
  assert.equal(series[1].value, 188 * 3);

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
  assert.equal(viewsSrc.includes('data-action="analytics-year"'), true);
  assert.equal(viewsSrc.includes('data-action="analytics-month"'), true);
  assert.equal(viewsSrc.includes('data-action="analytics-series"'), true);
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
  assert.equal(weekSeries[0].a1, 188);
  assert.equal(weekSeries[0].a2, 187);
  assert.equal(weekSeries[0].helper, 125);
  assert.equal(weekSeries[1].total, 200);
  assert.equal(weekSeries[4].total, 1000);

  const monthSeries = getAnalyticsYearMonthSeries(loans, inspections, [], s, 2026);
  assert.equal(monthSeries.length, 12);
  assert.equal(monthSeries[2].label, 'Mar');
  assert.equal(monthSeries[2].total, 1700);
  assert.equal(monthSeries[2].a1, 763);
  assert.equal(monthSeries[2].a2, 562);
  assert.equal(monthSeries[2].helper, 375);

  const yearlySeries = getAnalyticsYearlySeries(loans, inspections, [], s, 2026);
  assert.deepEqual(yearlySeries.map((y) => [y.label, y.total]), [['2025', 500], ['2026', 1700]]);

  const marTotals = calculateAnalyticsPeriodTotals(loans, inspections, [], s, '2026-03-01', '2026-03-31');
  assert.deepEqual(marTotals, { total: 1700, a1: 763, a2: 562, helper: 375 });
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

