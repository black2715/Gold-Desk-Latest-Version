import { formatDateDisplay, formatInrNumberOnly, roundByMode } from './businessLogic.js';
import { DEFAULT_REMINDER_NOTICE } from './models.js';

const RATE_POSTER_WIDTH = 1086;
const RATE_POSTER_HEIGHT = 1448;
const COLOR_MAROON_RATE = '#8B0118';
const COLOR_MAROON_REMINDER = '#800020';
const COLOR_NOTICE_BG = '#FDF8F8';

let fontsLoadedPromise = null;
const imageCache = new Map();

export async function ensurePosterFonts() {
  if (typeof document === 'undefined' || !document.fonts) return;
  if (!fontsLoadedPromise) {
    fontsLoadedPromise = (async () => {
      try {
        const playfair = new FontFace('GDPoster', "url('/fonts/PlayfairDisplay-Lining.ttf')");
        const tamil = new FontFace('GDRupee', "url('/fonts/NotoSansTamil.ttf')");
        await Promise.allSettled([playfair.load(), tamil.load()]);
        if (playfair.status === 'loaded') document.fonts.add(playfair);
        if (tamil.status === 'loaded') document.fonts.add(tamil);
        await document.fonts.ready;
      } catch (_) {
        // Fallback to system fonts if font files fail
      }
    })();
  }
  return fontsLoadedPromise;
}

function loadImage(src) {
  if (imageCache.has(src)) return imageCache.get(src);
  const p = new Promise((resolve, reject) => {
    const img = new Image();
    img.crossOrigin = 'anonymous';
    img.onload = () => resolve(img);
    img.onerror = (err) => reject(err);
    img.src = src;
  });
  imageCache.set(src, p);
  return p;
}

function formatPercentLabel(pct) {
  const rounded = Math.trunc(Number(pct || 0) * 100) / 100;
  return Number.isInteger(rounded) ? `${rounded}%` : `${rounded}%`;
}

function drawPosterText(ctx, text, field, align) {
  const hasRupee = text.startsWith('₹');
  const hasDash = text.endsWith('/-');
  let core = text;
  if (hasRupee) core = core.slice(1).trimStart();
  if (hasDash) core = core.slice(0, -1); // Keep '/' cleanly attached; draw '-' dash manually

  const s = field.size;
  const displayFont = `bold ${s}px "GDPoster", Georgia, serif`;
  const rupeeFont = `bold ${s * 0.96}px "GDRupee", "Noto Sans Tamil", sans-serif`;

  ctx.save();
  ctx.textBaseline = 'alphabetic';
  ctx.textAlign = 'left';

  ctx.font = displayFont;
  const coreWidth = ctx.measureText(core).width;
  let rupeeWidth = 0;
  if (hasRupee) {
    ctx.font = rupeeFont;
    rupeeWidth = ctx.measureText('₹').width;
  }

  const rupeeGap = hasRupee ? s * 0.22 : 0;
  const dashGap = hasDash ? s * 0.04 : 0;
  const dashBarWidth = hasDash ? s * 0.42 : 0;
  const totalWidth = Math.max(1, rupeeWidth + rupeeGap + coreWidth + dashGap + dashBarWidth);
  const scaleX = Math.min(1, field.maxWidth / totalWidth);

  const originX = align === 'center'
    ? field.cx - (totalWidth * scaleX) / 2
    : align === 'left'
      ? field.left
      : field.right - (totalWidth * scaleX);

  ctx.translate(originX, field.base);
  ctx.scale(scaleX, 1);

  let cursorX = 0;
  ctx.fillStyle = field.color;
  ctx.strokeStyle = field.color;

  if (hasRupee) {
    ctx.font = rupeeFont;
    ctx.fillText('₹', 0, 0);
    cursorX += rupeeWidth + rupeeGap;
  }

  ctx.font = displayFont;
  ctx.lineWidth = Math.max(1, s * 0.02);
  ctx.lineJoin = 'round';
  ctx.fillText(core, cursorX, 0);
  ctx.strokeText(core, cursorX, 0);
  cursorX += coreWidth + dashGap;

  if (hasDash) {
    ctx.fillRect(cursorX, -s * 0.40, dashBarWidth, s * 0.095);
  }

  ctx.restore();
}

