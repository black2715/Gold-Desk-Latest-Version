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
import { GoldDeskStore } from '../app/js/store.js';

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

