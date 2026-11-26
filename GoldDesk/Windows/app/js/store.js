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
  getCachedDriveTokenInfo,
  getVolatileCloudTokens,
  initFirebase,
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
    this.payments = [];
    this.receivables = [];
    this.holidays = [];
    this.photos = [];
    this.currentUser = null;
    this.isOnline = typeof navigator !== 'undefined' ? navigator.onLine : true;
    this.syncStatus = { kind: 'local', message: 'Local only', lastSyncedAt: '', pendingCount: 0 };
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
    this._vaultWriteQueue = Promise.resolve();
  }

  subscribe(fn) {
    this.listeners.add(fn);
    return () => this.listeners.delete(fn);
  }

  notify(meta = {}) {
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
    if (Array.isArray(parsed.payments)) this.payments = parsed.payments.map(normalizePayment);
    if (Array.isArray(parsed.receivables)) this.receivables = parsed.receivables.map(normalizeReceivable);
    if (Array.isArray(parsed.holidays)) this.holidays = parsed.holidays.map(normalizeHoliday);
    if (Array.isArray(parsed.photos)) this.photos = parsed.photos.map(normalizePhoto);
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
    this.notify();

    if (typeof window !== 'undefined') {
      window.addEventListener('online', () => {
        const wasOffline = !this.isOnline;
        this.isOnline = true;
        this.notify();
        if (this.currentUser) {
          this.syncNow({ forceAdoptAllLocal: false, showResultToast: false });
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
    }

    try {
      this.sdk = await initFirebase();
      this.sdk.authMod.onAuthStateChanged(this.sdk.auth, async (user) => {
        this.currentUser = user || null;
        if (user) {
          if (this.activeUserId !== user.uid || this.unsubSnapshotListeners.length === 0) {
            await this.setupFirestoreSync(user.uid);
          }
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
      payments: this.payments,
      receivables: this.receivables,
      holidays: this.holidays
    };
    const metaPayload = {
      pendingUpserts: [...this.pendingUpserts],
      pendingDeletes: [...this.pendingDeletes],
      lastUid: this.lastUid
    };
    await Promise.all([
      window.electronAPI.vaultWrite('state', JSON.stringify(corePayload)),
      window.electronAPI.vaultWrite('photos', JSON.stringify(this.photos)),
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
        agriPercent: resolved.agriPercent || this.settings.agriPercent || 85,
        nonAgriPercent: resolved.nonAgriPercent || this.settings.nonAgriPercent || 68,
        rateFetchedAt: resolved.fetchedAt || new Date().toISOString(),
        rateVia: resolved.sourceUrl || this.settings.rateVia || '',
        rateSavedFor: effectiveDate
      });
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
      payments: this.payments,
      receivables: this.receivables,
      holidays: this.holidays
    };
    if (hasDesktopVault()) {
      const stateJson = JSON.stringify(corePayload);
      const photosJson = JSON.stringify(this.photos);
      this.enqueueVaultOp(async () => {
        await window.electronAPI.vaultWrite('state', stateJson);
        await window.electronAPI.vaultWrite('photos', photosJson);
      });
      return;
    }
    try {
      localStorage.setItem(STORAGE_STATE_KEY, JSON.stringify(corePayload));
    } catch (_) {}
    writeIdbPhotos(this.photos);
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
      clearVolatileCloudTokens();
      await this.clearDriveSessionVault();
      await signOutFirebase();
      this.detachFirestoreSync();
      this.currentUser = null;
      this.syncStatus = { kind: 'local', message: 'Local only', lastSyncedAt: '', pendingCount: this.pendingSyncCount() };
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
        paymentsSnap,
        receivablesSnap,
        holidaysSnap,
        photosSnap
      ] = await Promise.all([
        this.fetchServerOrDefault(fsMod.doc(userDoc, 'settings', 'main'), true),
        this.fetchServerOrDefault(fsMod.collection(userDoc, 'customers')),
        this.fetchServerOrDefault(fsMod.collection(userDoc, 'loans')),
        this.fetchServerOrDefault(fsMod.collection(userDoc, 'inspections')),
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

      const shouldPushSettings = !remoteSettings ||
        userWorkspaceIsEmpty ||
        pendingUpserts.has('settings:main') ||
        this.settings.userId !== uid ||
        this.settings.updatedAt > remoteSettings.updatedAt;
      let mergedSettings;
      if (shouldPushSettings) {
        const shouldUseRemoteSettings = Boolean(
          remoteSettings &&
          !pendingUpserts.has('settings:main') &&
          (!this.settings.updatedAt || remoteSettings.updatedAt > this.settings.updatedAt)
        );
        const chosenSettings = shouldUseRemoteSettings ? remoteSettings : this.settings;
        const preserveRemoteDriveIfLocalUnset =
          !shouldUseRemoteSettings &&
          this.settings.userId === 'local' &&
          !chosenSettings.cloudStorage?.googleDriveEnabled &&
          Boolean(remoteSettings?.cloudStorage?.googleDriveEnabled);
        const chosenCloudStorage = preserveRemoteDriveIfLocalUnset
          ? remoteSettings.cloudStorage
          : chosenSettings.cloudStorage;
        mergedSettings = createDefaultSettings({
          ...chosenSettings,
          cloudStorage: scrubCloudStorageTokens(chosenCloudStorage),
          userId: uid,
          updatedAt: chosenSettings.updatedAt || new Date().toISOString()
        });
        pushOps.push({ col: 'settings', id: 'main', payload: toFirestoreSettings(mergedSettings, uid) });
      } else {
        mergedSettings = remoteSettings;
      }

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
      void this.hydrateDrivePhotos();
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
            if (!this.settings.updatedAt || !remoteData.updatedAt || remoteData.updatedAt >= this.settings.updatedAt) {
              this.settings = createDefaultSettings({
                ...remoteData,
                cloudStorage: scrubCloudStorageTokens(remoteData.cloudStorage || {})
              });
              this.saveLocalData();
              this.notify();
            }
          }
        },
        (err) => {
          this.syncStatus = { kind: 'error', message: friendlyError(err), lastSyncedAt: this.syncStatus.lastSyncedAt, pendingCount: this.pendingSyncCount() };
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
  async resolveValidDriveToken(
    forceRefresh = false,
    { allowSystemSilent = false, allowInteractive = false } = {}
  ) {
    if (!this.currentUser) return null;
    if (!forceRefresh) {
      const cached = getCachedDriveToken();
      if (cached) return cached;
    } else {
      setCachedDriveToken(null);
    }
    const manual = (getVolatileCloudTokens().googleDriveAccessToken || '').trim();
    if (manual) return manual;

    if (!this.settings.cloudStorage?.googleDriveEnabled) {
      return null;
    }

    const hint = (this.settings.cloudStorage?.googleDriveAccountEmail || this.currentUser?.email || '').trim();
    try {
      const refreshed = await refreshDriveToken({
        loginHint: hint,
        allowSystemSilent,
        allowInteractive
      });
      if (refreshed?.ok && refreshed.accessToken) {
        await this.persistDriveSessionVault(hint);
        return refreshed.accessToken;
      }
    } catch (_) {}
    return null;
  }

  async uploadBytesToDriveWithRetry(fileName, dataUrl, mimeType = 'image/jpeg') {
    if (!this.currentUser) return '';
    let token = await this.resolveValidDriveToken(false, { allowSystemSilent: true, allowInteractive: true });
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
      void this.clearDriveSessionVault();
      const freshToken = await this.resolveValidDriveToken(true, { allowSystemSilent: true, allowInteractive: true });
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
      this.showToast('Google Drive session expired — reconnect or enter fresh session token in Settings', 'info');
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

    if (this.currentUser && this.settings.cloudStorage?.googleDriveEnabled && (processed.mimeType === 'image/jpeg' || isPdf)) {
      const prefix = ledger || customerId || 'Photo';
      const uploadName = `GoldDesk_${prefix}_${type}_${id}.${ext}`;
      const driveUrl = await this.uploadBytesToDriveWithRetry(uploadName, processed.dataUrl, processed.mimeType);
      if (driveUrl) {
        storageProvider = 'gdrive';
        cloudUrl = driveUrl;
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
      const { accessToken } = await authorizeGoogleDrivePopup(preferredEmail, forceSelectAccount, { forceConsent: false });
      if (!accessToken) {
        return { ok: false, message: 'Google did not return a Drive access token. Use Manual Token fallback if browser authorization did not complete.' };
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
      void this.hydrateDrivePhotos();
      return { ok: true, displayName: info.name, email: info.email };
    } catch (err) {
      const raw = String(err?.message || '');
      const msg = raw.toLowerCase().includes('access_denied')
        ? `Google blocked Drive access (access_denied) on project ${LIVE_FIREBASE_PROJECT_ID}. Ensure your approved Google account is authorized in Google Cloud OAuth Consent Screen and try again.`
        : sanitizeErrorMessage(err, 'Failed connecting Google Drive.');
      return { ok: false, message: msg };
    }
  }

  async switchGoogleDriveAccount() {
    clearVolatileCloudTokens();
    await this.clearDriveSessionVault();
    return this.connectGoogleDrive('', true);
  }

  async disconnectGoogleDrive() {
    clearVolatileCloudTokens();
    await this.clearDriveSessionVault();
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
    let token = await this.resolveValidDriveToken(false, { allowSystemSilent: true, allowInteractive: true });
    if (!token) {
      return { ok: false, error: 'Connect Google Drive in Settings to load files stored in Drive.' };
    }
    let res = await downloadDriveFileDataUrl(token, fileId, ph.mimeType || 'image/jpeg');
    if (!res.dataUrl && (res.status === 401 || res.status === 403)) {
      void this.clearDriveSessionVault();
      const freshToken = await this.resolveValidDriveToken(true, { allowSystemSilent: true, allowInteractive: true });
      if (freshToken) {
        token = freshToken;
        res = await downloadDriveFileDataUrl(freshToken, fileId, ph.mimeType || 'image/jpeg');
      }
    }
    if (!res.dataUrl) {
      if (res.status === 401 || res.status === 403) {
        void this.clearDriveSessionVault();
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

  async syncPendingPhotosToGoogleDrive() {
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
    const token = await this.resolveValidDriveToken(false, { allowSystemSilent: true, allowInteractive: true });
    if (!token) {
      this.showToast('Connect Google Drive (or enter session token) in Settings first', 'info');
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
      const resolved = manualToken || (await this.resolveValidDriveToken(false, { allowSystemSilent: true, allowInteractive: true }));
      if (!resolved) {
        return {
          ok: false,
          message: alreadyEnabled
            ? "Could not refresh Google Drive session automatically — click 'Reconnect Google Drive' once to refresh access."
            : "Click 'Connect Google Drive' first."
        };
      }
      let info = await fetchDriveUserInfo(resolved);
      if (!info.ok && (info.status === 401 || info.status === 403) && !manualToken && alreadyEnabled) {
        void this.clearDriveSessionVault();
        const refreshed = await this.resolveValidDriveToken(true, { allowSystemSilent: true, allowInteractive: true });
        if (refreshed) {
          info = await fetchDriveUserInfo(refreshed);
        }
      }
      if (!info.ok) {
        void this.clearDriveSessionVault();
        return { ok: false, message: info.error };
      }
      return { ok: true, message: `Connected (${info.email ? `${info.name} · ${info.email}` : info.name})` };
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
    const cur = calculateSettlements(this.loans, this.payments, this.settings);
    const after = calculateSettlements(this.loans.filter((l) => l.cid !== customerId), this.payments, this.settings);
    return {
      customer,
      linkedLoans,
      customerPhotos,
      exclusiveLoanPhotos,
      a2AccruedReduction: Math.max(0, cur.a2.accrued - after.a2.accrued),
      helperA1AccruedReduction: Math.max(0, cur.hA1.accrued - after.hA1.accrued),
      currentA2Paid: cur.a2.paid,
      remainingA2AccruedAfterCascade: after.a2.accrued,
      currentHelperA1Paid: cur.hA1.paid,
      remainingHelperA1AccruedAfterCascade: after.hA1.accrued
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
    this.customers = this.customers.filter((c) => c.id !== id);
    this.markPendingDelete('customers', id);

    const ops = [{ type: 'delete', col: 'customers', id }];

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
    const cur = calculateSettlements(this.loans, this.payments, this.settings);
    const after = calculateSettlements(this.loans.filter((l) => l.id !== loanId), this.payments, this.settings);
    return {
      loan,
      customer,
      exclusivePhotos,
      sharedPhotoCount,
      predecessorLoan,
      successorLoan,
      a2AccruedReduction: Math.max(0, cur.a2.accrued - after.a2.accrued),
      helperA1AccruedReduction: Math.max(0, cur.hA1.accrued - after.hA1.accrued),
      currentA2Paid: cur.a2.paid,
      remainingA2AccruedAfterDelete: after.a2.accrued,
      currentHelperA1Paid: cur.hA1.paid,
      remainingHelperA1AccruedAfterDelete: after.hA1.accrued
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
  async saveSettings(newSettings, { silent = false } = {}) {
    const uid = this.currentUser?.uid || 'local';
    const now = new Date().toISOString();
    this.settings = createDefaultSettings({
      ...newSettings,
      cloudStorage: scrubCloudStorageTokens(newSettings.cloudStorage || {}),
      userId: uid,
      updatedAt: now
    });
    this.markPendingUpsert('settings', 'main');
    this.saveLocalData();
    await this.commitOpsToCloud(
      [{ type: 'set', col: 'settings', id: 'main', data: this.settings }],
      silent ? null : 'Settings saved & synced to cloud',
      silent ? null : 'Settings saved locally to PC'
    );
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
    this.payments = parsed.payments;
    this.receivables = parsed.receivables;
    this.holidays = parsed.holidays;
    this.photos = parsed.photos;

    this.markPendingUpsert('settings', 'main');
    this.customers.forEach((x) => this.markPendingUpsert('customers', x.id));
    this.loans.forEach((x) => this.markPendingUpsert('loans', x.id));
    this.inspections.forEach((x) => this.markPendingUpsert('inspections', x.id));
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
