export const DEFAULT_REMINDER_NOTICE =
  'வணக்கம்,\n\n' +
  'தங்களது நகைக் கடனுக்கான காலக்கெடு (Due Date) விரைவில் முடிவடைய உள்ளது. எனவே, காலக்கெடு முடிவடைவதற்கு முன்பாக நிலுவைத் தொகையைச் செலுத்தி அடமான நகையை மீட்டுக்கொள்ளுமாறு கேட்டுக்கொள்கிறோம்.\n\n' +
  'கடனைப் புதுப்பித்துக் கொள்ள (Renewal) விரும்பினால், வங்கிக் கிளையை அணுகுங்கள். வங்கிக்கு வரும்போது ஆதார் அட்டை மற்றும் பான் கார்டின் நகலை தவறாமல் கொண்டு வாருங்கள். நன்றி!';

export const MAX_FIRESTORE_PHOTO_DATA_URL_LEN = 900000;
export const MAX_PDF_BYTES = 5 * 1024 * 1024;

export const PRESET_NOMINEE_RELATIONS = ['Spouse', 'Daughter', 'Son', 'Father', 'Mother'];
export const NOMINEE_RELATIONS = [...PRESET_NOMINEE_RELATIONS, 'Other'];

export function isPresetNomineeRelation(relation) {
  const normalized = String(relation || '').trim().toLowerCase();
  return Boolean(normalized) && PRESET_NOMINEE_RELATIONS.some((preset) => preset.toLowerCase() === normalized);
}

function str(val, fallback = '') {
  return val === null || val === undefined ? fallback : String(val);
}

function num(val, fallback = 0) {
  const n = Number(val);
  return Number.isFinite(n) ? n : fallback;
}

function intVal(val, fallback = 0) {
  const n = Math.trunc(Number(val));
  return Number.isFinite(n) ? n : fallback;
}

function boolVal(val, fallback = false) {
  return val === undefined || val === null ? fallback : Boolean(val);
}

function strArr(val) {
  return Array.isArray(val) ? val.map((x) => str(x)).filter(Boolean) : [];
}

export function createDefaultReminderSettings(raw = {}) {
  return {
    gross: boolVal(raw.gross, false),
    nett: boolVal(raw.nett, false),
    items: boolVal(raw.items, false),
    due: boolVal(raw.due, true),
    fontScale: num(raw.fontScale, 1),
    notice: str(raw.notice, '')
  };
}

export function createDefaultCloudStorageSettings(raw = {}) {
  return {
    googleDriveEnabled: boolVal(raw.googleDriveEnabled, false),
    googleDriveAccessToken: str(raw.googleDriveAccessToken, ''),
    googleDriveAccountName: str(raw.googleDriveAccountName, ''),
    googleDriveAccountEmail: str(raw.googleDriveAccountEmail, ''),
    googleDriveFolderId: str(raw.googleDriveFolderId, ''),
    oneDriveEnabled: boolVal(raw.oneDriveEnabled, false),
    oneDriveAccessToken: str(raw.oneDriveAccessToken, ''),
    dropboxEnabled: boolVal(raw.dropboxEnabled, false),
    dropboxAccessToken: str(raw.dropboxAccessToken, '')
  };
}

export function scrubCloudStorageTokens(raw = {}) {
  return {
    ...createDefaultCloudStorageSettings(raw),
    googleDriveAccessToken: '',
    oneDriveAccessToken: '',
    dropboxAccessToken: ''
  };
}

