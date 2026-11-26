import { MAX_FIRESTORE_PHOTO_DATA_URL_LEN, MAX_PDF_BYTES } from './models.js';
import { LIVE_FIREBASE_PROJECT_ID, sanitizeErrorMessage } from './inputValidator.js';

export const FIREBASE_CONFIG = {
  apiKey: 'AIzaSyD4E-_r5y3uZKh4i06a-KpNG2aOklkLNX4',
  authDomain: 'gen-lang-client-0831329296.firebaseapp.com',
  projectId: LIVE_FIREBASE_PROJECT_ID,
  storageBucket: 'gen-lang-client-0831329296.firebasestorage.app',
  messagingSenderId: '387085422488',
  appId: '1:387085422488:web:28d5e9651e2145741765ed'
};

export const FIRESTORE_DATABASE_ID = 'ai-studio-golddeskgoldappr-5bb19d5b-2478-40d2-a90e-149654a15910';
export const DRIVE_FILE_SCOPE = 'https://www.googleapis.com/auth/drive.file';
export const DRIVE_FOLDER_NAME = 'GoldDesk Photos';
export const DRIVE_TOKEN_TTL_MS = 45 * 60 * 1000;

const SDK_BASE = 'https://www.gstatic.com/firebasejs/11.4.0';

let sdkPromise = null;
let cachedDriveToken = null;
let cachedDriveTokenExpiresAt = 0;
let volatileTokens = {
  googleDriveAccessToken: '',
  oneDriveAccessToken: '',
  dropboxAccessToken: '',
  expiresAt: 0
};

export function getCachedDriveToken() {
  if (cachedDriveToken && Date.now() < cachedDriveTokenExpiresAt) {
    return cachedDriveToken;
  }
  cachedDriveToken = null;
  cachedDriveTokenExpiresAt = 0;
  return null;
}

export function getCachedDriveTokenInfo() {
  const token = getCachedDriveToken();
  return token
    ? { token, expiresAt: cachedDriveTokenExpiresAt }
    : { token: '', expiresAt: 0 };
}

export function getCachedDriveTokenExpiresAt() {
  return getCachedDriveToken() ? cachedDriveTokenExpiresAt : 0;
}

export function isCachedDriveTokenExpiringSoon(bufferMs = 5 * 60 * 1000) {
  const token = getCachedDriveToken();
  if (!token || !cachedDriveTokenExpiresAt) return true;
  return Date.now() >= cachedDriveTokenExpiresAt - Math.max(30 * 1000, Number(bufferMs) || 5 * 60 * 1000);
}

export function setCachedDriveToken(token, ttlMs = DRIVE_TOKEN_TTL_MS) {
  if (token && String(token).trim()) {
    const cleanTtl = Math.max(60 * 1000, Math.min(59 * 60 * 1000, Number(ttlMs) || DRIVE_TOKEN_TTL_MS));
    cachedDriveToken = String(token).trim();
    cachedDriveTokenExpiresAt = Date.now() + cleanTtl;
  } else {
    cachedDriveToken = null;
    cachedDriveTokenExpiresAt = 0;
  }
}

export function restoreCachedDriveToken(token, expiresAt) {
  const cleanToken = String(token || '').trim();
  const exp = Number(expiresAt) || 0;
  if (cleanToken && exp > Date.now() + 30 * 1000) {
    cachedDriveToken = cleanToken;
    cachedDriveTokenExpiresAt = exp;
    return true;
  }
  return false;
}

export function getVolatileCloudTokens() {
  if (volatileTokens.expiresAt && Date.now() < volatileTokens.expiresAt) {
    return {
      googleDriveAccessToken: volatileTokens.googleDriveAccessToken,
      oneDriveAccessToken: volatileTokens.oneDriveAccessToken,
      dropboxAccessToken: volatileTokens.dropboxAccessToken
    };
  }
  volatileTokens = {
    googleDriveAccessToken: '',
    oneDriveAccessToken: '',
    dropboxAccessToken: '',
    expiresAt: 0
  };
  return {
    googleDriveAccessToken: '',
    oneDriveAccessToken: '',
    dropboxAccessToken: ''
  };
}

