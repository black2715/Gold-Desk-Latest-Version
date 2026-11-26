import {
  addDaysIso,
  allocateFee,
  calculateAdvancedAnalytics,
  calculateAnalyticsPeriodTotals,
  calculateBankShare,
  calculateDashboardStats,
  calculateInspectionNet,
  calculateLoanThresholdBreakdown,
  calculateLoanTypeBreakdown,
  calculateSettlements,
  displayCustomerId,
  formatDateDisplay,
  formatDateTimeDisplay,
  formatInr,
  formatPhoneForWhatsApp,
  getActiveRenewalQueue,
  getAllAvailableAnalyticsYears,
  getAnalyticsMonthWeekSeries,
  getAnalyticsYearMonthSeries,
  getAnalyticsYearlySeries,
  getArchivedLoans,
  getAvailableAnalyticsYears,
  getLoanRenewalState,
  getPeriodSeries,
  getReceiptStatus,
  getWeekRangeMonToSat,
  isLoanArchived,
  LOAN_SORT_OPTIONS,
  matchesCustomerQuery,
  matchesExternalInspectionQuery,
  matchesLoanQuery,
  roundByMode,
  roundTwoDecimals,
  sortGoldLoans,
  todayIsoDate
} from './businessLogic.js';
import { normalizeLoanType } from './models.js';
import { isValidWhatsappTarget, isWhatsAppGroupUrl } from './inputValidator.js';
import { avatarColor, esc } from './uiHelpers.js';

function statusBadge(status) {
  const s = String(status || '');
  if (['Paid', 'Received', 'Active', 'Synced'].includes(s)) return `<span class="badge badge-emerald">${esc(s)}</span>`;
  if (s === 'Partially Paid' || s === 'Partial' || s === 'Upcoming' || s === 'Due Today') return `<span class="badge badge-amber">${esc(s)}</span>`;
  if (s === 'Overdue' || s === 'Unpaid' || s === 'Receivable' || s === 'Reversed') return `<span class="badge badge-rose">${esc(s)}</span>`;
  if (s === 'Renewed') return `<span class="badge badge-blue">${esc(s)}</span>`;
  if (s === 'Closed Loan' || s === 'Sent off / completed') return `<span class="badge badge-slate">${esc(s)}</span>`;
  return `<span class="badge badge-slate">${esc(s)}</span>`;
}

function renderBarChartHtml(series, { selectedKey = '', chartKind = 'weekly', emptyText = 'No income entries in this period.' } = {}) {
  const maxVal = Math.max(100, ...series.map((p) => Math.abs(p.value || 0)));
  const total = series.reduce((s, p) => s + (p.value || 0), 0);
  if (series.length === 0 || total === 0 && series.every((p) => p.value === 0)) {
    return `
      <div class="bar-chart-wrap">
        <div class="bar-chart-bars">
          ${series.map((p) => `
            <button type="button" class="bar-col ${selectedKey === p.key ? 'is-selected' : ''}" data-bar-kind="${chartKind}" data-bar-key="${esc(p.key)}">
              <div class="bar-val-lbl">${p.value ? formatInr(p.value) : ''}</div>
              <div class="bar-track"><div class="bar-fill ${p.isSunday ? 'is-sunday' : ''}" style="height:2px;opacity:0.25"></div></div>
              <div class="bar-day-lbl">${esc(p.label)}</div>
            </button>
          `).join('')}
        </div>
        <div class="chart-hint">${esc(emptyText)}</div>
      </div>
    `;
  }

  return `
    <div class="bar-chart-wrap">
      <div class="bar-chart-bars">
        ${series.map((p) => {
          const pct = Math.max(p.value !== 0 ? 6 : 2, Math.round((Math.abs(p.value) / maxVal) * 100));
          const neg = p.value < 0;
          return `
            <button type="button" class="bar-col ${selectedKey === p.key ? 'is-selected' : ''}" data-bar-kind="${chartKind}" data-bar-key="${esc(p.key)}" title="${esc(formatDateDisplay(p.key))}: ${esc(formatInr(p.value))}">
              <div class="bar-val-lbl">${p.value !== 0 ? esc(formatInr(p.value)) : '₹0'}</div>
              <div class="bar-track">
                <div class="bar-fill ${neg ? 'is-neg' : ''} ${p.isSunday ? 'is-sunday' : ''}" style="height:${pct}%"></div>
              </div>
              <div class="bar-day-lbl">${esc(p.label)}</div>
            </button>
          `;
        }).join('')}
      </div>
    </div>
  `;
}

const _derivedCache = new WeakMap();

export function getDerivedCache(store, today = new Date()) {
  const todayStr = todayIsoDate(today);
  const loans = store?.loans || [];
  const customers = store?.customers || [];
  const inspections = store?.inspections || [];
  const payments = store?.payments || [];
  const receivables = store?.receivables || [];
  const photos = store?.photos || [];
  const settings = store?.settings || {};
  const rev = store?.revision || 0;

  if (store && typeof store === 'object') {
    const cached = _derivedCache.get(store);
    if (
      cached &&
      cached.rev === rev &&
      cached.todayStr === todayStr &&
      cached.loansRef === loans &&
      cached.customersRef === customers &&
      cached.inspectionsRef === inspections &&
      cached.paymentsRef === payments &&
      cached.receivablesRef === receivables &&
      cached.photosRef === photos &&
      cached.settingsRef === settings &&
      cached.loansLen === loans.length &&
      cached.customersLen === customers.length &&
      cached.inspectionsLen === inspections.length &&
      cached.paymentsLen === payments.length &&
      cached.receivablesLen === receivables.length &&
      cached.photosLen === photos.length
    ) {
      return cached;
    }
  }

  let custMap = null;
  let photoMap = null;
  let loanCountMap = null;
  let settlements = null;
  let stats = null;
  let activeRenewalQueue = null;
  let archivedLoans = null;

  const entry = {
    rev,
    todayStr,
    loansRef: loans,
    customersRef: customers,
    inspectionsRef: inspections,
    paymentsRef: payments,
    receivablesRef: receivables,
    photosRef: photos,
    settingsRef: settings,
    loansLen: loans.length,
    customersLen: customers.length,
    inspectionsLen: inspections.length,
    paymentsLen: payments.length,
    receivablesLen: receivables.length,
    photosLen: photos.length,
    getCustMap() {
      if (!custMap) custMap = new Map(customers.map((c) => [c.id, c]));
      return custMap;
    },
    getPhotoMap() {
      if (!photoMap) photoMap = new Map(photos.map((p) => [p.id, p]));
      return photoMap;
    },
    getLoanCountMap() {
      if (!loanCountMap) {
        loanCountMap = new Map();
        for (const l of loans) {
          loanCountMap.set(l.cid, (loanCountMap.get(l.cid) || 0) + 1);
        }
      }
      return loanCountMap;
    },
    getSettlements() {
      if (!settlements) settlements = calculateSettlements(loans, payments, settings, receivables);
      return settlements;
    },
    getStats() {
      if (!stats) stats = calculateDashboardStats(loans, inspections, payments, receivables, settings, today);
      return stats;
    },
    getActiveRenewalQueue() {
      if (!activeRenewalQueue) activeRenewalQueue = getActiveRenewalQueue(loans, settings, todayStr);
      return activeRenewalQueue;
    },
    getArchivedLoans() {
      if (!archivedLoans) archivedLoans = getArchivedLoans(loans);
      return archivedLoans;
    }
  };

  if (store && typeof store === 'object') {
    _derivedCache.set(store, entry);
  }
  return entry;
}

// 1. DASHBOARD VIEW
export function renderDashboardView(store, ui) {
  const s = store.settings;
  const today = new Date();
  const monthLabel = today.toLocaleDateString('en-IN', { month: 'long', year: 'numeric' });
  const cache = getDerivedCache(store, today);
  const stats = cache.getStats();
  const settlements = cache.getSettlements();

  const refDate = addDaysIso(todayIsoDate(today), (ui.dashboardWeekOffset || 0) * 7);
  const weekRange = getWeekRangeMonToSat(refDate);
  const dashCat = ['overall', 'appraiser1', 'appraiser2', 'helper'].includes(ui.dashboardIncomeCategory)
    ? ui.dashboardIncomeCategory
    : 'overall';
  const weeklySeries = getPeriodSeries(store.loans, store.inspections, store.receivables, s, 'week', refDate, dashCat).filter((p) => !p.isSunday);
  const displayedWeekTotal = weeklySeries.reduce((sum, p) => sum + p.value, 0);
  const selectedDayPoint = weeklySeries.find((p) => p.key === ui.dashboardSelectedBarKey) || null;
  const dashCatLabel = dashCat === 'overall'
    ? 'Total Income'
    : dashCat === 'appraiser1'
    ? `AP1 (${s.appraiser1Name})`
    : dashCat === 'appraiser2'
    ? `AP2 (${s.appraiser2Name})`
    : `H (${s.helperName})`;

  return `
    <div class="page-stack">
      <div class="page-header">
        <div>
          <div class="eyebrow">FINANCIAL OVERVIEW</div>
          <h1 class="page-title">GoldDesk Dashboard</h1>
          <p class="page-sub">Real-time appraisal charges, settlements, and PNB rate operations</p>
        </div>
      </div>

      <section>
        <div class="section-micro-label">QUICK ACCESS</div>
        <div class="quick-access-grid">
          <button type="button" class="qa-card qa-blue" data-action="open-new-loan">
            <span class="qa-icon">＋</span>
            <span class="qa-label">Add Gold Loan</span>
          </button>
          <button type="button" class="qa-card qa-indigo" data-action="open-new-customer">
            <span class="qa-icon">♙</span>
            <span class="qa-label">Add Customer</span>
          </button>
          <button type="button" class="qa-card qa-emerald" data-nav="inspection">
            <span class="qa-icon">◇</span>
            <span class="qa-label">Inspection</span>
          </button>
          <button type="button" class="qa-card qa-rose" data-nav="settlements">
            <span class="qa-icon">⇄</span>
            <span class="qa-label">Settlement</span>
          </button>
          <button type="button" class="qa-card qa-amber" data-nav="rates">
            <span class="qa-icon">₹</span>
            <span class="qa-label">Gold Rate Poster</span>
          </button>
          <button type="button" class="qa-card qa-purple" data-nav="renewals">
            <span class="qa-icon">◷</span>
            <span class="qa-label">Loan Renewal</span>
          </button>
        </div>
      </section>

      <section class="hero-metrics-grid">
        <div class="hero-navy-card">
          <div class="hero-top">
            <span class="hero-kicker">${esc(s.appraiser1Name)} — Monthly Income</span>
            <span class="hero-rupee-badge">₹</span>
          </div>
          <div class="hero-amount">${esc(formatInr(stats.monthTotal))}</div>
          <div class="hero-divider"></div>
          <div class="hero-foot">
            <span>${esc(monthLabel)}</span>
            <span class="text-emerald fw-semibold">Calendar Month</span>
          </div>
        </div>

        <div class="metric-card">
          <div class="metric-top">
            <span class="metric-title">${esc(s.appraiser2Name)} — Total Pending</span>
            <button type="button" class="chip-btn chip-rose" data-nav="settlements">Settle</button>
          </div>
          <div class="metric-val text-rose">${esc(formatInr(settlements.a2.pending))}</div>
          <div class="metric-foot">
            <span>Accrued ${esc(formatInr(settlements.a2.accrued))}</span>
            <span>Paid ${esc(formatInr(settlements.a2.paid))}</span>
          </div>
        </div>

        <div class="metric-card">
          <div class="metric-top">
            <span class="metric-title">${esc(s.helperName)} — Total Pending</span>
            <button type="button" class="chip-btn chip-amber" data-nav="settlements">Settle</button>
          </div>
          <div class="metric-val text-amber">${esc(formatInr(stats.helperPending))}</div>
          <div class="metric-alloc-list">
            <div class="metric-alloc-row">
              <span>Appraiser 1 Share</span>
              <strong>${esc(formatInr(stats.helperA1Share))}</strong>
            </div>
            <div class="metric-alloc-row">
              <span>Appraiser 2 Share</span>
              <strong>${esc(formatInr(stats.helperA2Share))}</strong>
            </div>
          </div>
        </div>
      </section>

      <section class="panel-card">
        <div class="panel-head-row wrap">
          <div>
            <h2 class="panel-title">Weekly Income (Mon – Sat)</h2>
            <p class="panel-sub">${esc(dashCatLabel)} · ${esc(formatDateDisplay(weekRange[0]))} – ${esc(formatDateDisplay(weekRange[1]))} · Total ${esc(formatInr(displayedWeekTotal))}</p>
          </div>
          <div class="btn-group wrap" style="gap:10px;align-items:center">
            <div class="chip-group">
              ${[['overall', 'Total'], ['appraiser1', 'AP1'], ['appraiser2', 'AP2'], ['helper', 'H']].map(([cKey, cLbl]) => `
                <button type="button" class="filter-chip ${dashCat === cKey ? 'active' : ''}" data-action="dash-income-category" data-value="${cKey}">${cLbl}</button>
              `).join('')}
            </div>
            <div class="btn-group">
              <button type="button" class="btn btn-outline btn-sm" data-action="dash-week-prev">‹ Prev</button>
              <button type="button" class="btn btn-outline btn-sm" data-action="dash-week-reset">This Week</button>
              <button type="button" class="btn btn-outline btn-sm" data-action="dash-week-next">Next ›</button>
            </div>
          </div>
        </div>
        ${renderBarChartHtml(weeklySeries, { selectedKey: ui.dashboardSelectedBarKey || '', chartKind: 'dash' })}
        ${selectedDayPoint ? `
          <div class="chart-selected-banner">
            <span><strong>${esc(selectedDayPoint.label)} (${esc(formatDateDisplay(selectedDayPoint.key))})</strong> — ${esc(dashCatLabel)}:</span>
            <strong>${esc(formatInr(selectedDayPoint.value))}</strong>
          </div>
        ` : ''}
      </section>
    </div>
  `;
}

