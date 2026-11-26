export const MIN_VALID_GOLD_RATE = 1000;
export const MAX_VALID_GOLD_RATE = 200000;
export const RATE_DEVIATION_THRESHOLD = 0.10;
export const MAX_MONETARY_AMOUNT = 100_000_000;

export const OFFICIAL_PNB_RATE_HOST = 'digigoldloan.pnb.bank.in';
export const ALLOWED_GOLD_RATE_HOSTS = new Set([OFFICIAL_PNB_RATE_HOST]);

export const LIVE_FIREBASE_PROJECT_ID = 'gen-lang-client-0831329296';
export const LIVE_FIREBASE_AUTH_HOST = 'gen-lang-client-0831329296.firebaseapp.com';
export const ALLOWED_AUTH_HOSTS = new Set([
  'accounts.google.com',
  'apis.google.com',
  'content.googleapis.com',
  LIVE_FIREBASE_AUTH_HOST
]);

export const ALLOWED_EXTERNAL_HOSTS = new Set([
  'wa.me',
  'api.whatsapp.com',
  'chat.whatsapp.com',
  'drive.google.com',
  'docs.google.com',
  OFFICIAL_PNB_RATE_HOST,
  'accounts.google.com'
]);

export const ALLOWED_WHATSAPP_HOSTS = new Set([
  'chat.whatsapp.com',
  'wa.me',
  'api.whatsapp.com'
]);

const CONTROL_CHARS_REGEX = /[\u0000-\u0008\u000B\u000C\u000E-\u001F\u007F]/g;
const MULTI_SPACE_REGEX = /[ \t]{2,}/g;

export function sanitizeText(input, maxLength = 200, { allowNewlines = false } = {}) {
  const raw = input === null || input === undefined ? '' : String(input);
  const noControl = raw.replace(CONTROL_CHARS_REGEX, '');
  const normalized = allowNewlines
    ? noControl.replace(/\r\n/g, '\n').replace(/\r/g, '\n')
    : noControl.replace(/[\r\n]+/g, ' ');
  const collapsed = normalized.replace(MULTI_SPACE_REGEX, ' ').trim();
  return collapsed.length > maxLength ? collapsed.slice(0, maxLength) : collapsed;
}

export function normalizeDigits(input) {
  return String(input ?? '').replace(/\D/g, '');
}

export function isValidMobile(mobile, required = false) {
  const trimmed = String(mobile ?? '').trim();
  if (!trimmed) return !required;
  let digits = normalizeDigits(trimmed);
  if (digits.length === 12 && digits.startsWith('91')) {
    digits = digits.slice(2);
  } else if (digits.length === 11 && digits.startsWith('0')) {
    digits = digits.slice(1);
  }
  return digits.length >= 10 && digits.length <= 13 && !/^0+$/.test(digits);
}

export function isValidOptionalAadhaar(aadhaar) {
  const trimmed = String(aadhaar ?? '').trim();
  if (!trimmed) return true;
  const digits = normalizeDigits(trimmed);
  return digits.length === 12 && !/^0+$/.test(digits);
}

export function isValidOptionalAge(age) {
  const trimmed = String(age ?? '').trim();
  if (!trimmed) return true;
  if (!/^\d+$/.test(trimmed)) return false;
  const parsed = Number.parseInt(trimmed, 10);
  return Number.isInteger(parsed) && parsed >= 1 && parsed <= 120;
}

export function isValidIsoDate(dateStr) {
  const trimmed = String(dateStr ?? '').trim();
  if (!trimmed) return false;
  const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(trimmed);
  if (!m) return false;
  const y = Number(m[1]);
  const mo = Number(m[2]);
  const d = Number(m[3]);
  const dt = new Date(y, mo - 1, d);
  return dt.getFullYear() === y && dt.getMonth() === mo - 1 && dt.getDate() === d;
}

export function validatePositiveAmount(value, maxAmount = MAX_MONETARY_AMOUNT) {
  const num = Number(value);
  return value !== '' && value !== null && value !== undefined && Number.isFinite(num) && num > 0 && num <= maxAmount;
}

export function validateNonNegativeAmount(value, maxAmount = MAX_MONETARY_AMOUNT) {
  const num = Number(value);
  return value !== '' && value !== null && value !== undefined && Number.isFinite(num) && num >= 0 && num <= maxAmount;
}

export function validateWeightText(weightText) {
  const trimmed = String(weightText ?? '').trim();
  if (!trimmed) return true;
  const m = /^([0-9]+(?:\.[0-9]{1,4})?)\s*(?:g|gm|gms|gram|grams)?$/i.exec(trimmed);
  if (!m) return false;
  const n = Number(m[1]);
  return Number.isFinite(n) && n > 0 && n <= 100_000;
}

export function validateOptionalPositiveInt(val, maxVal = 10000) {
  const trimmed = String(val ?? '').trim();
  if (!trimmed) return true;
  if (!/^\d+$/.test(trimmed)) return false;
  const n = Number.parseInt(trimmed, 10);
  return Number.isInteger(n) && n >= 1 && n <= maxVal;
}