export function setVolatileCloudTokens({ googleDriveAccessToken = '', oneDriveAccessToken = '', dropboxAccessToken = '' } = {}) {
  const g = String(googleDriveAccessToken || '').trim();
  const o = String(oneDriveAccessToken || '').trim();
  const d = String(dropboxAccessToken || '').trim();
  // Only update manual fallback tokens; never wipe an active OAuth cachedDriveToken when manual fields are blank.
  volatileTokens = {
    googleDriveAccessToken: g,
    oneDriveAccessToken: o,
    dropboxAccessToken: d,
    expiresAt: (g || o || d) ? Date.now() + DRIVE_TOKEN_TTL_MS : 0
  };
}

export function clearVolatileCloudTokens() {
  setCachedDriveToken(null);
  volatileTokens = {
    googleDriveAccessToken: '',
    oneDriveAccessToken: '',
    dropboxAccessToken: '',
    expiresAt: 0
  };
}

export async function initFirebase() {
  if (sdkPromise) return sdkPromise;
  sdkPromise = (async () => {
    const [appMod, authMod, fsMod] = await Promise.all([
      import(`${SDK_BASE}/firebase-app.js`),
      import(`${SDK_BASE}/firebase-auth.js`),
      import(`${SDK_BASE}/firebase-firestore.js`)
    ]);

    const app = appMod.getApps().length
      ? appMod.getApps()[0]
      : appMod.initializeApp(FIREBASE_CONFIG);

    const auth = authMod.getAuth(app);
    try {
      await authMod.setPersistence(auth, authMod.browserLocalPersistence);
    } catch (_) {}

    let db;
    try {
      db = fsMod.initializeFirestore(
        app,
        {
          localCache: fsMod.persistentLocalCache(),
          experimentalAutoDetectLongPolling: true
        },
        FIRESTORE_DATABASE_ID
      );
    } catch (_) {
      db = fsMod.getFirestore(app, FIRESTORE_DATABASE_ID);
    }

    return { app, auth, db, authMod, fsMod };
  })();

  try {
    return await sdkPromise;
  } catch (err) {
    sdkPromise = null;
    throw err;
  }
}

export async function signInWithGooglePopup(includeDriveScope = false, forceSelectAccount = false) {
  const sdk = await initFirebase();
  if (typeof window !== 'undefined' && window.electronAPI?.signInWithGoogle) {
    const res = await window.electronAPI.signInWithGoogle({
      includeDriveScope,
      forceConsent: false,
      forceSelectAccount
    });
    if (!res?.ok) {
      const err = new Error(res?.error || 'Google Sign-In failed.');
      err.cancelled = Boolean(res?.cancelled);
      err.superseded = Boolean(res?.superseded);
      throw err;
    }
    const credential = sdk.authMod.GoogleAuthProvider.credential(
      res.idToken || null,
      res.accessToken || null
    );
    const result = await sdk.authMod.signInWithCredential(sdk.auth, credential);
    if (res.accessToken && includeDriveScope) {
      const ttlMs = res.expiresIn > 120 ? (res.expiresIn - 60) * 1000 : DRIVE_TOKEN_TTL_MS;
      setCachedDriveToken(res.accessToken, ttlMs);
    }
    return {
      user: result.user,
      accessToken: res.accessToken || ''
    };
  }

  const provider = new sdk.authMod.GoogleAuthProvider();
  provider.setCustomParameters({ prompt: 'select_account' });
  if (includeDriveScope) {
    provider.addScope(DRIVE_FILE_SCOPE);
  }
  const result = await sdk.authMod.signInWithPopup(sdk.auth, provider);
  const credential = sdk.authMod.GoogleAuthProvider.credentialFromResult(result);
  if (credential?.accessToken && includeDriveScope) {
    setCachedDriveToken(credential.accessToken);
  }
  return {
    user: result.user,
    accessToken: credential?.accessToken || ''
  };
}

