import {
  addDaysIso,
  allocateFee,
  calculateAdvancedAnalytics,
  calculateAppraisalFee,
  calculateBankShare,
  calculateInspectionNet,
  calculateSettlements,
  findCustomerDuplicates,
  findLedgerDuplicates,
  formatDateDisplay,
  formatEditableAmount,
  formatInr,
  getActiveRenewalQueue,
  getEffectiveRateDate,
  getMonthCalendarWeekOptions,
  matchesCustomerQuery,
  needsPrimaryMobilePopupWarning,
  numOr,
  roundByMode,
  roundTwoDecimals,
  todayIsoDate,
  validateCustomerRequiredFields,
  validateExternalInspectionFormValues,
  validateInspectionFormValues,
  validateLoanFormValues,
  validateRateFormValues,
  validateReceivableFormValues,
  validateReminderFormValues,
  validateRenewFormValues,
  validateSettingsFormValues
} from './businessLogic.js';
import { fetchLiveGoldRate, resolveWithLastKnownFallback } from './goldRateFetcher.js';
import {
  isAllowedGoldRateUrl,
  isValidIsoDate,
  sanitizeErrorMessage,
  sanitizeText,
  validatePositiveAmount
} from './inputValidator.js';
import { DEFAULT_REMINDER_NOTICE, isPresetNomineeRelation, normalizeLoanType } from './models.js';
import { generateRatePosterDataUrl, generateReminderPosterDataUrl } from './posterGenerator.js';
import { GoldDeskStore } from './store.js';
import {
  renderActiveModal,
  renderBorrowerPickerItemsHtml,
  renderDuplicateMatchesHtml,
  renderLedgerDuplicatesHtml
} from './modals.js';
import {
  copyPngToClipboard,
  esc,
  openAllowlistedExternalUrl,
  openPdfAttachment,
  openWhatsAppChat,
  saveJsonText,
  savePngDataUrl
} from './uiHelpers.js';
import {
  getDerivedCache,
  renderAnalyticsAuditListHtml,
  renderAnalyticsView,
  renderCustomersListHtml,
  renderCustomersView,
  renderDashboardView,
  renderExternalInspectionsListHtml,
  renderInspectionView,
  renderLoansListHtml,
  renderLoansView,
  renderRatesView,
  renderRenewalsListHtml,
  renderRenewalsView,
  renderSettingsView,
  renderSettlementsView
} from './views.js';

const NAV_ITEMS = [
  { id: 'dashboard', title: 'Dashboard', icon: '▦', group: 'main' },
  { id: 'customers', title: 'Customers', icon: '♙', group: 'main' },
  { id: 'loans', title: 'Gold Loans', icon: '▤', group: 'main' },
  { id: 'inspection', title: 'Inspection', icon: '◇', group: 'main' },
  { id: 'settlements', title: 'Settlement', icon: '⇄', group: 'main' },
  { id: 'renewals', title: 'Renewals', icon: '◷', group: 'main' },
  { id: 'rates', title: 'Gold Rate Card', icon: '✧', group: 'main' },
  { id: 'analytics', title: 'Analytics & Reports', icon: '▥', group: 'bottom' },
  { id: 'settings', title: 'Settings', icon: '⚙', group: 'bottom' }
];

const store = new GoldDeskStore();
let rateRenderToken = 0;
let remRenderToken = 0;
let lastSidebarHtml = '';
let lastTopbarHtml = '';
let lastRenderedTab = '';
let lastModalWasNull = true;
const liveRegionTimers = new Map();

function scheduleLiveRegionUpdate(key, immediate, fn) {
  const existing = liveRegionTimers.get(key);
  if (existing) clearTimeout(existing);
  if (immediate) {
    liveRegionTimers.delete(key);
    fn();
    return;
  }
  const timer = setTimeout(() => {
    liveRegionTimers.delete(key);
    fn();
  }, 45);
  liveRegionTimers.set(key, timer);
}

function makeSettingsForm(s) {
  const volatileTokens = store.getVolatileCloudTokens();
  return {
    appraiser1Name: s.appraiser1Name,
    appraiser2Name: s.appraiser2Name,
    helperName: s.helperName,
    split1: String(s.split1),
    split2: String(s.split2),
    splitHelper: String(s.splitHelper),
    bankMode: s.bankMode,
    bankShareValue: String(s.bankShareValue),
    feeMode: s.feeMode,
    feeStandard: String(Math.round(s.feeStandard)),
    feeHigh: String(Math.round(s.feeHigh)),
    feeThreshold: String(Math.round(s.feeThreshold)),
    feePercent: String(s.feePercent),
    feeMin: String(Math.round(s.feeMin)),
    feeMax: String(Math.round(s.feeMax)),
    packetRate: String(Math.round(s.packetRate)),
    reminderDays: String(s.reminderDays),
    rateWhatsapp: s.rateWhatsapp,
    rateProxy: s.rateProxy,
    branchName: s.branchName,
    branchCode: s.branchCode,
    googleDriveAccessToken: volatileTokens.googleDriveAccessToken || '',
    oneDriveAccessToken: volatileTokens.oneDriveAccessToken || '',
    dropboxAccessToken: volatileTokens.dropboxAccessToken || ''
  };
}

function makeRateForm(s) {
  return {
    rateDate: s.rateSavedFor || getEffectiveRateDate(),
    rate22: s.rate > 0 ? String(Math.round(s.rate)) : '',
    agriPct: String(s.agriPercent || 85),
    nonAgriPct: String(s.nonAgriPercent || 68),
    nonAgriAbove5lPct: String(s.nonAgriAbove5lPercent || 65),
    rounding: s.rateRounding || 'nearest',
    sourceVia: s.rateVia || '',
    fetchedAt: s.rateFetchedAt || '',
    dirty: false,
    loading: false,
    bannerMsg: '',
    bannerOk: true,
    posterDataUrl: ''
  };
}

const LOAN_SORT_PREF_KEY = 'golddesk_loans_sort_v1';
const VALID_LOAN_SORT_VALUES = new Set(['date_desc', 'date_asc', 'ledger_asc', 'ledger_desc', 'above_threshold', 'below_threshold']);

function loadSavedLoansSort() {
  try {
    const saved = window.localStorage?.getItem(LOAN_SORT_PREF_KEY);
    if (saved && VALID_LOAN_SORT_VALUES.has(saved)) return saved;
  } catch {}
  return 'ledger_desc';
}

function saveLoansSort(sortValue) {
  try {
    if (VALID_LOAN_SORT_VALUES.has(sortValue)) {
      window.localStorage?.setItem(LOAN_SORT_PREF_KEY, sortValue);
    }
  } catch {}
}

const ui = {
  tab: 'dashboard',
  dashboardWeekOffset: 0,
  dashboardIncomeCategory: 'overall',
  dashboardSelectedBarKey: '',
  customersSearch: '',
  loansSearch: '',
  loansStatusFilter: 'All',
  loansSort: loadSavedLoansSort(),
  settFilterAcct: '',
  settFilterYear: '',
  settFilterMonth: '',
  settFilterWeek: '',
  settFilterDay: '',
  renewalsSearch: '',
  renewalsFilter: 'All',
  analyticsPeriod: 'week',
  analyticsCategory: 'overall',
  analyticsMode: 'monthly',
  analyticsFromKey: '',
  analyticsToKey: '',
  analyticsCustomStart: `${todayIsoDate().slice(0, 7)}-01`,
  analyticsCustomEnd: todayIsoDate(),
  analyticsShowAllPeriods: false,
  analyticsSearch: '',
  analyticsAuditExpanded: false,
  analyticsHistoryExpanded: false,
  inspSubtab: 'packet',
  extInspSearch: '',
  rateForm: makeRateForm(store.settings),
  settingsForm: makeSettingsForm(store.settings),
  settingsDirty: false,
  settingsBanner: null,
  cloudTestMsg: '',
  cloudTestOk: true,
  newHolidayDate: todayIsoDate(),
  newHolidayName: '',
  driveTargetEmail: '',
  desktopClientIdDraft: null,
  desktopClientSecretDraft: '',
  backupMsg: '',
  modal: null
};

async function refreshRatePosterPreview() {
  const token = ++rateRenderToken;
  const r22 = parseFloat(ui.rateForm.rate22) || 0;
  if (r22 <= 0) {
    ui.rateForm.posterDataUrl = '';
    if (ui.tab === 'rates') renderViewOnly();
    return;
  }
  try {
    const url = await generateRatePosterDataUrl({
      date: ui.rateForm.rateDate,
      rate22k: r22,
      agriPct: parseFloat(ui.rateForm.agriPct) || 85,
      nonAgriPct: parseFloat(ui.rateForm.nonAgriPct) || 68,
      nonAgriAbove5lPct: parseFloat(ui.rateForm.nonAgriAbove5lPct) || 65,
      roundingMode: ui.rateForm.rounding
    });
    if (token === rateRenderToken) {
      ui.rateForm.posterDataUrl = url;
      const imgEl = document.querySelector('.poster-preview-img');
      if (imgEl) imgEl.src = url;
      else if (ui.tab === 'rates') renderViewOnly();
    }
  } catch (_) {}
}

async function refreshReminderPreview() {
  const m = ui.modal;
  if (!m || m.type !== 'reminderPoster') return;
  const l = store.loans.find((x) => x.id === m.id);
  if (!l) return;
  const cust = store.customers.find((c) => c.id === l.cid) || { name: 'Borrower', mobile: '' };
  const token = ++remRenderToken;
  try {
    const url = await generateReminderPosterDataUrl({
      loan: l,
      customer: cust,
      settings: store.settings,
      customNotice: m.form.notice,
      showDue: m.form.showDue,
      showGross: m.form.showGross,
      showNett: m.form.showNett,
      showItems: m.form.showItems,
      grossWeight: m.form.grossWeight,
      nettWeight: m.form.nettWeight,
      itemCount: m.form.itemCount,
      referenceNo: m.form.referenceNo,
      fontScale: m.form.fontScale
    });
    if (token === remRenderToken && ui.modal?.type === 'reminderPoster') {
      ui.modal.previewUrl = url;
      const img = document.querySelector('.reminder-preview-img');
      if (img) img.src = url;
      else renderModalOnly();
    }
  } catch (_) {}
}

function captureFocus() {
  const el = document.activeElement;
  if (!el || !el.tagName) return null;
  const selectorAttr = ['data-input', 'data-settings-input', 'data-rate-input', 'data-modal-input', 'data-loan-input', 'data-insp-input', 'data-ext-insp-input', 'data-link-input', 'data-pay-input', 'data-renew-input', 'data-rem-input', 'data-rec-input', 'data-rcp-input']
    .find((a) => el.hasAttribute(a));
  if (!selectorAttr) return null;
  return {
    attr: selectorAttr,
    val: el.getAttribute(selectorAttr),
    start: el.selectionStart,
    end: el.selectionEnd
  };
}

function restoreFocus(info) {
  if (!info) return;
  const target = document.querySelector(`[${info.attr}="${CSS.escape(info.val)}"]`);
  if (target) {
    target.focus();
    if (typeof target.setSelectionRange === 'function') {
      const len = typeof target.value === 'string' ? target.value.length : 0;
      const start = typeof info.start === 'number' ? info.start : len;
      const end = typeof info.end === 'number' ? info.end : start;
      try { target.setSelectionRange(start, end); } catch (_) {}
    }
  }
}

function renderSidebarHtml() {
  const s = store.settings;
  const dueSoonCount = getDerivedCache(store).getActiveRenewalQueue().length;
  const badgeFor = (id) => {
    if (id === 'renewals') return dueSoonCount;
    return 0;
  };
  const renderNavBtn = (item) => {
    const badge = badgeFor(item.id);
    return `
      <button type="button" class="nav-item ${ui.tab === item.id ? 'active' : ''}" data-nav="${item.id}">
        <span class="nav-ico">${item.icon}</span>
        <span class="nav-text">${esc(item.title)}</span>
        ${badge > 0 ? `<span class="nav-badge ${item.id === 'renewals' ? 'warn' : ''}">${badge}</span>` : ''}
      </button>
    `;
  };
  return `
    <div class="sidebar-brand">
      <div class="brand-logo">GD</div>
      <div>
        <div class="brand-name">GoldDesk</div>
        <div class="brand-tag">Gold Appraiser Management</div>
      </div>
    </div>
    <div class="sidebar-divider"></div>
    <nav class="sidebar-nav">
      ${NAV_ITEMS.filter((i) => i.group === 'main').map(renderNavBtn).join('')}
    </nav>
    <div class="sidebar-bottom">
      ${NAV_ITEMS.filter((i) => i.group === 'bottom').map(renderNavBtn).join('')}
      <div class="sidebar-user-card">
        <div class="user-dot ${store.isOnline ? 'online' : 'offline'}"></div>
        <div class="user-meta">
          <div class="fw-semibold text-white text-truncate">${esc(s.appraiser1Name)}</div>
          <div class="text-xs text-slate400 text-truncate">${esc(store.currentUser?.email || 'Local PC Mode')}</div>
        </div>
      </div>
    </div>
  `;
}