export function createDefaultSettings(raw = {}) {
  const a1 = str(raw.appraiser1Name, 'Aravindhan').trim() || 'Aravindhan';
  const a2 = str(raw.appraiser2Name, 'Appraiser 2').trim() || 'Appraiser 2';
  const h = str(raw.helperName, 'Vengatesan').trim() || 'Vengatesan';
  const bankMode = raw.bankMode === 'fixed' ? 'fixed' : 'percent';
  const feeMode = raw.feeMode === 'percent' ? 'percent' : 'fixed';
  const rateRounding = ['nearest', 'up', 'down', 'truncate'].includes(str(raw.rateRounding).toLowerCase())
    ? str(raw.rateRounding).toLowerCase()
    : 'nearest';

  return {
    appraiser1Name: a1,
    appraiser2Name: a2,
    helperName: h,
    split1: num(raw.split1, 37.5),
    split2: num(raw.split2, 37.5),
    splitHelper: num(raw.splitHelper, 25.0),
    bankMode,
    bankShareValue: num(raw.bankShareValue, 50.0),
    feeMode,
    feeStandard: num(raw.feeStandard, 500.0),
    feeHigh: num(raw.feeHigh, 1000.0),
    feeThreshold: num(raw.feeThreshold, 500000.0),
    feePercent: num(raw.feePercent, 0.2),
    feeMin: num(raw.feeMin, 0.0),
    feeMax: num(raw.feeMax, 0.0),
    packetRate: num(raw.packetRate, 100.0),
    reminderDays: Math.max(0, intVal(raw.reminderDays, 10)),
    rateWhatsapp: str(raw.rateWhatsapp, ''),
    rateProxy: str(raw.rateProxy, ''),
    rateFetchedAt: str(raw.rateFetchedAt, ''),
    rateVia: str(raw.rateVia, ''),
    agriPercent: num(raw.agriPercent, 85.0),
    nonAgriPercent: num(raw.nonAgriPercent, 68.0),
    nonAgriAbove5lPercent: num(raw.nonAgriAbove5lPercent, 65.0),
    rate: num(raw.rate, 0.0),
    rateSavedFor: str(raw.rateSavedFor, ''),
    rateRounding,
    branchName: str(raw.branchName, 'CUDDALORE'),
    branchCode: str(raw.branchCode, '010400'),
    reminder: createDefaultReminderSettings(raw.reminder || {}),
    cloudStorage: createDefaultCloudStorageSettings(raw.cloudStorage || {}),
    userId: str(raw.userId, 'local') || 'local',
    updatedAt: str(raw.updatedAt, '')
  };
}

export function normalizeCustomerLink(raw = {}) {
  return {
    targetId: str(raw?.targetId).trim(),
    reason: str(raw?.reason).trim() || 'Manual Link',
    createdAt: str(raw?.createdAt)
  };
}

export function normalizeCustomer(raw = {}) {
  const seenTargets = new Set();
  const links = [];
  if (Array.isArray(raw.links)) {
    for (const item of raw.links) {
      const link = normalizeCustomerLink(item);
      if (link.targetId && !seenTargets.has(link.targetId)) {
        seenTargets.add(link.targetId);
        links.push(link);
      }
    }
  }
  return {
    id: str(raw.id),
    userId: str(raw.userId, 'local') || 'local',
    name: str(raw.name).trim() || 'Unknown',
    mobile: str(raw.mobile),
    altMobile: str(raw.altMobile),
    address: str(raw.address),
    aadhaar: str(raw.aadhaar),
    otherId: str(raw.otherId),
    account: str(raw.account),
    ifsc: str(raw.ifsc),
    bankCustomerId: str(raw.bankCustomerId),
    nominee: str(raw.nominee),
    nomineeRelation: str(raw.nomineeRelation),
    nomineeAge: str(raw.nomineeAge),
    photoId: str(raw.photoId),
    kycPhotoIds: [...new Set(strArr(raw.kycPhotoIds))],
    links,
    createdAt: str(raw.createdAt),
    updatedAt: str(raw.updatedAt)
  };
}

export function normalizeFeeAllocation(raw = {}) {
  return {
    charge: num(raw.charge, 0),
    a1: num(raw.a1, 0),
    a2: num(raw.a2, 0),
    helper: num(raw.helper, 0),
    payA1: num(raw.payA1, 0),
    payA2: num(raw.payA2, 0)
  };
}

export function normalizeLoanType(value) {
  const norm = String(value || '').trim().toUpperCase();
  if (norm === 'PA') return 'PA';
  if (norm === 'PF') return 'PF';
  return '';
}

