import test from 'node:test';
import assert from 'node:assert/strict';
import crypto from 'node:crypto';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { createRequire } from 'node:module';

import {
  clearVolatileCloudTokens,
  getCachedDriveToken,
  setCachedDriveToken,
  setVolatileCloudTokens
} from '../app/js/firebaseClient.js';
import { GoldDeskStore, resolveSyncedSettings } from '../app/js/store.js';

const require = createRequire(import.meta.url);
const {
  clearMemoryKeyCache,
  deleteVaultSlot,
  readVaultSlot,
  writeVaultSlot
} = require('../vaultCrypto.js');

function createMockSafeStorage() {
  const mockMasterKey = crypto.randomBytes(32);
  return {
    isEncryptionAvailable: () => true,
    encryptString: (plain) => {
      const iv = crypto.randomBytes(12);
      const c = crypto.createCipheriv('aes-256-gcm', mockMasterKey, iv);
      const ct = Buffer.concat([c.update(plain, 'utf8'), c.final()]);
      return Buffer.concat([iv, c.getAuthTag(), ct]);
    },
    decryptString: (buf) => {
      const b = Buffer.from(buf);
      const d = crypto.createDecipheriv('aes-256-gcm', mockMasterKey, b.subarray(0, 12));
      d.setAuthTag(b.subarray(12, 28));
      return Buffer.concat([d.update(b.subarray(28)), d.final()]).toString('utf8');
    }
  };
}

function withMockElectronVault(vaultDir, mockSafeStorage, fn) {
  const prevWindow = globalThis.window;
  globalThis.window = {
    electronAPI: {
      isDesktop: true,
      vaultRead: async (slot) => ({
        ok: true,
        payload: readVaultSlot(vaultDir, slot, mockSafeStorage),
        encryptionAvailable: true
      }),
      vaultWrite: async (slot, payload) => {
        writeVaultSlot(vaultDir, slot, payload, mockSafeStorage);
        return { ok: true };
      },
      vaultDeleteSlot: async (slot) => {
        deleteVaultSlot(vaultDir, slot);
        return { ok: true };
      }
    },
    addEventListener: () => {}
  };
  return Promise.resolve()
    .then(fn)
    .finally(() => {
      if (prevWindow === undefined) delete globalThis.window;
      else globalThis.window = prevWindow;
    });
}

test('vaultCrypto session slot stores ephemeral Drive token separately and deleteVaultSlot preserves customer data', () => {
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'golddesk-session-vault-'));
  const mockSafe = createMockSafeStorage();
  try {
    writeVaultSlot(tmpDir, 'state', JSON.stringify({ customers: [{ id: 'C-1', name: 'Asha' }] }), mockSafe);
    writeVaultSlot(tmpDir, 'session', JSON.stringify({ uid: 'u1', driveToken: 'ya29.test', driveTokenExpiresAt: Date.now() + 600000 }), mockSafe);

    assert.equal(JSON.parse(readVaultSlot(tmpDir, 'session', mockSafe)).driveToken, 'ya29.test');
    deleteVaultSlot(tmpDir, 'session');
    assert.equal(readVaultSlot(tmpDir, 'session', mockSafe), null);
    assert.equal(JSON.parse(readVaultSlot(tmpDir, 'state', mockSafe)).customers[0].name, 'Asha');
  } finally {
    clearMemoryKeyCache(tmpDir);
    fs.rmSync(tmpDir, { recursive: true, force: true });
  }
});

test('setVolatileCloudTokens with blank manual fields preserves active OAuth cachedDriveToken', () => {
  clearVolatileCloudTokens();
  setCachedDriveToken('ya29.oauth_live_token', 30 * 60 * 1000);
  assert.equal(getCachedDriveToken(), 'ya29.oauth_live_token');

  setVolatileCloudTokens({
    googleDriveAccessToken: '',
    oneDriveAccessToken: '',
    dropboxAccessToken: ''
  });
  assert.equal(getCachedDriveToken(), 'ya29.oauth_live_token');

  clearVolatileCloudTokens();
  assert.equal(getCachedDriveToken(), null);
});