// 2. CUSTOMERS VIEW
export function renderCustomersListHtml(store, ui = {}) {
  const q = (ui.customersSearch || '').trim().toLowerCase();
  const list = store.customers.filter((c) => matchesCustomerQuery(c, q));
  if (list.length === 0) {
    return `
      <div class="empty-card">
        <div class="empty-title">No Customers Found</div>
        <div class="empty-sub">${q ? 'Try a different search keyword.' : 'Click "Add Customer" to create your first borrower profile.'}</div>
      </div>
    `;
  }
  const cache = getDerivedCache(store);
  const photoMap = cache.getPhotoMap();
  const loanCountMap = cache.getLoanCountMap();

  return `
    <div class="table-card">
      <table class="data-table">
        <thead>
          <tr>
            <th>Borrower</th>
            <th>Mobile</th>
            <th>Aadhaar / ID</th>
            <th>Bank Account / Customer ID</th>
            <th>KYC Files</th>
            <th>Loans</th>
            <th class="ta-right">Actions</th>
          </tr>
        </thead>
        <tbody>
          ${list.map((c) => {
            const portrait = photoMap.get(c.photoId);
            const linkedCount = loanCountMap.get(c.id) || 0;
            const initials = (c.name || '?').trim().slice(0, 2).toUpperCase();
            const custBankCid = c.bankCustomerId || c.ifsc;
            const custMetaParts = [];
            if (c.nominee) custMetaParts.push(`Nominee: ${esc(c.nominee)}${c.nomineeRelation ? ` (${esc(c.nomineeRelation)})` : ''}`);
            if (c.address) custMetaParts.push(esc(c.address));
            return `
              <tr class="clickable-row" data-action="view-customer" data-id="${esc(c.id)}">
                <td>
                  <div class="person-cell">
                    ${portrait?.dataUrl ? `<img src="${esc(portrait.dataUrl)}" class="avatar-img" alt="${esc(c.name)}" />` : `<div class="avatar-circle" style="background:${avatarColor(c.name)}">${esc(initials)}</div>`}
                    <div>
                      <div class="fw-bold text-navy">${esc(c.name)}</div>
                      ${custMetaParts.length ? `<div class="text-xs text-muted">${custMetaParts.join(' · ')}</div>` : ''}
                    </div>
                  </div>
                </td>
                <td>
                  <div>${esc(c.mobile || '—')}</div>
                  ${c.altMobile ? `<div class="text-xs text-muted">Alt: ${esc(c.altMobile)}</div>` : ''}
                </td>
                <td>
                  <div>${esc(c.aadhaar || '—')}</div>
                  ${c.otherId ? `<div class="text-xs text-muted">PAN: ${esc(c.otherId)}</div>` : ''}
                </td>
                <td>
                  <div>${esc(c.account || '—')}</div>
                  ${custBankCid ? `<div class="text-xs text-muted">CID: ${esc(custBankCid)}</div>` : ''}
                </td>
                <td>
                  ${c.kycPhotoIds.length > 0 ? `<span class="badge badge-indigo">${c.kycPhotoIds.length} KYC file(s)</span>` : `<span class="text-xs text-muted">None</span>`}
                </td>
                <td>
                  <div class="status-stack">
                    <span class="badge badge-slate">${linkedCount} loan(s)</span>
                    ${(c.links || []).length > 0 ? `<span class="badge badge-teal">🔗 ${c.links.length} linked</span>` : ''}
                  </div>
                </td>
                <td class="ta-right row-actions" data-stop-row="true">
                  <button type="button" class="btn-icon" title="View Profile" data-action="view-customer" data-id="${esc(c.id)}">👁</button>
                  <button type="button" class="btn-icon" title="Edit Customer" data-action="edit-customer" data-id="${esc(c.id)}">✎</button>
                  <button type="button" class="btn-icon danger" title="Delete Customer" data-action="delete-customer" data-id="${esc(c.id)}">🗑</button>
                </td>
              </tr>
            `;
          }).join('')}
        </tbody>
      </table>
    </div>
  `;
}

export function renderCustomersView(store, ui) {
  return `
    <div class="page-stack">
      <div class="page-header">
        <div>
          <div class="eyebrow">CUSTOMER DIRECTORY</div>
          <h1 class="page-title">Customers</h1>
          <p class="page-sub">Searchable borrower directory, portraits, KYC documents &amp; linked loans (${store.customers.length} total)</p>
        </div>
        <button type="button" class="btn btn-primary" data-action="open-new-customer">＋ Add Customer</button>
      </div>

      <div class="toolbar-row">
        <div class="search-box">
          <span class="search-ico">⌕</span>
          <input type="text" class="search-input" placeholder="Search name, mobile, PAN, Aadhaar, account, CID, address..." value="${esc(ui.customersSearch || '')}" data-input="customers-search" />
        </div>
      </div>

      <div data-live-region="customers-list">
        ${renderCustomersListHtml(store, ui)}
      </div>
    </div>
  `;
}

// 3. GOLD LOANS VIEW
export function renderLoansListHtml(store, ui = {}) {
  const q = (ui.loansSearch || '').trim().toLowerCase();
  const statusFilter = ui.loansStatusFilter || 'All';
  const sortKey = ui.loansSort || 'ledger_desc';
  const cache = getDerivedCache(store);
  const custMap = cache.getCustMap();
  const todayStr = cache.todayStr;

  const filteredList = store.loans.filter((l) => {
    if (statusFilter === 'Active' && isLoanArchived(l)) return false;
    if (statusFilter === 'Renewed' && l.renewalStatus !== 'Renewed') return false;
    if (statusFilter === 'Closed' && l.renewalStatus !== 'Closed Loan' && l.renewalStatus !== 'Sent off / completed') return false;
    if (!q) return true;
    const cust = custMap.get(l.cid);
    return matchesLoanQuery(l, cust, q, todayStr);
  });
  const thresholdAmt = Number(store.settings?.feeThreshold ?? 500000) || 0;
  const filtered = sortGoldLoans(filteredList, sortKey, thresholdAmt);
  const isThresholdSort = sortKey === 'above_threshold' || sortKey === 'below_threshold';

  if (filtered.length === 0) {
    return `
      <div class="empty-card">
        <div class="empty-title">No Gold Loans Found</div>
        <div class="empty-sub">${q || statusFilter !== 'All' || isThresholdSort ? 'Try adjusting your search, filter, or sort selection.' : 'Click "New Gold Loan" to register a gold appraisal.'}</div>
      </div>
    `;
  }

  return `
    ${isThresholdSort ? `
      <div class="threshold-summary-banner">
        <span>${sortKey === 'above_threshold'
          ? `Showing <strong>${filtered.length}</strong> loan(s) above threshold (&gt; ${esc(formatInr(thresholdAmt))})`
          : `Showing <strong>${filtered.length}</strong> loan(s) below/at threshold (≤ ${esc(formatInr(thresholdAmt))})`}</span>
      </div>
    ` : ''}
    <div class="table-card loans-table-card">
      <table class="data-table loans-table">
        <colgroup>
          <col style="width:116px" />
          <col />
          <col style="width:104px" />
          <col style="width:88px" />
          <col style="width:106px" />
          <col style="width:92px" />
          <col style="width:148px" />
        </colgroup>
        <thead>
          <tr>
            <th>Ledger / A/c</th>
            <th>Borrower</th>
            <th class="ta-right">Loan Amount</th>
            <th class="ta-right">Appraisal Fee</th>
            <th>Date / Due</th>
            <th>Status</th>
            <th class="ta-right">Actions</th>
          </tr>
        </thead>
        <tbody>
          ${filtered.map((l) => {
            const cust = custMap.get(l.cid);
            const st = isLoanArchived(l) ? l.renewalStatus : getLoanRenewalState(l, todayStr);
            const photoCnt = (l.imageIds || []).length;
            const resolvedCid = l.bankCustomerId || cust?.bankCustomerId || cust?.ifsc || '';
            const resolvedAlt = l.altMobile || cust?.altMobile || '';
            const resolvedNom = l.nominee || cust?.nominee || '';
            const resolvedRel = l.nomineeRelation || cust?.nomineeRelation || '';
            const kycLoanSubParts = [];
            if (cust?.otherId) kycLoanSubParts.push(`PAN: ${esc(cust.otherId)}`);
            if (cust?.aadhaar) kycLoanSubParts.push(`Aadhaar: ${esc(cust.aadhaar)}`);
            if (cust?.account) kycLoanSubParts.push(`Bank A/c: ${esc(cust.account)}`);
            if (cust?.address) kycLoanSubParts.push(esc(cust.address));
            if (l.notes) kycLoanSubParts.push(`Note: ${esc(l.notes)}`);
            return `
              <tr class="clickable-row" data-action="view-loan" data-id="${esc(l.id)}">
                <td class="loans-cell-wrap">
                  <div class="fw-bold text-navy">${esc(l.ledger || '—')}</div>
                  ${l.loanAccountNumber ? `<div class="text-xs text-muted">A/c: ${esc(l.loanAccountNumber)}</div>` : ''}
                  ${resolvedCid ? `<div class="text-xs text-muted">CID: ${esc(resolvedCid)}</div>` : ''}
                </td>
                <td class="loans-cell-wrap">
                  <div class="fw-semibold">${esc(cust?.name || 'Unknown Borrower')}</div>
                  <div class="text-xs text-muted">${esc(cust?.mobile || 'No mobile')}${resolvedAlt ? ` · Alt: ${esc(resolvedAlt)}` : ''}${resolvedNom ? ` · Nom: ${esc(resolvedNom)}${resolvedRel ? ` (${esc(resolvedRel)})` : ''}` : ''}</div>
                  ${kycLoanSubParts.length ? `<div class="text-xs text-muted">${kycLoanSubParts.join(' · ')}</div>` : ''}
                </td>
                <td class="ta-right fw-bold">${esc(formatInr(l.amount))}</td>
                <td class="ta-right">
                  ${l.isBankStaff ? `<span class="badge badge-teal">Staff ₹0</span>` : `<span class="fw-semibold">${esc(formatInr(l.charge))}</span>`}
                </td>
                <td>
                  <div class="fw-semibold">${esc(formatDateDisplay(l.date))}</div>
                  <div class="text-xs text-muted">Due: ${esc(formatDateDisplay(l.renewal))}</div>
                </td>
                <td>
                  <div class="status-stack">
                    ${(() => {
                      const nt = normalizeLoanType(l.loanType);
                      return nt ? `<span class="badge ${nt === 'PA' ? 'badge-teal' : 'badge-indigo'}">${esc(nt)}</span>` : '';
                    })()}
                    ${statusBadge(st)}
                    ${photoCnt > 0 ? `<span class="badge badge-indigo">📷 ${photoCnt}</span>` : ''}
                  </div>
                </td>
                <td class="ta-right loans-actions-cell" data-stop-row="true">
                  <div class="loans-actions-wrap">
                    <button type="button" class="btn-icon" title="View Details" data-action="view-loan" data-id="${esc(l.id)}">👁</button>
                    ${!isLoanArchived(l) ? `<button type="button" class="btn-icon" title="Renew / Close" data-action="open-renew-loan" data-id="${esc(l.id)}">◷</button>` : ''}
                    <button type="button" class="btn-icon" title="Edit Loan" data-action="edit-loan" data-id="${esc(l.id)}">✎</button>
                    <button type="button" class="btn-icon danger" title="Delete Loan" data-action="delete-loan" data-id="${esc(l.id)}">🗑</button>
                  </div>
                </td>
              </tr>
            `;
          }).join('')}
        </tbody>
      </table>
    </div>
  `;
}

export function renderLoansView(store, ui) {
  const statusFilter = ui.loansStatusFilter || 'All';
  const sortKey = ui.loansSort || 'ledger_desc';

  return `
    <div class="page-stack">
      <div class="page-header">
        <div>
          <div class="eyebrow">APPRAISALS &amp; LEDGER</div>
          <h1 class="page-title">Gold Loans</h1>
          <p class="page-sub">Register gold loans, view automatic fee splits, track photos &amp; renewals (${store.loans.length} total)</p>
        </div>
        <button type="button" class="btn btn-primary" data-action="open-new-loan">＋ New Gold Loan</button>
      </div>

      <div class="toolbar-row wrap">
        <div class="search-box">
          <span class="search-ico">⌕</span>
          <input type="text" class="search-input" placeholder="Search ledger, name, mobile, PAN, Aadhaar, A/c, amount..." value="${esc(ui.loansSearch || '')}" data-input="loans-search" />
        </div>
        <div class="toolbar-controls">
          <div class="chip-group">
            ${['All', 'Active', 'Renewed', 'Closed'].map((f) => `
              <button type="button" class="filter-chip ${statusFilter === f ? 'active' : ''}" data-action="loans-status" data-value="${f}">${f}</button>
            `).join('')}
          </div>
          <label class="sort-control">
            <span class="sort-label">Sort</span>
            <select class="sort-select" data-input="loans-sort" aria-label="Sort gold loans">
              ${LOAN_SORT_OPTIONS.map((opt) => `<option value="${esc(opt.value)}" ${sortKey === opt.value ? 'selected' : ''}>${esc(opt.label)}</option>`).join('')}
            </select>
          </label>
        </div>
      </div>

      <div data-live-region="loans-list">
        ${renderLoansListHtml(store, ui)}
      </div>
    </div>
  `;
}

