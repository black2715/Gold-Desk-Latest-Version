import {
  allocateFee,
  calculateSettlements,
  getEffectiveRateDate,
  roundByMode,
  todayIsoDate
} from './businessLogic.js';
import { fetchLiveGoldRate, resolveWithLastKnownFallback } from './goldRateFetcher.js';
import { LIVE_FIREBASE_PROJECT_ID, sanitizeErrorMessage } from './inputValidator.js';
import {
  authorizeGoogleDrivePopup,
  clearVolatileCloudTokens,
  downloadDriveFileDataUrl,
  extractDriveFileId,
  fetchDriveUserInfo,
  findOrCreateDriveFolder,
  getCachedDriveToken,
  getCachedDriveTokenExpiresAt,
  getCachedDriveTokenInfo,
  getVolatileCloudTokens,
  initFirebase,
  isCachedDriveTokenExpiringSoon,
  processUploadedMediaFile,
  refreshDriveToken,
  restoreCachedDriveToken,
  setCachedDriveToken,
  setVolatileCloudTokens,
  signInWithGooglePopup,
  signOutFirebase,
  testExternalCloudToken,
  uploadDataUrlToDrive
} from './firebaseClient.js';
import {
  buildBackupJson,
  createDefaultSettings,
  normalizeCustomer,
  normalizeExternalInspection,
  normalizeHoliday,
  normalizeInspection,
  normalizeLoan,
  normalizeLoanType,
  normalizePayment,
  normalizePhoto,
  normalizeReceivable,
  parseBackupJson,
  scrubCloudStorageTokens,
  toFirestoreCustomer,
  toFirestoreExternalInspection,
  toFirestoreHoliday,
  toFirestoreInspection,
  toFirestoreLoan,
  toFirestorePayment,
  toFirestorePhoto,
  toFirestoreReceivable,
  toFirestoreSettings,
  validateBackupJson
} from './models.js';

const STORAGE_STATE_KEY = 'golddesk_pc_state_v1';
const STORAGE_PENDING_UPSERTS_KEY = 'pending_sync_upserts_v1';
const STORAGE_PENDING_DELETES_KEY = 'pending_sync_deletes_v1';
const STORAGE_LAST_UID_KEY = 'golddesk_pc_last_uid_v1';
const IDB_NAME = 'golddesk_media_v1';
const IDB_STORE = 'photos_kv';
const IDB_KEY = 'all_photos';

function parseIsoEpochMs(iso) {
  const clean = String(iso || '').trim();
  if (!clean) return null;
  const ms = Date.parse(clean);
  return Number.isFinite(ms) ? ms : null;
}

export function hasCustomNonRateSettings(s) {
  const def = createDefaultSettings();
  const norm = createDefaultSettings({
    ...s,
    cloudStorage: scrubCloudStorageTokens(s?.cloudStorage || {})
  });
  return norm.appraiser1Name !== def.appraiser1Name ||
    norm.appraiser2Name !== def.appraiser2Name ||
    norm.helperName !== def.helperName ||
    Math.abs(norm.split1 - def.split1) > 0.001 ||
    Math.abs(norm.split2 - def.split2) > 0.001 ||
    Math.abs(norm.splitHelper - def.splitHelper) > 0.001 ||
    norm.bankMode !== def.bankMode ||
    Math.abs(norm.bankShareValue - def.bankShareValue) > 0.001 ||
    norm.feeMode !== def.feeMode ||
    Math.abs(norm.feeStandard - def.feeStandard) > 0.001 ||
    Math.abs(norm.feeHigh - def.feeHigh) > 0.001 ||
    Math.abs(norm.feeThreshold - def.feeThreshold) > 0.001 ||
    Math.abs(norm.feePercent - def.feePercent) > 0.001 ||
    Math.abs(norm.feeMin - def.feeMin) > 0.001 ||
    Math.abs(norm.feeMax - def.feeMax) > 0.001 ||
    Math.abs(norm.packetRate - def.packetRate) > 0.001 ||
    norm.reminderDays !== def.reminderDays ||
    norm.rateWhatsapp !== def.rateWhatsapp ||
    norm.rateProxy !== def.rateProxy ||
    norm.rateRounding !== def.rateRounding ||
    norm.branchName !== def.branchName ||
    norm.branchCode !== def.branchCode ||
    JSON.stringify(norm.reminder || {}) !== JSON.stringify(def.reminder || {}) ||
    Boolean(norm.cloudStorage?.googleDriveEnabled) ||
    Boolean(norm.cloudStorage?.oneDriveEnabled) ||
    Boolean(norm.cloudStorage?.dropboxEnabled);
}

export function resolveSyncedSettings({
  uid,
  localSettings,
  remoteSettings,
  hasPendingSettingsUpsert,
  isLegacySharedMigration = false,
  nowIso = new Date().toISOString(),
  effectiveDate = getEffectiveRateDate()
}) {
  const localNorm = createDefaultSettings({
    ...localSettings,
    cloudStorage: scrubCloudStorageTokens(localSettings?.cloudStorage || {})
  });
  const remoteNorm = remoteSettings
    ? createDefaultSettings({
        ...remoteSettings,
        cloudStorage: scrubCloudStorageTokens(remoteSettings.cloudStorage || {}),
        userId: uid
      })
    : null;

  if (!remoteNorm) {
    return {
      mergedSettings: createDefaultSettings({
        ...localNorm,
        userId: uid,
        updatedAt: localNorm.updatedAt || nowIso
      }),
      shouldPush: true,
      clearPendingUpsert: false,
      syncState: 'synced',
      conflictNote: ''
    };
  }

  const localUpdated = String(localNorm.updatedAt || '');
  const remoteUpdated = String(remoteNorm.updatedAt || '');
  const localMs = parseIsoEpochMs(localUpdated);
  const remoteMs = parseIsoEpochMs(remoteUpdated);
  const localStrictlyNewer = Boolean(
    localUpdated && (!remoteUpdated || (localMs !== null && remoteMs !== null ? localMs > remoteMs : localUpdated > remoteUpdated))
  );
  const localNotOlder = Boolean(
    localUpdated && (!remoteUpdated || (localMs !== null && remoteMs !== null ? localMs >= remoteMs : localUpdated >= remoteUpdated))
  );

  const shouldCarryAutoRate = Boolean(
    effectiveDate &&
    localNorm.rate > 0 &&
    localNorm.rateSavedFor === effectiveDate &&
    remoteNorm.rateSavedFor !== effectiveDate
  );

  if (isLegacySharedMigration) {
    const useLocal = (hasPendingSettingsUpsert && (localNorm.userId === uid || hasCustomNonRateSettings(localNorm))) ||
      (localNorm.userId === uid ? localNotOlder : localStrictlyNewer && hasCustomNonRateSettings(localNorm));
    const chosen = useLocal ? localNorm : remoteNorm;
    const preserveDrive = useLocal &&
      localNorm.userId === 'local' &&
      !localNorm.cloudStorage?.googleDriveEnabled &&
      Boolean(remoteNorm.cloudStorage?.googleDriveEnabled);
    return {
      mergedSettings: createDefaultSettings({
        ...chosen,
        cloudStorage: scrubCloudStorageTokens(preserveDrive ? remoteNorm.cloudStorage : chosen.cloudStorage),
        userId: uid,
        updatedAt: chosen.updatedAt || nowIso
      }),
      shouldPush: true,
      clearPendingUpsert: false,
      syncState: useLocal ? 'synced' : 'restored',
      conflictNote: ''
    };
  }

  const localUntouchedLocalDefaults = localNorm.userId === 'local' && !hasCustomNonRateSettings(localNorm);
  if (localUntouchedLocalDefaults) {
    if (shouldCarryAutoRate) {
      return {
        mergedSettings: createDefaultSettings({
          ...remoteNorm,
          rate: localNorm.rate,
          rateSavedFor: localNorm.rateSavedFor,
          rateFetchedAt: localNorm.rateFetchedAt || remoteNorm.rateFetchedAt,
          rateVia: localNorm.rateVia || remoteNorm.rateVia,
          userId: uid,
          updatedAt: nowIso
        }),
        shouldPush: true,
        clearPendingUpsert: hasPendingSettingsUpsert,
        syncState: 'restored',
        conflictNote: ''
      };
    }
    return {
      mergedSettings: createDefaultSettings({
        ...remoteNorm,
        userId: uid
      }),
      shouldPush: false,
      clearPendingUpsert: hasPendingSettingsUpsert,
      syncState: 'restored',
      conflictNote: ''
    };
  }

  const localShouldOverride = hasPendingSettingsUpsert
    ? (!remoteUpdated || !localUpdated || localNotOlder)
    : (localNorm.userId === uid && localStrictlyNewer);

  if (localShouldOverride) {
    const preserveDrive = localNorm.userId === 'local' &&
      !localNorm.cloudStorage?.googleDriveEnabled &&
      Boolean(remoteNorm.cloudStorage?.googleDriveEnabled);
    const conflictResolved = Boolean(hasPendingSettingsUpsert && remoteUpdated && localNorm.userId === 'local');
    return {
      mergedSettings: createDefaultSettings({
        ...localNorm,
        cloudStorage: scrubCloudStorageTokens(preserveDrive ? remoteNorm.cloudStorage : localNorm.cloudStorage),
        userId: uid,
        updatedAt: localUpdated || nowIso
      }),
      shouldPush: true,
      clearPendingUpsert: false,
      syncState: conflictResolved ? 'conflict' : 'synced',
      conflictNote: conflictResolved
        ? 'Newer local PC preferences were kept and synced; financial & loan records were not altered.'
        : ''
    };
  }

  const cloudWonConflict = Boolean(hasPendingSettingsUpsert && remoteUpdated && !localNotOlder);
  if (shouldCarryAutoRate) {
    return {
      mergedSettings: createDefaultSettings({
        ...remoteNorm,
        rate: localNorm.rate,
        rateSavedFor: localNorm.rateSavedFor,
        rateFetchedAt: localNorm.rateFetchedAt || remoteNorm.rateFetchedAt,
        rateVia: localNorm.rateVia || remoteNorm.rateVia,
        userId: uid,
        updatedAt: nowIso
      }),
      shouldPush: true,
      clearPendingUpsert: hasPendingSettingsUpsert,
      syncState: cloudWonConflict ? 'conflict' : 'restored',
      conflictNote: cloudWonConflict
        ? 'Newer cloud settings from your Google account were restored while keeping today’s fetched gold rate; financial records unaffected.'
        : ''
    };
  }

  return {
    mergedSettings: createDefaultSettings({
      ...remoteNorm,
      userId: uid
    }),
    shouldPush: false,
    clearPendingUpsert: hasPendingSettingsUpsert,
    syncState: cloudWonConflict ? 'conflict' : (localNorm.userId !== uid || localUpdated !== remoteUpdated ? 'restored' : 'synced'),
    conflictNote: cloudWonConflict
      ? 'Newer settings on your Google account were restored over older offline edits; financial records unaffected.'
      : ''
  };
}

function hasDesktopVault() {
  return typeof window !== 'undefined' &&
    typeof window.electronAPI?.vaultRead === 'function' &&
    typeof window.electronAPI?.vaultWrite === 'function';
}

function shortUuid(prefix) {
  const raw = typeof crypto !== 'undefined' && crypto.randomUUID
    ? crypto.randomUUID().slice(0, 8)
    : Math.random().toString(36).slice(2, 10);
  return `${prefix}-${raw}`;
}

function readIdbPhotos() {
  return new Promise((resolve) => {
    if (typeof indexedDB === 'undefined') return resolve(null);
    try {
      const req = indexedDB.open(IDB_NAME, 1);
      req.onupgradeneeded = () => {
        const db = req.result;
        if (!db.objectStoreNames.contains(IDB_STORE)) {
          db.createObjectStore(IDB_STORE);
        }
      };
      req.onsuccess = () => {
        const db = req.result;
        const tx = db.transaction(IDB_STORE, 'readonly');
        const getReq = tx.objectStore(IDB_STORE).get(IDB_KEY);
        getReq.onsuccess = () => {
          const res = Array.isArray(getReq.result) ? getReq.result : [];
          try { db.close(); } catch (_) {}
          resolve(res);
        };
        getReq.onerror = () => {
          try { db.close(); } catch (_) {}
          resolve(null);
        };
      };
      req.onerror = () => resolve(null);
    } catch (_) {
      resolve(null);
    }
  });
}

function clearIdbPhotos() {
  return new Promise((resolve) => {
    if (typeof indexedDB === 'undefined') return resolve(false);
    try {
      const delReq = indexedDB.deleteDatabase(IDB_NAME);
      delReq.onsuccess = () => resolve(true);
      delReq.onerror = () => resolve(false);
      delReq.onblocked = () => resolve(false);
    } catch (_) {
      resolve(false);
    }
  });
}

function writeIdbPhotos(photos) {
  return new Promise((resolve) => {
    if (typeof indexedDB === 'undefined') return resolve(false);
    try {
      const req = indexedDB.open(IDB_NAME, 1);
      req.onupgradeneeded = () => {
        const db = req.result;
        if (!db.objectStoreNames.contains(IDB_STORE)) {
          db.createObjectStore(IDB_STORE);
        }
      };
      req.onsuccess = () => {
        const db = req.result;
        const tx = db.transaction(IDB_STORE, 'readwrite');
        tx.objectStore(IDB_STORE).put(photos, IDB_KEY);
        tx.oncomplete = () => { try { db.close(); } catch (_) {} resolve(true); };
        tx.onerror = () => { try { db.close(); } catch (_) {} resolve(false); };
      };
      req.onerror = () => resolve(false);
    } catch (_) {
      resolve(false);
    }
  });
}

function friendlyError(err) {
  const code = err?.code || '';
  const msg = String(err?.message || '');
  if (code === 'permission-denied' || msg.includes('PERMISSION_DENIED')) {
    clearVolatileCloudTokens();
    return 'Access denied. Your Google account is not authorized to sync with this workspace.';
  }
  if (code === 'resource-exhausted' || msg.includes('Quota exceeded')) {
    return 'Firestore daily free-tier quota exceeded. Changes saved locally.';
  }
  if (code === 'unavailable' || msg.includes('UNAVAILABLE') || msg.includes('offline')) {
    return 'Cloud unreachable — saved locally and queued for sync.';
  }
  return sanitizeErrorMessage(err, 'Cloud sync interrupted — saved locally.');
}

function docSerializer(collectionName) {
  switch (collectionName) {
    case 'settings': return toFirestoreSettings;
    case 'customers': return toFirestoreCustomer;
    case 'loans': return toFirestoreLoan;
    case 'inspections': return toFirestoreInspection;
    case 'externalInspections': return toFirestoreExternalInspection;
    case 'payments': return toFirestorePayment;
    case 'receivables': return toFirestoreReceivable;
    case 'holidays': return toFirestoreHoliday;
    case 'photos': return toFirestorePhoto;
    default: return (x) => x;
  }
}

