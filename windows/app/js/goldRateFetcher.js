import {
  isAllowedGoldRateUrl,
  isRateDeviationAboveThreshold,
  sanitizeText,
  validateGoldRate
} from './inputValidator.js';

export const OFFICIAL_PNB_RATE_SOURCES = [
  'https://digigoldloan.pnb.bank.in/',
  'https://digigoldloan.pnb.bank.in/GoldLoan/Processor/CustomerLogin'
];

export function parseHtmlGoldRate(html, sourceUrl) {
  if (!html || !String(html).trim()) return null;

  let rate22 = 0;
  let rate24 = 0;

  const r22_1 = /22\s*K\s*:\s*(?:&#8377;|&#x20B9;|&rupee;|₹|Rs\.?)?\s*([\d,]+(?:\.\d+)?)\s*\/\s*(?:gm|g|gram)/i;
  const r24_1 = /24\s*K\s*:\s*(?:&#8377;|&#x20B9;|&rupee;|₹|Rs\.?)?\s*([\d,]+(?:\.\d+)?)\s*\/\s*(?:gm|g|gram)/i;
  const r22_2 = /22\s*(?:carat|karat|ct|k)\s*[=:\-–]?\s*(?:&#8377;|&#x20B9;|&rupee;|₹|Rs\.?|INR)?\s*([\d,]+(?:\.\d{1,2})?)/i;
  const r916 = /Gold\s*916[^>]*>[\s\r\n]*([\d,]+)/i;
  const r916Tbl = /Gold\s*916[\s\S]{0,60}?<t[dh][^>]*>[\s\r\n]*(?:&#8377;|₹|Rs\.?)?\s*([\d,]+)/i;
  const r999 = /Gold\s*999[^>]*>[\s\r\n]*([\d,]+)/i;
  const r999Tbl = /Gold\s*999[\s\S]{0,60}?<t[dh][^>]*>[\s\r\n]*(?:&#8377;|₹|Rs\.?)?\s*([\d,]+)/i;

  const m22_1 = html.match(r22_1);
  if (m22_1) {
    rate22 = parseFloat(m22_1[1].replace(/,/g, '')) || 0;
  } else {
    const m22_2 = html.match(r22_2);
    if (m22_2) {
      rate22 = parseFloat(m22_2[1].replace(/,/g, '')) || 0;
    } else {
      const m916 = html.match(r916) || html.match(r916Tbl);
      if (m916) {
        let parsed = parseFloat(m916[1].replace(/,/g, '')) || 0;
        if (parsed > 20000) parsed /= 10;
        rate22 = parsed;
      }
    }
  }

  const m24_1 = html.match(r24_1);
  if (m24_1) {
    rate24 = parseFloat(m24_1[1].replace(/,/g, '')) || 0;
  } else {
    const m999 = html.match(r999) || html.match(r999Tbl);
    if (m999) {
      let parsed = parseFloat(m999[1].replace(/,/g, '')) || 0;
      if (parsed > 20000) parsed /= 10;
      rate24 = parsed;
    }
  }

  if (validateGoldRate(rate22)) {
    const final22 = Math.round(rate22);
    const final24 = validateGoldRate(rate24)
      ? Math.round(rate24)
      : Math.round((final22 * 24) / 22);
    return {
      ok: true,
      rate: final22,
      rate24: final24,
      agriPercent: 85,
      nonAgriPercent: 68,
      nonAgriAbove5lPercent: 65,
      sourceUrl: sanitizeText(sourceUrl, 256) || OFFICIAL_PNB_RATE_SOURCES[0],
      fetchedAt: new Date().toISOString()
    };
  }
  return null;
}

export function parseJsonGoldRate(jsonBody, defaultSource) {
  if (!jsonBody || !String(jsonBody).trimStart().startsWith('{')) return null;
  try {
    const obj = JSON.parse(jsonBody);
    const ok = obj.ok !== undefined ? Boolean(obj.ok) : true;
    const rate = Number(obj.rate || 0);
    if (ok && validateGoldRate(rate)) {
      const r24 = Number(obj.rate24 || Math.round((rate * 24) / 22));
      return {
        ok: true,
        rate: Math.round(rate),
        rate24: validateGoldRate(r24) ? Math.round(r24) : Math.round((rate * 24) / 22),
        agriPercent: Number.isFinite(Number(obj.agriPercent)) ? Number(obj.agriPercent) : 85,
        nonAgriPercent: Number.isFinite(Number(obj.nonAgriPercent)) ? Number(obj.nonAgriPercent) : 68,
        nonAgriAbove5lPercent: Number.isFinite(Number(obj.nonAgriAbove5lPercent)) ? Number(obj.nonAgriAbove5lPercent) : 65,
        sourceUrl: (typeof obj.sourceUrl === 'string' && obj.sourceUrl.trim())
          ? sanitizeText(obj.sourceUrl.trim(), 256)
          : defaultSource,
        fetchedAt: (typeof obj.fetchedAt === 'string' && obj.fetchedAt.trim())
          ? sanitizeText(obj.fetchedAt.trim(), 64)
          : new Date().toISOString()
      };
    }
  } catch (_) {
    // Ignore parse failure
  }
  return null;
}

async function fetchTextDirectWithRetry(url, timeoutMs = 9000, maxAttempts = 2) {
  if (!isAllowedGoldRateUrl(url)) return null;
  for (let attempt = 1; attempt <= maxAttempts; attempt++) {
    const ctrl = typeof AbortController !== 'undefined' ? new AbortController() : null;
    const timer = ctrl ? setTimeout(() => ctrl.abort(), timeoutMs) : null;
    try {
      const res = await fetch(url, {
        method: 'GET',
        redirect: 'error',
        ...(ctrl ? { signal: ctrl.signal } : {})
      });
      if (res.ok) {
        return await res.text();
      }
    } catch (_) {
      // retry once after short backoff
    } finally {
      if (timer) clearTimeout(timer);
    }
    if (attempt < maxAttempts) {
      await new Promise((r) => setTimeout(r, 350));
    }
  }
  return null;
}

export async function fetchLiveGoldRate(customRateUrl = '') {
  const customTrimmed = String(customRateUrl || '').trim();
  if (customTrimmed && !isAllowedGoldRateUrl(customTrimmed)) {
    return {
      ok: false,
      rate: 0,
      rate24: 0,
      agriPercent: 85,
      nonAgriPercent: 68,
      nonAgriAbove5lPercent: 65,
      sourceUrl: '',
      fetchedAt: '',
      error: 'Custom gold rate URL must use HTTPS on digigoldloan.pnb.bank.in.'
    };
  }

  if (typeof window !== 'undefined' && window.electronAPI?.fetchGoldRate) {
    const result = await window.electronAPI.fetchGoldRate(customTrimmed);
    if (result?.ok && validateGoldRate(result.rate)) {
      return result;
    }
    return {
      ok: false,
      rate: 0,
      rate24: 0,
      agriPercent: 85,
      nonAgriPercent: 68,
      nonAgriAbove5lPercent: 65,
      sourceUrl: '',
      fetchedAt: '',
      error: result?.error || 'Could not reach the official PNB gold rate service. Keeping your last saved rate if available.'
    };
  }

  const candidates = customTrimmed
    ? [customTrimmed, ...OFFICIAL_PNB_RATE_SOURCES.filter((u) => u !== customTrimmed)]
    : OFFICIAL_PNB_RATE_SOURCES;

  for (const sourceUrl of candidates) {
    const body = await fetchTextDirectWithRetry(sourceUrl);
    if (body) {
      const parsedJson = parseJsonGoldRate(body, sourceUrl);
      if (parsedJson) return parsedJson;
      const parsedHtml = parseHtmlGoldRate(body, sourceUrl);
      if (parsedHtml) return parsedHtml;
    }
  }

  return {
    ok: false,
    rate: 0,
    rate24: 0,
    agriPercent: 85,
    nonAgriPercent: 68,
    nonAgriAbove5lPercent: 65,
    sourceUrl: '',
    fetchedAt: '',
    error: 'Official PNB gold rate servers could not be reached. Please try again or enter today’s 22K rate manually.'
  };
}

/**
 * Resolves a live rate fetch against the last saved settings rate:
 * - Validates numeric range (1,000 - 200,000)
 * - Detects >10% deviation vs savedSettings.rate (requires explicit user confirmation)
 * - Falls back cleanly to last known saved rate when offline/unreachable
 */
export function resolveWithLastKnownFallback(liveResult, savedSettings = {}) {
  const savedRate = Number(savedSettings?.rate || 0);
  const hasSaved = validateGoldRate(savedRate);

  if (liveResult?.ok && validateGoldRate(liveResult.rate)) {
    const deviationPct = hasSaved
      ? Math.round(((Number(liveResult.rate) - savedRate) / savedRate) * 1000) / 10
      : 0;
    const requiresConfirmation = hasSaved && isRateDeviationAboveThreshold(liveResult.rate, savedRate);
    return {
      ok: true,
      isFallback: false,
      requiresConfirmation,
      deviationPct,
      previousRate: hasSaved ? Math.round(savedRate) : 0,
      rate: Math.round(Number(liveResult.rate)),
      rate24: validateGoldRate(liveResult.rate24)
        ? Math.round(Number(liveResult.rate24))
        : Math.round((Number(liveResult.rate) * 24) / 22),
      agriPercent: Number(liveResult.agriPercent || savedSettings?.agriPercent || 85),
      nonAgriPercent: Number(liveResult.nonAgriPercent || savedSettings?.nonAgriPercent || 68),
      nonAgriAbove5lPercent: Number(liveResult.nonAgriAbove5lPercent || savedSettings?.nonAgriAbove5lPercent || 65),
      sourceUrl: liveResult.sourceUrl || OFFICIAL_PNB_RATE_SOURCES[0],
      fetchedAt: liveResult.fetchedAt || new Date().toISOString(),
      error: ''
    };
  }

  if (hasSaved) {
    return {
      ok: true,
      isFallback: true,
      requiresConfirmation: false,
      deviationPct: 0,
      previousRate: Math.round(savedRate),
      rate: Math.round(savedRate),
      rate24: Math.round((savedRate * 24) / 22),
      agriPercent: Number(savedSettings?.agriPercent || 85),
      nonAgriPercent: Number(savedSettings?.nonAgriPercent || 68),
      nonAgriAbove5lPercent: Number(savedSettings?.nonAgriAbove5lPercent || 65),
      sourceUrl: savedSettings?.rateVia || 'Last known saved rate',
      fetchedAt: savedSettings?.rateFetchedAt || '',
      error: liveResult?.error || 'Live PNB rate unavailable — using last known saved rate.'
    };
  }

  return {
    ok: false,
    isFallback: false,
    requiresConfirmation: false,
    deviationPct: 0,
    previousRate: 0,
    rate: 0,
    rate24: 0,
    agriPercent: 85,
    nonAgriPercent: 68,
    nonAgriAbove5lPercent: 65,
    sourceUrl: '',
    fetchedAt: '',
    error: liveResult?.error || 'Official PNB gold rate could not be reached. Please enter today’s 22K rate manually.'
  };
}