// 4. INSPECTION VIEW (Paid Packet Audits + Non-Financial External Bank Inspections)
export function renderExternalInspectionsListHtml(store, ui = {}) {
  const extQ = (ui.extInspSearch || '').trim();
  const extList = [...(store.externalInspections || [])]
    .filter((e) => matchesExternalInspectionQuery(e, extQ))
    .sort((a, b) => ((b.dates?.[0] || b.createdAt || '').localeCompare(a.dates?.[0] || a.createdAt || '')));

  if (extList.length === 0) {
    return `
      <div class="empty-card">
        <div class="empty-title">No External Bank Inspections Recorded</div>
        <div class="empty-sub">${extQ ? 'Try a different search keyword.' : 'Click "Add External Inspection" to log a bank appraiser visit.'}</div>
      </div>
    `;
  }
  return `
    <div class="table-card">
      <table class="data-table">
        <thead>
          <tr>
            <th>External Appraiser</th>
            <th>Bank / Manager</th>
            <th class="ta-right">Packets</th>
            <th>Inspection Dates</th>
            <th>Notes</th>
            <th class="ta-right">Actions</th>
          </tr>
        </thead>
        <tbody>
          ${extList.map((ext) => `
            <tr>
              <td class="fw-bold text-navy">${esc(ext.appraiserName || '—')}</td>
              <td>${esc(ext.managerName || '—')}</td>
              <td class="ta-right fw-bold">${ext.packets || 0}</td>
              <td>
                <div class="holiday-chips">
                  ${(ext.dates || []).length > 0
                    ? (ext.dates || []).map((dt) => `<span class="badge badge-slate">${esc(formatDateDisplay(dt))}</span>`).join('')
                    : `<span class="text-xs text-muted">No dates</span>`}
                </div>
              </td>
              <td class="text-xs text-muted">${esc(ext.notes || '—')}</td>
              <td class="ta-right row-actions">
                <button type="button" class="btn-icon" title="Edit External Inspection" data-action="edit-ext-insp" data-id="${esc(ext.id)}">✎</button>
                <button type="button" class="btn-icon danger" title="Delete External Inspection" data-action="delete-ext-insp" data-id="${esc(ext.id)}">🗑</button>
              </td>
            </tr>
          `).join('')}
        </tbody>
      </table>
    </div>
  `;
}

export function renderInspectionView(store, ui = {}) {
  const s = store.settings;
  const subtab = ui.inspSubtab === 'external' ? 'external' : 'packet';
  const sorted = [...store.inspections].sort((a, b) => (b.date || '').localeCompare(a.date || ''));
  const totalPackets = sorted.reduce((sum, i) => sum + (Number(i.packets) || 0), 0);
  const totalReceived = sorted.reduce((sum, i) => sum + (Number(i.received) || 0), 0);
  const netA1 = sorted.reduce((sum, i) => sum + calculateInspectionNet(i, s), 0);

  const extQ = (ui.extInspSearch || '').trim();
  const extList = [...(store.externalInspections || [])]
    .filter((e) => matchesExternalInspectionQuery(e, extQ));
  const extPackets = extList.reduce((sum, e) => sum + (Number(e.packets) || 0), 0);

  return `
    <div class="page-stack">
      <div class="page-header">
        <div>
          <div class="eyebrow">BANK PACKET AUDITS</div>
          <h1 class="page-title">Inspection</h1>
          <p class="page-sub">${subtab === 'external'
            ? 'Track external bank appraiser visits & packet counts (zero financial impact)'
            : `Track gold packet verification, bank share deduction & net income for ${esc(s.appraiser1Name)}`}</p>
        </div>
        ${subtab === 'external'
          ? `<button type="button" class="btn btn-primary" data-action="open-new-ext-insp">＋ Add External Inspection</button>`
          : `<button type="button" class="btn btn-primary" data-action="open-new-inspection">＋ Add Inspection</button>`}
      </div>

      <div class="tab-toggle-bar">
        <button type="button" class="filter-chip ${subtab === 'packet' ? 'active' : ''}" data-action="insp-subtab" data-value="packet">Paid Packet Inspections (${sorted.length})</button>
        <button type="button" class="filter-chip ${subtab === 'external' ? 'active' : ''}" data-action="insp-subtab" data-value="external">External Bank Inspections (${(store.externalInspections || []).length})</button>
      </div>

      ${subtab === 'external' ? `
        <div class="kpi-grid-3">
          <div class="kpi-card">
            <div class="kpi-label">EXTERNAL VISITS</div>
            <div class="kpi-value text-navy">${extList.length}</div>
            <div class="kpi-sub">Operational audit records</div>
          </div>
          <div class="kpi-card">
            <div class="kpi-label">PACKETS EVALUATED</div>
            <div class="kpi-value text-blue">${extPackets}</div>
            <div class="kpi-sub">Total packets across shown visits</div>
          </div>
          <div class="kpi-card">
            <div class="kpi-label">FINANCIAL IMPACT</div>
            <div class="kpi-value text-muted">None (₹0)</div>
            <div class="kpi-sub">Excluded from income &amp; settlements</div>
          </div>
        </div>

        <div class="toolbar-row">
          <div class="search-box">
            <span class="search-ico">⌕</span>
            <input type="text" class="search-input" placeholder="Search external inspections" value="${esc(ui.extInspSearch || '')}" data-input="ext-insp-search" />
          </div>
        </div>

        <div data-live-region="ext-insp-list">
          ${renderExternalInspectionsListHtml(store, ui)}
        </div>
      ` : `
        <div class="kpi-grid-3">
          <div class="kpi-card">
            <div class="kpi-label">TOTAL PACKETS VERIFIED</div>
            <div class="kpi-value text-navy">${totalPackets}</div>
            <div class="kpi-sub">${sorted.length} inspection visit(s)</div>
          </div>
          <div class="kpi-card">
            <div class="kpi-label">GROSS RECEIVED</div>
            <div class="kpi-value text-blue">${esc(formatInr(totalReceived))}</div>
            <div class="kpi-sub">Before bank share deduction</div>
          </div>
          <div class="kpi-card">
            <div class="kpi-label">${esc(s.appraiser1Name.toUpperCase())} NET INCOME</div>
            <div class="kpi-value text-emerald">${esc(formatInr(netA1))}</div>
            <div class="kpi-sub">After bank share (${s.bankMode === 'fixed' ? formatInr(s.bankShareValue) : s.bankShareValue + '%'})</div>
          </div>
        </div>

        ${sorted.length === 0 ? `
          <div class="empty-card">
            <div class="empty-title">No Inspections Recorded</div>
            <div class="empty-sub">Click "Add Inspection" to log a branch packet verification visit.</div>
          </div>
        ` : `
          <div class="table-card">
            <table class="data-table">
              <thead>
                <tr>
                  <th>Date</th>
                  <th>Branch</th>
                  <th class="ta-right">Packets</th>
                  <th class="ta-right">Rate/Pkt</th>
                  <th class="ta-right">Total Charge</th>
                  <th class="ta-right">Received</th>
                  <th class="ta-right">Bank Share</th>
                  <th class="ta-right">Net Income</th>
                  <th>Status</th>
                  <th class="ta-right">Actions</th>
                </tr>
              </thead>
              <tbody>
                ${sorted.map((i) => {
                  const bank = calculateBankShare(i, s);
                  const net = calculateInspectionNet(i, s);
                  const pendingDue = Math.max(0, roundTwoDecimals((Number(i.charge) || 0) - (Number(i.received) || 0)));
                  const isReceived = pendingDue <= 0 && (Number(i.charge) || 0) > 0;
                  const isPartial = pendingDue > 0 && (Number(i.received) || 0) > 0;
                  const st = isReceived ? 'Received' : isPartial ? 'Partial' : 'Receivable';
                  return `
                    <tr>
                      <td>${esc(formatDateDisplay(i.date))}</td>
                      <td class="fw-semibold text-navy">${esc(i.branch || s.branchName || '—')}</td>
                      <td class="ta-right fw-bold">${i.packets}</td>
                      <td class="ta-right">${esc(formatInr(i.rate))}</td>
                      <td class="ta-right">${esc(formatInr(i.charge))}</td>
                      <td class="ta-right fw-semibold">${esc(formatInr(i.received))}</td>
                      <td class="ta-right text-muted">${esc(formatInr(bank))}</td>
                      <td class="ta-right fw-bold text-emerald">${esc(formatInr(net))}</td>
                      <td>${statusBadge(st)}</td>
                      <td class="ta-right row-actions">
                        <button type="button" class="btn ${isReceived ? 'btn-outline' : 'btn-emerald'} btn-xs" data-action="toggle-inspection-status" data-id="${esc(i.id)}">${isReceived ? 'Mark Receivable' : 'Mark Received'}</button>
                        <button type="button" class="btn-icon" title="Edit Inspection" data-action="edit-inspection" data-id="${esc(i.id)}">✎</button>
                        <button type="button" class="btn-icon danger" title="Delete Inspection" data-action="delete-inspection" data-id="${esc(i.id)}">🗑</button>
                      </td>
                    </tr>
                  `;
                }).join('')}
              </tbody>
            </table>
          </div>
        `}
      `}
    </div>
  `;
}

