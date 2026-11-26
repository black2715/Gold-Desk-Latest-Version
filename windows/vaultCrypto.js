const crypto = require('crypto');
const fs = require('fs');
const path = require('path');

const VAULT_MAGIC = 'GDVAULT1:';
const KEY_MAGIC = 'GDKEY1';
const FALLBACK_KEY_ENV = 'GOLDDESK_VAULT_KEY_HEX';

const memoryKeysByDir = new Map();

function encryptVaultPayload(plaintextUtf8, keyBuf) {
  if (!Buffer.isBuffer(keyBuf) || keyBuf.length !== 32) {
    throw new Error('Vault key must be a 32-byte Buffer.');
  }
  const iv = crypto.randomBytes(12);
  const cipher = crypto.createCipheriv('aes-256-gcm', keyBuf, iv);
  const encrypted = Buffer.concat([
    cipher.update(String(plaintextUtf8 ?? ''), 'utf8'),
    cipher.final()
  ]);
  const tag = cipher.getAuthTag();
  return VAULT_MAGIC + Buffer.concat([iv, tag, encrypted]).toString('base64');
}

function decryptVaultPayload(storedValue, keyBuf) {
  if (!Buffer.isBuffer(keyBuf) || keyBuf.length !== 32) {
    throw new Error('Vault key must be a 32-byte Buffer.');
  }
  const raw = String(storedValue || '').trim();
  if (!raw.startsWith(VAULT_MAGIC)) {
    throw new Error('Unrecognized vault ciphertext format.');
  }
  const packed = Buffer.from(raw.slice(VAULT_MAGIC.length), 'base64');
  if (packed.length < 28) {
    throw new Error('Corrupted vault payload.');
  }
  const iv = packed.subarray(0, 12);
  const tag = packed.subarray(12, 28);
  const ciphertext = packed.subarray(28);
  const decipher = crypto.createDecipheriv('aes-256-gcm', keyBuf, iv);
  decipher.setAuthTag(tag);
  const plain = Buffer.concat([decipher.update(ciphertext), decipher.final()]);
  return plain.toString('utf8');
}

function ensureDir(dirPath) {
  fs.mkdirSync(dirPath, { recursive: true });
}

function writeAtomic(filePath, contentUtf8) {
  ensureDir(path.dirname(filePath));
  const tmpPath = `${filePath}.tmp.${process.pid}`;
  fs.writeFileSync(tmpPath, contentUtf8, { encoding: 'utf8', mode: 0o600 });
  fs.renameSync(tmpPath, filePath);
}

function getOrCreateVaultKey(vaultDir, safeStorageApi = null) {
  const dir = path.resolve(String(vaultDir || ''));
  if (!dir) throw new Error('Vault directory is required.');

  const keyFile = path.join(dir, 'golddesk-key.enc');
  const osKeyAvailable = Boolean(
    safeStorageApi &&
    typeof safeStorageApi.isEncryptionAvailable === 'function' &&
    safeStorageApi.isEncryptionAvailable()
  );

  if (memoryKeysByDir.has(dir)) {
    return memoryKeysByDir.get(dir);
  }

  if (fs.existsSync(keyFile)) {
    const raw = fs.readFileSync(keyFile, 'utf8').trim();
    const record = JSON.parse(raw);
    if (record?.v !== KEY_MAGIC || typeof record?.payload !== 'string') {
      throw new Error('Unsupported vault key format.');
    }
    let keyBuf = null;
    if (record.mode === 'safeStorage') {
      if (!osKeyAvailable) {
        throw new Error('Windows secure credential storage is unavailable.');
      }
      const decryptedB64 = safeStorageApi.decryptString(Buffer.from(record.payload, 'base64'));
      keyBuf = Buffer.from(decryptedB64, 'base64');
    } else if (record.mode === 'env' && process.env[FALLBACK_KEY_ENV]) {
      keyBuf = Buffer.from(String(process.env[FALLBACK_KEY_ENV]), 'hex');
    } else {
      throw new Error('Unsupported vault key mode.');
    }
    if (!Buffer.isBuffer(keyBuf) || keyBuf.length !== 32) {
      throw new Error('Invalid vault key length.');
    }
    memoryKeysByDir.set(dir, keyBuf);
    return keyBuf;
  }

  const newKey = crypto.randomBytes(32);
  if (osKeyAvailable) {
    const wrapped = safeStorageApi.encryptString(newKey.toString('base64'));
    writeAtomic(
      keyFile,
      JSON.stringify({
        v: KEY_MAGIC,
        mode: 'safeStorage',
        payload: Buffer.from(wrapped).toString('base64'),
        createdAt: new Date().toISOString()
      })
    );
    memoryKeysByDir.set(dir, newKey);
    return newKey;
  }

  if (process.env[FALLBACK_KEY_ENV]) {
    const envKey = Buffer.from(String(process.env[FALLBACK_KEY_ENV]), 'hex');
    if (envKey.length === 32) {
      memoryKeysByDir.set(dir, envKey);
      return envKey;
    }
  }

  throw new Error('Electron safeStorage OS encryption is unavailable on this host.');
}

