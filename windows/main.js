const {
  app,
  BrowserWindow,
  ipcMain,
  dialog,
  shell,
  Menu,
  clipboard,
  nativeImage,
  safeStorage,
  session
} = require('electron');
const crypto = require('crypto');
const path = require('path');
const fs = require('fs');
const os = require('os');
const https = require('https');
const http = require('http');
const {
  writeVaultSlot,
  readVaultSlot,
  deleteVaultSlot,
  clearVaultSlots,
  clearMemoryKeyCache
} = require('./vaultCrypto');
const {
  PROACTIVE_REFRESH_BUFFER_MS,
  generatePkcePair,
  generateOAuthState,
  isValidDesktopClientId,
  maskClientId,
  buildDesktopAuthUrl,
  exchangeAuthCodeForTokens,
  refreshAccessTokenWithRefreshToken,
  revokeGoogleToken,
  fetchDriveAccountProfile,
  isTokenExpiringSoon,
  computeSafeExpiresAt
} = require('./driveOAuth');

const APP_DIR = path.resolve(path.join(__dirname, 'app'));
const PREFERRED_PORT = 48721;
const OAUTH_CLIENT_ID = '387085422488-732o2cav3r6ka2j88mlhr4hlm5tvhgt4.apps.googleusercontent.com';
// Public Desktop OAuth client ID is safe to ship; the matching client secret is entered by the user and stored only in the encrypted local vault.
const DEFAULT_DESKTOP_OAUTH_CLIENT_ID = '387085422488-c782qvpjoovbfmc2q5gb5q04kgsdnaag.apps.googleusercontent.com';

const FIREBASE_WEB_CONFIG = {
  apiKey: 'AIzaSyD4E-_r5y3uZKh4i06a-KpNG2aOklkLNX4',
  authDomain: 'gen-lang-client-0831329296.firebaseapp.com',
  projectId: 'gen-lang-client-0831329296',
  storageBucket: 'gen-lang-client-0831329296.firebasestorage.app',
  messagingSenderId: '387085422488',
  appId: '1:387085422488:web:28d5e9651e2145741765ed'
};
const AUTH_HOST = 'gen-lang-client-0831329296.firebaseapp.com';
const AUTH_ORIGIN_URL = `https://${AUTH_HOST}/`;
const DRIVE_FILE_SCOPE = 'https://www.googleapis.com/auth/drive.file';

const OFFICIAL_PNB_RATE_HOST = 'digigoldloan.pnb.bank.in';
const ALLOWED_GOLD_RATE_HOSTS = new Set([OFFICIAL_PNB_RATE_HOST]);
const ALLOWED_GOLD_RATE_SOURCES = [
  'https://digigoldloan.pnb.bank.in/',
  'https://digigoldloan.pnb.bank.in/GoldLoan/Processor/CustomerLogin'
];

const ALLOWED_AUTH_POPUP_HOSTS = new Set([
  'accounts.google.com',
  'apis.google.com',
  'content.googleapis.com',
  AUTH_HOST
]);

const ALLOWED_AUTH_FLOW_HOSTS = new Set([
  'accounts.google.com',
  'accounts.youtube.com',
  'apis.google.com',
  'content.googleapis.com',
  'ssl.gstatic.com',
  'www.gstatic.com',
  'myaccount.google.com',
  AUTH_HOST
]);

const ALLOWED_EXTERNAL_HOSTS = new Set([
  'wa.me',
  'api.whatsapp.com',
  'chat.whatsapp.com',
  'drive.google.com',
  'docs.google.com',
  OFFICIAL_PNB_RATE_HOST,
  'accounts.google.com',
  'support.google.com',
  'policies.google.com'
]);

const MAX_REMOTE_RATE_BODY_BYTES = 2 * 1024 * 1024;
const MAX_PDF_BYTES = 5 * 1024 * 1024;
const MAX_SAVE_FILE_BYTES = 25 * 1024 * 1024;
const MAX_IMAGE_DATA_URL_CHARS = 15 * 1024 * 1024;
const MAX_CLIPBOARD_TEXT_CHARS = 200 * 1024;
const MAX_VAULT_STATE_CHARS = 20 * 1024 * 1024;
const MAX_VAULT_PHOTOS_CHARS = 80 * 1024 * 1024;
const MAX_VAULT_SESSION_CHARS = 64 * 1024;

const MIME_TYPES = {
  '.html': 'text/html; charset=utf-8',
  '.js': 'application/javascript; charset=utf-8',
  '.mjs': 'application/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.png': 'image/png',
  '.jpg': 'image/jpeg',
  '.jpeg': 'image/jpeg',
  '.svg': 'image/svg+xml',
  '.ttf': 'font/ttf',
  '.woff': 'font/woff',
  '.woff2': 'font/woff2',
  '.ico': 'image/x-icon'
};

let mainWindow = null;
let activeAuthWindow = null;
let activeAuthPromise = null;
let activeAuthKey = '';
let pendingBrowserAuth = null;
let staticServer = null;
let serverOrigin = '';
const SILENT_DRIVE_RETRY_COOLDOWN_MS = 5 * 60 * 1000;
const failedSilentDriveHints = new Map();
const createdTempPdfPaths = new Set();
let pendingOfflineCodeAuth = null;
let inFlightOfflineRefresh = null;

function getVaultDir() {
  return path.join(app.getPath('userData'), 'vault');
}

function escapeHtmlText(str) {
  return String(str ?? '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');
}

function readLocalDotEnvFallbacks() {
  const out = {};
  const candidates = [
    path.join(__dirname, '.env'),
    path.join(path.dirname(process.execPath || ''), '.env')
  ];
  for (const filePath of candidates) {
    try {
      if (!fs.existsSync(filePath)) continue;
      const lines = fs.readFileSync(filePath, 'utf8').split(/\r?\n/);
      for (const rawLine of lines) {
        const line = rawLine.trim();
        if (!line || line.startsWith('#')) continue;
        const eqIdx = line.indexOf('=');
        if (eqIdx <= 0) continue;
        const key = line.slice(0, eqIdx).trim();
        let val = line.slice(eqIdx + 1).trim();
        if ((val.startsWith('"') && val.endsWith('"')) || (val.startsWith("'") && val.endsWith("'"))) {
          val = val.slice(1, -1);
        }
        if ((key === 'GOLDDESK_GOOGLE_DESKTOP_CLIENT_ID' || key === 'GOLDDESK_GOOGLE_DESKTOP_CLIENT_SECRET') && val && !out[key]) {
          out[key] = val;
        }
      }
    } catch (_) {}
  }
  return out;
}

function getDesktopOAuthCredentials() {
  try {
    const raw = readVaultSlot(getVaultDir(), 'oauth', safeStorage);
    if (raw) {
      const parsed = JSON.parse(raw);
      const clientId = String(parsed?.clientId || '').trim();
      const clientSecret = String(parsed?.clientSecret || '').trim();
      if (isValidDesktopClientId(clientId) && clientSecret) {
        return { configured: true, source: 'vault', clientId, clientSecret };
      }
    }
  } catch (_) {}

  const dotEnv = readLocalDotEnvFallbacks();
  const envId = String(process.env.GOLDDESK_GOOGLE_DESKTOP_CLIENT_ID || dotEnv.GOLDDESK_GOOGLE_DESKTOP_CLIENT_ID || '').trim();
  const envSecret = String(process.env.GOLDDESK_GOOGLE_DESKTOP_CLIENT_SECRET || dotEnv.GOLDDESK_GOOGLE_DESKTOP_CLIENT_SECRET || '').trim();
  if (isValidDesktopClientId(envId) && envSecret) {
    return { configured: true, source: 'env', clientId: envId, clientSecret: envSecret };
  }
  return { configured: false, source: 'none', clientId: '', clientSecret: '' };
}

function saveDesktopOAuthCredentials(clientId, clientSecret) {
  const cleanId = String(clientId || '').trim();
  const cleanSecret = String(clientSecret || '').trim();
  if (!isValidDesktopClientId(cleanId)) {
    throw new Error('Enter a valid Google Desktop OAuth Client ID ending in .apps.googleusercontent.com.');
  }
  if (!cleanSecret || cleanSecret.length < 10) {
    throw new Error('Enter the Google Desktop OAuth Client Secret from Google Cloud Console.');
  }
  writeVaultSlot(
    getVaultDir(),
    'oauth',
    JSON.stringify({
      clientId: cleanId,
      clientSecret: cleanSecret,
      updatedAt: new Date().toISOString()
    }),
    safeStorage
  );
  return getDesktopOAuthPublicStatus('');
}

function clearDesktopOAuthCredentials() {
  deleteVaultSlot(getVaultDir(), 'oauth');
  return getDesktopOAuthPublicStatus('');
}

function readDriveTokenRecord() {
  try {
    const raw = readVaultSlot(getVaultDir(), 'drive_tokens', safeStorage);
    if (!raw) return null;
    const parsed = JSON.parse(raw);
    return parsed && typeof parsed === 'object' ? parsed : null;
  } catch (_) {
    return null;
  }
}

function writeDriveTokenRecord(record) {
  writeVaultSlot(getVaultDir(), 'drive_tokens', JSON.stringify(record || {}), safeStorage);
}

function clearDriveTokenRecord() {
  deleteVaultSlot(getVaultDir(), 'drive_tokens');
}

function getDesktopOAuthPublicStatus(expectedUid = '') {
  const creds = getDesktopOAuthCredentials();
  const record = readDriveTokenRecord();
  const cleanUid = String(expectedUid || '').trim();
  const matchesUid = Boolean(record && (!cleanUid || !record.uid || record.uid === cleanUid));
  const hasRefreshToken = Boolean(matchesUid && record?.refreshToken);
  const hasValidAccessToken = Boolean(
    matchesUid &&
    record?.accessToken &&
    !isTokenExpiringSoon(record.expiresAt, 30 * 1000)
  );
  return {
    supported: true,
    configured: creds.configured,
    source: creds.source,
    // Keep the Desktop Client ID prefilled even before the user saves the secret.
    clientId: creds.clientId || DEFAULT_DESKTOP_OAUTH_CLIENT_ID,
    clientIdMasked: maskClientId(creds.clientId || DEFAULT_DESKTOP_OAUTH_CLIENT_ID),
    hasSecret: Boolean(creds.clientSecret),
    hasRefreshToken,
    hasValidAccessToken,
    accountEmail: matchesUid ? String(record?.accountEmail || '') : '',
    accountName: matchesUid ? String(record?.accountName || '') : '',
    revoked: Boolean(matchesUid && record?.revoked),
    lastRefreshAt: matchesUid ? String(record?.lastRefreshAt || '') : '',
    lastRefreshError: matchesUid ? String(record?.lastRefreshError || '') : ''
  };
}