export async function authorizeGoogleDrivePopup(
  preferredEmail = '',
  forceSelectAccount = false,
  { forceConsent = false, uid = '' } = {}
) {
  const sdk = await initFirebase();
  const effectiveHint = forceSelectAccount ? '' : String(preferredEmail || '').trim();
  const effectiveUid = String(uid || sdk.auth?.currentUser?.uid || '').trim();

  if (typeof window !== 'undefined' && typeof window.electronAPI?.driveConnectOffline === 'function') {
    const res = await window.electronAPI.driveConnectOffline({
      uid: effectiveUid,
      loginHint: effectiveHint,
      forceSelectAccount,
      forceConsent: forceConsent !== false
    });
    if (!res?.ok) {
      const err = new Error(res?.error || 'Google Drive offline authorization failed.');
      err.cancelled = Boolean(res?.cancelled);
      err.superseded = Boolean(res?.superseded);
      err.notConfigured = Boolean(res?.notConfigured);
      err.invalidClient = Boolean(res?.invalidClient);
      err.interactionRequired = Boolean(res?.interactionRequired);
      throw err;
    }
    const token = String(res.accessToken || '').trim();
    if (token) {
      const ttlMs = res.expiresIn > 120 ? (res.expiresIn - 60) * 1000 : DRIVE_TOKEN_TTL_MS;
      setCachedDriveToken(token, ttlMs);
    }
    return {
      user: sdk.auth.currentUser,
      accessToken: token,
      hasRefreshToken: Boolean(res.hasRefreshToken),
      expiresAt: getCachedDriveTokenExpiresAt(),
      offlineEmail: String(res.email || ''),
      offlineName: String(res.name || '')
    };
  }

  if (typeof window !== 'undefined' && window.electronAPI?.signInWithGoogle) {
    const res = await window.electronAPI.signInWithGoogle({
      includeDriveScope: true,
      forceConsent: Boolean(forceConsent),
      forceSelectAccount,
      loginHint: effectiveHint
    });
    if (!res?.ok) {
      const err = new Error(res?.error || 'Google Drive authorization failed.');
      err.cancelled = Boolean(res?.cancelled);
      err.superseded = Boolean(res?.superseded);
      err.interactionRequired = Boolean(res?.interactionRequired);
      throw err;
    }
    const token = res.accessToken || '';
    if (!sdk.auth.currentUser && (res.idToken || token)) {
      const credential = sdk.authMod.GoogleAuthProvider.credential(
        res.idToken || null,
        token || null
      );
      await sdk.authMod.signInWithCredential(sdk.auth, credential);
    }
    if (token) {
      const ttlMs = res.expiresIn > 120 ? (res.expiresIn - 60) * 1000 : DRIVE_TOKEN_TTL_MS;
      setCachedDriveToken(token, ttlMs);
    }
    return { user: sdk.auth.currentUser, accessToken: token };
  }

  const provider = new sdk.authMod.GoogleAuthProvider();
  provider.addScope(DRIVE_FILE_SCOPE);
  provider.setCustomParameters({
    prompt: forceConsent ? 'consent select_account' : 'select_account',
    ...(effectiveHint ? { login_hint: effectiveHint } : {})
  });
  const result = await sdk.authMod.signInWithPopup(sdk.auth, provider);
  const credential = sdk.authMod.GoogleAuthProvider.credentialFromResult(result);
  const token = credential?.accessToken || '';
  if (token) setCachedDriveToken(token);
  return { user: result.user, accessToken: token };
}

let inFlightDriveRefresh = null;