export function validateGoldRate(rate) {
  const n = Number(rate);
  return rate !== '' && rate !== null && rate !== undefined && Number.isFinite(n) && n >= MIN_VALID_GOLD_RATE && n <= MAX_VALID_GOLD_RATE;
}

export function isRateDeviationAboveThreshold(fetchedRate, lastSavedRate, threshold = RATE_DEVIATION_THRESHOLD) {
  if (!validateGoldRate(fetchedRate) || !validateGoldRate(lastSavedRate)) return false;
  return Math.abs(Number(fetchedRate) - Number(lastSavedRate)) / Number(lastSavedRate) > threshold;
}

export function isAllowedGoldRateUrl(rawUrl) {
  const trimmed = String(rawUrl ?? '').trim();
  if (!trimmed || trimmed.length > 512) return false;
  try {
    const parsed = new URL(trimmed);
    if (parsed.protocol !== 'https:') return false;
    if (parsed.username || parsed.password) return false;
    if (parsed.port && parsed.port !== '443') return false;
    return ALLOWED_GOLD_RATE_HOSTS.has(parsed.hostname.toLowerCase());
  } catch (_) {
    return false;
  }
}

export function isAllowedExternalUrl(rawUrl) {
  const trimmed = String(rawUrl ?? '').trim();
  if (!trimmed || trimmed.length > 1024) return false;
  try {
    const parsed = new URL(trimmed);
    if (parsed.protocol !== 'https:') return false;
    if (parsed.username || parsed.password) return false;
    if (parsed.port && parsed.port !== '443') return false;
    return ALLOWED_EXTERNAL_HOSTS.has(parsed.hostname.toLowerCase());
  } catch (_) {
    return false;
  }
}

export function isWhatsAppGroupUrl(rawUrl) {
  const trimmed = String(rawUrl ?? '').trim();
  if (!trimmed || trimmed.length > 200) return false;
  try {
    const parsed = new URL(trimmed);
    if (parsed.protocol !== 'https:') return false;
    if (parsed.username || parsed.password) return false;
    if (parsed.port && parsed.port !== '443') return false;
    return parsed.hostname.toLowerCase() === 'chat.whatsapp.com' && parsed.pathname.length > 1;
  } catch (_) {
    return false;
  }
}

export function isAllowedWhatsAppUrl(rawUrl) {
  const trimmed = String(rawUrl ?? '').trim();
  if (!trimmed || trimmed.length > 200) return false;
  try {
    const parsed = new URL(trimmed);
    if (parsed.protocol !== 'https:') return false;
    if (parsed.username || parsed.password) return false;
    if (parsed.port && parsed.port !== '443') return false;
    const host = parsed.hostname.toLowerCase();
    if (!ALLOWED_WHATSAPP_HOSTS.has(host)) return false;
    if (host === 'chat.whatsapp.com') return parsed.pathname.length > 1;
    return true;
  } catch (_) {
    return false;
  }
}

export function isValidWhatsappTarget(input, required = false) {
  const trimmed = String(input ?? '').trim();
  if (!trimmed) return !required;
  const lower = trimmed.toLowerCase();
  if (lower.startsWith('http://') || lower.startsWith('https://')) {
    return trimmed.length <= 200 && isAllowedWhatsAppUrl(trimmed);
  }
  return isValidMobile(trimmed, true);
}

export function sanitizeErrorMessage(errOrRaw, fallback = 'Something went wrong. Please try again.') {
  const raw = typeof errOrRaw === 'string'
    ? errOrRaw
    : (errOrRaw && typeof errOrRaw.message === 'string' ? errOrRaw.message : '');
  if (!raw || !raw.trim()) return fallback;
  let cleaned = raw
    .replace(/https?:\/\/[^\s)]+/gi, '[endpoint]')
    .replace(/[A-Za-z]:\\[^\s)]+/g, '[path]')
    .replace(/\bat\s+[A-Za-z0-9_.$/<>]+\([^)]*\)/g, '')
    .replace(/[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}/g, '[account]')
    .replace(/\s+/g, ' ')
    .trim();
  if (!cleaned || /Error:|Exception|Stack|ENOENT|EACCES|ERR_/i.test(cleaned) || cleaned.length > 220) {
    return fallback;
  }
  return cleaned;
}

export function sanitizeFilename(rawName, fallback = 'GoldDesk_Export') {
  const base = pathSafeBase(String(rawName || '').trim());
  return base || fallback;
}

function pathSafeBase(name) {
  if (!name) return '';
  const justName = name.split(/[/\\]/).pop() || '';
  return justName
    .replace(/[^a-zA-Z0-9._-]/g, '_')
    .replace(/\.{2,}/g, '.')
    .replace(/^[._]+/, '')
    .slice(0, 120);
}