function vaultFileForSlot(vaultDir, slot) {
  if (slot === 'state') return path.join(vaultDir, 'golddesk-state.enc');
  if (slot === 'photos') return path.join(vaultDir, 'golddesk-photos.enc');
  if (slot === 'meta') return path.join(vaultDir, 'golddesk-meta.enc');
  if (slot === 'session') return path.join(vaultDir, 'golddesk-session.enc');
  if (slot === 'oauth') return path.join(vaultDir, 'golddesk-oauth.enc');
  if (slot === 'drive_tokens') return path.join(vaultDir, 'golddesk-drive-tokens.enc');
  throw new Error('Invalid vault slot.');
}

function writeVaultSlot(vaultDir, slot, jsonObjOrText, safeStorageApi = null) {
  const filePath = vaultFileForSlot(vaultDir, slot);
  const keyBuf = getOrCreateVaultKey(vaultDir, safeStorageApi);
  const text = typeof jsonObjOrText === 'string'
    ? jsonObjOrText
    : JSON.stringify(jsonObjOrText);
  const sealed = encryptVaultPayload(text, keyBuf);
  writeAtomic(filePath, sealed);
  return true;
}

function readVaultSlot(vaultDir, slot, safeStorageApi = null) {
  const filePath = vaultFileForSlot(vaultDir, slot);
  if (!fs.existsSync(filePath)) return null;
  const sealed = fs.readFileSync(filePath, 'utf8');
  if (!sealed.trim()) return null;
  const keyBuf = getOrCreateVaultKey(vaultDir, safeStorageApi);
  return decryptVaultPayload(sealed, keyBuf);
}

function deleteVaultSlot(vaultDir, slot) {
  const filePath = vaultFileForSlot(vaultDir, slot);
  try {
    if (fs.existsSync(filePath)) fs.unlinkSync(filePath);
  } catch (_) {}
  return true;
}

function clearVaultSlots(vaultDir) {
  for (const slot of ['state', 'photos', 'meta', 'session', 'oauth', 'drive_tokens']) {
    deleteVaultSlot(vaultDir, slot);
  }
  return true;
}

function clearMemoryKeyCache(vaultDir = '') {
  if (vaultDir) memoryKeysByDir.delete(path.resolve(vaultDir));
  else memoryKeysByDir.clear();
}

module.exports = {
  VAULT_MAGIC,
  KEY_MAGIC,
  encryptVaultPayload,
  decryptVaultPayload,
  getOrCreateVaultKey,
  writeVaultSlot,
  readVaultSlot,
  deleteVaultSlot,
  clearVaultSlots,
  clearMemoryKeyCache
};