export class GoldDeskStore {
  constructor() {
    this.settings = createDefaultSettings();
    this.customers = [];
    this.loans = [];
    this.inspections = [];
    this.externalInspections = [];
    this.payments = [];
    this.receivables = [];
    this.holidays = [];
    this.photos = [];
    this.currentUser = null;
    this.isOnline = typeof navigator !== 'undefined' ? navigator.onLine !== false : true;
    this.syncStatus = { kind: 'local', message: 'Local only', lastSyncedAt: '', pendingCount: 0 };
    this.settingsSyncStatus = {
      kind: 'local',
      accountEmail: '',
      lastSyncedAt: '',
      lastSettingsUpdatedAt: '',
      message: 'Not signed in — settings saved on this PC only.',
      conflictNote: ''
    };
    this.toasts = [];
    this.listeners = new Set();
    this.unsubSnapshotListeners = [];
    this.activeUserId = null;
    this.syncBusy = false;
    this.driveHydrateBusy = false;
    this.failedDriveHydrateIds = new Set();
    this.sdk = null;
    this.pendingStartupRateConfirmation = null;
    this.pendingUpserts = new Set();
    this.pendingDeletes = new Set();
    this.lastUid = '';
    this.vaultStatus = { encrypted: false, ready: false };
    this.driveOfflineStatus = {
      supported: false,
      configured: false,
      source: 'none',
      clientId: '',
      clientIdMasked: '',
      hasSecret: false,
      hasRefreshToken: false,
      revoked: false,
      transientError: false,
      lastRefreshAt: '',
      lastRefreshError: ''
    };
    this._driveRefreshTimer = null;
    this._vaultWriteQueue = Promise.resolve();
    this.revision = 1;
  }

  subscribe(fn) {
    this.listeners.add(fn);
    return () => this.listeners.delete(fn);
  }

  notify(meta = {}) {
    if (!meta?.toastsOnly) {
      this.revision += 1;
    }
    for (const fn of this.listeners) {
      try { fn(this, meta); } catch (_) {}
    }
  }

  showToast(message, type = 'info') {
    const id = shortUuid('tst');
    this.toasts = [...this.toasts.slice(-3), { id, message, type }];
    this.notify({ toastsOnly: true });
    setTimeout(() => {
      this.toasts = this.toasts.filter((t) => t.id !== id);
      this.notify({ toastsOnly: true });
    }, 3800);
  }

  dismissToast(id) {
    this.toasts = this.toasts.filter((t) => t.id !== id);
    this.notify({ toastsOnly: true });
  }

  pendingSyncCount() {
    return this.pendingUpserts.size + this.pendingDeletes.size;
  }

  enqueueVaultOp(opFn) {
    this._vaultWriteQueue = this._vaultWriteQueue
      .then(() => opFn())
      .catch(() => {});
    return this._vaultWriteQueue;
  }

  async flushVaultWrites() {
    try {
      await this._vaultWriteQueue;
    } catch (_) {}
  }

  async persistDriveSessionVault(email = '') {
    if (!hasDesktopVault()) return;
    const info = getCachedDriveTokenInfo();
    const uid = this.currentUser?.uid || this.lastUid || 'local';
    if (!info.token || !info.expiresAt) return;
    const payload = JSON.stringify({
      uid,
      driveToken: info.token,
      driveTokenExpiresAt: info.expiresAt,
      driveEmail: String(email || this.settings.cloudStorage?.googleDriveAccountEmail || '').trim()
    });
    await this.enqueueVaultOp(() => window.electronAPI.vaultWrite('session', payload));
  }

  async clearDriveSessionVault() {
    if (typeof window === 'undefined') return;
    if (typeof window.electronAPI?.vaultDeleteSlot === 'function') {
      await this.enqueueVaultOp(() => window.electronAPI.vaultDeleteSlot('session'));
    } else if (hasDesktopVault()) {
      await this.enqueueVaultOp(() => window.electronAPI.vaultWrite('session', '{}'));
    }
  }

  saveMetaState() {
    const metaPayload = {
      pendingUpserts: [...this.pendingUpserts],
      pendingDeletes: [...this.pendingDeletes],
      lastUid: this.lastUid
    };
    if (hasDesktopVault()) {
      const json = JSON.stringify(metaPayload);
      this.enqueueVaultOp(() => window.electronAPI.vaultWrite('meta', json));
      return;
    }
    try {
      localStorage.setItem(STORAGE_PENDING_UPSERTS_KEY, JSON.stringify(metaPayload.pendingUpserts));
      localStorage.setItem(STORAGE_PENDING_DELETES_KEY, JSON.stringify(metaPayload.pendingDeletes));
      localStorage.setItem(STORAGE_LAST_UID_KEY, metaPayload.lastUid);
    } catch (_) {}
  }

  markPendingUpsert(collection, id) {
    const key = `${collection}:${id}`;
    this.pendingUpserts.add(key);
    this.pendingDeletes.delete(key);
    this.saveMetaState();
  }

  clearPendingUpsert(collection, id) {
    if (this.pendingUpserts.delete(`${collection}:${id}`)) {
      this.saveMetaState();
    }
  }

  markPendingDelete(collection, id) {
    const key = `${collection}:${id}`;
    this.pendingDeletes.add(key);
    this.pendingUpserts.delete(key);
    this.saveMetaState();
  }

  clearPendingDelete(collection, id) {
    if (this.pendingDeletes.delete(`${collection}:${id}`)) {
      this.saveMetaState();
    }
  }

  applyParsedCorePayload(parsed) {
    if (!parsed || typeof parsed !== 'object') return;
    if (parsed.settings) {
      this.settings = createDefaultSettings({
        ...parsed.settings,
        cloudStorage: scrubCloudStorageTokens(parsed.settings.cloudStorage || {})
      });
    }
    if (Array.isArray(parsed.customers)) this.customers = parsed.customers.map(normalizeCustomer);
    if (Array.isArray(parsed.loans)) this.loans = parsed.loans.map(normalizeLoan);
    if (Array.isArray(parsed.inspections)) this.inspections = parsed.inspections.map(normalizeInspection);
    if (Array.isArray(parsed.externalInspections)) {
      this.externalInspections = parsed.externalInspections.map(normalizeExternalInspection);
    }
    if (Array.isArray(parsed.payments)) this.payments = parsed.payments.map(normalizePayment);
    if (Array.isArray(parsed.receivables)) this.receivables = parsed.receivables.map(normalizeReceivable);
    if (Array.isArray(parsed.holidays)) this.holidays = parsed.holidays.map(normalizeHoliday);
    if (Array.isArray(parsed.photos)) this.photos = parsed.photos.map(normalizePhoto);
    this.revision += 1;
  }

  async init() {
    if (hasDesktopVault()) {
      await this.loadFromEncryptedVaultWithMigration();
    } else {
      this.loadLocalSync();
      const idbPhotos = await readIdbPhotos();
      if (Array.isArray(idbPhotos) && idbPhotos.length > 0 && this.photos.length === 0) {
        this.photos = idbPhotos.map((p) => normalizePhoto(p));
      }
    }
    this.syncStatus.pendingCount = this.pendingSyncCount();
    await this.refreshDriveOfflineStatus();
    this.notify();

    if (typeof window !== 'undefined') {
      window.addEventListener('online', () => {
        const wasOffline = !this.isOnline;
        this.isOnline = true;
        this.notify();
        if (this.currentUser) {
          this.syncNow({ forceAdoptAllLocal: false, showResultToast: false });
          if (this.settings.cloudStorage?.googleDriveEnabled) {
            void this.restoreAndRefreshDriveSession();
          }
        }
        if (wasOffline) {
          this.showToast('Internet connection restored — syncing cloud data', 'info');
        }
      });
      window.addEventListener('offline', () => {
        if (this.isOnline) {
          this.isOnline = false;
          this.notify();
          this.showToast('Offline mode — saving locally to encrypted vault', 'info');
        }
      });
      if (typeof document !== 'undefined') {
        document.addEventListener('visibilitychange', () => {
          if (
            document.visibilityState === 'visible' &&
            this.currentUser &&
            this.settings.cloudStorage?.googleDriveEnabled &&
            isCachedDriveTokenExpiringSoon(5 * 60 * 1000)
          ) {
            void this.restoreAndRefreshDriveSession();
          }
        });
      }
    }

    try {
      this.sdk = await initFirebase();
      this.sdk.authMod.onAuthStateChanged(this.sdk.auth, async (user) => {
        this.currentUser = user || null;
        if (user) {
          if (this.activeUserId !== user.uid || this.unsubSnapshotListeners.length === 0) {
            await this.setupFirestoreSync(user.uid);
          }
          void this.restoreAndRefreshDriveSession();
          // Run startup gold rate check only after initial settings sync settles so it cannot overwrite remote settings
          void this.autoFetchStartupGoldRate();
        } else {
          this.detachFirestoreSync();
          this.syncStatus = { kind: 'local', message: 'Local only', lastSyncedAt: '', pendingCount: this.pendingSyncCount() };
          this.notify();
          void this.autoFetchStartupGoldRate();
        }
      });
    } catch (err) {
      this.syncStatus = { kind: 'local', message: 'Offline / Local Mode', lastSyncedAt: '', pendingCount: this.pendingSyncCount() };
      this.notify();
      void this.autoFetchStartupGoldRate();
    }
  }

  async loadFromEncryptedVaultWithMigration() {
    let migrated = false;
    try {
      const [stateRes, photosRes, metaRes, sessionRes] = await Promise.all([
        window.electronAPI.vaultRead('state'),
        window.electronAPI.vaultRead('photos'),
        window.electronAPI.vaultRead('meta'),
        window.electronAPI.vaultRead('session').catch(() => null)
      ]);

      this.vaultStatus = {
        encrypted: Boolean(stateRes?.encryptionAvailable ?? true),
        ready: true
      };

      const metaRaw = metaRes?.ok ? (metaRes.payload ?? metaRes.data) : null;
      if (metaRaw) {
        const meta = typeof metaRaw === 'string' ? JSON.parse(metaRaw) : metaRaw;
        if (Array.isArray(meta.pendingUpserts)) this.pendingUpserts = new Set(meta.pendingUpserts);
        if (Array.isArray(meta.pendingDeletes)) this.pendingDeletes = new Set(meta.pendingDeletes);
        if (typeof meta.lastUid === 'string') this.lastUid = meta.lastUid;
      } else {
        // Migrate legacy localStorage queues & uid cleanly
        try {
          const uRaw = localStorage.getItem(STORAGE_PENDING_UPSERTS_KEY);
          const dRaw = localStorage.getItem(STORAGE_PENDING_DELETES_KEY);
          const uidRaw = localStorage.getItem(STORAGE_LAST_UID_KEY);
          if (uRaw) this.pendingUpserts = new Set(JSON.parse(uRaw) || []);
          if (dRaw) this.pendingDeletes = new Set(JSON.parse(dRaw) || []);
          if (uidRaw) this.lastUid = uidRaw;
          migrated = Boolean(uRaw || dRaw || uidRaw);
        } catch (_) {}
      }

      const stateRaw = stateRes?.ok ? (stateRes.payload ?? stateRes.data) : null;
      if (stateRaw) {
        const parsedState = typeof stateRaw === 'string' ? JSON.parse(stateRaw) : stateRaw;
        this.applyParsedCorePayload(parsedState);
      } else {
        // One-time migration from legacy plaintext localStorage
        const raw = typeof localStorage !== 'undefined' ? localStorage.getItem(STORAGE_STATE_KEY) : null;
        if (raw) {
          this.applyParsedCorePayload(JSON.parse(raw));
          migrated = true;
        }
      }

      const photosRaw = photosRes?.ok ? (photosRes.payload ?? photosRes.data) : null;
      if (photosRaw) {
        const parsedPhotos = typeof photosRaw === 'string' ? JSON.parse(photosRaw) : photosRaw;
        if (Array.isArray(parsedPhotos)) {
          this.photos = parsedPhotos.map(normalizePhoto);
        }
      } else {
        const idbPhotos = await readIdbPhotos();
        if (Array.isArray(idbPhotos) && idbPhotos.length > 0) {
          this.photos = idbPhotos.map(normalizePhoto);
          migrated = true;
        }
      }

      const sessionRaw = sessionRes?.ok ? (sessionRes.payload ?? sessionRes.data) : null;
      if (sessionRaw) {
        try {
          const sess = typeof sessionRaw === 'string' ? JSON.parse(sessionRaw) : sessionRaw;
          const sameUser = !sess?.uid || !this.lastUid || sess.uid === this.lastUid;
          if (sameUser && this.settings.cloudStorage?.googleDriveEnabled && sess?.driveToken) {
            restoreCachedDriveToken(sess.driveToken, sess.driveTokenExpiresAt);
          }
        } catch (_) {}
      }

      if (migrated) {
        await this.persistVaultSync();
        try {
          localStorage.removeItem(STORAGE_STATE_KEY);
          localStorage.removeItem(STORAGE_PENDING_UPSERTS_KEY);
          localStorage.removeItem(STORAGE_PENDING_DELETES_KEY);
          localStorage.removeItem(STORAGE_LAST_UID_KEY);
        } catch (_) {}
        await clearIdbPhotos();
      } else {
        this._lastSavedPhotosRef = this.photos;
      }
    } catch (_) {
      this.loadLocalSync();
    }
  }

  async persistVaultSync() {
    if (!hasDesktopVault()) return;
    const corePayload = {
      settings: this.settings,
      customers: this.customers,
      loans: this.loans,
      inspections: this.inspections,
      externalInspections: this.externalInspections,
      payments: this.payments,
      receivables: this.receivables,
      holidays: this.holidays
    };
    const metaPayload = {
      pendingUpserts: [...this.pendingUpserts],
      pendingDeletes: [...this.pendingDeletes],
      lastUid: this.lastUid
    };
    const stateJson = JSON.stringify(corePayload);
    const photosJson = JSON.stringify(this.photos);
    this._lastSavedStateJson = stateJson;
    this._lastSavedPhotosRef = this.photos;
    await Promise.all([
      window.electronAPI.vaultWrite('state', stateJson),
      window.electronAPI.vaultWrite('photos', photosJson),
      window.electronAPI.vaultWrite('meta', JSON.stringify(metaPayload))
    ]);
  }

  async autoFetchStartupGoldRate() {
    if (this.startupRateChecked) return;
    this.startupRateChecked = true;
    try {
      const effectiveDate = getEffectiveRateDate();
      if (this.settings.rate > 0 && this.settings.rateSavedFor === effectiveDate) return;
      const liveRate = await fetchLiveGoldRate(this.settings.rateProxy || '');
      const resolved = resolveWithLastKnownFallback(liveRate, this.settings);
      if (!resolved?.ok || !(resolved.rate > 0) || resolved.isFallback) return;
      if (resolved.requiresConfirmation) {
        this.pendingStartupRateConfirmation = resolved;
        this.notify();
        return;
      }
      const mode = this.settings.rateRounding || 'nearest';
      const rounded = roundByMode(resolved.rate, mode);
      await this.saveSettings({
        ...this.settings,
        rate: rounded,
        rateRounding: mode,
        agriPercent: this.settings.agriPercent > 0 ? this.settings.agriPercent : (resolved.agriPercent || 85),
        nonAgriPercent: this.settings.nonAgriPercent > 0 ? this.settings.nonAgriPercent : (resolved.nonAgriPercent || 68),
        nonAgriAbove5lPercent: this.settings.nonAgriAbove5lPercent > 0 ? this.settings.nonAgriAbove5lPercent : (resolved.nonAgriAbove5lPercent || 65),
        rateFetchedAt: resolved.fetchedAt || new Date().toISOString(),
        rateVia: resolved.sourceUrl || this.settings.rateVia || '',
        rateSavedFor: effectiveDate
      }, { silent: true, isAutoStartupRate: true });
    } catch (_) {}
  }