// 5. SETTLEMENTS VIEW (5-level cascading filters + Record/Correct/Reverse + Audit Log)
export function renderSettlementsView(store, ui) {
  const s = store.settings;
  const summary = getDerivedCache(store).getSettlements();

  const fAcct = ui.settFilterAcct || '';
  const fYear = ui.settFilterYear || '';
  const fMonth = ui.settFilterMonth || '';
  const fWeek = ui.settFilterWeek || '';
  const fDay = ui.settFilterDay || '';

  const acctPayments = store.payments
    .filter((p) => !fAcct || p.acct === fAcct)
    .sort((a, b) => (b.date || '').localeCompare(a.date || '') || (b.createdAt || '').localeCompare(a.createdAt || ''));

  const years = [...new Set(acctPayments.map((p) => (p.date || '').slice(0, 4)).filter((y) => y.length === 4))].sort().reverse();
  const yearPayments = acctPayments.filter((p) => !fYear || (p.date || '').startsWith(fYear));
  const months = fYear ? [...new Set(yearPayments.map((p) => (p.date || '').slice(5, 7)).filter((m) => m.length === 2))].sort() : [];
  const monthPayments = yearPayments.filter((p) => !fMonth || (p.date || '').slice(5, 7) === fMonth);
  const weeks = fMonth ? [...new Set(monthPayments.map((p) => getWeekRangeMonToSat(p.date)[0]))].sort().reverse() : [];
  const weekPayments = monthPayments.filter((p) => !fWeek || getWeekRangeMonToSat(p.date)[0] === fWeek);
  const days = fWeek ? [...new Set(weekPayments.map((p) => p.date).filter(Boolean))].sort().reverse() : [];
  const visiblePayments = weekPayments.filter((p) => !fDay || p.date === fDay);
  const filteredTotalPaid = roundTwoDecimals(visiblePayments.filter((p) => p.status !== 'reversed').reduce((sum, p) => sum + (p.amount || 0), 0));

  const renderAcctCard = (title, badgeText, acctKey, bal, accentClass) => `
    <div class="panel-card">
      <div class="panel-head-row">
        <div>
          <div class="fw-bold text-navy fs-15">${esc(title)}</div>
          <div class="text-xs ${accentClass} fw-semibold">${esc(badgeText)}</div>
        </div>
        <div style="text-align:right">
          <div class="fs-18 fw-bold ${accentClass}">${esc(formatInr(bal.pending))}</div>
          ${bal.advance > 0 ? `<div class="text-xs text-blue fw-semibold">Advance: ${esc(formatInr(bal.advance))}</div>` : `<div class="text-xs text-muted">Pending Balance</div>`}
        </div>
      </div>
      <div class="mini-stat-row">
        <div class="mini-stat"><span>Accrued</span><strong>${esc(formatInr(bal.accrued))}</strong></div>
        <div class="mini-stat"><span>Paid So Far</span><strong class="text-emerald">${esc(formatInr(bal.paid))}</strong></div>
        <div class="mini-stat"><span>Pending</span><strong class="${accentClass}">${esc(formatInr(bal.pending))}</strong></div>
        ${bal.advance > 0 ? `<div class="mini-stat"><span>Advance</span><strong class="text-blue">${esc(formatInr(bal.advance))}</strong></div>` : ''}
      </div>
      <div class="settlement-card-actions">
        <button type="button" class="btn btn-primary" data-action="open-payment" data-acct="${acctKey}" data-preset="0" data-pay-mode="record">Record Payment</button>
        <button type="button" class="btn btn-emerald" data-action="open-payment" data-acct="${acctKey}" data-preset="${bal.pending}" data-pay-mode="settle" ${bal.pending <= 0 ? 'disabled' : ''}>${bal.pending > 0 ? `Settle Full (${esc(formatInr(bal.pending))})` : 'Settle Full'}</button>
      </div>
    </div>
  `;

  const monthName = (mm) => {
    const names = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];
    return names[Math.max(0, Number(mm) - 1)] || mm;
  };

  return `
    <div class="page-stack">
      <div class="page-header">
        <div>
          <div class="eyebrow">RUNNING ACCOUNT &amp; PAYOUTS</div>
          <h1 class="page-title">Settlement</h1>
          <p class="page-sub">Real-time appraiser &amp; helper balances, partial/full payouts, corrections &amp; audit trail</p>
        </div>
      </div>

      <div class="two-col-grid">
        ${renderAcctCard(`${s.appraiser2Name} (Appraiser 2)`, 'Independent settlements', 'a2', summary.a2, 'text-rose')}
        ${renderAcctCard(`${s.helperName} (Helper)`, 'Helper Settlement', 'hA1', summary.helper, 'text-amber')}
      </div>

      <div class="panel-card">
        <div class="panel-head-row">
          <div class="fw-bold text-navy">PAYMENT HISTORY &amp; AUDIT (5-Level Cascade Filters)</div>
          <span class="badge badge-emerald">Filtered Total Paid: ${esc(formatInr(filteredTotalPaid))}</span>
        </div>

        <div class="cascade-filters">
          <div class="chip-group">
            ${[['', 'All Accounts'], ['a2', s.appraiser2Name], ['hA1', s.helperName]].map(([k, lbl]) => `
              <button type="button" class="filter-chip ${fAcct === k ? 'active' : ''}" data-action="sett-filter-acct" data-value="${esc(k)}">${esc(lbl)}</button>
            `).join('')}
          </div>
          ${years.length ? `
            <div class="chip-group">
              <button type="button" class="filter-chip ${fYear === '' ? 'active' : ''}" data-action="sett-filter-year" data-value="">All Years</button>
              ${years.map((y) => `<button type="button" class="filter-chip ${fYear === y ? 'active' : ''}" data-action="sett-filter-year" data-value="${y}">${y}</button>`).join('')}
            </div>
          ` : ''}
          ${months.length ? `
            <div class="chip-group">
              <button type="button" class="filter-chip ${fMonth === '' ? 'active' : ''}" data-action="sett-filter-month" data-value="">All Months</button>
              ${months.map((m) => `<button type="button" class="filter-chip ${fMonth === m ? 'active' : ''}" data-action="sett-filter-month" data-value="${m}">${monthName(m)}</button>`).join('')}
            </div>
          ` : ''}
          ${weeks.length ? `
            <div class="chip-group">
              <button type="button" class="filter-chip ${fWeek === '' ? 'active' : ''}" data-action="sett-filter-week" data-value="">All Weeks</button>
              ${weeks.map((w) => `<button type="button" class="filter-chip ${fWeek === w ? 'active' : ''}" data-action="sett-filter-week" data-value="${w}">Wk ${formatDateDisplay(w)}</button>`).join('')}
            </div>
          ` : ''}
          ${days.length ? `
            <div class="chip-group">
              <button type="button" class="filter-chip ${fDay === '' ? 'active' : ''}" data-action="sett-filter-day" data-value="">All Days</button>
              ${days.map((d) => `<button type="button" class="filter-chip ${fDay === d ? 'active' : ''}" data-action="sett-filter-day" data-value="${d}">${formatDateDisplay(d)}</button>`).join('')}
            </div>
          ` : ''}
        </div>

        ${visiblePayments.length === 0 ? `
          <div class="empty-inline">No settlement payments match the current filters.</div>
        ` : `
          <div class="table-scroll">
            <table class="data-table">
              <thead>
                <tr>
                  <th>Date</th>
                  <th>Account</th>
                  <th class="ta-right">Amount</th>
                  <th>Note</th>
                  <th>Status</th>
                  <th class="ta-right">Actions</th>
                </tr>
              </thead>
              <tbody>
                ${visiblePayments.map((p) => {
                  const acctLabel = p.acct === 'a2' ? `${s.appraiser2Name} (Appraiser 2)` : `${s.helperName} (Helper)`;
                  const rev = p.status === 'reversed';
                  return `
                    <tr class="${rev ? 'row-muted' : ''}">
                      <td>${esc(formatDateDisplay(p.date))}</td>
                      <td class="fw-semibold">${esc(acctLabel)}</td>
                      <td class="ta-right fw-bold ${rev ? 'text-strike' : 'text-emerald'}">${esc(formatInr(p.amount))}</td>
                      <td>${esc(p.note || '—')}</td>
                      <td>${statusBadge(rev ? 'Reversed' : 'Paid')}</td>
                      <td class="ta-right row-actions">
                        <button type="button" class="btn btn-outline btn-xs" data-action="payment-log" data-id="${esc(p.id)}">Log</button>
                        ${!rev ? `
                          <button type="button" class="btn btn-outline btn-xs" data-action="payment-correct" data-id="${esc(p.id)}">Correct</button>
                          <button type="button" class="btn btn-danger-soft btn-xs" data-action="payment-reverse" data-id="${esc(p.id)}">Reverse</button>
                        ` : ''}
                      </td>
                    </tr>
                  `;
                }).join('')}
              </tbody>
            </table>
          </div>
        `}
      </div>
    </div>
  `;
}

// 6. RENEWALS VIEW
export function renderRenewalsListHtml(store, ui = {}) {
  const s = store.settings;
  const cache = getDerivedCache(store);
  const todayStr = cache.todayStr;
  const queue = cache.getActiveRenewalQueue();
  const custMap = cache.getCustMap();
  const q = (ui.renewalsSearch || '').trim().toLowerCase();
  const chip = ui.renewalsFilter || 'All';

  const visibleQueue = queue.filter((l) => {
    const st = getLoanRenewalState(l, todayStr);
    if (chip !== 'All' && st !== chip) return false;
    if (!q) return true;
    const cust = custMap.get(l.cid);
    return matchesLoanQuery(l, cust, q, todayStr);
  });

  if (visibleQueue.length === 0) {
    return `
      <div class="empty-card">
        <div class="empty-title">No Loans in Active Renewal Queue</div>
        <div class="empty-sub">All active loans within the ${s.reminderDays}-day reminder window are cleared.</div>
      </div>
    `;
  }
  return `
    <div class="table-card">
      <table class="data-table">
        <thead>
          <tr>
            <th>Ledger / Loan A/c</th>
            <th>Borrower</th>
            <th class="ta-right">Loan Amount</th>
            <th>Loan Date</th>
            <th>Due Date</th>
            <th>Urgency</th>
            <th class="ta-right">Actions</th>
          </tr>
        </thead>
        <tbody>
          ${visibleQueue.map((l) => {
            const cust = custMap.get(l.cid);
            const st = getLoanRenewalState(l, todayStr);
            return `
              <tr>
                <td>
                  <div class="fw-bold text-navy">${esc(l.ledger || '—')}</div>
                  ${l.loanAccountNumber ? `<div class="text-xs text-muted">${esc(l.loanAccountNumber)}</div>` : ''}
                </td>
                <td>
                  <div class="fw-semibold">${esc(cust?.name || 'Unknown Borrower')}</div>
                  <div class="text-xs text-muted">${esc(cust?.mobile || 'No mobile')}</div>
                </td>
                <td class="ta-right fw-bold">${esc(formatInr(l.amount))}</td>
                <td>${esc(formatDateDisplay(l.date))}</td>
                <td class="fw-semibold">${esc(formatDateDisplay(l.renewal))}</td>
                <td>${statusBadge(st)}</td>
                <td class="ta-right row-actions">
                  <button type="button" class="btn btn-outline btn-xs" data-action="open-reminder" data-id="${esc(l.id)}">📄 Reminder</button>
                  <button type="button" class="btn btn-primary btn-xs" data-action="open-renew-loan" data-id="${esc(l.id)}">Renew / Close</button>
                </td>
              </tr>
            `;
          }).join('')}
        </tbody>
      </table>
    </div>
  `;
}

export function renderRenewalsView(store, ui) {
  const s = store.settings;
  const cache = getDerivedCache(store);
  const todayStr = cache.todayStr;
  const queue = cache.getActiveRenewalQueue();
  const archived = cache.getArchivedLoans();
  const custMap = cache.getCustMap();

  const dueTodayCnt = queue.filter((l) => getLoanRenewalState(l, todayStr) === 'Due Today').length;
  const upcomingCnt = queue.filter((l) => getLoanRenewalState(l, todayStr) === 'Upcoming').length;
  const overdueCnt = queue.filter((l) => getLoanRenewalState(l, todayStr) === 'Overdue').length;
  const chip = ui.renewalsFilter || 'All';

  return `
    <div class="page-stack">
      <div class="page-header">
        <div>
          <div class="eyebrow">DUE TRACKING &amp; REMINDER POSTERS</div>
          <h1 class="page-title">Renewals</h1>
          <p class="page-sub">Upcoming &amp; overdue loans within ${s.reminderDays} day(s), Tamil/English notice posters &amp; closure archive</p>
        </div>
      </div>

      <div class="kpi-grid-3">
        <div class="kpi-card">
          <div class="kpi-label">DUE TODAY</div>
          <div class="kpi-value text-amber">${dueTodayCnt}</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">UPCOMING (≤ ${s.reminderDays}D)</div>
          <div class="kpi-value text-blue">${upcomingCnt}</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">OVERDUE</div>
          <div class="kpi-value text-rose">${overdueCnt}</div>
        </div>
      </div>

      <div class="toolbar-row wrap">
        <div class="search-box">
          <span class="search-ico">⌕</span>
          <input type="text" class="search-input" placeholder="Search renewals" value="${esc(ui.renewalsSearch || '')}" data-input="renewals-search" />
        </div>
        <div class="chip-group">
          ${['All', 'Overdue', 'Due Today', 'Upcoming'].map((f) => `
            <button type="button" class="filter-chip ${chip === f ? 'active' : ''}" data-action="renewals-filter" data-value="${f}">${f}</button>
          `).join('')}
        </div>
      </div>

      <div data-live-region="renewals-list">
        ${renderRenewalsListHtml(store, ui)}
      </div>

      ${archived.length > 0 ? `
        <div class="panel-card">
          <div class="panel-head-row">
            <div>
              <h2 class="panel-title">Renewed &amp; Closed Archive (${archived.length})</h2>
              <p class="panel-sub">Completed renewals, closed loans &amp; historical chain records</p>
            </div>
          </div>
          <div class="table-scroll">
            <table class="data-table">
              <thead>
                <tr>
                  <th>Ledger</th>
                  <th>Borrower</th>
                  <th class="ta-right">Amount</th>
                  <th>Date</th>
                  <th>Due Date</th>
                  <th>Status</th>
                  <th class="ta-right">Actions</th>
                </tr>
              </thead>
              <tbody>
                ${archived.slice(0, 40).map((l) => {
                  const cust = custMap.get(l.cid);
                  return `
                    <tr>
                      <td class="fw-semibold">${esc(l.ledger || '—')}</td>
                      <td>${esc(cust?.name || 'Unknown Borrower')}</td>
                      <td class="ta-right">${esc(formatInr(l.amount))}</td>
                      <td>${esc(formatDateDisplay(l.date))}</td>
                      <td>${esc(formatDateDisplay(l.renewal))}</td>
                      <td>${statusBadge(l.renewalStatus)}</td>
                      <td class="ta-right row-actions">
                        <button type="button" class="btn btn-outline btn-xs" data-action="view-loan" data-id="${esc(l.id)}">View</button>
                      </td>
                    </tr>
                  `;
                }).join('')}
              </tbody>
            </table>
          </div>
        </div>
      ` : ''}
    </div>
  `;
}