export function normalizeLoan(raw = {}) {
  const staff = Boolean(raw.isBankStaff ?? raw.bankStaff ?? false);
  const rh = Array.isArray(raw.renewalHistory)
    ? raw.renewalHistory.map((e) => ({
        date: str(e?.date),
        previousDate: e?.previousDate ?? null,
        action: str(e?.action),
        note: e?.note ?? null
      }))
    : [];

  return {
    id: str(raw.id),
    userId: str(raw.userId, 'local') || 'local',
    cid: str(raw.cid),
    ledger: str(raw.ledger),
    loanAccountNumber: str(raw.loanAccountNumber),
    loanType: normalizeLoanType(raw.loanType),
    bankCustomerId: str(raw.bankCustomerId),
    altMobile: str(raw.altMobile),
    nominee: str(raw.nominee),
    nomineeRelation: str(raw.nomineeRelation),
    nomineeAge: str(raw.nomineeAge),
    amount: Math.max(0, num(raw.amount, 0)),
    charge: Math.max(0, num(raw.charge, 0)),
    received: Math.max(0, num(raw.received, 0)),
    isBankStaff: staff,
    date: str(raw.date),
    renewal: str(raw.renewal),
    renewalStatus: str(raw.renewalStatus, 'Active') || 'Active',
    renewedFrom: str(raw.renewedFrom),
    renewedTo: str(raw.renewedTo),
    imageIds: [...new Set(strArr(raw.imageIds))],
    previousImageIds: [...new Set(strArr(raw.previousImageIds))],
    notes: str(raw.notes),
    alloc: normalizeFeeAllocation(raw.alloc || {}),
    renewalHistory: rh,
    createdAt: str(raw.createdAt),
    updatedAt: str(raw.updatedAt)
  };
}

export function normalizeInspection(raw = {}) {
  return {
    id: str(raw.id),
    userId: str(raw.userId, 'local') || 'local',
    date: str(raw.date),
    branch: str(raw.branch),
    packets: Math.max(0, intVal(raw.packets, 1)),
    rate: Math.max(0, num(raw.rate, 100)),
    charge: Math.max(0, num(raw.charge, 0)),
    received: Math.max(0, num(raw.received, 0)),
    createdAt: str(raw.createdAt),
    updatedAt: str(raw.updatedAt)
  };
}

export function normalizeExternalInspection(raw = {}) {
  const dates = [...new Set(strArr(raw.dates).map((d) => d.slice(0, 10)).filter(Boolean))].sort();
  return {
    id: str(raw.id),
    userId: str(raw.userId, 'local') || 'local',
    appraiserName: str(raw.appraiserName).trim(),
    managerName: str(raw.managerName).trim(),
    packets: Math.max(0, intVal(raw.packets, 0)),
    dates,
    notes: str(raw.notes),
    createdAt: str(raw.createdAt),
    updatedAt: str(raw.updatedAt)
  };
}

export function normalizePayment(raw = {}) {
  const acct = ['a2', 'hA1', 'hA2'].includes(str(raw.acct)) ? str(raw.acct) : 'a2';
  const status = raw.status === 'reversed' ? 'reversed' : 'active';
  const history = Array.isArray(raw.history)
    ? raw.history.map((h) => ({
        at: str(h?.at),
        action: str(h?.action),
        amount: h?.amount !== undefined && h?.amount !== null ? num(h.amount) : null,
        date: h?.date ?? null,
        from: h?.from
          ? { amount: num(h.from.amount), date: str(h.from.date), note: str(h.from.note) }
          : null,
        to: h?.to
          ? { amount: num(h.to.amount), date: str(h.to.date), note: str(h.to.note) }
          : null
      }))
    : [];

  return {
    id: str(raw.id),
    userId: str(raw.userId, 'local') || 'local',
    acct,
    date: str(raw.date),
    amount: Math.max(0, num(raw.amount, 0)),
    note: str(raw.note),
    status,
    createdAt: str(raw.createdAt),
    updatedAt: str(raw.updatedAt),
    history
  };
}