function renderOAuthCodeResultPage({ ok = false, title = '', message = '' } = {}) {
  const safeTitle = escapeHtmlText(title || (ok ? 'Google Drive Connected Permanently' : 'Google Drive Authorization Incomplete'));
  const safeMsg = escapeHtmlText(message || (ok ? 'Offline access is saved securely on this PC. You can close this browser tab and return to GoldDesk.' : 'Return to GoldDesk Desktop for details.'));
  const badgeColor = ok ? '#34d399' : '#fda4af';
  return `<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="utf-8" />
  <title>GoldDesk Google Drive Authorization</title>
  <style>
    body {
      margin: 0;
      min-height: 100vh;
      display: flex;
      align-items: center;
      justify-content: center;
      background: #0e1628;
      color: #ffffff;
      font-family: 'Segoe UI', system-ui, -apple-system, sans-serif;
      padding: 24px;
    }
    .card {
      width: 100%;
      max-width: 440px;
      background: #19243a;
      border: 1px solid #2b3d63;
      border-radius: 16px;
      padding: 32px 28px;
      text-align: center;
      box-shadow: 0 24px 60px rgba(0, 0, 0, 0.45);
    }
    .logo {
      width: 52px;
      height: 52px;
      border-radius: 14px;
      background: linear-gradient(135deg, #fbbf24, #d97706);
      color: #0e1628;
      font-weight: 900;
      font-size: 18px;
      display: inline-flex;
      align-items: center;
      justify-content: center;
      margin-bottom: 16px;
    }
    h1 { margin: 0 0 10px; font-size: 20px; font-weight: 800; color: ${badgeColor}; }
    p { margin: 0; color: #cbd5e1; font-size: 14px; line-height: 1.55; }
  </style>
</head>
<body>
  <div class="card">
    <div class="logo">GD</div>
    <h1>${safeTitle}</h1>
    <p>${safeMsg}</p>
  </div>
</body>
</html>`;
}

function buildAppCspHeader() {
  return [
    "default-src 'self'",
    "script-src 'self' https://www.gstatic.com https://apis.google.com",
    "style-src 'self' 'unsafe-inline'",
    "img-src 'self' data: blob:",
    "font-src 'self' data:",
    "connect-src 'self' https://*.googleapis.com https://apis.google.com https://firestore.googleapis.com https://identitytoolkit.googleapis.com https://securetoken.googleapis.com https://oauth2.googleapis.com https://accounts.google.com https://www.gstatic.com https://graph.microsoft.com https://api.dropboxapi.com https://content.dropboxapi.com wss://*.firebaseio.com https://gen-lang-client-0831329296.firebaseapp.com",
    "frame-src https://gen-lang-client-0831329296.firebaseapp.com https://accounts.google.com",
    "object-src 'none'",
    "base-uri 'self'",
    "form-action 'self'",
    "frame-ancestors 'none'"
  ].join('; ');
}

function isAllowedGoldRateUrl(rawUrl) {
  const trimmed = String(rawUrl || '').trim();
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

function isAllowedExternalUrl(rawUrl) {
  const trimmed = String(rawUrl || '').trim();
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

function isAllowedMainNavigationUrl(rawUrl) {
  const trimmed = String(rawUrl || '').trim();
  if (!trimmed) return false;
  try {
    const parsed = new URL(trimmed);
    if (serverOrigin && parsed.origin === serverOrigin) return true;
    return (
      parsed.protocol === 'https:' &&
      !parsed.username &&
      !parsed.password &&
      ALLOWED_AUTH_POPUP_HOSTS.has(parsed.hostname.toLowerCase())
    );
  } catch (_) {
    return false;
  }
}

function isAllowedAuthFlowUrl(rawUrl) {
  const trimmed = String(rawUrl || '').trim();
  if (!trimmed) return false;
  try {
    const parsed = new URL(trimmed);
    if (serverOrigin && parsed.origin === serverOrigin) return true;
    return (
      parsed.protocol === 'https:' &&
      !parsed.username &&
      !parsed.password &&
      ALLOWED_AUTH_FLOW_HOSTS.has(parsed.hostname.toLowerCase())
    );
  } catch (_) {
    return false;
  }
}

function sanitizeFilename(rawName, fallback = 'GoldDesk_Export') {
  const justName = String(rawName || '').trim().split(/[/\\]/).pop() || '';
  const cleaned = justName
    .replace(/[^a-zA-Z0-9._-]/g, '_')
    .replace(/\.{2,}/g, '.')
    .replace(/^[._]+/, '')
    .slice(0, 120);
  return cleaned || fallback;
}

function scrubErrorText(err, fallback = 'Operation failed.') {
  const raw = typeof err === 'string' ? err : (err?.message || '');
  if (!raw) return fallback;
  const cleaned = String(raw)
    .replace(/https?:\/\/[^\s)]+/gi, '[endpoint]')
    .replace(/[A-Za-z]:\\[^\s)]+/g, '[path]')
    .replace(/\bat\s+[A-Za-z0-9_.$/<>]+\([^)]*\)/g, '')
    .replace(/[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}/g, '[account]')
    .replace(/\s+/g, ' ')
    .trim();
  if (!cleaned || cleaned.length > 200 || /ENOENT|EACCES|ERR_/i.test(cleaned)) {
    return fallback;
  }
  return cleaned;
}

function getAppIcon() {
  const candidates = [
    path.join(APP_DIR, 'assets', 'icon.ico'),
    path.join(APP_DIR, 'assets', 'icon.png'),
    path.join(__dirname, 'build', 'icon.ico'),
    path.join(__dirname, 'build', 'icon.png')
  ];
  for (const p of candidates) {
    if (fs.existsSync(p)) {
      const img = nativeImage.createFromPath(p);
      if (!img.isEmpty()) return img;
    }
  }
  return null;
}