test('GoldDeskStore saves customers, loans, Drive connection & session to encrypted vault ({ payload }) and restores across restart', async () => {
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'golddesk-store-restart-'));
  const mockSafe = createMockSafeStorage();
  clearVolatileCloudTokens();

  await withMockElectronVault(tmpDir, mockSafe, async () => {
    const store1 = new GoldDeskStore();
    store1.lastUid = 'uid_appraiser_1';
    store1.currentUser = { uid: 'uid_appraiser_1', email: 'appraiser@example.com' };

    setCachedDriveToken('ya29.persisted_drive_session', 45 * 60 * 1000);
    await store1.persistDriveSessionVault('drive.user@example.com');
    await store1.saveSettings({
      ...store1.settings,
      branchName: 'SALEM MAIN',
      cloudStorage: {
        ...store1.settings.cloudStorage,
        googleDriveEnabled: true,
        googleDriveAccountName: 'Yokesh Drive',
        googleDriveAccountEmail: 'drive.user@example.com',
        googleDriveFolderId: 'folder_xyz'
      }
    });
    const savedCust = await store1.saveCustomer({
      name: 'Kavitha Devi',
      mobile: '9876543210',
      address: '15 Anna Salai, Salem'
    });
    await store1.saveLoan({
      cid: savedCust.id,
      ledger: 'GL-901',
      loanType: 'PA',
      amount: 325000,
      charge: 500,
      date: '2026-11-16',
      renewal: '2027-11-16'
    });

    // Clear in-memory tokens to simulate cold desktop restart
    setCachedDriveToken(null);
    assert.equal(getCachedDriveToken(), null);

    const store2 = new GoldDeskStore();
    await store2.loadFromEncryptedVaultWithMigration();

    assert.equal(store2.customers.length, 1);
    assert.equal(store2.customers[0].name, 'Kavitha Devi');
    assert.equal(store2.loans.length, 1);
    assert.equal(store2.loans[0].ledger, 'GL-901');
    assert.equal(store2.loans[0].loanType, 'PA');
    assert.equal(store2.settings.branchName, 'SALEM MAIN');
    assert.equal(store2.settings.cloudStorage.googleDriveEnabled, true);
    assert.equal(store2.settings.cloudStorage.googleDriveAccountEmail, 'drive.user@example.com');
    assert.equal(store2.settings.cloudStorage.googleDriveFolderId, 'folder_xyz');
    assert.equal(store2.pendingUpserts.has(`customers:${savedCust.id}`), true);
    assert.equal(store2.pendingUpserts.has('settings:main'), true);
    assert.equal(getCachedDriveToken(), 'ya29.persisted_drive_session');

    // Disconnecting clears Drive token & session slot but keeps saved customers/loans intact
    await store2.disconnectGoogleDrive();
    assert.equal(getCachedDriveToken(), null);
    assert.equal(store2.settings.cloudStorage.googleDriveEnabled, false);
    assert.equal(readVaultSlot(tmpDir, 'session', mockSafe), null);
    assert.equal(store2.customers.length, 1);
  }).finally(() => {
    clearVolatileCloudTokens();
    clearMemoryKeyCache(tmpDir);
    fs.rmSync(tmpDir, { recursive: true, force: true });
  });
});

test('GoldDeskStore.syncNow preserves connected Google Drive settings & local edits instead of overwriting with stale remoteSettings', async () => {
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'golddesk-sync-now-'));
  const mockSafe = createMockSafeStorage();
  clearVolatileCloudTokens();

  await withMockElectronVault(tmpDir, mockSafe, async () => {
    const uid = 'uid_sync_test';
    const committedBatches = [];

    const remoteDocs = {
      'settings/main': {
        userId: uid,
        appraiser1Name: 'Old Appraiser',
        appraiser2Name: 'Appraiser 2',
        helperName: 'Helper',
        branchName: 'OLD BRANCH',
        updatedAt: '2026-11-15T10:00:00.000Z',
        cloudStorage: {
          googleDriveEnabled: false,
          googleDriveAccessToken: '',
          googleDriveAccountName: '',
          googleDriveAccountEmail: '',
          googleDriveFolderId: '',
          oneDriveEnabled: false,
          oneDriveAccessToken: '',
          dropboxEnabled: false,
          dropboxAccessToken: ''
        }
      },
      customers: [
        {
          id: 'cust-remote-old',
          userId: uid,
          name: 'Previous Remote Customer',
          mobile: '9876500001',
          address: 'Existing St',
          createdAt: '2026-11-15T09:00:00.000Z',
          updatedAt: '2026-11-15T09:00:00.000Z'
        }
      ]
    };

    const store = new GoldDeskStore();
    store.currentUser = { uid, email: 'yokesh@example.com' };
    store.lastUid = uid;
    store.sdk = {
      db: {},
      fsMod: {
        doc: (_dbOrDoc, ...segs) => ({ path: segs.join('/') }),
        collection: (_doc, colName) => ({ colName }),
        query: (colRef) => colRef,
        where: () => ({}),
        getDocFromServer: async (ref) => {
          const data = ref.path === `users/${uid}/settings/main` ? remoteDocs['settings/main'] : null;
          return { exists: () => Boolean(data), data: () => data };
        },
        getDocsFromServer: async (colRef) => {
          const list = colRef.colName === 'customers' ? remoteDocs.customers : [];
          return {
            empty: list.length === 0,
            docs: list.map((d) => ({ id: d.id, data: () => d }))
          };
        },
        writeBatch: () => {
          const ops = [];
          return {
            set: (ref, payload) => ops.push({ op: 'set', path: ref.path, payload }),
            delete: (ref) => ops.push({ op: 'delete', path: ref.path }),
            commit: async () => {
              committedBatches.push(ops);
            }
          };
        },
        setDoc: async () => {}
      }
    };

    // Save local settings (with Google Drive connected) and a new customer locally before syncing
    store.isOnline = false;
    await store.saveSettings({
      ...store.settings,
      appraiser1Name: 'Yokesh',
      branchName: 'CUDDALORE NEW',
      cloudStorage: {
        ...store.settings.cloudStorage,
        googleDriveEnabled: true,
        googleDriveAccountName: 'Yokesh',
        googleDriveAccountEmail: 'yokesh.drive@gmail.com',
        googleDriveFolderId: 'fld_999'
      }
    });
    const newCust = await store.saveCustomer({
      name: 'Fresh Local Customer',
      mobile: '9999988888',
      address: 'New Market Road'
    });

    // Bring online and run syncNow
    store.isOnline = true;
    const synced = await store.syncNow({ forceAdoptAllLocal: true, showResultToast: false });
    assert.equal(synced, true);

    assert.equal(store.settings.appraiser1Name, 'Yokesh');
    assert.equal(store.settings.branchName, 'CUDDALORE NEW');
    assert.equal(store.settings.cloudStorage.googleDriveEnabled, true);
    assert.equal(store.settings.cloudStorage.googleDriveAccountEmail, 'yokesh.drive@gmail.com');
    assert.equal(store.settings.cloudStorage.googleDriveFolderId, 'fld_999');
    assert.equal(store.settings.cloudStorage.googleDriveAccessToken, '');

    assert.equal(store.customers.some((c) => c.id === 'cust-remote-old'), true);
    assert.equal(store.customers.some((c) => c.id === newCust.id && c.name === 'Fresh Local Customer'), true);
    assert.equal(store.pendingSyncCount(), 0);

    const flatOps = committedBatches.flat();
    const pushedSettingsOp = flatOps.find((op) => op.path === 'settings/main');
    assert.ok(pushedSettingsOp, 'Expected settings/main to be pushed to Firestore');
    assert.equal(pushedSettingsOp.payload.cloudStorage.googleDriveEnabled, true);
    assert.equal(pushedSettingsOp.payload.cloudStorage.googleDriveAccountEmail, 'yokesh.drive@gmail.com');
    assert.equal(pushedSettingsOp.payload.cloudStorage.googleDriveFolderId, 'fld_999');
    assert.equal(pushedSettingsOp.payload.cloudStorage.googleDriveAccessToken, '');

    const pushedCustOp = flatOps.find((op) => op.path === `customers/${newCust.id}`);
    assert.ok(pushedCustOp, 'Expected newly created customer to be pushed to Firestore');
  }).finally(() => {
    clearVolatileCloudTokens();
    clearMemoryKeyCache(tmpDir);
    fs.rmSync(tmpDir, { recursive: true, force: true });
  });
});