function renderTopbarHtml() {
  const st = store.syncStatus;
  let pillCls = 'sync-local';
  let pillText = 'Local Mode';
  if (st.kind === 'syncing') { pillCls = 'sync-syncing'; pillText = 'Syncing...'; }
  else if (st.kind === 'synced') {
    pillCls = 'sync-ok';
    pillText = st.pendingCount > 0 ? `Synced (${st.pendingCount} pending)` : 'Cloud Synced';
  } else if (st.kind === 'error') {
    pillCls = 'sync-err';
    pillText = st.pendingCount > 0 ? `Queued (${st.pendingCount})` : 'Sync Warning';
  }

  return `
    <div class="topbar-left">
      <span class="topbar-branch">${esc(store.settings.branchName)} (${esc(store.settings.branchCode)})</span>
      <span class="topbar-sep">·</span>
      <span class="topbar-hint">Ctrl+1–9 Switch Tab · Esc Close Dialog</span>
    </div>
    <div class="topbar-right">
      <button type="button" class="sync-pill ${pillCls}" data-action="${store.currentUser ? 'sync-now' : 'sign-in'}" title="Click to sync all data immediately">
        <span class="sync-dot"></span>
        <span>${esc(pillText)}</span>
      </button>
      ${store.currentUser ? `
        <button type="button" class="btn btn-outline btn-xs" data-action="sync-now">↻ Sync Now</button>
        <button type="button" class="btn btn-outline btn-xs" data-action="sign-out" title="${esc(store.currentUser.email || '')}">Sign Out</button>
      ` : `
        <button type="button" class="btn btn-primary btn-xs" data-action="sign-in">Sign In with Google</button>
      `}
    </div>
  `;
}

function disableSpellcheckInRoot(root) {
  if (!root || typeof root.querySelectorAll !== 'function') return;
  for (const el of root.querySelectorAll('input, textarea')) {
    el.spellcheck = false;
    el.setAttribute('spellcheck', 'false');
    el.setAttribute('autocorrect', 'off');
  }
}

function renderViewOnly() {
  const focus = captureFocus();
  const root = document.getElementById('view-root');
  if (!root) return;
  const scrollHost = root.closest('.view-container') || root.parentElement;
  const sameTab = lastRenderedTab === ui.tab;
  const prevScrollTop = sameTab && scrollHost ? scrollHost.scrollTop : 0;
  let html = '';
  switch (ui.tab) {
    case 'dashboard': html = renderDashboardView(store, ui); break;
    case 'customers': html = renderCustomersView(store, ui); break;
    case 'loans': html = renderLoansView(store, ui); break;
    case 'inspection': html = renderInspectionView(store, ui); break;
    case 'settlements': html = renderSettlementsView(store, ui); break;
    case 'renewals': html = renderRenewalsView(store, ui); break;
    case 'rates': html = renderRatesView(store, ui); break;
    case 'analytics': html = renderAnalyticsView(store, ui); break;
    case 'settings': html = renderSettingsView(store, ui); break;
    default: html = renderDashboardView(store, ui);
  }
  root.innerHTML = html;
  lastRenderedTab = ui.tab;
  if (scrollHost) {
    scrollHost.scrollTop = sameTab ? prevScrollTop : 0;
  }
  disableSpellcheckInRoot(root);
  restoreFocus(focus);
}

function renderModalOnly() {
  if (!ui.modal && lastModalWasNull) return;
  const focus = captureFocus();
  const modalRoot = document.getElementById('modal-root');
  if (modalRoot) {
    if (!ui.modal) {
      modalRoot.innerHTML = '';
      lastModalWasNull = true;
      return;
    }
    modalRoot.innerHTML = renderActiveModal(store, ui);
    lastModalWasNull = false;
    disableSpellcheckInRoot(modalRoot);
  }
  restoreFocus(focus);
}

function renderToastsOnly() {
  const toastRoot = document.getElementById('toast-root');
  if (!toastRoot) return;
  toastRoot.innerHTML = store.toasts.map((t) => `
    <div class="toast toast-${esc(t.type)}">
      <span>${esc(t.message)}</span>
      <button type="button" class="toast-x" data-action="dismiss-toast" data-id="${esc(t.id)}">✕</button>
    </div>
  `).join('');
}

function renderAll() {
  const sidebar = document.getElementById('sidebar-root');
  const topbar = document.getElementById('topbar-root');
  if (sidebar) {
    const nextSidebarHtml = renderSidebarHtml();
    if (nextSidebarHtml !== lastSidebarHtml) {
      lastSidebarHtml = nextSidebarHtml;
      sidebar.innerHTML = nextSidebarHtml;
    }
  }
  if (topbar) {
    const nextTopbarHtml = renderTopbarHtml();
    if (nextTopbarHtml !== lastTopbarHtml) {
      lastTopbarHtml = nextTopbarHtml;
      topbar.innerHTML = nextTopbarHtml;
    }
  }
  if (store.pendingStartupRateConfirmation && !ui.modal) {
    const candidate = store.pendingStartupRateConfirmation;
    store.pendingStartupRateConfirmation = null;
    ui.modal = { type: 'rateDeviationConfirm', candidate };
  }
  renderViewOnly();
  renderModalOnly();
  renderToastsOnly();
}

function navigateTo(tabId) {
  ui.tab = tabId;
  if (tabId === 'rates') {
    if (!ui.rateForm.dirty) {
      ui.rateForm = makeRateForm(store.settings);
    }
    refreshRatePosterPreview();
  }
  if (tabId === 'settings' && !ui.settingsDirty) {
    ui.settingsForm = makeSettingsForm(store.settings);
  }
  renderAll();
}

// --- Modal Openers ---
function applyCustomerPrefillToLoanForm(form, cust) {
  form.altMobile = cust?.altMobile || '';
  form.bankCustomerId = cust ? (cust.bankCustomerId || cust.ifsc || '') : '';
  form.nominee = cust?.nominee || '';
  form.nomineeRelation = cust?.nomineeRelation || '';
  form.nomineeRelationIsCustom = Boolean(form.nomineeRelation && !isPresetNomineeRelation(form.nomineeRelation));
  form.nomineeAge = cust?.nomineeAge || '';
}

function openCustomerModal(custId = '') {
  const c = custId ? store.customers.find((x) => x.id === custId) : null;
  const rel = c?.nomineeRelation || '';
  ui.modal = {
    type: 'customerForm',
    busy: false,
    error: '',
    pendingPortraitFile: null,
    pendingPortraitPreview: '',
    pendingKycFiles: [],
    pendingKycPreviews: [],
    form: {
      id: c?.id || '',
      name: c?.name || '',
      mobile: c?.mobile || '',
      altMobile: c?.altMobile || '',
      address: c?.address || '',
      aadhaar: c?.aadhaar || '',
      otherId: c?.otherId || '',
      account: c?.account || '',
      bankCustomerId: c?.bankCustomerId || c?.ifsc || '',
      ifsc: '',
      nominee: c?.nominee || '',
      nomineeRelation: rel,
      nomineeRelationIsCustom: Boolean(rel && !isPresetNomineeRelation(rel)),
      nomineeAge: c?.nomineeAge || '',
      photoId: c?.photoId || '',
      kycPhotoIds: [...(c?.kycPhotoIds || [])],
      removePortrait: false,
      removedKycIds: []
    }
  };
  renderModalOnly();
}

function openLoanModal(loanId = '') {
  const l = loanId ? store.loans.find((x) => x.id === loanId) : null;
  const todayStr = todayIsoDate();
  const isNewLoan = !l;
  const initialCid = l?.cid || (store.customers[0]?.id || '');
  const linkedCust = (!isNewLoan && initialCid) ? store.customers.find((c) => c.id === initialCid) : null;
  const rel = l?.nomineeRelation || linkedCust?.nomineeRelation || '';
  ui.modal = {
    type: 'loanForm',
    busy: false,
    error: '',
    pendingGoldFile: null,
    pendingGoldPreview: '',
    pendingAppFile: null,
    pendingAppPreview: '',
    form: {
      id: l?.id || '',
      createNewCust: isNewLoan,
      custSearch: '',
      newCustName: '',
      newCustMobile: '',
      newCustAddress: '',
      newCustAadhaar: '',
      newCustOtherId: '',
      newCustAccount: '',
      cid: initialCid,
      bankCustomerId: l?.bankCustomerId || (linkedCust ? (linkedCust.bankCustomerId || linkedCust.ifsc || '') : ''),
      altMobile: l?.altMobile || linkedCust?.altMobile || '',
      nominee: l?.nominee || linkedCust?.nominee || '',
      nomineeRelation: rel,
      nomineeRelationIsCustom: Boolean(rel && !isPresetNomineeRelation(rel)),
      nomineeAge: l?.nomineeAge || linkedCust?.nomineeAge || '',
      ledger: l?.ledger || '',
      loanAccountNumber: l?.loanAccountNumber || '',
      loanType: isNewLoan ? 'PA' : normalizeLoanType(l?.loanType),
      amount: l ? formatEditableAmount(l.amount) : '',
      charge: l ? formatEditableAmount(l.charge) : '',
      chargeTouched: Boolean(l),
      isBankStaff: Boolean(l?.isBankStaff),
      date: l?.date || todayStr,
      renewal: l?.renewal || addDaysIso(todayStr, 365),
      renewalManuallyEdited: Boolean(l),
      notes: l?.notes || '',
      imageIds: [...(l?.imageIds || [])],
      removedPhotoIds: [],
      createdAt: l?.createdAt || '',
      renewalStatus: l?.renewalStatus || 'Active',
      renewalHistory: l?.renewalHistory || []
    }
  };
  renderModalOnly();
}

function openInspectionModal(inspId = '') {
  const i = inspId ? store.inspections.find((x) => x.id === inspId) : null;
  ui.modal = {
    type: 'inspectionForm',
    error: '',
    form: {
      id: i?.id || '',
      date: i?.date || todayIsoDate(),
      branch: i?.branch || store.settings.branchName || '',
      packets: i ? String(i.packets) : '1',
      rate: i ? String(i.rate) : String(store.settings.packetRate),
      received: i ? String(i.received) : String(store.settings.packetRate),
      createdAt: i?.createdAt || ''
    }
  };
  renderModalOnly();
}

function openExternalInspectionModal(extId = '') {
  const e = extId ? (store.externalInspections || []).find((x) => x.id === extId) : null;
  const todayStr = todayIsoDate();
  ui.modal = {
    type: 'externalInspectionForm',
    error: '',
    form: {
      id: e?.id || '',
      appraiserName: e?.appraiserName || '',
      managerName: e?.managerName || '',
      packets: e ? String(e.packets || 0) : '0',
      dates: e?.dates?.length ? [...e.dates] : [todayStr],
      dateDraft: todayStr,
      notes: e?.notes || '',
      createdAt: e?.createdAt || ''
    }
  };
  renderModalOnly();
}

function openPaymentModal({ acct = 'a2', preset = 0, existingId = '', mode = 'record' }) {
  const existing = existingId ? store.payments.find((p) => p.id === existingId) : null;
  ui.modal = {
    type: 'paymentForm',
    error: '',
    form: {
      id: existing?.id || '',
      mode: existing ? 'correct' : mode,
      acct: existing?.acct || acct,
      date: existing?.date || todayIsoDate(),
      amount: existing ? String(existing.amount) : (preset > 0 ? String(preset) : ''),
      note: existing?.note || '',
      allowAdvance: false
    }
  };
  renderModalOnly();
}

function openRenewModal(loanId) {
  const l = store.loans.find((x) => x.id === loanId);
  if (!l) return;
  const todayStr = todayIsoDate();
  ui.modal = {
    type: 'renewManage',
    id: loanId,
    error: '',
    form: {
      mode: 'renew',
      newLedger: l.ledger ? `${l.ledger}-R` : '',
      newAmount: formatEditableAmount(l.amount || 0),
      newDate: todayStr,
      newRenewalDate: addDaysIso(todayStr, 365),
      newRenewalManuallyEdited: false,
      applyCharge: true,
      notes: ''
    }
  };
  renderModalOnly();
}