// 7. GOLD RATE CARD VIEW (Side-by-Side PC Layout + 1086x1448 PNG Preview)
export function renderRatesView(store, ui) {
  const s = store.settings;
  const r = ui.rateForm;
  const parsed22 = parseFloat(r.rate22) || 0;
  const agriPct = parseFloat(r.agriPct) || 85;
  const nonAgriPct = parseFloat(r.nonAgriPct) || 68;
  const nonAgriAbove5lPct = parseFloat(r.nonAgriAbove5lPct) || 65;
  const rounded22 = roundByMode(parsed22, r.rounding);
  const agriVal = roundByMode((rounded22 * agriPct) / 100, r.rounding);
  const nonAgriVal = roundByMode((rounded22 * nonAgriPct) / 100, r.rounding);
  const nonAgriAbove5lVal = roundByMode((rounded22 * nonAgriAbove5lPct) / 100, r.rounding);
  const isGroupUrl = isWhatsAppGroupUrl(s.rateWhatsapp);
  const whatsappClean = formatPhoneForWhatsApp(s.rateWhatsapp);
  const hasWhatsappTarget = isValidWhatsappTarget(s.rateWhatsapp, true);
  const hasUnsavedChanges = Boolean(r.dirty);

  return `
    <div class="page-stack">
      <div class="page-header">
        <div>
          <div class="eyebrow">DAILY BENCHMARK &amp; POSTER STUDIO</div>
          <h1 class="page-title">Gold Rate Card</h1>
          <p class="page-sub">Fetch live PNB gold rates, configure rounding, and export crisp 1086×1448 posters for WhatsApp</p>
        </div>
        <div class="btn-group wrap">
          <button type="button" class="btn btn-outline" data-action="rate-fetch" ${r.loading ? 'disabled' : ''}>
            ${r.loading ? 'Fetching...' : '↻ Refresh Live Rate'}
          </button>
          <button type="button" class="btn ${hasUnsavedChanges ? 'btn-emerald' : 'btn-outline'}" data-action="rate-save">
            ${hasUnsavedChanges ? '✓ Save Rate Settings*' : '✓ Save Rate Settings'}
          </button>
          <button type="button" class="btn btn-primary" data-action="rate-generate">✧ Save &amp; Generate Poster</button>
        </div>
      </div>

      ${r.bannerMsg ? `
        <div class="alert-banner ${r.bannerOk ? 'ok' : 'warn'}">${esc(r.bannerMsg)}</div>
      ` : ''}

      <div class="rate-desktop-split">
        <div class="panel-card">
          <div class="panel-head-row">
            <div>
              <h2 class="panel-title">Rate Configuration</h2>
              <p class="panel-sub">Poster Date: <strong>${esc(formatDateDisplay(r.rateDate))}</strong> · Auto-switches after 7:00 PM</p>
            </div>
            <div class="btn-group wrap">
              <span class="badge ${hasUnsavedChanges ? 'badge-amber' : 'badge-emerald'}" data-rate-kpi="saveStateBadge">${hasUnsavedChanges ? 'Unsaved draft' : 'Saved'}</span>
              <span class="badge badge-indigo">Date ${esc(formatDateDisplay(r.rateDate))}</span>
            </div>
          </div>

          <div class="form-grid-2">
            <label class="field">
              <span>Rate Date</span>
              <input type="date" value="${esc(r.rateDate)}" data-rate-input="rateDate" />
            </label>
            <label class="field">
              <span>22K Gold Rate (₹ / gm)</span>
              <input type="text" inputmode="decimal" value="${esc(r.rate22)}" data-rate-input="rate22" />
            </label>
            <label class="field">
              <span>Agri Advance %</span>
              <input type="text" inputmode="decimal" value="${esc(r.agriPct)}" data-rate-input="agriPct" />
            </label>
            <label class="field">
              <span>Non-Agri (≤5L) Advance %</span>
              <input type="text" inputmode="decimal" value="${esc(r.nonAgriPct)}" data-rate-input="nonAgriPct" />
            </label>
            <label class="field span-2">
              <span>Non-Agri (&gt;5L) Advance %</span>
              <input type="text" inputmode="decimal" value="${esc(r.nonAgriAbove5lPct)}" data-rate-input="nonAgriAbove5lPct" />
            </label>
          </div>

          <div class="field">
            <span>Rounding Mode</span>
            <div class="chip-group">
              ${[
                ['nearest', 'Nearest ₹'],
                ['up', 'Round Up'],
                ['down', 'Round Down'],
                ['truncate', 'Exact Integer']
              ].map(([m, lbl]) => `
                <button type="button" class="filter-chip ${r.rounding === m ? 'active' : ''}" data-action="rate-rounding" data-value="${m}">${lbl}</button>
              `).join('')}
            </div>
          </div>

          <div class="kpi-grid-4 compact">
            <div class="kpi-card">
              <div class="kpi-label">22K DISPLAY RATE</div>
              <div class="kpi-value text-navy" data-rate-kpi="rate22">${esc(formatInr(rounded22))}</div>
            </div>
            <div class="kpi-card">
              <div class="kpi-label" data-rate-kpi="agriLabel">AGRI (${agriPct}%)</div>
              <div class="kpi-value text-emerald" data-rate-kpi="agriVal">${esc(formatInr(agriVal))}</div>
            </div>
            <div class="kpi-card">
              <div class="kpi-label" data-rate-kpi="nonAgriLabel">NON-AGRI ≤5L (${nonAgriPct}%)</div>
              <div class="kpi-value text-amber" data-rate-kpi="nonAgriVal">${esc(formatInr(nonAgriVal))}</div>
            </div>
            <div class="kpi-card">
              <div class="kpi-label" data-rate-kpi="nonAgriAbove5lLabel">NON-AGRI &gt;5L (${nonAgriAbove5lPct}%)</div>
              <div class="kpi-value text-blue" data-rate-kpi="nonAgriAbove5lVal">${esc(formatInr(nonAgriAbove5lVal))}</div>
            </div>
          </div>

          <div class="info-box">
            <div><strong>Rate Source:</strong> ${esc(r.sourceVia || s.rateVia || 'Manual entry')}</div>
            <div><strong>Fetched Time:</strong> ${esc(r.fetchedAt || s.rateFetchedAt ? new Date(r.fetchedAt || s.rateFetchedAt).toLocaleString('en-IN') : 'Not fetched yet')}</div>
            <div><strong>WhatsApp Target:</strong> ${isGroupUrl ? 'WhatsApp Group Invite Link' : (hasWhatsappTarget && whatsappClean ? `+${esc(whatsappClean)}` : 'Not set (configure in Settings)')}</div>
          </div>

          <div class="btn-group wrap">
            <button type="button" class="btn btn-primary" data-action="rate-download" ${!r.posterDataUrl ? 'disabled' : ''}>⬇ Save Poster PNG</button>
            <button type="button" class="btn btn-outline" data-action="rate-copy" ${!r.posterDataUrl ? 'disabled' : ''}>📋 Copy Image to Clipboard</button>
            <button type="button" class="btn btn-emerald" data-action="rate-whatsapp">${isGroupUrl ? '💬 Open WhatsApp Group' : '💬 Open WhatsApp'}</button>
          </div>
        </div>

        <div class="panel-card poster-preview-card">
          <div class="panel-head-row">
            <h2 class="panel-title">Live Poster Preview</h2>
            <span class="text-xs text-muted">High-res export ready</span>
          </div>
          <div class="poster-stage">
            ${r.posterDataUrl
              ? `<img src="${esc(r.posterDataUrl)}" alt="Daily Gold Rate Poster" class="poster-preview-img" />`
              : `<div class="poster-placeholder">Enter a 22K rate and click "Save &amp; Generate Poster" to render the preview.</div>`}
          </div>
        </div>
      </div>
    </div>
  `;
}

function formatCompactInrJs(amount) {
  const num = Number(amount) || 0;
  const absAmt = Math.abs(num);
  const sign = num < 0 ? '−' : '';
  if (absAmt >= 100000) return `${sign}₹${roundTwoDecimals(absAmt / 100000)}L`;
  if (absAmt >= 1000) return `${sign}₹${roundTwoDecimals(absAmt / 1000)}k`;
  return formatInr(num);
}

function renderComparisonBarChartHtml(series, { leftLabel, rightLabel, leftColorClass = 'bar-fill-navy', rightColorClass = 'bar-fill-emerald', getLeft, getRight } = {}) {
  if (!series || series.length === 0) {
    return `<div class="empty-inline mt-8">No period bars in the selected range.</div>`;
  }
  const maxVal = Math.max(100, ...series.flatMap((pt) => [Math.abs(getLeft(pt) || 0), Math.abs(getRight(pt) || 0)]));
  const fitAll = series.length <= 12;
  return `
    <div class="adv-chart-wrap mt-8">
      <div class="adv-chart-legend">
        <span><i class="legend-dot ${leftColorClass}"></i> ${esc(leftLabel)}</span>
        <span><i class="legend-dot ${rightColorClass}"></i> ${esc(rightLabel)}</span>
        <span class="text-muted">Click any period bar to inspect underlying records</span>
      </div>
      <div class="${fitAll ? 'adv-bars-fit' : 'adv-bars-scroll'}">
        <div class="adv-bars-row ${fitAll ? 'fit-row' : ''}">
          ${series.map((pt) => {
            const lv = Number(getLeft(pt)) || 0;
            const rv = Number(getRight(pt)) || 0;
            const lp = lv !== 0 ? Math.max(6, Math.round((Math.abs(lv) / maxVal) * 100)) : 2;
            const rp = rv !== 0 ? Math.max(6, Math.round((Math.abs(rv) / maxVal) * 100)) : 2;
            return `
              <button type="button" class="adv-bar-group ${fitAll ? 'fit-item' : ''}" data-action="analytics-drilldown" data-key="${esc(pt.key)}" title="${esc(pt.label)}: ${esc(leftLabel)} ${esc(formatInr(lv))} · ${esc(rightLabel)} ${esc(formatInr(rv))}">
                <div class="adv-bar-vals">${lv !== 0 ? esc(formatCompactInrJs(lv)) : '₹0'}</div>
                <div class="adv-bar-pair">
                  <div class="adv-bar-track"><div class="adv-bar-fill ${leftColorClass}" style="height:${lp}%"></div></div>
                  <div class="adv-bar-track"><div class="adv-bar-fill ${rightColorClass}" style="height:${rp}%"></div></div>
                </div>
                <div class="adv-bar-lbl">${esc(pt.shortLabel || pt.label)}</div>
              </button>
            `;
          }).join('')}
        </div>
      </div>
    </div>
  `;
}