export async function generateRatePosterDataUrl({
  date,
  rate22k,
  agriPct = 85,
  nonAgriPct = 68,
  nonAgriAbove5lPct = 65,
  agriVal = 0,
  nonAgriVal = 0,
  nonAgriAbove5lVal = 0,
  roundingMode = 'nearest'
}) {
  await ensurePosterFonts();
  const tpl = await loadImage('/assets/poster-template.jpg');

  const canvas = document.createElement('canvas');
  canvas.width = RATE_POSTER_WIDTH;
  canvas.height = RATE_POSTER_HEIGHT;
  const ctx = canvas.getContext('2d');
  ctx.drawImage(tpl, 0, 0, RATE_POSTER_WIDTH, RATE_POSTER_HEIGHT);

  const parts = String(date || '').split('-');
  const formattedDate = parts.length === 3 ? `${parts[2]}.${parts[1]}.${parts[0].slice(-2)}` : String(date || '');

  const roundedRate = roundByMode(rate22k, roundingMode);
  const computedAgri = agriVal > 0 ? agriVal : roundByMode((roundedRate * agriPct) / 100, roundingMode);
  const computedNonAgri = nonAgriVal > 0 ? nonAgriVal : roundByMode((roundedRate * nonAgriPct) / 100, roundingMode);
  const computedNonAgriAbove5l = nonAgriAbove5lVal > 0
    ? nonAgriAbove5lVal
    : roundByMode((roundedRate * nonAgriAbove5lPct) / 100, roundingMode);

  // Header date (white on maroon, left-aligned symmetrically 50px right of pipe x=412)
  drawPosterText(ctx, formattedDate, { left: 462, base: 618, size: 72, maxWidth: 540, color: '#FFFFFF' }, 'left');
  // Row 1: Market Rate (white inside maroon pill x=655..1035, y=656..759)
  drawPosterText(ctx, `₹ ${formatInrNumberOnly(roundedRate)}/-`, { cx: 845, base: 734, size: 74, maxWidth: 335, color: '#FFFFFF' }, 'center');
  // Row 2: Agri % (box x=475..626, y=772..914) and Rate (x=628..1047)
  drawPosterText(ctx, formatPercentLabel(agriPct), { cx: 551, base: 865, size: 62, maxWidth: 128, color: COLOR_MAROON_RATE }, 'center');
  drawPosterText(ctx, `₹ ${formatInrNumberOnly(computedAgri)}/-`, { right: 1020, base: 869, size: 74, maxWidth: 360, color: COLOR_MAROON_RATE }, 'right');
  // Row 3: Non Agri (<= 5 L) % (box x=475..626, y=916..1055) and Rate (x=628..1047)
  drawPosterText(ctx, formatPercentLabel(nonAgriPct), { cx: 551, base: 1008, size: 62, maxWidth: 128, color: COLOR_MAROON_RATE }, 'center');
  drawPosterText(ctx, `₹ ${formatInrNumberOnly(computedNonAgri)}/-`, { right: 1020, base: 1012, size: 74, maxWidth: 360, color: COLOR_MAROON_RATE }, 'right');
  // Row 4: Non Agri (> 5 L) % (box x=475..626, y=1057..1191) and Rate (x=628..1047)
  drawPosterText(ctx, formatPercentLabel(nonAgriAbove5lPct), { cx: 551, base: 1146, size: 62, maxWidth: 128, color: COLOR_MAROON_RATE }, 'center');
  drawPosterText(ctx, `₹ ${formatInrNumberOnly(computedNonAgriAbove5l)}/-`, { right: 1020, base: 1150, size: 74, maxWidth: 360, color: COLOR_MAROON_RATE }, 'right');

  return canvas.toDataURL('image/png');
}