function openReminderModal(loanId) {
  const l = store.loans.find((x) => x.id === loanId);
  if (!l) return;
  const rs = store.settings.reminder;
  ui.modal = {
    type: 'reminderPoster',
    id: loanId,
    error: '',
    previewUrl: '',
    form: {
      referenceNo: l.ledger || '',
      grossWeight: '',
      nettWeight: '',
      itemCount: '',
      showDue: rs.due,
      showGross: rs.gross,
      showNett: rs.nett,
      showItems: rs.items,
      fontScale: rs.fontScale || 1,
      notice: (rs.notice && rs.notice.trim()) ? rs.notice : DEFAULT_REMINDER_NOTICE
    }
  };
  renderModalOnly();
  refreshReminderPreview();
}

async function applyFetchedGoldRate(resolved) {
  const effectiveDate = getEffectiveRateDate();
  const keptAgriPct = store.settings.agriPercent > 0 ? store.settings.agriPercent : (resolved.agriPercent || 85);
  const keptNonAgriPct = store.settings.nonAgriPercent > 0 ? store.settings.nonAgriPercent : (resolved.nonAgriPercent || 68);
  const keptNonAgriAbove5lPct = store.settings.nonAgriAbove5lPercent > 0
    ? store.settings.nonAgriAbove5lPercent
    : (resolved.nonAgriAbove5lPercent || 65);
  ui.rateForm.rateDate = effectiveDate;
  ui.rateForm.rate22 = String(Math.round(resolved.rate));
  ui.rateForm.agriPct = String(keptAgriPct);
  ui.rateForm.nonAgriPct = String(keptNonAgriPct);
  ui.rateForm.nonAgriAbove5lPct = String(keptNonAgriAbove5lPct);
  ui.rateForm.sourceVia = resolved.sourceUrl || 'https://digigoldloan.pnb.bank.in/';
  ui.rateForm.fetchedAt = resolved.fetchedAt || new Date().toISOString();
  ui.rateForm.dirty = false;
  ui.rateForm.bannerOk = true;
  ui.rateForm.bannerMsg = `Fetched live 22K Rate ₹${Math.round(resolved.rate)}/gm from ${ui.rateForm.sourceVia}`;
  await store.saveSettings({
    ...store.settings,
    rate: resolved.rate,
    rateSavedFor: effectiveDate,
    rateVia: ui.rateForm.sourceVia,
    rateFetchedAt: ui.rateForm.fetchedAt,
    agriPercent: keptAgriPct,
    nonAgriPercent: keptNonAgriPct,
    nonAgriAbove5lPercent: keptNonAgriAbove5lPct
  });
  await refreshRatePosterPreview();
}