test('GoldDeskStore automatically refreshes expired Google Drive session without showing session-expired error', async () => {
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'golddesk-drive-refresh-'));
  const mockSafe = createMockSafeStorage();
  clearVolatileCloudTokens();

  const prevFetch = globalThis.fetch;
  let silentCalls = 0;
  let browserSilentCalls = 0;

  await withMockElectronVault(tmpDir, mockSafe, async () => {
    globalThis.window.electronAPI.refreshDriveTokenSilent = async () => {
      silentCalls++;
      return { ok: false, interactionRequired: true };
    };
    globalThis.window.electronAPI.signInWithGoogle = async (opts) => {
      if (opts?.silentPrompt) {
        browserSilentCalls++;
        return {
          ok: true,
          accessToken: 'ya29.refreshed_auto_token',
          expiresIn: 3600
        };
      }
      return { ok: false, error: 'Should not force interactive prompt' };
    };
    globalThis.fetch = async (url, init) => {
      if (String(url).includes('googleapis.com/drive/v3/about')) {
        assert.equal(init?.headers?.Authorization, 'Bearer ya29.refreshed_auto_token');
        return {
          ok: true,
          status: 200,
          json: async () => ({ user: { displayName: 'Yokesh', emailAddress: 'yokesh.drive@gmail.com' } })
        };
      }
      return { ok: false, status: 404, json: async () => ({}) };
    };

    const store = new GoldDeskStore();
    store.lastUid = 'uid_drive_test';
    store.currentUser = { uid: 'uid_drive_test', email: 'yokesh.drive@gmail.com' };
    store.settings.cloudStorage = {
      ...store.settings.cloudStorage,
      googleDriveEnabled: true,
      googleDriveAccountName: 'Yokesh',
      googleDriveAccountEmail: 'yokesh.drive@gmail.com',
      googleDriveFolderId: 'fld_test'
    };

    // Write an expired Drive token into the vault session slot
    writeVaultSlot(
      tmpDir,
      'session',
      JSON.stringify({
        uid: 'uid_drive_test',
        driveToken: 'ya29.expired_old_token',
        driveTokenExpiresAt: Date.now() - 60 * 60 * 1000,
        driveEmail: 'yokesh.drive@gmail.com'
      }),
      mockSafe
    );

    const testRes = await store.testCloudStorageConnection('gdrive', '');
    assert.equal(testRes.ok, true);
    assert.match(testRes.message, /Connected \(Yokesh/i);
    assert.equal(silentCalls, 1);
    assert.equal(browserSilentCalls, 1);
    assert.equal(getCachedDriveToken(), 'ya29.refreshed_auto_token');

    const savedSess = JSON.parse(readVaultSlot(tmpDir, 'session', mockSafe));
    assert.equal(savedSess.driveToken, 'ya29.refreshed_auto_token');
  }).finally(() => {
    if (prevFetch === undefined) delete globalThis.fetch;
    else globalThis.fetch = prevFetch;
    clearVolatileCloudTokens();
    clearMemoryKeyCache(tmpDir);
    fs.rmSync(tmpDir, { recursive: true, force: true });
  });
});

