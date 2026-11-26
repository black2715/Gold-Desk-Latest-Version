const crypto = require('crypto');
const https = require('https');

const GOOGLE_AUTH_ENDPOINT = 'https://accounts.google.com/o/oauth2/v2/auth';
const GOOGLE_TOKEN_ENDPOINT = 'https://oauth2.googleapis.com/token';
const GOOGLE_REVOKE_ENDPOINT = 'https://oauth2.googleapis.com/revoke';
const GOOGLE_DRIVE_ABOUT_ENDPOINT = 'https://www.googleapis.com/drive/v3/about?fields=user(displayName,emailAddress)';
const DRIVE_FILE_SCOPE = 'https://www.googleapis.com/auth/drive.file';
const DEFAULT_OFFLINE_SCOPES = `openid email profile ${DRIVE_FILE_SCOPE}`;
const PROACTIVE_REFRESH_BUFFER_MS = 5 * 60 * 1000;

function generatePkcePair() {
  const codeVerifier = crypto.randomBytes(64).toString('base64url');
  const codeChallenge = crypto.createHash('sha256').update(codeVerifier).digest('base64url');
  return {
    codeVerifier,
    codeChallenge,
    codeChallengeMethod: 'S256'
  };
}

function generateOAuthState() {
  return crypto.randomBytes(24).toString('hex');
}

function isValidDesktopClientId(clientId) {
  const clean = String(clientId || '').trim();
  return /^[a-z0-9][a-z0-9-]{4,120}\.apps\.googleusercontent\.com$/i.test(clean);
}

function maskClientId(clientId) {
  const clean = String(clientId || '').trim();
  if (!clean) return '';
  const suffix = '.apps.googleusercontent.com';
  const core = clean.endsWith(suffix) ? clean.slice(0, -suffix.length) : clean;
  if (core.length <= 12) return `${core.slice(0, 4)}…${clean.endsWith(suffix) ? suffix : ''}`;
  return `${core.slice(0, 10)}…${core.slice(-6)}${clean.endsWith(suffix) ? suffix : ''}`;
}

function buildDesktopAuthUrl({
  clientId,
  redirectUri,
  state,
  codeChallenge,
  loginHint = '',
  forceSelectAccount = false,
  forceConsent = true,
  scopes = DEFAULT_OFFLINE_SCOPES
}) {
  const cleanClientId = String(clientId || '').trim();
  if (!isValidDesktopClientId(cleanClientId)) {
    throw new Error('Invalid Google Desktop OAuth Client ID.');
  }
  const cleanRedirect = String(redirectUri || '').trim();
  if (!cleanRedirect) {
    throw new Error('Missing loopback redirect URI.');
  }

  let prompt = '';
  if (forceConsent && forceSelectAccount) {
    prompt = 'consent select_account';
  } else if (forceConsent) {
    prompt = 'consent';
  } else if (forceSelectAccount) {
    prompt = 'select_account';
  }

  const params = new URLSearchParams({
    client_id: cleanClientId,
    redirect_uri: cleanRedirect,
    response_type: 'code',
    scope: scopes || DEFAULT_OFFLINE_SCOPES,
    access_type: 'offline',
    include_granted_scopes: 'true',
    state: String(state || ''),
    code_challenge: String(codeChallenge || ''),
    code_challenge_method: 'S256'
  });

  if (prompt) {
    params.set('prompt', prompt);
  }
  const hint = forceSelectAccount ? '' : String(loginHint || '').trim().slice(0, 160);
  if (hint) {
    params.set('login_hint', hint);
  }
  return `${GOOGLE_AUTH_ENDPOINT}?${params.toString()}`;
}

function defaultHttpsPostForm(urlString, formParams, { timeoutMs = 15000 } = {}) {
  return new Promise((resolve, reject) => {
    let parsed;
    try {
      parsed = new URL(urlString);
    } catch (err) {
      reject(err);
      return;
    }
    const body = new URLSearchParams(formParams).toString();
    const req = https.request(
      {
        protocol: parsed.protocol,
        hostname: parsed.hostname,
        port: parsed.port || 443,
        path: parsed.pathname + parsed.search,
        method: 'POST',
        headers: {
          'Content-Type': 'application/x-www-form-urlencoded; charset=utf-8',
          'Content-Length': Buffer.byteLength(body, 'utf8'),
          Accept: 'application/json'
        }
      },
      (res) => {
        let chunks = '';
        let total = 0;
        res.on('data', (chunk) => {
          total += chunk.length;
          if (total <= 512 * 1024) {
            chunks += chunk.toString('utf8');
          }
        });
        res.on('end', () => {
          let json = null;
          try {
            json = chunks ? JSON.parse(chunks) : {};
          } catch (_) {
            json = { raw: chunks.slice(0, 400) };
          }
          resolve({
            status: Number(res.statusCode) || 0,
            json
          });
        });
      }
    );
    req.setTimeout(timeoutMs, () => {
      const err = new Error('OAuth request timed out.');
      err.code = 'ETIMEDOUT';
      req.destroy(err);
    });
    req.on('error', (err) => reject(err));
    req.write(body);
    req.end();
  });
}