// --- Event Handling ---
async function handleAction(action, targetEl) {
  const id = targetEl.getAttribute('data-id') || '';
  const val = targetEl.getAttribute('data-value') || '';

  switch (action) {
    case 'close-modal':
      ui.modal = null;
      renderModalOnly();
      break;
    case 'dismiss-toast':
      store.dismissToast(id);
      break;
    case 'sign-in':
      ui.settingsDirty = false;
      await store.signInWithGoogle();
      ui.settingsForm = makeSettingsForm(store.settings);
      renderAll();
      break;
    case 'switch-account':
      ui.settingsDirty = false;
      ui.settingsForm.googleDriveAccessToken = '';
      ui.settingsForm.oneDriveAccessToken = '';
      ui.settingsForm.dropboxAccessToken = '';
      await store.switchGoogleAccount();
      ui.settingsForm = makeSettingsForm(store.settings);
      renderAll();
      break;
    case 'sign-out':
      ui.settingsDirty = false;
      ui.settingsForm.googleDriveAccessToken = '';
      ui.settingsForm.oneDriveAccessToken = '';
      ui.settingsForm.dropboxAccessToken = '';
      await store.signOut();
      ui.settingsForm = makeSettingsForm(store.settings);
      renderAll();
      break;
    case 'sync-settings-only':
      ui.settingsDirty = false;
      await store.syncSettingsOnly({ showResultToast: true });
      ui.settingsForm = makeSettingsForm(store.settings);
      renderAll();
      break;
    case 'sync-now':
      await store.syncNow({ forceAdoptAllLocal: true, showResultToast: true });
      if (!ui.settingsDirty) {
        ui.settingsForm = makeSettingsForm(store.settings);
      }
      renderAll();
      break;

    // Dashboard chart nav
    case 'dash-week-prev':
      ui.dashboardWeekOffset -= 1;
      ui.dashboardSelectedBarKey = '';
      renderViewOnly();
      break;
    case 'dash-week-next':
      ui.dashboardWeekOffset += 1;
      ui.dashboardSelectedBarKey = '';
      renderViewOnly();
      break;
    case 'dash-week-reset':
      ui.dashboardWeekOffset = 0;
      ui.dashboardSelectedBarKey = '';
      renderViewOnly();
      break;
    case 'dash-income-category':
      ui.dashboardIncomeCategory = val || 'overall';
      ui.dashboardSelectedBarKey = '';
      renderViewOnly();
      break;

    // Customers
    case 'open-new-customer': openCustomerModal(''); break;
    case 'edit-customer': openCustomerModal(id); break;
    case 'view-customer': ui.modal = { type: 'customerDetail', id }; renderModalOnly(); break;
    case 'delete-customer': ui.modal = { type: 'customerDelete', id }; renderModalOnly(); break;
    case 'confirm-delete-customer': {
      const cascade = targetEl.getAttribute('data-cascade') === 'true';
      ui.modal = null;
      await store.deleteCustomer(id, cascade);
      renderAll();
      break;
    }
    case 'modal-clear-new-portrait':
      if (ui.modal) {
        ui.modal.pendingPortraitFile = null;
        ui.modal.pendingPortraitPreview = '';
        renderModalOnly();
      }
      break;
    case 'modal-remove-existing-portrait':
      if (ui.modal) {
        ui.modal.form.removePortrait = true;
        renderModalOnly();
      }
      break;
    case 'modal-remove-existing-kyc':
      if (ui.modal) {
        ui.modal.form.removedKycIds.push(id);
        renderModalOnly();
      }
      break;
    case 'modal-remove-new-kyc':
      if (ui.modal) {
        const idx = parseInt(targetEl.getAttribute('data-idx'), 10);
        ui.modal.pendingKycFiles.splice(idx, 1);
        ui.modal.pendingKycPreviews.splice(idx, 1);
        renderModalOnly();
      }
      break;
    case 'open-duplicate-customer':
      ui.modal = { type: 'customerDetail', id, linkTargetId: '', linkReason: '' };
      renderModalOnly();
      break;
    case 'cancel-duplicate-confirm':
      if (ui.modal?.resumeModal) {
        ui.modal = ui.modal.resumeModal;
        renderModalOnly();
      }
      break;
    case 'approve-customer-link': {
      const sourceId = targetEl.getAttribute('data-source-id') || '';
      const reason = targetEl.getAttribute('data-reason') || 'Shared information';
      if (sourceId && id) {
        await store.linkCustomers(sourceId, id, reason);
        ui.modal = { type: 'customerDetail', id: sourceId, linkTargetId: '', linkReason: '' };
        renderAll();
      }
      break;
    }
    case 'manual-link-customer': {
      const sourceId = targetEl.getAttribute('data-source-id') || '';
      const targetId = ui.modal?.linkTargetId || '';
      const reason = (ui.modal?.linkReason || '').trim() || 'Manual Link';
      if (!sourceId || !targetId) {
        store.showToast('Select a customer to link first.', 'info');
        break;
      }
      await store.linkCustomers(sourceId, targetId, reason);
      ui.modal = { type: 'customerDetail', id: sourceId, linkTargetId: '', linkReason: '' };
      renderAll();
      break;
    }
    case 'unlink-customer': {
      const sourceId = targetEl.getAttribute('data-source-id') || '';
      if (sourceId && id) {
        await store.unlinkCustomers(sourceId, id);
        ui.modal = { type: 'customerDetail', id: sourceId, linkTargetId: '', linkReason: '' };
        renderAll();
      }
      break;
    }
    case 'submit-customer':
    case 'submit-customer-confirmed': {
      const m = action === 'submit-customer-confirmed' ? ui.modal?.resumeModal : ui.modal;
      if (!m || m.busy) break;
      const errMsg = validateCustomerRequiredFields(m.form);
      if (errMsg) {
        m.error = errMsg;
        ui.modal = m;
        renderModalOnly();
        break;
      }
      if (action === 'submit-customer') {
        const dupMatches = findCustomerDuplicates(m.form, store.customers);
        const mobileNotice = needsPrimaryMobilePopupWarning(m.form.mobile) ? sanitizeText(m.form.mobile, 40) : '';
        if (dupMatches.length > 0 || mobileNotice) {
          ui.modal = {
            type: 'duplicateSaveConfirm',
            saveKind: 'customer',
            matches: dupMatches,
            mobileFormatWarning: mobileNotice,
            resumeModal: m
          };
          renderModalOnly();
          break;
        }
      }
      ui.modal = m;
      m.busy = true;
      m.error = '';
      renderModalOnly();
      try {
        await store.saveCustomer({
          ...m.form,
          name: sanitizeText(m.form.name, 120),
          mobile: sanitizeText(m.form.mobile, 40),
          altMobile: sanitizeText(m.form.altMobile, 80),
          address: sanitizeText(m.form.address, 400, { allowNewlines: true }),
          aadhaar: sanitizeText(m.form.aadhaar, 24),
          otherId: sanitizeText(m.form.otherId, 60).toUpperCase(),
          account: sanitizeText(m.form.account, 40),
          bankCustomerId: sanitizeText(m.form.bankCustomerId, 40).toUpperCase(),
          nominee: sanitizeText(m.form.nominee, 120),
          nomineeRelation: sanitizeText(m.form.nomineeRelation, 60),
          nomineeAge: sanitizeText(m.form.nomineeAge, 10)
        }, {
          newPortraitFile: m.pendingPortraitFile,
          removePortrait: m.form.removePortrait,
          newKycFiles: m.pendingKycFiles,
          removedKycIds: m.form.removedKycIds
        });
        ui.modal = null;
        renderAll();
      } catch (err) {
        m.busy = false;
        m.error = sanitizeErrorMessage(err, 'Failed saving customer.');
        renderModalOnly();
      }
      break;
    }

    // Loans
    case 'loans-status': {
      ui.loansStatusFilter = val;
      const region = document.querySelector('[data-live-region="loans-list"]');
      if (region) {
        document.querySelectorAll('[data-action="loans-status"]').forEach((el) => {
          el.classList.toggle('active', el.getAttribute('data-value') === val);
        });
        region.innerHTML = renderLoansListHtml(store, ui);
      } else {
        renderViewOnly();
      }
      break;
    }
    case 'open-new-loan': openLoanModal(''); break;
    case 'edit-loan': openLoanModal(id); break;
    case 'view-loan': ui.modal = { type: 'loanDetail', id }; renderModalOnly(); break;
    case 'delete-loan': ui.modal = { type: 'loanDelete', id }; renderModalOnly(); break;
    case 'confirm-delete-loan':
      ui.modal = null;
      await store.deleteLoan(id);
      renderAll();
      break;
    case 'loan-cust-mode':
      if (ui.modal) {
        const nextCreateNew = targetEl.getAttribute('data-mode') === 'new';
        ui.modal.form.createNewCust = nextCreateNew;
        if (!ui.modal.form.id) {
          if (nextCreateNew) {
            applyCustomerPrefillToLoanForm(ui.modal.form, null);
          } else {
            const matchedCust = store.customers.find((c) => c.id === ui.modal.form.cid);
            applyCustomerPrefillToLoanForm(ui.modal.form, matchedCust);
          }
        }
        renderModalOnly();
      }
      break;
    case 'loan-select-customer':
      if (ui.modal?.form) {
        ui.modal.form.cid = id;
        if (!ui.modal.form.id) {
          const matchedCust = store.customers.find((c) => c.id === id);
          applyCustomerPrefillToLoanForm(ui.modal.form, matchedCust);
        }
        renderModalOnly();
      }
      break;
    case 'loan-auto-fee':
      if (ui.modal) {
        ui.modal.form.chargeTouched = false;
        ui.modal.form.charge = String(calculateAppraisalFee(parseFloat(ui.modal.form.amount) || 0, store.settings, ui.modal.form.isBankStaff));
        renderModalOnly();
      }
      break;
    case 'loan-set-type':
      if (ui.modal?.form) {
        ui.modal.form.loanType = normalizeLoanType(targetEl.getAttribute('data-value')) || 'PA';
        renderModalOnly();
      }
      break;
    case 'modal-clear-loan-photo':
      if (ui.modal) {
        if (targetEl.getAttribute('data-kind') === 'gold') {
          ui.modal.pendingGoldFile = null;
          ui.modal.pendingGoldPreview = '';
        } else {
          ui.modal.pendingAppFile = null;
          ui.modal.pendingAppPreview = '';
        }
        renderModalOnly();
      }
      break;
    case 'modal-remove-existing-loan-photo':
      if (ui.modal) {
        ui.modal.form.removedPhotoIds.push(id);
        renderModalOnly();
      }
      break;
    case 'submit-loan':
    case 'submit-loan-confirmed': {
      const m = action === 'submit-loan-confirmed' ? ui.modal?.resumeModal : ui.modal;
      if (!m || m.busy) break;
      const f = m.form;
      const loanErr = validateLoanFormValues(f);
      if (loanErr) { m.error = loanErr; ui.modal = m; renderModalOnly(); break; }
      if (action === 'submit-loan') {
        const dupMatches = (f.createNewCust && !f.id)
          ? findCustomerDuplicates({
              mobile: f.newCustMobile,
              aadhaar: f.newCustAadhaar,
              otherId: f.newCustOtherId,
              account: f.newCustAccount,
              bankCustomerId: f.bankCustomerId
            }, store.customers)
          : [];
        const mobileNotice = (f.createNewCust && !f.id && needsPrimaryMobilePopupWarning(f.newCustMobile))
          ? sanitizeText(f.newCustMobile, 40)
          : '';
        const cleanLedger = sanitizeText(f.ledger, 80);
        const ledgerDuplicates = findLedgerDuplicates(cleanLedger, store.loans, f.id);
        if (dupMatches.length > 0 || mobileNotice || ledgerDuplicates.length > 0) {
          ui.modal = {
            type: 'duplicateSaveConfirm',
            saveKind: 'loan',
            matches: dupMatches,
            mobileFormatWarning: mobileNotice,
            ledgerDuplicates,
            ledgerValue: cleanLedger,
            resumeModal: m
          };
          renderModalOnly();
          break;
        }
      }
      const amt = parseFloat(f.amount) || 0;

      ui.modal = m;
      m.busy = true;
      m.error = '';
      renderModalOnly();
      try {
        let resolvedCid = f.cid;
        if (f.createNewCust) {
          const created = await store.saveCustomer({
            name: sanitizeText(f.newCustName, 120),
            mobile: sanitizeText(f.newCustMobile, 40),
            altMobile: sanitizeText(f.altMobile, 80),
            address: sanitizeText(f.newCustAddress, 400, { allowNewlines: true }),
            aadhaar: sanitizeText(f.newCustAadhaar, 24),
            otherId: sanitizeText(f.newCustOtherId, 60).toUpperCase(),
            account: sanitizeText(f.newCustAccount, 40),
            bankCustomerId: sanitizeText(f.bankCustomerId, 40).toUpperCase(),
            nominee: sanitizeText(f.nominee, 120),
            nomineeRelation: sanitizeText(f.nomineeRelation, 60),
            nomineeAge: sanitizeText(f.nomineeAge, 10)
          });
          resolvedCid = created.id;
        }
        const charge = f.isBankStaff ? 0 : (f.chargeTouched ? (parseFloat(f.charge) || 0) : calculateAppraisalFee(amt, store.settings, false));
        await store.saveLoan(
          {
            id: f.id,
            cid: resolvedCid,
            ledger: sanitizeText(f.ledger, 80),
            loanAccountNumber: sanitizeText(f.loanAccountNumber, 60),
            loanType: normalizeLoanType(f.loanType),
            bankCustomerId: sanitizeText(f.bankCustomerId, 40).toUpperCase(),
            altMobile: sanitizeText(f.altMobile, 80),
            nominee: sanitizeText(f.nominee, 120),
            nomineeRelation: sanitizeText(f.nomineeRelation, 60),
            nomineeAge: sanitizeText(f.nomineeAge, 10),
            amount: amt,
            charge,
            isBankStaff: f.isBankStaff,
            date: f.date,
            renewal: f.renewal,
            notes: sanitizeText(f.notes, 1000, { allowNewlines: true }),
            imageIds: f.imageIds,
            createdAt: f.createdAt,
            renewalStatus: f.renewalStatus,
            renewalHistory: f.renewalHistory
          },
          {
            goldPhotoFile: m.pendingGoldFile,
            appPhotoFile: m.pendingAppFile,
            removedPhotoIds: f.removedPhotoIds
          }
        );
        ui.modal = null;
        renderAll();
      } catch (err) {
        m.busy = false;
        m.error = sanitizeErrorMessage(err, 'Failed saving loan.');
        renderModalOnly();
      }
      break;
    }

    // Inspections
    case 'insp-subtab':
      ui.inspSubtab = val === 'external' ? 'external' : 'packet';
      renderViewOnly();
      break;
    case 'open-new-ext-insp': openExternalInspectionModal(''); break;
    case 'edit-ext-insp': openExternalInspectionModal(id); break;
    case 'delete-ext-insp':
      ui.modal = { type: 'externalInspectionDelete', id };
      renderModalOnly();
      break;
    case 'confirm-delete-ext-insp':
      ui.modal = null;
      await store.deleteExternalInspection(id);
      renderAll();
      break;
    case 'ext-insp-add-date': {
      const f = ui.modal?.form;
      if (ui.modal?.type === 'externalInspectionForm' && f) {
        const dt = (f.dateDraft || '').trim();
        if (!isValidIsoDate(dt)) {
          ui.modal.error = 'Select a valid inspection date first.';
          renderModalOnly();
          break;
        }
        if (!f.dates.includes(dt)) {
          f.dates = [...f.dates, dt].sort();
        }
        ui.modal.error = '';
        renderModalOnly();
      }
      break;
    }
    case 'ext-insp-remove-date': {
      const f = ui.modal?.form;
      if (ui.modal?.type === 'externalInspectionForm' && f) {
        f.dates = f.dates.filter((d) => d !== val);
        renderModalOnly();
      }
      break;
    }
    case 'submit-ext-insp': {
      const m = ui.modal;
      const f = m?.form;
      if (!f) break;
      const extErr = validateExternalInspectionFormValues(f);
      if (extErr) { m.error = extErr; renderModalOnly(); break; }
      await store.saveExternalInspection({
        id: f.id,
        appraiserName: sanitizeText(f.appraiserName, 160),
        managerName: sanitizeText(f.managerName, 160),
        packets: parseInt(f.packets, 10) || 0,
        dates: f.dates,
        notes: sanitizeText(f.notes, 1000, { allowNewlines: true }),
        createdAt: f.createdAt
      });
      ui.modal = null;
      renderAll();
      break;
    }
    case 'open-new-inspection': openInspectionModal(''); break;
    case 'edit-inspection': openInspectionModal(id); break;
    case 'delete-inspection': await store.deleteInspection(id); renderAll(); break;
    case 'toggle-inspection-status': {
      const targetInsp = store.inspections.find((x) => x.id === id);
      if (!targetInsp) break;
      const chg = Number(targetInsp.charge) || 0;
      const rec = Number(targetInsp.received) || 0;
      const nextReceived = (rec >= chg && chg > 0) ? 0 : chg;
      await store.saveInspection({ ...targetInsp, received: nextReceived });
      renderAll();
      break;
    }
    case 'insp-mode-received':
    case 'insp-mode-receivable': {
      if (ui.modal?.type === 'inspectionForm' && ui.modal.form) {
        const f = ui.modal.form;
        const charge = (parseInt(f.packets, 10) || 0) * (parseFloat(f.rate) || 0);
        f.received = action === 'insp-mode-received' ? String(charge) : '0';
        renderModalOnly();
      }
      break;
    }
    case 'submit-inspection': {
      const m = ui.modal;
      const f = m?.form;
      if (!f) break;
      const inspErr = validateInspectionFormValues(f);
      if (inspErr) { m.error = inspErr; renderModalOnly(); break; }
      await store.saveInspection({
        id: f.id,
        date: f.date,
        branch: sanitizeText(f.branch, 120),
        packets: parseInt(f.packets, 10) || 0,
        rate: parseFloat(f.rate) || 0,
        received: parseFloat(f.received) || 0,
        createdAt: f.createdAt
      });
      ui.modal = null;
      renderAll();
      break;
    }

    // Settlements
    case 'sett-filter-acct':
      ui.settFilterAcct = val; ui.settFilterYear = ''; ui.settFilterMonth = ''; ui.settFilterWeek = ''; ui.settFilterDay = '';
      renderViewOnly();
      break;
    case 'sett-filter-year':
      ui.settFilterYear = val; ui.settFilterMonth = ''; ui.settFilterWeek = ''; ui.settFilterDay = '';
      renderViewOnly();
      break;
    case 'sett-filter-month':
      ui.settFilterMonth = val; ui.settFilterWeek = ''; ui.settFilterDay = '';
      renderViewOnly();
      break;
    case 'sett-filter-week':
      ui.settFilterWeek = val; ui.settFilterDay = '';
      renderViewOnly();
      break;
    case 'sett-filter-day':
      ui.settFilterDay = val;
      renderViewOnly();
      break;
    case 'open-payment': {
      const acct = targetEl.getAttribute('data-acct') || 'a2';
      const preset = parseFloat(targetEl.getAttribute('data-preset')) || 0;
      const mode = targetEl.getAttribute('data-pay-mode') || (preset > 0 ? 'settle' : 'record');
      openPaymentModal({ acct, preset, mode });
      break;
    }
    case 'payment-correct':
      openPaymentModal({ existingId: id });
      break;
    case 'payment-log':
      ui.modal = { type: 'paymentAudit', id };
      renderModalOnly();
      break;
    case 'payment-reverse':
      ui.modal = { type: 'paymentReverse', id };
      renderModalOnly();
      break;
    case 'confirm-reverse-payment':
      ui.modal = null;
      await store.reversePayment(id);
      renderAll();
      break;
    case 'pay-select-acct':
      if (ui.modal?.form && !ui.modal.form.id) {
        const nextAcct = targetEl.getAttribute('data-acct') || 'a2';
        ui.modal.form.acct = nextAcct;
        if (ui.modal.form.mode === 'settle') {
          const curSummary = calculateSettlements(store.loans, store.payments, store.settings, store.receivables);
          const nextBal = nextAcct === 'a2' ? curSummary.a2 : curSummary.helper;
          ui.modal.form.amount = nextBal.pending > 0 ? String(nextBal.pending) : '';
        }
        ui.modal.error = '';
        renderModalOnly();
      }
      break;
    case 'submit-payment': {
      const m = ui.modal;
      if (!m) break;
      const f = m.form;
      if (!isValidIsoDate(f.date)) { m.error = 'Enter a valid payment date.'; renderModalOnly(); break; }
      if (!validatePositiveAmount(f.amount)) { m.error = 'Enter a valid payment amount greater than 0.'; renderModalOnly(); break; }
      const amt = parseFloat(f.amount);
      const curSummary = calculateSettlements(store.loans, store.payments, store.settings, store.receivables);
      const acctBal = f.acct === 'a2' ? curSummary.a2 : curSummary.helper;
      const prevAmt = f.id ? (store.payments.find((p) => p.id === f.id)?.amount || 0) : 0;
      const maxAllowed = roundTwoDecimals(acctBal.pending + prevAmt);
      if (!f.allowAdvance && amt > maxAllowed + 0.01) {
        m.error = `Amount exceeds pending balance (${formatInr(maxAllowed)}). Check "Allow more than pending (Advance)" to record advance.`;
        renderModalOnly();
        break;
      }
      if (f.allowAdvance && !sanitizeText(f.note, 200)) {
        m.error = 'Please enter an explanatory note for advance payment.';
        renderModalOnly();
        break;
      }
      await store.recordPayment({
        id: f.id,
        acct: f.acct,
        date: f.date,
        amount: amt,
        note: sanitizeText(f.note, 300)
      });
      ui.modal = null;
      renderAll();
      break;
    }

    // Renewals & Reminder Notice
    case 'renewals-filter': {
      ui.renewalsFilter = val;
      const region = document.querySelector('[data-live-region="renewals-list"]');
      if (region) {
        document.querySelectorAll('[data-action="renewals-filter"]').forEach((el) => {
          el.classList.toggle('active', el.getAttribute('data-value') === val);
        });
        region.innerHTML = renderRenewalsListHtml(store, ui);
      } else {
        renderViewOnly();
      }
      break;
    }
    case 'open-renew-loan': openRenewModal(id); break;
    case 'renew-mode':
      if (ui.modal) { ui.modal.form.mode = targetEl.getAttribute('data-mode'); ui.modal.error = ''; renderModalOnly(); }
      break;
    case 'submit-renew':
    case 'submit-renew-confirmed': {
      const m = action === 'submit-renew-confirmed' ? ui.modal?.resumeModal : ui.modal;
      if (!m) break;
      const f = m.form;
      const renewErr = validateRenewFormValues(f);
      if (renewErr) { m.error = renewErr; ui.modal = m; renderModalOnly(); break; }
      if (action === 'submit-renew' && f.mode === 'renew') {
        const cleanLedger = sanitizeText(f.newLedger, 80);
        const ledgerDuplicates = findLedgerDuplicates(cleanLedger, store.loans);
        if (ledgerDuplicates.length > 0) {
          ui.modal = {
            type: 'duplicateSaveConfirm',
            saveKind: 'renew',
            matches: [],
            mobileFormatWarning: '',
            ledgerDuplicates,
            ledgerValue: cleanLedger,
            resumeModal: m
          };
          renderModalOnly();
          break;
        }
      }
      if (f.mode === 'renew') {
        const amt = parseFloat(f.newAmount);
        await store.renewLoan(m.id, {
          newLedger: sanitizeText(f.newLedger, 80),
          newAmount: amt,
          newDate: f.newDate,
          newRenewalDate: f.newRenewalDate,
          applyCharge: f.applyCharge,
          notes: sanitizeText(f.notes, 1000, { allowNewlines: true })
        });
      } else {
        await store.closeLoan(m.id, sanitizeText(f.notes, 1000, { allowNewlines: true }));
      }
      ui.modal = null;
      renderAll();
      break;
    }
    case 'open-reminder': openReminderModal(id); break;
    case 'rem-scale':
      if (ui.modal?.type === 'reminderPoster') {
        ui.modal.form.fontScale = parseFloat(val) || 1;
        renderModalOnly();
        refreshReminderPreview();
      }
      break;
    case 'rem-reset-notice':
      if (ui.modal?.type === 'reminderPoster') {
        ui.modal.form.notice = DEFAULT_REMINDER_NOTICE;
        renderModalOnly();
        refreshReminderPreview();
      }
      break;
    case 'rem-save-default':
      if (ui.modal?.type === 'reminderPoster') {
        const f = ui.modal.form;
        const remErr = validateReminderFormValues(f);
        if (remErr) { ui.modal.error = remErr; renderModalOnly(); break; }
        ui.modal.error = '';
        await store.saveSettings({
          ...store.settings,
          reminder: {
            gross: f.showGross,
            nett: f.showNett,
            items: f.showItems,
            due: f.showDue,
            fontScale: f.fontScale,
            notice: sanitizeText(f.notice, 2000, { allowNewlines: true })
          }
        });
      }
      break;
    case 'rem-download':
      if (ui.modal?.type === 'reminderPoster') {
        const remErr = validateReminderFormValues(ui.modal.form);
        if (remErr) { ui.modal.error = remErr; renderModalOnly(); break; }
        if (ui.modal?.previewUrl) {
          const l = store.loans.find((x) => x.id === ui.modal.id);
          await savePngDataUrl(ui.modal.previewUrl, `GoldDesk_Reminder_${(l?.ledger || 'Loan').replace(/[^a-zA-Z0-9_-]/g, '_')}.png`, store);
        }
      }
      break;
    case 'rem-copy':
      if (ui.modal?.type === 'reminderPoster') {
        const remErr = validateReminderFormValues(ui.modal.form);
        if (remErr) { ui.modal.error = remErr; renderModalOnly(); break; }
        if (ui.modal?.previewUrl) await copyPngToClipboard(ui.modal.previewUrl, store);
      }
      break;
    case 'rem-whatsapp':
      if (ui.modal?.type === 'reminderPoster') {
        const remErr = validateReminderFormValues(ui.modal.form);
        if (remErr) { ui.modal.error = remErr; renderModalOnly(); break; }
        const l = store.loans.find((x) => x.id === ui.modal.id);
        const c = store.customers.find((x) => x.id === l?.cid);
        if (ui.modal.previewUrl) await copyPngToClipboard(ui.modal.previewUrl, store);
        if (c?.mobile) openWhatsAppChat(c.mobile, '', store);
      }
      break;

    // Gold Rate Card
    case 'rate-fetch': {
      const customUrl = sanitizeText(store.settings.rateProxy || '', 512);
      if (customUrl && !isAllowedGoldRateUrl(customUrl)) {
        ui.rateForm.bannerOk = false;
        ui.rateForm.bannerMsg = 'Custom gold rate URL must use HTTPS on digigoldloan.pnb.bank.in.';
        renderViewOnly();
        break;
      }
      ui.rateForm.loading = true;
      ui.rateForm.bannerMsg = 'Fetching live 22K gold rate from PNB...';
      ui.rateForm.bannerOk = true;
      renderViewOnly();
      const res = await fetchLiveGoldRate(customUrl);
      const resolved = resolveWithLastKnownFallback(res, store.settings);
      ui.rateForm.loading = false;
      if (!resolved.ok) {
        ui.rateForm.bannerOk = false;
        ui.rateForm.bannerMsg = sanitizeErrorMessage(resolved.error, 'Official PNB gold rate could not be reached.');
      } else if (resolved.isFallback) {
        ui.rateForm.sourceVia = resolved.sourceUrl || 'Last known saved rate';
        ui.rateForm.fetchedAt = resolved.fetchedAt || ui.rateForm.fetchedAt;
        ui.rateForm.rate22 = String(Math.round(resolved.rate));
        ui.rateForm.bannerOk = false;
        ui.rateForm.bannerMsg = `Live PNB rate unavailable — keeping last known rate (₹${Math.round(resolved.rate)}/gm).`;
        await refreshRatePosterPreview();
      } else if (resolved.requiresConfirmation) {
        ui.rateForm.bannerOk = false;
        ui.rateForm.bannerMsg = `Fetched rate ₹${Math.round(resolved.rate)}/gm differs by >10% from last saved rate. Confirm in the dialog to apply.`;
        ui.modal = { type: 'rateDeviationConfirm', candidate: resolved };
        renderAll();
        break;
      } else {
        await applyFetchedGoldRate(resolved);
      }
      renderViewOnly();
      break;
    }
    case 'confirm-rate-deviation': {
      const candidate = ui.modal?.candidate;
      ui.modal = null;
      if (candidate) {
        await applyFetchedGoldRate(candidate);
      }
      renderAll();
      break;
    }
    case 'dismiss-rate-deviation':
      ui.modal = null;
      ui.rateForm.bannerOk = false;
      ui.rateForm.bannerMsg = 'Kept previous saved 22K gold rate.';
      renderAll();
      break;
    case 'rate-rounding': {
      ui.rateForm.rounding = val;
      ui.rateForm.dirty = true;
      const rawR = parseFloat(ui.rateForm.rate22) || 0;
      const roundedR = rawR > 0 ? roundByMode(rawR, val) : store.settings.rate;
      if (roundedR > 0) ui.rateForm.rate22 = String(roundedR);
      refreshRatePosterPreview();
      renderViewOnly();
      break;
    }
    case 'rate-save': {
      const rateErr = validateRateFormValues(ui.rateForm);
      if (rateErr) {
        ui.rateForm.bannerOk = false;
        ui.rateForm.bannerMsg = rateErr;
        renderViewOnly();
        break;
      }
      const r22 = parseFloat(ui.rateForm.rate22);
      const agriPct = parseFloat(ui.rateForm.agriPct) || 85;
      const nonAgriPct = parseFloat(ui.rateForm.nonAgriPct) || 68;
      const nonAgriAbove5lPct = parseFloat(ui.rateForm.nonAgriAbove5lPct) || 65;
      ui.rateForm.sourceVia = ui.rateForm.sourceVia || 'Manual entry';
      await store.saveSettings({
        ...store.settings,
        rate: r22,
        rateSavedFor: ui.rateForm.rateDate,
        agriPercent: agriPct,
        nonAgriPercent: nonAgriPct,
        nonAgriAbove5lPercent: nonAgriAbove5lPct,
        rateRounding: ui.rateForm.rounding,
        rateVia: ui.rateForm.sourceVia
      });
      ui.rateForm.dirty = false;
      await refreshRatePosterPreview();
      ui.rateForm.bannerOk = true;
      ui.rateForm.bannerMsg = `Saved rate settings for ${formatDateDisplay(ui.rateForm.rateDate)}`;
      store.showToast('Gold rate settings saved!', 'success');
      renderViewOnly();
      break;
    }
    case 'rate-generate': {
      const rateErr = validateRateFormValues(ui.rateForm);
      if (rateErr) {
        ui.rateForm.bannerOk = false;
        ui.rateForm.bannerMsg = rateErr;
        renderViewOnly();
        break;
      }
      const r22 = parseFloat(ui.rateForm.rate22);
      const agriPct = parseFloat(ui.rateForm.agriPct) || 85;
      const nonAgriPct = parseFloat(ui.rateForm.nonAgriPct) || 68;
      const nonAgriAbove5lPct = parseFloat(ui.rateForm.nonAgriAbove5lPct) || 65;
      ui.rateForm.sourceVia = ui.rateForm.sourceVia || 'Manual entry';
      await store.saveSettings({
        ...store.settings,
        rate: r22,
        rateSavedFor: ui.rateForm.rateDate,
        agriPercent: agriPct,
        nonAgriPercent: nonAgriPct,
        nonAgriAbove5lPercent: nonAgriAbove5lPct,
        rateRounding: ui.rateForm.rounding,
        rateVia: ui.rateForm.sourceVia
      });
      ui.rateForm.dirty = false;
      await refreshRatePosterPreview();
      ui.rateForm.bannerOk = true;
      ui.rateForm.bannerMsg = `Saved & generated poster for ${formatDateDisplay(ui.rateForm.rateDate)}`;
      renderViewOnly();
      break;
    }
    case 'rate-download':
      if (ui.rateForm.posterDataUrl) {
        await savePngDataUrl(ui.rateForm.posterDataUrl, `PNB_GoldRate_${ui.rateForm.rateDate}.png`, store);
      }
      break;
    case 'rate-copy':
      if (ui.rateForm.posterDataUrl) await copyPngToClipboard(ui.rateForm.posterDataUrl, store);
      break;
    case 'rate-whatsapp':
      if (ui.rateForm.posterDataUrl) await copyPngToClipboard(ui.rateForm.posterDataUrl, store);
      if (store.settings.rateWhatsapp) {
        openWhatsAppChat(store.settings.rateWhatsapp, '', store);
      } else {
        store.showToast('Set Gold Rate WhatsApp number or group invite link in Settings first.', 'info');
      }
      break;

    // Analytics & Receivables
    case 'analytics-category':
      ui.analyticsCategory = val || 'overall';
      renderViewOnly();
      break;
    case 'analytics-mode':
      ui.analyticsMode = val || 'monthly';
      ui.analyticsFromKey = '';
      ui.analyticsToKey = '';
      ui.analyticsShowAllPeriods = false;
      if (ui.analyticsMode === 'custom') {
        if (!ui.analyticsCustomStart) ui.analyticsCustomStart = `${todayIsoDate().slice(0, 7)}-01`;
        if (!ui.analyticsCustomEnd) ui.analyticsCustomEnd = todayIsoDate();
      }
      renderViewOnly();
      break;
    case 'analytics-custom-preset': {
      const today = todayIsoDate();
      ui.analyticsMode = 'custom';
      ui.analyticsCustomEnd = today;
      if (val === 'month') {
        ui.analyticsCustomStart = `${today.slice(0, 7)}-01`;
      } else {
        const daysBack = Math.max(0, parseInt(val || '6', 10) || 6);
        ui.analyticsCustomStart = addDaysIso(today, -daysBack);
      }
      ui.analyticsShowAllPeriods = false;
      renderViewOnly();
      break;
    }
    case 'toggle-analytics-periods':
      ui.analyticsShowAllPeriods = !ui.analyticsShowAllPeriods;
      renderViewOnly();
      break;
    case 'analytics-drilldown': {
      const key = targetEl.getAttribute('data-key') || '';
      const adv = calculateAdvancedAnalytics({
        category: ui.analyticsCategory || 'overall',
        mode: ui.analyticsMode || 'monthly',
        fromKey: ui.analyticsFromKey || '',
        toKey: ui.analyticsToKey || '',
        customStartDate: ui.analyticsCustomStart || '',
        customEndDate: ui.analyticsCustomEnd || '',
        loans: store.loans,
        inspections: store.inspections,
        payments: store.payments,
        receivables: store.receivables,
        customers: store.customers,
        settings: store.settings,
        today: new Date()
      });
      const opt = adv.options.find((o) => o.key === key);
      if (opt) {
        ui.modal = { type: 'analyticsDrillDown', category: ui.analyticsCategory || 'overall', option: opt };
        renderModalOnly();
      }
      break;
    }
    case 'toggle-analytics-history': ui.analyticsHistoryExpanded = !ui.analyticsHistoryExpanded; renderViewOnly(); break;
    case 'toggle-analytics-audit': ui.analyticsAuditExpanded = !ui.analyticsAuditExpanded; renderViewOnly(); break;
    case 'open-add-receivable':
      ui.modal = { type: 'receivableForm', error: '', form: { sourceDate: todayIsoDate(), amount: '', description: '' } };
      renderModalOnly();
      break;
    case 'submit-receivable': {
      const m = ui.modal;
      if (!m) break;
      const recErr = validateReceivableFormValues(m.form);
      if (recErr) {
        m.error = recErr;
        renderModalOnly();
        break;
      }
      await store.saveReceivable({
        sourceDate: m.form.sourceDate,
        amount: parseFloat(m.form.amount),
        description: sanitizeText(m.form.description, 200)
      });
      ui.modal = null;
      renderAll();
      break;
    }
    case 'open-rec-receipt': {
      const rec = store.receivables.find((r) => r.id === id);
      if (!rec) break;
      const due = Math.max(0, roundTwoDecimals(rec.amount - rec.paid));
      ui.modal = { type: 'receivableReceipt', id, error: '', form: { date: todayIsoDate(), amount: String(due), reference: '' } };
      renderModalOnly();
      break;
    }
    case 'submit-rec-receipt': {
      const m = ui.modal;
      if (!m) break;
      if (!isValidIsoDate(m.form.date)) {
        m.error = 'Enter a valid receipt date.';
        renderModalOnly();
        break;
      }
      if (!validatePositiveAmount(m.form.amount)) {
        m.error = 'Enter a valid receipt amount greater than 0.';
        renderModalOnly();
        break;
      }
      await store.recordReceivableReceipt(m.id, {
        amount: parseFloat(m.form.amount),
        date: m.form.date,
        reference: sanitizeText(m.form.reference, 200)
      });
      ui.modal = null;
      renderAll();
      break;
    }

    // Settings
    case 'save-all-settings': {
      const f = ui.settingsForm;
      const validationErr = validateSettingsFormValues(f);
      if (validationErr) {
        ui.settingsBanner = { ok: false, text: validationErr };
        renderViewOnly();
        break;
      }
      const s1 = numOr(f.split1, 0);
      const s2 = numOr(f.split2, 0);
      const sH = numOr(f.splitHelper, 0);
      const gToken = f.googleDriveAccessToken.trim();
      const oToken = f.oneDriveAccessToken.trim();
      const dToken = f.dropboxAccessToken.trim();
      store.setVolatileCloudTokens({
        googleDriveAccessToken: gToken,
        oneDriveAccessToken: oToken,
        dropboxAccessToken: dToken
      });
      await store.saveSettings({
        ...store.settings,
        appraiser1Name: f.appraiser1Name.trim(),
        appraiser2Name: f.appraiser2Name.trim(),
        helperName: f.helperName.trim(),
        split1: s1,
        split2: s2,
        splitHelper: sH,
        bankMode: f.bankMode,
        bankShareValue: numOr(f.bankShareValue, 0),
        feeMode: f.feeMode,
        feeStandard: numOr(f.feeStandard, 500),
        feeHigh: numOr(f.feeHigh, 1000),
        feeThreshold: numOr(f.feeThreshold, 500000),
        feePercent: numOr(f.feePercent, 0.2),
        feeMin: numOr(f.feeMin, 0),
        feeMax: numOr(f.feeMax, 0),
        packetRate: Math.max(0, numOr(f.packetRate, 100)),
        reminderDays: Math.min(365, Math.max(0, Math.trunc(numOr(f.reminderDays, 10)))),
        rateWhatsapp: f.rateWhatsapp.trim(),
        rateProxy: f.rateProxy.trim(),
        branchName: f.branchName.trim(),
        branchCode: f.branchCode.trim(),
        cloudStorage: {
          ...store.settings.cloudStorage,
          googleDriveAccessToken: '',
          oneDriveEnabled: Boolean(oToken),
          oneDriveAccessToken: '',
          dropboxEnabled: Boolean(dToken),
          dropboxAccessToken: ''
        }
      });
      ui.settingsDirty = false;
      ui.settingsBanner = {
        ok: true,
        text: store.settingsSyncStatus?.kind === 'synced'
          ? `Settings saved and synchronized with ${store.currentUser?.email || 'your Google account'}.`
          : store.currentUser
            ? 'Settings saved locally to encrypted PC vault (queued for cloud sync when online).'
            : 'Settings saved locally to encrypted PC vault. Sign in with Google to sync across devices.'
      };
      renderAll();
      break;
    }
    case 'drive-set-email':
      ui.driveTargetEmail = val;
      renderViewOnly();
      break;

    case 'drive-save-oauth': {
      const clientId = (ui.desktopClientIdDraft !== null && ui.desktopClientIdDraft !== undefined)
        ? ui.desktopClientIdDraft
        : (store.driveOfflineStatus?.clientId || '');
      const clientSecret = ui.desktopClientSecretDraft || '';
      const res = await store.saveDesktopOAuthConfig(clientId, clientSecret);
      ui.cloudTestOk = res.ok;
      ui.cloudTestMsg = res.message;
      if (res.ok) {
        ui.desktopClientIdDraft = null;
        ui.desktopClientSecretDraft = '';
      }
      renderViewOnly();
      break;
    }
    case 'drive-clear-oauth': {
      const res = await store.clearDesktopOAuthConfig();
      ui.desktopClientIdDraft = '';
      ui.desktopClientSecretDraft = '';
      ui.cloudTestOk = Boolean(res.ok);
      ui.cloudTestMsg = res.ok ? 'Cleared saved Desktop OAuth client credentials.' : 'Could not clear saved Desktop OAuth credentials.';
      renderViewOnly();
      break;
    }
    case 'drive-connect': {
      ui.cloudTestMsg = 'Opened Google Drive authorization in your default browser — approve access there to return to GoldDesk.';
      ui.cloudTestOk = true;
      renderViewOnly();
      const targetHint = ui.driveTargetEmail || store.settings.cloudStorage?.googleDriveAccountEmail || '';
      const res = await store.connectGoogleDrive(targetHint, false);
      ui.cloudTestOk = res.ok;
      const permSuffix = res.hasRefreshToken ? ' · Permanent offline login active' : '';
      ui.cloudTestMsg = res.ok
        ? (res.uploadedCount > 0
            ? `Google Drive connected: ${res.displayName}${res.email ? ` (${res.email})` : ''}${permSuffix} · Uploaded ${res.uploadedCount} pending file(s).`
            : `Google Drive connected: ${res.displayName}${res.email ? ` (${res.email})` : ''}${permSuffix}`)
        : res.message;
      renderViewOnly();
      break;
    }
    case 'drive-switch': {
      ui.cloudTestMsg = 'Choose your Google Drive account in your default browser and approve access to switch.';
      ui.cloudTestOk = true;
      renderViewOnly();
      const res = await store.switchGoogleDriveAccount();
      ui.cloudTestOk = res.ok;
      const permSuffix = res.hasRefreshToken ? ' · Permanent offline login active' : '';
      ui.cloudTestMsg = res.ok
        ? (res.uploadedCount > 0
            ? `Switched Google Drive to: ${res.displayName}${res.email ? ` (${res.email})` : ''}${permSuffix} · Uploaded ${res.uploadedCount} pending file(s).`
            : `Switched Google Drive to: ${res.displayName}${res.email ? ` (${res.email})` : ''}${permSuffix}`)
        : res.message;
      renderViewOnly();
      break;
    }
    case 'drive-disconnect':
      await store.disconnectGoogleDrive();
      ui.settingsForm.googleDriveAccessToken = '';
      ui.driveTargetEmail = '';
      ui.cloudTestOk = true;
      ui.cloudTestMsg = 'Google Drive disconnected.';
      renderAll();
      break;
    case 'drive-sync-pending': {
      const res = await store.syncPendingPhotosToGoogleDrive({ interactiveIfNeeded: true });
      ui.cloudTestOk = res.uploaded > 0 || res.total === 0;
      ui.cloudTestMsg = res.total === 0
        ? 'All photos and KYC PDFs are already stored in Google Drive.'
        : `Uploaded ${res.uploaded} of ${res.total} pending file(s) to Google Drive.`;
      renderViewOnly();
      break;
    }
    case 'test-cloud': {
      const provider = targetEl.getAttribute('data-provider');
      const token = provider === 'gdrive'
        ? ui.settingsForm.googleDriveAccessToken
        : (provider === 'onedrive' ? ui.settingsForm.oneDriveAccessToken : ui.settingsForm.dropboxAccessToken);
      const res = await store.testCloudStorageConnection(provider, token);
      ui.cloudTestOk = res.ok;
      ui.cloudTestMsg = res.message;
      renderViewOnly();
      break;
    }
    case 'add-holiday': {
      const hName = sanitizeText(ui.newHolidayName, 80);
      if (!isValidIsoDate(ui.newHolidayDate) || !hName) {
        store.showToast('Enter a valid holiday date and name.', 'error');
        break;
      }
      await store.saveHoliday(ui.newHolidayDate, hName);
      ui.newHolidayName = '';
      renderViewOnly();
      break;
    }
    case 'delete-holiday':
      await store.deleteHoliday(id);
      renderViewOnly();
      break;
    case 'export-backup': {
      const json = store.exportBackupJson();
      await saveJsonText(json, `GoldDesk_Backup_${todayIsoDate()}.json`, store);
      break;
    }

    // Lightbox & Media
    case 'open-lightbox': {
      const ph = store.photos.find((p) => p.id === id);
      const needsHydrate = Boolean(ph && (!ph.dataUrl || !ph.dataUrl.includes('base64,')) && ph.cloudUrl);
      ui.modal = { type: 'lightbox', id, loading: needsHydrate, error: '' };
      renderModalOnly();
      if (needsHydrate) {
        const res = await store.loadDrivePhoto(id);
        if (ui.modal?.type === 'lightbox' && ui.modal.id === id) {
          ui.modal.loading = false;
          ui.modal.error = res.ok ? '' : sanitizeErrorMessage(res.error, 'Could not load image from Google Drive.');
          renderModalOnly();
        }
      }
      break;
    }
    case 'load-drive-photo': {
      if (ui.modal?.type === 'lightbox' && ui.modal.id === id) {
        ui.modal.loading = true;
        ui.modal.error = '';
        renderModalOnly();
      }
      const res = await store.loadDrivePhoto(id);
      if (ui.modal?.type === 'lightbox' && ui.modal.id === id) {
        ui.modal.loading = false;
        ui.modal.error = res.ok ? '' : sanitizeErrorMessage(res.error, 'Could not load image from Google Drive.');
      } else if (!res.ok && res.error) {
        store.showToast(sanitizeErrorMessage(res.error, 'Could not load image from Google Drive.'), 'info');
      }
      renderAll();
      break;
    }
    case 'open-drive-link': {
      const ph = store.photos.find((p) => p.id === id);
      if (ph?.cloudUrl) {
        openAllowlistedExternalUrl(ph.cloudUrl, store);
      }
      break;
    }
    case 'open-pdf': {
      const ph = store.photos.find((p) => p.id === id);
      await openPdfAttachment(ph, store);
      break;
    }
    case 'lightbox-save': {
      const ph = store.photos.find((p) => p.id === id);
      if (ph?.dataUrl) await savePngDataUrl(ph.dataUrl, ph.filename || `${ph.id}.jpg`, store);
      break;
    }
    case 'lightbox-copy': {
      const ph = store.photos.find((p) => p.id === id);
      if (ph?.dataUrl) await copyPngToClipboard(ph.dataUrl, store);
      break;
    }
  }
}