test('GoldDeskStore reuses valid Drive session vault token on Test Drive without opening browser OAuth and handles failure safely', async () => {
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'golddesk-drive-reuse-'));
  const mockSafe = createMockSafeStorage();
  clearVolatileCloudTokens();

  const prevFetch = globalThis.fetch;
  let silentCalls = 0;
  let signInCalls = 0;

  await withMockElectronVault(tmpDir, mockSafe, async () => {
    globalThis.window.electronAPI.refreshDriveTokenSilent = async () => {
      silentCalls++;
      return { ok: false, interactionRequired: true };
    };
    globalThis.window.electronAPI.signInWithGoogle = async () => {
      signInCalls++;
      return { ok: false, error: 'Must not trigger interactive browser login' };
    };

    let fetchCount = 0;
    globalThis.fetch = async (url, init) => {
      fetchCount++;
      if (String(url).includes('googleapis.com/drive/v3/about')) {
        assert.equal(init?.headers?.Authorization, 'Bearer ya29.valid_vault_token');
        return {
          ok: true,
          status: 200,
          json: async () => ({ user: { displayName: 'Yokesh', emailAddress: 'yokesh.drive@gmail.com' } })
        };
      }
      return { ok: false, status: 404, json: async () => ({}) };
    };

    const store = new GoldDeskStore();
    store.lastUid = 'uid_drive_reuse';
    store.currentUser = { uid: 'uid_drive_reuse', email: 'yokesh.drive@gmail.com' };
    store.settings.cloudStorage = {
      ...store.settings.cloudStorage,
      googleDriveEnabled: true,
      googleDriveAccountName: 'Yokesh',
      googleDriveAccountEmail: 'yokesh.drive@gmail.com'
    };

    // Valid non-expired token in vault session slot (cold volatile cache)
    writeVaultSlot(
      tmpDir,
      'session',
      JSON.stringify({
        uid: 'uid_drive_reuse',
        driveToken: 'ya29.valid_vault_token',
        driveTokenExpiresAt: Date.now() + 45 * 60 * 1000,
        driveEmail: 'yokesh.drive@gmail.com'
      }),
      mockSafe
    );

    const res = await store.testCloudStorageConnection('gdrive', '');
    assert.equal(res.ok, true);
    assert.equal(fetchCount, 1);
    assert.equal(silentCalls, 0);
    assert.equal(signInCalls, 0);

    // Repeat Test Drive reuses cached token without calling signInWithGoogle
    const res2 = await store.testCloudStorageConnection('gdrive', '');
    assert.equal(res2.ok, true);
    assert.equal(signInCalls, 0);

    // When expired and refresh requires interaction, testCloudStorageConnection fails cleanly without interactive browser popup
    clearVolatileCloudTokens();
    writeVaultSlot(
      tmpDir,
      'session',
      JSON.stringify({
        uid: 'uid_drive_reuse',
        driveToken: 'ya29.expired_token',
        driveTokenExpiresAt: Date.now() - 10 * 60 * 1000,
        driveEmail: 'yokesh.drive@gmail.com'
      }),
      mockSafe
    );
    const expiredRes = await store.testCloudStorageConnection('gdrive', '');
    assert.equal(expiredRes.ok, false);
    assert.match(expiredRes.message, /Reconnect Google Drive/i);
    assert.equal(silentCalls, 1);
    assert.equal(signInCalls, 1); // Only silentPrompt: true was attempted, never interactive
  }).finally(() => {
    if (prevFetch === undefined) delete globalThis.fetch;
    else globalThis.fetch = prevFetch;
    clearVolatileCloudTokens();
    clearMemoryKeyCache(tmpDir);
    fs.rmSync(tmpDir, { recursive: true, force: true });
  });
});