export function renderAnalyticsView(store, ui) {
  const s = store.settings;
  const now = new Date();
  const stats = getDerivedCache(store, now).getStats();
  const category = ['overall', 'appraiser1', 'appraiser2', 'helper'].includes(ui.analyticsCategory) ? ui.analyticsCategory : 'overall';
  const mode = ['weekly', 'monthly', 'yearly', 'custom'].includes(ui.analyticsMode) ? ui.analyticsMode : 'monthly';

  const adv = calculateAdvancedAnalytics({
    category,
    mode,
    fromKey: ui.analyticsFromKey || '',
    toKey: ui.analyticsToKey || '',
    customStartDate: ui.analyticsCustomStart || '',
    customEndDate: ui.analyticsCustomEnd || '',
    loans: store.loans,
    inspections: store.inspections,
    payments: store.payments,
    receivables: store.receivables,
    customers: store.customers,
    settings: s,
    today: now
  });

  const periodRangeBounds = adv.isRangeValid
    ? [adv.fromOption.startDate, adv.toOption.endDate]
    : [null, null];
  const periodTypeBreakdown = calculateLoanTypeBreakdown(store.loans, periodRangeBounds[0], periodRangeBounds[1]);
  const allTimeTypeBreakdown = calculateLoanTypeBreakdown(store.loans);
  const periodThresholdBreakdown = calculateLoanThresholdBreakdown(store.loans, s.feeThreshold, periodRangeBounds[0], periodRangeBounds[1]);
  const allTimeThresholdBreakdown = calculateLoanThresholdBreakdown(store.loans, s.feeThreshold);

  const categoryMeta = [
    ['overall', 'Overall'],
    ['appraiser1', 'AP1'],
    ['appraiser2', 'AP2'],
    ['helper', 'H']
  ];
  const activeCatLabel = (categoryMeta.find(([k]) => k === category) || categoryMeta[0])[1];
  const activeCatSubtitle = category === 'overall'
    ? 'Total Income (AP1 + AP2 + H)'
    : category === 'appraiser1'
    ? `AP1 · ${s.appraiser1Name}`
    : category === 'appraiser2'
    ? `AP2 · ${s.appraiser2Name}`
    : `H · ${s.helperName}`;

  const totalAuditCount = store.loans.length +
    store.inspections.length +
    store.payments.filter((x) => x.status !== 'reversed').length +
    store.receivables.reduce((sum, r) => sum + 1 + (r.payments?.length || 0), 0);
  const filteredAudit = ui.analyticsAuditExpanded ? buildFilteredAuditRows(store, ui) : [];

  const pendingRecs = store.receivables.filter((r) => (r.paid || 0) < (r.amount || 0));
  const maxTeamEarned = Math.max(1, ...(adv.teamComparisons || []).map((t) => Math.abs(t.totalEarned || 0)));
  const pc = adv.periodComparison;
  const deltaSign = pc && pc.deltaEarned >= 0 ? '+' : '−';
  const deltaPctTxt = pc && pc.deltaPercent !== null ? ` (${pc.deltaPercent >= 0 ? '+' : ''}${pc.deltaPercent}%)` : '';
  const visibleSeriesRows = ui.analyticsShowAllPeriods || adv.series.length <= 8 ? adv.series : adv.series.slice(0, 8);

  return `
    <div class="page-stack">
      <div class="page-header">
        <div>
          <div class="eyebrow">PERFORMANCE &amp; LEDGER</div>
          <h1 class="page-title">Analytics &amp; Reports</h1>
          <p class="page-sub">Clear category analytics, custom date ranges, Helper allocations, and team performance insights</p>
        </div>
        <div class="btn-group">
          <button type="button" class="btn btn-outline" data-action="open-add-receivable">＋ Income Adjustment</button>
          <button type="button" class="btn btn-primary" data-action="export-backup">⬇ Export Backup</button>
        </div>
      </div>

      <!-- Compact Portfolio Overview Strip -->
      <div class="kpi-grid-4 compact">
        <div class="kpi-card">
          <div class="kpi-label">THIS MONTH (${esc(s.appraiser1Name)})</div>
          <div class="kpi-value text-emerald">${esc(formatInr(stats.monthTotal))}</div>
          <div class="kpi-sub">Week: ${esc(formatInr(stats.weekTotal))}</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">THIS YEAR</div>
          <div class="kpi-value text-navy">${esc(formatInr(stats.yearTotal))}</div>
          <div class="kpi-sub">Avg/mo: ${esc(formatInr(stats.avgMonthly))}</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">TOTAL CUSTOMERS</div>
          <div class="kpi-value text-navy">${store.customers.length}</div>
          <div class="kpi-sub">Pending recv: ${esc(formatInr(stats.pendingToReceive))}</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">TOTAL GOLD LOANS</div>
          <div class="kpi-value text-blue">${store.loans.length}</div>
          <div class="kpi-sub">All-time net: ${esc(formatInr(stats.allTimeTotal))}</div>
        </div>
      </div>

      <!-- Main Analytics Workspace -->
      <div class="panel-card">
        <div class="panel-head-row wrap">
          <div>
            <h2 class="panel-title">Financial Analytics · ${esc(activeCatLabel)}</h2>
            <p class="panel-sub">${esc(formatDateDisplay(adv.fromOption.startDate))} – ${esc(formatDateDisplay(adv.toOption.endDate))} · ${esc(activeCatSubtitle)}</p>
          </div>
          <div class="chip-group">
            ${[['weekly', 'Weekly'], ['monthly', 'Monthly'], ['yearly', 'Yearly'], ['custom', 'Custom Range']].map(([mKey, mLbl]) => `
              <button type="button" class="filter-chip ${mode === mKey ? 'active' : ''}" data-action="analytics-mode" data-value="${mKey}">${mLbl}</button>
            `).join('')}
          </div>
        </div>

        <div class="chip-group mt-8">
          ${categoryMeta.map(([cKey, cLbl]) => `
            <button type="button" class="filter-chip ${category === cKey ? 'active' : ''}" data-action="analytics-category" data-value="${cKey}">${esc(cLbl)}</button>
          `).join('')}
        </div>

        ${mode === 'custom' ? `
          <div class="custom-date-bar mt-12">
            <label class="field">
              <span>Start Date</span>
              <input type="date" value="${esc(adv.fromOption.startDate)}" data-analytics-date="start" />
            </label>
            <label class="field">
              <span>End Date</span>
              <input type="date" value="${esc(adv.toOption.endDate)}" data-analytics-date="end" />
            </label>
            <div class="preset-chip-wrap">
              <span class="field-hint-lbl">Quick Presets</span>
              <div class="chip-group">
                <button type="button" class="filter-chip" data-action="analytics-custom-preset" data-value="6">Last 7 Days</button>
                <button type="button" class="filter-chip" data-action="analytics-custom-preset" data-value="month">This Month</button>
                <button type="button" class="filter-chip" data-action="analytics-custom-preset" data-value="29">Last 30 Days</button>
                <button type="button" class="filter-chip" data-action="analytics-custom-preset" data-value="89">Last 90 Days</button>
              </div>
            </div>
          </div>
        ` : `
          <div class="form-grid-2 mt-12">
            <label class="field">
              <span>From (${mode === 'weekly' ? 'Mon–Sun Week' : mode === 'monthly' ? 'Month' : 'Year'})</span>
              <select data-analytics-select="from">
                ${adv.options.map((opt) => `<option value="${esc(opt.key)}" ${adv.fromOption.key === opt.key ? 'selected' : ''}>${esc(opt.label)}</option>`).join('')}
              </select>
            </label>
            <label class="field">
              <span>To (${mode === 'weekly' ? 'Mon–Sun Week' : mode === 'monthly' ? 'Month' : 'Year'})</span>
              <select data-analytics-select="to">
                ${adv.options.map((opt) => `<option value="${esc(opt.key)}" ${adv.toOption.key === opt.key ? 'selected' : ''}>${esc(opt.label)}</option>`).join('')}
              </select>
            </label>
          </div>
        `}

        ${!adv.isRangeValid ? `
          <div class="alert-banner warn mt-12">Invalid period range: Start date (${esc(adv.fromOption.label)}) cannot be later than End date (${esc(adv.toOption.label)}).</div>
        ` : `
          <div class="fw-bold text-navy fs-13 mt-12">Income &amp; Settlement Trend (${esc(activeCatLabel)})</div>
          ${renderComparisonBarChartHtml(adv.series, {
            leftLabel: category === 'helper' ? 'Share Earned' : 'Earned',
            rightLabel: category === 'helper' ? 'Settlement Paid' : 'Settled / Received',
            leftColorClass: 'bar-fill-navy',
            rightColorClass: 'bar-fill-emerald',
            getLeft: (pt) => pt.earned,
            getRight: (pt) => pt.settled
          })}

          <div class="section-divider"></div>
          <div class="panel-head-row" style="margin-bottom:6px">
            <div class="fw-bold text-navy fs-13">Period-by-Period Summary (${adv.series.length})</div>
            ${adv.series.length > 8 ? `
              <button type="button" class="btn btn-outline btn-xs" data-action="toggle-analytics-periods">
                ${ui.analyticsShowAllPeriods ? 'Show fewer' : `Show all ${adv.series.length}`}
              </button>
            ` : ''}
          </div>
          <div class="table-scroll mt-8">
            <table class="data-table compact">
              <thead>
                <tr>
                  <th>Period</th>
                  <th>Dates</th>
                  <th class="ta-right">Earned</th>
                  <th class="ta-right">Settled</th>
                  <th class="ta-right">Pending</th>
                  <th class="ta-right">Inspect</th>
                </tr>
              </thead>
              <tbody>
                ${visibleSeriesRows.map((pt) => `
                  <tr class="clickable-row" data-action="analytics-drilldown" data-key="${esc(pt.key)}">
                    <td class="fw-bold text-navy">${esc(pt.label)}</td>
                    <td class="text-xs text-muted">${esc(formatDateDisplay(pt.startDate))} – ${esc(formatDateDisplay(pt.endDate))}</td>
                    <td class="ta-right fw-semibold">${esc(formatInr(pt.earned))}</td>
                    <td class="ta-right text-emerald fw-semibold">${esc(formatInr(pt.settled))}</td>
                    <td class="ta-right text-amber fw-semibold">${esc(formatInr(pt.pending))}</td>
                    <td class="ta-right"><button type="button" class="btn btn-outline btn-xs" data-action="analytics-drilldown" data-key="${esc(pt.key)}">Records</button></td>
                  </tr>
                `).join('')}
              </tbody>
            </table>
          </div>

          <div class="section-divider"></div>
          <button type="button" class="collapsible-header-btn" data-action="toggle-analytics-history" aria-expanded="${ui.analyticsHistoryExpanded ? 'true' : 'false'}">
            <div>
              <div class="fw-bold text-navy fs-13">Detailed Category History (${adv.history.length})</div>
              <div class="text-xs text-muted">Appraisals, inspections, adjustments &amp; settlements for ${esc(activeCatLabel)}</div>
            </div>
            <span class="btn btn-outline btn-xs">${ui.analyticsHistoryExpanded ? '▾ Collapse' : '▸ Expand'}</span>
          </button>
          ${ui.analyticsHistoryExpanded ? `
            <div class="audit-list mt-8">
              ${adv.history.length === 0 ? `<div class="empty-inline">No entries in selected range.</div>` : adv.history.slice(0, 100).map((it) => `
                <div class="audit-row" style="flex-direction:row;justify-content:space-between;align-items:center">
                  <div>
                    <div class="fw-bold text-navy">${esc(it.title)}</div>
                    <div class="text-xs text-muted">${esc(formatDateDisplay(it.date))} · ${esc(it.subtitle)}${it.secondaryLabel ? ` · ${esc(it.secondaryLabel)}` : ''}</div>
                  </div>
                  <div class="fw-bold ${it.amount < 0 ? 'text-rose' : 'text-emerald'}">${esc(formatInr(it.amount))}</div>
                </div>
              `).join('')}
            </div>
          ` : ''}
        `}
      </div>

      ${adv.isRangeValid && (adv.teamComparisons || []).length > 0 ? `
        <!-- Separate Team Comparison & Insights Section BELOW Main Summaries -->
        <div class="panel-card" data-analytics-section="team-comparison">
          <div class="panel-head-row wrap">
            <div>
              <div class="eyebrow">TEAM COMPARISON &amp; INSIGHTS</div>
              <h2 class="panel-title">${esc(s.appraiser1Name)} vs ${esc(s.appraiser2Name)} vs ${esc(s.helperName)}</h2>
              <p class="panel-sub">Loan fee splits vs Inspection net income &amp; period-over-period comparison (${esc(formatDateDisplay(adv.fromOption.startDate))} – ${esc(formatDateDisplay(adv.toOption.endDate))})</p>
            </div>
            ${pc ? `
              <div class="period-delta-pill ${pc.deltaEarned >= 0 ? 'positive' : 'negative'}">
                <strong>${deltaSign}${esc(formatInr(Math.abs(pc.deltaEarned)))}${esc(deltaPctTxt)}</strong>
                <span>vs prior (${esc(pc.previousLabel)}: ${esc(formatInr(pc.previousEarned))})</span>
              </div>
            ` : ''}
          </div>

          <div class="team-compare-grid mt-8">
            ${adv.teamComparisons.map((person) => {
              const barWidth = person.totalEarned > 0 ? Math.max(4, Math.round((Math.abs(person.totalEarned) / maxTeamEarned) * 100)) : 0;
              const accentClass = person.key === 'appraiser1' ? 'fill-indigo' : person.key === 'appraiser2' ? 'fill-blue' : 'fill-amber';
              const roleLabel = person.key === 'appraiser1' ? 'AP1' : person.key === 'appraiser2' ? 'AP2' : 'H';
              return `
                <div class="subpanel-box team-person-card">
                  <div class="panel-head-row" style="margin-bottom:4px">
                    <div>
                      <div class="text-xs fw-bold text-muted">${roleLabel}</div>
                      <div class="fw-black text-navy fs-15">${esc(person.name)}</div>
                    </div>
                    <div class="fw-black text-navy fs-18">${esc(formatInr(person.totalEarned))}</div>
                  </div>
                  <div class="compare-meter-track">
                    <div class="compare-meter-fill ${accentClass}" style="width:${barWidth}%"></div>
                  </div>
                  <div class="team-person-rows mt-8">
                    <div><span>Loan Fee Split</span><strong>${esc(formatInr(person.loanEarned))}</strong></div>
                    ${person.key === 'appraiser1' || person.inspectionEarned !== 0 ? `<div><span>Inspection Net (100%)</span><strong class="text-teal">${esc(formatInr(person.inspectionEarned))}</strong></div>` : ''}
                    ${person.adjustmentNet !== 0 ? `<div><span>Adjustments</span><strong class="text-rose">${esc(formatInr(person.adjustmentNet))}</strong></div>` : ''}
                    <div class="row-divider"></div>
                    <div><span>Settled / Paid</span><strong class="text-emerald">${esc(formatInr(person.settled))}</strong></div>
                    <div><span>Pending</span><strong class="${person.pending > 0 ? 'text-rose' : 'text-muted'}">${esc(formatInr(person.pending))}</strong></div>
                  </div>
                  ${person.key !== 'helper' && person.helperPendingAllocation > 0 ? `
                    <div class="helper-share-pill mt-8">
                      ${esc(s.helperName)} Pending Share (÷2): ${esc(formatInr(person.helperPendingAllocation))}
                    </div>
                  ` : ''}
                </div>
              `;
            }).join('')}
          </div>

          ${(adv.insights || []).length > 0 ? `
            <div class="subpanel-box mt-12">
              <div class="fw-bold text-navy fs-13" style="margin-bottom:6px">Key Financial Insights</div>
              <ul class="insights-list">
                ${adv.insights.map((line) => `<li>${esc(line)}</li>`).join('')}
              </ul>
            </div>
          ` : ''}
        </div>
      ` : ''}

      <div class="two-col-grid">
        <div class="panel-card" data-analytics-section="pa-pf-breakdown">
          <div class="panel-head-row wrap">
            <div>
              <h2 class="panel-title">PA &amp; PF Loan Counts</h2>
              <p class="panel-sub">Loans grouped by PA and PF</p>
            </div>
          </div>
          <div class="two-col-grid">
            <div class="subpanel-box">
              <div class="panel-head-row" style="margin-bottom:6px">
                <span class="badge badge-teal">PA</span>
                <span class="text-xs fw-bold text-teal">${allTimeTypeBreakdown.pa.count} loans</span>
              </div>
              <div class="mini-stat-row">
                <div class="mini-stat"><span>All-Time</span><strong>${allTimeTypeBreakdown.pa.count}</strong></div>
                <div class="mini-stat"><span>Period</span><strong class="text-teal">${periodTypeBreakdown.pa.count}</strong></div>
              </div>
            </div>
            <div class="subpanel-box">
              <div class="panel-head-row" style="margin-bottom:6px">
                <span class="badge badge-indigo">PF</span>
                <span class="text-xs fw-bold text-navy">${allTimeTypeBreakdown.pf.count} loans</span>
              </div>
              <div class="mini-stat-row">
                <div class="mini-stat"><span>All-Time</span><strong>${allTimeTypeBreakdown.pf.count}</strong></div>
                <div class="mini-stat"><span>Period</span><strong class="text-navy">${periodTypeBreakdown.pf.count}</strong></div>
              </div>
            </div>
          </div>
          ${allTimeTypeBreakdown.untagged.count > 0 ? `
            <div class="text-xs text-muted mt-8">Untagged legacy loans: ${allTimeTypeBreakdown.untagged.count}</div>
          ` : ''}
        </div>

        <div class="panel-card" data-analytics-section="threshold-breakdown">
          <div class="panel-head-row wrap">
            <div>
              <h2 class="panel-title">Loan Threshold Counts</h2>
              <p class="panel-sub">Configured threshold: ${esc(formatInr(allTimeThresholdBreakdown.threshold))}</p>
            </div>
          </div>
          <div class="two-col-grid">
            <div class="subpanel-box">
              <div class="panel-head-row" style="margin-bottom:6px">
                <span class="badge badge-amber">Above (&gt; ${esc(formatInr(allTimeThresholdBreakdown.threshold))})</span>
                <span class="text-xs fw-bold text-amber">${allTimeThresholdBreakdown.above.count} loans</span>
              </div>
              <div class="mini-stat-row">
                <div class="mini-stat"><span>All-Time</span><strong>${allTimeThresholdBreakdown.above.count}</strong></div>
                <div class="mini-stat"><span>Period</span><strong class="text-amber">${periodThresholdBreakdown.above.count}</strong></div>
              </div>
            </div>
            <div class="subpanel-box">
              <div class="panel-head-row" style="margin-bottom:6px">
                <span class="badge badge-blue">Below (≤ ${esc(formatInr(allTimeThresholdBreakdown.threshold))})</span>
                <span class="text-xs fw-bold text-blue">${allTimeThresholdBreakdown.below.count} loans</span>
              </div>
              <div class="mini-stat-row">
                <div class="mini-stat"><span>All-Time</span><strong>${allTimeThresholdBreakdown.below.count}</strong></div>
                <div class="mini-stat"><span>Period</span><strong class="text-blue">${periodThresholdBreakdown.below.count}</strong></div>
              </div>
            </div>
          </div>
        </div>
      </div>

      <div class="panel-card">
        <h2 class="panel-title">Pending Receivables &amp; Adjustments</h2>
        <div class="mini-stat-row">
          <div class="mini-stat"><span>Unpaid Loans</span><strong>${esc(formatInr(stats.pendLoans))}</strong></div>
          <div class="mini-stat"><span>Inspections</span><strong>${esc(formatInr(stats.pendInsp))}</strong></div>
          <div class="mini-stat"><span>Income Adj.</span><strong class="text-amber">${esc(formatInr(stats.pendRec))}</strong></div>
          <div class="mini-stat"><span>Total Pending</span><strong class="text-rose">${esc(formatInr(stats.pendingToReceive))}</strong></div>
        </div>
        ${pendingRecs.length > 0 ? `
          <div class="pending-rec-list">
            ${pendingRecs.map((r) => `
              <div class="pending-rec-item">
                <div>
                  <div class="fw-semibold text-navy">${esc(r.description || r.id)}</div>
                  <div class="text-xs text-muted">${esc(formatDateDisplay(r.sourceDate))} · Due ${esc(formatInr(Math.max(0, r.amount - r.paid)))} of ${esc(formatInr(r.amount))}</div>
                </div>
                <button type="button" class="btn btn-primary btn-xs" data-action="open-rec-receipt" data-id="${esc(r.id)}">Receive</button>
              </div>
            `).join('')}
          </div>
        ` : `<div class="empty-inline">No pending income adjustments.</div>`}
      </div>

      <div class="panel-card" data-analytics-section="audit-history">
        <button type="button" class="collapsible-header-btn" data-action="toggle-analytics-audit" aria-expanded="${ui.analyticsAuditExpanded ? 'true' : 'false'}">
          <div>
            <h2 class="panel-title">Financial Audit &amp; Transactions History (${ui.analyticsAuditExpanded ? filteredAudit.length : totalAuditCount})</h2>
            <p class="panel-sub">${ui.analyticsAuditExpanded ? 'Click to collapse transaction ledger' : 'Click to expand transaction ledger'}</p>
          </div>
          <span class="btn btn-outline btn-xs">${ui.analyticsAuditExpanded ? '▾ Collapse' : '▸ Expand'}</span>
        </button>
        ${ui.analyticsAuditExpanded ? `
          <div class="mt-12">
            <div class="search-box small" style="margin-bottom:12px">
              <span class="search-ico">⌕</span>
              <input type="text" class="search-input" placeholder="Search audit log" value="${esc(ui.analyticsSearch || '')}" data-input="analytics-search" />
            </div>
            <div data-live-region="analytics-audit-list">
              ${renderAnalyticsAuditTableHtml(s, filteredAudit)}
            </div>
          </div>
        ` : ''}
      </div>
    </div>
  `;
}