document.addEventListener('click', (e) => {
  if (e.target.hasAttribute('data-backdrop')) {
    ui.modal = null;
    renderModalOnly();
    return;
  }

  const barEl = e.target.closest('[data-bar-kind]');
  if (barEl) {
    if (barEl.getAttribute('data-bar-kind') === 'dash') {
      const k = barEl.getAttribute('data-bar-key');
      ui.dashboardSelectedBarKey = ui.dashboardSelectedBarKey === k ? '' : k;
      renderViewOnly();
    }
    return;
  }

  const actionEl = e.target.closest('[data-action]');
  if (actionEl) {
    e.stopPropagation();
    handleAction(actionEl.getAttribute('data-action'), actionEl);
    return;
  }

  const navEl = e.target.closest('[data-nav]');
  if (navEl) {
    navigateTo(navEl.getAttribute('data-nav'));
    return;
  }
});

const EXCLUDE_CAPS_KEYS = new Set([
  'mobile', 'altMobile', 'newCustMobile', 'aadhaar', 'newCustAadhaar',
  'account', 'newCustAccount', 'loanAccountNumber', 'amount', 'newAmount',
  'charge', 'received', 'packets', 'rate', 'rate22', 'agriPct', 'nonAgriPct', 'nonAgriAbove5lPct',
  'split1', 'split2', 'splitHelper', 'bankShareValue', 'feeStandard', 'feeHigh',
  'feeThreshold', 'feePercent', 'feeMin', 'feeMax', 'packetRate', 'reminderDays',
  'rateWhatsapp', 'rateProxy', 'googleDriveAccessToken', 'oneDriveAccessToken',
  'dropboxAccessToken', 'drive-target-email', 'desktop-oauth-client-id', 'desktop-oauth-client-secret',
  'nomineeAge', 'holiday-date', 'dateDraft'
]);