  loadLocalSync() {
    try {
      const uRaw = localStorage.getItem(STORAGE_PENDING_UPSERTS_KEY);
      const dRaw = localStorage.getItem(STORAGE_PENDING_DELETES_KEY);
      const uidRaw = localStorage.getItem(STORAGE_LAST_UID_KEY);
      if (uRaw) this.pendingUpserts = new Set(JSON.parse(uRaw) || []);
      if (dRaw) this.pendingDeletes = new Set(JSON.parse(dRaw) || []);
      if (uidRaw) this.lastUid = uidRaw;
      const raw = localStorage.getItem(STORAGE_STATE_KEY);
      if (!raw) return;
      this.applyParsedCorePayload(JSON.parse(raw));
    } catch (_) {}
  }

  saveLocalData() {
    const scrubbedSettings = createDefaultSettings({
      ...this.settings,
      cloudStorage: scrubCloudStorageTokens(this.settings.cloudStorage)
    });
    this.settings = scrubbedSettings;
    const corePayload = {
      settings: scrubbedSettings,
      customers: this.customers,
      loans: this.loans,
      inspections: this.inspections,
      externalInspections: this.externalInspections,
      payments: this.payments,
      receivables: this.receivables,
      holidays: this.holidays
    };
    const stateJson = JSON.stringify(corePayload);
    const stateChanged = stateJson !== this._lastSavedStateJson;
    const photosChanged = this.photos !== this._lastSavedPhotosRef;
    if (hasDesktopVault()) {
      const photosJson = photosChanged ? JSON.stringify(this.photos) : null;
      this._lastSavedStateJson = stateJson;
      this._lastSavedPhotosRef = this.photos;
      if (!stateChanged && !photosChanged) return;
      this.enqueueVaultOp(async () => {
        if (stateChanged) {
          await window.electronAPI.vaultWrite('state', stateJson);
        }
        if (photosChanged && photosJson !== null) {
          await window.electronAPI.vaultWrite('photos', photosJson);
        }
      });
      return;
    }
    this._lastSavedStateJson = stateJson;
    this._lastSavedPhotosRef = this.photos;
    if (stateChanged) {
      try {
        localStorage.setItem(STORAGE_STATE_KEY, stateJson);
      } catch (_) {}
    }
    if (photosChanged) {
      writeIdbPhotos(this.photos);
    }
  }

  getVolatileCloudTokens() {
    return getVolatileCloudTokens();
  }

  setVolatileCloudTokens(tokens) {
    setVolatileCloudTokens(tokens);
  }

  clearVolatileTokens() {
    clearVolatileCloudTokens();
    void this.clearDriveSessionVault();
  }

  async signInWithGoogle(forceSelectAccount = false) {
    if (typeof window !== 'undefined' && window.electronAPI?.isDesktop) {
      this.showToast('Opened Google Sign-In in your default browser — finish there to return to GoldDesk.', 'info');
    }
    try {
      if (forceSelectAccount) {
        clearVolatileCloudTokens();
        await this.clearDriveSessionVault();
      }
      const includeDriveScope = Boolean(this.settings.cloudStorage?.googleDriveEnabled);
      const { user, accessToken } = await signInWithGooglePopup(includeDriveScope, forceSelectAccount);
      this.currentUser = user;
      if (accessToken && includeDriveScope) {
        await this.persistDriveSessionVault(this.settings.cloudStorage?.googleDriveAccountEmail || user?.email || '');
      }
      this.showToast(`Signed in as ${user.email || user.displayName || 'Approved User'}`, 'success');
      return { ok: true, user };
    } catch (err) {
      if (err?.superseded) {
        return { ok: false, error: sanitizeErrorMessage(err, 'Sign-in superseded.') };
      }
      const rawMsg = sanitizeErrorMessage(err, 'Google Sign-In failed.');
      const isCancelled = Boolean(err?.cancelled) || rawMsg.toLowerCase().includes('cancelled');
      this.showToast(rawMsg, isCancelled ? 'info' : 'error');
      return { ok: false, error: rawMsg };
    }
  }

  async switchGoogleAccount() {
    clearVolatileCloudTokens();
    await this.clearDriveSessionVault();
    return this.signInWithGoogle(true);
  }

  async signOut() {
    try {
      const prevUid = this.currentUser?.uid || this.activeUserId || this.lastUid || '';
      this.clearProactiveDriveRefreshTimer();
      clearVolatileCloudTokens();
      await this.clearDriveSessionVault();
      if (typeof window !== 'undefined' && typeof window.electronAPI?.driveDisconnectOffline === 'function') {
        await window.electronAPI.driveDisconnectOffline({ uid: prevUid, revoke: false }).catch(() => {});
      }
      await signOutFirebase();
      this.detachFirestoreSync();
      this.currentUser = null;
      await this.refreshDriveOfflineStatus();
      this.syncStatus = { kind: 'local', message: 'Local only', lastSyncedAt: '', pendingCount: this.pendingSyncCount() };
      this.settingsSyncStatus = {
        kind: 'local',
        accountEmail: '',
        lastSyncedAt: '',
        lastSettingsUpdatedAt: this.settings.updatedAt || '',
        message: 'Not signed in — settings saved on this PC only.',
        conflictNote: ''
      };
      this.showToast('Signed out of cloud account', 'info');
      this.notify();
    } catch (err) {
      this.showToast(sanitizeErrorMessage(err, 'Sign out failed.'), 'error');
    }
  }

  detachFirestoreSync() {
    for (const unsub of this.unsubSnapshotListeners) {
      try { unsub(); } catch (_) {}
    }
    this.unsubSnapshotListeners = [];
    this.activeUserId = null;
  }

  mergeSnapshotWithPending(collection, remoteList, localList) {
    const pendingUpserts = this.pendingUpserts;
    const pendingDeletes = this.pendingDeletes;
    const filteredRemote = remoteList.filter((it) => !pendingDeletes.has(`${collection}:${it.id}`));
    const remoteIds = new Set(filteredRemote.map((it) => it.id));
    const localDirty = localList.filter((it) => {
      const key = `${collection}:${it.id}`;
      return !pendingDeletes.has(key) && pendingUpserts.has(key);
    });
    if (localDirty.length === 0) return filteredRemote;
    const dirtyMap = new Map(localDirty.map((it) => [it.id, it]));
    const replaced = filteredRemote.map((it) => dirtyMap.get(it.id) || it);
    const extras = localDirty.filter((it) => !remoteIds.has(it.id));
    return [...extras, ...replaced];
  }

  preserveCachedPhotoDataUrls(mergedRemotePhotos, previousLocalPhotos) {
    const prevById = new Map((previousLocalPhotos || []).map((p) => [p.id, p]));
    return mergedRemotePhotos.map((remote) => {
      if (remote.dataUrl && remote.dataUrl.trim()) return remote;
      const local = prevById.get(remote.id);
      if (local && local.dataUrl && local.dataUrl.trim()) {
        const sameDriveLink = !remote.cloudUrl || !local.cloudUrl || remote.cloudUrl === local.cloudUrl;
        if (sameDriveLink) {
          return { ...remote, dataUrl: local.dataUrl };
        }
      }
      return remote;
    });
  }

  resetLocalStateIfSwitchedAccount(uid) {
    const prevUid = this.lastUid || '';

    const allLocalUids = [
      this.settings?.userId,
      ...this.customers.map((x) => x.userId),
      ...this.loans.map((x) => x.userId),
      ...this.inspections.map((x) => x.userId),
      ...this.externalInspections.map((x) => x.userId),
      ...this.payments.map((x) => x.userId),
      ...this.receivables.map((x) => x.userId),
      ...this.holidays.map((x) => x.userId),
      ...this.photos.map((x) => x.userId)
    ];
    const hasForeignSignedInData = allLocalUids.some((u) => u && u !== 'local' && u !== uid);
    const switchedSignedInUser = Boolean(prevUid && prevUid !== 'local' && prevUid !== uid);

    if (switchedSignedInUser || hasForeignSignedInData) {
      this.customers = [];
      this.loans = [];
      this.inspections = [];
      this.externalInspections = [];
      this.payments = [];
      this.receivables = [];
      this.holidays = [];
      this.photos = [];
      this.settings = createDefaultSettings({
        rateRounding: this.settings?.rateRounding || 'nearest'
      });
      this.pendingUpserts = new Set();
      this.pendingDeletes = new Set();
      this.failedDriveHydrateIds.clear();
      clearVolatileCloudTokens();
      void this.clearDriveSessionVault();
      this.saveLocalData();
    }

    this.lastUid = uid;
    this.saveMetaState();
  }

  async fetchServerOrDefault(targetRef, isDoc = false) {
    const { getDocFromServer, getDoc, getDocsFromServer, getDocs } = this.sdk.fsMod;
    try {
      return isDoc ? await getDocFromServer(targetRef) : await getDocsFromServer(targetRef);
    } catch (_) {
      return isDoc ? await getDoc(targetRef) : await getDocs(targetRef);
    }
  }

