import {
  addDaysIso,
  allocateFee,
  calculateAnalyticsPeriodTotals,
  calculateBankShare,
  calculateDashboardStats,
  calculateInspectionNet,
  calculateLoanTypeBreakdown,
  calculateSettlements,
  formatDateDisplay,
  formatInr,
  formatPhoneForWhatsApp,
  getActiveRenewalQueue,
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
  matchesCustomerQuery,
  matchesLoanQuery,
  roundByMode,
  roundTwoDecimals,
  todayIsoDate
} from './businessLogic.js';
import { normalizeLoanType } from './models.js';
import { avatarColor, esc } from './uiHelpers.js';

function statusBadge(status) {
  const s = String(status || '');
  if (['Paid', 'Active', 'Synced'].includes(s)) return `<span class="badge badge-emerald">${esc(s)}</span>`;
  if (s === 'Partially Paid' || s === 'Upcoming' || s === 'Due Today') return `<span class="badge badge-amber">${esc(s)}</span>`;
  if (s === 'Overdue' || s === 'Unpaid' || s === 'Reversed') return `<span class="badge badge-rose">${esc(s)}</span>`;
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

// 1. DASHBOARD VIEW
export function renderDashboardView(store, ui) {
  const s = store.settings;
  const today = new Date();
  const monthLabel = today.toLocaleDateString('en-IN', { month: 'long', year: 'numeric' });
  const stats = calculateDashboardStats(store.loans, store.inspections, store.payments, store.receivables, s, today);
  const settlements = calculateSettlements(store.loans, store.payments, s);

  const refDate = addDaysIso(todayIsoDate(today), (ui.dashboardWeekOffset || 0) * 7);
  const weekRange = getWeekRangeMonToSat(refDate);
  const weeklySeries = getPeriodSeries(store.loans, store.inspections, store.receivables, s, 'week', refDate).filter((p) => !p.isSunday);
  const displayedWeekTotal = weeklySeries.reduce((sum, p) => sum + p.value, 0);
  const selectedDayPoint = weeklySeries.find((p) => p.key === ui.dashboardSelectedBarKey) || null;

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
          <div class="metric-foot">
            <span>Borne wholly by ${esc(s.appraiser1Name)}</span>
            <span>Accrued ${esc(formatInr(settlements.hA1.accrued))} · Paid ${esc(formatInr(settlements.hA1.paid))}</span>
          </div>
        </div>
      </section>

      <section class="panel-card">
        <div class="panel-head-row">
          <div>
            <h2 class="panel-title">Weekly Income (Mon – Sat)</h2>
            <p class="panel-sub">${esc(formatDateDisplay(weekRange[0]))} – ${esc(formatDateDisplay(weekRange[1]))} · Total ${esc(formatInr(displayedWeekTotal))}</p>
          </div>
          <div class="btn-group">
            <button type="button" class="btn btn-outline btn-sm" data-action="dash-week-prev">‹ Prev</button>
            <button type="button" class="btn btn-outline btn-sm" data-action="dash-week-reset">This Week</button>
            <button type="button" class="btn btn-outline btn-sm" data-action="dash-week-next">Next ›</button>
          </div>
        </div>
        ${renderBarChartHtml(weeklySeries, { selectedKey: ui.dashboardSelectedBarKey || '', chartKind: 'dash' })}
        ${selectedDayPoint ? `
          <div class="chart-selected-banner">
            <span><strong>${esc(selectedDayPoint.label)} (${esc(formatDateDisplay(selectedDayPoint.key))})</strong> — Appraiser 1 Net Income:</span>
            <strong>${esc(formatInr(selectedDayPoint.value))}</strong>
          </div>
        ` : ''}
      </section>
    </div>
  `;
}

// 2. CUSTOMERS VIEW
export function renderCustomersView(store, ui) {
  const q = (ui.customersSearch || '').trim().toLowerCase();
  const list = store.customers.filter((c) => matchesCustomerQuery(c, q));
  const photoMap = new Map(store.photos.map((p) => [p.id, p]));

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
          <input type="text" class="search-input" placeholder="Search customers" value="${esc(ui.customersSearch || '')}" data-input="customers-search" />
        </div>
      </div>

      ${list.length === 0 ? `
        <div class="empty-card">
          <div class="empty-title">No Customers Found</div>
          <div class="empty-sub">${q ? 'Try a different search keyword.' : 'Click "Add Customer" to create your first borrower profile.'}</div>
        </div>
      ` : `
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
                const linkedCount = store.loans.filter((l) => l.cid === c.id).length;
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
                      ${c.otherId ? `<div class="text-xs text-muted">${esc(c.otherId)}</div>` : ''}
                    </td>
                    <td>
                      <div>${esc(c.account || '—')}</div>
                      ${custBankCid ? `<div class="text-xs text-muted">CID: ${esc(custBankCid)}</div>` : ''}
                    </td>
                    <td>
                      ${c.kycPhotoIds.length > 0 ? `<span class="badge badge-indigo">${c.kycPhotoIds.length} KYC file(s)</span>` : `<span class="text-xs text-muted">None</span>`}
                    </td>
                    <td><span class="badge badge-slate">${linkedCount} loan(s)</span></td>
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
      `}
    </div>
  `;
}

// 3. GOLD LOANS VIEW
export function renderLoansView(store, ui) {
  const s = store.settings;
  const q = (ui.loansSearch || '').trim().toLowerCase();
  const statusFilter = ui.loansStatusFilter || 'All';
  const custMap = new Map(store.customers.map((c) => [c.id, c]));

  const filtered = store.loans
    .filter((l) => {
      if (statusFilter === 'Active' && isLoanArchived(l)) return false;
      if (statusFilter === 'Renewed' && l.renewalStatus !== 'Renewed') return false;
      if (statusFilter === 'Closed' && l.renewalStatus !== 'Closed Loan' && l.renewalStatus !== 'Sent off / completed') return false;
      if (!q) return true;
      const cust = custMap.get(l.cid);
      return matchesLoanQuery(l, cust, q);
    })
    .sort((a, b) => (b.date || '').localeCompare(a.date || '') || (b.createdAt || '').localeCompare(a.createdAt || ''));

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
          <input type="text" class="search-input" placeholder="Search loans" value="${esc(ui.loansSearch || '')}" data-input="loans-search" />
        </div>
        <div class="chip-group">
          ${['All', 'Active', 'Renewed', 'Closed'].map((f) => `
            <button type="button" class="filter-chip ${statusFilter === f ? 'active' : ''}" data-action="loans-status" data-value="${f}">${f}</button>
          `).join('')}
        </div>
      </div>

      ${filtered.length === 0 ? `
        <div class="empty-card">
          <div class="empty-title">No Gold Loans Found</div>
          <div class="empty-sub">Click "New Gold Loan" to register a gold appraisal.</div>
        </div>
      ` : `
        <div class="table-card">
          <table class="data-table">
            <thead>
              <tr>
                <th>Ledger / A/c</th>
                <th>Borrower</th>
                <th class="ta-right">Loan Amount</th>
                <th class="ta-right">Appraisal Fee</th>
                <th class="ta-right">${esc(s.appraiser1Name)} Share</th>
                <th>Date</th>
                <th>Due Date</th>
                <th>Status</th>
                <th class="ta-right">Actions</th>
              </tr>
            </thead>
            <tbody>
              ${filtered.map((l) => {
                const cust = custMap.get(l.cid);
                const alloc = l.alloc?.charge > 0 ? l.alloc : allocateFee(l.charge, s);
                const st = isLoanArchived(l) ? l.renewalStatus : getLoanRenewalState(l);
                const photoCnt = (l.imageIds || []).length;
                const resolvedCid = l.bankCustomerId || cust?.bankCustomerId || cust?.ifsc || '';
                const resolvedAlt = l.altMobile || cust?.altMobile || '';
                const resolvedNom = l.nominee || cust?.nominee || '';
                const resolvedRel = l.nomineeRelation || cust?.nomineeRelation || '';
                return `
                  <tr class="clickable-row" data-action="view-loan" data-id="${esc(l.id)}">
                    <td>
                      <div class="fw-bold text-navy">${esc(l.ledger || '—')}</div>
                      ${l.loanAccountNumber ? `<div class="text-xs text-muted">A/c: ${esc(l.loanAccountNumber)}</div>` : ''}
                      ${resolvedCid ? `<div class="text-xs text-muted">CID: ${esc(resolvedCid)}</div>` : ''}
                    </td>
                    <td>
                      <div class="fw-semibold">${esc(cust?.name || 'Unknown Borrower')}</div>
                      <div class="text-xs text-muted">${esc(cust?.mobile || 'No mobile')}${resolvedAlt ? ` · Alt: ${esc(resolvedAlt)}` : ''}${resolvedNom ? ` · Nom: ${esc(resolvedNom)}${resolvedRel ? ` (${esc(resolvedRel)})` : ''}` : ''}</div>
                    </td>
                    <td class="ta-right fw-bold">${esc(formatInr(l.amount))}</td>
                    <td class="ta-right">
                      ${l.isBankStaff ? `<span class="badge badge-teal">Staff ₹0</span>` : `<span class="fw-semibold">${esc(formatInr(l.charge))}</span>`}
                    </td>
                    <td class="ta-right text-emerald fw-bold">${esc(formatInr(l.isBankStaff ? 0 : alloc.a1))}</td>
                    <td>${esc(formatDateDisplay(l.date))}</td>
                    <td>${esc(formatDateDisplay(l.renewal))}</td>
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
                    <td class="ta-right row-actions" data-stop-row="true">
                      <button type="button" class="btn-icon" title="View Details" data-action="view-loan" data-id="${esc(l.id)}">👁</button>
                      ${!isLoanArchived(l) ? `<button type="button" class="btn-icon" title="Renew / Close" data-action="open-renew-loan" data-id="${esc(l.id)}">◷</button>` : ''}
                      <button type="button" class="btn-icon" title="Edit Loan" data-action="edit-loan" data-id="${esc(l.id)}">✎</button>
                      <button type="button" class="btn-icon danger" title="Delete Loan" data-action="delete-loan" data-id="${esc(l.id)}">🗑</button>
                    </td>
                  </tr>
                `;
              }).join('')}
            </tbody>
          </table>
        </div>
      `}
    </div>
  `;
}

// 4. INSPECTION VIEW
export function renderInspectionView(store) {
  const s = store.settings;
  const sorted = [...store.inspections].sort((a, b) => (b.date || '').localeCompare(a.date || ''));
  const totalPackets = sorted.reduce((sum, i) => sum + (Number(i.packets) || 0), 0);
  const totalReceived = sorted.reduce((sum, i) => sum + (Number(i.received) || 0), 0);
  const netA1 = sorted.reduce((sum, i) => sum + calculateInspectionNet(i, s), 0);

  return `
    <div class="page-stack">
      <div class="page-header">
        <div>
          <div class="eyebrow">BANK PACKET AUDITS</div>
          <h1 class="page-title">Inspection</h1>
          <p class="page-sub">Track gold packet verification, bank share deduction &amp; net income for ${esc(s.appraiser1Name)}</p>
        </div>
        <button type="button" class="btn btn-primary" data-action="open-new-inspection">＋ Add Inspection</button>
      </div>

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
                const st = getReceiptStatus(i.charge, i.received);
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
    </div>
  `;
}

// 5. SETTLEMENTS VIEW (5-level cascading filters + Record/Correct/Reverse + Audit Log)
export function renderSettlementsView(store, ui) {
  const s = store.settings;
  const summary = calculateSettlements(store.loans, store.payments, s);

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
        ${renderAcctCard(`${s.helperName} (Helper)`, 'Helper Settlement', 'hA1', summary.hA1, 'text-amber')}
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
export function renderRenewalsView(store, ui) {
  const s = store.settings;
  const todayStr = todayIsoDate();
  const queue = getActiveRenewalQueue(store.loans, s, todayStr);
  const archived = getArchivedLoans(store.loans);
  const custMap = new Map(store.customers.map((c) => [c.id, c]));

  const dueTodayCnt = queue.filter((l) => getLoanRenewalState(l, todayStr) === 'Due Today').length;
  const upcomingCnt = queue.filter((l) => getLoanRenewalState(l, todayStr) === 'Upcoming').length;
  const overdueCnt = queue.filter((l) => getLoanRenewalState(l, todayStr) === 'Overdue').length;

  const q = (ui.renewalsSearch || '').trim().toLowerCase();
  const chip = ui.renewalsFilter || 'All';

  const visibleQueue = queue.filter((l) => {
    const st = getLoanRenewalState(l, todayStr);
    if (chip !== 'All' && st !== chip) return false;
    if (!q) return true;
    const cust = custMap.get(l.cid);
    return [l.ledger, l.loanAccountNumber, cust?.name, cust?.mobile, l.renewal]
      .some((f) => String(f || '').toLowerCase().includes(q));
  });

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

      ${visibleQueue.length === 0 ? `
        <div class="empty-card">
          <div class="empty-title">No Loans in Active Renewal Queue</div>
          <div class="empty-sub">All active loans within the ${s.reminderDays}-day reminder window are cleared.</div>
        </div>
      ` : `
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
      `}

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
  const rounded22 = roundByMode(parsed22, r.rounding);
  const agriVal = roundByMode((rounded22 * agriPct) / 100, r.rounding);
  const nonAgriVal = roundByMode((rounded22 * nonAgriPct) / 100, r.rounding);
  const whatsappClean = formatPhoneForWhatsApp(s.rateWhatsapp);

  return `
    <div class="page-stack">
      <div class="page-header">
        <div>
          <div class="eyebrow">DAILY BENCHMARK &amp; POSTER STUDIO</div>
          <h1 class="page-title">Gold Rate Card</h1>
          <p class="page-sub">Fetch live PNB gold rates, configure rounding, and export crisp 1086×1448 posters for WhatsApp</p>
        </div>
        <div class="btn-group">
          <button type="button" class="btn btn-outline" data-action="rate-fetch" ${r.loading ? 'disabled' : ''}>
            ${r.loading ? 'Fetching...' : '↻ Refresh Live Rate'}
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
              <p class="panel-sub">Poster Date: <strong>${esc(formatDateDisplay(r.rateDate))}</strong> (auto-switches after 7:00 PM)</p>
            </div>
            <span class="badge badge-indigo">1086 × 1448 PNG</span>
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
              <span>Non-Agri Advance %</span>
              <input type="text" inputmode="decimal" value="${esc(r.nonAgriPct)}" data-rate-input="nonAgriPct" />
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

          <div class="kpi-grid-3 compact">
            <div class="kpi-card">
              <div class="kpi-label">22K DISPLAY RATE</div>
              <div class="kpi-value text-navy" data-rate-kpi="rate22">${esc(formatInr(rounded22))}</div>
            </div>
            <div class="kpi-card">
              <div class="kpi-label" data-rate-kpi="agriLabel">AGRI (${agriPct}%)</div>
              <div class="kpi-value text-emerald" data-rate-kpi="agriVal">${esc(formatInr(agriVal))}</div>
            </div>
            <div class="kpi-card">
              <div class="kpi-label" data-rate-kpi="nonAgriLabel">NON-AGRI (${nonAgriPct}%)</div>
              <div class="kpi-value text-amber" data-rate-kpi="nonAgriVal">${esc(formatInr(nonAgriVal))}</div>
            </div>
          </div>

          <div class="info-box">
            <div><strong>Rate Source:</strong> ${esc(r.sourceVia || s.rateVia || 'Manual entry')}</div>
            <div><strong>Fetched Time:</strong> ${esc(r.fetchedAt || s.rateFetchedAt ? new Date(r.fetchedAt || s.rateFetchedAt).toLocaleString('en-IN') : 'Not fetched yet')}</div>
            <div><strong>WhatsApp Target:</strong> ${whatsappClean ? `+${esc(whatsappClean)}` : 'Not set (configure in Settings)'}</div>
          </div>

          <div class="btn-group wrap">
            <button type="button" class="btn btn-primary" data-action="rate-download" ${!r.posterDataUrl ? 'disabled' : ''}>⬇ Save Poster PNG</button>
            <button type="button" class="btn btn-outline" data-action="rate-copy" ${!r.posterDataUrl ? 'disabled' : ''}>📋 Copy Image to Clipboard</button>
            <button type="button" class="btn btn-emerald" data-action="rate-whatsapp">💬 Open WhatsApp</button>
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

// 8. ANALYTICS & REPORTS VIEW
export function renderAnalyticsView(store, ui) {
  const s = store.settings;
  const now = new Date();
  const monthNames = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];
  const stats = calculateDashboardStats(store.loans, store.inspections, store.payments, store.receivables, s, now);
  const periodType = ['week', 'month', 'year'].includes(ui.analyticsPeriod) ? ui.analyticsPeriod : 'week';
  const availableYears = getAvailableAnalyticsYears(store.loans, store.inspections, store.receivables, now.getFullYear());
  const selectedYear = availableYears.includes(ui.analyticsYear) ? ui.analyticsYear : (availableYears[0] || now.getFullYear());
  const selectedMonth = Math.min(12, Math.max(1, Number(ui.analyticsMonth) || (now.getMonth() + 1)));
  const selectedSeries = ['total', 'a1', 'a2', 'helper'].includes(ui.analyticsSeries) ? ui.analyticsSeries : 'total';

  let rawSeries;
  let periodSubtitle;
  if (periodType === 'week') {
    rawSeries = getAnalyticsMonthWeekSeries(store.loans, store.inspections, store.receivables, s, selectedYear, selectedMonth);
    periodSubtitle = `${monthNames[selectedMonth - 1]} ${selectedYear} — Week-wise income`;
  } else if (periodType === 'month') {
    rawSeries = getAnalyticsYearMonthSeries(store.loans, store.inspections, store.receivables, s, selectedYear);
    periodSubtitle = `Year ${selectedYear} — Month-wise income`;
  } else {
    rawSeries = getAnalyticsYearlySeries(store.loans, store.inspections, store.receivables, s, now.getFullYear());
    periodSubtitle = 'Year-wise income across all recorded years';
  }

  const periodTotals = periodType === 'week'
    ? calculateAnalyticsPeriodTotals(
        store.loans,
        store.inspections,
        store.receivables,
        s,
        `${selectedYear}-${String(selectedMonth).padStart(2, '0')}-01`,
        `${selectedYear}-${String(selectedMonth).padStart(2, '0')}-${String(new Date(selectedYear, selectedMonth, 0).getDate()).padStart(2, '0')}`
      )
    : periodType === 'month'
      ? calculateAnalyticsPeriodTotals(store.loans, store.inspections, store.receivables, s, `${selectedYear}-01-01`, `${selectedYear}-12-31`)
      : {
          total: roundTwoDecimals(rawSeries.reduce((acc, p) => acc + p.total, 0)),
          a1: roundTwoDecimals(rawSeries.reduce((acc, p) => acc + p.a1, 0)),
          a2: roundTwoDecimals(rawSeries.reduce((acc, p) => acc + p.a2, 0)),
          helper: roundTwoDecimals(rawSeries.reduce((acc, p) => acc + p.helper, 0))
        };

  const chartSeries = rawSeries.map((p) => ({
    key: p.key,
    label: p.label,
    value: p[selectedSeries] || 0,
    isSunday: false
  }));

  const seriesMeta = [
    ['total', 'Total Combined'],
    ['a1', s.appraiser1Name],
    ['a2', s.appraiser2Name],
    ['helper', s.helperName]
  ];
  const activeSeriesLabel = (seriesMeta.find(([k]) => k === selectedSeries) || seriesMeta[0])[1];

  const periodRangeBounds = periodType === 'week'
    ? [
        `${selectedYear}-${String(selectedMonth).padStart(2, '0')}-01`,
        `${selectedYear}-${String(selectedMonth).padStart(2, '0')}-${String(new Date(selectedYear, selectedMonth, 0).getDate()).padStart(2, '0')}`
      ]
    : periodType === 'month'
      ? [`${selectedYear}-01-01`, `${selectedYear}-12-31`]
      : [null, null];
  const periodTypeBreakdown = calculateLoanTypeBreakdown(store.loans, periodRangeBounds[0], periodRangeBounds[1]);
  const allTimeTypeBreakdown = calculateLoanTypeBreakdown(store.loans);

  const custMap = new Map(store.customers.map((c) => [c.id, c]));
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
    auditRows.push({
      date: r.sourceDate,
      type: 'Income adjustment',
      ref: r.description || r.id,
      who: '',
      gross: -r.amount,
      a1: null,
      st: r.paid >= r.amount ? 'Settled' : 'Pending'
    });
    for (const rp of r.payments || []) {
      auditRows.push({
        date: rp.date,
        type: 'Adjustment received',
        ref: r.description || r.id,
        who: rp.reference,
        gross: rp.amount,
        a1: null,
        st: 'Paid'
      });
    }
  }
  auditRows.sort((a, b) => (b.date || '').localeCompare(a.date || ''));
  const filteredAudit = auditQ
    ? auditRows.filter((row) => [row.type, row.ref, row.who, row.st, row.date, formatDateDisplay(row.date)].some((v) => String(v || '').toLowerCase().includes(auditQ)))
    : auditRows;

  const pendingRecs = store.receivables.filter((r) => (r.paid || 0) < (r.amount || 0));

  return `
    <div class="page-stack">
      <div class="page-header">
        <div>
          <div class="eyebrow">PERFORMANCE &amp; LEDGER</div>
          <h1 class="page-title">Analytics &amp; Reports</h1>
          <p class="page-sub">Actual income by calendar period, pending receivables, loan pool splits &amp; full audit ledger</p>
        </div>
        <div class="btn-group">
          <button type="button" class="btn btn-outline" data-action="open-add-receivable">＋ Income Adjustment</button>
          <button type="button" class="btn btn-primary" data-action="export-backup">⬇ Export Backup</button>
        </div>
      </div>

      <div class="kpi-grid-3">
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
          <div class="kpi-label">ALL-TIME INCOME</div>
          <div class="kpi-value text-blue">${esc(formatInr(stats.allTimeTotal))}</div>
          <div class="kpi-sub">Inspections: ${esc(formatInr(stats.inspectionTotal))}</div>
        </div>
      </div>

      <div class="kpi-grid-3">
        <div class="kpi-card">
          <div class="kpi-label">PENDING TO RECEIVE</div>
          <div class="kpi-value text-amber">${esc(formatInr(stats.pendingToReceive))}</div>
          <div class="kpi-sub">Adjustments: ${esc(formatInr(stats.pendRec))}</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">TOTAL CUSTOMERS</div>
          <div class="kpi-value text-navy">${store.customers.length}</div>
          <div class="kpi-sub">Registered borrower profiles</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">TOTAL GOLD LOANS</div>
          <div class="kpi-value text-emerald">${store.loans.length}</div>
          <div class="kpi-sub">All active, renewed &amp; closed</div>
        </div>
      </div>

      <div class="panel-card">
        <div class="panel-head-row wrap">
          <div>
            <h2 class="panel-title">Period Income Analysis</h2>
            <p class="panel-sub">${esc(periodSubtitle)} · Total Combined: <strong>${esc(formatInr(periodTotals.total))}</strong></p>
          </div>
          <div class="chip-group">
            ${[['week', 'Week'], ['month', 'Month'], ['year', 'Year']].map(([p, lbl]) => `
              <button type="button" class="filter-chip ${periodType === p ? 'active' : ''}" data-action="analytics-period" data-value="${p}">${lbl}</button>
            `).join('')}
          </div>
        </div>

        ${periodType !== 'year' ? `
          <div class="cascade-filters">
            <div class="chip-group">
              ${availableYears.map((yr) => `
                <button type="button" class="filter-chip ${selectedYear === yr ? 'active' : ''}" data-action="analytics-year" data-value="${yr}">${yr}</button>
              `).join('')}
            </div>
            ${periodType === 'week' ? `
              <div class="chip-group">
                ${monthNames.map((mn, idx) => `
                  <button type="button" class="filter-chip ${selectedMonth === idx + 1 ? 'active' : ''}" data-action="analytics-month" data-value="${idx + 1}">${mn}</button>
                `).join('')}
              </div>
            ` : ''}
          </div>
        ` : ''}

        <div class="mini-stat-row">
          <div class="mini-stat"><span>Total Combined (A1 + A2 + Helper)</span><strong class="text-navy">${esc(formatInr(periodTotals.total))}</strong></div>
          <div class="mini-stat"><span>${esc(s.appraiser1Name)} (Appraiser 1)</span><strong class="text-emerald">${esc(formatInr(periodTotals.a1))}</strong></div>
          <div class="mini-stat"><span>${esc(s.appraiser2Name)} (Appraiser 2)</span><strong class="text-blue">${esc(formatInr(periodTotals.a2))}</strong></div>
          <div class="mini-stat"><span>${esc(s.helperName)} (Helper)</span><strong class="text-amber">${esc(formatInr(periodTotals.helper))}</strong></div>
        </div>

        <div class="panel-head-row wrap mt-12" style="margin-bottom:4px">
          <span class="text-xs fw-semibold text-muted">Graph Series (${esc(activeSeriesLabel)})</span>
          <div class="chip-group">
            ${seriesMeta.map(([k, lbl]) => `
              <button type="button" class="filter-chip ${selectedSeries === k ? 'active' : ''}" data-action="analytics-series" data-value="${k}">${esc(lbl)}</button>
            `).join('')}
          </div>
        </div>

        ${renderBarChartHtml(chartSeries, { chartKind: 'analytics' })}
      </div>

      <div class="panel-card">
        <div class="panel-head-row wrap">
          <div>
            <h2 class="panel-title">PA &amp; PF Breakdown</h2>
            <p class="panel-sub">Loan count, principal volume, and appraisal fees grouped by PA and PF</p>
          </div>
        </div>
        <div class="two-col-grid">
          <div class="subpanel-box">
            <div class="panel-head-row" style="margin-bottom:6px">
              <span class="badge badge-teal">PA</span>
              <span class="text-xs fw-bold text-teal">${allTimeTypeBreakdown.pa.count} total loan(s)</span>
            </div>
            <div class="mini-stat-row">
              <div class="mini-stat"><span>Selected Period</span><strong>${periodTypeBreakdown.pa.count} · ${esc(formatInr(periodTypeBreakdown.pa.loanAmount))}</strong></div>
              <div class="mini-stat"><span>Period Fee</span><strong class="text-emerald">${esc(formatInr(periodTypeBreakdown.pa.charges))}</strong></div>
              <div class="mini-stat"><span>All-Time Loan</span><strong>${esc(formatInr(allTimeTypeBreakdown.pa.loanAmount))}</strong></div>
              <div class="mini-stat"><span>All-Time Fee</span><strong class="text-navy">${esc(formatInr(allTimeTypeBreakdown.pa.charges))}</strong></div>
            </div>
          </div>
          <div class="subpanel-box">
            <div class="panel-head-row" style="margin-bottom:6px">
              <span class="badge badge-indigo">PF</span>
              <span class="text-xs fw-bold text-navy">${allTimeTypeBreakdown.pf.count} total loan(s)</span>
            </div>
            <div class="mini-stat-row">
              <div class="mini-stat"><span>Selected Period</span><strong>${periodTypeBreakdown.pf.count} · ${esc(formatInr(periodTypeBreakdown.pf.loanAmount))}</strong></div>
              <div class="mini-stat"><span>Period Fee</span><strong class="text-emerald">${esc(formatInr(periodTypeBreakdown.pf.charges))}</strong></div>
              <div class="mini-stat"><span>All-Time Loan</span><strong>${esc(formatInr(allTimeTypeBreakdown.pf.loanAmount))}</strong></div>
              <div class="mini-stat"><span>All-Time Fee</span><strong class="text-navy">${esc(formatInr(allTimeTypeBreakdown.pf.charges))}</strong></div>
            </div>
          </div>
        </div>
        ${allTimeTypeBreakdown.untagged.count > 0 ? `
          <div class="text-xs text-muted mt-8">Untagged legacy loans: ${allTimeTypeBreakdown.untagged.count} (${esc(formatInr(allTimeTypeBreakdown.untagged.loanAmount))} · Fee ${esc(formatInr(allTimeTypeBreakdown.untagged.charges))})</div>
        ` : ''}
      </div>

      <div class="two-col-grid">
        <div class="panel-card">
          <h2 class="panel-title">Pending Receivables Breakdown</h2>
          <div class="mini-stat-row">
            <div class="mini-stat"><span>Unpaid Loans</span><strong>${esc(formatInr(stats.pendLoans))}</strong></div>
            <div class="mini-stat"><span>Inspections</span><strong>${esc(formatInr(stats.pendInsp))}</strong></div>
            <div class="mini-stat"><span>Income Adj.</span><strong class="text-amber">${esc(formatInr(stats.pendRec))}</strong></div>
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

        <div class="panel-card">
          <h2 class="panel-title">Income Shares (Loan Pool)</h2>
          <div class="mini-stat-row">
            <div class="mini-stat"><span>Gross Pool</span><strong>${esc(formatInr(stats.loanPool))}</strong></div>
            <div class="mini-stat"><span>${esc(s.appraiser1Name)}</span><strong class="text-emerald">${esc(formatInr(stats.a1LoanIncome))}</strong></div>
            <div class="mini-stat"><span>${esc(s.appraiser2Name)}</span><strong class="text-blue">${esc(formatInr(stats.a2Share))}</strong></div>
            <div class="mini-stat"><span>${esc(s.helperName)}</span><strong class="text-amber">${esc(formatInr(stats.helperAllocation))}</strong></div>
          </div>
          <div class="info-box mt-12">
            <div><strong>Sunday Income:</strong> ${esc(formatInr(stats.sundayIncome))}</div>
            <div><strong>Inspections This Month:</strong> ${esc(formatInr(stats.inspectionsMonth))}</div>
          </div>
        </div>
      </div>

      <div class="panel-card">
        <div class="panel-head-row wrap">
          <h2 class="panel-title">Financial Audit &amp; Transactions History (${filteredAudit.length})</h2>
          <div class="search-box small">
            <span class="search-ico">⌕</span>
            <input type="text" class="search-input" placeholder="Search audit log" value="${esc(ui.analyticsSearch || '')}" data-input="analytics-search" />
          </div>
        </div>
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
      </div>
    </div>
  `;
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
        <!-- Cloud & Firebase Sync -->
        <div class="panel-card">
          <div class="panel-head-row">
            <h2 class="panel-title">Firebase Cloud Sync &amp; Google Account</h2>
            ${user ? `<span class="badge badge-emerald">Connected</span>` : `<span class="badge badge-slate">Local Only</span>`}
          </div>
          <div class="info-box">
            <div><strong>Account:</strong> ${user ? esc(user.email || user.displayName || user.uid) : 'Not signed in (running in local PC mode)'}</div>
            <div><strong>Cloud Scope:</strong> Private isolated workspace per Google account (no shared common data)</div>
            <div><strong>Status:</strong> ${esc(store.syncStatus.message || 'Ready')} ${store.syncStatus.pendingCount > 0 ? `(${store.syncStatus.pendingCount} queued)` : ''}</div>
          </div>
          <div class="btn-group wrap mt-12">
            ${user ? `
              <button type="button" class="btn btn-primary" data-action="sync-now">↻ Sync All Data Now</button>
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
            <label class="field"><span>Gold Rate WhatsApp Number</span><input type="text" inputmode="tel" value="${esc(f.rateWhatsapp)}" data-settings-input="rateWhatsapp" /></label>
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
        <div class="panel-card">
          <div class="panel-head-row">
            <h2 class="panel-title">Cloud Photo Storage (Google Drive / Backup)</h2>
            ${cs.googleDriveEnabled ? `<span class="badge badge-emerald">Drive Connected</span>` : `<span class="badge badge-slate">Drive Off</span>`}
          </div>
          <div class="info-box">
            <div><strong>Google Drive Account:</strong> ${cs.googleDriveAccountEmail ? esc(`${cs.googleDriveAccountName} (${cs.googleDriveAccountEmail})`) : 'Not connected'}</div>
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
          ${ui.cloudTestMsg ? `<div class="alert-banner ${ui.cloudTestOk ? 'ok' : 'warn'} mt-8">${esc(ui.cloudTestMsg)}</div>` : ''}
        </div>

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