const ALL_CAPS_KEYS = new Set([
  'otherId', 'newCustOtherId', 'bankCustomerId'
]);

const WORD_CAPS_KEYS = new Set([
  'name', 'newCustName', 'nominee', 'nomineeRelation',
  'appraiser1Name', 'appraiser2Name', 'helperName', 'branchName', 'branch',
  'appraiserName', 'managerName'
]);

function applyFirstLetterCaps(el) {
  if (!el || (el.tagName !== 'INPUT' && el.tagName !== 'TEXTAREA')) return;
  if (el.tagName === 'INPUT') {
    const tp = String(el.type || 'text').toLowerCase();
    if (tp !== 'text' && tp !== 'search') return;
    const im = String(el.inputMode || '').toLowerCase();
    if (im === 'decimal' || im === 'numeric' || im === 'tel') return;
  }
  const key = ['data-input', 'data-settings-input', 'data-rate-input', 'data-modal-input', 'data-loan-input', 'data-insp-input', 'data-ext-insp-input', 'data-link-input', 'data-pay-input', 'data-renew-input', 'data-rem-input', 'data-rec-input', 'data-rcp-input']
    .map((a) => el.getAttribute(a))
    .find(Boolean) || '';
  if (EXCLUDE_CAPS_KEYS.has(key)) return;
  const val = el.value;
  if (!val) return;
  const next = ALL_CAPS_KEYS.has(key)
    ? val.toUpperCase()
    : WORD_CAPS_KEYS.has(key)
      ? val.replace(/(^|\s)([a-z])/g, (_, pre, ch) => pre + ch.toUpperCase())
      : val.replace(/^(\s*)([a-z])/, (_, pre, ch) => pre + ch.toUpperCase());
  if (next !== val) {
    const start = el.selectionStart;
    const end = el.selectionEnd;
    el.value = next;
    if (typeof start === 'number' && typeof end === 'number' && typeof el.setSelectionRange === 'function') {
      try { el.setSelectionRange(start, end); } catch (_) {}
    }
  }
}