test('Gmail sign-in adopts remote Gmail settings even after offline startup gold-rate auto-fetch', async () => {
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'golddesk-gmail-settings-sync-'));
  const mockSafe = createMockSafeStorage();
  clearVolatileCloudTokens();

  const remoteSettings = {
    userId: 'uid_gmail_owner',
    appraiser1Name: 'Kishore',
    appraiser2Name: 'Sankar',
    helperName: 'Vengatesan',
    split1: 40,
    split2: 40,
    splitHelper: 20,
    branchName: 'SALEM FORT',
    branchCode: '020500',
    rate: 7200,
    rateSavedFor: '2026-11-23',
    rateRounding: 'nearest',
    updatedAt: '2026-11-23T15:00:00.000Z'
  };

  // Pure resolver check: unedited local defaults + today's auto-fetched rate adopts remote Gmail settings & carries live rate
  const res = resolveSyncedSettings({
    uid: 'uid_gmail_owner',
    localSettings: {
      userId: 'local',
      appraiser1Name: 'Aravindhan',
      appraiser2Name: 'Appraiser 2',
      branchName: 'CUDDALORE',
      rate: 7450,
      rateSavedFor: '2026-11-24',
      rateFetchedAt: '2026-11-24T04:00:00.000Z',
      updatedAt: ''
    },
    remoteSettings,
    hasPendingSettingsUpsert: false,
    isLegacySharedMigration: false,
    effectiveDate: '2026-11-24'
  });
  assert.equal(res.mergedSettings.appraiser1Name, 'Kishore');
  assert.equal(res.mergedSettings.appraiser2Name, 'Sankar');
  assert.equal(res.mergedSettings.branchName, 'SALEM FORT');
  assert.equal(res.mergedSettings.split1, 40);
  assert.equal(res.mergedSettings.rate, 7450);
  assert.equal(res.shouldPush, true);

  await withMockElectronVault(tmpDir, mockSafe, async () => {
    const store = new GoldDeskStore();
    // Simulate offline startup auto-rate save before signing in
    await store.saveSettings({
      ...store.settings,
      rate: 7510,
      rateSavedFor: '2026-11-24'
    }, { silent: true, isAutoStartupRate: true });

    assert.equal(store.pendingUpserts.has('settings:main'), false);
    assert.equal(store.settings.updatedAt, '');

    const uid = 'uid_gmail_owner';
    store.currentUser = { uid, email: 'owner@gmail.com' };
    store.lastUid = uid;
    store.sdk = {
      db: {},
      fsMod: {
        doc: (dbOrDoc, ...segs) => ({ path: [dbOrDoc?.path, ...segs].filter(Boolean).join('/') }),
        collection: (_doc, colName) => ({ colName }),
        query: (colRef) => colRef,
        where: () => ({}),
        getDocFromServer: async (ref) => {
          const data = ref.path === `users/${uid}/settings/main`
            ? { ...remoteSettings, rate: 7510, rateSavedFor: '2026-11-24' }
            : null;
          return { exists: () => Boolean(data), data: () => data };
        },
        getDocsFromServer: async () => ({ empty: true, docs: [] }),
        writeBatch: () => ({ set: () => {}, delete: () => {}, commit: async () => {} }),
        setDoc: async () => {}
      }
    };

    const ok = await store.syncNow({ forceAdoptAllLocal: true, showResultToast: false });
    assert.equal(ok, true);
    assert.equal(store.settings.appraiser1Name, 'Kishore');
    assert.equal(store.settings.appraiser2Name, 'Sankar');
    assert.equal(store.settings.branchName, 'SALEM FORT');
    assert.equal(store.settings.split1, 40);
  }).finally(() => {
    clearVolatileCloudTokens();
    clearMemoryKeyCache(tmpDir);
    fs.rmSync(tmpDir, { recursive: true, force: true });
  });
});

test('GoldDeskStore.syncSettingsOnly synchronizes all preferences per Gmail account without touching loans or financial data', async () => {
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'golddesk-settings-only-sync-'));
  const mockSafe = createMockSafeStorage();
  clearVolatileCloudTokens();

  await withMockElectronVault(tmpDir, mockSafe, async () => {
    const uid = 'uid_settings_isolation';
    const committedPaths = [];
    const remoteSettings = {
      userId: uid,
      appraiser1Name: 'Aravindhan',
      appraiser2Name: 'Sankar',
      helperName: 'Vengatesan',
      split1: 37.5,
      split2: 37.5,
      splitHelper: 25,
      feeThreshold: 600000,
      feeStandard: 600,
      feeHigh: 1200,
      branchName: 'PONDY MAIN',
      branchCode: '010900',
      packetRate: 150,
      rateWhatsapp: '9876543210',
      rateRounding: 'up',
      agriPercent: 86,
      nonAgriPercent: 70,
      nonAgriAbove5lPercent: 64,
      reminderDays: 14,
      reminder: { due: true, gross: true, nett: false, items: true, notice: 'Custom Notice', fontScale: 1.1 },
      updatedAt: '2026-11-24T12:00:00.000Z'
    };

    const store = new GoldDeskStore();
    store.currentUser = { uid, email: 'aravind@gmail.com' };
    store.lastUid = uid;
    store.loans = [{ id: 'LOAN-KEEP-1', ledger: '224/55', amount: 300000, charge: 500, date: '2026-11-10' }];
    store.customers = [{ id: 'CUST-KEEP-1', name: 'Lakshmi', mobile: '9999988888', address: 'Salem' }];
    store.sdk = {
      db: {},
      fsMod: {
        doc: (dbOrDoc, ...segs) => ({ path: [dbOrDoc?.path, ...segs].filter(Boolean).join('/') }),
        collection: (_doc, colName) => ({ colName }),
        query: (colRef) => colRef,
        where: () => ({}),
        getDocFromServer: async (ref) => {
          const data = ref.path === `users/${uid}/settings/main` ? remoteSettings : null;
          return { exists: () => Boolean(data), data: () => data };
        },
        getDocsFromServer: async () => {
          throw new Error('syncSettingsOnly must NOT query customers/loans collections');
        },
        writeBatch: () => ({ set: () => {}, delete: () => {}, commit: async () => {} }),
        setDoc: async (ref) => {
          committedPaths.push(ref.path);
        }
      }
    };

    const res = await store.syncSettingsOnly({ showResultToast: false });
    assert.equal(res, true);
    assert.equal(store.settings.branchName, 'PONDY MAIN');
    assert.equal(store.settings.feeThreshold, 600000);
    assert.equal(store.settings.packetRate, 150);
    assert.equal(store.settings.rateRounding, 'up');
    assert.equal(store.settings.agriPercent, 86);
    assert.equal(store.settings.reminder.notice, 'Custom Notice');
    // Financial records remain untouched
    assert.equal(store.loans.length, 1);
    assert.equal(store.loans[0].id, 'LOAN-KEEP-1');
    assert.equal(store.customers.length, 1);
    assert.equal(['synced', 'restored'].includes(store.settingsSyncStatus.kind), true);
  }).finally(() => {
    clearVolatileCloudTokens();
    clearMemoryKeyCache(tmpDir);
    fs.rmSync(tmpDir, { recursive: true, force: true });
  });
});