function buildFilteredAuditRows(store, ui = {}) {
  const s = store.settings;
  const custMap = getDerivedCache(store).getCustMap();
  const auditQ = (ui.analyticsSearch || '').trim().toLowerCase();
  const auditRows = [];
  for (const l of store.loans) {
    const alloc = allocateFee(l.charge, s);
    auditRows.push({
      date: l.date,
      type: 'Loan charge',
      ref: l.ledger,
      who: custMap.get(l.cid)?.name || 'Unknown Borrower',
      gross: alloc.charge,
      a1: alloc.a1,
      st: getReceiptStatus(l.charge, l.received)
    });
  }
  for (const i of store.inspections) {
    auditRows.push({
      date: i.date,
      type: 'Inspection',
      ref: i.branch,
      who: `${i.packets} pkts`,
      gross: i.charge,
      a1: calculateInspectionNet(i, s),
      st: getReceiptStatus(i.charge, i.received)
    });
  }
  for (const p of store.payments.filter((x) => x.status !== 'reversed')) {
    auditRows.push({
      date: p.date,
      type: 'Settlement payment',
      ref: p.acct === 'a2' ? s.appraiser2Name : s.helperName,
      who: p.note,
      gross: p.amount,
      a1: null,
      st: 'Paid'
    });
  }
  for (const r of store.receivables) {
    const recAlloc = allocateFee(r.amount, s);
    auditRows.push({
      date: r.sourceDate,
      type: 'Income adjustment',
      ref: r.description || r.id,
      who: '',
      gross: -r.amount,
      a1: -recAlloc.a1,
      st: r.paid >= r.amount ? 'Settled' : 'Pending'
    });
    for (const rp of r.payments || []) {
      const pAlloc = allocateFee(rp.amount, s);
      auditRows.push({
        date: rp.date,
        type: 'Adjustment received',
        ref: r.description || r.id,
        who: rp.reference,
        gross: rp.amount,
        a1: pAlloc.a1,
        st: 'Paid'
      });
    }
  }
  auditRows.sort((a, b) => (b.date || '').localeCompare(a.date || ''));
  return auditQ
    ? auditRows.filter((row) => [row.type, row.ref, row.who, row.st, row.date, formatDateDisplay(row.date)].some((v) => String(v || '').toLowerCase().includes(auditQ)))
    : auditRows;
}

function renderAnalyticsAuditTableHtml(s, filteredAudit) {
  return `
    <div class="table-scroll">
      <table class="data-table">
        <thead>
          <tr>
            <th>Date</th>
            <th>Type</th>
            <th>Reference</th>
            <th>Party / Details</th>
            <th class="ta-right">Gross</th>
            <th class="ta-right">${esc(s.appraiser1Name)} Net</th>
            <th>Status</th>
          </tr>
        </thead>
        <tbody>
          ${filteredAudit.slice(0, 120).map((row) => `
            <tr>
              <td>${esc(formatDateDisplay(row.date))}</td>
              <td class="fw-semibold">${esc(row.type)}</td>
              <td>${esc(row.ref || '—')}</td>
              <td>${esc(row.who || '—')}</td>
              <td class="ta-right fw-semibold">${esc(formatInr(row.gross))}</td>
              <td class="ta-right ${row.a1 !== null ? 'text-emerald fw-bold' : 'text-muted'}">${row.a1 !== null ? esc(formatInr(row.a1)) : '—'}</td>
              <td>${statusBadge(row.st)}</td>
            </tr>
          `).join('')}
        </tbody>
      </table>
    </div>
  `;
}

export function renderAnalyticsAuditListHtml(store, ui = {}) {
  return renderAnalyticsAuditTableHtml(store.settings, buildFilteredAuditRows(store, ui));
}