document.addEventListener('input', (e) => {
  const t = e.target;
  applyFirstLetterCaps(t);
  if (t.hasAttribute('data-input')) {
    const k = t.getAttribute('data-input');
    if (k === 'customers-search') {
      ui.customersSearch = t.value;
      scheduleLiveRegionUpdate('customers-search', !t.value, () => {
        if (ui.tab !== 'customers') return;
        const region = document.querySelector('[data-live-region="customers-list"]');
        if (region) region.innerHTML = renderCustomersListHtml(store, ui);
        else renderViewOnly();
      });
    } else if (k === 'loans-search') {
      ui.loansSearch = t.value;
      scheduleLiveRegionUpdate('loans-search', !t.value, () => {
        if (ui.tab !== 'loans') return;
        const region = document.querySelector('[data-live-region="loans-list"]');
        if (region) region.innerHTML = renderLoansListHtml(store, ui);
        else renderViewOnly();
      });
    } else if (k === 'renewals-search') {
      ui.renewalsSearch = t.value;
      scheduleLiveRegionUpdate('renewals-search', !t.value, () => {
        if (ui.tab !== 'renewals') return;
        const region = document.querySelector('[data-live-region="renewals-list"]');
        if (region) region.innerHTML = renderRenewalsListHtml(store, ui);
        else renderViewOnly();
      });
    } else if (k === 'analytics-search') {
      ui.analyticsSearch = t.value;
      scheduleLiveRegionUpdate('analytics-search', !t.value, () => {
        if (ui.tab !== 'analytics') return;
        const region = document.querySelector('[data-live-region="analytics-audit-list"]');
        if (region) region.innerHTML = renderAnalyticsAuditListHtml(store, ui);
        else renderViewOnly();
      });
    } else if (k === 'ext-insp-search') {
      ui.extInspSearch = t.value;
      scheduleLiveRegionUpdate('ext-insp-search', !t.value, () => {
        if (ui.tab !== 'inspection') return;
        const region = document.querySelector('[data-live-region="ext-insp-list"]');
        if (region) region.innerHTML = renderExternalInspectionsListHtml(store, ui);
        else renderViewOnly();
      });
    }
    else if (k === 'holiday-date') { ui.newHolidayDate = t.value; }
    else if (k === 'holiday-name') { ui.newHolidayName = t.value; }
    else if (k === 'drive-target-email') { ui.driveTargetEmail = t.value; }
    else if (k === 'desktop-oauth-client-id') { ui.desktopClientIdDraft = t.value; }
    else if (k === 'desktop-oauth-client-secret') { ui.desktopClientSecretDraft = t.value; }
  } else if (t.hasAttribute('data-settings-input')) {
    ui.settingsDirty = true;
    ui.settingsForm[t.getAttribute('data-settings-input')] = t.value;
    if (t.getAttribute('data-settings-input').startsWith('split')) {
      const s1 = parseFloat(ui.settingsForm.split1) || 0;
      const s2 = parseFloat(ui.settingsForm.split2) || 0;
      const sH = parseFloat(ui.settingsForm.splitHelper) || 0;
      const tot = roundTwoDecimals(s1 + s2 + sH);
      const badge = document.querySelector('.page-stack .badge-emerald, .page-stack .badge-rose');
      if (badge) {
        badge.textContent = `Total: ${tot}%`;
        badge.className = `badge ${Math.abs(tot - 100) < 0.01 ? 'badge-emerald' : 'badge-rose'}`;
      }
    }
  } else if (t.hasAttribute('data-rate-input')) {
    ui.rateForm[t.getAttribute('data-rate-input')] = t.value;
    ui.rateForm.dirty = true;
    const parsed22 = parseFloat(ui.rateForm.rate22) || 0;
    const agriPct = parseFloat(ui.rateForm.agriPct) || 85;
    const nonAgriPct = parseFloat(ui.rateForm.nonAgriPct) || 68;
    const nonAgriAbove5lPct = parseFloat(ui.rateForm.nonAgriAbove5lPct) || 65;
    const rounded22 = roundByMode(parsed22, ui.rateForm.rounding);
    const agriVal = roundByMode((rounded22 * agriPct) / 100, ui.rateForm.rounding);
    const nonAgriVal = roundByMode((rounded22 * nonAgriPct) / 100, ui.rateForm.rounding);
    const nonAgriAbove5lVal = roundByMode((rounded22 * nonAgriAbove5lPct) / 100, ui.rateForm.rounding);
    const kpi22 = document.querySelector('[data-rate-kpi="rate22"]');
    const kpiAgriL = document.querySelector('[data-rate-kpi="agriLabel"]');
    const kpiAgriV = document.querySelector('[data-rate-kpi="agriVal"]');
    const kpiNonL = document.querySelector('[data-rate-kpi="nonAgriLabel"]');
    const kpiNonV = document.querySelector('[data-rate-kpi="nonAgriVal"]');
    const kpiNonAboveL = document.querySelector('[data-rate-kpi="nonAgriAbove5lLabel"]');
    const kpiNonAboveV = document.querySelector('[data-rate-kpi="nonAgriAbove5lVal"]');
    const badgeEl = document.querySelector('[data-rate-kpi="saveStateBadge"]');
    const saveBtn = document.querySelector('[data-action="rate-save"]');
    if (kpi22) kpi22.textContent = formatInr(rounded22);
    if (kpiAgriL) kpiAgriL.textContent = `AGRI (${agriPct}%)`;
    if (kpiAgriV) kpiAgriV.textContent = formatInr(agriVal);
    if (kpiNonL) kpiNonL.textContent = `NON-AGRI ≤5L (${nonAgriPct}%)`;
    if (kpiNonV) kpiNonV.textContent = formatInr(nonAgriVal);
    if (kpiNonAboveL) kpiNonAboveL.textContent = `NON-AGRI >5L (${nonAgriAbove5lPct}%)`;
    if (kpiNonAboveV) kpiNonAboveV.textContent = formatInr(nonAgriAbove5lVal);
    if (badgeEl) {
      badgeEl.textContent = 'Unsaved draft';
      badgeEl.className = 'badge badge-amber';
    }
    if (saveBtn) {
      saveBtn.textContent = '✓ Save Rate Settings*';
      saveBtn.className = 'btn btn-emerald';
    }
    refreshRatePosterPreview();
  } else if (t.hasAttribute('data-modal-input') && ui.modal?.form) {
    const key = t.getAttribute('data-modal-input');
    ui.modal.form[key] = t.value;
    if (['mobile', 'aadhaar', 'otherId', 'account', 'bankCustomerId'].includes(key)) {
      const dupHost = document.querySelector('[data-cust-live="duplicates"]');
      if (dupHost) {
        dupHost.innerHTML = renderDuplicateMatchesHtml(findCustomerDuplicates(ui.modal.form, store.customers));
      }
    }
  } else if (t.hasAttribute('data-loan-input') && ui.modal?.form) {
    const key = t.getAttribute('data-loan-input');
    ui.modal.form[key] = t.value;
    if (ui.modal.form.createNewCust && ['newCustMobile', 'bankCustomerId', 'newCustAadhaar', 'newCustOtherId', 'newCustAccount'].includes(key)) {
      const dupHost = document.querySelector('[data-loan-cust-live="duplicates"]');
      if (dupHost) {
        const f = ui.modal.form;
        dupHost.innerHTML = renderDuplicateMatchesHtml(findCustomerDuplicates({
          mobile: f.newCustMobile,
          aadhaar: f.newCustAadhaar,
          otherId: f.newCustOtherId,
          account: f.newCustAccount,
          bankCustomerId: f.bankCustomerId
        }, store.customers));
      }
    }
    if (key === 'ledger') {
      const ledgerDupHost = document.querySelector('[data-loan-live="ledgerDup"]');
      if (ledgerDupHost) {
        const custMap = new Map(store.customers.map((c) => [c.id, c]));
        ledgerDupHost.innerHTML = renderLedgerDuplicatesHtml(
          findLedgerDuplicates(t.value, store.loans, ui.modal.form.id),
          custMap
        );
      }
    }
    if (key === 'charge') ui.modal.form.chargeTouched = true;
    if (key === 'renewal') ui.modal.form.renewalManuallyEdited = true;
    if (key === 'date' && !ui.modal.form.renewalManuallyEdited && t.value) {
      ui.modal.form.renewal = addDaysIso(t.value, 365);
    }
    if (key === 'amount' || key === 'charge') {
      const f = ui.modal.form;
      const amt = parseFloat(f.amount) || 0;
      const autoFee = calculateAppraisalFee(amt, store.settings, f.isBankStaff);
      const displayedCharge = f.isBankStaff ? 0 : (f.chargeTouched ? (parseFloat(f.charge) || 0) : autoFee);
      if (key === 'amount' && !f.chargeTouched && !f.isBankStaff) {
        f.charge = String(displayedCharge);
        const chargeEl = document.querySelector('[data-loan-input="charge"]');
        if (chargeEl) chargeEl.value = f.charge;
      }
      const alloc = allocateFee(displayedCharge, store.settings);
      const autoBtn = document.querySelector('[data-loan-live="autoFeeBtn"]');
      const a1El = document.querySelector('[data-loan-live="a1"]');
      const a2El = document.querySelector('[data-loan-live="a2"]');
      const helperEl = document.querySelector('[data-loan-live="helper"]');
      if (autoBtn) autoBtn.textContent = `Auto (${formatInr(autoFee)})`;
      if (a1El) a1El.textContent = formatInr(alloc.a1);
      if (a2El) a2El.textContent = formatInr(alloc.a2);
      if (helperEl) helperEl.textContent = formatInr(alloc.helper);
    } else if (key === 'custSearch') {
      scheduleLiveRegionUpdate('modal-borrower-search', !t.value, () => {
        if (ui.modal?.type !== 'loanForm') return;
        const listEl = document.querySelector('[data-loan-live="borrowerList"]');
        if (listEl) {
          const q = ui.modal.form.custSearch || '';
          const filtered = store.customers.filter((c) => matchesCustomerQuery(c, q));
          listEl.innerHTML = renderBorrowerPickerItemsHtml(filtered, ui.modal.form.cid, q);
        }
      });
    } else if (key === 'date' || key === 'renewal') {
      renderModalOnly();
    }
  } else if (t.hasAttribute('data-insp-input') && ui.modal?.form) {
    const key = t.getAttribute('data-insp-input');
    ui.modal.form[key] = t.value;
    if (key === 'packets' || key === 'rate' || key === 'received') {
      const f = ui.modal.form;
      const charge = (parseInt(f.packets, 10) || 0) * (parseFloat(f.rate) || 0);
      const receivedVal = parseFloat(f.received) || 0;
      const pendingDue = Math.max(0, roundTwoDecimals(charge - receivedVal));
      const isReceivedMode = pendingDue <= 0 && charge > 0;
      const isPartialMode = pendingDue > 0 && receivedVal > 0 && charge > 0;
      const isReceivableMode = receivedVal <= 0 && charge > 0;
      const previewInsp = { received: receivedVal };
      const net = calculateInspectionNet(previewInsp, store.settings);
      const bank = calculateBankShare(previewInsp, store.settings);
      const chargeEl = document.querySelector('[data-insp-live="charge"]');
      const bankEl = document.querySelector('[data-insp-live="bank"]');
      const netEl = document.querySelector('[data-insp-live="net"]');
      const statusEl = document.querySelector('[data-insp-live="status"]');
      const recBtn = document.querySelector('[data-action="insp-mode-received"]');
      const pendBtn = document.querySelector('[data-action="insp-mode-receivable"]');
      if (chargeEl) chargeEl.value = formatInr(charge);
      if (bankEl) bankEl.textContent = formatInr(bank);
      if (netEl) netEl.textContent = formatInr(net);
      if (statusEl) {
        statusEl.textContent = isReceivedMode ? 'Received' : isPartialMode ? `Partial · Due ${formatInr(pendingDue)}` : 'Receivable (Pending)';
        statusEl.className = `badge ${isReceivedMode ? 'badge-emerald' : isPartialMode ? 'badge-amber' : 'badge-rose'}`;
      }
      if (recBtn) recBtn.className = `filter-chip ${isReceivedMode ? 'active' : ''}`;
      if (pendBtn) pendBtn.className = `filter-chip ${isReceivableMode ? 'active' : ''}`;
    }
  } else if (t.hasAttribute('data-pay-input') && ui.modal?.form) {
    ui.modal.form[t.getAttribute('data-pay-input')] = t.value;
  } else if (t.hasAttribute('data-renew-input') && ui.modal?.form) {
    const key = t.getAttribute('data-renew-input');
    ui.modal.form[key] = t.value;
    if (key === 'newLedger') {
      const renewDupHost = document.querySelector('[data-renew-live="ledgerDup"]');
      if (renewDupHost) {
        const custMap = new Map(store.customers.map((c) => [c.id, c]));
        renewDupHost.innerHTML = renderLedgerDuplicatesHtml(
          findLedgerDuplicates(t.value, store.loans),
          custMap
        );
      }
    }
    if (key === 'newRenewalDate') ui.modal.form.newRenewalManuallyEdited = true;
    if (key === 'newDate' && !ui.modal.form.newRenewalManuallyEdited && t.value) {
      ui.modal.form.newRenewalDate = addDaysIso(t.value, 365);
    }
    if (key === 'newAmount') {
      const chargeEl = document.querySelector('[data-renew-live="charge"]');
      if (chargeEl) {
        const fee = calculateAppraisalFee(parseFloat(t.value) || 0, store.settings);
        chargeEl.textContent = `Appraiser charge applies to this renewal (${formatInr(fee)})`;
      }
    } else if (key === 'newDate' || key === 'newRenewalDate') {
      renderModalOnly();
    }
  } else if (t.hasAttribute('data-rem-input') && ui.modal?.form) {
    ui.modal.form[t.getAttribute('data-rem-input')] = t.value;
    refreshReminderPreview();
  } else if (t.hasAttribute('data-rec-input') && ui.modal?.form) {
    ui.modal.form[t.getAttribute('data-rec-input')] = t.value;
  } else if (t.hasAttribute('data-rcp-input') && ui.modal?.form) {
    ui.modal.form[t.getAttribute('data-rcp-input')] = t.value;
  } else if (t.hasAttribute('data-ext-insp-input') && ui.modal?.form) {
    ui.modal.form[t.getAttribute('data-ext-insp-input')] = t.value;
  } else if (t.hasAttribute('data-link-input') && ui.modal) {
    const lk = t.getAttribute('data-link-input');
    if (lk === 'reason') ui.modal.linkReason = t.value;
    else if (lk === 'targetId') ui.modal.linkTargetId = t.value;
  }
});

