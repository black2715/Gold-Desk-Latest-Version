import test from 'node:test';
import assert from 'node:assert/strict';
import crypto from 'node:crypto';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { createRequire } from 'node:module';

import {
  isAllowedExternalUrl,
  isAllowedGoldRateUrl,
  isAllowedWhatsAppUrl,
  isRateDeviationAboveThreshold,
  isValidMobile,
  isValidOptionalAadhaar,
  isValidWhatsappTarget,
  isWhatsAppGroupUrl,
  sanitizeErrorMessage,
  sanitizeFilename,
  sanitizeText,
  validateGoldRate,
  validateWeightText
} from '../app/js/inputValidator.js';
import {
  fetchLiveGoldRate,
  resolveWithLastKnownFallback
} from '../app/js/goldRateFetcher.js';
import {
  validateCustomerRequiredFields,
  validateLoanFormValues,
  validateSettingsFormValues
} from '../app/js/businessLogic.js';

const require = createRequire(import.meta.url);
const {
  VAULT_MAGIC,
  clearMemoryKeyCache,
  clearVaultSlots,
  decryptVaultPayload,
  encryptVaultPayload,
  readVaultSlot,
  writeVaultSlot
} = require('../vaultCrypto.js');

test('validateGoldRate enforces sane numeric bounds (1000..200000) and >10% deviation detection', () => {
  assert.equal(validateGoldRate(999), false);
  assert.equal(validateGoldRate(200001), false);
  assert.equal(validateGoldRate(''), false);
  assert.equal(validateGoldRate(NaN), false);
  assert.equal(validateGoldRate(1000), true);
  assert.equal(validateGoldRate(8520), true);
  assert.equal(validateGoldRate(200000), true);

  assert.equal(isRateDeviationAboveThreshold(8800, 8000), false); // exactly +10%
  assert.equal(isRateDeviationAboveThreshold(8801, 8000), true);  // >10% up
  assert.equal(isRateDeviationAboveThreshold(7199, 8000), true);  // >10% down
  assert.equal(isRateDeviationAboveThreshold(8500, 0), false);    // no prior baseline
});

test('URL allowlists permit only official HTTPS PNB rate host and safe external destinations', () => {
  assert.equal(isAllowedGoldRateUrl('https://digigoldloan.pnb.bank.in/'), true);
  assert.equal(isAllowedGoldRateUrl('https://digigoldloan.pnb.bank.in/GoldLoan/Processor/CustomerLogin'), true);

  assert.equal(isAllowedGoldRateUrl('http://digigoldloan.pnb.bank.in/'), false);
  assert.equal(isAllowedGoldRateUrl('https://corsproxy.io/?https://digigoldloan.pnb.bank.in/'), false);
  assert.equal(isAllowedGoldRateUrl('https://api.allorigins.win/raw?url=https://digigoldloan.pnb.bank.in/'), false);
  assert.equal(isAllowedGoldRateUrl('https://user:pass@digigoldloan.pnb.bank.in/'), false);
  assert.equal(isAllowedGoldRateUrl('https://digigoldloan.pnb.bank.in:8443/'), false);
  assert.equal(isAllowedGoldRateUrl('https://evil.example.com/'), false);

  assert.equal(isAllowedExternalUrl('https://wa.me/919876543210'), true);
  assert.equal(isAllowedExternalUrl('https://chat.whatsapp.com/AbCdEfGh123456'), true);
  assert.equal(isAllowedExternalUrl('https://drive.google.com/file/d/abc/view'), true);
  assert.equal(isAllowedExternalUrl('javascript:alert(1)'), false);
  assert.equal(isAllowedExternalUrl('file:///C:/Windows/win.ini'), false);
  assert.equal(isAllowedExternalUrl('http://wa.me/919876543210'), false);
  assert.equal(isAllowedExternalUrl('https://untrusted.example.org/'), false);

  assert.equal(isWhatsAppGroupUrl('https://chat.whatsapp.com/AbCdEfGh123456'), true);
  assert.equal(isWhatsAppGroupUrl('http://chat.whatsapp.com/AbCdEfGh123456'), false);
  assert.equal(isWhatsAppGroupUrl('https://chat.whatsapp.com/'), false);
  assert.equal(isWhatsAppGroupUrl('https://user:pass@chat.whatsapp.com/AbCdEfGh123'), false);

  assert.equal(isAllowedWhatsAppUrl('https://chat.whatsapp.com/AbCdEfGh123456'), true);
  assert.equal(isAllowedWhatsAppUrl('https://wa.me/919876543210'), true);
  assert.equal(isAllowedWhatsAppUrl('https://evil.example.org/'), false);

  assert.equal(isValidWhatsappTarget('9876543210', true), true);
  assert.equal(isValidWhatsappTarget('https://chat.whatsapp.com/AbCdEfGh123456', true), true);
  assert.equal(isValidWhatsappTarget('https://evil.example.org/invite', true), false);
  assert.equal(isValidWhatsappTarget('12345', true), false);
});