function defaultHttpsGetJson(urlString, bearerToken, { timeoutMs = 12000 } = {}) {
  return new Promise((resolve, reject) => {
    let parsed;
    try {
      parsed = new URL(urlString);
    } catch (err) {
      reject(err);
      return;
    }
    const req = https.request(
      {
        protocol: parsed.protocol,
        hostname: parsed.hostname,
        port: parsed.port || 443,
        path: parsed.pathname + parsed.search,
        method: 'GET',
        headers: {
          Authorization: `Bearer ${bearerToken}`,
          Accept: 'application/json'
        }
      },
      (res) => {
        let chunks = '';
        let total = 0;
        res.on('data', (chunk) => {
          total += chunk.length;
          if (total <= 256 * 1024) {
            chunks += chunk.toString('utf8');
          }
        });
        res.on('end', () => {
          let json = null;
          try {
            json = chunks ? JSON.parse(chunks) : {};
          } catch (_) {
            json = {};
          }
          resolve({ status: Number(res.statusCode) || 0, json });
        });
      }
    );
    req.setTimeout(timeoutMs, () => {
      const err = new Error('Profile request timed out.');
      err.code = 'ETIMEDOUT';
      req.destroy(err);
    });
    req.on('error', (err) => reject(err));
    req.end();
  });
}

function classifyOAuthTokenError(status, json, fallbackMsg = 'Google OAuth token request failed.') {
  const errorCode = String(json?.error || '').trim().toLowerCase();
  const desc = String(json?.error_description || '').trim();
  const isInvalidClient = errorCode === 'invalid_client' || errorCode === 'unauthorized_client';
  const isRevoked =
    errorCode === 'invalid_grant' ||
    errorCode === 'invalid_token' ||
    (status === 400 && /revoked|expired|invalid_grant/i.test(`${errorCode} ${desc}`));

  if (isInvalidClient) {
    return {
      ok: false,
      invalidClient: true,
      revoked: false,
      transient: false,
      interactionRequired: true,
      errorCode,
      error: 'Google Desktop OAuth Client ID or Client Secret was rejected by Google. Check Settings → Desktop OAuth Configuration.'
    };
  }
  if (isRevoked) {
    return {
      ok: false,
      invalidClient: false,
      revoked: true,
      transient: false,
      interactionRequired: true,
      errorCode: errorCode || 'invalid_grant',
      error: 'Google Drive authorization expired or was revoked. Click Reconnect Google Drive once to re-authorize.'
    };
  }
  if (status >= 500 || status === 429 || status === 0) {
    return {
      ok: false,
      invalidClient: false,
      revoked: false,
      transient: true,
      interactionRequired: false,
      errorCode,
      error: 'Temporary Google server error while refreshing Drive session. Saved login kept; will retry automatically.'
    };
  }
  return {
    ok: false,
    invalidClient: false,
    revoked: false,
    transient: false,
    interactionRequired: true,
    errorCode,
    error: desc ? `${fallbackMsg} (${errorCode || status})` : fallbackMsg
  };
}

async function exchangeAuthCodeForTokens(
  { clientId, clientSecret, code, codeVerifier, redirectUri },
  { postFormFn = defaultHttpsPostForm } = {}
) {
  const cleanId = String(clientId || '').trim();
  const cleanSecret = String(clientSecret || '').trim();
  const cleanCode = String(code || '').trim();
  const cleanVerifier = String(codeVerifier || '').trim();
  const cleanRedirect = String(redirectUri || '').trim();

  if (!isValidDesktopClientId(cleanId) || !cleanSecret) {
    return {
      ok: false,
      invalidClient: true,
      interactionRequired: true,
      error: 'Desktop OAuth Client ID and Client Secret are required.'
    };
  }
  if (!cleanCode || !cleanVerifier || !cleanRedirect) {
    return {
      ok: false,
      interactionRequired: true,
      error: 'Incomplete Google authorization response.'
    };
  }

  try {
    const res = await postFormFn(GOOGLE_TOKEN_ENDPOINT, {
      client_id: cleanId,
      client_secret: cleanSecret,
      code: cleanCode,
      code_verifier: cleanVerifier,
      redirect_uri: cleanRedirect,
      grant_type: 'authorization_code'
    });
    const status = Number(res?.status) || 0;
    const json = res?.json || {};
    if (status >= 200 && status < 300 && json.access_token) {
      return {
        ok: true,
        accessToken: String(json.access_token).trim(),
        refreshToken: String(json.refresh_token || '').trim(),
        expiresIn: Number(json.expires_in) || 3600,
        idToken: String(json.id_token || '').trim(),
        scope: String(json.scope || '').trim()
      };
    }
    return classifyOAuthTokenError(status, json, 'Failed exchanging Google authorization code.');
  } catch (_) {
    return {
      ok: false,
      transient: true,
      interactionRequired: false,
      error: 'Network error communicating with Google OAuth. Check your internet connection.'
    };
  }
}