export function buildReminderTableRows({
  loan,
  customer,
  showDue = true,
  showGross = false,
  showNett = false,
  showItems = false,
  grossWeight = '',
  nettWeight = '',
  itemCount = ''
}) {
  const rows = [
    ['Name of the Borrower', customer?.name || 'Borrower'],
    ['Loan A/c No.', String(loan?.loanAccountNumber || '').trim()],
    ['Loan Amount', formatInrNumberOnly(loan?.amount || 0)],
    ['Date of Loan', formatDateDisplay(loan?.date)]
  ];
  if (showDue) rows.push(['Due Date', formatDateDisplay(loan?.renewal)]);
  if (showGross && String(grossWeight).trim()) rows.push(['Gross Weight', String(grossWeight).trim()]);
  if (showNett && String(nettWeight).trim()) rows.push(['Nett Weight', String(nettWeight).trim()]);
  if (showItems && String(itemCount).trim()) rows.push(['No. of Items', String(itemCount).trim()]);
  return rows;
}

export function resolveReminderRefNo(loan, referenceNo) {
  const explicit = String(referenceNo || '').trim();
  return explicit || String(loan?.ledger || '').trim();
}

function wrapParagraphText(ctx, text, maxWidth) {
  const result = [];
  String(text || '').split('\n').forEach((paragraph) => {
    if (!paragraph.trim()) {
      result.push('');
      return;
    }
    let currentLine = '';
    paragraph.trim().split(/\s+/).forEach((word) => {
      const test = currentLine ? `${currentLine} ${word}` : word;
      if (ctx.measureText(test).width > maxWidth && currentLine) {
        result.push(currentLine);
        currentLine = word;
      } else {
        currentLine = test;
      }
    });
    if (currentLine) result.push(currentLine);
  });
  return result;
}