export function normalizeReceivable(raw = {}) {
  const payments = Array.isArray(raw.payments)
    ? raw.payments.map((rp) => ({
        id: str(rp?.id),
        amount: Math.max(0, num(rp?.amount, 0)),
        date: str(rp?.date),
        reference: str(rp?.reference)
      }))
    : [];

  return {
    id: str(raw.id),
    userId: str(raw.userId, 'local') || 'local',
    sourceDate: str(raw.sourceDate),
    amount: Math.max(0, num(raw.amount, 0)),
    description: str(raw.description),
    paid: Math.max(0, num(raw.paid, 0)),
    payments,
    createdAt: str(raw.createdAt),
    updatedAt: str(raw.updatedAt)
  };
}

export function normalizeHoliday(raw = {}) {
  return {
    id: str(raw.id),
    userId: str(raw.userId, 'local') || 'local',
    date: str(raw.date),
    name: str(raw.name).trim() || 'Holiday',
    createdAt: str(raw.createdAt),
    updatedAt: str(raw.updatedAt)
  };
}

export function normalizePhoto(raw = {}) {
  return {
    id: str(raw.id),
    userId: str(raw.userId, 'local') || 'local',
    loanId: str(raw.loanId),
    customerId: str(raw.customerId),
    ledger: str(raw.ledger),
    type: str(raw.type, 'gold') || 'gold',
    mimeType: str(raw.mimeType, 'image/jpeg') || 'image/jpeg',
    dataUrl: str(raw.dataUrl),
    storageProvider: str(raw.storageProvider, 'local') || 'local',
    cloudUrl: str(raw.cloudUrl),
    filename: str(raw.filename),
    createdAt: str(raw.createdAt)
  };
}

// --- Strict Firestore Serializers matching /firestore.rules hasAll + hasOnly + types ---

export function toFirestoreSettings(settings, uid) {
  const s = createDefaultSettings({ ...settings, userId: uid });
  return {
    userId: uid,
    appraiser1Name: s.appraiser1Name.slice(0, 120) || 'Aravindhan',
    appraiser2Name: s.appraiser2Name.slice(0, 120) || 'Appraiser 2',
    helperName: s.helperName.slice(0, 120) || 'Vengatesan',
    split1: num(s.split1, 37.5),
    split2: num(s.split2, 37.5),
    splitHelper: num(s.splitHelper, 25.0),
    bankMode: s.bankMode === 'fixed' ? 'fixed' : 'percent',
    bankShareValue: num(s.bankShareValue, 50.0),
    feeMode: s.feeMode === 'percent' ? 'percent' : 'fixed',
    feeStandard: num(s.feeStandard, 500.0),
    feeHigh: num(s.feeHigh, 1000.0),
    feeThreshold: num(s.feeThreshold, 500000.0),
    feePercent: num(s.feePercent, 0.2),
    feeMin: num(s.feeMin, 0.0),
    feeMax: num(s.feeMax, 0.0),
    packetRate: num(s.packetRate, 100.0),
    reminderDays: Math.max(0, Math.trunc(num(s.reminderDays, 10))),
    rateWhatsapp: str(s.rateWhatsapp).slice(0, 200),
    rateProxy: str(s.rateProxy).slice(0, 500),
    rateFetchedAt: str(s.rateFetchedAt).slice(0, 80),
    rateVia: str(s.rateVia).slice(0, 500),
    agriPercent: num(s.agriPercent, 85.0),
    nonAgriPercent: num(s.nonAgriPercent, 68.0),
    nonAgriAbove5lPercent: num(s.nonAgriAbove5lPercent, 65.0),
    rate: num(s.rate, 0.0),
    rateSavedFor: str(s.rateSavedFor).slice(0, 40),
    rateRounding: ['nearest', 'up', 'down', 'truncate'].includes(s.rateRounding) ? s.rateRounding : 'nearest',
    branchName: str(s.branchName).slice(0, 120),
    branchCode: str(s.branchCode).slice(0, 40),
    reminder: createDefaultReminderSettings(s.reminder),
    cloudStorage: scrubCloudStorageTokens(s.cloudStorage),
    updatedAt: str(s.updatedAt).slice(0, 64)
  };
}