document.addEventListener('change', async (e) => {
  const t = e.target;
  if (t.getAttribute('data-input') === 'loans-sort') {
    const nextSort = VALID_LOAN_SORT_VALUES.has(t.value) ? t.value : 'ledger_desc';
    ui.loansSort = nextSort;
    saveLoansSort(nextSort);
    const region = document.querySelector('[data-live-region="loans-list"]');
    if (region) region.innerHTML = renderLoansListHtml(store, ui);
    else renderViewOnly();
  } else if (t.hasAttribute('data-analytics-select')) {
    const kind = t.getAttribute('data-analytics-select');
    if (kind === 'from') ui.analyticsFromKey = t.value;
    else if (kind === 'to') ui.analyticsToKey = t.value;
    renderViewOnly();
  } else if (t.hasAttribute('data-analytics-date')) {
    const kind = t.getAttribute('data-analytics-date');
    if (kind === 'start') ui.analyticsCustomStart = t.value;
    else if (kind === 'end') ui.analyticsCustomEnd = t.value;
    ui.analyticsShowAllPeriods = false;
    renderViewOnly();
  } else if (t.hasAttribute('data-link-input') && ui.modal) {
    const lk = t.getAttribute('data-link-input');
    if (lk === 'targetId') ui.modal.linkTargetId = t.value;
    else if (lk === 'reason') ui.modal.linkReason = t.value;
  } else if (t.hasAttribute('data-settings-input')) {
    ui.settingsDirty = true;
    ui.settingsForm[t.getAttribute('data-settings-input')] = t.value;
  } else if (t.hasAttribute('data-rate-input')) {
    ui.rateForm[t.getAttribute('data-rate-input')] = t.value;
    ui.rateForm.dirty = true;
    refreshRatePosterPreview();
    renderViewOnly();
  } else if (t.hasAttribute('data-modal-nominee-select') && ui.modal?.form) {
    const mode = t.getAttribute('data-modal-nominee-select');
    const selVal = t.value;
    if (selVal === 'Other') {
      ui.modal.form.nomineeRelationIsCustom = true;
      if (isPresetNomineeRelation(ui.modal.form.nomineeRelation)) {
        ui.modal.form.nomineeRelation = '';
      }
      renderModalOnly();
      const customAttr = mode === 'customer' ? 'data-modal-input' : 'data-loan-input';
      document.querySelector(`[${customAttr}="nomineeRelation"]`)?.focus();
    } else {
      ui.modal.form.nomineeRelationIsCustom = false;
      ui.modal.form.nomineeRelation = selVal;
      renderModalOnly();
    }
  } else if (t.getAttribute('data-loan-input') === 'cid' && ui.modal?.form) {
    ui.modal.form.cid = t.value;
    if (!ui.modal.form.id) {
      const chosen = store.customers.find((c) => c.id === t.value);
      applyCustomerPrefillToLoanForm(ui.modal.form, chosen);
    }
    renderModalOnly();
  } else if (t.hasAttribute('data-loan-check') && ui.modal?.form) {
    const key = t.getAttribute('data-loan-check');
    ui.modal.form[key] = t.checked;
    if (key === 'isBankStaff') {
      if (t.checked) {
        ui.modal.form.charge = '0';
      } else {
        ui.modal.form.chargeTouched = false;
        ui.modal.form.charge = String(calculateAppraisalFee(parseFloat(ui.modal.form.amount) || 0, store.settings, false));
      }
    }
    renderModalOnly();
  } else if (t.hasAttribute('data-pay-check') && ui.modal?.form) {
    ui.modal.form[t.getAttribute('data-pay-check')] = t.checked;
    renderModalOnly();
  } else if (t.hasAttribute('data-renew-check') && ui.modal?.form) {
    ui.modal.form[t.getAttribute('data-renew-check')] = t.checked;
    renderModalOnly();
  } else if (t.hasAttribute('data-rem-check') && ui.modal?.form) {
    ui.modal.form[t.getAttribute('data-rem-check')] = t.checked;
    refreshReminderPreview();
  } else if (t.getAttribute('data-file') === 'import-backup') {
    const file = t.files?.[0];
    if (!file) return;
    try {
      if (file.size > 40 * 1024 * 1024) {
        ui.backupMsg = 'Backup file is too large to import safely.';
        renderAll();
        return;
      }
      const text = await file.text();
      const res = await store.importBackupJson(text);
      ui.backupMsg = res.ok
        ? `Imported ${res.customerCount} customers, ${res.loanCount} loans, ${res.inspectionCount} inspections, ${res.paymentCount} payments, ${res.photoCount} photos.`
        : sanitizeErrorMessage((res.errors || []).join(' '), 'Backup file could not be imported.');
    } catch (err) {
      ui.backupMsg = sanitizeErrorMessage(err, 'Invalid backup JSON file.');
    }
    ui.settingsForm = makeSettingsForm(store.settings);
    ui.settingsDirty = false;
    renderAll();
  } else if (t.hasAttribute('data-modal-file') && ui.modal) {
    const kind = t.getAttribute('data-modal-file');
    const files = [...(t.files || [])];
    if (files.length === 0) return;
    if (kind === 'portrait') {
      ui.modal.pendingPortraitFile = files[0];
      ui.modal.pendingPortraitPreview = URL.createObjectURL(files[0]);
      renderModalOnly();
    } else if (kind === 'kyc') {
      for (const file of files) {
        const isPdf = file.type === 'application/pdf' || file.name.toLowerCase().endsWith('.pdf');
        ui.modal.pendingKycFiles.push(file);
        ui.modal.pendingKycPreviews.push({
          isPdf,
          name: file.name,
          preview: isPdf ? '' : URL.createObjectURL(file)
        });
      }
      renderModalOnly();
    } else if (kind === 'gold') {
      ui.modal.pendingGoldFile = files[0];
      ui.modal.pendingGoldPreview = URL.createObjectURL(files[0]);
      renderModalOnly();
    } else if (kind === 'application') {
      ui.modal.pendingAppFile = files[0];
      ui.modal.pendingAppPreview = URL.createObjectURL(files[0]);
      renderModalOnly();
    }
  }
});

document.addEventListener('keydown', (e) => {
  if (e.key === 'Escape' && ui.modal) {
    ui.modal = null;
    renderModalOnly();
    return;
  }
  if ((e.ctrlKey || e.metaKey) && !e.shiftKey && !e.altKey) {
    const num = parseInt(e.key, 10);
    if (num >= 1 && num <= NAV_ITEMS.length) {
      e.preventDefault();
      navigateTo(NAV_ITEMS[num - 1].id);
    }
  }
});

document.addEventListener('focusin', (e) => {
  const el = e.target;
  if (el && (el.tagName === 'INPUT' || el.tagName === 'TEXTAREA' || el.isContentEditable)) {
    el.spellcheck = false;
    el.setAttribute('spellcheck', 'false');
    el.setAttribute('autocorrect', 'off');
  }
});

store.subscribe((_, meta) => {
  if (meta?.toastsOnly) {
    renderToastsOnly();
    return;
  }
  if (!ui.settingsDirty) {
    ui.settingsForm = makeSettingsForm(store.settings);
  }
  if (!ui.rateForm.dirty && (ui.tab !== 'rates' || !ui.rateForm.rate22)) {
    if (store.settings.rate > 0 || ui.tab !== 'rates') {
      ui.rateForm = makeRateForm(store.settings);
    }
  }
  renderAll();
});

if (typeof window !== 'undefined' && window.electronAPI?.isDesktop) {
  document.documentElement.classList.add('desktop-frameless');
}

renderAll();
store.init();