test('GoldDeskStore.syncNow and hasActiveDriveSession automatically upload pending local photos to Drive', async () => {
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'golddesk-drive-autoupload-'));
  const mockSafe = createMockSafeStorage();
  const prevFetch = globalThis.fetch;
  clearVolatileCloudTokens();

  await withMockElectronVault(tmpDir, mockSafe, async () => {
    const uid = 'uid_drive_upload';
    const pushedPhotos = [];
    let uploadCalls = 0;

    globalThis.fetch = async (url, opts = {}) => {
      const u = String(url || '');
      if (u.includes('www.googleapis.com/drive/v3/files?q=')) {
        return { ok: true, status: 200, json: async () => ({ files: [{ id: 'folder-abc' }] }) };
      }
      if (u.includes('upload/drive/v3/files')) {
        uploadCalls++;
        return {
          ok: true,
          status: 200,
          json: async () => ({ id: 'drive-file-999', webViewLink: 'https://drive.google.com/file/d/drive-file-999/view' })
        };
      }
      return { ok: false, status: 404, json: async () => ({}) };
    };

    const store = new GoldDeskStore();
    store.currentUser = { uid, email: 'jkagency29@gmail.com' };
    store.lastUid = uid;
    store.settings = {
      ...store.settings,
      cloudStorage: {
        googleDriveEnabled: true,
        googleDriveAccountName: 'JK AGENCY',
        googleDriveAccountEmail: 'jkagency29@gmail.com',
        googleDriveFolderId: 'folder-abc'
      }
    };
    assert.equal(store.hasActiveDriveSession(), false);

    setCachedDriveToken('ya29.active-session-token');
    assert.equal(store.hasActiveDriveSession(), true);

    store.photos = [
      {
        id: 'img_pending_1',
        userId: uid,
        loanId: 'loan_224_52',
        customerId: '',
        ledger: '224/52',
        type: 'gold',
        mimeType: 'image/jpeg',
        dataUrl: 'data:image/jpeg;base64,/9j/4AAQSkZJRg==',
        storageProvider: 'local',
        cloudUrl: '',
        filename: 'GoldDesk_224_52_gold_img_pending_1.jpg',
        createdAt: '2026-11-26T00:00:00.000Z'
      }
    ];

    store.sdk = {
      db: {},
      fsMod: {
        doc: (dbOrDoc, ...segs) => ({ path: [dbOrDoc?.path, ...segs].filter(Boolean).join('/') }),
        collection: (_doc, colName) => ({ colName }),
        query: (colRef) => colRef,
        where: () => ({}),
        getDocFromServer: async () => ({ exists: () => false, data: () => null }),
        getDocsFromServer: async () => ({ empty: true, docs: [] }),
        writeBatch: () => {
          const ops = [];
          return {
            set: (ref, data) => ops.push({ path: ref.path, data }),
            delete: () => {},
            commit: async () => {
              for (const op of ops) {
                if (op.path.includes('/photos/')) pushedPhotos.push(op.data);
              }
            }
          };
        },
        setDoc: async () => {}
      }
    };

    const ok = await store.syncNow({ forceAdoptAllLocal: false, showResultToast: false });
    assert.equal(ok, true);
    // Allow background hydrate/upload + flushVaultWrites + Firestore batch commit fired by syncNow to finish
    for (let i = 0; i < 40 && !pushedPhotos.some((p) => p.id === 'img_pending_1' && p.storageProvider === 'gdrive'); i++) {
      await new Promise((r) => setTimeout(r, 25));
    }

    assert.equal(uploadCalls, 1);
    assert.equal(store.photos[0].storageProvider, 'gdrive');
    assert.equal(store.photos[0].cloudUrl, 'https://drive.google.com/file/d/drive-file-999/view');
    assert.ok(pushedPhotos.some((p) => p.id === 'img_pending_1' && p.storageProvider === 'gdrive'));
  }).finally(() => {
    globalThis.fetch = prevFetch;
    clearVolatileCloudTokens();
    clearMemoryKeyCache(tmpDir);
    fs.rmSync(tmpDir, { recursive: true, force: true });
  });
});