  async syncNow({ forceAdoptAllLocal = true, showResultToast = true } = {}) {
    if (!this.currentUser || !this.sdk) {
      this.syncStatus = { kind: 'local', message: 'Local only', lastSyncedAt: '', pendingCount: this.pendingSyncCount() };
      this.notify();
      if (showResultToast) this.showToast('Sign in with Google to sync data with cloud', 'info');
      return false;
    }
    if (this.syncBusy) {
      if (showResultToast) this.showToast('Cloud sync is already in progress...', 'info');
      return false;
    }
    this.syncBusy = true;
    const uid = this.currentUser.uid;
    const { fsMod, db } = this.sdk;
    const userDoc = fsMod.doc(db, 'users', uid);

    this.resetLocalStateIfSwitchedAccount(uid);

    this.syncStatus = { kind: 'syncing', message: 'Syncing private cloud data...', lastSyncedAt: '', pendingCount: this.pendingSyncCount() };
    this.notify();

    try {
      // 1. Flush pending deletes first
      const pendingDeletes = [...this.pendingDeletes];
      for (let i = 0; i < pendingDeletes.length; i += 150) {
        const chunk = pendingDeletes.slice(i, i + 150);
        const batch = fsMod.writeBatch(db);
        for (const key of chunk) {
          const [col, ...rest] = key.split(':');
          const docId = rest.join(':');
          if (col && docId) {
            batch.delete(fsMod.doc(userDoc, col, docId));
          }
        }
        await batch.commit();
        for (const key of chunk) {
          const [col, ...rest] = key.split(':');
          this.clearPendingDelete(col, rest.join(':'));
        }
      }

      // 2. Pull this signed-in user's isolated cloud workspace state
      const [
        settingsSnap,
        customersSnap,
        loansSnap,
        inspectionsSnap,
        externalInspectionsSnap,
        paymentsSnap,
        receivablesSnap,
        holidaysSnap,
        photosSnap
      ] = await Promise.all([
        this.fetchServerOrDefault(fsMod.doc(userDoc, 'settings', 'main'), true),
        this.fetchServerOrDefault(fsMod.collection(userDoc, 'customers')),
        this.fetchServerOrDefault(fsMod.collection(userDoc, 'loans')),
        this.fetchServerOrDefault(fsMod.collection(userDoc, 'inspections')),
        this.fetchServerOrDefault(fsMod.collection(userDoc, 'externalInspections')),
        this.fetchServerOrDefault(fsMod.collection(userDoc, 'payments')),
        this.fetchServerOrDefault(fsMod.collection(userDoc, 'receivables')),
        this.fetchServerOrDefault(fsMod.collection(userDoc, 'holidays')),
        this.fetchServerOrDefault(fsMod.collection(userDoc, 'photos'))
      ]);

      const pendingUpserts = this.pendingUpserts;
      const deletedSet = this.pendingDeletes;

      const mapSnap = (snap, normalizer) =>
        snap.docs.map((d) => normalizer({ ...d.data(), id: d.data().id || d.id }));

      let remoteCustomers = mapSnap(customersSnap, normalizeCustomer);
      let remoteLoans = mapSnap(loansSnap, normalizeLoan);
      let remoteInspections = mapSnap(inspectionsSnap, normalizeInspection);
      const remoteExternalInspections = mapSnap(externalInspectionsSnap, normalizeExternalInspection);
      let remotePayments = mapSnap(paymentsSnap, normalizePayment);
      let remoteReceivables = mapSnap(receivablesSnap, normalizeReceivable);
      let remoteHolidays = mapSnap(holidaysSnap, normalizeHoliday);
      let remotePhotos = mapSnap(photosSnap, normalizePhoto);
      let remoteSettings = settingsSnap.exists()
        ? createDefaultSettings({
            ...settingsSnap.data(),
            cloudStorage: scrubCloudStorageTokens(settingsSnap.data()?.cloudStorage || {})
          })
        : null;

      // One-time migration fallback from legacy workspaces/shared ONLY for this user's own records (userId == uid)
      const userWorkspaceIsEmpty =
        !remoteSettings &&
        remoteCustomers.length === 0 &&
        remoteLoans.length === 0 &&
        remoteInspections.length === 0 &&
        remoteExternalInspections.length === 0 &&
        remotePayments.length === 0 &&
        remoteReceivables.length === 0 &&
        remoteHolidays.length === 0 &&
        remotePhotos.length === 0;

      if (userWorkspaceIsEmpty) {
        try {
          const sharedDoc = fsMod.doc(db, 'workspaces', 'shared');
          const ownQ = (colName) => fsMod.query(fsMod.collection(sharedDoc, colName), fsMod.where('userId', '==', uid));
          const [lSet, lCust, lLoan, lInsp, lPay, lRec, lHol, lPho] = await Promise.all([
            this.fetchServerOrDefault(fsMod.doc(sharedDoc, 'settings', 'main'), true),
            this.fetchServerOrDefault(ownQ('customers')),
            this.fetchServerOrDefault(ownQ('loans')),
            this.fetchServerOrDefault(ownQ('inspections')),
            this.fetchServerOrDefault(ownQ('payments')),
            this.fetchServerOrDefault(ownQ('receivables')),
            this.fetchServerOrDefault(ownQ('holidays')),
            this.fetchServerOrDefault(ownQ('photos'))
          ]);
          const ownSettingsExists = lSet.exists() && lSet.data()?.userId === uid;
          const hasLegacyOwn = ownSettingsExists || !lCust.empty || !lLoan.empty || !lInsp.empty || !lPay.empty || !lRec.empty || !lHol.empty || !lPho.empty;
          if (hasLegacyOwn) {
            if (ownSettingsExists) {
              remoteSettings = createDefaultSettings({
                ...lSet.data(),
                cloudStorage: scrubCloudStorageTokens(lSet.data()?.cloudStorage || {}),
                userId: uid
              });
            }
            remoteCustomers = mapSnap(lCust, normalizeCustomer);
            remoteLoans = mapSnap(lLoan, normalizeLoan);
            remoteInspections = mapSnap(lInsp, normalizeInspection);
            remotePayments = mapSnap(lPay, normalizePayment);
            remoteReceivables = mapSnap(lRec, normalizeReceivable);
            remoteHolidays = mapSnap(lHol, normalizeHoliday);
            remotePhotos = mapSnap(lPho, normalizePhoto);
          }
        } catch (_) {}
      }

      const pushOps = [];

      const settingsResolution = resolveSyncedSettings({
        uid,
        localSettings: this.settings,
        remoteSettings,
        hasPendingSettingsUpsert: pendingUpserts.has('settings:main'),
        isLegacySharedMigration: userWorkspaceIsEmpty
      });
      const mergedSettings = settingsResolution.mergedSettings;
      if (settingsResolution.clearPendingUpsert) {
        this.clearPendingUpsert('settings', 'main');
      }
      if (settingsResolution.shouldPush) {
        pushOps.push({ col: 'settings', id: 'main', payload: toFirestoreSettings(mergedSettings, uid) });
      }
      const userEmail = this.currentUser?.email || '';
      this.settingsSyncStatus = {
        kind: settingsResolution.syncState,
        accountEmail: userEmail,
        lastSyncedAt: new Date().toISOString(),
        lastSettingsUpdatedAt: mergedSettings.updatedAt || '',
        message: settingsResolution.syncState === 'restored'
          ? `Settings restored from ${userEmail || 'Google account'}.`
          : settingsResolution.syncState === 'conflict'
            ? `Settings conflict resolved with ${userEmail || 'Google account'}.`
            : `Settings synchronized with ${userEmail || 'Google account'}.`,
        conflictNote: settingsResolution.conflictNote || ''
      };

      const mergeCollection = (col, localList, remoteList, serializer, shouldPush = true) => {
        const localMap = new Map(localList.map((x) => [x.id, x]));
        const remoteMap = new Map(remoteList.map((x) => [x.id, x]));
        const allIds = [...new Set([...localMap.keys(), ...remoteMap.keys()])];
        const result = [];
        for (const id of allIds) {
          if (deletedSet.has(`${col}:${id}`)) continue;
          const local = localMap.get(id);
          const remote = remoteMap.get(id);
          if (local && !remote) {
            const adopted = { ...local, userId: uid };
            const needsPush = userWorkspaceIsEmpty || forceAdoptAllLocal || local.userId !== uid || pendingUpserts.has(`${col}:${id}`);
            if (shouldPush && needsPush) {
              pushOps.push({ col, id, payload: serializer(adopted, uid) });
            }
            result.push(adopted);
          } else if (!local && remote) {
            if (userWorkspaceIsEmpty && shouldPush) {
              pushOps.push({ col, id, payload: serializer({ ...remote, userId: uid }, uid) });
            }
            result.push(remote);
          } else if (local && remote) {
            const localStamp = local.updatedAt || local.createdAt || '';
            const remoteStamp = remote.updatedAt || remote.createdAt || '';
            const localPending = pendingUpserts.has(`${col}:${id}`) || local.userId !== uid;
            if (localPending || localStamp > remoteStamp) {
              const adopted = { ...local, userId: uid };
              if (shouldPush) {
                pushOps.push({ col, id, payload: serializer(adopted, uid) });
              }
              result.push(adopted);
            } else {
              if (userWorkspaceIsEmpty && shouldPush) {
                pushOps.push({ col, id, payload: serializer({ ...remote, userId: uid }, uid) });
              }
              result.push(remote);
            }
          }
        }
        return result;
      };

      const prevPhotos = this.photos;
      this.settings = mergedSettings;
      this.customers = mergeCollection('customers', this.customers, remoteCustomers, toFirestoreCustomer);
      this.loans = mergeCollection('loans', this.loans, remoteLoans, toFirestoreLoan);
      this.inspections = mergeCollection('inspections', this.inspections, remoteInspections, toFirestoreInspection);
      this.externalInspections = mergeCollection(
        'externalInspections',
        this.externalInspections,
        remoteExternalInspections,
        toFirestoreExternalInspection
      );
      this.payments = mergeCollection('payments', this.payments, remotePayments, toFirestorePayment);
      this.receivables = mergeCollection('receivables', this.receivables, remoteReceivables, toFirestoreReceivable);
      this.holidays = mergeCollection('holidays', this.holidays, remoteHolidays, toFirestoreHoliday);
      this.photos = this.preserveCachedPhotoDataUrls(
        mergeCollection('photos', this.photos, remotePhotos, toFirestorePhoto, false),
        prevPhotos
      );
      this.saveLocalData();
      this.notify();

      let syncedCount = 0;
      for (let i = 0; i < pushOps.length; i += 150) {
        const chunk = pushOps.slice(i, i + 150);
        const batch = fsMod.writeBatch(db);
        for (const op of chunk) {
          batch.set(fsMod.doc(userDoc, op.col, op.id), op.payload, { merge: true });
        }
        await batch.commit();
        for (const op of chunk) {
          this.clearPendingUpsert(op.col, op.id);
        }
        syncedCount += chunk.length;
      }

      const remotePhotoIds = new Set(remotePhotos.map((p) => p.id));
      const photosToPush = this.photos.filter(
        (ph) => userWorkspaceIsEmpty || pendingUpserts.has(`photos:${ph.id}`) || !remotePhotoIds.has(ph.id) || ph.userId !== uid
      );
      for (const ph of photosToPush) {
        try {
          await fsMod.setDoc(fsMod.doc(userDoc, 'photos', ph.id), toFirestorePhoto(ph, uid), { merge: true });
          this.clearPendingUpsert('photos', ph.id);
          syncedCount++;
        } catch (_) {}
      }

      await this.flushVaultWrites();

      const now = new Date().toISOString();
      this.syncStatus = { kind: 'synced', message: 'Synced', lastSyncedAt: now, pendingCount: this.pendingSyncCount() };
      if (showResultToast) {
        this.showToast(
          syncedCount > 0 ? `Synced ${syncedCount} item(s) — all cloud data up to date` : 'All cloud & PC data is up to date',
          'success'
        );
      }
      this.notify();
      void (async () => {
        if (this.settings.cloudStorage?.googleDriveEnabled) {
          await this.resolveValidDriveToken(false, { allowSystemSilent: true, allowInteractive: false });
        }
        await this.hydrateDrivePhotos();
        if (this.settings.cloudStorage?.googleDriveEnabled && this.hasActiveDriveSession()) {
          await this.syncPendingPhotosToGoogleDrive({ interactiveIfNeeded: false });
        }
      })();
      return true;
    } catch (err) {
      await this.flushVaultWrites();
      const msg = friendlyError(err);
      this.syncStatus = { kind: 'error', message: msg, lastSyncedAt: this.syncStatus.lastSyncedAt, pendingCount: this.pendingSyncCount() };
      if (showResultToast) this.showToast(msg, 'error');
      this.notify();
      return false;
    } finally {
      this.syncBusy = false;
    }
  }

  async setupFirestoreSync(uid) {
    this.detachFirestoreSync();
    this.activeUserId = uid;
    this.resetLocalStateIfSwitchedAccount(uid);
    await this.syncNow({ forceAdoptAllLocal: true, showResultToast: true });
    if (this.currentUser?.uid !== uid || !this.sdk) return;

    const { fsMod, db } = this.sdk;
    const userDoc = fsMod.doc(db, 'users', uid);

    this.unsubSnapshotListeners.push(
      fsMod.onSnapshot(
        fsMod.doc(userDoc, 'settings', 'main'),
        (snap) => {
          if (snap.exists() && !this.pendingUpserts.has('settings:main')) {
            const remoteData = snap.data() || {};
            const remoteUpdated = String(remoteData.updatedAt || '');
            const localUpdated = String(this.settings.updatedAt || '');
            const rMs = parseIsoEpochMs(remoteUpdated);
            const lMs = parseIsoEpochMs(localUpdated);
            const shouldApply = !localUpdated || !remoteUpdated || (rMs !== null && lMs !== null ? rMs >= lMs : remoteUpdated >= localUpdated);
            if (shouldApply) {
              this.settings = createDefaultSettings({
                ...remoteData,
                cloudStorage: scrubCloudStorageTokens(remoteData.cloudStorage || {}),
                userId: uid
              });
              const email = this.currentUser?.email || '';
              this.settingsSyncStatus = {
                kind: localUpdated && remoteUpdated !== localUpdated ? 'restored' : 'synced',
                accountEmail: email,
                lastSyncedAt: new Date().toISOString(),
                lastSettingsUpdatedAt: this.settings.updatedAt || '',
                message: `Settings synchronized with ${email || 'Google account'}.`,
                conflictNote: ''
              };
              this.saveLocalData();
              this.notify();
            }
          }
        },
        (err) => {
          this.syncStatus = { kind: 'error', message: friendlyError(err), lastSyncedAt: this.syncStatus.lastSyncedAt, pendingCount: this.pendingSyncCount() };
          this.settingsSyncStatus = {
            ...this.settingsSyncStatus,
            kind: 'error',
            message: friendlyError(err)
          };
          this.notify();
        }
      )
    );

    const attachCollection = (colName, normalizer, assignFn) => {
      this.unsubSnapshotListeners.push(
        fsMod.onSnapshot(
          fsMod.collection(userDoc, colName),
          (snap) => {
            if (snap.empty && snap.metadata.fromCache) return;
            const remote = snap.docs.map((d) => normalizer({ ...d.data(), id: d.data().id || d.id }));
            assignFn(remote);
            this.saveLocalData();
            this.notify();
          },
          (err) => {
            this.syncStatus = { kind: 'error', message: friendlyError(err), lastSyncedAt: this.syncStatus.lastSyncedAt, pendingCount: this.pendingSyncCount() };
            this.notify();
          }
        )
      );
    };

    attachCollection('customers', normalizeCustomer, (r) => {
      this.customers = this.mergeSnapshotWithPending('customers', r, this.customers);
    });
    attachCollection('loans', normalizeLoan, (r) => {
      this.loans = this.mergeSnapshotWithPending('loans', r, this.loans);
    });
    attachCollection('inspections', normalizeInspection, (r) => {
      this.inspections = this.mergeSnapshotWithPending('inspections', r, this.inspections);
    });
    attachCollection('externalInspections', normalizeExternalInspection, (r) => {
      this.externalInspections = this.mergeSnapshotWithPending('externalInspections', r, this.externalInspections);
    });
    attachCollection('payments', normalizePayment, (r) => {
      this.payments = this.mergeSnapshotWithPending('payments', r, this.payments);
    });
    attachCollection('receivables', normalizeReceivable, (r) => {
      this.receivables = this.mergeSnapshotWithPending('receivables', r, this.receivables);
    });
    attachCollection('holidays', normalizeHoliday, (r) => {
      this.holidays = this.mergeSnapshotWithPending('holidays', r, this.holidays);
    });
    attachCollection('photos', normalizePhoto, (r) => {
      const merged = this.mergeSnapshotWithPending('photos', r, this.photos);
      this.photos = this.preserveCachedPhotoDataUrls(merged, this.photos);
      if (this.photos.some((p) => p.cloudUrl && (!p.dataUrl || !p.dataUrl.includes('base64,')))) {
        void this.hydrateDrivePhotos();
      }
    });
  }

  async commitOpsToCloud(ops, toastOk, toastLocal) {
    await this.flushVaultWrites();
    const uid = this.currentUser?.uid || 'local';
    if (!this.currentUser || !this.sdk) {
      this.syncStatus = { kind: 'local', message: 'Local only', lastSyncedAt: '', pendingCount: this.pendingSyncCount() };
      if (toastLocal) this.showToast(toastLocal, 'info');
      this.notify();
      return;
    }
    const navigatorOffline = typeof navigator !== 'undefined' && navigator.onLine === false;
    if (!this.isOnline || navigatorOffline) {
      this.syncStatus = {
        kind: 'error',
        message: 'Offline — saved to PC vault and queued for sync',
        lastSyncedAt: this.syncStatus.lastSyncedAt,
        pendingCount: this.pendingSyncCount()
      };
      this.showToast('Offline — saved to PC vault and queued for cloud sync', 'info');
      this.notify();
      return;
    }
    const { fsMod, db } = this.sdk;
    const userDoc = fsMod.doc(db, 'users', uid);
    try {
      for (let i = 0; i < ops.length; i += 200) {
        const chunk = ops.slice(i, i + 200);
        const batch = fsMod.writeBatch(db);
        for (const op of chunk) {
          const ref = fsMod.doc(userDoc, op.col, op.id);
          if (op.type === 'delete') {
            batch.delete(ref);
          } else {
            const serializer = docSerializer(op.col);
            batch.set(ref, serializer(op.data, uid), { merge: true });
          }
        }
        const commitPromise = batch.commit();
        let timerId = null;
        const outcome = await Promise.race([
          commitPromise.then(() => 'committed'),
          new Promise((resolve) => {
            timerId = setTimeout(() => resolve('timeout'), 12000);
          })
        ]);
        if (timerId) clearTimeout(timerId);
        if (outcome === 'timeout') {
          commitPromise
            .then(async () => {
              for (const op of chunk) {
                if (op.type === 'delete') this.clearPendingDelete(op.col, op.id);
                else this.clearPendingUpsert(op.col, op.id);
              }
              await this.flushVaultWrites();
              this.syncStatus = { kind: 'synced', message: 'Synced', lastSyncedAt: new Date().toISOString(), pendingCount: this.pendingSyncCount() };
              this.notify();
            })
            .catch(() => {});
          this.syncStatus = {
            kind: 'error',
            message: 'Cloud sync delayed — saved to PC vault and queued',
            lastSyncedAt: this.syncStatus.lastSyncedAt,
            pendingCount: this.pendingSyncCount()
          };
          this.showToast('Saved on PC — cloud sync will finish when connection responds', 'info');
          this.notify();
          return;
        }
        for (const op of chunk) {
          if (op.type === 'delete') this.clearPendingDelete(op.col, op.id);
          else this.clearPendingUpsert(op.col, op.id);
        }
      }
      await this.flushVaultWrites();
      this.syncStatus = { kind: 'synced', message: 'Synced', lastSyncedAt: new Date().toISOString(), pendingCount: this.pendingSyncCount() };
      if (toastOk) this.showToast(toastOk, 'success');
    } catch (err) {
      const msg = friendlyError(err);
      this.syncStatus = { kind: 'error', message: msg, lastSyncedAt: this.syncStatus.lastSyncedAt, pendingCount: this.pendingSyncCount() };
      this.showToast(`Saved on PC — ${msg}`, 'info');
    }
    this.notify();
  }

  // --- Media & Google Drive ---
  clearProactiveDriveRefreshTimer() {
    if (this._driveRefreshTimer) {
      clearTimeout(this._driveRefreshTimer);
      this._driveRefreshTimer = null;
    }
  }

  scheduleProactiveDriveRefresh(expiresAt = getCachedDriveTokenExpiresAt()) {
    this.clearProactiveDriveRefreshTimer();
    if (!this.currentUser || !this.settings.cloudStorage?.googleDriveEnabled) return;
    const hasOfflineEngine = typeof window !== 'undefined' && typeof window.electronAPI?.driveRefreshOffline === 'function';
    if (!hasOfflineEngine || !this.driveOfflineStatus?.hasRefreshToken) return;
    const exp = Number(expiresAt) || 0;
    if (!exp) return;
    const delayMs = Math.max(30 * 1000, Math.min(55 * 60 * 1000, exp - Date.now() - 5 * 60 * 1000));
    const t = setTimeout(() => {
      this._driveRefreshTimer = null;
      if (this.currentUser && this.settings.cloudStorage?.googleDriveEnabled) {
        void this.resolveValidDriveToken(true, { allowSystemSilent: true, allowInteractive: false });
      }
    }, delayMs);
    if (typeof t?.unref === 'function') {
      t.unref();
    }
    this._driveRefreshTimer = t;
  }

