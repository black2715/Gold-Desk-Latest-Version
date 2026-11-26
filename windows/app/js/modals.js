import {
  addDaysIso,
  allocateFee,
  calculateAppraisalFee,
  calculateBankShare,
  calculateInspectionNet,
  calculateSettlements,
  displayCustomerId,
  findCustomerDuplicates,
  findLedgerDuplicates,
  findRelatedCustomerSuggestions,
  formatDateDisplay,
  formatEditableAmount,
  formatInr,
  getAnalyticsPeriodDrillDown,
  getLoanRenewalState,
  isLoanArchived,
  isSunday,
  matchesCustomerQuery,
  roundTwoDecimals,
  todayIsoDate
} from './businessLogic.js';
import {
  DEFAULT_REMINDER_NOTICE,
  PRESET_NOMINEE_RELATIONS,
  isPresetNomineeRelation,
  normalizeLoanType
} from './models.js';
import { avatarColor, esc } from './uiHelpers.js';

function canonicalNomineePreset(val) {
  const trimmed = String(val || '').trim().toLowerCase();
  return PRESET_NOMINEE_RELATIONS.find((p) => p.toLowerCase() === trimmed) || '';
}

function formatNomineeSummary(nominee, relation, age) {
  const name = String(nominee || '').trim();
  const rel = String(relation || '').trim();
  const ageStr = String(age || '').trim();
  if (!name && !rel && !ageStr) return '—';
  const extras = [rel, ageStr ? `Age ${ageStr}` : ''].filter(Boolean).join(', ');
  return `${name || '—'}${extras ? ` (${extras})` : ''}`;
}

function renderNomineeRelationControl({ relation, isCustom, selectKind, customInputAttr }) {
  const selectedVal = isCustom ? 'Other' : canonicalNomineePreset(relation);
  return `
    <div class="field">
      <span>Nominee Relation</span>
      <select ${selectKind}>
        <option value="">-- Select Relation --</option>
        ${PRESET_NOMINEE_RELATIONS.map((rel) => `<option value="${esc(rel)}" ${selectedVal === rel ? 'selected' : ''}>${esc(rel)}</option>`).join('')}
        <option value="Other" ${selectedVal === 'Other' ? 'selected' : ''}>Other</option>
      </select>
      ${isCustom ? `<input type="text" class="mt-8" value="${esc(relation)}" ${customInputAttr} />` : ''}
    </div>
  `;
}

function renderMediaThumbHtml(photo, allowRemove = false, removeAction = '') {
  if (!photo) return '';
  const isPdf = photo.mimeType === 'application/pdf';
  const hasLocalData = Boolean(photo.dataUrl && photo.dataUrl.trim());
  return `
    <div class="media-thumb-card">
      ${isPdf ? `
        <button type="button" class="pdf-thumb-box" data-action="open-pdf" data-id="${esc(photo.id)}" title="${hasLocalData ? 'Open PDF' : 'Stored in Google Drive — click to load & open'}">
          <span class="pdf-badge">PDF</span>
          <span class="pdf-name">${esc(photo.filename || (hasLocalData ? 'Document.pdf' : 'Load PDF'))}</span>
        </button>
      ` : hasLocalData ? `
        <button type="button" class="img-thumb-btn" data-action="open-lightbox" data-id="${esc(photo.id)}">
          <img src="${esc(photo.dataUrl)}" alt="${esc(photo.filename || 'Photo')}" />
        </button>
      ` : `
        <button type="button" class="drive-placeholder-box" data-action="open-lightbox" data-id="${esc(photo.id)}" title="Stored in Google Drive — click to load preview">
          <span class="drive-ph-ico">☁</span>
          <span class="drive-ph-lbl">In Drive</span>
        </button>
      `}
      ${photo.storageProvider === 'gdrive' ? `<span class="drive-badge" title="Stored in Google Drive">☁ Drive</span>` : ''}
      ${allowRemove ? `<button type="button" class="thumb-remove" data-action="${removeAction}" data-id="${esc(photo.id)}" title="Remove">✕</button>` : ''}
    </div>
  `;
}

export function renderBorrowerPickerItemsHtml(filteredCustomers, selectedCid, query = '') {
  if (!filteredCustomers || filteredCustomers.length === 0) {
    return `<div class="empty-inline">No customer matches "${esc(query || '')}"</div>`;
  }
  return filteredCustomers.slice(0, 60).map((c) => {
    const sel = c.id === selectedCid;
    const cCid = c.bankCustomerId || c.ifsc || '';
    const line1 = [
      c.mobile ? `Mob: ${esc(c.mobile)}` : 'No mobile',
      c.altMobile ? `Alt: ${esc(c.altMobile)}` : '',
      cCid ? `CID: ${esc(cCid)}` : ''
    ].filter(Boolean).join(' · ');
    const line2 = [
      c.otherId ? `PAN: ${esc(c.otherId)}` : '',
      c.aadhaar ? `Aadhaar: ${esc(c.aadhaar)}` : '',
      c.account ? `A/c: ${esc(c.account)}` : ''
    ].filter(Boolean).join(' · ');
    const line3 = [
      c.nominee ? `Nominee: ${esc(c.nominee)}${c.nomineeRelation ? ` (${esc(c.nomineeRelation)})` : ''}` : '',
      c.address ? esc(c.address) : ''
    ].filter(Boolean).join(' · ');
    return `
      <button type="button" class="borrower-picker-item ${sel ? 'selected' : ''}" data-action="loan-select-customer" data-id="${esc(c.id)}">
        <div>
          <div class="fw-bold text-navy">${esc(c.name)}</div>
          <div class="text-xs text-muted">${line1}</div>
          ${line2 ? `<div class="text-xs text-muted">${line2}</div>` : ''}
          ${line3 ? `<div class="text-xs text-muted">${line3}</div>` : ''}
        </div>
        ${sel ? `<span class="badge badge-teal">✓ Selected</span>` : `<span class="text-xs text-muted">Select</span>`}
      </button>
    `;
  }).join('');
}

export function renderDuplicateMatchesHtml(matches = []) {
  if (!Array.isArray(matches) || matches.length === 0) return '';
  const hasPrimaryBlock = matches.some((m) => m.blocksSave);
  return `
    <div class="dup-warn-card${hasPrimaryBlock ? ' dup-block-card' : ''} mt-12">
      <div class="dup-warn-head">
        <span>${hasPrimaryBlock ? `⚠ Duplicate Mobile Number Notice (${matches.length})` : `⚠ Matching Customer Record Found (${matches.length})`}</span>
        <span class="badge ${hasPrimaryBlock ? 'badge-rose' : 'badge-amber'}">${hasPrimaryBlock ? 'Mobile Notice' : 'Warning Only'}</span>
      </div>
      <div class="text-xs text-muted">${hasPrimaryBlock
        ? 'Primary Mobile Number already belongs to an existing borrower. You can open an existing profile, use Alternative Mobile Number, or confirm to continue on Save.'
        : 'Existing borrower(s) share identifying details (excluding name &amp; address). You can open an existing profile or still save a separate customer.'}</div>
      <div class="dup-match-list mt-8">
        ${matches.map((m) => {
          const mc = m.customer || {};
          const cidLabel = displayCustomerId(mc);
          return `
            <div class="dup-match-item">
              <div>
                <div class="fw-bold text-navy">${esc(mc.name || 'Customer')} ${cidLabel ? `<span class="text-xs text-muted">· ID: ${esc(cidLabel)}</span>` : ''}</div>
                <div class="text-xs text-muted">Matched: <strong>${esc((m.matchedFields || []).join(', '))}</strong>${mc.mobile ? ` · Mob: ${esc(mc.mobile)}` : ''}</div>
              </div>
              <button type="button" class="btn btn-outline btn-xs" data-action="open-duplicate-customer" data-id="${esc(mc.id)}">Open Profile</button>
            </div>
          `;
        }).join('')}
      </div>
    </div>
  `;
}

export function renderLedgerDuplicatesHtml(matches = [], custMap = new Map()) {
  if (!Array.isArray(matches) || matches.length === 0) return '';
  return `
    <div class="dup-warn-card dup-block-card mt-8">
      <div class="dup-warn-head">
        <span>⚠ Duplicate Ledger Number Detected (${matches.length})</span>
        <span class="badge badge-rose">Duplicate Ledger</span>
      </div>
      <div class="text-xs text-muted">This Ledger Number already exists in stored records. Duplicate ledger entries are not recommended — review matching loan(s) below.</div>
      <div class="dup-match-list mt-8">
        ${matches.slice(0, 5).map((dl) => {
          const cust = custMap instanceof Map ? custMap.get(dl.cid) : null;
          const st = isLoanArchived(dl) ? dl.renewalStatus : getLoanRenewalState(dl);
          return `
            <div class="dup-match-item">
              <div>
                <div class="fw-bold text-navy">Ledger: ${esc(dl.ledger || '—')}${dl.loanAccountNumber ? ` · A/c: ${esc(dl.loanAccountNumber)}` : ''}</div>
                <div class="text-xs text-muted">${esc(cust?.name || 'Borrower')} · ${esc(formatDateDisplay(dl.date))} · ${esc(formatInr(dl.amount))}</div>
              </div>
              ${st ? `<span class="badge badge-slate">${esc(st)}</span>` : ''}
            </div>
          `;
        }).join('')}
      </div>
    </div>
  `;
}