test('driveOAuth PKCE, offline auth URL, code exchange, refresh rotation, revocation, and transient network error classification', async () => {
  const driveOAuth = require('../driveOAuth.js');

  const pkce = driveOAuth.generatePkcePair();
  assert.ok(pkce.codeVerifier.length >= 43);
  assert.equal(pkce.codeChallengeMethod, 'S256');
  const expectedChallenge = crypto.createHash('sha256').update(pkce.codeVerifier).digest('base64url');
  assert.equal(pkce.codeChallenge, expectedChallenge);

  const authUrl = driveOAuth.buildDesktopAuthUrl({
    clientId: '387085422488-desktopclient.apps.googleusercontent.com',
    redirectUri: 'http://127.0.0.1:48721/oauth/callback',
    state: 'state_abc',
    codeChallenge: pkce.codeChallenge,
    loginHint: 'jkagency29@gmail.com',
    forceConsent: true
  });
  const parsedUrl = new URL(authUrl);
  assert.equal(parsedUrl.searchParams.get('response_type'), 'code');
  assert.equal(parsedUrl.searchParams.get('access_type'), 'offline');
  assert.equal(parsedUrl.searchParams.get('prompt'), 'consent');
  assert.equal(parsedUrl.searchParams.get('code_challenge_method'), 'S256');
  assert.equal(parsedUrl.searchParams.get('code_challenge'), pkce.codeChallenge);
  assert.equal(parsedUrl.searchParams.get('login_hint'), 'jkagency29@gmail.com');
  assert.equal(parsedUrl.searchParams.get('scope')?.includes(driveOAuth.DRIVE_FILE_SCOPE), true);

  // Code exchange returns refresh_token + access_token
  const ex = await driveOAuth.exchangeAuthCodeForTokens(
    {
      clientId: '387085422488-desktopclient.apps.googleusercontent.com',
      clientSecret: 'GOCSPX-test-secret-value',
      code: '4/0authcode',
      codeVerifier: pkce.codeVerifier,
      redirectUri: 'http://127.0.0.1:48721/oauth/callback'
    },
    {
      postFormFn: async (_url, params) => {
        assert.equal(params.grant_type, 'authorization_code');
        assert.equal(params.code_verifier, pkce.codeVerifier);
        return {
          status: 200,
          json: {
            access_token: 'ya29.initial_access',
            refresh_token: '1//0g_initial_refresh',
            expires_in: 3600
          }
        };
      }
    }
  );
  assert.equal(ex.ok, true);
  assert.equal(ex.accessToken, 'ya29.initial_access');
  assert.equal(ex.refreshToken, '1//0g_initial_refresh');

  // Refresh with rotation keeps new refresh_token
  const refRotated = await driveOAuth.refreshAccessTokenWithRefreshToken(
    {
      clientId: '387085422488-desktopclient.apps.googleusercontent.com',
      clientSecret: 'GOCSPX-test-secret-value',
      refreshToken: '1//0g_initial_refresh'
    },
    {
      postFormFn: async (_url, params) => {
        assert.equal(params.grant_type, 'refresh_token');
        return {
          status: 200,
          json: {
            access_token: 'ya29.renewed_access',
            refresh_token: '1//0g_rotated_refresh',
            expires_in: 3599
          }
        };
      }
    }
  );
  assert.equal(refRotated.ok, true);
  assert.equal(refRotated.accessToken, 'ya29.renewed_access');
  assert.equal(refRotated.refreshToken, '1//0g_rotated_refresh');

  // Revocation (invalid_grant) marks revoked + interactionRequired
  const revokedRes = await driveOAuth.refreshAccessTokenWithRefreshToken(
    {
      clientId: '387085422488-desktopclient.apps.googleusercontent.com',
      clientSecret: 'GOCSPX-test-secret-value',
      refreshToken: '1//0g_dead_refresh'
    },
    {
      postFormFn: async () => ({
        status: 400,
        json: { error: 'invalid_grant', error_description: 'Token has been expired or revoked.' }
      })
    }
  );
  assert.equal(revokedRes.ok, false);
  assert.equal(revokedRes.revoked, true);
  assert.equal(revokedRes.interactionRequired, true);
  assert.equal(revokedRes.transient, false);

  // Network error classifies as transient without marking revoked
  const netErrRes = await driveOAuth.refreshAccessTokenWithRefreshToken(
    {
      clientId: '387085422488-desktopclient.apps.googleusercontent.com',
      clientSecret: 'GOCSPX-test-secret-value',
      refreshToken: '1//0g_valid_refresh'
    },
    {
      postFormFn: async () => {
        throw new Error('ECONNRESET');
      }
    }
  );
  assert.equal(netErrRes.ok, false);
  assert.equal(netErrRes.transient, true);
  assert.equal(netErrRes.revoked, false);
  assert.equal(netErrRes.interactionRequired, false);
});

