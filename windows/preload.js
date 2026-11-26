const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('electronAPI', {
  platform: 'windows',
  isDesktop: true,
  appVersion: '1.0.0',
  fetchGoldRate: (customProxyUrl = '') => ipcRenderer.invoke('golddesk:fetch-gold-rate', String(customProxyUrl || '')),
  saveFileDialog: (options) => ipcRenderer.invoke('golddesk:save-file', options),
  copyImageDataUrl: (dataUrl) => ipcRenderer.invoke('golddesk:copy-image', String(dataUrl || '')),
  copyText: (text) => ipcRenderer.invoke('golddesk:copy-text', String(text || '')),
  openExternal: (url) => ipcRenderer.invoke('golddesk:open-external', String(url || '')),
  openPdfBase64: (dataUrl, filename) => ipcRenderer.invoke('golddesk:open-pdf', {
    dataUrl: String(dataUrl || ''),
    filename: String(filename || 'GoldDesk_KYC.pdf')
  }),
  signInWithGoogle: (options) => ipcRenderer.invoke('golddesk:google-auth', options || {}),
  refreshDriveTokenSilent: (options) => ipcRenderer.invoke('golddesk:drive-refresh-silent', options || {}),
  driveGetOfflineConfig: (uid = '') => ipcRenderer.invoke('golddesk:drive-offline-status', String(uid || '')),
  driveSaveOfflineConfig: (cfg) => ipcRenderer.invoke('golddesk:drive-offline-config-save', cfg || {}),
  driveClearOfflineConfig: () => ipcRenderer.invoke('golddesk:drive-offline-config-clear'),
  driveConnectOffline: (options) => ipcRenderer.invoke('golddesk:drive-offline-connect', options || {}),
  driveRefreshOffline: (options) => ipcRenderer.invoke('golddesk:drive-offline-refresh', options || {}),
  driveDisconnectOffline: (options) => ipcRenderer.invoke('golddesk:drive-offline-disconnect', options || {}),
  vaultRead: (slot) => ipcRenderer.invoke('golddesk:vault-read', String(slot || '')),
  vaultWrite: (slot, payload) => ipcRenderer.invoke('golddesk:vault-write', {
    slot: String(slot || ''),
    payload: typeof payload === 'string' ? payload : JSON.stringify(payload ?? null)
  }),
  vaultDeleteSlot: (slot) => ipcRenderer.invoke('golddesk:vault-delete-slot', String(slot || '')),
  vaultClear: () => ipcRenderer.invoke('golddesk:vault-clear')
});