  async refreshDriveOfflineStatus() {
    if (typeof window === 'undefined' || typeof window.electronAPI?.driveGetOfflineConfig !== 'function') {
      return this.driveOfflineStatus;
    }
    try {
      const uid = this.currentUser?.uid || this.lastUid || '';
      const status = await window.electronAPI.driveGetOfflineConfig(uid);
      if (status && typeof status === 'object') {
        this.driveOfflineStatus = {
          ...this.driveOfflineStatus,
          ...status,
          supported: true
        };
      }
    } catch (_) {}
    return this.driveOfflineStatus;
  }

  async saveDesktopOAuthConfig(clientId, clientSecret) {
    if (typeof window === 'undefined' || typeof window.electronAPI?.driveSaveOfflineConfig !== 'function') {
      return { ok: false, message: 'Desktop OAuth configuration is available on GoldDesk Desktop.' };
    }
    try {
      const status = await window.electronAPI.driveSaveOfflineConfig({ clientId, clientSecret });
      this.driveOfflineStatus = { ...this.driveOfflineStatus, ...status, supported: true };
      this.notify();
      return {
        ok: true,
        status: this.driveOfflineStatus,
        message: 'Desktop OAuth credentials saved securely in Windows Credential Storage.'
      };
    } catch (err) {
      return {
        ok: false,
        message: sanitizeErrorMessage(err, 'Failed saving Desktop OAuth configuration.')
      };
    }
  }

  async clearDesktopOAuthConfig() {
    if (typeof window === 'undefined' || typeof window.electronAPI?.driveClearOfflineConfig !== 'function') {
      return { ok: false };
    }
    try {
      const status = await window.electronAPI.driveClearOfflineConfig();
      this.driveOfflineStatus = { ...this.driveOfflineStatus, ...status, supported: true };
      this.notify();
      return { ok: true };
    } catch (_) {
      return { ok: false };
    }
  }

  async restoreAndRefreshDriveSession() {
    await this.refreshDriveOfflineStatus();
    if (!this.currentUser || !this.settings.cloudStorage?.googleDriveEnabled) {
      return null;
    }
    const token = await this.resolveValidDriveToken(false, { allowSystemSilent: true, allowInteractive: false });
    if (token) {
      void this.hydrateDrivePhotos();
      void this.syncPendingPhotosToGoogleDrive({ interactiveIfNeeded: false });
    }
    return token;
  }

  hasActiveDriveSession() {
    const volatile = Boolean(getCachedDriveToken() || (getVolatileCloudTokens().googleDriveAccessToken || '').trim());
    if (volatile) return true;
    return Boolean(this.driveOfflineStatus?.hasRefreshToken && !this.driveOfflineStatus?.revoked);
  }

  async resolveValidDriveToken(
    forceRefresh = false,
    { allowSystemSilent = false, allowInteractive = false } = {}
  ) {
    if (!this.currentUser) return null;
    const hasOfflineRefreshFn = typeof window !== 'undefined' && typeof window.electronAPI?.driveRefreshOffline === 'function';
    const hasVolatileCached = Boolean(getCachedDriveToken());
    const expiringSoon = Boolean(
      hasOfflineRefreshFn &&
      this.driveOfflineStatus?.hasRefreshToken &&
      hasVolatileCached &&
      isCachedDriveTokenExpiringSoon(5 * 60 * 1000)
    );

    if (!forceRefresh && !expiringSoon) {
      const cached = getCachedDriveToken();
      if (cached) {
        this.scheduleProactiveDriveRefresh(getCachedDriveTokenExpiresAt());
        return cached;
      }
    } else if (forceRefresh) {
      setCachedDriveToken(null);
    }

    const manual = (getVolatileCloudTokens().googleDriveAccessToken || '').trim();
    if (manual) return manual;

    if (!this.settings.cloudStorage?.googleDriveEnabled) {
      return null;
    }

    if (!forceRefresh && !expiringSoon && hasDesktopVault()) {
      try {
        const sessionRes = await window.electronAPI.vaultRead('session');
        const sessionRaw = sessionRes?.ok ? (sessionRes.payload ?? sessionRes.data) : null;
        if (sessionRaw) {
          const sess = typeof sessionRaw === 'string' ? JSON.parse(sessionRaw) : sessionRaw;
          const sameUser = !sess?.uid || sess.uid === this.currentUser.uid;
          if (sameUser && sess?.driveToken && restoreCachedDriveToken(sess.driveToken, sess.driveTokenExpiresAt)) {
            const restored = getCachedDriveToken();
            if (restored) {
              this.scheduleProactiveDriveRefresh(getCachedDriveTokenExpiresAt());
              return restored;
            }
          }
        }
      } catch (_) {}
    }

    const hint = (this.settings.cloudStorage?.googleDriveAccountEmail || this.currentUser?.email || '').trim();
    const uid = this.currentUser?.uid || this.lastUid || '';
    try {
      const refreshed = await refreshDriveToken({
        loginHint: hint,
        uid,
        forceRefresh: Boolean(forceRefresh || expiringSoon),
        allowSystemSilent,
        allowInteractive
      });
      if (refreshed?.ok && refreshed.accessToken) {
        this.driveOfflineStatus = {
          ...this.driveOfflineStatus,
          hasRefreshToken: Boolean(refreshed.hasRefreshToken || this.driveOfflineStatus?.hasRefreshToken),
          revoked: false,
          transientError: false,
          lastRefreshError: ''
        };
        this.scheduleProactiveDriveRefresh(refreshed.expiresAt || getCachedDriveTokenExpiresAt());
        await this.persistDriveSessionVault(hint);
        this.notify();
        return refreshed.accessToken;
      }
      if (refreshed?.transient) {
        this.driveOfflineStatus = {
          ...this.driveOfflineStatus,
          transientError: true,
          revoked: false,
          hasRefreshToken: Boolean(refreshed.hasRefreshToken ?? this.driveOfflineStatus?.hasRefreshToken),
          lastRefreshError: String(refreshed.error || '')
        };
        this.notify();
        return null;
      }
      if (refreshed?.revoked || refreshed?.invalidClient) {
        this.clearProactiveDriveRefreshTimer();
        this.driveOfflineStatus = {
          ...this.driveOfflineStatus,
          hasRefreshToken: false,
          revoked: Boolean(refreshed.revoked),
          transientError: false,
          lastRefreshError: String(refreshed.error || '')
        };
        this.notify();
        return null;
      }
      if (refreshed?.error) {
        this.driveOfflineStatus = {
          ...this.driveOfflineStatus,
          transientError: false,
          lastRefreshError: String(refreshed.error || '')
        };
      }
    } catch (_) {}
    return null;
  }

  async uploadBytesToDriveWithRetry(fileName, dataUrl, mimeType = 'image/jpeg') {
    if (!this.currentUser) return '';
    let token = await this.resolveValidDriveToken(false, { allowSystemSilent: true, allowInteractive: false });
    if (!token) return '';
    let folderId = this.settings.cloudStorage?.googleDriveFolderId || '';
    if (!folderId) {
      folderId = await findOrCreateDriveFolder(token);
      if (folderId) {
        this.settings = createDefaultSettings({
          ...this.settings,
          cloudStorage: scrubCloudStorageTokens({ ...this.settings.cloudStorage, googleDriveFolderId: folderId })
        });
        this.saveLocalData();
      }
    }
    const res1 = await uploadDataUrlToDrive(token, fileName, dataUrl, folderId, mimeType);
    if (res1.link) return res1.link;
    if (res1.status === 404 && folderId) {
      const newFolder = await findOrCreateDriveFolder(token);
      if (newFolder) {
        this.settings = createDefaultSettings({
          ...this.settings,
          cloudStorage: scrubCloudStorageTokens({ ...this.settings.cloudStorage, googleDriveFolderId: newFolder })
        });
        this.saveLocalData();
        const res2 = await uploadDataUrlToDrive(token, fileName, dataUrl, newFolder, mimeType);
        if (res2.link) return res2.link;
      }
    } else if (res1.status === 401 || res1.status === 403) {
      if (res1.status === 401) {
        void this.clearDriveSessionVault();
      }
      const freshToken = await this.resolveValidDriveToken(true, { allowSystemSilent: true, allowInteractive: false });
      if (freshToken) {
        let retryFolderId = this.settings.cloudStorage?.googleDriveFolderId || '';
        if (!retryFolderId) {
          retryFolderId = await findOrCreateDriveFolder(freshToken);
          if (retryFolderId) {
            this.settings = createDefaultSettings({
              ...this.settings,
              cloudStorage: scrubCloudStorageTokens({ ...this.settings.cloudStorage, googleDriveFolderId: retryFolderId })
            });
            this.saveLocalData();
          }
        }
        const retryRes = await uploadDataUrlToDrive(freshToken, fileName, dataUrl, retryFolderId, mimeType);
        if (retryRes.link) return retryRes.link;
      }
      if (!this.driveOfflineStatus?.transientError) {
        this.showToast('Google Drive session expired — reconnect Google Drive in Settings', 'info');
      }
    }
    return '';
  }

  async saveMediaFile(file, { type, loanId = '', customerId = '', ledger = '' }) {
    const processed = await processUploadedMediaFile(file, type);
    const uid = this.currentUser?.uid || 'local';
    const now = new Date().toISOString();
    const id = shortUuid('img');
    const isPdf = processed.mimeType === 'application/pdf';
    const ext = isPdf ? 'pdf' : 'jpg';
    let storageProvider = 'local';
    let cloudUrl = '';

    let driveSyncPending = false;
    if (this.currentUser && this.settings.cloudStorage?.googleDriveEnabled && (processed.mimeType === 'image/jpeg' || isPdf)) {
      const prefix = ledger || customerId || 'Photo';
      const uploadName = `GoldDesk_${prefix}_${type}_${id}.${ext}`;
      const driveUrl = await this.uploadBytesToDriveWithRetry(uploadName, processed.dataUrl, processed.mimeType);
      if (driveUrl) {
        storageProvider = 'gdrive';
        cloudUrl = driveUrl;
      } else {
        driveSyncPending = true;
      }
    }

    const photo = normalizePhoto({
      id,
      userId: uid,
      loanId,
      customerId,
      ledger,
      type,
      mimeType: processed.mimeType,
      dataUrl: processed.dataUrl,
      storageProvider,
      cloudUrl,
      filename: processed.filename,
      createdAt: now
    });

    this.photos = [photo, ...this.photos];
    this.markPendingUpsert('photos', id);
    this.saveLocalData();
    await this.commitOpsToCloud([{ type: 'set', col: 'photos', id, data: photo }], null, null);
    if (driveSyncPending) {
      this.showToast('Saved on PC — reconnect Google Drive in Settings so mobile & other devices can view it', 'info');
    }
    return photo;
  }

  async connectGoogleDrive(preferredEmail = '', forceSelectAccount = false) {
    if (!this.currentUser) {
      return { ok: false, message: 'Sign in with an approved Google account first before connecting Google Drive.' };
    }
    if (typeof window !== 'undefined' && window.electronAPI?.isDesktop) {
      this.showToast('Opened Google Drive authorization in your default browser — approve access there to return to GoldDesk.', 'info');
    }
    if (forceSelectAccount) {
      setCachedDriveToken(null);
    }
    try {
      const authRes = await authorizeGoogleDrivePopup(preferredEmail, forceSelectAccount, {
        forceConsent: true,
        uid: this.currentUser?.uid || ''
      });
      const accessToken = authRes?.accessToken || '';
      if (!accessToken) {
        return { ok: false, message: 'Google did not return a Drive access token. Check your Desktop OAuth credentials in Settings.' };
      }
      const info = await fetchDriveUserInfo(accessToken);
      if (!info.ok) return { ok: false, message: info.error };
      const prevEmail = (this.settings.cloudStorage?.googleDriveAccountEmail || '').trim().toLowerCase();
      const nextEmail = (info.email || '').trim().toLowerCase();
      const existingFolder = prevEmail && nextEmail && prevEmail === nextEmail
        ? this.settings.cloudStorage.googleDriveFolderId
        : '';
      const folderId = (await findOrCreateDriveFolder(accessToken)) || existingFolder;
      this.failedDriveHydrateIds.clear();
      await this.persistDriveSessionVault(info.email);
      await this.refreshDriveOfflineStatus();
      this.scheduleProactiveDriveRefresh(authRes?.expiresAt || getCachedDriveTokenExpiresAt());
      await this.saveSettings({
        ...this.settings,
        cloudStorage: scrubCloudStorageTokens({
          ...this.settings.cloudStorage,
          googleDriveEnabled: true,
          googleDriveAccountName: info.name,
          googleDriveAccountEmail: info.email,
          googleDriveFolderId: folderId
        })
      });
      await this.hydrateDrivePhotos();
      const syncRes = await this.syncPendingPhotosToGoogleDrive({ interactiveIfNeeded: false });
      return {
        ok: true,
        displayName: info.name,
        email: info.email,
        hasRefreshToken: Boolean(authRes?.hasRefreshToken || this.driveOfflineStatus?.hasRefreshToken),
        uploadedCount: syncRes.uploaded,
        pendingTotal: syncRes.total
      };
    } catch (err) {
      const raw = String(err?.message || '');
      const msg = raw.toLowerCase().includes('access_denied')
        ? `Google blocked Drive access (access_denied) on project ${LIVE_FIREBASE_PROJECT_ID}. Ensure your approved Google account is authorized in Google Cloud OAuth Consent Screen and try again.`
        : (err?.notConfigured ? raw : sanitizeErrorMessage(err, 'Failed connecting Google Drive.'));
      return { ok: false, notConfigured: Boolean(err?.notConfigured), message: msg };
    }
  }

  async switchGoogleDriveAccount() {
    this.clearProactiveDriveRefreshTimer();
    clearVolatileCloudTokens();
    await this.clearDriveSessionVault();
    if (typeof window !== 'undefined' && typeof window.electronAPI?.driveDisconnectOffline === 'function') {
      await window.electronAPI.driveDisconnectOffline({
        uid: this.currentUser?.uid || this.lastUid || '',
        revoke: false
      }).catch(() => {});
    }
    return this.connectGoogleDrive('', true);
  }

  async disconnectGoogleDrive() {
    this.clearProactiveDriveRefreshTimer();
    clearVolatileCloudTokens();
    await this.clearDriveSessionVault();
    if (typeof window !== 'undefined' && typeof window.electronAPI?.driveDisconnectOffline === 'function') {
      await window.electronAPI.driveDisconnectOffline({
        uid: this.currentUser?.uid || this.lastUid || '',
        revoke: true
      }).catch(() => {});
    }
    await this.refreshDriveOfflineStatus();
    await this.saveSettings({
      ...this.settings,
      cloudStorage: scrubCloudStorageTokens({
        ...this.settings.cloudStorage,
        googleDriveEnabled: false,
        googleDriveAccountName: '',
        googleDriveAccountEmail: '',
        googleDriveFolderId: ''
      })
    });
  }