test('GoldDeskStore uses permanent offline refresh token across restarts, proactive expiry buffer, transient network errors, and revocation', async () => {
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'golddesk-offline-store-'));
  const mockSafe = createMockSafeStorage();
  const prevFetch = globalThis.fetch;
  clearVolatileCloudTokens();

  await withMockElectronVault(tmpDir, mockSafe, async () => {
    let refreshMode = 'ok';
    let offlineRefreshCalls = 0;
    let disconnectCalls = 0;
    const pushedPhotos = [];

    globalThis.window.electronAPI.driveGetOfflineConfig = async () => ({
      supported: true,
      configured: true,
      source: 'vault',
      clientId: '387085422488-desktop.apps.googleusercontent.com',
      clientIdMasked: '3870854224…esktop.apps.googleusercontent.com',
      hasSecret: true,
      hasRefreshToken: refreshMode !== 'revoked',
      accountEmail: 'jkagency29@gmail.com',
      revoked: refreshMode === 'revoked',
      lastRefreshError: ''
    });

    globalThis.window.electronAPI.driveRefreshOffline = async ({ force }) => {
      offlineRefreshCalls++;
      if (refreshMode === 'transient') {
        return {
          ok: false,
          transient: true,
          revoked: false,
          hasRefreshToken: true,
          interactionRequired: false,
          error: 'Network error while renewing Google Drive session.'
        };
      }
      if (refreshMode === 'revoked') {
        return {
          ok: false,
          revoked: true,
          hasRefreshToken: false,
          interactionRequired: true,
          error: 'Google Drive authorization expired or was revoked.'
        };
      }
      return {
        ok: true,
        accessToken: force ? 'ya29.proactive_renewed' : 'ya29.startup_restored',
        expiresIn: 3600,
        hasRefreshToken: true,
        accountEmail: 'jkagency29@gmail.com'
      };
    };

    globalThis.window.electronAPI.driveDisconnectOffline = async () => {
      disconnectCalls++;
      return { ok: true };
    };

    globalThis.window.electronAPI.signInWithGoogle = async () => {
      throw new Error('Browser sign-in must NOT open when offline refresh token handles renewal');
    };

    globalThis.fetch = async (url, init) => {
      const u = String(url || '');
      if (u.includes('upload/drive/v3/files')) {
        assert.match(String(init?.headers?.Authorization || ''), /^Bearer ya29\./);
        return {
          ok: true,
          status: 200,
          json: async () => ({ id: 'drive-id-1', webViewLink: 'https://drive.google.com/file/d/drive-id-1/view' })
        };
      }
      return { ok: false, status: 404, json: async () => ({}) };
    };

    const store = new GoldDeskStore();
    store.currentUser = { uid: 'uid_perm_1', email: 'jkagency29@gmail.com' };
    store.lastUid = 'uid_perm_1';
    store.settings = {
      ...store.settings,
      cloudStorage: {
        googleDriveEnabled: true,
        googleDriveAccountName: 'JK AGENCY',
        googleDriveAccountEmail: 'jkagency29@gmail.com',
        googleDriveFolderId: 'fld_perm'
      }
    };
    store.photos = [
      {
        id: 'img_pending_offline',
        userId: 'uid_perm_1',
        loanId: 'L-1',
        customerId: '',
        ledger: '224/55',
        type: 'gold',
        mimeType: 'image/jpeg',
        dataUrl: 'data:image/jpeg;base64,/9j/4AAQSkZJRg==',
        storageProvider: 'local',
        cloudUrl: '',
        filename: 'GoldDesk_224_55.jpg',
        createdAt: '2026-11-26T00:00:00.000Z'
      }
    ];
    store.sdk = {
      db: {},
      fsMod: {
        doc: (dbOrDoc, ...segs) => ({ path: [dbOrDoc?.path, ...segs].filter(Boolean).join('/') }),
        collection: (_doc, colName) => ({ colName }),
        query: (colRef) => colRef,
        where: () => ({}),
        getDocFromServer: async () => ({ exists: () => false, data: () => null }),
        getDocsFromServer: async () => ({ empty: true, docs: [] }),
        writeBatch: () => {
          const ops = [];
          return {
            set: (ref, data) => ops.push({ path: ref.path, data }),
            delete: () => {},
            commit: async () => {
              for (const op of ops) {
                if (op.path.includes('/photos/')) pushedPhotos.push(op.data);
              }
            }
          };
        },
        setDoc: async () => {}
      }
    };

    // Cold startup: no volatile access token in memory yet -> restoreAndRefreshDriveSession renews silently
    await store.restoreAndRefreshDriveSession();
    assert.equal(offlineRefreshCalls >= 1, true);
    assert.equal(getCachedDriveToken(), 'ya29.startup_restored');
    assert.equal(store.hasActiveDriveSession(), true);
    assert.equal(store.driveOfflineStatus.hasRefreshToken, true);

    for (let i = 0; i < 40 && !pushedPhotos.some((p) => p.id === 'img_pending_offline'); i++) {
      await new Promise((r) => setTimeout(r, 25));
    }
    assert.equal(store.photos[0].storageProvider, 'gdrive');

    // Proactive refresh triggers BEFORE expiry when cached token has < 5 min remaining
    setCachedDriveToken('ya29.soon_to_expire', 120 * 1000);
    const proactiveTok = await store.resolveValidDriveToken(false, { allowSystemSilent: true });
    assert.equal(proactiveTok, 'ya29.proactive_renewed');

    // Transient network error keeps hasRefreshToken true (does NOT mark user disconnected)
    clearVolatileCloudTokens();
    await store.clearDriveSessionVault();
    refreshMode = 'transient';
    const transientTok = await store.resolveValidDriveToken(false, { allowSystemSilent: true });
    assert.equal(transientTok, null);
    assert.equal(store.driveOfflineStatus.transientError, true);
    assert.equal(store.driveOfflineStatus.hasRefreshToken, true);
    assert.equal(store.hasActiveDriveSession(), true);

    // Genuine revocation clears hasRefreshToken and marks revoked
    await store.clearDriveSessionVault();
    refreshMode = 'revoked';
    const revokedTok = await store.resolveValidDriveToken(false, { allowSystemSilent: true });
    assert.equal(revokedTok, null);
    assert.equal(store.driveOfflineStatus.revoked, true);
    assert.equal(store.driveOfflineStatus.hasRefreshToken, false);
    assert.equal(store.hasActiveDriveSession(), false);

    // Manual disconnect calls driveDisconnectOffline
    store.clearProactiveDriveRefreshTimer();
    await store.disconnectGoogleDrive();
    assert.equal(disconnectCalls, 1);
    assert.equal(store.settings.cloudStorage.googleDriveEnabled, false);
  }).finally(() => {
    globalThis.fetch = prevFetch;
    clearVolatileCloudTokens();
    clearMemoryKeyCache(tmpDir);
    fs.rmSync(tmpDir, { recursive: true, force: true });
  });
});