export async function refreshDriveToken({
  loginHint = '',
  uid = '',
  forceRefresh = false,
  allowSystemSilent = false,
  allowInteractive = false
} = {}) {
  const hint = String(loginHint || '').trim();
  const cleanUid = String(uid || '').trim();
  if (inFlightDriveRefresh) {
    const sameOrHigher =
      (!allowSystemSilent || inFlightDriveRefresh.allowSystemSilent) &&
      (!allowInteractive || inFlightDriveRefresh.allowInteractive);
    if (sameOrHigher && !forceRefresh) {
      return inFlightDriveRefresh.promise;
    }
    try {
      const prev = await inFlightDriveRefresh.promise;
      if (!forceRefresh && prev?.ok && prev.accessToken) return prev;
    } catch (_) {}
  }

  const run = async () => {
    const cacheFromRes = (res) => {
      const token = String(res?.accessToken || '').trim();
      if (!token) return '';
      const ttlMs = res.expiresIn > 120 ? (res.expiresIn - 60) * 1000 : DRIVE_TOKEN_TTL_MS;
      setCachedDriveToken(token, ttlMs);
      return token;
    };

    if (typeof window !== 'undefined' && typeof window.electronAPI?.driveRefreshOffline === 'function') {
      try {
        const offRes = await window.electronAPI.driveRefreshOffline({
          force: Boolean(forceRefresh),
          uid: cleanUid
        });
        if (offRes?.ok && offRes.accessToken) {
          const token = cacheFromRes(offRes);
          if (token) {
            return {
              ok: true,
              accessToken: token,
              expiresAt: getCachedDriveTokenExpiresAt(),
              hasRefreshToken: Boolean(offRes.hasRefreshToken),
              offlineReady: true,
              accountEmail: String(offRes.accountEmail || '')
            };
          }
        }
        if (offRes?.transient) {
          return {
            ok: false,
            transient: true,
            revoked: false,
            hasRefreshToken: Boolean(offRes.hasRefreshToken),
            interactionRequired: false,
            error: String(offRes.error || '')
          };
        }
        if (offRes?.revoked || offRes?.invalidClient) {
          setCachedDriveToken(null);
          if (!allowInteractive) {
            return {
              ok: false,
              revoked: Boolean(offRes.revoked),
              invalidClient: Boolean(offRes.invalidClient),
              hasRefreshToken: false,
              interactionRequired: true,
              error: String(offRes.error || '')
            };
          }
        } else if (!allowInteractive) {
          return {
            ok: false,
            notConfigured: Boolean(offRes?.notConfigured),
            hasRefreshToken: Boolean(offRes?.hasRefreshToken),
            interactionRequired: true,
            error: String(offRes?.error || '')
          };
        }
      } catch (_) {}
    }

    if (typeof window !== 'undefined' && typeof window.electronAPI?.refreshDriveTokenSilent === 'function') {
      try {
        const silentRes = await window.electronAPI.refreshDriveTokenSilent({ loginHint: hint });
        if (silentRes?.ok && silentRes.accessToken) {
          const token = cacheFromRes(silentRes);
          if (token) return { ok: true, accessToken: token };
        }
      } catch (_) {}
    }

    if (allowSystemSilent && hint && typeof window !== 'undefined' && typeof window.electronAPI?.signInWithGoogle === 'function') {
      try {
        const browserSilentRes = await window.electronAPI.signInWithGoogle({
          includeDriveScope: true,
          forceConsent: false,
          forceSelectAccount: false,
          silentPrompt: true,
          loginHint: hint
        });
        if (browserSilentRes?.ok && browserSilentRes.accessToken) {
          const token = cacheFromRes(browserSilentRes);
          if (token) return { ok: true, accessToken: token };
        }
        if (browserSilentRes?.superseded || (browserSilentRes?.cancelled && !browserSilentRes?.interactionRequired)) {
          return {
            ok: false,
            cancelled: Boolean(browserSilentRes?.cancelled),
            superseded: Boolean(browserSilentRes?.superseded),
            error: browserSilentRes?.error || ''
          };
        }
      } catch (_) {}
    }

    if (allowInteractive) {
      try {
        const pop = await authorizeGoogleDrivePopup(hint, false, { forceConsent: true, uid: cleanUid });
        if (pop?.accessToken) {
          return { ok: true, accessToken: pop.accessToken, hasRefreshToken: Boolean(pop.hasRefreshToken) };
        }
      } catch (err) {
        return {
          ok: false,
          cancelled: Boolean(err?.cancelled),
          superseded: Boolean(err?.superseded),
          notConfigured: Boolean(err?.notConfigured),
          invalidClient: Boolean(err?.invalidClient),
          error: sanitizeErrorMessage(err, 'Google Drive authorization failed.')
        };
      }
    }

    return { ok: false, interactionRequired: true };
  };

  const entry = {
    allowSystemSilent: Boolean(allowSystemSilent),
    allowInteractive: Boolean(allowInteractive),
    promise: null
  };
  entry.promise = run().finally(() => {
    if (inFlightDriveRefresh === entry) {
      inFlightDriveRefresh = null;
    }
  });
  inFlightDriveRefresh = entry;
  return entry.promise;
}