export function renderActiveModal(store, ui) {
  const m = ui.modal;
  if (!m) return '';
  const s = store.settings;
  const photoMap = new Map(store.photos.map((p) => [p.id, p]));
  const custMap = new Map(store.customers.map((c) => [c.id, c]));

  let title = '';
  let sizeClass = 'modal-md';
  let bodyHtml = '';
  let footerHtml = '';

  // 1. CUSTOMER FORM
  if (m.type === 'customerForm') {
    const f = m.form;
    title = f.id ? 'Edit Customer' : 'Add New Customer';
    sizeClass = 'modal-lg';
    const existingPortrait = f.photoId && !f.removePortrait ? photoMap.get(f.photoId) : null;
    const retainedKycs = (f.kycPhotoIds || []).filter((id) => !(f.removedKycIds || []).includes(id)).map((id) => photoMap.get(id)).filter(Boolean);

    bodyHtml = `
      <div class="form-grid-2">
        <label class="field"><span>Full Name *</span><input type="text" value="${esc(f.name)}" data-modal-input="name" autofocus /></label>
        <label class="field"><span>Mobile Number *</span><input type="text" inputmode="tel" value="${esc(f.mobile)}" data-modal-input="mobile" /></label>
        <label class="field"><span>Alternative Mobile Number</span><input type="text" inputmode="tel" value="${esc(f.altMobile)}" data-modal-input="altMobile" /></label>
        <label class="field"><span>Customer ID (Bank CIF)</span><input type="text" class="input-caps" value="${esc(f.bankCustomerId)}" data-modal-input="bankCustomerId" /></label>
        <label class="field span-2"><span>Full Address *</span><input type="text" value="${esc(f.address)}" data-modal-input="address" /></label>
        <label class="field"><span>Aadhaar Number</span><input type="text" inputmode="numeric" value="${esc(f.aadhaar)}" data-modal-input="aadhaar" /></label>
        <label class="field"><span>PAN</span><input type="text" class="input-caps" value="${esc(f.otherId)}" data-modal-input="otherId" /></label>
        <label class="field span-2"><span>Bank Account Number</span><input type="text" inputmode="numeric" value="${esc(f.account)}" data-modal-input="account" /></label>
      </div>

      <div data-cust-live="duplicates">${renderDuplicateMatchesHtml(findCustomerDuplicates(f, store.customers))}</div>

      <div class="subpanel-box mt-12">
        <div class="fw-bold text-navy fs-13">Nominee Details</div>
        <div class="form-grid-2 mt-8">
          <label class="field span-2"><span>Nominee Full Name</span><input type="text" value="${esc(f.nominee)}" data-modal-input="nominee" /></label>
          ${renderNomineeRelationControl({
            relation: f.nomineeRelation,
            isCustom: Boolean(f.nomineeRelationIsCustom || (f.nomineeRelation && !isPresetNomineeRelation(f.nomineeRelation))),
            selectKind: 'data-modal-nominee-select="customer"',
            customInputAttr: 'data-modal-input="nomineeRelation"'
          })}
          <label class="field"><span>Nominee Age</span><input type="text" inputmode="numeric" value="${esc(f.nomineeAge)}" data-modal-input="nomineeAge" /></label>
        </div>
      </div>

      <div class="two-col-grid mt-12">
        <div class="upload-zone">
          <div class="fw-bold text-navy fs-13">Borrower Portrait Photo</div>
          <div class="media-strip mt-8">
            ${m.pendingPortraitPreview ? `<div class="media-thumb-card"><img src="${esc(m.pendingPortraitPreview)}" alt="Portrait" /><button type="button" class="thumb-remove" data-action="modal-clear-new-portrait">✕</button></div>`
              : existingPortrait ? renderMediaThumbHtml(existingPortrait, true, 'modal-remove-existing-portrait')
              : `<div class="text-xs text-muted">No portrait selected</div>`}
          </div>
          <label class="btn btn-outline btn-xs file-btn mt-8">
            📷 Choose Portrait Photo
            <input type="file" accept="image/*" hidden data-modal-file="portrait" />
          </label>
        </div>

        <div class="upload-zone">
          <div class="fw-bold text-navy fs-13">KYC Documents (Images or PDF ≤ 5 MB)</div>
          <div class="media-strip mt-8">
            ${retainedKycs.map((p) => renderMediaThumbHtml(p, true, 'modal-remove-existing-kyc')).join('')}
            ${(m.pendingKycPreviews || []).map((k, idx) => `
              <div class="media-thumb-card">
                ${k.isPdf ? `<div class="pdf-thumb-box"><span class="pdf-badge">PDF</span><span class="pdf-name">${esc(k.name)}</span></div>`
                  : `<img src="${esc(k.preview)}" alt="${esc(k.name)}" />`}
                <button type="button" class="thumb-remove" data-action="modal-remove-new-kyc" data-idx="${idx}">✕</button>
              </div>
            `).join('')}
            ${retainedKycs.length === 0 && !(m.pendingKycPreviews || []).length ? `<div class="text-xs text-muted">No KYC attachments</div>` : ''}
          </div>
          <label class="btn btn-outline btn-xs file-btn mt-8">
            ＋ Attach KYC Image / PDF
            <input type="file" accept="image/*,application/pdf,.pdf" multiple hidden data-modal-file="kyc" />
          </label>
        </div>
      </div>
      ${m.error ? `<div class="alert-banner warn mt-12">${esc(m.error)}</div>` : ''}
    `;
    footerHtml = `
      <button type="button" class="btn btn-outline" data-action="close-modal">Cancel</button>
      <button type="button" class="btn btn-primary" data-action="submit-customer" ${m.busy ? 'disabled' : ''}>${m.busy ? 'Saving...' : 'Save Customer'}</button>
    `;
  }

  // 2. CUSTOMER DETAIL
  else if (m.type === 'customerDetail') {
    const c = store.customers.find((x) => x.id === m.id);
    if (!c) return '';
    title = `Customer Profile · ${c.name}`;
    sizeClass = 'modal-lg';
    const portrait = photoMap.get(c.photoId);
    const kycFiles = (c.kycPhotoIds || []).map((id) => photoMap.get(id)).filter(Boolean);
    const linkedLoans = store.loans.filter((l) => l.cid === c.id);
    const initials = (c.name || '?').slice(0, 2).toUpperCase();

    bodyHtml = `
      <div class="detail-hero">
        ${portrait?.dataUrl ? `<img src="${esc(portrait.dataUrl)}" class="avatar-lg clickable" data-action="open-lightbox" data-id="${esc(portrait.id)}" alt="${esc(c.name)}" />`
          : portrait?.cloudUrl ? `<button type="button" class="avatar-circle-lg clickable" style="background:${avatarColor(c.name)};border:0" data-action="open-lightbox" data-id="${esc(portrait.id)}" title="Load portrait from Google Drive">☁</button>`
          : `<div class="avatar-circle-lg" style="background:${avatarColor(c.name)}">${esc(initials)}</div>`}
        <div>
          <div class="fs-18 fw-bold text-navy">${esc(c.name)}</div>
          <div class="text-xs text-muted">${linkedLoans.length} linked gold loan(s)${portrait && !portrait.dataUrl && portrait.cloudUrl ? ` · <button type="button" class="btn btn-outline btn-xs" data-action="load-drive-photo" data-id="${esc(portrait.id)}">☁ Load Portrait from Drive</button>` : ''}</div>
          <div class="detail-meta-grid mt-8">
            <div><strong>Mobile:</strong> ${esc(c.mobile || '—')}</div>
            <div><strong>Alt. Mobile:</strong> ${esc(c.altMobile || '—')}</div>
            <div><strong>Customer ID (CIF):</strong> ${esc(c.bankCustomerId || c.ifsc || '—')}</div>
            <div><strong>Bank Account No.:</strong> ${esc(c.account || '—')}</div>
            <div><strong>Aadhaar:</strong> ${esc(c.aadhaar || '—')}</div>
            <div><strong>PAN:</strong> ${esc(c.otherId || '—')}</div>
            <div class="span-2"><strong>Nominee:</strong> ${esc(formatNomineeSummary(c.nominee, c.nomineeRelation, c.nomineeAge))}</div>
            <div class="span-2"><strong>Address:</strong> ${esc(c.address || '—')}</div>
          </div>
        </div>
      </div>

      <div class="section-divider"></div>
      <div class="fw-bold text-navy fs-13">KYC Documents (${kycFiles.length})</div>
      <div class="media-strip mt-8">
        ${kycFiles.length ? kycFiles.map((p) => renderMediaThumbHtml(p, false)).join('') : `<div class="text-xs text-muted">No KYC documents attached.</div>`}
      </div>

      ${(() => {
        const currentLinks = c.links || [];
        const linkedIds = new Set(currentLinks.map((lk) => lk.targetId));
        const suggestions = findRelatedCustomerSuggestions(c, store.customers);
        const manualCandidates = store.customers.filter((x) => x.id !== c.id && !linkedIds.has(x.id));
        return `
          <div class="section-divider"></div>
          <div class="panel-head-row wrap" style="margin-bottom:6px">
            <div>
              <div class="fw-bold text-navy fs-13">Related Linked Customers (${currentLinks.length})</div>
              <div class="text-xs text-muted">Bidirectional links — loans, balances &amp; transactions remain strictly separate</div>
            </div>
          </div>
          ${currentLinks.length > 0 ? `
            <div class="dup-match-list mt-8">
              ${currentLinks.map((lk) => {
                const target = custMap.get(lk.targetId);
                return `
                  <div class="dup-match-item">
                    <div>
                      <div class="fw-bold text-navy">${esc(target?.name || 'Unknown Customer')} <span class="text-xs text-muted">· ID: ${esc(target ? displayCustomerId(target) : lk.targetId)}</span></div>
                      <div class="text-xs text-muted">Reason: <span class="badge badge-teal">${esc(lk.reason || 'Manual Link')}</span>${target?.mobile ? ` · ${esc(target.mobile)}` : ''}</div>
                    </div>
                    <div class="btn-group">
                      ${target ? `<button type="button" class="btn btn-outline btn-xs" data-action="view-customer" data-id="${esc(target.id)}">Open Profile</button>` : ''}
                      <button type="button" class="btn btn-danger-soft btn-xs" data-action="unlink-customer" data-source-id="${esc(c.id)}" data-id="${esc(lk.targetId)}">Unlink</button>
                    </div>
                  </div>
                `;
              }).join('')}
            </div>
          ` : `<div class="text-xs text-muted mt-8">No related customer records linked yet.</div>`}

          ${suggestions.length > 0 ? `
            <div class="dup-warn-card mt-12">
              <div class="dup-warn-head">
                <span>Suggested Related Customers (${suggestions.length})</span>
                <span class="badge badge-amber">Approval Required</span>
              </div>
              <div class="dup-match-list mt-8">
                ${suggestions.map((sg) => `
                  <div class="dup-match-item">
                    <div>
                      <div class="fw-bold text-navy">${esc(sg.customer.name)} <span class="text-xs text-muted">· ID: ${esc(displayCustomerId(sg.customer))}</span></div>
                      <div class="text-xs text-muted">Shared ${esc(sg.matchedFields.join(', '))}</div>
                    </div>
                    <div class="btn-group">
                      <button type="button" class="btn btn-outline btn-xs" data-action="view-customer" data-id="${esc(sg.customer.id)}">Open Profile</button>
                      <button type="button" class="btn btn-emerald btn-xs" data-action="approve-customer-link" data-source-id="${esc(c.id)}" data-id="${esc(sg.customer.id)}" data-reason="Shared ${esc(sg.matchedFields.join(', '))}">✓ Approve Link</button>
                    </div>
                  </div>
                `).join('')}
              </div>
            </div>
          ` : ''}

          ${manualCandidates.length > 0 ? `
            <div class="subpanel-box mt-12">
              <div class="fw-bold text-navy fs-12">Link Another Customer Manually</div>
              <div class="form-grid-2 mt-8">
                <label class="field">
                  <span>Select Customer</span>
                  <select data-link-input="targetId">
                    <option value="">-- Choose customer --</option>
                    ${manualCandidates.map((cand) => `<option value="${esc(cand.id)}" ${m.linkTargetId === cand.id ? 'selected' : ''}>${esc(cand.name)} · ${esc(displayCustomerId(cand))}${cand.mobile ? ` · ${esc(cand.mobile)}` : ''}${cand.otherId ? ` · PAN: ${esc(cand.otherId)}` : ''}${cand.aadhaar ? ` · Aadhaar: ${esc(cand.aadhaar)}` : ''}</option>`).join('')}
                  </select>
                </label>
                <label class="field">
                  <span>Link Reason</span>
                  <input type="text" placeholder="Relationship or shared info" value="${esc(m.linkReason || '')}" data-link-input="reason" />
                </label>
              </div>
              <div class="mt-8">
                <button type="button" class="btn btn-outline btn-xs" data-action="manual-link-customer" data-source-id="${esc(c.id)}">🔗 Link Selected Customer</button>
              </div>
            </div>
          ` : ''}
        `;
      })()}

      <div class="section-divider"></div>
      <div class="fw-bold text-navy fs-13">Linked Gold Loans (${linkedLoans.length}) · Customer ID: ${esc(displayCustomerId(c))}</div>
      ${linkedLoans.length ? `
        <div class="table-scroll mt-8">
          <table class="data-table compact">
            <thead><tr><th>Ledger</th><th>Loan A/c</th><th class="ta-right">Amount</th><th class="ta-right">Fee</th><th>Date</th><th>Due</th><th>Status</th><th></th></tr></thead>
            <tbody>
              ${linkedLoans.map((l) => `
                <tr>
                  <td class="fw-bold">${esc(l.ledger || '—')}</td>
                  <td>${esc(l.loanAccountNumber || '—')}</td>
                  <td class="ta-right">${esc(formatInr(l.amount))}</td>
                  <td class="ta-right">${esc(formatInr(l.charge))}</td>
                  <td>${esc(formatDateDisplay(l.date))}</td>
                  <td>${esc(formatDateDisplay(l.renewal))}</td>
                  <td>${esc(l.renewalStatus)}</td>
                  <td class="ta-right"><button type="button" class="btn btn-outline btn-xs" data-action="view-loan" data-id="${esc(l.id)}">View</button></td>
                </tr>
              `).join('')}
            </tbody>
          </table>
        </div>
      ` : `<div class="text-xs text-muted mt-8">No loans linked to this customer yet.</div>`}
    `;
    footerHtml = `
      <button type="button" class="btn btn-danger-soft" data-action="delete-customer" data-id="${esc(c.id)}">Delete</button>
      <button type="button" class="btn btn-outline" data-action="edit-customer" data-id="${esc(c.id)}">✎ Edit Profile</button>
      <button type="button" class="btn btn-primary" data-action="close-modal">Close</button>
    `;
  }

  // 3. DELETE CUSTOMER IMPACT
  else if (m.type === 'customerDelete') {
    const impact = store.getCustomerDeleteImpact(m.id);
    if (!impact) return '';
    title = `Delete Customer · ${impact.customer.name}`;
    sizeClass = 'modal-md';
    bodyHtml = `
      <div class="alert-banner warn">
        Deleting <strong>${esc(impact.customer.name)}</strong> removes their profile and <strong>${impact.customerPhotos.length}</strong> portrait/KYC file(s).
      </div>
      <div class="impact-box mt-12">
        <div><strong>Linked Gold Loans:</strong> ${impact.linkedLoans.length}</div>
        <div><strong>Exclusive Loan Photos:</strong> ${impact.exclusiveLoanPhotos.length}</div>
        <div><strong>${esc(s.appraiser2Name)} Accrued Reduction (if deleting loans):</strong> ${esc(formatInr(impact.a2AccruedReduction))}</div>
        <div><strong>${esc(s.helperName)} Accrued Reduction (if deleting loans):</strong> ${esc(formatInr(impact.helperA1AccruedReduction))}</div>
      </div>
      <p class="text-xs text-muted mt-12">Choose whether to preserve linked gold loans (with borrower details archived in notes) or permanently cascade-delete the customer and all linked loans.</p>
    `;
    footerHtml = `
      <button type="button" class="btn btn-outline" data-action="close-modal">Cancel</button>
      ${impact.linkedLoans.length > 0 ? `
        <button type="button" class="btn btn-outline" data-action="confirm-delete-customer" data-id="${esc(impact.customer.id)}" data-cascade="false">Delete Profile Only</button>
        <button type="button" class="btn btn-danger" data-action="confirm-delete-customer" data-id="${esc(impact.customer.id)}" data-cascade="true">Delete Customer &amp; ${impact.linkedLoans.length} Loan(s)</button>
      ` : `
        <button type="button" class="btn btn-danger" data-action="confirm-delete-customer" data-id="${esc(impact.customer.id)}" data-cascade="false">Confirm Delete</button>
      `}
    `;
  }

  // 4. LOAN FORM
  else if (m.type === 'loanForm') {
    const f = m.form;
    title = f.id ? 'Edit Gold Loan' : 'Register New Gold Loan';
    sizeClass = 'modal-lg';
    const amt = parseFloat(f.amount) || 0;
    const autoFee = calculateAppraisalFee(amt, s, f.isBankStaff);
    const displayedCharge = f.isBankStaff ? 0 : (f.chargeTouched ? (parseFloat(f.charge) || 0) : autoFee);
    const chargeInputVal = f.isBankStaff ? '0' : (f.chargeTouched ? String(f.charge ?? '') : formatEditableAmount(autoFee));
    const alloc = allocateFee(displayedCharge, s);
    const sundayWarn = isSunday(f.date) || isSunday(f.renewal);
    const matchingHoliday = store.holidays.find((h) => h.date === f.date || h.date === f.renewal);

    const existingPhotos = (f.imageIds || []).filter((id) => !(f.removedPhotoIds || []).includes(id)).map((id) => photoMap.get(id)).filter(Boolean);
    const existingGold = existingPhotos.find((p) => p.type === 'gold');
    const existingApp = existingPhotos.find((p) => p.type === 'application');

    const filteredCustomers = store.customers.filter((c) => matchesCustomerQuery(c, f.custSearch));
    const selectedCust = custMap.get(f.cid) || null;
    const selectedCustBankId = selectedCust ? (selectedCust.bankCustomerId || selectedCust.ifsc || '') : '';

    bodyHtml = `
      ${!f.id ? `
        <div class="tab-toggle-bar">
          <button type="button" class="filter-chip ${f.createNewCust ? 'active' : ''}" data-action="loan-cust-mode" data-mode="new">＋ Add New Customer</button>
          <button type="button" class="filter-chip ${!f.createNewCust ? 'active' : ''}" data-action="loan-cust-mode" data-mode="existing">Existing (${store.customers.length})</button>
        </div>
      ` : ''}

      ${!f.createNewCust ? `
        <div class="subpanel-box mt-12">
          <label class="field">
            <span>Search Existing Customer</span>
            <input type="text" placeholder="Search name, mobile, PAN, Aadhaar, account, CID, address..." value="${esc(f.custSearch || '')}" data-loan-input="custSearch" />
          </label>
          <div class="borrower-picker-list mt-8" data-loan-live="borrowerList">
            ${renderBorrowerPickerItemsHtml(filteredCustomers, f.cid, f.custSearch)}
          </div>
          ${selectedCust ? `
            <div class="selected-borrower-card mt-8">
              <div class="selected-borrower-title">Selected: ${esc(selectedCust.name)}</div>
              <div class="selected-borrower-grid">
                <div><strong>Mobile:</strong> ${esc(selectedCust.mobile || '—')}${selectedCust.altMobile ? ` · Alt: ${esc(selectedCust.altMobile)}` : ''}</div>
                <div><strong>Bank A/c / CID:</strong> ${esc(selectedCust.account || '—')}${selectedCustBankId ? ` / ${esc(selectedCustBankId)}` : ''}</div>
                <div><strong>Aadhaar / PAN:</strong> ${esc(selectedCust.aadhaar || '—')}${selectedCust.otherId ? ` · ${esc(selectedCust.otherId)}` : ''}</div>
                <div><strong>Nominee:</strong> ${esc(formatNomineeSummary(selectedCust.nominee, selectedCust.nomineeRelation, selectedCust.nomineeAge))}</div>
                <div style="grid-column: span 2"><strong>Address:</strong> ${esc(selectedCust.address || '—')}</div>
              </div>
            </div>
          ` : `<div class="text-xs text-rose mt-8 fw-semibold">Select a customer from the list above.</div>`}
        </div>
      ` : `
        <div class="subpanel-box mt-12">
          <div class="fw-bold text-navy fs-13">New Borrower Profile</div>
          <div class="form-grid-2 mt-8">
            <label class="field"><span>Full Name *</span><input type="text" value="${esc(f.newCustName)}" data-loan-input="newCustName" /></label>
            <label class="field"><span>Mobile Number *</span><input type="text" inputmode="tel" value="${esc(f.newCustMobile)}" data-loan-input="newCustMobile" /></label>
            <label class="field"><span>Alternative Mobile Number</span><input type="text" inputmode="tel" value="${esc(f.altMobile || '')}" data-loan-input="altMobile" /></label>
            <label class="field"><span>Customer ID (Bank CIF)</span><input type="text" class="input-caps" value="${esc(f.bankCustomerId || '')}" data-loan-input="bankCustomerId" /></label>
            <label class="field span-2"><span>Full Address *</span><input type="text" value="${esc(f.newCustAddress || '')}" data-loan-input="newCustAddress" /></label>
          </div>
          <details class="mt-8">
            <summary class="text-xs fw-semibold text-muted pointer">＋ Optional Aadhaar, PAN &amp; Bank Account</summary>
            <div class="form-grid-2 mt-8">
              <label class="field"><span>Aadhaar Number</span><input type="text" inputmode="numeric" value="${esc(f.newCustAadhaar || '')}" data-loan-input="newCustAadhaar" /></label>
              <label class="field"><span>PAN</span><input type="text" class="input-caps" value="${esc(f.newCustOtherId || '')}" data-loan-input="newCustOtherId" /></label>
              <label class="field span-2"><span>Bank Account Number</span><input type="text" inputmode="numeric" value="${esc(f.newCustAccount || '')}" data-loan-input="newCustAccount" /></label>
            </div>
          </details>
          <div data-loan-cust-live="duplicates">${renderDuplicateMatchesHtml(findCustomerDuplicates({
            mobile: f.newCustMobile,
            aadhaar: f.newCustAadhaar,
            otherId: f.newCustOtherId,
            account: f.newCustAccount,
            bankCustomerId: f.bankCustomerId
          }, store.customers))}</div>
        </div>
      `}

      <div class="subpanel-box mt-12">
        <div class="fw-bold text-navy fs-13">${f.createNewCust ? 'Nominee Details' : 'Credentials &amp; Nominee (Loan Record)'}</div>
        <div class="form-grid-2 mt-8">
          ${!f.createNewCust ? `
            <label class="field"><span>Customer ID (Bank CIF)</span><input type="text" class="input-caps" value="${esc(f.bankCustomerId || '')}" data-loan-input="bankCustomerId" /></label>
            <label class="field"><span>Alternative Mobile Number</span><input type="text" inputmode="tel" value="${esc(f.altMobile || '')}" data-loan-input="altMobile" /></label>
          ` : ''}
          <label class="field span-2"><span>Nominee Full Name</span><input type="text" value="${esc(f.nominee || '')}" data-loan-input="nominee" /></label>
          ${renderNomineeRelationControl({
            relation: f.nomineeRelation || '',
            isCustom: Boolean(f.nomineeRelationIsCustom || (f.nomineeRelation && !isPresetNomineeRelation(f.nomineeRelation))),
            selectKind: 'data-modal-nominee-select="loan"',
            customInputAttr: 'data-loan-input="nomineeRelation"'
          })}
          <label class="field"><span>Nominee Age</span><input type="text" inputmode="numeric" value="${esc(f.nomineeAge || '')}" data-loan-input="nomineeAge" /></label>
        </div>
      </div>

      <div class="form-grid-2 mt-12">
        <label class="field"><span>Ledger Number *</span><input type="text" value="${esc(f.ledger)}" data-loan-input="ledger" /></label>
        <label class="field"><span>Loan A/c Number</span><input type="text" inputmode="numeric" value="${esc(f.loanAccountNumber)}" data-loan-input="loanAccountNumber" /></label>
        <label class="field"><span>Loan Amount (₹) *</span><input type="text" inputmode="decimal" value="${esc(f.amount)}" data-loan-input="amount" /></label>
        <div class="field">
          <span>Appraisal Fee (₹)</span>
          <div class="inline-pair">
            <input type="text" inputmode="decimal" value="${esc(chargeInputVal)}" data-loan-input="charge" ${f.isBankStaff ? 'disabled' : ''} />
            <button type="button" class="btn btn-outline btn-xs" data-action="loan-auto-fee" data-loan-live="autoFeeBtn" ${f.isBankStaff ? 'disabled' : ''}>Auto (${formatInr(autoFee)})</button>
          </div>
        </div>
        <label class="field"><span>Date of Loan</span><input type="date" value="${esc(f.date)}" data-loan-input="date" /></label>
        <label class="field"><span>Due / Renewal Date</span><input type="date" value="${esc(f.renewal)}" data-loan-input="renewal" /></label>
      </div>
      <div data-loan-live="ledgerDup">${renderLedgerDuplicatesHtml(findLedgerDuplicates(f.ledger, store.loans, f.id), custMap)}</div>

      <div class="loan-type-row mt-8">
        <div>
          <div class="fw-bold text-navy fs-12">Loan Type</div>
        </div>
        <div class="loan-type-switch" role="group" aria-label="Loan Type">
          <button type="button" class="loan-type-opt ${f.loanType === 'PA' ? 'active-pa' : ''}" data-action="loan-set-type" data-value="PA">PA</button>
          <button type="button" class="loan-type-opt ${f.loanType === 'PF' ? 'active-pf' : ''}" data-action="loan-set-type" data-value="PF">PF</button>
        </div>
      </div>

      <label class="check-row mt-8">
        <input type="checkbox" ${f.isBankStaff ? 'checked' : ''} data-loan-check="isBankStaff" />
        <span><strong>Bank Staff Loan (₹0 Appraisal Fee)</strong></span>
      </label>

      ${sundayWarn ? `<div class="alert-banner warn mt-8">⚠ Selected Loan Date or Due Date falls on a Sunday.</div>` : ''}
      ${matchingHoliday ? `<div class="alert-banner warn mt-8">📅 Matches configured Holiday: ${esc(matchingHoliday.name)} (${esc(formatDateDisplay(matchingHoliday.date))})</div>` : ''}

      <div class="mini-stat-row mt-12">
        <div class="mini-stat"><span>${esc(s.appraiser1Name)}</span><strong class="text-emerald" data-loan-live="a1">${esc(formatInr(alloc.a1))}</strong></div>
        <div class="mini-stat"><span>${esc(s.appraiser2Name)}</span><strong class="text-blue" data-loan-live="a2">${esc(formatInr(alloc.a2))}</strong></div>
        <div class="mini-stat"><span>${esc(s.helperName)}</span><strong class="text-amber" data-loan-live="helper">${esc(formatInr(alloc.helper))}</strong></div>
      </div>

      <div class="two-col-grid mt-12">
        <div class="upload-zone">
          <div class="fw-bold text-navy fs-12">Gold Ornament Photo</div>
          <div class="media-strip mt-8">
            ${m.pendingGoldPreview ? `<div class="media-thumb-card"><img src="${esc(m.pendingGoldPreview)}" alt="Gold" /><button type="button" class="thumb-remove" data-action="modal-clear-loan-photo" data-kind="gold">✕</button></div>`
              : existingGold ? renderMediaThumbHtml(existingGold, true, 'modal-remove-existing-loan-photo')
              : `<div class="text-xs text-muted">No gold photo</div>`}
          </div>
          <label class="btn btn-outline btn-xs file-btn mt-8">📷 Attach Gold Photo<input type="file" accept="image/*" hidden data-modal-file="gold" /></label>
        </div>
        <div class="upload-zone">
          <div class="fw-bold text-navy fs-12">Loan Application Photo</div>
          <div class="media-strip mt-8">
            ${m.pendingAppPreview ? `<div class="media-thumb-card"><img src="${esc(m.pendingAppPreview)}" alt="Application" /><button type="button" class="thumb-remove" data-action="modal-clear-loan-photo" data-kind="app">✕</button></div>`
              : existingApp ? renderMediaThumbHtml(existingApp, true, 'modal-remove-existing-loan-photo')
              : `<div class="text-xs text-muted">No application photo</div>`}
          </div>
          <label class="btn btn-outline btn-xs file-btn mt-8">📄 Attach Application<input type="file" accept="image/*" hidden data-modal-file="application" /></label>
        </div>
      </div>

      <label class="field mt-12"><span>Notes</span><textarea rows="2" data-loan-input="notes">${esc(f.notes)}</textarea></label>
      ${m.error ? `<div class="alert-banner warn mt-8">${esc(m.error)}</div>` : ''}
    `;
    footerHtml = `
      <button type="button" class="btn btn-outline" data-action="close-modal">Cancel</button>
      <button type="button" class="btn btn-primary" data-action="submit-loan" ${m.busy ? 'disabled' : ''}>${m.busy ? 'Saving...' : 'Save Gold Loan'}</button>
    `;
  }

  // 5. LOAN DETAIL
  else if (m.type === 'loanDetail') {
    const l = store.loans.find((x) => x.id === m.id);
    if (!l) return '';
    const cust = custMap.get(l.cid);
    const alloc = allocateFee(l.charge, s);
    const photos = (l.imageIds || []).map((id) => photoMap.get(id)).filter(Boolean);
    const prevPhotos = (l.previousImageIds || []).map((id) => photoMap.get(id)).filter(Boolean);
    title = `Gold Loan · ${l.ledger || l.id}`;
    sizeClass = 'modal-lg';

    const resolvedCustomerId = l.bankCustomerId || cust?.bankCustomerId || cust?.ifsc || '';
    const resolvedAltMobile = l.altMobile || cust?.altMobile || '';
    const resolvedNominee = l.nominee || cust?.nominee || '';
    const resolvedNomineeRelation = l.nomineeRelation || cust?.nomineeRelation || '';
    const resolvedNomineeAge = l.nomineeAge || cust?.nomineeAge || '';
    const normLoanType = normalizeLoanType(l.loanType);

    bodyHtml = `
      <div class="detail-meta-grid">
        <div><strong>Borrower:</strong> ${esc(cust?.name || 'Unknown')} ${cust?.mobile ? `(${esc(cust.mobile)})` : ''}</div>
        <div><strong>Status:</strong> ${esc(l.renewalStatus)}${normLoanType ? ` · <span class="badge ${normLoanType === 'PA' ? 'badge-teal' : 'badge-indigo'}">${esc(normLoanType)}</span>` : ''}</div>
        <div><strong>Ledger No.:</strong> ${esc(l.ledger || '—')}</div>
        <div><strong>Loan A/c No.:</strong> ${esc(l.loanAccountNumber || '—')}</div>
        <div><strong>Customer ID:</strong> ${esc(resolvedCustomerId || '—')}</div>
        <div><strong>Alt. Mobile:</strong> ${esc(resolvedAltMobile || '—')}</div>
        <div class="span-2"><strong>Nominee:</strong> ${esc(formatNomineeSummary(resolvedNominee, resolvedNomineeRelation, resolvedNomineeAge))}</div>
        <div><strong>Loan Amount:</strong> ${esc(formatInr(l.amount))}</div>
        <div><strong>Appraisal Fee:</strong> ${l.isBankStaff ? 'Bank Staff (₹0)' : esc(formatInr(l.charge))}</div>
        <div><strong>Loan Date:</strong> ${esc(formatDateDisplay(l.date))}</div>
        <div><strong>Due Date:</strong> ${esc(formatDateDisplay(l.renewal))}</div>
      </div>

      <div class="mini-stat-row mt-12">
        <div class="mini-stat"><span>${esc(s.appraiser1Name)} Share</span><strong class="text-emerald">${esc(formatInr(l.isBankStaff ? 0 : alloc.a1))}</strong></div>
        <div class="mini-stat"><span>${esc(s.appraiser2Name)} Share</span><strong class="text-blue">${esc(formatInr(l.isBankStaff ? 0 : alloc.a2))}</strong></div>
        <div class="mini-stat"><span>${esc(s.helperName)} Split (A1/A2)</span><strong class="text-amber">${esc(formatInr(alloc.helper))} (${esc(formatInr(alloc.payA1))}/${esc(formatInr(alloc.payA2))})</strong></div>
      </div>

      ${l.notes ? `<div class="info-box mt-12"><strong>Notes:</strong> ${esc(l.notes)}</div>` : ''}

      <div class="section-divider"></div>
      <div class="fw-bold text-navy fs-13">Photos (${photos.length})</div>
      <div class="media-strip mt-8">
        ${photos.length ? photos.map((p) => renderMediaThumbHtml(p, false)).join('') : `<div class="text-xs text-muted">No photos attached.</div>`}
      </div>
      ${prevPhotos.length ? `
        <div class="fw-bold text-navy fs-12 mt-12">Previous Renewal Photos (${prevPhotos.length})</div>
        <div class="media-strip mt-8">${prevPhotos.map((p) => renderMediaThumbHtml(p, false)).join('')}</div>
      ` : ''}

      ${(l.renewalHistory || []).length ? `
        <div class="section-divider"></div>
        <div class="fw-bold text-navy fs-13">Renewal &amp; Audit History</div>
        <div class="audit-list mt-8">
          ${l.renewalHistory.map((h) => `
            <div class="audit-row">
              <span class="fw-semibold">${esc(formatDateDisplay(h.date))}</span>
              <span>${esc(h.action)} ${h.previousDate ? `(was ${esc(formatDateDisplay(h.previousDate))})` : ''}</span>
              ${h.note ? `<span class="text-muted">${esc(h.note)}</span>` : ''}
            </div>
          `).join('')}
        </div>
      ` : ''}
    `;
    footerHtml = `
      <button type="button" class="btn btn-danger-soft" data-action="delete-loan" data-id="${esc(l.id)}">Delete</button>
      <button type="button" class="btn btn-outline" data-action="open-reminder" data-id="${esc(l.id)}">📄 Reminder Poster</button>
      ${!isLoanArchived(l) ? `<button type="button" class="btn btn-outline" data-action="open-renew-loan" data-id="${esc(l.id)}">◷ Renew / Close</button>` : ''}
      <button type="button" class="btn btn-primary" data-action="edit-loan" data-id="${esc(l.id)}">✎ Edit Loan</button>
    `;
  }

  // 6. DELETE LOAN IMPACT
  else if (m.type === 'loanDelete') {
    const impact = store.getLoanDeleteImpact(m.id);
    if (!impact) return '';
    title = `Delete Gold Loan · ${impact.loan.ledger || impact.loan.id}`;
    sizeClass = 'modal-md';
    bodyHtml = `
      <div class="alert-banner warn">
        Confirm permanent deletion of loan <strong>${esc(impact.loan.ledger || impact.loan.id)}</strong> (${esc(formatInr(impact.loan.amount))}).
      </div>
      <div class="impact-box mt-12">
        <div><strong>Borrower:</strong> ${esc(impact.customer?.name || 'Unknown')}</div>
        <div><strong>Exclusive Photos Deleted:</strong> ${impact.exclusivePhotos.length} (Shared preserved: ${impact.sharedPhotoCount})</div>
        ${impact.predecessorLoan ? `<div><strong>Unlinks Predecessor:</strong> ${esc(impact.predecessorLoan.ledger)}</div>` : ''}
        ${impact.successorLoan ? `<div><strong>Unlinks Renewal Loan:</strong> ${esc(impact.successorLoan.ledger)}</div>` : ''}
        <div><strong>${esc(s.appraiser2Name)} Accrued Impact:</strong> −${esc(formatInr(impact.a2AccruedReduction))}</div>
        <div><strong>${esc(s.helperName)} Accrued Impact:</strong> −${esc(formatInr(impact.helperA1AccruedReduction))}</div>
      </div>
    `;
    footerHtml = `
      <button type="button" class="btn btn-outline" data-action="close-modal">Cancel</button>
      <button type="button" class="btn btn-danger" data-action="confirm-delete-loan" data-id="${esc(impact.loan.id)}">Confirm Delete Loan</button>
    `;
  }

  // 7. INSPECTION FORM
  else if (m.type === 'inspectionForm') {
    const f = m.form;
    title = f.id ? 'Edit Inspection' : 'Add Bank Inspection';
    sizeClass = 'modal-md';
    const charge = (parseInt(f.packets, 10) || 0) * (parseFloat(f.rate) || 0);
    const receivedVal = parseFloat(f.received) || 0;
    const pendingDue = Math.max(0, roundTwoDecimals(charge - receivedVal));
    const isReceivedMode = pendingDue <= 0 && charge > 0;
    const isReceivableMode = receivedVal <= 0 && charge > 0;
    const isPartialMode = !isReceivedMode && !isReceivableMode && charge > 0;
    const previewInsp = { received: receivedVal };
    const net = calculateInspectionNet(previewInsp, s);
    const bank = calculateBankShare(previewInsp, s);
    bodyHtml = `
      <div class="form-grid-2">
        <label class="field"><span>Inspection Date</span><input type="date" value="${esc(f.date)}" data-insp-input="date" /></label>
        <label class="field"><span>Branch Name</span><input type="text" value="${esc(f.branch)}" data-insp-input="branch" /></label>
        <label class="field"><span>Number of Packets</span><input type="text" inputmode="numeric" value="${esc(f.packets)}" data-insp-input="packets" /></label>
        <label class="field"><span>Rate per Packet (₹)</span><input type="text" inputmode="decimal" value="${esc(f.rate)}" data-insp-input="rate" /></label>
        <label class="field"><span>Calculated Charge</span><input type="text" disabled value="${esc(formatInr(charge))}" data-insp-live="charge" /></label>
        <label class="field"><span>Received Amount (₹)</span><input type="text" inputmode="decimal" value="${esc(f.received)}" data-insp-input="received" /></label>
      </div>
      <div class="field mt-12">
        <div class="panel-head-row" style="margin-bottom:6px">
          <span>Payment Status</span>
          <span class="badge ${isReceivedMode ? 'badge-emerald' : isPartialMode ? 'badge-amber' : 'badge-rose'}" data-insp-live="status">${isReceivedMode ? 'Received' : isPartialMode ? `Partial · Due ${formatInr(pendingDue)}` : 'Receivable (Pending)'}</span>
        </div>
        <div class="chip-group">
          <button type="button" class="filter-chip ${isReceivedMode ? 'active' : ''}" data-action="insp-mode-received">✓ Received</button>
          <button type="button" class="filter-chip ${isReceivableMode ? 'active' : ''}" data-action="insp-mode-receivable">◷ Receivable (Delayed)</button>
        </div>
      </div>
      <div class="mini-stat-row mt-12">
        <div class="mini-stat"><span>Bank Share</span><strong data-insp-live="bank">${esc(formatInr(bank))}</strong></div>
        <div class="mini-stat"><span>${esc(s.appraiser1Name)} Net</span><strong class="text-emerald" data-insp-live="net">${esc(formatInr(net))}</strong></div>
      </div>
      ${m.error ? `<div class="alert-banner warn mt-8">${esc(m.error)}</div>` : ''}
    `;
    footerHtml = `
      <button type="button" class="btn btn-outline" data-action="close-modal">Cancel</button>
      <button type="button" class="btn btn-primary" data-action="submit-inspection">Save Inspection</button>
    `;
  }

  // 8. PAYMENT RECORD / SETTLE / CORRECT
  else if (m.type === 'paymentForm') {
    const f = m.form;
    const summary = calculateSettlements(store.loans, store.payments, s, store.receivables);
    const bal = f.acct === 'a2' ? summary.a2 : summary.helper;
    const acctName = f.acct === 'a2' ? `${s.appraiser2Name} (Appraiser 2)` : `${s.helperName} (Helper)`;
    const isSettleMode = !f.id && f.mode === 'settle';
    title = f.id
      ? `Correct Settlement Payment · ${acctName}`
      : isSettleMode
        ? `Settle Full Balance · ${acctName}`
        : `Record Settlement Payment`;
    sizeClass = 'modal-md';
    bodyHtml = `
      <div class="mini-stat-row">
        <div class="mini-stat"><span>Accrued</span><strong>${esc(formatInr(bal.accrued))}</strong></div>
        <div class="mini-stat"><span>Paid</span><strong class="text-emerald">${esc(formatInr(bal.paid))}</strong></div>
        <div class="mini-stat"><span>Pending</span><strong class="text-rose">${esc(formatInr(bal.pending))}</strong></div>
      </div>
      <div class="field mt-12">
        <span>Settlement Account</span>
        <div class="chip-group">
          <button type="button" class="filter-chip ${f.acct === 'a2' ? 'active' : ''}" data-action="pay-select-acct" data-acct="a2" ${f.id ? 'disabled' : ''}>${esc(s.appraiser2Name)} (Appraiser 2)</button>
          <button type="button" class="filter-chip ${f.acct === 'hA1' ? 'active' : ''}" data-action="pay-select-acct" data-acct="hA1" ${f.id ? 'disabled' : ''}>${esc(s.helperName)} (Helper)</button>
        </div>
      </div>
      <div class="form-grid-2 mt-12">
        <label class="field"><span>Payment Date *</span><input type="date" value="${esc(f.date)}" data-pay-input="date" /></label>
        <label class="field"><span>Amount Actually Paid (₹) *</span><input type="text" inputmode="decimal" value="${esc(f.amount)}" data-pay-input="amount" /></label>
        <label class="field span-2"><span>${f.allowAdvance ? 'Note / Reference (Required for Advance) *' : 'Note / Reference'}</span><input type="text" value="${esc(f.note)}" data-pay-input="note" /></label>
      </div>
      <label class="check-row mt-8">
        <input type="checkbox" ${f.allowAdvance ? 'checked' : ''} data-pay-check="allowAdvance" />
        <span>Allow more than pending (Advance)</span>
      </label>
      ${m.error ? `<div class="alert-banner warn mt-8">${esc(m.error)}</div>` : ''}
    `;
    footerHtml = `
      <button type="button" class="btn btn-outline" data-action="close-modal">Cancel</button>
      <button type="button" class="btn ${isSettleMode ? 'btn-emerald' : 'btn-primary'}" data-action="submit-payment">${f.id ? 'Save Correction' : isSettleMode ? 'Confirm Settle Full' : 'Record Payment'}</button>
    `;
  }

  // 9. PAYMENT AUDIT LOG
  else if (m.type === 'paymentAudit') {
    const p = store.payments.find((x) => x.id === m.id);
    if (!p) return '';
    title = `Payment Audit Log · ${formatInr(p.amount)}`;
    sizeClass = 'modal-md';
    bodyHtml = `
      <div class="audit-list">
        ${(p.history || []).map((h) => `
          <div class="audit-row">
            <span class="fw-bold text-navy">${esc(h.action)}</span>
            <span class="text-xs text-muted">${esc(h.at)}</span>
            ${h.from && h.to ? `<div>${esc(formatInr(h.from.amount))} (${esc(h.from.date)}) → <strong>${esc(formatInr(h.to.amount))} (${esc(h.to.date)})</strong></div>` : ''}
            ${h.amount !== null && h.amount !== undefined ? `<div>Amount: <strong>${esc(formatInr(h.amount))}</strong> (${esc(formatDateDisplay(h.date))})</div>` : ''}
          </div>
        `).join('') || '<div class="text-xs text-muted">No audit events recorded.</div>'}
      </div>
    `;
    footerHtml = `<button type="button" class="btn btn-primary" data-action="close-modal">Close</button>`;
  }

  // 10. PAYMENT REVERSE CONFIRM
  else if (m.type === 'paymentReverse') {
    const p = store.payments.find((x) => x.id === m.id);
    if (!p) return '';
    title = 'Reverse Settlement Payment';
    sizeClass = 'modal-sm';
    bodyHtml = `<p>Reverse settlement payment of <strong>${esc(formatInr(p.amount))}</strong> recorded on ${esc(formatDateDisplay(p.date))}? The amount will be added back to pending balance while preserving the record marked Reversed.</p>`;
    footerHtml = `
      <button type="button" class="btn btn-outline" data-action="close-modal">Cancel</button>
      <button type="button" class="btn btn-danger" data-action="confirm-reverse-payment" data-id="${esc(p.id)}">Confirm Reverse</button>
    `;
  }

  // 11. RENEW OR CLOSE LOAN MODAL
  else if (m.type === 'renewManage') {
    const l = store.loans.find((x) => x.id === m.id);
    if (!l) return '';
    const f = m.form;
    const cust = custMap.get(l.cid);
    title = `Manage Loan Renewal · ${l.ledger || l.id}`;
    sizeClass = 'modal-md';
    bodyHtml = `
      <div class="info-box">
        <div><strong>Borrower:</strong> ${esc(cust?.name || 'Unknown')}</div>
        <div><strong>Current Amount:</strong> ${esc(formatInr(l.amount))} · Due ${esc(formatDateDisplay(l.renewal))}</div>
      </div>
      <div class="field mt-12">
        <span>Select Action (Renew or Close Only) *</span>
        <div class="tab-toggle-bar">
          <button type="button" class="filter-chip ${f.mode === 'renew' ? 'active' : ''}" data-action="renew-mode" data-mode="renew">🔄 Renew Loan</button>
          <button type="button" class="filter-chip ${f.mode === 'close' ? 'active' : ''}" data-action="renew-mode" data-mode="close">🔒 Close Loan</button>
        </div>
      </div>
      ${f.mode === 'renew' ? `
        <div class="form-grid-2 mt-12">
          <label class="field"><span>New Ledger Number *</span><input type="text" value="${esc(f.newLedger)}" data-renew-input="newLedger" /></label>
          <label class="field"><span>New Loan Amount (₹) *</span><input type="text" inputmode="decimal" value="${esc(f.newAmount)}" data-renew-input="newAmount" /></label>
          <label class="field"><span>Renewal Date (New Date)</span><input type="date" value="${esc(f.newDate)}" data-renew-input="newDate" /></label>
          <label class="field"><span>Next Renewal Due Date</span><input type="date" value="${esc(f.newRenewalDate)}" data-renew-input="newRenewalDate" /></label>
        </div>
        <div data-renew-live="ledgerDup">${renderLedgerDuplicatesHtml(findLedgerDuplicates(f.newLedger, store.loans), custMap)}</div>
        <label class="check-row mt-8">
          <input type="checkbox" ${f.applyCharge ? 'checked' : ''} data-renew-check="applyCharge" />
          <span data-renew-live="charge">Appraiser charge applies to this renewal (${esc(formatInr(calculateAppraisalFee(parseFloat(f.newAmount) || 0, s)))})</span>
        </label>
      ` : `
        <div class="alert-banner warn mt-12">Marking this loan as Closed Loan removes it from the active renewal queue while preserving its historical records.</div>
      `}
      <label class="field mt-12"><span>Notes / Closure Remarks</span><textarea rows="2" data-renew-input="notes">${esc(f.notes)}</textarea></label>
      ${m.error ? `<div class="alert-banner warn mt-8">${esc(m.error)}</div>` : ''}
    `;
    footerHtml = `
      <button type="button" class="btn btn-outline" data-action="close-modal">Cancel</button>
      <button type="button" class="btn ${f.mode === 'renew' ? 'btn-primary' : 'btn-danger'}" data-action="submit-renew">${f.mode === 'renew' ? 'Confirm Renewal' : 'Confirm Close'}</button>
    `;
  }

  // 12. PNB RENEWAL REMINDER NOTICE STUDIO (SIDE-BY-SIDE PC LAYOUT)
  else if (m.type === 'reminderPoster') {
    const l = store.loans.find((x) => x.id === m.id);
    if (!l) return '';
    const cust = custMap.get(l.cid) || { name: 'Borrower', mobile: '' };
    const f = m.form;
    title = `PNB Renewal Notice · ${cust.name} (${l.ledger || 'Loan'})`;
    sizeClass = 'modal-xl';
    bodyHtml = `
      <div class="reminder-desktop-split">
        <div class="reminder-controls">
          <div class="form-grid-2">
            <label class="field"><span>Reference / Ledger Top-Right</span><input type="text" value="${esc(f.referenceNo)}" data-rem-input="referenceNo" /></label>
            <label class="field"><span>No. of Items</span><input type="text" inputmode="numeric" value="${esc(f.itemCount)}" data-rem-input="itemCount" /></label>
            <label class="field"><span>Gross Weight</span><input type="text" value="${esc(f.grossWeight)}" data-rem-input="grossWeight" /></label>
            <label class="field"><span>Nett Weight</span><input type="text" value="${esc(f.nettWeight)}" data-rem-input="nettWeight" /></label>
          </div>

          <div class="check-grid mt-8">
            <label class="check-row"><input type="checkbox" ${f.showDue ? 'checked' : ''} data-rem-check="showDue" /><span>Show Due Date</span></label>
            <label class="check-row"><input type="checkbox" ${f.showGross ? 'checked' : ''} data-rem-check="showGross" /><span>Show Gross Weight</span></label>
            <label class="check-row"><input type="checkbox" ${f.showNett ? 'checked' : ''} data-rem-check="showNett" /><span>Show Nett Weight</span></label>
            <label class="check-row"><input type="checkbox" ${f.showItems ? 'checked' : ''} data-rem-check="showItems" /><span>Show No. of Items</span></label>
          </div>

          <div class="field mt-8">
            <span>Text Scale</span>
            <div class="chip-group">
              ${[[0.85, '85% Compact'], [1, '100% Standard'], [1.15, '115% Large']].map(([sc, lbl]) => `
                <button type="button" class="filter-chip ${Math.abs((f.fontScale || 1) - sc) < 0.02 ? 'active' : ''}" data-action="rem-scale" data-value="${sc}">${lbl}</button>
              `).join('')}
            </div>
          </div>

          <label class="field mt-8">
            <span>Tamil / English Notice Text</span>
            <textarea rows="5" data-rem-input="notice">${esc(f.notice)}</textarea>
          </label>

          <div class="btn-group wrap mt-12">
            <button type="button" class="btn btn-outline btn-sm" data-action="rem-save-default">☆ Save as Default Layout</button>
            <button type="button" class="btn btn-outline btn-sm" data-action="rem-reset-notice">↺ Default Tamil Notice</button>
          </div>
          <div class="btn-group wrap mt-8">
            <button type="button" class="btn btn-primary" data-action="rem-download" ${!m.previewUrl ? 'disabled' : ''}>⬇ Download PNG</button>
            <button type="button" class="btn btn-outline" data-action="rem-copy" ${!m.previewUrl ? 'disabled' : ''}>📋 Copy Image</button>
            ${cust.mobile ? `<button type="button" class="btn btn-emerald" data-action="rem-whatsapp">💬 WhatsApp (${esc(cust.mobile)})</button>` : ''}
          </div>
          ${m.error ? `<div class="alert-banner warn mt-8">${esc(m.error)}</div>` : ''}
        </div>

        <div class="reminder-preview-pane">
          ${m.previewUrl ? `<img src="${esc(m.previewUrl)}" alt="Renewal Notice" class="reminder-preview-img" />` : `<div class="poster-placeholder">Rendering crisp 3× poster...</div>`}
        </div>
      </div>
    `;
    footerHtml = `<button type="button" class="btn btn-primary" data-action="close-modal">Done</button>`;
  }

  // 13. RECEIVABLE FORM & RECEIPT
  else if (m.type === 'receivableForm') {
    const f = m.form;
    title = 'Add Income Adjustment';
    sizeClass = 'modal-sm';
    bodyHtml = `
      <div class="form-grid-2">
        <label class="field"><span>Source Date</span><input type="date" value="${esc(f.sourceDate)}" data-rec-input="sourceDate" /></label>
        <label class="field"><span>Amount (₹) *</span><input type="text" inputmode="decimal" value="${esc(f.amount)}" data-rec-input="amount" /></label>
        <label class="field span-2"><span>Description / Party *</span><input type="text" value="${esc(f.description)}" data-rec-input="description" /></label>
      </div>
      ${m.error ? `<div class="alert-banner warn mt-8">${esc(m.error)}</div>` : ''}
    `;
    footerHtml = `
      <button type="button" class="btn btn-outline" data-action="close-modal">Cancel</button>
      <button type="button" class="btn btn-primary" data-action="submit-receivable">Save Adjustment</button>
    `;
  } else if (m.type === 'receivableReceipt') {
    const rec = store.receivables.find((r) => r.id === m.id);
    if (!rec) return '';
    const due = Math.max(0, roundTwoDecimals(rec.amount - rec.paid));
    title = `Record Adjustment Receipt · ${rec.description || rec.id}`;
    sizeClass = 'modal-sm';
    bodyHtml = `
      <div class="info-box">Pending Due: <strong>${esc(formatInr(due))}</strong> of ${esc(formatInr(rec.amount))}</div>
      <div class="form-grid-2 mt-12">
        <label class="field"><span>Date</span><input type="date" value="${esc(m.form.date)}" data-rcp-input="date" /></label>
        <label class="field"><span>Amount Received (₹)</span><input type="text" inputmode="decimal" value="${esc(m.form.amount)}" data-rcp-input="amount" /></label>
        <label class="field span-2"><span>Reference</span><input type="text" value="${esc(m.form.reference)}" data-rcp-input="reference" /></label>
      </div>
      ${m.error ? `<div class="alert-banner warn mt-8">${esc(m.error)}</div>` : ''}
    `;
    footerHtml = `
      <button type="button" class="btn btn-outline" data-action="close-modal">Cancel</button>
      <button type="button" class="btn btn-primary" data-action="submit-rec-receipt">Record Receipt</button>
    `;
  }

  // 13b. GOLD RATE >10% DEVIATION CONFIRMATION
  else if (m.type === 'rateDeviationConfirm') {
    const c = m.candidate || {};
    const diffSign = Number(c.deviationPct) >= 0 ? '+' : '';
    title = 'Confirm Large Gold Rate Change';
    sizeClass = 'modal-md';
    bodyHtml = `
      <div class="alert-banner warn">
        The fetched 22K gold rate differs by <strong>${diffSign}${esc(c.deviationPct)}%</strong> from your last saved rate. Please confirm before applying.
      </div>
      <div class="mini-stat-row mt-12">
        <div class="mini-stat"><span>Last Saved 22K Rate</span><strong>${esc(formatInr(c.previousRate || 0))}</strong></div>
        <div class="mini-stat"><span>Fetched Live 22K Rate</span><strong class="text-rose">${esc(formatInr(c.rate || 0))}</strong></div>
      </div>
      <div class="info-box mt-12">
        <div><strong>Rate Source:</strong> ${esc(c.sourceUrl || 'https://digigoldloan.pnb.bank.in/')}</div>
        <div><strong>Fetched At:</strong> ${esc(c.fetchedAt ? new Date(c.fetchedAt).toLocaleString('en-IN') : 'Now')}</div>
      </div>
    `;
    footerHtml = `
      <button type="button" class="btn btn-outline" data-action="dismiss-rate-deviation">Keep Previous Rate</button>
      <button type="button" class="btn btn-primary" data-action="confirm-rate-deviation">Confirm &amp; Apply Rate</button>
    `;
  }

  // 14. LIGHTBOX
  else if (m.type === 'lightbox') {
    const ph = photoMap.get(m.id);
    if (!ph) return '';
    const hasLocal = Boolean(ph.dataUrl && ph.dataUrl.trim());
    title = ph.filename || 'Photo Preview';
    sizeClass = 'modal-xl';
    bodyHtml = `
      <div class="lightbox-stage">
        ${hasLocal ? `
          <img src="${esc(ph.dataUrl)}" alt="${esc(ph.filename || 'Photo')}" />
        ` : `
          <div class="lightbox-drive-empty">
            <div class="drive-empty-ico">☁</div>
            <div class="fs-15 fw-bold text-white">${m.loading ? 'Downloading photo from Google Drive...' : 'Stored in Google Drive'}</div>
            <p class="text-xs" style="color:#cbd5e1;margin:6px 0 14px">${esc(m.error || 'This image is stored in Google Drive (zero media bytes in Firestore). Connect Google Drive in Settings or open directly.')}</p>
            <div class="btn-group wrap" style="justify-content:center">
              ${!m.loading ? `<button type="button" class="btn btn-primary btn-sm" data-action="load-drive-photo" data-id="${esc(ph.id)}">☁ Load from Drive</button>` : ''}
              ${ph.cloudUrl ? `<button type="button" class="btn btn-outline btn-sm" data-action="open-drive-link" data-id="${esc(ph.id)}">↗ Open in Drive</button>` : ''}
            </div>
          </div>
        `}
      </div>
    `;
    footerHtml = `
      <button type="button" class="btn btn-outline" data-action="lightbox-copy" data-id="${esc(ph.id)}" ${!hasLocal ? 'disabled' : ''}>📋 Copy Image</button>
      <button type="button" class="btn btn-primary" data-action="lightbox-save" data-id="${esc(ph.id)}" ${!hasLocal ? 'disabled' : ''}>⬇ Save Image</button>
      ${ph.cloudUrl ? `<button type="button" class="btn btn-outline" data-action="open-drive-link" data-id="${esc(ph.id)}">↗ Open in Drive</button>` : ''}
      <button type="button" class="btn btn-outline" data-action="close-modal">Close</button>
    `;
  }

  // 15. DUPLICATE / MOBILE RESTRICTION / LEDGER SAVE CONFIRMATION POP-UP
  else if (m.type === 'duplicateSaveConfirm') {
    const matches = m.matches || [];
    const ledgerDuplicates = m.ledgerDuplicates || [];
    const hasMobileDup = matches.some((d) => d.blocksSave);
    const hasMobileNotice = Boolean(m.mobileFormatWarning) || hasMobileDup;
    const hasCustWarning = matches.length > 0 || Boolean(m.mobileFormatWarning);
    const hasLedgerDup = ledgerDuplicates.length > 0;
    title = hasLedgerDup && !hasCustWarning
      ? 'Duplicate Ledger Number Warning'
      : hasMobileNotice
        ? 'Mobile Number Notice'
        : 'Matching Customer Information Found';
    sizeClass = 'modal-md';
    bodyHtml = `
      ${m.mobileFormatWarning ? `
        <div class="alert-banner warn" style="background:#fff1f2;border-color:#fda4af;color:#be123c">
          Primary Mobile Number appears to contain multiple or non-standard numbers (<strong>${esc(m.mobileFormatWarning)}</strong>). It is recommended to keep one number here and use Alternative Mobile Number for extra numbers — or click <strong>${hasLedgerDup ? 'Proceed Anyway' : 'Continue &amp; Save'}</strong> to proceed anyway.
        </div>
      ` : ''}
      ${matches.length > 0 ? `
        <div class="alert-banner warn ${m.mobileFormatWarning ? 'mt-8' : ''}">
          ${hasMobileDup
            ? 'This primary Mobile Number already belongs to an existing customer record. Records stay completely separate and will never be merged — you can open an existing customer or proceed.'
            : 'Warning: The details you entered match existing customer profile(s). This does <strong>not</strong> block you — you can open an existing customer or proceed to save a separate customer record.'}
        </div>
        ${renderDuplicateMatchesHtml(matches)}
      ` : ''}
      ${hasLedgerDup ? `
        <div class="alert-banner warn ${hasCustWarning ? 'mt-12' : ''}" style="background:#fff1f2;border-color:#fda4af;color:#be123c">
          The Ledger Number${m.ledgerValue ? ` (<strong>${esc(m.ledgerValue)}</strong>)` : ''} already exists in stored records. Duplicate ledger entries are not recommended — go back to edit, or click <strong>Proceed Anyway</strong> if this duplicate is intentional.
        </div>
        ${renderLedgerDuplicatesHtml(ledgerDuplicates, custMap)}
      ` : ''}
    `;
    const confirmAction = m.saveKind === 'renew'
      ? 'submit-renew-confirmed'
      : (m.saveKind === 'loan' ? 'submit-loan-confirmed' : 'submit-customer-confirmed');
    footerHtml = `
      <button type="button" class="btn btn-outline" data-action="cancel-duplicate-confirm">${hasLedgerDup ? 'Cancel / Go Back' : 'Go Back &amp; Edit'}</button>
      <button type="button" class="btn btn-primary" data-action="${confirmAction}">${hasLedgerDup ? 'Proceed Anyway' : 'Continue &amp; Save'}</button>
    `;
  }

  // 16. EXTERNAL BANK INSPECTION FORM
  else if (m.type === 'externalInspectionForm') {
    const f = m.form;
    title = f.id ? 'Edit External Bank Inspection' : 'Add External Bank Inspection';
    sizeClass = 'modal-md';
    bodyHtml = `
      <div class="info-box">
        <strong>Operational Audit Record Only</strong> — This entry tracks external bank appraisers and packets without affecting appraiser income, settlements, or financial analytics.
      </div>
      <div class="form-grid-2 mt-12">
        <label class="field"><span>External Appraiser Name *</span><input type="text" value="${esc(f.appraiserName)}" data-ext-insp-input="appraiserName" /></label>
        <label class="field"><span>Bank / Branch Manager Name</span><input type="text" value="${esc(f.managerName)}" data-ext-insp-input="managerName" /></label>
        <label class="field"><span>Packets Appraised</span><input type="text" inputmode="numeric" value="${esc(f.packets)}" data-ext-insp-input="packets" /></label>
        <div class="field">
          <span>Add Inspection Date</span>
          <div class="inline-pair">
            <input type="date" value="${esc(f.dateDraft || todayIsoDate())}" data-ext-insp-input="dateDraft" />
            <button type="button" class="btn btn-outline btn-xs" data-action="ext-insp-add-date">＋ Add</button>
          </div>
        </div>
      </div>
      <div class="field mt-12">
        <span>Selected Inspection Dates (${(f.dates || []).length})</span>
        <div class="holiday-chips mt-8">
          ${(f.dates || []).length > 0
            ? (f.dates || []).map((dt) => `<span class="holiday-pill">${esc(formatDateDisplay(dt))} <button type="button" class="pill-x" data-action="ext-insp-remove-date" data-value="${esc(dt)}" title="Remove date">✕</button></span>`).join('')
            : `<span class="text-xs text-muted">No dates added yet. Click "+ Add" above to include inspection dates.</span>`}
        </div>
      </div>
      <label class="field mt-12"><span>Inspection Notes</span><textarea rows="2" data-ext-insp-input="notes">${esc(f.notes)}</textarea></label>
      ${m.error ? `<div class="alert-banner warn mt-8">${esc(m.error)}</div>` : ''}
    `;
    footerHtml = `
      <button type="button" class="btn btn-outline" data-action="close-modal">Cancel</button>
      <button type="button" class="btn btn-primary" data-action="submit-ext-insp">Save External Inspection</button>
    `;
  }

  // 17. DELETE EXTERNAL INSPECTION CONFIRM
  else if (m.type === 'externalInspectionDelete') {
    const ext = (store.externalInspections || []).find((x) => x.id === m.id);
    if (!ext) return '';
    title = `Delete External Inspection · ${ext.appraiserName}`;
    sizeClass = 'modal-sm';
    bodyHtml = `<p>Remove external inspection log by <strong>${esc(ext.appraiserName)}</strong> (${ext.packets || 0} packet(s))? This has zero impact on financial totals.</p>`;
    footerHtml = `
      <button type="button" class="btn btn-outline" data-action="close-modal">Cancel</button>
      <button type="button" class="btn btn-danger" data-action="confirm-delete-ext-insp" data-id="${esc(ext.id)}">Confirm Delete</button>
    `;
  }

  // 18. ANALYTICS PERIOD DRILL-DOWN MODAL
  else if (m.type === 'analyticsDrillDown' && m.option) {
    const drill = getAnalyticsPeriodDrillDown(
      m.category || 'overall',
      m.option,
      store.loans,
      store.inspections,
      store.payments,
      store.receivables,
      store.customers,
      s
    );
    const catLabels = {
      overall: 'Overall (Total Income)',
      appraiser1: `AP1 · ${s.appraiser1Name}`,
      appraiser2: `AP2 · ${s.appraiser2Name}`,
      helper: `H · ${s.helperName}`
    };
    title = `${m.option.label} · ${catLabels[m.category] || 'Overall'}`;
    sizeClass = 'modal-lg';
    bodyHtml = `
      <div class="text-xs text-muted">Date Window: <strong>${esc(formatDateDisplay(m.option.startDate))}</strong> to <strong>${esc(formatDateDisplay(m.option.endDate))}</strong></div>
      <div class="mini-stat-row mt-8">
        <div class="mini-stat"><span>Earned / Share</span><strong class="text-navy">${esc(formatInr(drill.earned))}</strong></div>
        <div class="mini-stat"><span>Settled / Received</span><strong class="text-emerald">${esc(formatInr(drill.settled))}</strong></div>
        <div class="mini-stat"><span>Pending</span><strong class="text-amber">${esc(formatInr(drill.pending))}</strong></div>
      </div>
      <div class="section-divider"></div>
      <div class="fw-bold text-navy fs-13">Underlying Records (${drill.items.length})</div>
      ${drill.items.length === 0 ? `
        <div class="empty-inline mt-8">No loans, inspections, adjustments, or settlements recorded in this period.</div>
      ` : `
        <div class="audit-list mt-8">
          ${drill.items.map((it) => `
            <div class="audit-row" style="flex-direction:row;justify-content:space-between;align-items:center">
              <div>
                <div class="fw-bold text-navy">${esc(it.title)}</div>
                <div class="text-xs text-muted">${esc(formatDateDisplay(it.date))} · ${esc(it.subtitle)}${it.secondaryLabel ? ` · ${esc(it.secondaryLabel)}` : ''}</div>
              </div>
              <div class="fw-bold ${it.amount < 0 ? 'text-rose' : 'text-emerald'}">${esc(formatInr(it.amount))}</div>
            </div>
          `).join('')}
        </div>
      `}
    `;
    footerHtml = `<button type="button" class="btn btn-primary" data-action="close-modal">Close</button>`;
  }

  return `
    <div class="modal-backdrop" data-backdrop="true">
      <div class="modal-dialog ${sizeClass}" role="dialog" aria-modal="true">
        <div class="modal-header">
          <h3 class="modal-title">${esc(title)}</h3>
          <button type="button" class="modal-close" data-action="close-modal" title="Close (Esc)">✕</button>
        </div>
        <div class="modal-body">${bodyHtml}</div>
        <div class="modal-footer">${footerHtml}</div>
      </div>
    </div>
  `;
}