test('Input validation & sanitization scrub control chars, validate Indian mobile/Aadhaar/weight, and hide internal error details', () => {
  assert.equal(sanitizeText('  Ramesh\u0000\u0007   Kumar  \n '), 'Ramesh Kumar');
  assert.equal(sanitizeFilename('../../etc/passwd'), 'passwd');
  assert.equal(sanitizeFilename('KYC Doc <Test>.pdf'), 'KYC_Doc__Test_.pdf');

  assert.equal(isValidMobile('9876543210', true), true);
  assert.equal(isValidMobile('+91 98765 43210', true), true);
  assert.equal(isValidMobile('12345', true), false);
  assert.equal(isValidMobile('0000000000', true), false);

  assert.equal(isValidOptionalAadhaar(''), true);
  assert.equal(isValidOptionalAadhaar('1234 5678 9012'), true);
  assert.equal(isValidOptionalAadhaar('12345'), false);
  assert.equal(isValidOptionalAadhaar('000000000000'), false);

  assert.equal(validateWeightText(''), true);
  assert.equal(validateWeightText('24.50 gm'), true);
  assert.equal(validateWeightText('0'), false);
  assert.equal(validateWeightText('-5g'), false);
  assert.equal(validateWeightText('abc'), false);

  assert.notEqual(validateCustomerRequiredFields({ name: 'Ravi', mobile: '9876543210', address: 'Salem', aadhaar: '123' }), '');
  assert.equal(validateCustomerRequiredFields({ name: 'Ravi', mobile: '9876543210', address: 'Salem', aadhaar: '123456789012', nomineeAge: '42' }), '');
  assert.notEqual(validateLoanFormValues({ amount: '0', charge: '500', received: '0', date: '2026-03-11', weight: '10g' }), '');
  assert.notEqual(validateSettingsFormValues({
    appraiser1Name: 'A1',
    appraiser2Name: 'A2',
    helperName: 'H1',
    split1: 40,
    split2: 40,
    splitHelper: 20,
    packetRate: 100,
    rateProxy: 'https://corsproxy.io/?url=https://digigoldloan.pnb.bank.in/'
  }), '');

  const scrubbed = sanitizeErrorMessage('Fetch failed for https://internal.local/secret at doWork(C:\\Users\\alice\\app.js:12:4) user@example.com');
  assert.equal(scrubbed.includes('https://'), false);
  assert.equal(scrubbed.includes('C:\\Users'), false);
  assert.equal(scrubbed.includes('user@example.com'), false);
  assert.equal(sanitizeErrorMessage('ENOENT: no such file or directory'), 'Something went wrong. Please try again.');
});

test('resolveWithLastKnownFallback rejects untrusted custom URL, flags >10% spikes, and falls back to last known rate offline', async () => {
  const blocked = await fetchLiveGoldRate('https://api.allorigins.win/raw?url=https://digigoldloan.pnb.bank.in/');
  assert.equal(blocked.ok, false);
  assert.match(blocked.error, /digigoldloan\.pnb\.bank\.in/i);

  const normal = resolveWithLastKnownFallback(
    { ok: true, rate: 8400, rate24: 9164, sourceUrl: 'https://digigoldloan.pnb.bank.in/', fetchedAt: '2026-03-11T09:00:00.000Z' },
    { rate: 8200, agriPercent: 85, nonAgriPercent: 68 }
  );
  assert.equal(normal.ok, true);
  assert.equal(normal.isFallback, false);
  assert.equal(normal.requiresConfirmation, false);
  assert.equal(normal.rate, 8400);

  const spike = resolveWithLastKnownFallback(
    { ok: true, rate: 9500, rate24: 10364, sourceUrl: 'https://digigoldloan.pnb.bank.in/', fetchedAt: '2026-03-11T09:00:00.000Z' },
    { rate: 8200 }
  );
  assert.equal(spike.ok, true);
  assert.equal(spike.requiresConfirmation, true);
  assert.equal(spike.previousRate, 8200);
  assert.equal(spike.rate, 9500);

  const offlineFallback = resolveWithLastKnownFallback(
    { ok: false, error: 'Network unavailable' },
    { rate: 8200, rateVia: 'https://digigoldloan.pnb.bank.in/', rateFetchedAt: '2026-03-10T10:00:00.000Z' }
  );
  assert.equal(offlineFallback.ok, true);
  assert.equal(offlineFallback.isFallback, true);
  assert.equal(offlineFallback.rate, 8200);
  assert.equal(offlineFallback.sourceUrl, 'https://digigoldloan.pnb.bank.in/');
  assert.equal(offlineFallback.fetchedAt, '2026-03-10T10:00:00.000Z');
});