async function refreshAccessTokenWithRefreshToken(
  { clientId, clientSecret, refreshToken },
  { postFormFn = defaultHttpsPostForm } = {}
) {
  const cleanId = String(clientId || '').trim();
  const cleanSecret = String(clientSecret || '').trim();
  const cleanRefresh = String(refreshToken || '').trim();

  if (!isValidDesktopClientId(cleanId) || !cleanSecret) {
    return {
      ok: false,
      notConfigured: true,
      interactionRequired: true,
      error: 'Google Desktop OAuth Client ID and Client Secret are not configured.'
    };
  }
  if (!cleanRefresh) {
    return {
      ok: false,
      interactionRequired: true,
      error: 'No offline refresh token saved yet. Connect Google Drive once.'
    };
  }

  try {
    const res = await postFormFn(GOOGLE_TOKEN_ENDPOINT, {
      client_id: cleanId,
      client_secret: cleanSecret,
      refresh_token: cleanRefresh,
      grant_type: 'refresh_token'
    });
    const status = Number(res?.status) || 0;
    const json = res?.json || {};
    if (status >= 200 && status < 300 && json.access_token) {
      return {
        ok: true,
        accessToken: String(json.access_token).trim(),
        refreshToken: String(json.refresh_token || '').trim() || cleanRefresh,
        expiresIn: Number(json.expires_in) || 3600,
        scope: String(json.scope || '').trim()
      };
    }
    return classifyOAuthTokenError(status, json, 'Failed renewing Google Drive session.');
  } catch (_) {
    return {
      ok: false,
      transient: true,
      revoked: false,
      interactionRequired: false,
      error: 'Network error while renewing Google Drive session — saved credentials preserved.'
    };
  }
}

async function revokeGoogleToken(token, { postFormFn = defaultHttpsPostForm } = {}) {
  const cleanToken = String(token || '').trim();
  if (!cleanToken) return { ok: true };
  try {
    const res = await postFormFn(GOOGLE_REVOKE_ENDPOINT, { token: cleanToken });
    return { ok: Number(res?.status) >= 200 && Number(res?.status) < 300 };
  } catch (_) {
    return { ok: false, transient: true };
  }
}

async function fetchDriveAccountProfile(accessToken, { getJsonFn = defaultHttpsGetJson } = {}) {
  const clean = String(accessToken || '').trim();
  if (!clean) return { ok: false, name: '', email: '' };
  try {
    const res = await getJsonFn(GOOGLE_DRIVE_ABOUT_ENDPOINT, clean);
    if (res?.status >= 200 && res?.status < 300 && res?.json?.user) {
      return {
        ok: true,
        name: String(res.json.user.displayName || '').trim(),
        email: String(res.json.user.emailAddress || '').trim()
      };
    }
  } catch (_) {}
  return { ok: false, name: '', email: '' };
}

function isTokenExpiringSoon(expiresAt, bufferMs = PROACTIVE_REFRESH_BUFFER_MS) {
  const exp = Number(expiresAt) || 0;
  return !exp || exp <= Date.now() + Math.max(30 * 1000, Number(bufferMs) || PROACTIVE_REFRESH_BUFFER_MS);
}

function computeSafeExpiresAt(expiresInSeconds) {
  const sec = Number(expiresInSeconds) || 3600;
  const clampedMs = Math.max(120 * 1000, Math.min(3600 * 1000, sec * 1000));
  return Date.now() + clampedMs;
}

module.exports = {
  GOOGLE_AUTH_ENDPOINT,
  GOOGLE_TOKEN_ENDPOINT,
  GOOGLE_REVOKE_ENDPOINT,
  DRIVE_FILE_SCOPE,
  DEFAULT_OFFLINE_SCOPES,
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
};