export function toFirestoreCustomer(customer, uid) {
  const c = normalizeCustomer({ ...customer, userId: uid });
  return {
    id: c.id,
    userId: uid,
    name: c.name.slice(0, 200) || 'Customer',
    mobile: c.mobile.slice(0, 40),
    altMobile: c.altMobile.slice(0, 80),
    address: c.address.slice(0, 500),
    aadhaar: c.aadhaar.slice(0, 40),
    otherId: c.otherId.slice(0, 120),
    account: c.account.slice(0, 60),
    ifsc: c.ifsc.slice(0, 30),
    bankCustomerId: c.bankCustomerId.slice(0, 60),
    nominee: c.nominee.slice(0, 200),
    nomineeRelation: c.nomineeRelation.slice(0, 80),
    nomineeAge: c.nomineeAge.slice(0, 20),
    photoId: c.photoId.slice(0, 128),
    kycPhotoIds: c.kycPhotoIds.slice(0, 50),
    links: c.links.slice(0, 100).map((lk) => ({
      targetId: str(lk.targetId).slice(0, 128),
      reason: str(lk.reason).slice(0, 120),
      createdAt: str(lk.createdAt).slice(0, 64)
    })),
    createdAt: c.createdAt.slice(0, 64),
    updatedAt: c.updatedAt.slice(0, 64)
  };
}

export function toFirestoreLoan(loan, uid) {
  const l = normalizeLoan({ ...loan, userId: uid });
  return {
    id: l.id,
    userId: uid,
    cid: l.cid.slice(0, 128),
    ledger: l.ledger.slice(0, 120),
    loanAccountNumber: l.loanAccountNumber.slice(0, 80),
    loanType: normalizeLoanType(l.loanType),
    bankCustomerId: l.bankCustomerId.slice(0, 60),
    altMobile: l.altMobile.slice(0, 80),
    nominee: l.nominee.slice(0, 200),
    nomineeRelation: l.nomineeRelation.slice(0, 80),
    nomineeAge: l.nomineeAge.slice(0, 20),
    amount: Math.max(0, num(l.amount, 0)),
    charge: Math.max(0, num(l.charge, 0)),
    received: Math.max(0, num(l.received, 0)),
    bankStaff: Boolean(l.isBankStaff),
    date: l.date.slice(0, 40),
    renewal: l.renewal.slice(0, 40),
    renewalStatus: l.renewalStatus.slice(0, 60),
    renewedFrom: l.renewedFrom.slice(0, 128),
    renewedTo: l.renewedTo.slice(0, 128),
    imageIds: l.imageIds.slice(0, 50),
    previousImageIds: l.previousImageIds.slice(0, 50),
    notes: l.notes.slice(0, 2000),
    alloc: normalizeFeeAllocation(l.alloc),
    renewalHistory: l.renewalHistory.slice(0, 100),
    createdAt: l.createdAt.slice(0, 64),
    updatedAt: l.updatedAt.slice(0, 64)
  };
}

export function toFirestoreInspection(inspection, uid) {
  const i = normalizeInspection({ ...inspection, userId: uid });
  return {
    id: i.id,
    userId: uid,
    date: i.date.slice(0, 40),
    branch: i.branch.slice(0, 120),
    packets: Math.max(0, Math.trunc(num(i.packets, 0))),
    rate: Math.max(0, num(i.rate, 0)),
    charge: Math.max(0, num(i.charge, 0)),
    received: Math.max(0, num(i.received, 0)),
    createdAt: i.createdAt.slice(0, 64),
    updatedAt: i.updatedAt.slice(0, 64)
  };
}

export function toFirestoreExternalInspection(ext, uid) {
  const e = normalizeExternalInspection({ ...ext, userId: uid });
  return {
    id: e.id,
    userId: uid,
    appraiserName: e.appraiserName.slice(0, 160) || 'External Appraiser',
    managerName: e.managerName.slice(0, 160),
    packets: Math.max(0, Math.trunc(num(e.packets, 0))),
    dates: e.dates.slice(0, 200).map((d) => str(d).slice(0, 20)),
    notes: e.notes.slice(0, 2000),
    createdAt: e.createdAt.slice(0, 64),
    updatedAt: e.updatedAt.slice(0, 64)
  };
}