test('vaultCrypto encrypts customer/KYC records at rest and restores full unmasked data cleanly', () => {
  const tmpVaultDir = fs.mkdtempSync(path.join(os.tmpdir(), 'golddesk-vault-test-'));
  const mockMasterKey = crypto.randomBytes(32);
  const mockSafeStorage = {
    isEncryptionAvailable: () => true,
    encryptString: (plain) => {
      const iv = Buffer.alloc(12, 7);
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

  try {
    const sampleState = {
      customers: [
        {
          id: 'cust_01',
          name: 'Meenakshi Sundaram',
          mobile: '9876543210',
          aadhaar: '123456789012',
          account: '01040088123456',
          address: '12 Gandhi Road, Salem'
        }
      ],
      photos: {
        kyc_1: {
          id: 'kyc_1',
          type: 'customer_kyc',
          dataUrl: 'data:image/jpeg;base64,/9j/4AAQSkZJRg=='
        }
      }
    };

    writeVaultSlot(tmpVaultDir, 'state', JSON.stringify(sampleState), mockSafeStorage);
    const encFile = path.join(tmpVaultDir, 'golddesk-state.enc');
    const rawOnDisk = fs.readFileSync(encFile, 'utf8');
    assert.equal(rawOnDisk.startsWith(VAULT_MAGIC), true);
    assert.equal(rawOnDisk.includes('Meenakshi Sundaram'), false);
    assert.equal(rawOnDisk.includes('123456789012'), false);
    assert.equal(rawOnDisk.includes('9876543210'), false);
    assert.equal(rawOnDisk.includes('01040088123456'), false);

    // Force fresh key unwrap from golddesk-key.enc
    clearMemoryKeyCache(tmpVaultDir);
    const decryptedJson = readVaultSlot(tmpVaultDir, 'state', mockSafeStorage);
    const restored = JSON.parse(decryptedJson);
    assert.equal(restored.customers[0].name, 'Meenakshi Sundaram');
    assert.equal(restored.customers[0].mobile, '9876543210');
    assert.equal(restored.customers[0].aadhaar, '123456789012');
    assert.equal(restored.customers[0].account, '01040088123456');

    // Wrong key & tamper detection
    const key1 = crypto.randomBytes(32);
    const key2 = crypto.randomBytes(32);
    const sealed = encryptVaultPayload('secret kyc record', key1);
    assert.equal(decryptVaultPayload(sealed, key1), 'secret kyc record');
    assert.throws(() => decryptVaultPayload(sealed, key2));

    clearVaultSlots(tmpVaultDir);
    assert.equal(readVaultSlot(tmpVaultDir, 'state', mockSafeStorage), null);
  } finally {
    clearMemoryKeyCache(tmpVaultDir);
    fs.rmSync(tmpVaultDir, { recursive: true, force: true });
  }
});

test('Electron main.js, preload, HTML, and JS enforce security hardening & live Firebase project without proxies', () => {
  const winRoot = path.resolve(import.meta.dirname, '..');
  const mainSrc = fs.readFileSync(path.join(winRoot, 'main.js'), 'utf8');
  const htmlSrc = fs.readFileSync(path.join(winRoot, 'app/index.html'), 'utf8');
  const firebaseSrc = fs.readFileSync(path.join(winRoot, 'app/js/firebaseClient.js'), 'utf8');
  const fetcherSrc = fs.readFileSync(path.join(winRoot, 'app/js/goldRateFetcher.js'), 'utf8');
  const storeSrc = fs.readFileSync(path.join(winRoot, 'app/js/store.js'), 'utf8');
  const pkgSrc = fs.readFileSync(path.join(winRoot, 'package.json'), 'utf8');

  assert.equal(mainSrc.includes('sandbox: true'), true);
  assert.equal(mainSrc.includes('assertTrustedSender'), true);
  assert.equal(mainSrc.includes('event.senderFrame'), true);
  assert.equal(mainSrc.includes('app.isPackaged'), true);
  assert.equal(mainSrc.includes('will-navigate'), true);
  assert.equal(mainSrc.includes('will-redirect'), true);
  assert.equal(mainSrc.includes('buildAppCspHeader'), true);
  assert.equal(mainSrc.includes('gen-lang-client-0831329296'), true);
  assert.equal(mainSrc.includes('gen-lang-client-0831329296.firebaseapp.com'), true);
  assert.equal(mainSrc.includes('*.web.app'), false);
  assert.equal(mainSrc.includes('spellcheck: false'), true);
  assert.equal(mainSrc.includes('setSpellCheckerEnabled'), true);
  assert.equal(mainSrc.includes('golddesk:drive-refresh-silent'), true);

  const preloadSrc = fs.readFileSync(path.join(winRoot, 'preload.js'), 'utf8');
  const appSrc = fs.readFileSync(path.join(winRoot, 'app/js/app.js'), 'utf8');
  const driveOAuthSrc = fs.readFileSync(path.join(winRoot, 'driveOAuth.js'), 'utf8');
  assert.equal(preloadSrc.includes('refreshDriveTokenSilent'), true);
  assert.equal(preloadSrc.includes('driveConnectOffline'), true);
  assert.equal(preloadSrc.includes('driveRefreshOffline'), true);
  assert.equal(preloadSrc.includes('driveSaveOfflineConfig'), true);
  assert.equal(appSrc.includes('disableSpellcheckInRoot'), true);
  assert.equal(mainSrc.includes('timingSafeEqual'), true);
  assert.equal(driveOAuthSrc.includes("code_challenge_method: 'S256'"), true);
  assert.equal(driveOAuthSrc.includes("access_type: 'offline'"), true);

  assert.equal(htmlSrc.includes('Content-Security-Policy'), true);
  assert.equal(htmlSrc.includes('gen-lang-client-0831329296.firebaseapp.com'), true);
  assert.equal(htmlSrc.includes('spellcheck="false"'), true);
  assert.equal(htmlSrc.includes('lock-root'), false);
  assert.equal(storeSrc.includes('lockApp'), false);
  assert.equal(storeSrc.includes('autoLockMinutes'), false);
  assert.equal(firebaseSrc.includes('gen-lang-client-0831329296.firebaseapp.com'), true);
  assert.equal(pkgSrc.includes('signtoolOptions'), true);
  assert.equal(/"certificateSubjectName"\s*:\s*""/.test(pkgSrc), false);
  assert.equal(/"certificateSha1"\s*:\s*""/.test(pkgSrc), false);

  for (const [name, src] of [
    ['main.js', mainSrc],
    ['driveOAuth.js', driveOAuthSrc],
    ['index.html', htmlSrc],
    ['firebaseClient.js', firebaseSrc],
    ['goldRateFetcher.js', fetcherSrc],
    ['store.js', storeSrc]
  ]) {
    assert.equal(/GOCSPX-/i.test(src), false, `${name} must not hardcode Google OAuth client secrets`);
    assert.equal(/corsproxy\.io/i.test(src), false, `${name} must not contain corsproxy.io`);
    assert.equal(/allorigins\.win/i.test(src), false, `${name} must not contain allorigins.win`);
    assert.equal(/gen-lang-client-0405480155/i.test(src), false, `${name} must not reference stale project`);
    assert.equal(/gen-lang-client-0297488287/i.test(src), false, `${name} must not reference unintended new project`);
    assert.equal(/gen-lang-client-02974882-c8b1a/i.test(src), false, `${name} must not reference unintended auth domain`);
    assert.equal(/witty-equator/i.test(src), false, `${name} must not reference stale project`);
    assert.equal(/remixed-project-id/i.test(src), false, `${name} must not reference placeholder project`);
  }
});