function parseHtmlGoldRate(html, sourceUrl) {
  if (!html || !html.trim()) return null;
  let rate22 = 0;
  let rate24 = 0;

  const r22_1 = /22\s*K\s*:\s*(?:&#8377;|&#x20B9;|&rupee;|₹|Rs\.?)?\s*([\d,]+(?:\.\d+)?)\s*\/\s*(?:gm|g|gram)/i;
  const r24_1 = /24\s*K\s*:\s*(?:&#8377;|&#x20B9;|&rupee;|₹|Rs\.?)?\s*([\d,]+(?:\.\d+)?)\s*\/\s*(?:gm|g|gram)/i;
  const r22_2 = /22\s*(?:carat|karat|ct|k)\s*[=:\-–]?\s*(?:&#8377;|&#x20B9;|&rupee;|₹|Rs\.?|INR)?\s*([\d,]+(?:\.\d{1,2})?)/i;
  const r916 = /Gold\s*916[^>]*>[\s\r\n]*([\d,]+)/i;
  const r916Tbl = /Gold\s*916[\s\S]{0,60}?<t[dh][^>]*>[\s\r\n]*(?:&#8377;|₹|Rs\.?)?\s*([\d,]+)/i;
  const r999 = /Gold\s*999[^>]*>[\s\r\n]*([\d,]+)/i;
  const r999Tbl = /Gold\s*999[\s\S]{0,60}?<t[dh][^>]*>[\s\r\n]*(?:&#8377;|₹|Rs\.?)?\s*([\d,]+)/i;

  const m22_1 = html.match(r22_1);
  if (m22_1) {
    rate22 = parseFloat(m22_1[1].replace(/,/g, '')) || 0;
  } else {
    const m22_2 = html.match(r22_2);
    if (m22_2) {
      rate22 = parseFloat(m22_2[1].replace(/,/g, '')) || 0;
    } else {
      const m916 = html.match(r916) || html.match(r916Tbl);
      if (m916) {
        let parsed = parseFloat(m916[1].replace(/,/g, '')) || 0;
        if (parsed > 20000) parsed /= 10;
        rate22 = parsed;
      }
    }
  }

  const m24_1 = html.match(r24_1);
  if (m24_1) {
    rate24 = parseFloat(m24_1[1].replace(/,/g, '')) || 0;
  } else {
    const m999 = html.match(r999) || html.match(r999Tbl);
    if (m999) {
      let parsed = parseFloat(m999[1].replace(/,/g, '')) || 0;
      if (parsed > 20000) parsed /= 10;
      rate24 = parsed;
    }
  }

  if (Number.isFinite(rate22) && rate22 >= 1000 && rate22 <= 200000) {
    const final22 = Math.round(rate22);
    const final24 = (Number.isFinite(rate24) && rate24 >= 1000 && rate24 <= 200000)
      ? Math.round(rate24)
      : Math.round((final22 * 24) / 22);
    return {
      ok: true,
      rate: final22,
      rate24: final24,
      agriPercent: 85,
      nonAgriPercent: 68,
      nonAgriAbove5lPercent: 65,
      sourceUrl,
      fetchedAt: new Date().toISOString()
    };
  }
  return null;
}

function parseJsonGoldRate(jsonBody, defaultSource) {
  if (!jsonBody || !jsonBody.trimStart().startsWith('{')) return null;
  try {
    const obj = JSON.parse(jsonBody);
    const ok = obj.ok !== undefined ? Boolean(obj.ok) : true;
    const rate = Number(obj.rate || 0);
    if (ok && Number.isFinite(rate) && rate >= 1000 && rate <= 200000) {
      const r24 = Number(obj.rate24 || Math.round((rate * 24) / 22));
      const candidateSource = (typeof obj.sourceUrl === 'string' && isAllowedGoldRateUrl(obj.sourceUrl))
        ? obj.sourceUrl.trim()
        : defaultSource;
      return {
        ok: true,
        rate: Math.round(rate),
        rate24: (Number.isFinite(r24) && r24 >= 1000 && r24 <= 200000) ? Math.round(r24) : Math.round((rate * 24) / 22),
        agriPercent: Number.isFinite(Number(obj.agriPercent)) ? Number(obj.agriPercent) : 85,
        nonAgriPercent: Number.isFinite(Number(obj.nonAgriPercent)) ? Number(obj.nonAgriPercent) : 68,
        nonAgriAbove5lPercent: Number.isFinite(Number(obj.nonAgriAbove5lPercent)) ? Number(obj.nonAgriAbove5lPercent) : 65,
        sourceUrl: candidateSource,
        fetchedAt: (typeof obj.fetchedAt === 'string' && obj.fetchedAt.trim()) ? obj.fetchedAt.trim() : new Date().toISOString()
      };
    }
  } catch (_) {
    // Ignore parse failure
  }
  return null;
}

function fetchUrlText(targetUrl, acceptHeader, redirectsLeft = 4) {
  return new Promise((resolve, reject) => {
    if (!isAllowedGoldRateUrl(targetUrl)) {
      reject(new Error('Untrusted gold rate URL'));
      return;
    }
    const req = https.get(
      targetUrl,
      {
        headers: {
          'User-Agent': 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36',
          'Accept': acceptHeader || 'text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8',
          'Accept-Language': 'en-US,en;q=0.9'
        },
        timeout: 9000,
        rejectUnauthorized: true
      },
      (res) => {
        if (res.statusCode >= 300 && res.statusCode < 400 && res.headers.location && redirectsLeft > 0) {
          res.resume();
          let nextUrl = '';
          try {
            nextUrl = new URL(res.headers.location, targetUrl).toString();
          } catch (_) {
            reject(new Error('Invalid redirect'));
            return;
          }
          if (!isAllowedGoldRateUrl(nextUrl)) {
            reject(new Error('Redirect target not allowlisted'));
            return;
          }
          fetchUrlText(nextUrl, acceptHeader, redirectsLeft - 1).then(resolve, reject);
          return;
        }
        if (res.statusCode < 200 || res.statusCode >= 300) {
          res.resume();
          reject(new Error(`HTTP ${res.statusCode}`));
          return;
        }
        const chunks = [];
        let totalBytes = 0;
        let aborted = false;
        res.on('data', (c) => {
          if (aborted) return;
          totalBytes += c.length;
          if (totalBytes > MAX_REMOTE_RATE_BODY_BYTES) {
            aborted = true;
            req.destroy();
            reject(new Error('Response too large'));
            return;
          }
          chunks.push(c);
        });
        res.on('end', () => {
          if (!aborted) resolve(Buffer.concat(chunks).toString('utf8'));
        });
      }
    );
    req.on('timeout', () => {
      req.destroy(new Error('Request timed out'));
    });
    req.on('error', reject);
  });
}

async function fetchLiveGoldRate(customUrl = '') {
  const custom = String(customUrl || '').trim();
  if (custom) {
    if (!isAllowedGoldRateUrl(custom)) {
      return {
        ok: false,
        rate: 0,
        rate24: 0,
        agriPercent: 85,
        nonAgriPercent: 68,
        nonAgriAbove5lPercent: 65,
        sourceUrl: '',
        fetchedAt: '',
        error: 'Blocked URL: only official https://digigoldloan.pnb.bank.in/ endpoints are permitted.'
      };
    }
  }

  const candidateUrls = custom
    ? [custom, ...ALLOWED_GOLD_RATE_SOURCES.filter((u) => u !== custom)]
    : [...ALLOWED_GOLD_RATE_SOURCES];

  for (const url of candidateUrls) {
    for (let attempt = 0; attempt < 2; attempt++) {
      try {
        const body = await fetchUrlText(url, 'application/json,text/html,*/*');
        const jsonHit = parseJsonGoldRate(body, url);
        if (jsonHit) return jsonHit;
        const htmlHit = parseHtmlGoldRate(body, url);
        if (htmlHit) return htmlHit;
      } catch (_) {
        if (attempt === 0) {
          await new Promise((r) => setTimeout(r, 350));
        }
      }
    }
  }

  return {
    ok: false,
    rate: 0,
    rate24: 0,
    agriPercent: 85,
    nonAgriPercent: 68,
    nonAgriAbove5lPercent: 65,
    sourceUrl: '',
    fetchedAt: '',
    error: 'Official PNB gold rate service could not be reached. Using saved fallback or enter today’s 22K rate manually.'
  };
}

function getOAuthCallbackScript() {
  return `(async () => {
      const hashParams = new URLSearchParams(window.location.hash.replace(/^#/, ''));
      const queryParams = new URLSearchParams(window.location.search);
      const getParam = (k) => hashParams.get(k) || queryParams.get(k) || '';
      const payload = {
        state: getParam('state'),
        id_token: getParam('id_token'),
        access_token: getParam('access_token'),
        expires_in: getParam('expires_in'),
        error: getParam('error'),
        error_description: getParam('error_description')
      };
      try {
        window.history.replaceState({}, document.title, '/oauth/callback');
      } catch (_) {}

      const titleEl = document.getElementById('title');
      const msgEl = document.getElementById('msg');
      const closeBtn = document.getElementById('closeBtn');
      if (closeBtn) {
        closeBtn.addEventListener('click', () => { try { window.close(); } catch (_) {} });
      }

      try {
        const resp = await fetch('/oauth/complete', {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify(payload)
        });
        const data = await resp.json().catch(() => ({}));
        if (resp.ok && data.ok && !payload.error && (payload.id_token || payload.access_token)) {
          titleEl.textContent = 'Google Account Connected to GoldDesk!';
          titleEl.className = 'ok';
          msgEl.textContent = data.autoClose
            ? 'Session refreshed — returning to GoldDesk automatically.'
            : 'You can close this browser tab and return to the GoldDesk desktop app.';
          closeBtn.style.display = 'inline-block';
          setTimeout(() => { try { window.close(); } catch (_) {} }, data.autoClose ? 80 : 900);
        } else {
          titleEl.textContent = 'Google Sign-In Cancelled';
          titleEl.className = 'err';
          msgEl.textContent = data.error || payload.error_description || payload.error || 'No session was returned. Please try again in GoldDesk.';
          closeBtn.style.display = 'inline-block';
          if (data.autoClose) {
            setTimeout(() => { try { window.close(); } catch (_) {} }, 120);
          }
        }
      } catch (_) {
        titleEl.textContent = 'Could Not Reach GoldDesk';
        titleEl.className = 'err';
        msgEl.textContent = 'Please make sure the GoldDesk desktop app is open and try again.';
        closeBtn.style.display = 'inline-block';
      }
    })();`;
}

function renderOAuthCallbackPage() {
  const inlineScript = getOAuthCallbackScript();
  const scriptHash = crypto.createHash('sha256').update(inlineScript, 'utf8').digest('base64');
  const html = `<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="UTF-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
  <title>GoldDesk Sign-In</title>
  <style>
    * { box-sizing: border-box; }
    body {
      margin: 0;
      min-height: 100vh;
      display: flex;
      align-items: center;
      justify-content: center;
      background: #0e1628;
      color: #ffffff;
      font-family: 'Segoe UI', system-ui, -apple-system, sans-serif;
      padding: 24px;
    }
    .card {
      width: 100%;
      max-width: 420px;
      background: #19243a;
      border: 1px solid #2b3d63;
      border-radius: 16px;
      padding: 32px 28px;
      text-align: center;
      box-shadow: 0 24px 60px rgba(0, 0, 0, 0.45);
    }
    .logo {
      width: 52px;
      height: 52px;
      border-radius: 14px;
      background: linear-gradient(135deg, #fbbf24, #d97706);
      color: #0e1628;
      font-weight: 900;
      font-size: 18px;
      display: inline-flex;
      align-items: center;
      justify-content: center;
      margin-bottom: 16px;
    }
    h1 { margin: 0 0 8px; font-size: 20px; font-weight: 800; }
    p { margin: 0; color: #94a3b8; font-size: 14px; line-height: 1.5; }
    .ok { color: #34d399; }
    .err { color: #fda4af; }
    .btn {
      margin-top: 20px;
      padding: 10px 18px;
      border-radius: 10px;
      border: 1px solid #2b3d63;
      background: #111b30;
      color: #e2e8f0;
      font-weight: 600;
      cursor: pointer;
    }
  </style>
</head>
<body>
  <div class="card">
    <div class="logo">GD</div>
    <h1 id="title">Completing Google Authorization…</h1>
    <p id="msg">Sending your Google session securely to GoldDesk Desktop.</p>
    <button id="closeBtn" class="btn" style="display:none;">Close This Tab</button>
  </div>
  <script>${inlineScript}</script>
</body>
</html>`;
  return { html, scriptHash };
}

function focusMainWindow() {
  if (!mainWindow || mainWindow.isDestroyed()) return;
  if (mainWindow.isMinimized()) mainWindow.restore();
  mainWindow.show();
  mainWindow.focus();
}

function startStaticServer() {
  return new Promise((resolve, reject) => {
    const server = http.createServer((req, res) => {
      try {
        const urlPath = (req.url || '/').split('?')[0];

        if (req.method === 'GET' && urlPath === '/oauth/callback') {
          const parsedCallbackUrl = new URL(req.url || '/oauth/callback', serverOrigin || 'http://127.0.0.1');
          const queryCode = parsedCallbackUrl.searchParams.get('code') || '';
          const queryError = parsedCallbackUrl.searchParams.get('error') || '';
          const queryState = parsedCallbackUrl.searchParams.get('state') || '';

          if (pendingOfflineCodeAuth && (queryCode || queryError || queryState)) {
            const pending = pendingOfflineCodeAuth;
            const stateBufA = Buffer.from(String(queryState || ''), 'utf8');
            const stateBufB = Buffer.from(String(pending.state || ''), 'utf8');
            const stateMatches =
              stateBufA.length > 0 &&
              stateBufA.length === stateBufB.length &&
              crypto.timingSafeEqual(stateBufA, stateBufB);

            if (!stateMatches) {
              const html = renderOAuthCodeResultPage({
                ok: false,
                title: 'Authorization Verification Failed',
                message: 'Invalid security state on Google callback. Return to GoldDesk and try connecting again.'
              });
              res.writeHead(400, {
                'Content-Type': 'text/html; charset=utf-8',
                'Cache-Control': 'no-store',
                'X-Content-Type-Options': 'nosniff',
                'X-Frame-Options': 'DENY',
                'Referrer-Policy': 'no-referrer',
                'Content-Security-Policy': "default-src 'none'; style-src 'unsafe-inline'; object-src 'none'; base-uri 'self'; form-action 'none'; frame-ancestors 'none'"
              });
              res.end(html);
              return;
            }

            pendingOfflineCodeAuth = null;
            clearTimeout(pending.timer);

            const sendResultHtml = (statusCode, opts) => {
              res.writeHead(statusCode, {
                'Content-Type': 'text/html; charset=utf-8',
                'Cache-Control': 'no-store',
                'X-Content-Type-Options': 'nosniff',
                'X-Frame-Options': 'DENY',
                'Referrer-Policy': 'no-referrer',
                'Content-Security-Policy': "default-src 'none'; style-src 'unsafe-inline'; object-src 'none'; base-uri 'self'; form-action 'none'; frame-ancestors 'none'"
              });
              res.end(renderOAuthCodeResultPage(opts));
              focusMainWindow();
            };

            if (queryError) {
              const errCode = String(queryError).toLowerCase();
              const isCancelled = errCode === 'access_denied';
              const errText = isCancelled
                ? 'Google Drive authorization was cancelled.'
                : 'Google Drive authorization was not completed.';
              pending.resolve({ ok: false, cancelled: isCancelled, error: errText });
              sendResultHtml(200, { ok: false, title: 'Google Drive Not Connected', message: errText });
              return;
            }

            void (async () => {
              const tokenRes = await exchangeAuthCodeForTokens({
                clientId: pending.clientId,
                clientSecret: pending.clientSecret,
                code: queryCode,
                codeVerifier: pending.codeVerifier,
                redirectUri: pending.redirectUri
              });
              if (!tokenRes.ok || !tokenRes.accessToken) {
                pending.resolve({
                  ok: false,
                  invalidClient: Boolean(tokenRes.invalidClient),
                  error: tokenRes.error || 'Could not complete Google Drive token exchange.'
                });
                sendResultHtml(200, {
                  ok: false,
                  title: 'Google Drive Exchange Failed',
                  message: tokenRes.error || 'Could not exchange Google authorization code.'
                });
                return;
              }

              const existing = readDriveTokenRecord();
              const profile = await fetchDriveAccountProfile(tokenRes.accessToken);
              const accountEmail = profile.email || pending.loginHint || (existing?.uid === pending.uid ? existing?.accountEmail : '') || '';
              const accountName = profile.name || (existing?.uid === pending.uid ? existing?.accountName : '') || '';
              const refreshToken =
                tokenRes.refreshToken ||
                (existing && (!pending.uid || !existing.uid || existing.uid === pending.uid) &&
                (!accountEmail || !existing.accountEmail || existing.accountEmail.toLowerCase() === accountEmail.toLowerCase())
                  ? String(existing.refreshToken || '')
                  : '');

              if (!refreshToken) {
                pending.resolve({
                  ok: false,
                  interactionRequired: true,
                  error: 'Google did not issue an offline refresh token. Remove GoldDesk access in myaccount.google.com/permissions or click Reconnect Google Drive and approve offline access.'
                });
                sendResultHtml(200, {
                  ok: false,
                  title: 'Offline Permission Missing',
                  message: 'Google did not return an offline refresh token. Try Reconnect Google Drive again and approve all requested permissions.'
                });
                return;
              }

              const expiresAt = computeSafeExpiresAt(tokenRes.expiresIn);
              writeDriveTokenRecord({
                uid: pending.uid || '',
                accountEmail,
                accountName,
                refreshToken,
                accessToken: tokenRes.accessToken,
                expiresAt,
                lastRefreshAt: new Date().toISOString(),
                lastRefreshError: '',
                revoked: false
              });
              inFlightOfflineRefresh = null;

              pending.resolve({
                ok: true,
                accessToken: tokenRes.accessToken,
                expiresIn: tokenRes.expiresIn,
                expiresAt,
                idToken: tokenRes.idToken || '',
                email: accountEmail,
                name: accountName,
                hasRefreshToken: true
              });
              sendResultHtml(200, {
                ok: true,
                title: 'Google Drive Connected Permanently',
                message: `${accountEmail ? `${accountEmail} is now linked with automatic token renewal.` : 'Offline Drive access is saved securely on this PC.'} You can close this browser tab now.`
              });
            })();
            return;
          }

          const { html, scriptHash } = renderOAuthCallbackPage();
          res.writeHead(200, {
            'Content-Type': 'text/html; charset=utf-8',
            'Cache-Control': 'no-store',
            'X-Content-Type-Options': 'nosniff',
            'X-Frame-Options': 'DENY',
            'Referrer-Policy': 'no-referrer',
            'Content-Security-Policy': `default-src 'none'; style-src 'unsafe-inline'; script-src 'sha256-${scriptHash}'; connect-src 'self'; object-src 'none'; base-uri 'self'; form-action 'none'; frame-ancestors 'none'`
          });
          res.end(html);
          return;
        }

        if (req.method === 'POST' && urlPath === '/oauth/complete') {
          const reqOrigin = String(req.headers.origin || '').trim();
          if (reqOrigin && reqOrigin !== serverOrigin) {
            res.writeHead(403, { 'Content-Type': 'application/json; charset=utf-8' });
            res.end(JSON.stringify({ ok: false, error: 'Untrusted origin.' }));
            return;
          }
          let raw = '';
          let size = 0;
          let oversized = false;
          req.on('data', (chunk) => {
            size += chunk.length;
            if (size > 65536) {
              oversized = true;
              return;
            }
            raw += chunk.toString('utf8');
          });
          req.on('end', () => {
            if (oversized) {
              res.writeHead(413, { 'Content-Type': 'application/json; charset=utf-8' });
              res.end(JSON.stringify({ ok: false, error: 'Callback payload too large.' }));
              return;
            }
            try {
              const body = JSON.parse(raw || '{}');
              const pending = pendingBrowserAuth;
              if (!pending || typeof body.state !== 'string' || body.state !== pending.state) {
                res.writeHead(400, { 'Content-Type': 'application/json; charset=utf-8' });
                res.end(JSON.stringify({ ok: false, error: 'Sign-In session expired or already completed. Please try again in GoldDesk.' }));
                return;
              }
              pendingBrowserAuth = null;
              clearTimeout(pending.timer);

              if (body.error) {
                const errCode = String(body.error || '').toLowerCase();
                const isCancelled = errCode === 'access_denied';
                const interactionRequired = ['login_required', 'consent_required', 'interaction_required', 'account_selection_required'].includes(errCode);
                if (pending.silentPrompt && pending.hintKey) {
                  failedSilentDriveHints.set(pending.hintKey, Date.now() + SILENT_DRIVE_RETRY_COOLDOWN_MS);
                }
                const errText = isCancelled ? 'Google Sign-In was cancelled.' : 'Google Sign-In was not completed.';
                pending.resolve({ ok: false, cancelled: isCancelled, interactionRequired, error: errText });
                res.writeHead(200, { 'Content-Type': 'application/json; charset=utf-8' });
                res.end(JSON.stringify({ ok: false, autoClose: Boolean(pending.silentPrompt), error: errText }));
                focusMainWindow();
                return;
              }

              if (!body.id_token && !body.access_token) {
                const errText = 'Google did not return an authentication token.';
                if (pending.silentPrompt && pending.hintKey) {
                  failedSilentDriveHints.set(pending.hintKey, Date.now() + SILENT_DRIVE_RETRY_COOLDOWN_MS);
                }
                pending.resolve({ ok: false, error: errText });
                res.writeHead(200, { 'Content-Type': 'application/json; charset=utf-8' });
                res.end(JSON.stringify({ ok: false, autoClose: Boolean(pending.silentPrompt), error: errText }));
                focusMainWindow();
                return;
              }

              if (pending.hintKey) {
                failedSilentDriveHints.delete(pending.hintKey);
              } else {
                failedSilentDriveHints.clear();
              }
              pending.resolve({
                ok: true,
                idToken: String(body.id_token || ''),
                accessToken: String(body.access_token || ''),
                expiresIn: Number(body.expires_in) || 0
              });
              res.writeHead(200, { 'Content-Type': 'application/json; charset=utf-8' });
              res.end(JSON.stringify({ ok: true, autoClose: Boolean(pending.silentPrompt) }));
              focusMainWindow();
            } catch (_) {
              res.writeHead(400, { 'Content-Type': 'application/json; charset=utf-8' });
              res.end(JSON.stringify({ ok: false, error: 'Invalid callback payload.' }));
            }
          });
          return;
        }

        let safePath;
        try {
          safePath = decodeURIComponent(urlPath);
        } catch (_) {
          res.writeHead(400, { 'Content-Type': 'text/plain' });
          res.end('Bad Request');
          return;
        }
        if (safePath === '/' || safePath === '') safePath = '/index.html';
        const resolved = path.resolve(APP_DIR, '.' + safePath);
        const rel = path.relative(APP_DIR, resolved);
        if (rel.startsWith('..') || path.isAbsolute(rel)) {
          res.writeHead(403, { 'Content-Type': 'text/plain' });
          res.end('Forbidden');
          return;
        }
        let targetFile = resolved;
        if (!fs.existsSync(targetFile) || fs.statSync(targetFile).isDirectory()) {
          targetFile = path.join(APP_DIR, 'index.html');
        }
        const ext = path.extname(targetFile).toLowerCase();
        const contentType = MIME_TYPES[ext] || 'application/octet-stream';
        fs.readFile(targetFile, (err, data) => {
          if (err) {
            res.writeHead(500, { 'Content-Type': 'text/plain' });
            res.end('Internal Error');
            return;
          }
          const headers = {
            'Content-Type': contentType,
            'Cache-Control': 'no-cache',
            'X-Content-Type-Options': 'nosniff',
            'X-Frame-Options': 'DENY',
            'Referrer-Policy': 'no-referrer'
          };
          if (ext === '.html') {
            headers['Content-Security-Policy'] = buildAppCspHeader();
          }
          res.writeHead(200, headers);
          res.end(data);
        });
      } catch (_) {
        res.writeHead(500, { 'Content-Type': 'text/plain' });
        res.end('Server error');
      }
    });

    server.once('error', (err) => {
      if (err.code === 'EADDRINUSE') {
        server.listen(0, '127.0.0.1', () => {
          const addr = server.address();
          resolve({ server, origin: `http://localhost:${addr.port}` });
        });
      } else {
        reject(err);
      }
    });

    server.listen(PREFERRED_PORT, '127.0.0.1', () => {
      const addr = server.address();
      resolve({ server, origin: `http://localhost:${addr.port}` });
    });
  });
}

function runGoogleAuthWindow({ includeDriveScope = false, forceConsent = false, forceSelectAccount = false, loginHint = '' } = {}) {
  const effectiveHint = forceSelectAccount ? '' : String(loginHint || '').trim().slice(0, 160);
  const reqKey = `${includeDriveScope ? '1' : '0'}:${forceConsent ? '1' : '0'}:${forceSelectAccount ? '1' : '0'}:${effectiveHint}`;
  if (activeAuthWindow && !activeAuthWindow.isDestroyed()) {
    if (activeAuthPromise && activeAuthKey === reqKey) {
      if (!activeAuthWindow.isVisible()) activeAuthWindow.show();
      activeAuthWindow.focus();
      return activeAuthPromise;
    }
    try { activeAuthWindow.close(); } catch (_) {}
    activeAuthWindow = null;
    activeAuthPromise = null;
  }

  activeAuthKey = reqKey;
  const promise = new Promise((resolve) => {
    const appIcon = getAppIcon();
    let settled = false;
    let redirectStarted = false;
    let stepBusy = false;

    let bounds = {};
    if (mainWindow && !mainWindow.isDestroyed()) {
      const b = mainWindow.getBounds();
      bounds = {
        x: Math.round(b.x + (b.width - 500) / 2),
        y: Math.round(b.y + (b.height - 680) / 2)
      };
    }

    const authWin = new BrowserWindow({
      width: 500,
      height: 680,
      ...bounds,
      parent: mainWindow && !mainWindow.isDestroyed() ? mainWindow : undefined,
      modal: false,
      show: true,
      backgroundColor: '#111b30',
      title: 'Sign in with Google — GoldDesk',
      autoHideMenuBar: true,
      minimizable: false,
      maximizable: false,
      resizable: true,
      ...(appIcon ? { icon: appIcon } : {}),
      webPreferences: {
        partition: 'persist:golddesk-google-auth',
        nodeIntegration: false,
        contextIsolation: true,
        sandbox: true,
        webSecurity: true,
        allowRunningInsecureContent: false,
        spellcheck: false
      }
    });

    activeAuthWindow = authWin;
    authWin.removeMenu();
    authWin.setMenuBarVisibility(false);

    const finish = (payload) => {
      if (settled) return;
      settled = true;
      if (activeAuthWindow === authWin) {
        activeAuthWindow = null;
        activeAuthPromise = null;
        activeAuthKey = '';
      }
      if (!authWin.isDestroyed()) {
        try { authWin.close(); } catch (_) {}
      }
      resolve(payload);
    };

    authWin.on('closed', () => {
      if (activeAuthWindow === authWin) {
        activeAuthWindow = null;
        activeAuthPromise = null;
        activeAuthKey = '';
      }
      if (!settled) {
        settled = true;
        resolve({ ok: false, cancelled: true, error: 'Google Sign-In was cancelled.' });
      }
    });

    authWin.webContents.on('will-navigate', (event, targetUrl) => {
      if (!isAllowedAuthFlowUrl(targetUrl)) {
        event.preventDefault();
      }
    });

    authWin.webContents.on('will-redirect', (event, targetUrl) => {
      if (!isAllowedAuthFlowUrl(targetUrl)) {
        event.preventDefault();
      }
    });

    authWin.webContents.setWindowOpenHandler(({ url }) => {
      if (isAllowedExternalUrl(url)) {
        shell.openExternal(new URL(url).toString()).catch(() => {});
      }
      return { action: 'deny' };
    });

    authWin.webContents.on('did-fail-load', (_evt, errorCode, _errorDescription, validatedURL, isMainFrame) => {
      if (!isMainFrame || errorCode === -3) return;
      if (validatedURL && validatedURL.startsWith('https://')) {
        finish({ ok: false, error: 'Sign-In connection failed. Check your internet connection and try again.' });
      }
    });

    authWin.webContents.on('dom-ready', () => {
      if (settled || authWin.isDestroyed()) return;
      try {
        const parsed = new URL(authWin.webContents.getURL());
        if (parsed.hostname.toLowerCase() === AUTH_HOST && parsed.pathname === '/') {
          authWin.webContents.insertCSS('html,body{background:#111b30 !important;color:#fff !important;} body>*:not(#gd-auth-card){display:none !important;}').catch(() => {});
        }
      } catch (_) {}
    });

    authWin.webContents.on('did-finish-load', async () => {
      if (settled || stepBusy || authWin.isDestroyed()) return;
      let parsed;
      try {
        parsed = new URL(authWin.webContents.getURL());
      } catch (_) {
        return;
      }

      if (parsed.hostname.toLowerCase() !== AUTH_HOST || parsed.pathname !== '/') {
        return;
      }

      stepBusy = true;
      try {
        if (!redirectStarted) {
          redirectStarted = true;
          const promptMode = forceConsent
            ? (forceSelectAccount || !effectiveHint ? 'consent select_account' : 'consent')
            : 'select_account';
          const customParams = {
            prompt: promptMode,
            ...(effectiveHint ? { login_hint: effectiveHint } : {})
          };
          const startRes = await authWin.webContents.executeJavaScript(`
            (async () => {
              try {
                document.documentElement.innerHTML = '<head><title>Sign in with Google — GoldDesk</title></head><body style="margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;background:#111b30;color:#ffffff;font-family:Segoe UI,system-ui,sans-serif;"><div id="gd-auth-card" style="text-align:center;padding:28px;"><div style="width:46px;height:46px;border-radius:12px;background:linear-gradient(135deg,#fbbf24,#d97706);color:#0e1628;font-weight:900;font-size:16px;display:inline-flex;align-items:center;justify-content:center;margin-bottom:14px;">GD</div><div style="font-size:16px;font-weight:700;">Connecting to Google Sign-In…</div><div id="gd-auth-sub" style="font-size:12.5px;color:#94a3b8;margin-top:6px;">Opening Google account chooser</div></div></body>';
                try { sessionStorage.clear(); } catch (_) {}
                const [appMod, authMod] = await Promise.all([
                  import('https://www.gstatic.com/firebasejs/11.4.0/firebase-app.js'),
                  import('https://www.gstatic.com/firebasejs/11.4.0/firebase-auth.js')
                ]);
                const app = appMod.getApps().length ? appMod.getApps()[0] : appMod.initializeApp(${JSON.stringify(FIREBASE_WEB_CONFIG)});
                const auth = authMod.getAuth(app);
                try { await authMod.signOut(auth); } catch (_) {}
                const provider = new authMod.GoogleAuthProvider();
                provider.setCustomParameters(${JSON.stringify(customParams)});
                ${includeDriveScope ? `provider.addScope(${JSON.stringify(DRIVE_FILE_SCOPE)});` : ''}
                authMod.signInWithRedirect(auth, provider).catch((err) => {
                  const sub = document.getElementById('gd-auth-sub');
                  if (sub) {
                    sub.style.color = '#fda4af';
                    sub.textContent = 'Google Sign-In could not start.';
                  }
                });
                return { started: true };
              } catch (_) {
                return { started: false, error: 'Could not start Google Sign-In.' };
              }
            })();
          `);
          if (startRes && !startRes.started) {
            finish({ ok: false, error: startRes.error || 'Could not start Google Sign-In.' });
          }
        } else {
          const doneRes = await authWin.webContents.executeJavaScript(`
            (async () => {
              try {
                document.documentElement.innerHTML = '<head><title>Signing in — GoldDesk</title></head><body style="margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;background:#111b30;color:#ffffff;font-family:Segoe UI,system-ui,sans-serif;"><div id="gd-auth-card" style="text-align:center;padding:28px;"><div style="width:46px;height:46px;border-radius:12px;background:linear-gradient(135deg,#fbbf24,#d97706);color:#0e1628;font-weight:900;font-size:16px;display:inline-flex;align-items:center;justify-content:center;margin-bottom:14px;">GD</div><div style="font-size:16px;font-weight:700;">Completing Sign-In…</div><div style="font-size:12.5px;color:#94a3b8;margin-top:6px;">Syncing your GoldDesk workspace</div></div></body>';
                const [appMod, authMod] = await Promise.all([
                  import('https://www.gstatic.com/firebasejs/11.4.0/firebase-app.js'),
                  import('https://www.gstatic.com/firebasejs/11.4.0/firebase-auth.js')
                ]);
                const app = appMod.getApps().length ? appMod.getApps()[0] : appMod.initializeApp(${JSON.stringify(FIREBASE_WEB_CONFIG)});
                const auth = authMod.getAuth(app);
                const result = await authMod.getRedirectResult(auth);
                if (!result) {
                  return { ok: false, error: 'Google Sign-In did not complete. Please try again.' };
                }
                const cred = authMod.GoogleAuthProvider.credentialFromResult(result);
                return {
                  ok: true,
                  idToken: cred?.idToken || '',
                  accessToken: cred?.accessToken || '',
                  email: result.user?.email || '',
                  displayName: result.user?.displayName || ''
                };
              } catch (_) {
                return { ok: false, error: 'Google Sign-In failed.' };
              }
            })();
          `);
          finish(doneRes || { ok: false, error: 'Google Sign-In failed.' });
        }
      } catch (_) {
        finish({ ok: false, error: 'Google Sign-In failed.' });
      } finally {
        stepBusy = false;
      }
    });

    authWin.loadURL(AUTH_ORIGIN_URL).catch(() => {
      finish({ ok: false, error: 'Unable to load Google Sign-In.' });
    });
  });

  activeAuthPromise = promise;
  return promise;
}

function runSilentElectronDriveRefresh({ loginHint = '' } = {}) {
  if (!serverOrigin) {
    return Promise.resolve({ ok: false, interactionRequired: true, error: 'Local server not ready.' });
  }
  const effectiveHint = String(loginHint || '').trim().slice(0, 160);
  const state = crypto.randomBytes(16).toString('hex');
  const paramsObj = {
    client_id: OAUTH_CLIENT_ID,
    redirect_uri: `${serverOrigin}/oauth/callback`,
    response_type: 'token',
    scope: DRIVE_FILE_SCOPE,
    state,
    prompt: 'none',
    include_granted_scopes: 'true'
  };
  if (effectiveHint) {
    paramsObj.login_hint = effectiveHint;
  }
  const authUrl = `https://accounts.google.com/o/oauth2/v2/auth?${new URLSearchParams(paramsObj).toString()}`;

  return new Promise((resolve) => {
    let settled = false;
    const silentWin = new BrowserWindow({
      width: 420,
      height: 560,
      show: false,
      webPreferences: {
        partition: 'persist:golddesk-google-auth',
        nodeIntegration: false,
        contextIsolation: true,
        sandbox: true,
        webSecurity: true,
        allowRunningInsecureContent: false,
        spellcheck: false
      }
    });

    const finish = (payload) => {
      if (settled) return;
      settled = true;
      clearTimeout(timer);
      if (!silentWin.isDestroyed()) {
        try { silentWin.destroy(); } catch (_) {}
      }
      resolve(payload);
    };

    const timer = setTimeout(() => {
      finish({ ok: false, interactionRequired: true, error: 'Silent Drive refresh timed out.' });
    }, 7000);

    const tryResolveCallbackUrl = (targetUrl) => {
      if (!targetUrl || !targetUrl.startsWith(`${serverOrigin}/oauth/callback`)) return false;
      try {
        const parsed = new URL(targetUrl);
        const hashParams = new URLSearchParams(parsed.hash.replace(/^#/, ''));
        const getParam = (k) => hashParams.get(k) || parsed.searchParams.get(k) || '';
        if (getParam('state') !== state) {
          finish({ ok: false, interactionRequired: true, error: 'Mismatched silent OAuth state.' });
          return true;
        }
        const accessToken = getParam('access_token');
        const expiresIn = Number(getParam('expires_in')) || 0;
        const err = getParam('error');
        if (!err && accessToken) {
          finish({ ok: true, accessToken, expiresIn });
        } else {
          finish({ ok: false, interactionRequired: true, error: err || 'Silent Drive refresh requires sign-in.' });
        }
      } catch (_) {
        finish({ ok: false, interactionRequired: true, error: 'Invalid silent OAuth callback.' });
      }
      return true;
    };

    silentWin.webContents.on('will-redirect', (event, targetUrl) => {
      if (tryResolveCallbackUrl(targetUrl)) {
        event.preventDefault();
        return;
      }
      if (!isAllowedAuthFlowUrl(targetUrl)) {
        event.preventDefault();
      }
    });

    silentWin.webContents.on('will-navigate', (event, targetUrl) => {
      if (tryResolveCallbackUrl(targetUrl)) {
        event.preventDefault();
        return;
      }
      if (!isAllowedAuthFlowUrl(targetUrl)) {
        event.preventDefault();
      }
    });

    silentWin.webContents.on('did-navigate', (_evt, targetUrl) => {
      tryResolveCallbackUrl(targetUrl);
    });

    silentWin.webContents.on('did-fail-load', (_evt, errorCode, _desc, validatedURL, isMainFrame) => {
      if (!isMainFrame || errorCode === -3) return;
      if (tryResolveCallbackUrl(validatedURL)) return;
      finish({ ok: false, interactionRequired: true, error: 'Network error during silent refresh.' });
    });

    silentWin.on('closed', () => {
      finish({ ok: false, interactionRequired: true, error: 'Silent refresh window closed.' });
    });

    silentWin.loadURL(authUrl).catch(() => {
      finish({ ok: false, interactionRequired: true, error: 'Unable to start silent Drive refresh.' });
    });
  });
}

function runSystemBrowserGoogleAuth({ includeDriveScope = false, forceConsent = false, forceSelectAccount = false, silentPrompt = false, loginHint = '' } = {}) {
  if (serverOrigin !== `http://localhost:${PREFERRED_PORT}`) {
    if (silentPrompt) {
      return runSilentElectronDriveRefresh({ loginHint });
    }
    return runGoogleAuthWindow({ includeDriveScope, forceConsent, forceSelectAccount, loginHint });
  }

  const effectiveHint = forceSelectAccount ? '' : String(loginHint || '').trim().slice(0, 160);
  const hintKey = effectiveHint.toLowerCase();
  const useSilent = Boolean(silentPrompt && effectiveHint && !forceSelectAccount && !forceConsent);

  const silentCooldownUntil = hintKey ? Number(failedSilentDriveHints.get(hintKey) || 0) : 0;
  if (silentCooldownUntil && Date.now() >= silentCooldownUntil) {
    failedSilentDriveHints.delete(hintKey);
  }
  const hasActiveSilentCooldown = Boolean(hintKey && Number(failedSilentDriveHints.get(hintKey) || 0) > Date.now());
  if (silentPrompt && !forceSelectAccount && !forceConsent && (!hintKey || hasActiveSilentCooldown)) {
    return Promise.resolve({
      ok: false,
      interactionRequired: true,
      error: 'Google Drive session requires one-time sign-in.'
    });
  }

  if (!useSilent) {
    if (hintKey) failedSilentDriveHints.delete(hintKey);
    else failedSilentDriveHints.clear();
  }

  if (pendingBrowserAuth) {
    clearTimeout(pendingBrowserAuth.timer);
    const prev = pendingBrowserAuth;
    pendingBrowserAuth = null;
    prev.resolve({ ok: false, cancelled: true, superseded: true, error: 'Google Sign-In restarted in browser.' });
  }

  return new Promise((resolve) => {
    const state = crypto.randomBytes(16).toString('hex');
    const nonce = crypto.randomBytes(16).toString('hex');
    const scopes = useSilent
      ? DRIVE_FILE_SCOPE
      : (includeDriveScope ? `openid email profile ${DRIVE_FILE_SCOPE}` : 'openid email profile');
    const promptMode = useSilent
      ? 'none'
      : (forceConsent
          ? (forceSelectAccount || !effectiveHint ? 'consent select_account' : 'consent')
          : 'select_account');
    const paramsObj = {
      client_id: OAUTH_CLIENT_ID,
      redirect_uri: `${serverOrigin}/oauth/callback`,
      response_type: useSilent ? 'token' : 'id_token token',
      scope: scopes,
      state,
      ...(useSilent ? {} : { nonce }),
      prompt: promptMode,
      include_granted_scopes: 'true'
    };
    if (effectiveHint) {
      paramsObj.login_hint = effectiveHint;
    }
    const params = new URLSearchParams(paramsObj);
    const authUrl = `https://accounts.google.com/o/oauth2/v2/auth?${params.toString()}`;

    const timer = setTimeout(() => {
      if (pendingBrowserAuth && pendingBrowserAuth.state === state) {
        if (pendingBrowserAuth.silentPrompt && pendingBrowserAuth.hintKey) {
          failedSilentDriveHints.set(pendingBrowserAuth.hintKey, Date.now() + SILENT_DRIVE_RETRY_COOLDOWN_MS);
        }
        pendingBrowserAuth = null;
        resolve({
          ok: false,
          cancelled: true,
          interactionRequired: Boolean(useSilent),
          error: 'Google Sign-In timed out. Please try again.'
        });
      }
    }, useSilent ? 20 * 1000 : 5 * 60 * 1000);

    pendingBrowserAuth = { state, timer, resolve, silentPrompt: useSilent, hintKey };

    shell.openExternal(authUrl).catch(() => {
      if (pendingBrowserAuth && pendingBrowserAuth.state === state) {
        clearTimeout(timer);
        pendingBrowserAuth = null;
        resolve({ ok: false, error: 'Could not open default browser for Google Sign-In.' });
      }
    });
  });
}

function runDesktopOfflineDriveAuth({ uid = '', loginHint = '', forceSelectAccount = false, forceConsent = true } = {}) {
  const creds = getDesktopOAuthCredentials();
  if (!creds.configured) {
    return Promise.resolve({
      ok: false,
      notConfigured: true,
      interactionRequired: true,
      error: 'Enter your Google Cloud Desktop OAuth Client ID & Secret in Settings first to enable permanent offline Google Drive login.'
    });
  }
  if (!serverOrigin) {
    return Promise.resolve({ ok: false, error: 'Local OAuth callback server is not ready.' });
  }

  let port = String(PREFERRED_PORT);
  try {
    port = new URL(serverOrigin).port || String(PREFERRED_PORT);
  } catch (_) {}
  const redirectUri = `http://127.0.0.1:${port}/oauth/callback`;
  const pkce = generatePkcePair();
  const state = generateOAuthState();

  const authUrl = buildDesktopAuthUrl({
    clientId: creds.clientId,
    redirectUri,
    state,
    codeChallenge: pkce.codeChallenge,
    loginHint,
    forceSelectAccount,
    forceConsent
  });

  if (pendingOfflineCodeAuth) {
    clearTimeout(pendingOfflineCodeAuth.timer);
    const prev = pendingOfflineCodeAuth;
    pendingOfflineCodeAuth = null;
    prev.resolve({ ok: false, cancelled: true, superseded: true, error: 'Google Drive authorization restarted in browser.' });
  }

  return new Promise((resolve) => {
    const timer = setTimeout(() => {
      if (pendingOfflineCodeAuth && pendingOfflineCodeAuth.state === state) {
        pendingOfflineCodeAuth = null;
        resolve({ ok: false, cancelled: true, error: 'Google Drive authorization timed out. Please try again.' });
      }
    }, 5 * 60 * 1000);

    pendingOfflineCodeAuth = {
      mode: 'code',
      state,
      codeVerifier: pkce.codeVerifier,
      redirectUri,
      clientId: creds.clientId,
      clientSecret: creds.clientSecret,
      uid: String(uid || '').trim(),
      loginHint: forceSelectAccount ? '' : String(loginHint || '').trim().slice(0, 160),
      timer,
      resolve
    };

    shell.openExternal(authUrl).catch(() => {
      if (pendingOfflineCodeAuth && pendingOfflineCodeAuth.state === state) {
        clearTimeout(timer);
        pendingOfflineCodeAuth = null;
        resolve({ ok: false, error: 'Could not open default browser for Google Drive authorization.' });
      }
    });
  });
}

async function refreshOfflineDriveAccessToken({ force = false, uid = '' } = {}) {
  if (inFlightOfflineRefresh) {
    return inFlightOfflineRefresh;
  }

  const run = async () => {
    const cleanUid = String(uid || '').trim();
    const creds = getDesktopOAuthCredentials();
    if (!creds.configured) {
      return {
        ok: false,
        notConfigured: true,
        hasRefreshToken: false,
        interactionRequired: true,
        error: 'Desktop OAuth Client ID & Secret are not configured.'
      };
    }

    const record = readDriveTokenRecord();
    if (cleanUid && record?.uid && record.uid !== cleanUid) {
      return {
        ok: false,
        hasRefreshToken: false,
        interactionRequired: true,
        error: 'Saved Google Drive credentials belong to another signed-in account.'
      };
    }

    if (!record || !record.refreshToken) {
      return {
        ok: false,
        hasRefreshToken: false,
        revoked: Boolean(record?.revoked),
        interactionRequired: true,
        error: record?.lastRefreshError || 'No offline Google Drive refresh token saved yet. Connect Google Drive once.'
      };
    }

    if (!force && record.accessToken && !isTokenExpiringSoon(record.expiresAt, PROACTIVE_REFRESH_BUFFER_MS)) {
      const expiresIn = Math.max(60, Math.floor((Number(record.expiresAt) - Date.now()) / 1000));
      return {
        ok: true,
        accessToken: record.accessToken,
        expiresAt: Number(record.expiresAt),
        expiresIn,
        hasRefreshToken: true,
        accountEmail: String(record.accountEmail || ''),
        accountName: String(record.accountName || ''),
        fromCache: true
      };
    }

    const res = await refreshAccessTokenWithRefreshToken({
      clientId: creds.clientId,
      clientSecret: creds.clientSecret,
      refreshToken: record.refreshToken
    });

    if (res.ok && res.accessToken) {
      const expiresAt = computeSafeExpiresAt(res.expiresIn);
      writeDriveTokenRecord({
        ...record,
        refreshToken: res.refreshToken || record.refreshToken,
        accessToken: res.accessToken,
        expiresAt,
        lastRefreshAt: new Date().toISOString(),
        lastRefreshError: '',
        revoked: false
      });
      return {
        ok: true,
        accessToken: res.accessToken,
        expiresAt,
        expiresIn: res.expiresIn,
        hasRefreshToken: true,
        accountEmail: String(record.accountEmail || ''),
        accountName: String(record.accountName || ''),
        refreshed: true
      };
    }

    if (res.revoked || res.invalidClient) {
      writeDriveTokenRecord({
        uid: record.uid || '',
        accountEmail: record.accountEmail || '',
        accountName: record.accountName || '',
        refreshToken: '',
        accessToken: '',
        expiresAt: 0,
        lastRefreshAt: record.lastRefreshAt || '',
        lastRefreshError: res.error || '',
        revoked: Boolean(res.revoked)
      });
      return {
        ok: false,
        revoked: Boolean(res.revoked),
        invalidClient: Boolean(res.invalidClient),
        hasRefreshToken: false,
        interactionRequired: true,
        error: res.error || 'Google Drive authorization expired or was revoked.'
      };
    }

    if (res.transient) {
      try {
        writeDriveTokenRecord({
          ...record,
          lastRefreshError: res.error || 'Temporary network error refreshing Drive token.'
        });
      } catch (_) {}
      return {
        ok: false,
        transient: true,
        revoked: false,
        hasRefreshToken: true,
        interactionRequired: false,
        accountEmail: String(record.accountEmail || ''),
        error: res.error || 'Network error renewing Drive token.'
      };
    }

    return {
      ok: false,
      hasRefreshToken: Boolean(record.refreshToken),
      interactionRequired: Boolean(res.interactionRequired),
      error: res.error || 'Could not renew Google Drive session.'
    };
  };

  inFlightOfflineRefresh = run().finally(() => {
    inFlightOfflineRefresh = null;
  });
  return inFlightOfflineRefresh;
}

async function disconnectOfflineDriveSession({ uid = '', revoke = true } = {}) {
  const cleanUid = String(uid || '').trim();
  const record = readDriveTokenRecord();
  const sameUser = !cleanUid || !record?.uid || record.uid === cleanUid;
  if (sameUser && revoke && (record?.refreshToken || record?.accessToken)) {
    await revokeGoogleToken(record.refreshToken || record.accessToken).catch(() => {});
  }
  if (!record || sameUser) {
    clearDriveTokenRecord();
  }
  return { ok: true };
}

function assertTrustedSender(event) {
  if (!event || !event.senderFrame || typeof event.senderFrame.url !== 'string') {
    throw new Error('Unauthorized IPC sender.');
  }
  if (!mainWindow || mainWindow.isDestroyed() || event.sender !== mainWindow.webContents) {
    throw new Error('Unauthorized IPC sender window.');
  }
  let parsed;
  try {
    parsed = new URL(event.senderFrame.url);
  } catch (_) {
    throw new Error('Invalid IPC sender origin.');
  }
  if (!serverOrigin || parsed.origin !== serverOrigin) {
    throw new Error('Untrusted IPC sender origin.');
  }
}

function handleTrustedIpc(channel, fn) {
  ipcMain.handle(channel, async (event, ...args) => {
    assertTrustedSender(event);
    return fn(event, ...args);
  });
}

function isPlainObject(v) {
  return Boolean(v) && typeof v === 'object' && !Array.isArray(v);
}

function sanitizeDialogFilters(filters) {
  if (!Array.isArray(filters)) return undefined;
  return filters
    .slice(0, 5)
    .filter((f) => isPlainObject(f) && typeof f.name === 'string' && Array.isArray(f.extensions))
    .map((f) => ({
      name: f.name.slice(0, 60),
      extensions: f.extensions
        .slice(0, 8)
        .filter((e) => typeof e === 'string' && /^[a-z0-9]{1,10}$/i.test(e))
        .map((e) => e.toLowerCase())
    }))
    .filter((f) => f.extensions.length > 0);
}

function registerIpcHandlers() {
  handleTrustedIpc('golddesk:google-auth', async (_evt, options) => {
    if (options !== undefined && options !== null && !isPlainObject(options)) {
      throw new Error('Invalid auth options.');
    }
    const opts = options || {};
    return runSystemBrowserGoogleAuth({
      includeDriveScope: Boolean(opts.includeDriveScope),
      forceConsent: Boolean(opts.forceConsent),
      forceSelectAccount: Boolean(opts.forceSelectAccount),
      silentPrompt: Boolean(opts.silentPrompt),
      loginHint: typeof opts.loginHint === 'string' ? opts.loginHint.slice(0, 160) : ''
    });
  });

  handleTrustedIpc('golddesk:drive-refresh-silent', async (_evt, options) => {
    if (options !== undefined && options !== null && !isPlainObject(options)) {
      throw new Error('Invalid refresh options.');
    }
    const opts = options || {};
    return runSilentElectronDriveRefresh({
      loginHint: typeof opts.loginHint === 'string' ? opts.loginHint.slice(0, 160) : ''
    });
  });

  handleTrustedIpc('golddesk:drive-offline-status', async (_evt, uid) => {
    return getDesktopOAuthPublicStatus(typeof uid === 'string' ? uid.slice(0, 160) : '');
  });

  handleTrustedIpc('golddesk:drive-offline-config-save', async (_evt, payload) => {
    if (!isPlainObject(payload)) {
      throw new Error('Invalid Desktop OAuth configuration.');
    }
    return saveDesktopOAuthCredentials(payload.clientId, payload.clientSecret);
  });

  handleTrustedIpc('golddesk:drive-offline-config-clear', async () => {
    return clearDesktopOAuthCredentials();
  });

  handleTrustedIpc('golddesk:drive-offline-connect', async (_evt, options) => {
    if (options !== undefined && options !== null && !isPlainObject(options)) {
      throw new Error('Invalid offline Drive auth options.');
    }
    const opts = options || {};
    return runDesktopOfflineDriveAuth({
      uid: typeof opts.uid === 'string' ? opts.uid.slice(0, 160) : '',
      loginHint: typeof opts.loginHint === 'string' ? opts.loginHint.slice(0, 160) : '',
      forceSelectAccount: Boolean(opts.forceSelectAccount),
      forceConsent: opts.forceConsent !== false
    });
  });

  handleTrustedIpc('golddesk:drive-offline-refresh', async (_evt, options) => {
    if (options !== undefined && options !== null && !isPlainObject(options)) {
      throw new Error('Invalid offline refresh options.');
    }
    const opts = options || {};
    return refreshOfflineDriveAccessToken({
      force: Boolean(opts.force),
      uid: typeof opts.uid === 'string' ? opts.uid.slice(0, 160) : ''
    });
  });

  handleTrustedIpc('golddesk:drive-offline-disconnect', async (_evt, options) => {
    if (options !== undefined && options !== null && !isPlainObject(options)) {
      throw new Error('Invalid offline disconnect options.');
    }
    const opts = options || {};
    return disconnectOfflineDriveSession({
      uid: typeof opts.uid === 'string' ? opts.uid.slice(0, 160) : '',
      revoke: opts.revoke !== false
    });
  });

  handleTrustedIpc('golddesk:fetch-gold-rate', async (_evt, customUrl) => {
    if (customUrl !== undefined && customUrl !== null && typeof customUrl !== 'string') {
      return {
        ok: false,
        rate: 0,
        rate24: 0,
        agriPercent: 85,
        nonAgriPercent: 68,
        sourceUrl: '',
        fetchedAt: '',
        error: 'Invalid gold rate URL type.'
      };
    }
    const urlStr = String(customUrl || '').trim();
    if (urlStr && !isAllowedGoldRateUrl(urlStr)) {
      return {
        ok: false,
        rate: 0,
        rate24: 0,
        agriPercent: 85,
        nonAgriPercent: 68,
        sourceUrl: '',
        fetchedAt: '',
        error: 'Blocked gold rate URL: only official https://digigoldloan.pnb.bank.in/ URLs are permitted.'
      };
    }
    return fetchLiveGoldRate(urlStr);
  });

  handleTrustedIpc('golddesk:save-file', async (_evt, payload) => {
    if (!isPlainObject(payload)) {
      throw new Error('Invalid file payload.');
    }
    const { defaultName, filters, content, isBinary } = payload;
    if (typeof content !== 'string') {
      throw new Error('File content must be a string.');
    }
    if (content.length > MAX_SAVE_FILE_BYTES) {
      throw new Error('File exceeds maximum export size limit.');
    }
    const safeDefaultName = sanitizeFilename(defaultName, 'golddesk-export');
    const safeFilters = sanitizeDialogFilters(filters);

    let outBuffer;
    if (isBinary) {
      const b64 = content.includes('base64,') ? content.split('base64,')[1] : content;
      outBuffer = Buffer.from(b64, 'base64');
      if (outBuffer.length > MAX_SAVE_FILE_BYTES) {
        throw new Error('Decoded binary file exceeds maximum size.');
      }
    } else {
      outBuffer = Buffer.from(content, 'utf8');
    }

    const { canceled, filePath } = await dialog.showSaveDialog(mainWindow, {
      defaultPath: safeDefaultName,
      filters: safeFilters
    });
    if (canceled || !filePath) return { saved: false };
    fs.writeFileSync(filePath, outBuffer);
    return { saved: true, filePath };
  });

  handleTrustedIpc('golddesk:copy-image', async (_evt, dataUrl) => {
    try {
      if (typeof dataUrl !== 'string' || !dataUrl.startsWith('data:image/') || dataUrl.length > MAX_IMAGE_DATA_URL_CHARS) {
        return false;
      }
      const img = nativeImage.createFromDataURL(dataUrl);
      if (img.isEmpty()) return false;
      clipboard.writeImage(img);
      return true;
    } catch (_) {
      return false;
    }
  });

  handleTrustedIpc('golddesk:copy-text', async (_evt, text) => {
    try {
      if (typeof text !== 'string' || text.length > MAX_CLIPBOARD_TEXT_CHARS) {
        return false;
      }
      clipboard.writeText(text);
      return true;
    } catch (_) {
      return false;
    }
  });

  handleTrustedIpc('golddesk:open-external', async (_evt, url) => {
    try {
      if (typeof url !== 'string' || !isAllowedExternalUrl(url)) {
        return false;
      }
      await shell.openExternal(new URL(url.trim()).toString());
      return true;
    } catch (_) {
      return false;
    }
  });

  handleTrustedIpc('golddesk:open-pdf', async (_evt, payload) => {
    try {
      if (!isPlainObject(payload) || typeof payload.dataUrl !== 'string') {
        return { ok: false, error: 'Invalid PDF payload.' };
      }
      const { dataUrl, filename } = payload;
      if (dataUrl.length > 8 * 1024 * 1024) {
        return { ok: false, error: 'KYC PDF exceeds the 5 MB size limit.' };
      }
      const b64 = dataUrl.includes('base64,') ? dataUrl.split('base64,')[1] : dataUrl;
      if (!b64) return { ok: false, error: 'Empty PDF data.' };
      const buf = Buffer.from(b64, 'base64');
      if (buf.length < 8 || buf.length > MAX_PDF_BYTES) {
        return { ok: false, error: 'PDF size is invalid or exceeds 5 MB.' };
      }
      if (buf.subarray(0, 5).toString('ascii') !== '%PDF-') {
        return { ok: false, error: 'Invalid PDF file header.' };
      }
      const cleanName = sanitizeFilename(filename, 'GoldDesk_KYC.pdf');
      const finalName = cleanName.toLowerCase().endsWith('.pdf') ? cleanName : `${cleanName}.pdf`;
      const target = path.join(os.tmpdir(), `GoldDesk_${Date.now()}_${crypto.randomBytes(4).toString('hex')}_${finalName}`);
      fs.writeFileSync(target, buf, { mode: 0o600 });
      createdTempPdfPaths.add(target);
      const errMsg = await shell.openPath(target);
      return errMsg ? { ok: false, error: scrubErrorText(errMsg, 'Could not launch PDF viewer.') } : { ok: true };
    } catch (e) {
      return { ok: false, error: scrubErrorText(e, 'Failed opening PDF.') };
    }
  });

  handleTrustedIpc('golddesk:vault-read', async (_evt, slot) => {
    if (typeof slot !== 'string' || !['state', 'photos', 'meta', 'session'].includes(slot)) {
      throw new Error('Invalid vault slot.');
    }
    try {
      const payload = readVaultSlot(getVaultDir(), slot, safeStorage);
      return { ok: true, payload, encryptionAvailable: safeStorage.isEncryptionAvailable() };
    } catch (err) {
      return {
        ok: false,
        payload: null,
        encryptionAvailable: safeStorage.isEncryptionAvailable(),
        error: scrubErrorText(err, 'Could not unlock encrypted local vault.')
      };
    }
  });

  handleTrustedIpc('golddesk:vault-write', async (_evt, req) => {
    if (!isPlainObject(req) || typeof req.slot !== 'string' || !['state', 'photos', 'meta', 'session'].includes(req.slot)) {
      throw new Error('Invalid vault write request.');
    }
    if (typeof req.payload !== 'string') {
      throw new Error('Vault payload must be serialized text.');
    }
    const maxLen = req.slot === 'photos'
      ? MAX_VAULT_PHOTOS_CHARS
      : (req.slot === 'session' ? MAX_VAULT_SESSION_CHARS : MAX_VAULT_STATE_CHARS);
    if (req.payload.length > maxLen) {
      throw new Error('Vault payload exceeds size limit.');
    }
    try {
      writeVaultSlot(getVaultDir(), req.slot, req.payload, safeStorage);
      return { ok: true };
    } catch (err) {
      return { ok: false, error: scrubErrorText(err, 'Failed writing encrypted local vault.') };
    }
  });

  handleTrustedIpc('golddesk:vault-delete-slot', async (_evt, slot) => {
    if (typeof slot !== 'string' || !['state', 'photos', 'meta', 'session'].includes(slot)) {
      throw new Error('Invalid vault slot.');
    }
    try {
      deleteVaultSlot(getVaultDir(), slot);
      return { ok: true };
    } catch (_) {
      return { ok: false };
    }
  });

  handleTrustedIpc('golddesk:vault-clear', async () => {
    try {
      clearVaultSlots(getVaultDir());
      return { ok: true };
    } catch (_) {
      return { ok: false };
    }
  });
}

function createWindow() {
  const appIcon = getAppIcon();
  Menu.setApplicationMenu(null);

  mainWindow = new BrowserWindow({
    width: 1400,
    height: 880,
    minWidth: 1024,
    minHeight: 700,
    backgroundColor: '#111b30',
    title: 'GoldDesk',
    autoHideMenuBar: true,
    titleBarStyle: 'hidden',
    titleBarOverlay: {
      color: '#ffffff',
      symbolColor: '#19243a',
      height: 53
    },
    ...(appIcon ? { icon: appIcon } : {}),
    webPreferences: {
      preload: path.join(__dirname, 'preload.js'),
      nodeIntegration: false,
      contextIsolation: true,
      sandbox: true,
      webSecurity: true,
      allowRunningInsecureContent: false,
      webviewTag: false,
      spellcheck: false
    }
  });

  mainWindow.removeMenu();
  mainWindow.setMenuBarVisibility(false);
  mainWindow.loadURL(serverOrigin);

  mainWindow.webContents.on('before-input-event', (event, input) => {
    const isDevToolsShortcut =
      input.type === 'keyDown' &&
      (input.key === 'F12' ||
        ((input.control || input.meta) && input.shift && input.key.toUpperCase() === 'I'));
    if (isDevToolsShortcut) {
      if (app.isPackaged) {
        event.preventDefault();
      } else {
        mainWindow.webContents.toggleDevTools();
      }
    }
  });

  if (app.isPackaged) {
    mainWindow.webContents.on('devtools-opened', () => {
      try { mainWindow.webContents.closeDevTools(); } catch (_) {}
    });
  }

  mainWindow.webContents.on('will-navigate', (event, targetUrl) => {
    if (!isAllowedMainNavigationUrl(targetUrl)) {
      event.preventDefault();
    }
  });

  mainWindow.webContents.on('will-redirect', (event, targetUrl) => {
    if (!isAllowedMainNavigationUrl(targetUrl)) {
      event.preventDefault();
    }
  });

  mainWindow.webContents.setWindowOpenHandler(({ url }) => {
    try {
      if (!url || url === 'about:blank') {
        return { action: 'deny' };
      }
      const parsed = new URL(url);
      const host = parsed.hostname.toLowerCase();
      const isAuthPopup = parsed.protocol === 'https:' && ALLOWED_AUTH_POPUP_HOSTS.has(host);
      if (isAuthPopup) {
        return {
          action: 'allow',
          overrideBrowserWindowOptions: {
            width: 500,
            height: 680,
            parent: mainWindow,
            modal: true,
            autoHideMenuBar: true,
            ...(appIcon ? { icon: appIcon } : {}),
            webPreferences: {
              nodeIntegration: false,
              contextIsolation: true,
              sandbox: true,
              webSecurity: true,
              allowRunningInsecureContent: false,
              spellcheck: false
            }
          }
        };
      }
      if (isAllowedExternalUrl(url)) {
        shell.openExternal(parsed.toString()).catch(() => {});
      }
    } catch (_) {
      // Deny invalid URLs
    }
    return { action: 'deny' };
  });
}

const gotSingleLock = app.requestSingleInstanceLock();
if (!gotSingleLock) {
  app.quit();
} else {
  app.on('second-instance', () => {
    focusMainWindow();
  });

  app.on('web-contents-created', (_evt, contents) => {
    try {
      contents.session?.setSpellCheckerEnabled?.(false);
    } catch (_) {}
  });

  app.whenReady().then(async () => {
    try {
      session.defaultSession?.setSpellCheckerEnabled?.(false);
    } catch (_) {}
    const started = await startStaticServer();
    staticServer = started.server;
    serverOrigin = started.origin;
    registerIpcHandlers();
    createWindow();

    app.on('activate', () => {
      if (BrowserWindow.getAllWindows().length === 0) createWindow();
    });
  });
}

app.on('will-quit', () => {
  clearMemoryKeyCache();
  for (const tempPdf of createdTempPdfPaths) {
    try {
      if (fs.existsSync(tempPdf)) fs.unlinkSync(tempPdf);
    } catch (_) {}
  }
  createdTempPdfPaths.clear();
  if (staticServer) {
    try { staticServer.close(); } catch (_) {}
  }
});

app.on('window-all-closed', () => {
  if (process.platform !== 'darwin') app.quit();
});
