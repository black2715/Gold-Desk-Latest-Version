import { formatPhoneForWhatsApp } from './businessLogic.js';
import { isAllowedExternalUrl, isAllowedWhatsAppUrl, sanitizeFilename } from './inputValidator.js';

export function esc(str) {
  return String(str ?? '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');
}

export function avatarColor(name) {
  const palette = ['#2563eb', '#0d9488', '#d97706', '#7c3aed', '#e11d48', '#059669'];
  const s = String(name || 'G');
  let h = 0;
  for (let i = 0; i < s.length; i++) h = (h * 31 + s.charCodeAt(i)) >>> 0;
  return palette[h % palette.length];
}

export async function savePngDataUrl(dataUrl, defaultFilename, store) {
  if (!dataUrl) return;
  const safeName = sanitizeFilename(defaultFilename, 'GoldDesk_Image.png');
  if (window.electronAPI?.saveFileDialog) {
    const res = await window.electronAPI.saveFileDialog({
      defaultName: safeName,
      filters: [{ name: 'PNG Image', extensions: ['png'] }],
      content: dataUrl,
      isBinary: true
    });
    if (res?.saved) {
      store?.showToast(`Saved ${safeName}`, 'success');
    }
    return;
  }
  const a = document.createElement('a');
  a.href = dataUrl;
  a.download = safeName;
  a.click();
  store?.showToast(`Downloaded ${safeName}`, 'success');
}

export async function saveJsonText(jsonStr, defaultFilename, store) {
  const safeName = sanitizeFilename(defaultFilename, 'GoldDesk_Backup.json');
  if (window.electronAPI?.saveFileDialog) {
    const res = await window.electronAPI.saveFileDialog({
      defaultName: safeName,
      filters: [{ name: 'JSON Backup', extensions: ['json'] }],
      content: jsonStr,
      isBinary: false
    });
    if (res?.saved) {
      store?.showToast(`Backup saved (${safeName})`, 'success');
    }
    return;
  }
  const blob = new Blob([jsonStr], { type: 'application/json' });
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url;
  a.download = safeName;
  a.click();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
  store?.showToast(`Downloaded ${safeName}`, 'success');
}

export async function copyPngToClipboard(dataUrl, store) {
  if (!dataUrl) return;
  if (window.electronAPI?.copyImageDataUrl) {
    const ok = await window.electronAPI.copyImageDataUrl(dataUrl);
    if (ok) {
      store?.showToast('Poster copied to Windows clipboard — press Ctrl+V in WhatsApp!', 'success');
      return;
    }
  }
  try {
    if (navigator.clipboard && window.ClipboardItem) {
      const resp = await fetch(dataUrl);
      const blob = await resp.blob();
      await navigator.clipboard.write([new ClipboardItem({ 'image/png': blob })]);
      store?.showToast('Image copied to clipboard!', 'success');
      return;
    }
  } catch (_) {}
  store?.showToast('Copy failed — use Download PNG instead.', 'error');
}

export async function copyTextToClipboard(text, store, label = 'Copied to clipboard') {
  if (window.electronAPI?.copyText) {
    await window.electronAPI.copyText(text);
    store?.showToast(label, 'success');
    return;
  }
  try {
    await navigator.clipboard.writeText(text);
    store?.showToast(label, 'success');
  } catch (_) {
    store?.showToast('Unable to access clipboard', 'error');
  }
}

export function openAllowlistedExternalUrl(rawUrl, store) {
  if (!isAllowedExternalUrl(rawUrl)) {
    store?.showToast('Blocked untrusted external link.', 'error');
    return false;
  }
  if (window.electronAPI?.openExternal) {
    window.electronAPI.openExternal(rawUrl);
  } else {
    window.open(rawUrl, '_blank', 'noopener,noreferrer');
  }
  return true;
}

export function openWhatsAppChat(target, message = '', store = null) {
  const trimmed = String(target || '').trim();
  const lower = trimmed.toLowerCase();
  if (lower.startsWith('https://') || lower.startsWith('http://')) {
    if (!isAllowedWhatsAppUrl(trimmed)) {
      store?.showToast('Enter a valid WhatsApp number or https://chat.whatsapp.com/... group invite link.', 'error');
      return false;
    }
    return openAllowlistedExternalUrl(trimmed, store);
  }
  const num = formatPhoneForWhatsApp(trimmed);
  if (!num || num.length < 10) {
    store?.showToast('Enter a valid WhatsApp mobile number or group invite link first.', 'error');
    return false;
  }
  const url = message
    ? `https://wa.me/${num}?text=${encodeURIComponent(message)}`
    : `https://wa.me/${num}`;
  return openAllowlistedExternalUrl(url, store);
}

export async function openPdfAttachment(photo, store) {
  if (!photo) return;
  let dataUrl = photo.dataUrl;
  if ((!dataUrl || !dataUrl.includes('base64,')) && photo.cloudUrl && store?.loadDrivePhoto) {
    store?.showToast('Loading PDF from Google Drive...', 'info');
    const res = await store.loadDrivePhoto(photo.id);
    if (res?.ok && res.photo?.dataUrl) {
      dataUrl = res.photo.dataUrl;
    } else if (res?.error) {
      store?.showToast(res.error, 'info');
    }
  }
  if (!dataUrl && photo.cloudUrl) {
    openAllowlistedExternalUrl(photo.cloudUrl, store);
    return;
  }
  if (!dataUrl || !dataUrl.includes('base64,')) {
    store?.showToast('PDF data not cached locally on this PC.', 'error');
    return;
  }
  const b64Part = dataUrl.split('base64,')[1] || '';
  if (!b64Part.startsWith('JVBER')) {
    store?.showToast('Invalid PDF attachment.', 'error');
    return;
  }
  const safePdfName = sanitizeFilename(photo.filename || `${photo.id}.pdf`, 'document.pdf');
  if (window.electronAPI?.openPdfBase64) {
    const res = await window.electronAPI.openPdfBase64(dataUrl, safePdfName);
    if (!res?.ok) store?.showToast(res?.error || 'Could not open PDF viewer', 'error');
    return;
  }
  store?.showToast('PDF preview is only supported inside the GoldDesk desktop app.', 'info');
}