export async function generateReminderPosterDataUrl({
  loan,
  customer,
  settings,
  customNotice = null,
  showDue = true,
  showGross = false,
  showNett = false,
  showItems = false,
  grossWeight = '',
  nettWeight = '',
  itemCount = '',
  referenceNo = '',
  fontScale = 1
}) {
  await ensurePosterFonts();
  let logoImg = null;
  try {
    logoImg = await loadImage('/assets/pnb.png');
  } catch (_) {}

  const fs = Math.min(1.35, Math.max(0.75, Number(fontScale) || 1));
  const logicalW = 420;
  const scale = 3;
  const outerBorder = 3;
  const footerGap = 12;
  const contentW = 390;

  const rows = buildReminderTableRows({
    loan,
    customer,
    showDue,
    showGross,
    showNett,
    showItems,
    grossWeight,
    nettWeight,
    itemCount
  });

  const rowHeight = Math.max(38, Math.ceil(14 * fs * 1.2 + 12));
  const tableHeight = rows.length * rowHeight + 1.5;

  const measureCanvas = document.createElement('canvas');
  const mCtx = measureCanvas.getContext('2d');
  const noticeFont = `bold ${12 * fs}px "GDRupee", "Noto Sans Tamil", sans-serif`;
  mCtx.font = noticeFont;

  const noticeRaw = (customNotice !== null && customNotice !== undefined && String(customNotice).trim())
    ? String(customNotice)
    : ((settings?.reminder?.notice && settings.reminder.notice.trim()) ? settings.reminder.notice : DEFAULT_REMINDER_NOTICE);

  const noticeLines = wrapParagraphText(mCtx, noticeRaw, 372);
  const noticeLineHeight = 12 * fs * 1.62;
  const noticeBoxHeight = 18 + Math.max(1, noticeLines.length) * noticeLineHeight;

  const branchFontSize = 16 * fs;
  const branchBoxHeight = Math.ceil(branchFontSize * 1.15);
  const logoHeight = logoImg && logoImg.width > 0 ? (contentW * logoImg.height) / logoImg.width : 60;

  const refText = resolveReminderRefNo(loan, referenceNo);
  const refHeight = refText ? 19 : 0;
  const logicalH =
    15 +
    (refText ? refHeight + 6 : 0) +
    logoHeight +
    10 +
    branchBoxHeight +
    10 +
    tableHeight +
    15 +
    noticeBoxHeight +
    footerGap +
    outerBorder;

  const canvas = document.createElement('canvas');
  canvas.width = Math.round(logicalW * scale);
  canvas.height = Math.ceil(logicalH * scale);
  const ctx = canvas.getContext('2d');
  ctx.scale(scale, scale);

  ctx.fillStyle = '#FFFFFF';
  ctx.fillRect(0, 0, logicalW, logicalH + 1);

  ctx.strokeStyle = COLOR_MAROON_REMINDER;
  ctx.lineWidth = outerBorder;
  ctx.strokeRect(outerBorder / 2, outerBorder / 2, logicalW - outerBorder * 1.5, logicalH - outerBorder * 1.5);

  let y = 15;
  if (refText) {
    ctx.fillStyle = '#000000';
    ctx.font = `bold ${13 * fs}px "Segoe UI", Arial, sans-serif`;
    ctx.textAlign = 'right';
    ctx.textBaseline = 'middle';
    ctx.fillText(refText, 405, y + refHeight / 2);
    y += refHeight + 6;
  }

  if (logoImg) {
    ctx.drawImage(logoImg, 15, y, contentW, logoHeight);
  }
  y += logoHeight + 10;

  const bName = String(settings?.branchName || '').trim();
  const bCode = String(settings?.branchCode || '').trim();
  const branchDisplay = bCode ? `${bName} ( ${bCode} )` : bName;
  ctx.fillStyle = COLOR_MAROON_REMINDER;
  ctx.font = `bold ${branchFontSize}px "Segoe UI", Arial, sans-serif`;
  ctx.textAlign = 'center';
  ctx.textBaseline = 'middle';
  ctx.fillText(branchDisplay, logicalW / 2, y + branchBoxHeight / 2);
  y += branchBoxHeight + 10;

  const tableTop = y;
  ctx.textBaseline = 'middle';
  ctx.textAlign = 'left';

  rows.forEach((pair, idx) => {
    const rowTop = tableTop + idx * rowHeight + 0.75;
    const cy = rowTop + rowHeight / 2;
    ctx.fillStyle = '#000000';
    ctx.font = `bold ${14 * fs}px "Segoe UI", Arial, sans-serif`;
    ctx.fillText(pair[0], 21, cy);

    ctx.font = `normal ${14 * fs}px "GDRupee", "Noto Sans Tamil", "Segoe UI", sans-serif`;
    let valText = String(pair[1] || '');
    while (ctx.measureText(valText).width > 202.5 && valText.length > 1) {
      valText = valText.slice(0, -1);
    }
    ctx.fillText(valText, 196.5, cy);
  });

  ctx.strokeStyle = '#000000';
  ctx.lineWidth = 1.5;
  for (let i = 0; i <= rows.length; i++) {
    const ly = tableTop + i * rowHeight + 0.75;
    ctx.beginPath();
    ctx.moveTo(15, ly);
    ctx.lineTo(405, ly);
    ctx.stroke();
  }
  const gridBottom = tableTop + tableHeight - 0.75;
  [15.75, 190.5, 404.25].forEach((gx) => {
    ctx.beginPath();
    ctx.moveTo(gx, tableTop);
    ctx.lineTo(gx, gridBottom);
    ctx.stroke();
  });

  y = tableTop + tableHeight + 15;

  ctx.fillStyle = COLOR_NOTICE_BG;
  ctx.fillRect(15, y, contentW, noticeBoxHeight);

  ctx.save();
  ctx.strokeStyle = COLOR_MAROON_REMINDER;
  ctx.lineWidth = 1;
  ctx.setLineDash([4, 3]);
  ctx.strokeRect(15.5, y + 0.5, 389, noticeBoxHeight - 1);
  ctx.restore();

  ctx.fillStyle = COLOR_MAROON_REMINDER;
  ctx.font = noticeFont;
  ctx.textAlign = 'center';
  ctx.textBaseline = 'middle';
  noticeLines.forEach((line, idx) => {
    if (line) {
      const cy = y + 9 + (idx + 0.5) * noticeLineHeight;
      ctx.fillText(line, logicalW / 2, cy);
    }
  });

  return canvas.toDataURL('image/png');
}