export function toFirestorePayment(payment, uid) {
  const p = normalizePayment({ ...payment, userId: uid });
  return {
    id: p.id,
    userId: uid,
    acct: ['a2', 'hA1', 'hA2'].includes(p.acct) ? p.acct : 'a2',
    date: p.date.slice(0, 40),
    amount: Math.max(0, num(p.amount, 0)),
    note: p.note.slice(0, 500),
    status: p.status === 'reversed' ? 'reversed' : 'active',
    createdAt: p.createdAt.slice(0, 64),
    updatedAt: p.updatedAt.slice(0, 64),
    history: p.history.slice(0, 100)
  };
}

export function toFirestoreReceivable(receivable, uid) {
  const r = normalizeReceivable({ ...receivable, userId: uid });
  return {
    id: r.id,
    userId: uid,
    sourceDate: r.sourceDate.slice(0, 40),
    amount: Math.max(0, num(r.amount, 0)),
    description: r.description.slice(0, 500),
    paid: Math.max(0, num(r.paid, 0)),
    payments: r.payments.slice(0, 100),
    createdAt: r.createdAt.slice(0, 64),
    updatedAt: r.updatedAt.slice(0, 64)
  };
}

export function toFirestoreHoliday(holiday, uid) {
  const h = normalizeHoliday({ ...holiday, userId: uid });
  return {
    id: h.id,
    userId: uid,
    date: h.date.slice(0, 40),
    name: h.name.slice(0, 120) || 'Holiday',
    createdAt: h.createdAt.slice(0, 64),
    updatedAt: h.updatedAt.slice(0, 64)
  };
}

export function toFirestorePhoto(photo, uid) {
  const p = normalizePhoto({ ...photo, userId: uid });
  const storageProvider = p.storageProvider === 'gdrive' ? 'gdrive' : 'local';
  return {
    id: p.id,
    userId: uid,
    loanId: p.loanId.slice(0, 128),
    customerId: p.customerId.slice(0, 128),
    ledger: p.ledger.slice(0, 120),
    type: p.type.slice(0, 40) || 'gold',
    mimeType: p.mimeType.slice(0, 80) || 'image/jpeg',
    dataUrl: '',
    storageProvider,
    cloudUrl: p.cloudUrl.slice(0, 1000),
    filename: p.filename.slice(0, 260),
    createdAt: p.createdAt.slice(0, 64)
  };
}

// --- Backup JSON v5 Export / Validation / Import ---

export function buildBackupJson(state) {
  const photos = (state.photos || []).map((p) => normalizePhoto(p));
  const images = {};
  for (const ph of photos) {
    if (ph.dataUrl && ph.dataUrl.trim()) {
      images[ph.id] = ph.dataUrl;
    }
  }
  return JSON.stringify(
    {
      format: 'golddesk-backup',
      schema: 5,
      exportedAt: new Date().toISOString(),
      app: 'GoldDesk Professional',
      data: {
        customers: (state.customers || []).map((c) => normalizeCustomer(c)),
        loans: (state.loans || []).map((l) => normalizeLoan(l)),
        inspections: (state.inspections || []).map((i) => normalizeInspection(i)),
        externalInspections: (state.externalInspections || []).map((e) => normalizeExternalInspection(e)),
        payments: (state.payments || []).map((p) => normalizePayment(p)),
        settlements: [],
        receivables: (state.receivables || []).map((r) => normalizeReceivable(r)),
        holidays: (state.holidays || []).map((h) => normalizeHoliday(h)),
        settings: createDefaultSettings({
          ...(state.settings || {}),
          cloudStorage: scrubCloudStorageTokens(state.settings?.cloudStorage || {})
        }),
        photos
      },
      images
    },
    null,
    2
  );
}