// 9. SETTINGS VIEW
export function renderSettingsView(store, ui) {
  const s = store.settings;
  const f = ui.settingsForm;
  const splitSum = roundTwoDecimals((parseFloat(f.split1) || 0) + (parseFloat(f.split2) || 0) + (parseFloat(f.splitHelper) || 0));
  const splitValid = Math.abs(splitSum - 100) < 0.01;
  const pendingDrivePhotos = store.photos.filter(
    (p) => (p.mimeType === 'image/jpeg' || p.mimeType === 'application/pdf') &&
      (p.storageProvider !== 'gdrive' || !p.cloudUrl) &&
      p.dataUrl.includes('base64,')
  ).length;
  const user = store.currentUser;
  const cs = s.cloudStorage;

  return `
    <div class="page-stack">
      <div class="page-header">
        <div>
          <div class="eyebrow">APPRAISAL RULES, CLOUD &amp; BACKUP</div>
          <h1 class="page-title">Settings</h1>
          <p class="page-sub">Configure appraiser splits, bank charges, Google Drive backup, holidays &amp; full JSON backups</p>
        </div>
        <button type="button" class="btn btn-primary" data-action="save-all-settings">✓ Save All Settings</button>
      </div>

      ${ui.settingsBanner ? `
        <div class="alert-banner ${ui.settingsBanner.ok ? 'ok' : 'warn'}">${esc(ui.settingsBanner.text)}</div>
      ` : ''}

      <div class="two-col-grid">
        <!-- Cloud & Settings Synchronization -->
        <div class="panel-card">
          <div class="panel-head-row">
            <h2 class="panel-title">Settings Sync &amp; Google Account</h2>
            ${user
              ? `<span class="badge ${store.settingsSyncStatus?.kind === 'conflict' || store.settingsSyncStatus?.kind === 'pending' ? 'badge-amber' : store.settingsSyncStatus?.kind === 'error' ? 'badge-rose' : 'badge-emerald'}">${
                  store.settingsSyncStatus?.kind === 'restored'
                    ? 'Restored'
                    : store.settingsSyncStatus?.kind === 'conflict'
                      ? 'Conflict Resolved'
                      : store.settingsSyncStatus?.kind === 'pending'
                        ? 'Queued'
                        : store.settingsSyncStatus?.kind === 'syncing'
                          ? 'Syncing...'
                          : store.settingsSyncStatus?.kind === 'error'
                            ? 'Sync Issue'
                            : 'Settings Synced'
                }</span>`
              : `<span class="badge badge-slate">Local Only</span>`}
          </div>
          <div class="info-box">
            <div><strong>Account:</strong> ${user ? esc(user.email || user.displayName || user.uid) : 'Not signed in (running in local PC mode)'}</div>
            <div><strong>Settings Sync:</strong> ${esc(store.settingsSyncStatus?.message || (user ? 'Ready' : 'Local only'))}</div>
            ${(store.settingsSyncStatus?.lastSyncedAt || s.updatedAt) ? `<div><strong>Last Updated:</strong> ${esc(formatDateTimeDisplay(store.settingsSyncStatus?.lastSyncedAt || s.updatedAt))}</div>` : ''}
            ${store.settingsSyncStatus?.conflictNote ? `<div class="text-amber"><strong>Conflict Note:</strong> ${esc(store.settingsSyncStatus.conflictNote)}</div>` : ''}
            <div><strong>Isolation:</strong> Settings sync independently per Google account and never overwrite loans, customers, or financial records.</div>
            <div><strong>Workspace Status:</strong> ${esc(store.syncStatus.message || 'Ready')} ${store.syncStatus.pendingCount > 0 ? `(${store.syncStatus.pendingCount} queued)` : ''}</div>
          </div>
          <div class="btn-group wrap mt-12">
            ${user ? `
              <button type="button" class="btn btn-outline" data-action="sync-settings-only">↻ Sync Settings Now</button>
              <button type="button" class="btn btn-primary" data-action="sync-now">↻ Sync All Data</button>
              <button type="button" class="btn btn-outline" data-action="switch-account">⇄ Switch Account</button>
              <button type="button" class="btn btn-danger-soft" data-action="sign-out">Sign Out</button>
            ` : `
              <button type="button" class="btn btn-primary" data-action="sign-in">Sign In with Google</button>
            `}
          </div>
        </div>

        <!-- Names & Splits -->
        <div class="panel-card">
          <div class="panel-head-row">
            <h2 class="panel-title">Names &amp; Income Split</h2>
            <span class="badge ${splitValid ? 'badge-emerald' : 'badge-rose'}">Total: ${splitSum}%</span>
          </div>
          <div class="form-grid-2">
            <label class="field"><span>Appraiser 1 Name</span><input type="text" value="${esc(f.appraiser1Name)}" data-settings-input="appraiser1Name" /></label>
            <label class="field"><span>Appraiser 1 Share %</span><input type="text" inputmode="decimal" value="${esc(f.split1)}" data-settings-input="split1" /></label>
            <label class="field"><span>Appraiser 2 Name</span><input type="text" value="${esc(f.appraiser2Name)}" data-settings-input="appraiser2Name" /></label>
            <label class="field"><span>Appraiser 2 Share %</span><input type="text" inputmode="decimal" value="${esc(f.split2)}" data-settings-input="split2" /></label>
            <label class="field"><span>Helper Name</span><input type="text" value="${esc(f.helperName)}" data-settings-input="helperName" /></label>
            <label class="field"><span>Helper Share %</span><input type="text" inputmode="decimal" value="${esc(f.splitHelper)}" data-settings-input="splitHelper" /></label>
          </div>
        </div>

        <!-- Loan Appraisal Charge Rules & Bank Share -->
        <div class="panel-card">
          <h2 class="panel-title">Appraisal Charge &amp; Bank Share Rules</h2>
          <div class="form-grid-2 mt-12">
            <label class="field">
              <span>Fee Mode</span>
              <select data-settings-input="feeMode">
                <option value="fixed" ${f.feeMode === 'fixed' ? 'selected' : ''}>Fixed Tiered</option>
                <option value="percent" ${f.feeMode === 'percent' ? 'selected' : ''}>Percentage</option>
              </select>
            </label>
            <label class="field">
              <span>Threshold Loan Amount (₹)</span>
              <input type="text" inputmode="decimal" value="${esc(f.feeThreshold)}" data-settings-input="feeThreshold" />
            </label>
            <label class="field"><span>Standard Fee (₹)</span><input type="text" inputmode="decimal" value="${esc(f.feeStandard)}" data-settings-input="feeStandard" /></label>
            <label class="field"><span>High Tier Fee (₹)</span><input type="text" inputmode="decimal" value="${esc(f.feeHigh)}" data-settings-input="feeHigh" /></label>
            <label class="field"><span>Percentage (%)</span><input type="text" inputmode="decimal" value="${esc(f.feePercent)}" data-settings-input="feePercent" /></label>
            <label class="field"><span>Min Cap (₹)</span><input type="text" inputmode="decimal" value="${esc(f.feeMin)}" data-settings-input="feeMin" /></label>
            <label class="field"><span>Max Cap (₹)</span><input type="text" inputmode="decimal" value="${esc(f.feeMax)}" data-settings-input="feeMax" /></label>
            <label class="field">
              <span>Inspection Bank Mode</span>
              <select data-settings-input="bankMode">
                <option value="percent" ${f.bankMode === 'percent' ? 'selected' : ''}>Percent (%)</option>
                <option value="fixed" ${f.bankMode === 'fixed' ? 'selected' : ''}>Fixed (₹)</option>
              </select>
            </label>
            <label class="field"><span>Bank Share Value</span><input type="text" inputmode="decimal" value="${esc(f.bankShareValue)}" data-settings-input="bankShareValue" /></label>
          </div>
        </div>

        <!-- Branch, Inspection & WhatsApp -->
        <div class="panel-card">
          <h2 class="panel-title">Inspection, Branch &amp; Gold Rate WhatsApp</h2>
          <div class="form-grid-2 mt-12">
            <label class="field"><span>Branch Name</span><input type="text" value="${esc(f.branchName)}" data-settings-input="branchName" /></label>
            <label class="field"><span>Branch Code</span><input type="text" value="${esc(f.branchCode)}" data-settings-input="branchCode" /></label>
            <label class="field"><span>Packet Rate (₹ / packet)</span><input type="text" inputmode="decimal" value="${esc(f.packetRate)}" data-settings-input="packetRate" /></label>
            <label class="field"><span>Renewal Window (days)</span><input type="text" inputmode="numeric" value="${esc(f.reminderDays)}" data-settings-input="reminderDays" /></label>
            <label class="field">
              <span>Gold Rate WhatsApp (Number / Group Link)</span>
              <input type="text" inputmode="text" maxlength="200" value="${esc(f.rateWhatsapp)}" data-settings-input="rateWhatsapp" />
              <span class="text-xs text-muted">10-digit number or https://chat.whatsapp.com/... invite link</span>
            </label>
            <label class="field"><span>Custom PNB Rate URL (HTTPS digigoldloan.pnb.bank.in)</span><input type="text" value="${esc(f.rateProxy)}" data-settings-input="rateProxy" /></label>
          </div>
        </div>

        <!-- Privacy & Local Encryption -->
        <div class="panel-card">
          <div class="panel-head-row">
            <h2 class="panel-title">Security &amp; Local Encryption</h2>
            <span class="badge badge-emerald">${store.vaultStatus?.encrypted ? 'AES-256 + SafeStorage' : 'Local Storage'}</span>
          </div>
          <div class="info-box">
            <div><strong>Local Vault Encryption:</strong> ${store.vaultStatus?.encrypted ? 'Active (Windows DPAPI SafeStorage + AES-256-GCM)' : 'Encrypted when Electron SafeStorage is available'}</div>
            <div><strong>Protected Data:</strong> All customer profiles, Aadhaar/bank details, loans, settlements &amp; KYC attachments</div>
          </div>
        </div>

        <!-- Cloud Photo Storage (Google Drive + OneDrive + Dropbox) -->
        ${(() => {
          const offline = store.driveOfflineStatus || {};
          const driveActive = typeof store.hasActiveDriveSession === 'function'
            ? store.hasActiveDriveSession()
            : Boolean(cs.googleDriveEnabled);
          const hasPermanentRefresh = Boolean(offline.hasRefreshToken && !offline.revoked);
          const badgeHtml = !cs.googleDriveEnabled
            ? `<span class="badge badge-slate">Drive Off</span>`
            : (hasPermanentRefresh && offline.transientError
                ? `<span class="badge badge-amber">Offline Retry Pending</span>`
                : (hasPermanentRefresh
                    ? `<span class="badge badge-emerald">Permanent Login Active</span>`
                    : (driveActive
                        ? `<span class="badge badge-emerald">Drive Active</span>`
                        : `<span class="badge badge-amber">Reconnect Needed</span>`)));
          const sessionStatusText = !cs.googleDriveEnabled
            ? 'Not linked'
            : (hasPermanentRefresh && offline.transientError
                ? 'Saved offline login preserved — waiting for internet to auto-renew'
                : (hasPermanentRefresh
                    ? 'Permanent offline login active — renews automatically in background across restarts'
                    : (driveActive
                        ? 'Temporary active session — configure Desktop OAuth Client below for permanent renewal'
                        : (offline.revoked
                            ? 'Authorization revoked or expired — click Reconnect Google Drive once to re-authorize'
                            : 'Expired — sign-in required for upload/download'))));
          const defaultStatusBanner = cs.googleDriveEnabled && hasPermanentRefresh && offline.transientError
            ? (offline.lastRefreshError || 'Network error renewing Google Drive session. Your permanent login is preserved and will auto-renew when back online.')
            : (cs.googleDriveEnabled && !driveActive
                ? (offline.lastRefreshError || `Google Drive session expired — click 'Reconnect Google Drive' once to refresh access${pendingDrivePhotos > 0 ? ` and upload ${pendingDrivePhotos} pending file(s) so mobile can view them.` : '.'}`)
                : (cs.googleDriveEnabled && driveActive && pendingDrivePhotos > 0
                    ? `${pendingDrivePhotos} file(s) stored locally on this PC — click 'Upload Pending Files (${pendingDrivePhotos})' so mobile and other devices can view them.`
                    : ''));
          const bannerText = ui.cloudTestMsg || defaultStatusBanner;
          const bannerOk = ui.cloudTestMsg ? Boolean(ui.cloudTestOk) : false;
          const desktopClientIdVal = ui.desktopClientIdDraft !== null && ui.desktopClientIdDraft !== undefined
            ? ui.desktopClientIdDraft
            : (offline.clientId || '');
          const oauthDetailsOpen = offline.supported && !offline.configured ? 'open' : '';
          return `
        <div class="panel-card">
          <div class="panel-head-row">
            <h2 class="panel-title">Cloud Photo Storage (Google Drive / Backup)</h2>
            ${badgeHtml}
          </div>
          <div class="info-box">
            <div><strong>Google Drive Account:</strong> ${cs.googleDriveAccountEmail ? esc(`${cs.googleDriveAccountName} (${cs.googleDriveAccountEmail})`) : 'Not connected'}</div>
            <div><strong>Session Status:</strong> ${esc(sessionStatusText)}</div>
            <div><strong>Storage Mode:</strong> All photos &amp; KYC PDFs are stored in your Google Drive (zero media bytes in Firestore)</div>
            <div><strong>Pending Drive Uploads:</strong> ${pendingDrivePhotos} file(s) waiting for Google Drive upload</div>
          </div>
          ${!cs.googleDriveEnabled ? `
            <div class="mt-8">
              <p class="text-xs text-muted" style="margin:0 0 8px 0">Connect your Google account for Drive photo &amp; PDF storage, or leave blank to choose an account in your browser.</p>
              <label class="field">
                <span>Google Drive Account Email (Optional)</span>
                <input type="email" value="${esc(ui.driveTargetEmail || '')}" data-input="drive-target-email" />
              </label>
              ${user?.email || ui.driveTargetEmail ? `
                <div class="chip-group mt-8">
                  ${user?.email ? `<button type="button" class="filter-chip ${String(ui.driveTargetEmail || '').trim().toLowerCase() === user.email.toLowerCase() ? 'active' : ''}" data-action="drive-set-email" data-value="${esc(user.email)}">${esc(user.email)}</button>` : ''}
                  ${ui.driveTargetEmail ? `<button type="button" class="filter-chip" data-action="drive-set-email" data-value="">Choose in Browser</button>` : ''}
                </div>
              ` : ''}
            </div>
          ` : ''}
          <div class="btn-group wrap mt-12">
            <button type="button" class="btn btn-primary btn-sm" data-action="drive-connect">☁ ${cs.googleDriveEnabled ? 'Reconnect Google Drive' : 'Connect Google Drive'}</button>
            ${cs.googleDriveEnabled ? `<button type="button" class="btn btn-outline btn-sm" data-action="drive-switch">⇄ Switch Account</button>` : ''}
            <button type="button" class="btn btn-outline btn-sm" data-action="drive-sync-pending">↑ Upload Pending Files (${pendingDrivePhotos})</button>
            <button type="button" class="btn btn-outline btn-sm" data-action="test-cloud" data-provider="gdrive">Test Drive</button>
            ${cs.googleDriveEnabled ? `<button type="button" class="btn btn-danger-soft btn-sm" data-action="drive-disconnect">Disconnect</button>` : ''}
          </div>
          ${offline.supported ? `
            <details class="mt-12" ${oauthDetailsOpen}>
              <summary class="text-xs fw-semibold text-muted pointer">
                Permanent Offline Login — Desktop OAuth Client (${offline.configured ? `Configured · ${esc(offline.clientIdMasked)}` : 'Setup Required Once'})
              </summary>
              <div class="info-box mt-8">
                <div>Use a Google Cloud <strong>Desktop app</strong> OAuth Client ID &amp; Secret so Google issues a permanent offline refresh token (stored encrypted with Windows Credential Storage).</div>
              </div>
              <div class="form-grid-2 mt-8">
                <label class="field">
                  <span>Desktop OAuth Client ID</span>
                  <input type="text" autocomplete="off" spellcheck="false" placeholder="xxxx.apps.googleusercontent.com" value="${esc(desktopClientIdVal)}" data-input="desktop-oauth-client-id" />
                </label>
                <label class="field">
                  <span>Desktop OAuth Client Secret</span>
                  <input type="password" autocomplete="off" placeholder="${offline.hasSecret ? 'Saved in Windows vault (enter to replace)' : 'Paste Desktop Client Secret'}" value="${esc(ui.desktopClientSecretDraft || '')}" data-input="desktop-oauth-client-secret" />
                </label>
              </div>
              <div class="btn-group wrap mt-8">
                <button type="button" class="btn btn-outline btn-sm" data-action="drive-save-oauth">Save Desktop OAuth Credentials</button>
                ${offline.configured && offline.source === 'vault' ? `<button type="button" class="btn btn-danger-soft btn-sm" data-action="drive-clear-oauth">Clear Saved Client</button>` : ''}
              </div>
            </details>
          ` : ''}
          <details class="mt-12">
            <summary class="text-xs fw-semibold text-muted pointer">Manual Drive Token Fallback, OneDrive &amp; Dropbox</summary>
            <div class="form-grid-2 mt-8">
              <label class="field"><span>Manual Drive OAuth Token</span><input type="password" value="${esc(f.googleDriveAccessToken)}" data-settings-input="googleDriveAccessToken" /></label>
              <label class="field"><span>OneDrive Access Token</span>
                <div class="inline-pair">
                  <input type="password" value="${esc(f.oneDriveAccessToken)}" data-settings-input="oneDriveAccessToken" />
                  <button type="button" class="btn btn-outline btn-xs" data-action="test-cloud" data-provider="onedrive">Test</button>
                </div>
              </label>
              <label class="field"><span>Dropbox Access Token</span>
                <div class="inline-pair">
                  <input type="password" value="${esc(f.dropboxAccessToken)}" data-settings-input="dropboxAccessToken" />
                  <button type="button" class="btn btn-outline btn-xs" data-action="test-cloud" data-provider="dropbox">Test</button>
                </div>
              </label>
            </div>
          </details>
          ${bannerText ? `<div class="alert-banner ${bannerOk ? 'ok' : 'warn'} mt-8">${esc(bannerText)}</div>` : ''}
        </div>`;
        })()}

        <!-- Non-Working Holiday Calendar + Computer Backup & Restore -->
        <div class="panel-card">
          <h2 class="panel-title">Holidays &amp; PC Backup / Restore</h2>
          <div class="inline-form-row mt-12">
            <input type="date" value="${esc(ui.newHolidayDate || todayIsoDate())}" data-input="holiday-date" />
            <input type="text" placeholder="Holiday name" value="${esc(ui.newHolidayName || '')}" data-input="holiday-name" />
            <button type="button" class="btn btn-outline btn-sm" data-action="add-holiday">Add Holiday</button>
          </div>
          ${store.holidays.length > 0 ? `
            <div class="holiday-chips mt-8">
              ${[...store.holidays].sort((a, b) => a.date.localeCompare(b.date)).map((h) => `
                <span class="holiday-pill">
                  <span>${esc(formatDateDisplay(h.date))} · ${esc(h.name)}</span>
                  <button type="button" class="pill-x" data-action="delete-holiday" data-id="${esc(h.id)}">✕</button>
                </span>
              `).join('')}
            </div>
          ` : `<div class="text-xs text-muted mt-8">No custom holidays configured (Sundays are flagged automatically).</div>`}

          <div class="section-divider"></div>
          <div class="fw-bold text-navy fs-13">JSON v5 Full Backup &amp; Restore</div>
          <p class="text-xs text-muted">100% compatible with GoldDesk Android backup files (customers, loans, photos, settings &amp; settlements).</p>
          <div class="btn-group wrap mt-8">
            <button type="button" class="btn btn-primary btn-sm" data-action="export-backup">⬇ Export Backup JSON</button>
            <label class="btn btn-outline btn-sm file-btn">
              ⬆ Import Backup JSON
              <input type="file" accept=".json,application/json" hidden data-file="import-backup" />
            </label>
          </div>
          ${ui.backupMsg ? `<div class="alert-banner ok mt-8">${esc(ui.backupMsg)}</div>` : ''}
        </div>
      </div>
    </div>
  `;
}