export async function signOutFirebase() {
  clearVolatileCloudTokens();
  const sdk = await initFirebase();
  await sdk.authMod.signOut(sdk.auth);
}

// --- Google Drive / OneDrive / Dropbox REST helpers ---

export async function fetchDriveUserInfo(accessToken) {
  try {
    const resp = await fetch('https://www.googleapis.com/drive/v3/about?fields=user', {
      headers: { Authorization: `Bearer ${accessToken}` }
    });
    if (!resp.ok) {
      if (resp.status === 401) {
        setCachedDriveToken(null);
      }
      const hint = resp.status === 403
        ? `Google Drive API permission denied (HTTP 403). Ensure Drive API is enabled on project ${LIVE_FIREBASE_PROJECT_ID} and this account is authorized.`
        : `Drive verification failed (HTTP ${resp.status})`;
      return { ok: false, status: resp.status, error: hint, name: '', email: '' };
    }
    const obj = await resp.json();
    const u = obj.user || {};
    return {
      ok: true,
      status: resp.status,
      name: (u.displayName || '').trim() || 'Google Drive',
      email: (u.emailAddress || '').trim(),
      error: ''
    };
  } catch (err) {
    return {
      ok: false,
      status: 0,
      error: sanitizeErrorMessage(err, 'Network error contacting Google Drive.'),
      name: '',
      email: ''
    };
  }
}

export async function findOrCreateDriveFolder(accessToken) {
  try {
    const query = encodeURIComponent(
      `name = '${DRIVE_FOLDER_NAME}' and mimeType = 'application/vnd.google-apps.folder' and trashed = false`
    );
    const listResp = await fetch(
      `https://www.googleapis.com/drive/v3/files?q=${query}&fields=files(id,name)&pageSize=1`,
      { headers: { Authorization: `Bearer ${accessToken}` } }
    );
    if (listResp.status === 401) {
      setCachedDriveToken(null);
      return '';
    }
    if (listResp.status === 403) {
      return '';
    }
    if (listResp.ok) {
      const listJson = await listResp.json();
      const firstId = listJson?.files?.[0]?.id;
      if (firstId) return firstId;
    }

    const createResp = await fetch('https://www.googleapis.com/drive/v3/files?fields=id', {
      method: 'POST',
      headers: {
        Authorization: `Bearer ${accessToken}`,
        'Content-Type': 'application/json; charset=utf-8'
      },
      body: JSON.stringify({
        name: DRIVE_FOLDER_NAME,
        mimeType: 'application/vnd.google-apps.folder'
      })
    });
    if (createResp.status === 401) {
      setCachedDriveToken(null);
      return '';
    }
    if (!createResp.ok) return '';
    const created = await createResp.json();
    return created?.id || '';
  } catch (_) {
    return '';
  }
}