export function validateBackupJson(jsonString) {
  try {
    const trimmed = String(jsonString || '').trim();
    if (!trimmed.startsWith('{')) {
      return { ok: false, errors: ['The file is not a GoldDesk backup (expected JSON object).'] };
    }
    const root = JSON.parse(trimmed);
    if (root.format !== 'golddesk-backup') {
      return { ok: false, errors: ['This is not a valid GoldDesk backup file.'] };
    }
    const data = root.data || {};
    return {
      ok: true,
      errors: [],
      warnings: [],
      customerCount: Array.isArray(data.customers) ? data.customers.length : 0,
      loanCount: Array.isArray(data.loans) ? data.loans.length : 0,
      inspectionCount: Array.isArray(data.inspections) ? data.inspections.length : 0,
      externalInspectionCount: Array.isArray(data.externalInspections) ? data.externalInspections.length : 0,
      paymentCount: Array.isArray(data.payments) ? data.payments.length : 0,
      receivableCount: Array.isArray(data.receivables) ? data.receivables.length : 0,
      holidayCount: Array.isArray(data.holidays) ? data.holidays.length : 0,
      photoCount: Array.isArray(data.photos) ? data.photos.length : 0
    };
  } catch (err) {
    return { ok: false, errors: [err?.message || 'Invalid JSON format.'] };
  }
}

export function parseBackupJson(jsonString, uid = 'local', nowIso = new Date().toISOString()) {
  const validation = validateBackupJson(jsonString);
  if (!validation.ok) return { ...validation };

  const root = JSON.parse(String(jsonString).trim());
  const data = root.data || {};
  const settings = createDefaultSettings({
    ...(data.settings || {}),
    cloudStorage: scrubCloudStorageTokens(data.settings?.cloudStorage || {}),
    userId: uid,
    updatedAt: nowIso
  });

  const customers = (Array.isArray(data.customers) ? data.customers : [])
    .map((c) => normalizeCustomer({ ...c, userId: uid }));
  const loans = (Array.isArray(data.loans) ? data.loans : [])
    .map((l) => normalizeLoan({ ...l, userId: uid }));
  const inspections = (Array.isArray(data.inspections) ? data.inspections : [])
    .map((i) => normalizeInspection({ ...i, userId: uid }));
  const externalInspections = (Array.isArray(data.externalInspections) ? data.externalInspections : [])
    .map((e) => normalizeExternalInspection({ ...e, userId: uid }));
  const payments = (Array.isArray(data.payments) ? data.payments : [])
    .map((p) => normalizePayment({ ...p, userId: uid }));
  const receivables = (Array.isArray(data.receivables) ? data.receivables : [])
    .map((r) => normalizeReceivable({ ...r, userId: uid }));
  const holidays = (Array.isArray(data.holidays) ? data.holidays : [])
    .map((h) => normalizeHoliday({ ...h, userId: uid }));
  const photos = (Array.isArray(data.photos) ? data.photos : [])
    .map((ph) => normalizePhoto({ ...ph, userId: uid }));

  const imagesObj = root.images && typeof root.images === 'object' ? root.images : {};
  const existingIds = new Set(photos.map((p) => p.id));
  for (const [photoId, dataUrl] of Object.entries(imagesObj)) {
    if (typeof dataUrl === 'string' && dataUrl.trim() && !existingIds.has(photoId)) {
      photos.push(
        normalizePhoto({
          id: photoId,
          userId: uid,
          type: 'imported',
          dataUrl,
          storageProvider: 'local',
          createdAt: nowIso
        })
      );
      existingIds.add(photoId);
    }
  }

  return {
    ok: true,
    errors: [],
    warnings: [],
    customerCount: customers.length,
    loanCount: loans.length,
    inspectionCount: inspections.length,
    externalInspectionCount: externalInspections.length,
    paymentCount: payments.length,
    receivableCount: receivables.length,
    holidayCount: holidays.length,
    photoCount: photos.length,
    settings,
    customers,
    loans,
    inspections,
    externalInspections,
    payments,
    receivables,
    holidays,
    photos
  };
}