  async loadDrivePhoto(photoId) {
    const ph = this.photos.find((p) => p.id === photoId);
    if (!ph) return { ok: false, error: 'File record not found.' };
    if (ph.dataUrl && ph.dataUrl.includes('base64,')) return { ok: true, photo: ph };
    const fileId = extractDriveFileId(ph.cloudUrl);
    if (!fileId) return { ok: false, error: 'Missing Google Drive file link.' };
    let token = await this.resolveValidDriveToken(false, { allowSystemSilent: true, allowInteractive: false });
    if (!token) {
      return { ok: false, error: 'Google Drive session unavailable — reconnect Google Drive in Settings to load files stored in Drive.' };
    }
    let res = await downloadDriveFileDataUrl(token, fileId, ph.mimeType || 'image/jpeg');
    if (!res.dataUrl && res.status === 401) {
      void this.clearDriveSessionVault();
      const freshToken = await this.resolveValidDriveToken(true, { allowSystemSilent: true, allowInteractive: false });
      if (freshToken) {
        token = freshToken;
        res = await downloadDriveFileDataUrl(freshToken, fileId, ph.mimeType || 'image/jpeg');
      }
    }
    if (!res.dataUrl) {
      if (res.status === 401 || res.status === 403) {
        if (res.status === 401) void this.clearDriveSessionVault();
        return { ok: false, error: 'Google Drive session expired — reconnect Google Drive in Settings.' };
      }
      this.failedDriveHydrateIds.add(photoId);
      return { ok: false, error: 'Could not download file from Google Drive.' };
    }
    const updated = { ...ph, dataUrl: res.dataUrl };
    this.photos = this.photos.map((x) => (x.id === photoId ? updated : x));
    this.failedDriveHydrateIds.delete(photoId);
    this.saveLocalData();
    this.notify();
    return { ok: true, photo: updated };
  }

  async hydrateDrivePhotos() {
    if (!this.currentUser || this.driveHydrateBusy) return;
    let token = await this.resolveValidDriveToken(false, { allowSystemSilent: false, allowInteractive: false });
    if (!token) return;
    const targets = this.photos
      .filter((ph) => ph.cloudUrl && (!ph.dataUrl || !ph.dataUrl.includes('base64,')) && !this.failedDriveHydrateIds.has(ph.id))
      .slice(0, 25);
    if (targets.length === 0) return;

    this.driveHydrateBusy = true;
    let changed = false;
    let retriedAuth = false;
    try {
      for (const ph of targets) {
        const fileId = extractDriveFileId(ph.cloudUrl);
        if (!fileId) {
          this.failedDriveHydrateIds.add(ph.id);
          continue;
        }
        let res = await downloadDriveFileDataUrl(token, fileId, ph.mimeType || 'image/jpeg');
        if (!res.dataUrl && (res.status === 401 || res.status === 403) && !retriedAuth) {
          retriedAuth = true;
          const fresh = await this.resolveValidDriveToken(true, { allowSystemSilent: false, allowInteractive: false });
          if (fresh) {
            token = fresh;
            res = await downloadDriveFileDataUrl(fresh, fileId, ph.mimeType || 'image/jpeg');
          }
        }
        if (res.dataUrl) {
          this.photos = this.photos.map((x) => (x.id === ph.id ? { ...x, dataUrl: res.dataUrl } : x));
          changed = true;
        } else {
          if (res.status === 401 || res.status === 403) break;
          this.failedDriveHydrateIds.add(ph.id);
        }
      }
      if (changed) {
        this.saveLocalData();
        this.notify();
      }
    } finally {
      this.driveHydrateBusy = false;
    }
  }

  async syncPendingPhotosToGoogleDrive({ interactiveIfNeeded = false } = {}) {
    if (!this.currentUser) {
      this.showToast('Sign in with an approved Google account first', 'info');
      return { uploaded: 0, total: 0 };
    }
    const pending = this.photos.filter(
      (p) => (p.mimeType === 'image/jpeg' || p.mimeType === 'application/pdf') &&
        (p.storageProvider !== 'gdrive' || !p.cloudUrl) &&
        p.dataUrl.includes('base64,')
    );
    if (pending.length === 0) return { uploaded: 0, total: 0 };
    let token = await this.resolveValidDriveToken(false, { allowSystemSilent: true, allowInteractive: false });
    if (!token && interactiveIfNeeded) {
      const hint = (this.settings.cloudStorage?.googleDriveAccountEmail || this.currentUser?.email || '').trim();
      const conn = await this.connectGoogleDrive(hint, false);
      if (conn?.ok) {
        const remainingAfterConnect = this.photos.filter(
          (p) => (p.mimeType === 'image/jpeg' || p.mimeType === 'application/pdf') &&
            (p.storageProvider !== 'gdrive' || !p.cloudUrl) &&
            p.dataUrl.includes('base64,')
        );
        return {
          uploaded: conn.uploadedCount || 0,
          total: pending.length,
          reconnected: true,
          remaining: remainingAfterConnect.length
        };
      }
      token = await this.resolveValidDriveToken(false, { allowSystemSilent: false, allowInteractive: false });
    }
    if (!token) {
      this.showToast('Google Drive session unavailable — reconnect Google Drive in Settings first', 'info');
      return { uploaded: 0, total: pending.length };
    }
    let uploaded = 0;
    const ops = [];
    for (const ph of pending) {
      const mimeType = ph.mimeType === 'application/pdf' ? 'application/pdf' : 'image/jpeg';
      const ext = mimeType === 'application/pdf' ? 'pdf' : 'jpg';
      const prefix = ph.ledger || ph.customerId || 'Photo';
      const uploadName = ph.filename || `GoldDesk_${prefix}_${ph.type}_${ph.id}.${ext}`;
      const driveUrl = await this.uploadBytesToDriveWithRetry(uploadName, ph.dataUrl, mimeType);
      if (driveUrl) {
        const updated = { ...ph, storageProvider: 'gdrive', cloudUrl: driveUrl };
        this.photos = this.photos.map((x) => (x.id === ph.id ? updated : x));
        ops.push({ type: 'set', col: 'photos', id: ph.id, data: updated });
        this.markPendingUpsert('photos', ph.id);
        this.failedDriveHydrateIds.delete(ph.id);
        uploaded++;
      }
    }
    if (ops.length > 0) {
      this.saveLocalData();
      await this.commitOpsToCloud(ops, `Uploaded ${uploaded} file(s) to Google Drive`, null);
    }
    return { uploaded, total: pending.length };
  }

  async testCloudStorageConnection(provider, token) {
    if (provider === 'gdrive') {
      if (!this.currentUser) {
        return { ok: false, message: 'Sign in with an approved Google account first.' };
      }
      const manualToken = String(token || '').trim();
      const alreadyEnabled = Boolean(this.settings.cloudStorage?.googleDriveEnabled);
      const resolved = manualToken || (await this.resolveValidDriveToken(false, { allowSystemSilent: true, allowInteractive: false }));
      if (!resolved) {
        if (this.driveOfflineStatus?.transientError) {
          return {
            ok: false,
            message: this.driveOfflineStatus.lastRefreshError || 'Network error renewing Google Drive session. Saved login will auto-renew when back online.'
          };
        }
        if (this.driveOfflineStatus?.lastRefreshError && alreadyEnabled) {
          return { ok: false, message: this.driveOfflineStatus.lastRefreshError };
        }
        return {
          ok: false,
          message: alreadyEnabled
            ? "Google Drive session expired or requires sign-in — click 'Reconnect Google Drive' once to refresh access."
            : "Click 'Connect Google Drive' first."
        };
      }
      let info = await fetchDriveUserInfo(resolved);
      if (!info.ok && info.status === 401 && !manualToken && alreadyEnabled) {
        void this.clearDriveSessionVault();
        const refreshed = await this.resolveValidDriveToken(true, { allowSystemSilent: true, allowInteractive: false });
        if (refreshed) {
          info = await fetchDriveUserInfo(refreshed);
        }
      }
      if (!info.ok) {
        if (info.status === 401) {
          void this.clearDriveSessionVault();
        }
        return { ok: false, message: info.error };
      }
      return {
        ok: true,
        message: `Connected (${info.email ? `${info.name} · ${info.email}` : info.name})${this.driveOfflineStatus?.hasRefreshToken ? ' · Permanent Offline Auto-Renew Ready' : ''}`
      };
    }
    return testExternalCloudToken(provider, token);
  }

  isPhotoReferencedElsewhere(photoId, excludeLoanIds = new Set(), excludeCustomerIds = new Set()) {
    if (this.loans.some((l) => !excludeLoanIds.has(l.id) && (l.imageIds.includes(photoId) || l.previousImageIds.includes(photoId)))) {
      return true;
    }
    return this.customers.some((c) => !excludeCustomerIds.has(c.id) && (c.photoId === photoId || c.kycPhotoIds.includes(photoId)));
  }

  // --- Customers ---
  async saveCustomer(customer, { newPortraitFile = null, removePortrait = false, newKycFiles = [], removedKycIds = [] } = {}) {
    const uid = this.currentUser?.uid || 'local';
    const now = new Date().toISOString();
    const id = customer.id || shortUuid('cust');

    const existing = this.customers.find((c) => c.id === id);
    const photoIdsToDelete = new Set();
    let resolvedPhotoId = customer.photoId || existing?.photoId || '';

    if (removePortrait && resolvedPhotoId) {
      photoIdsToDelete.add(resolvedPhotoId);
      resolvedPhotoId = '';
    }
    if (newPortraitFile) {
      if (resolvedPhotoId) photoIdsToDelete.add(resolvedPhotoId);
      const savedPortrait = await this.saveMediaFile(newPortraitFile, {
        type: 'customer_photo',
        customerId: id,
        ledger: (customer.name || '').trim()
      });
      resolvedPhotoId = savedPortrait.id;
    }

    const removedSet = new Set(removedKycIds);
    for (const rId of removedSet) photoIdsToDelete.add(rId);
    const retainedKyc = (customer.kycPhotoIds?.length ? customer.kycPhotoIds : (existing?.kycPhotoIds || []))
      .filter((pid) => !removedSet.has(pid));

    for (const file of newKycFiles) {
      const savedKyc = await this.saveMediaFile(file, {
        type: 'customer_kyc',
        customerId: id,
        ledger: (customer.name || '').trim()
      });
      retainedKyc.push(savedKyc.id);
    }

    const item = normalizeCustomer({
      ...customer,
      id,
      userId: uid,
      photoId: resolvedPhotoId,
      kycPhotoIds: retainedKyc,
      links: Array.isArray(customer.links) ? customer.links : (existing?.links || []),
      createdAt: customer.createdAt || existing?.createdAt || now,
      updatedAt: now
    });

    const idx = this.customers.findIndex((c) => c.id === id);
    if (idx >= 0) {
      this.customers = this.customers.map((c, i) => (i === idx ? item : c));
    } else {
      this.customers = [item, ...this.customers];
    }

    const deletablePhotos = [...photoIdsToDelete].filter(
      (pid) => pid !== resolvedPhotoId && !item.kycPhotoIds.includes(pid) && !this.isPhotoReferencedElsewhere(pid, new Set(), new Set([id]))
    );

    const ops = [{ type: 'set', col: 'customers', id, data: item }];
    this.markPendingUpsert('customers', id);
    if (deletablePhotos.length > 0) {
      const delSet = new Set(deletablePhotos);
      this.photos = this.photos.filter((p) => !delSet.has(p.id));
      for (const pid of deletablePhotos) {
        this.markPendingDelete('photos', pid);
        ops.push({ type: 'delete', col: 'photos', id: pid });
      }
    }
    this.saveLocalData();
    await this.commitOpsToCloud(ops, 'Customer saved & synced to cloud', 'Customer saved to PC (local mode)');
    return item;
  }

  getCustomerDeleteImpact(customerId) {
    const customer = this.customers.find((c) => c.id === customerId);
    if (!customer) return null;
    const linkedLoans = this.loans.filter((l) => l.cid === customerId);
    const linkedLoanIds = new Set(linkedLoans.map((l) => l.id));
    const custPhotoSet = new Set([...(customer.photoId ? [customer.photoId] : []), ...customer.kycPhotoIds]);
    const customerPhotos = this.photos.filter((p) => p.customerId === customerId || custPhotoSet.has(p.id));
    const exclusiveLoanPhotos = this.photos.filter(
      (p) => (linkedLoanIds.has(p.loanId) || linkedLoans.some((l) => l.imageIds.includes(p.id))) &&
        !this.isPhotoReferencedElsewhere(p.id, linkedLoanIds, new Set([customerId]))
    );
    const cur = calculateSettlements(this.loans, this.payments, this.settings, this.receivables);
    const after = calculateSettlements(this.loans.filter((l) => l.cid !== customerId), this.payments, this.settings, this.receivables);
    return {
      customer,
      linkedLoans,
      customerPhotos,
      exclusiveLoanPhotos,
      a2AccruedReduction: Math.max(0, cur.a2.accrued - after.a2.accrued),
      helperA1AccruedReduction: Math.max(0, cur.helper.accrued - after.helper.accrued),
      currentA2Paid: cur.a2.paid,
      remainingA2AccruedAfterCascade: after.a2.accrued,
      currentHelperA1Paid: cur.helper.paid,
      remainingHelperA1AccruedAfterCascade: after.helper.accrued
    };
  }