export function extractDriveFileId(cloudUrl) {
  const s = String(cloudUrl || '').trim();
  if (!s) return '';
  const pathMatch = s.match(/\/d\/([a-zA-Z0-9_-]+)/);
  if (pathMatch?.[1]) return pathMatch[1];
  const queryMatch = s.match(/[?&]id=([a-zA-Z0-9_-]+)/);
  return queryMatch?.[1] || '';
}

export async function downloadDriveFileDataUrl(accessToken, fileId, mimeType = 'image/jpeg') {
  try {
    if (!accessToken || !fileId) return { dataUrl: '', status: 0 };
    const resp = await fetch(
      `https://www.googleapis.com/drive/v3/files/${encodeURIComponent(fileId)}?alt=media`,
      { headers: { Authorization: `Bearer ${accessToken}` } }
    );
    if (!resp.ok) {
      if (resp.status === 401 || resp.status === 403) {
        clearVolatileCloudTokens();
      }
      return { dataUrl: '', status: resp.status };
    }
    const buf = await resp.arrayBuffer();
    const typedBlob = new Blob([buf], { type: mimeType || 'image/jpeg' });
    const dataUrl = await new Promise((resolve, reject) => {
      const reader = new FileReader();
      reader.onload = () => resolve(String(reader.result || ''));
      reader.onerror = () => reject(new Error('Failed converting Drive media'));
      reader.readAsDataURL(typedBlob);
    });
    return { dataUrl, status: resp.status };
  } catch (_) {
    return { dataUrl: '', status: 0 };
  }
}

export async function uploadDataUrlToDrive(accessToken, fileName, dataUrl, folderId = '', mimeType = 'image/jpeg') {
  try {
    const resolvedMimeType = String(mimeType || 'image/jpeg').trim() || 'image/jpeg';
    const b64 = String(dataUrl || '').split('base64,')[1];
    if (!b64) return { link: null, status: 0 };
    const binStr = atob(b64);
    const bytes = new Uint8Array(binStr.length);
    for (let i = 0; i < binStr.length; i++) bytes[i] = binStr.charCodeAt(i);

    const metadata = {
      name: fileName,
      mimeType: resolvedMimeType,
      ...(folderId ? { parents: [folderId] } : {})
    };
    const boundary = 'golddesk_drive_boundary_' + Math.random().toString(36).slice(2);
    const encoder = new TextEncoder();
    const part1 = encoder.encode(
      `--${boundary}\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n${JSON.stringify(metadata)}\r\n` +
      `--${boundary}\r\nContent-Type: ${resolvedMimeType}\r\n\r\n`
    );
    const part2 = encoder.encode(`\r\n--${boundary}--`);
    const body = new Uint8Array(part1.length + bytes.length + part2.length);
    body.set(part1, 0);
    body.set(bytes, part1.length);
    body.set(part2, part1.length + bytes.length);

    const resp = await fetch(
      'https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id,name,webViewLink',
      {
        method: 'POST',
        headers: {
          Authorization: `Bearer ${accessToken}`,
          'Content-Type': `multipart/related; boundary=${boundary}`
        },
        body
      }
    );
    if (!resp.ok) {
      if (resp.status === 401 || resp.status === 403) {
        clearVolatileCloudTokens();
      }
      return { link: null, status: resp.status };
    }
    const json = await resp.json();
    const link = json.webViewLink || (json.id ? `https://drive.google.com/file/d/${json.id}/view` : null);
    return { link, status: resp.status };
  } catch (_) {
    return { link: null, status: 0 };
  }
}