  async deleteCustomer(id, deleteLinkedLoans = false) {
    const customer = this.customers.find((c) => c.id === id);
    if (!customer) return;
    const uid = this.currentUser?.uid || 'local';
    const now = new Date().toISOString();
    const linkedLoans = this.loans.filter((l) => l.cid === id);
    const linkedLoanIds = new Set(linkedLoans.map((l) => l.id));
    const tag = `[Customer deleted: ${customer.name}${customer.mobile ? ` · ${customer.mobile}` : ''}]`;

    const custOnlyPhotoIds = this.photos
      .filter((p) =>
        (p.customerId === id || p.id === customer.photoId || customer.kycPhotoIds.includes(p.id)) &&
        !this.isPhotoReferencedElsewhere(p.id, deleteLinkedLoans ? linkedLoanIds : new Set(), new Set([id]))
      )
      .map((p) => p.id);

    const loanPhotoIds = deleteLinkedLoans
      ? this.photos
          .filter((p) =>
            (linkedLoanIds.has(p.loanId) || linkedLoans.some((l) => l.imageIds.includes(p.id))) &&
            !this.isPhotoReferencedElsewhere(p.id, linkedLoanIds, new Set([id]))
          )
          .map((p) => p.id)
      : [];

    const allDelPhotos = new Set([...custOnlyPhotoIds, ...loanPhotoIds]);
    const ops = [{ type: 'delete', col: 'customers', id }];

    this.customers = this.customers
      .filter((c) => c.id !== id)
      .map((existing) => {
        if ((existing.links || []).some((lk) => lk.targetId === id)) {
          const cleaned = normalizeCustomer({
            ...existing,
            userId: uid !== 'local' ? uid : existing.userId,
            links: (existing.links || []).filter((lk) => lk.targetId !== id),
            updatedAt: now
          });
          ops.push({ type: 'set', col: 'customers', id: cleaned.id, data: cleaned });
          this.markPendingUpsert('customers', cleaned.id);
          return cleaned;
        }
        return existing;
      });
    this.markPendingDelete('customers', id);

    if (deleteLinkedLoans) {
      this.loans = this.loans
        .filter((l) => l.cid !== id)
        .map((existing) => {
          let mod = existing;
          let changed = false;
          if (linkedLoanIds.has(existing.renewedTo)) {
            mod = { ...mod, renewedTo: '', updatedAt: now };
            changed = true;
          }
          if (linkedLoanIds.has(existing.renewedFrom)) {
            mod = { ...mod, renewedFrom: '', updatedAt: now };
            changed = true;
          }
          if (changed) {
            ops.push({ type: 'set', col: 'loans', id: mod.id, data: mod });
            this.markPendingUpsert('loans', mod.id);
          }
          return mod;
        });
      for (const l of linkedLoans) {
        this.markPendingDelete('loans', l.id);
        ops.push({ type: 'delete', col: 'loans', id: l.id });
      }
    } else {
      this.loans = this.loans.map((existing) => {
        if (existing.cid !== id) return existing;
        const nextNotes = existing.notes.includes(tag)
          ? existing.notes
          : [existing.notes, tag].filter(Boolean).join('\n');
        const mod = { ...existing, cid: '', userId: uid !== 'local' ? uid : existing.userId, notes: nextNotes, updatedAt: now };
        ops.push({ type: 'set', col: 'loans', id: mod.id, data: mod });
        this.markPendingUpsert('loans', mod.id);
        return mod;
      });
    }

    if (allDelPhotos.size > 0) {
      this.photos = this.photos.filter((p) => !allDelPhotos.has(p.id));
      for (const pid of allDelPhotos) {
        this.markPendingDelete('photos', pid);
        ops.push({ type: 'delete', col: 'photos', id: pid });
      }
    }
    this.saveLocalData();

    const cloudMsg = deleteLinkedLoans && linkedLoans.length > 0
      ? `Customer & ${linkedLoans.length} linked loan(s) deleted from cloud & PC`
      : 'Customer profile deleted from cloud & PC';
    const localMsg = deleteLinkedLoans && linkedLoans.length > 0
      ? `Customer & ${linkedLoans.length} linked loan(s) deleted from PC`
      : 'Customer deleted from PC (linked loans preserved)';
    await this.commitOpsToCloud(ops, cloudMsg, localMsg);
  }

  async linkCustomers(sourceId, targetId, reason = 'Manual Link') {
    if (!sourceId || !targetId || sourceId === targetId) return false;
    const src = this.customers.find((c) => c.id === sourceId);
    const tgt = this.customers.find((c) => c.id === targetId);
    if (!src || !tgt) return false;
    const uid = this.currentUser?.uid || 'local';
    const now = new Date().toISOString();
    const cleanReason = String(reason || '').trim().slice(0, 120) || 'Manual Link';

    const updatedSrc = normalizeCustomer({
      ...src,
      userId: uid,
      links: [...(src.links || []).filter((lk) => lk.targetId !== targetId), { targetId, reason: cleanReason, createdAt: now }],
      updatedAt: now
    });
    const updatedTgt = normalizeCustomer({
      ...tgt,
      userId: uid,
      links: [...(tgt.links || []).filter((lk) => lk.targetId !== sourceId), { targetId: sourceId, reason: cleanReason, createdAt: now }],
      updatedAt: now
    });

    this.customers = this.customers.map((c) => (c.id === sourceId ? updatedSrc : c.id === targetId ? updatedTgt : c));
    this.markPendingUpsert('customers', sourceId);
    this.markPendingUpsert('customers', targetId);
    this.saveLocalData();
    await this.commitOpsToCloud(
      [
        { type: 'set', col: 'customers', id: sourceId, data: updatedSrc },
        { type: 'set', col: 'customers', id: targetId, data: updatedTgt }
      ],
      'Customers linked & synced to cloud',
      'Customers linked locally on PC'
    );
    return true;
  }

  async unlinkCustomers(sourceId, targetId) {
    if (!sourceId || !targetId) return false;
    const src = this.customers.find((c) => c.id === sourceId);
    const tgt = this.customers.find((c) => c.id === targetId);
    if (!src && !tgt) return false;
    const uid = this.currentUser?.uid || 'local';
    const now = new Date().toISOString();
    const ops = [];

    const updatedSrc = src
      ? normalizeCustomer({
          ...src,
          userId: uid,
          links: (src.links || []).filter((lk) => lk.targetId !== targetId),
          updatedAt: now
        })
      : null;
    const updatedTgt = tgt
      ? normalizeCustomer({
          ...tgt,
          userId: uid,
          links: (tgt.links || []).filter((lk) => lk.targetId !== sourceId),
          updatedAt: now
        })
      : null;

    this.customers = this.customers.map((c) =>
      updatedSrc && c.id === sourceId ? updatedSrc : updatedTgt && c.id === targetId ? updatedTgt : c
    );
    if (updatedSrc) {
      this.markPendingUpsert('customers', sourceId);
      ops.push({ type: 'set', col: 'customers', id: sourceId, data: updatedSrc });
    }
    if (updatedTgt) {
      this.markPendingUpsert('customers', targetId);
      ops.push({ type: 'set', col: 'customers', id: targetId, data: updatedTgt });
    }
    this.saveLocalData();
    await this.commitOpsToCloud(ops, 'Customer link removed & synced', 'Customer link removed on PC');
    return true;
  }

  // --- Loans ---
  async saveLoan(loan, { goldPhotoFile = null, appPhotoFile = null, removedPhotoIds = [] } = {}) {
    const uid = this.currentUser?.uid || 'local';
    const now = new Date().toISOString();
    const todayStr = todayIsoDate();
    const id = loan.id || shortUuid('L');
    const charge = loan.isBankStaff ? 0 : (Number(loan.charge) || 0);
    const alloc = allocateFee(charge, this.settings);

    const removedSet = new Set(removedPhotoIds);
    const updatedImageIds = (loan.imageIds || []).filter((pid) => !removedSet.has(pid));
    const replacedSet = new Set(removedSet);

    if (goldPhotoFile) {
      const oldGold = this.photos.filter((p) => updatedImageIds.includes(p.id) && p.type === 'gold').map((p) => p.id);
      oldGold.forEach((pid) => replacedSet.add(pid));
      const keep = updatedImageIds.filter((pid) => !oldGold.includes(pid));
      const saved = await this.saveMediaFile(goldPhotoFile, { type: 'gold', loanId: id, ledger: (loan.ledger || '').trim() });
      updatedImageIds.splice(0, updatedImageIds.length, ...keep, saved.id);
    }
    if (appPhotoFile) {
      const oldApp = this.photos.filter((p) => updatedImageIds.includes(p.id) && p.type === 'application').map((p) => p.id);
      oldApp.forEach((pid) => replacedSet.add(pid));
      const keep = updatedImageIds.filter((pid) => !oldApp.includes(pid));
      const saved = await this.saveMediaFile(appPhotoFile, { type: 'application', loanId: id, ledger: (loan.ledger || '').trim() });
      updatedImageIds.splice(0, updatedImageIds.length, ...keep, saved.id);
    }

    const item = normalizeLoan({
      ...loan,
      id,
      userId: uid,
      charge,
      received: charge,
      date: loan.date || todayStr,
      renewalStatus: loan.renewalStatus || 'Active',
      imageIds: updatedImageIds,
      alloc,
      renewalHistory: loan.renewalHistory?.length ? loan.renewalHistory : [{ date: todayStr, action: 'Loan registered' }],
      createdAt: loan.createdAt || now,
      updatedAt: now
    });

    const idx = this.loans.findIndex((l) => l.id === id);
    if (idx >= 0) this.loans = this.loans.map((l, i) => (i === idx ? item : l));
    else this.loans = [item, ...this.loans];

    const deletable = [...replacedSet].filter(
      (pid) => !item.imageIds.includes(pid) && !this.isPhotoReferencedElsewhere(pid, new Set([id]))
    );
    const ops = [{ type: 'set', col: 'loans', id, data: item }];
    this.markPendingUpsert('loans', id);
    if (deletable.length > 0) {
      const dSet = new Set(deletable);
      this.photos = this.photos.filter((p) => !dSet.has(p.id));
      for (const pid of deletable) {
        this.markPendingDelete('photos', pid);
        ops.push({ type: 'delete', col: 'photos', id: pid });
      }
    }
    this.saveLocalData();
    await this.commitOpsToCloud(ops, 'Loan saved & synced to cloud', 'Loan saved to PC (local mode)');
    return item;
  }

  getLoanDeleteImpact(loanId) {
    const loan = this.loans.find((l) => l.id === loanId);
    if (!loan) return null;
    const customer = this.customers.find((c) => c.id === loan.cid) || null;
    const allLoanPhotos = this.photos.filter((p) => p.loanId === loanId || loan.imageIds.includes(p.id));
    const exclusivePhotos = allLoanPhotos.filter((p) => !this.isPhotoReferencedElsewhere(p.id, new Set([loanId])));
    const sharedPhotoCount = Math.max(0, allLoanPhotos.length - exclusivePhotos.length);
    const predecessorLoan = loan.renewedFrom ? this.loans.find((l) => l.id === loan.renewedFrom) || null : null;
    const successorLoan = loan.renewedTo ? this.loans.find((l) => l.id === loan.renewedTo) || null : null;
    const cur = calculateSettlements(this.loans, this.payments, this.settings, this.receivables);
    const after = calculateSettlements(this.loans.filter((l) => l.id !== loanId), this.payments, this.settings, this.receivables);
    return {
      loan,
      customer,
      exclusivePhotos,
      sharedPhotoCount,
      predecessorLoan,
      successorLoan,
      a2AccruedReduction: Math.max(0, cur.a2.accrued - after.a2.accrued),
      helperA1AccruedReduction: Math.max(0, cur.helper.accrued - after.helper.accrued),
      currentA2Paid: cur.a2.paid,
      remainingA2AccruedAfterDelete: after.a2.accrued,
      currentHelperA1Paid: cur.helper.paid,
      remainingHelperA1AccruedAfterDelete: after.helper.accrued
    };
  }

  async deleteLoan(id) {
    const loan = this.loans.find((l) => l.id === id);
    if (!loan) return;
    const uid = this.currentUser?.uid || 'local';
    const now = new Date().toISOString();
    const todayStr = todayIsoDate();
    const exclusivePhotoIds = this.photos
      .filter((p) => (p.loanId === id || loan.imageIds.includes(p.id)) && !this.isPhotoReferencedElsewhere(p.id, new Set([id])))
      .map((p) => p.id);

    const ops = [{ type: 'delete', col: 'loans', id }];
    this.loans = this.loans
      .filter((l) => l.id !== id)
      .map((existing) => {
        let mod = existing;
        let changed = false;
        if (existing.renewedTo === id) {
          mod = {
            ...mod,
            renewedTo: '',
            userId: uid !== 'local' ? uid : existing.userId,
            renewalHistory: [...mod.renewalHistory, { date: todayStr, action: `Linked renewal (${loan.ledger}) deleted` }],
            updatedAt: now
          };
          changed = true;
        }
        if (existing.renewedFrom === id) {
          mod = {
            ...mod,
            renewedFrom: '',
            userId: uid !== 'local' ? uid : existing.userId,
            renewalHistory: [...mod.renewalHistory, { date: todayStr, action: `Previous loan (${loan.ledger}) deleted` }],
            updatedAt: now
          };
          changed = true;
        }
        if (changed) {
          ops.push({ type: 'set', col: 'loans', id: mod.id, data: mod });
          this.markPendingUpsert('loans', mod.id);
        }
        return mod;
      });

    this.markPendingDelete('loans', id);
    if (exclusivePhotoIds.length > 0) {
      const eSet = new Set(exclusivePhotoIds);
      this.photos = this.photos.filter((p) => !eSet.has(p.id));
      for (const pid of exclusivePhotoIds) {
        this.markPendingDelete('photos', pid);
        ops.push({ type: 'delete', col: 'photos', id: pid });
      }
    }
    this.saveLocalData();
    await this.commitOpsToCloud(ops, 'Loan deleted from cloud & PC', 'Loan deleted from PC');
  }

  async renewLoan(oldLoanId, { newLedger, newAmount, newDate, newRenewalDate, applyCharge, notes }) {
    const oldLoan = this.loans.find((l) => l.id === oldLoanId);
    if (!oldLoan) throw new Error('Original loan not found');
    const uid = this.currentUser?.uid || 'local';
    const now = new Date().toISOString();
    const todayStr = todayIsoDate();
    const newId = shortUuid('L');
    const { calculateAppraisalFee } = await import('./businessLogic.js');
    const fee = applyCharge ? calculateAppraisalFee(newAmount, this.settings) : 0;
    const alloc = allocateFee(fee, this.settings);

    const newLoan = normalizeLoan({
      id: newId,
      userId: uid,
      cid: oldLoan.cid,
      ledger: String(newLedger || '').trim(),
      loanAccountNumber: oldLoan.loanAccountNumber,
      loanType: normalizeLoanType(oldLoan.loanType),
      bankCustomerId: oldLoan.bankCustomerId,
      altMobile: oldLoan.altMobile,
      nominee: oldLoan.nominee,
      nomineeRelation: oldLoan.nomineeRelation,
      nomineeAge: oldLoan.nomineeAge,
      amount: newAmount,
      charge: fee,
      received: fee,
      date: newDate || todayStr,
      renewal: newRenewalDate,
      renewalStatus: 'Active',
      renewedFrom: oldLoan.id,
      imageIds: [],
      previousImageIds: oldLoan.imageIds,
      notes: notes || '',
      alloc,
      renewalHistory: [{ date: todayStr, action: `Renewal of ${oldLoan.ledger}`, note: notes || '' }],
      createdAt: now,
      updatedAt: now
    });

    const updatedOld = normalizeLoan({
      ...oldLoan,
      userId: uid,
      renewalStatus: 'Renewed',
      renewedTo: newId,
      renewalHistory: [
        ...oldLoan.renewalHistory,
        { date: todayStr, previousDate: oldLoan.renewal, action: `Renewed as ${String(newLedger || '').trim()}`, note: notes || '' }
      ],
      updatedAt: now
    });

    this.loans = [newLoan, ...this.loans.map((l) => (l.id === oldLoanId ? updatedOld : l))];
    this.markPendingUpsert('loans', oldLoanId);
    this.markPendingUpsert('loans', newId);
    this.saveLocalData();
    await this.commitOpsToCloud(
      [
        { type: 'set', col: 'loans', id: oldLoanId, data: updatedOld },
        { type: 'set', col: 'loans', id: newId, data: newLoan }
      ],
      'Loan renewed & synced to cloud',
      'Loan renewed locally on PC'
    );
    return newLoan;
  }

  async closeLoan(loanId, note) {
    const loan = this.loans.find((l) => l.id === loanId);
    if (!loan) return;
    const uid = this.currentUser?.uid || 'local';
    const now = new Date().toISOString();
    const todayStr = todayIsoDate();
    const updated = normalizeLoan({
      ...loan,
      userId: uid,
      renewalStatus: 'Closed Loan',
      renewalHistory: [
        ...loan.renewalHistory,
        { date: todayStr, previousDate: loan.renewal, action: 'Closed Loan', note: note || '' }
      ],
      updatedAt: now
    });
    this.loans = this.loans.map((l) => (l.id === loanId ? updated : l));
    this.markPendingUpsert('loans', loanId);
    this.saveLocalData();
    await this.commitOpsToCloud([{ type: 'set', col: 'loans', id: loanId, data: updated }], 'Loan closed & synced to cloud', 'Loan closed locally on PC');
  }

  // --- Inspections ---
  async saveInspection(inspection) {
    const uid = this.currentUser?.uid || 'local';
    const now = new Date().toISOString();
    const id = inspection.id || shortUuid('IN');
    const rate = Number(inspection.rate) >= 0 ? Number(inspection.rate) : this.settings.packetRate;
    const packets = Math.max(0, Math.trunc(Number(inspection.packets) || 0));
    const charge = packets * rate;
    const existing = this.inspections.find((x) => x.id === id);

    const item = normalizeInspection({
      ...inspection,
      id,
      userId: uid,
      date: inspection.date || todayIsoDate(),
      packets,
      rate,
      charge,
      received: Math.max(0, Number(inspection.received) || 0),
      createdAt: inspection.createdAt || existing?.createdAt || now,
      updatedAt: now
    });
    if (existing) this.inspections = this.inspections.map((x) => (x.id === id ? item : x));
    else this.inspections = [item, ...this.inspections];
    this.markPendingUpsert('inspections', id);
    this.saveLocalData();
    await this.commitOpsToCloud([{ type: 'set', col: 'inspections', id, data: item }], 'Inspection saved & synced to cloud', 'Inspection saved to PC');
    return item;
  }

  async deleteInspection(id) {
    this.inspections = this.inspections.filter((i) => i.id !== id);
    this.markPendingDelete('inspections', id);
    this.saveLocalData();
    await this.commitOpsToCloud([{ type: 'delete', col: 'inspections', id }], 'Inspection deleted from cloud & PC', 'Inspection deleted from PC');
  }

  // --- External Bank Appraiser Inspections (Non-Financial Tracker) ---
  async saveExternalInspection(ext) {
    const uid = this.currentUser?.uid || 'local';
    const now = new Date().toISOString();
    const id = ext.id || shortUuid('EXT');
    const existing = this.externalInspections.find((x) => x.id === id);

    const item = normalizeExternalInspection({
      ...ext,
      id,
      userId: uid,
      createdAt: ext.createdAt || existing?.createdAt || now,
      updatedAt: now
    });
    if (existing) this.externalInspections = this.externalInspections.map((x) => (x.id === id ? item : x));
    else this.externalInspections = [item, ...this.externalInspections];
    this.markPendingUpsert('externalInspections', id);
    this.saveLocalData();
    await this.commitOpsToCloud(
      [{ type: 'set', col: 'externalInspections', id, data: item }],
      'External bank inspection saved & synced',
      'External bank inspection saved to PC'
    );
    return item;
  }

  async deleteExternalInspection(id) {
    this.externalInspections = this.externalInspections.filter((i) => i.id !== id);
    this.markPendingDelete('externalInspections', id);
    this.saveLocalData();
    await this.commitOpsToCloud(
      [{ type: 'delete', col: 'externalInspections', id }],
      'External inspection deleted from cloud & PC',
      'External inspection deleted from PC'
    );
  }

  // --- Payments / Settlements ---
  async recordPayment(payment) {
    const uid = this.currentUser?.uid || 'local';
    const now = new Date().toISOString();
    const cleanDate = payment.date || todayIsoDate();
    const cleanNote = String(payment.note || '').trim();
    const id = payment.id || shortUuid('PAY');
    const existing = payment.id ? this.payments.find((p) => p.id === payment.id) : null;

    const history = existing
      ? [
          ...existing.history,
          {
            at: now,
            action: 'Corrected',
            from: { amount: existing.amount, date: existing.date, note: existing.note },
            to: { amount: Number(payment.amount) || 0, date: cleanDate, note: cleanNote }
          }
        ]
      : [{ at: now, action: 'Recorded', amount: Number(payment.amount) || 0, date: cleanDate }];

    const item = normalizePayment({
      ...payment,
      id,
      userId: uid,
      date: cleanDate,
      note: cleanNote,
      status: 'active',
      createdAt: existing?.createdAt || payment.createdAt || now,
      updatedAt: now,
      history
    });

    if (existing) this.payments = this.payments.map((p) => (p.id === id ? item : p));
    else this.payments = [item, ...this.payments];
    this.markPendingUpsert('payments', id);
    this.saveLocalData();
    await this.commitOpsToCloud([{ type: 'set', col: 'payments', id, data: item }], 'Payment recorded & synced to cloud', 'Payment recorded on PC');
    return item;
  }

  async reversePayment(id) {
    const existing = this.payments.find((p) => p.id === id);
    if (!existing) return;
    const uid = this.currentUser?.uid || 'local';
    const now = new Date().toISOString();
    const updated = normalizePayment({
      ...existing,
      userId: uid,
      status: 'reversed',
      updatedAt: now,
      history: [...existing.history, { at: now, action: 'Reversed', amount: existing.amount, date: existing.date }]
    });
    this.payments = this.payments.map((p) => (p.id === id ? updated : p));
    this.markPendingUpsert('payments', id);
    this.saveLocalData();
    await this.commitOpsToCloud([{ type: 'set', col: 'payments', id, data: updated }], 'Payment reversed & synced to cloud', 'Payment reversed on PC');
  }

  // --- Receivables ---
  async saveReceivable(rec) {
    const uid = this.currentUser?.uid || 'local';
    const now = new Date().toISOString();
    const id = rec.id || shortUuid('REC');
    const item = normalizeReceivable({
      ...rec,
      id,
      userId: uid,
      createdAt: rec.createdAt || now,
      updatedAt: now
    });
    const idx = this.receivables.findIndex((r) => r.id === id);
    if (idx >= 0) this.receivables = this.receivables.map((r, i) => (i === idx ? item : r));
    else this.receivables = [item, ...this.receivables];
    this.markPendingUpsert('receivables', id);
    this.saveLocalData();
    await this.commitOpsToCloud([{ type: 'set', col: 'receivables', id, data: item }], 'Adjustment saved & synced to cloud', 'Adjustment saved on PC');
    return item;
  }

  async recordReceivableReceipt(recId, { amount, date, reference }) {
    const rec = this.receivables.find((r) => r.id === recId);
    if (!rec) return;
    const uid = this.currentUser?.uid || 'local';
    const now = new Date().toISOString();
    const newReceipt = {
      id: shortUuid('RCP'),
      amount: Math.max(0, Number(amount) || 0),
      date: date || todayIsoDate(),
      reference: String(reference || '').trim()
    };
    const nextPayments = [...rec.payments, newReceipt];
    const paid = nextPayments.reduce((s, p) => s + p.amount, 0);
    const updated = normalizeReceivable({
      ...rec,
      userId: uid,
      paid,
      payments: nextPayments,
      updatedAt: now
    });
    this.receivables = this.receivables.map((r) => (r.id === recId ? updated : r));
    this.markPendingUpsert('receivables', recId);
    this.saveLocalData();
    await this.commitOpsToCloud([{ type: 'set', col: 'receivables', id: recId, data: updated }], 'Adjustment receipt synced to cloud', 'Adjustment receipt saved on PC');
  }

  // --- Holidays ---
  async saveHoliday(date, name) {
    const uid = this.currentUser?.uid || 'local';
    const now = new Date().toISOString();
    const id = shortUuid('HOL');
    const item = normalizeHoliday({ id, userId: uid, date, name, createdAt: now, updatedAt: now });
    this.holidays = [...this.holidays, item];
    this.markPendingUpsert('holidays', id);
    this.saveLocalData();
    await this.commitOpsToCloud([{ type: 'set', col: 'holidays', id, data: item }], 'Holiday saved & synced to cloud', 'Holiday saved to PC');
    return item;
  }

  async deleteHoliday(id) {
    this.holidays = this.holidays.filter((h) => h.id !== id);
    this.markPendingDelete('holidays', id);
    this.saveLocalData();
    await this.commitOpsToCloud([{ type: 'delete', col: 'holidays', id }], 'Holiday deleted from cloud & PC', 'Holiday deleted from PC');
  }

  // --- Settings ---
  async syncSettingsOnly({ showResultToast = true } = {}) {
    if (!this.currentUser || !this.sdk) {
      this.settingsSyncStatus = {
        kind: 'local',
        accountEmail: '',
        lastSyncedAt: '',
        lastSettingsUpdatedAt: this.settings.updatedAt || '',
        message: 'Not signed in — settings saved on this PC only.',
        conflictNote: ''
      };
      this.notify();
      if (showResultToast) this.showToast('Sign in with Google to sync settings', 'info');
      return false;
    }
    const uid = this.currentUser.uid;
    const email = this.currentUser.email || '';
    const { fsMod, db } = this.sdk;
    const settingsRef = fsMod.doc(fsMod.doc(db, 'users', uid), 'settings', 'main');
    this.settingsSyncStatus = {
      ...this.settingsSyncStatus,
      kind: 'syncing',
      accountEmail: email,
      message: `Synchronizing settings with ${email || 'Google account'}...`
    };
    this.notify();
    try {
      const snap = await this.fetchServerOrDefault(settingsRef, true);
      const remoteSettings = snap.exists() ? snap.data() : null;
      const resolution = resolveSyncedSettings({
        uid,
        localSettings: this.settings,
        remoteSettings,
        hasPendingSettingsUpsert: this.pendingUpserts.has('settings:main')
      });
      if (resolution.clearPendingUpsert) {
        this.clearPendingUpsert('settings', 'main');
      }
      this.settings = resolution.mergedSettings;
      this.saveLocalData();
      if (resolution.shouldPush) {
        await fsMod.setDoc(settingsRef, toFirestoreSettings(this.settings, uid), { merge: true });
        this.clearPendingUpsert('settings', 'main');
      }
      await this.flushVaultWrites();
      const now = new Date().toISOString();
      const msg = resolution.syncState === 'restored'
        ? `Settings restored from ${email || 'Google account'}.`
        : resolution.syncState === 'conflict'
          ? `Settings conflict resolved & synced with ${email || 'Google account'}.`
          : `All settings synchronized with ${email || 'Google account'}.`;
      this.settingsSyncStatus = {
        kind: resolution.syncState,
        accountEmail: email,
        lastSyncedAt: now,
        lastSettingsUpdatedAt: this.settings.updatedAt || '',
        message: msg,
        conflictNote: resolution.conflictNote || ''
      };
      if (showResultToast) this.showToast(msg, 'success');
      this.notify();
      return true;
    } catch (err) {
      const msg = friendlyError(err);
      this.settingsSyncStatus = {
        ...this.settingsSyncStatus,
        kind: 'error',
        accountEmail: email,
        message: msg
      };
      if (showResultToast) this.showToast(`Settings sync error — ${msg}`, 'error');
      this.notify();
      return false;
    }
  }

  async saveSettings(newSettings, { silent = false, isAutoStartupRate = false } = {}) {
    if (isAutoStartupRate && !this.currentUser) {
      this.settings = createDefaultSettings({
        ...newSettings,
        cloudStorage: scrubCloudStorageTokens(newSettings.cloudStorage || {}),
        userId: this.settings.userId || 'local',
        updatedAt: this.settings.updatedAt || ''
      });
      this.saveLocalData();
      this.notify();
      return;
    }
    const uid = this.currentUser?.uid || 'local';
    const email = this.currentUser?.email || '';
    const now = new Date().toISOString();
    this.settings = createDefaultSettings({
      ...newSettings,
      cloudStorage: scrubCloudStorageTokens(newSettings.cloudStorage || {}),
      userId: uid,
      updatedAt: now
    });
    this.markPendingUpsert('settings', 'main');
    this.saveLocalData();
    if (this.currentUser) {
      this.settingsSyncStatus = {
        ...this.settingsSyncStatus,
        kind: 'syncing',
        accountEmail: email,
        lastSettingsUpdatedAt: now,
        message: `Syncing settings with ${email || 'Google account'}...`,
        conflictNote: ''
      };
    }
    await this.commitOpsToCloud(
      [{ type: 'set', col: 'settings', id: 'main', data: this.settings }],
      silent ? null : 'Settings saved & synced to cloud',
      silent ? null : 'Settings saved locally to PC'
    );
    if (this.currentUser) {
      if (this.pendingUpserts.has('settings:main')) {
        this.settingsSyncStatus = {
          ...this.settingsSyncStatus,
          kind: 'pending',
          accountEmail: email,
          lastSettingsUpdatedAt: now,
          message: `Saved on PC — queued to sync with ${email || 'Google account'}.`,
          conflictNote: ''
        };
      } else {
        this.settingsSyncStatus = {
          kind: 'synced',
          accountEmail: email,
          lastSyncedAt: new Date().toISOString(),
          lastSettingsUpdatedAt: now,
          message: `All settings saved & synchronized with ${email || 'Google account'}.`,
          conflictNote: ''
        };
      }
      this.notify();
    } else {
      this.settingsSyncStatus = {
        kind: 'local',
        accountEmail: '',
        lastSyncedAt: '',
        lastSettingsUpdatedAt: now,
        message: 'Saved on PC only — sign in with Google to sync settings.',
        conflictNote: ''
      };
      this.notify();
    }
    if (getVolatileCloudTokens().googleDriveAccessToken) {
      this.failedDriveHydrateIds.clear();
      void this.hydrateDrivePhotos();
    }
  }

  // --- Backup ---
  exportBackupJson() {
    return buildBackupJson(this);
  }

  async importBackupJson(jsonString) {
    const validation = validateBackupJson(jsonString);
    if (!validation.ok) return validation;
    const uid = this.currentUser?.uid || 'local';
    const parsed = parseBackupJson(jsonString, uid, new Date().toISOString());
    if (!parsed.ok) return parsed;

    this.settings = parsed.settings;
    this.customers = parsed.customers;
    this.loans = parsed.loans;
    this.inspections = parsed.inspections;
    this.externalInspections = parsed.externalInspections || [];
    this.payments = parsed.payments;
    this.receivables = parsed.receivables;
    this.holidays = parsed.holidays;
    this.photos = parsed.photos;

    this.markPendingUpsert('settings', 'main');
    this.customers.forEach((x) => this.markPendingUpsert('customers', x.id));
    this.loans.forEach((x) => this.markPendingUpsert('loans', x.id));
    this.inspections.forEach((x) => this.markPendingUpsert('inspections', x.id));
    this.externalInspections.forEach((x) => this.markPendingUpsert('externalInspections', x.id));
    this.payments.forEach((x) => this.markPendingUpsert('payments', x.id));
    this.receivables.forEach((x) => this.markPendingUpsert('receivables', x.id));
    this.holidays.forEach((x) => this.markPendingUpsert('holidays', x.id));
    this.photos.forEach((x) => this.markPendingUpsert('photos', x.id));
    this.saveLocalData();
    await this.flushVaultWrites();

    if (this.currentUser) {
      await this.syncNow({ forceAdoptAllLocal: true, showResultToast: false });
      this.showToast('Backup imported and synced to cloud!', 'success');
    } else {
      this.showToast('Backup imported locally on PC', 'info');
    }
    this.notify();
    return parsed;
  }
}