export async function testExternalCloudToken(provider, accessToken) {
  if (!accessToken || !accessToken.trim()) {
    return { ok: false, message: 'Enter an access token first.' };
  }
  try {
    let resp;
    if (provider === 'onedrive') {
      resp = await fetch('https://graph.microsoft.com/v1.0/me', {
        headers: { Authorization: `Bearer ${accessToken.trim()}` }
      });
    } else {
      resp = await fetch('https://api.dropboxapi.com/2/users/get_current_account', {
        method: 'POST',
        headers: {
          Authorization: `Bearer ${accessToken.trim()}`,
          'Content-Type': 'application/json'
        },
        body: 'null'
      });
    }
    if (!resp.ok) {
      if (resp.status === 401 || resp.status === 403) {
        clearVolatileCloudTokens();
      }
      return { ok: false, message: `Connection failed (HTTP ${resp.status})` };
    }
    const obj = await resp.json().catch(() => ({}));
    const userName = provider === 'onedrive'
      ? (obj.displayName || obj.userPrincipalName || 'OneDrive')
      : (obj?.name?.display_name || 'Dropbox');
    return { ok: true, message: `Connected (${userName})` };
  } catch (err) {
    return {
      ok: false,
      message: sanitizeErrorMessage(err, 'Network error testing cloud connection.')
    };
  }
}

// --- Image / PDF File Helpers matching Android compressImageUriToJpeg & MAX_PDF_BYTES ---

export async function processUploadedMediaFile(file, type) {
  const name = file.name || `${type}.bin`;
  const isPdf = file.type === 'application/pdf' || name.toLowerCase().endsWith('.pdf');
  if (isPdf) {
    if (file.size > MAX_PDF_BYTES) {
      throw new Error('KYC PDF exceeds 5 MB limit');
    }
    const dataUrl = await new Promise((resolve, reject) => {
      const reader = new FileReader();
      reader.onload = () => resolve(String(reader.result || ''));
      reader.onerror = () => reject(new Error('Failed reading PDF file'));
      reader.readAsDataURL(file);
    });
    return { mimeType: 'application/pdf', dataUrl, filename: name };
  }

  const maxDim = type === 'customer_photo' ? 1200 : 1600;
  const imgUrl = URL.createObjectURL(file);
  try {
    const img = await new Promise((resolve, reject) => {
      const i = new Image();
      i.onload = () => resolve(i);
      i.onerror = () => reject(new Error('Unsupported image format'));
      i.src = imgUrl;
    });
    const ratio = Math.min(1, maxDim / Math.max(img.width, img.height, 1));
    const w = Math.max(1, Math.round(img.width * ratio));
    const h = Math.max(1, Math.round(img.height * ratio));
    const canvas = document.createElement('canvas');
    canvas.width = w;
    canvas.height = h;
    const ctx = canvas.getContext('2d');
    ctx.fillStyle = '#FFFFFF';
    ctx.fillRect(0, 0, w, h);
    ctx.drawImage(img, 0, 0, w, h);
    let dataUrl = canvas.toDataURL('image/jpeg', 0.85);
    if (dataUrl.length > MAX_FIRESTORE_PHOTO_DATA_URL_LEN) {
      const r2 = Math.min(1, 1024 / Math.max(w, h));
      const c2 = document.createElement('canvas');
      c2.width = Math.max(1, Math.round(w * r2));
      c2.height = Math.max(1, Math.round(h * r2));
      const ctx2 = c2.getContext('2d');
      ctx2.fillStyle = '#FFFFFF';
      ctx2.fillRect(0, 0, c2.width, c2.height);
      ctx2.drawImage(canvas, 0, 0, c2.width, c2.height);
      dataUrl = c2.toDataURL('image/jpeg', 0.72);
    }
    return {
      mimeType: 'image/jpeg',
      dataUrl,
      filename: name.replace(/\.[^.]+$/, '') + '.jpg'
    };
  } finally {
    URL.revokeObjectURL(imgUrl);
  }
}
