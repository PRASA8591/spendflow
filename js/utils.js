/**
 * PrasaTek SpendFlow — Safe DOM Utilities, Currency Formatter & FX Engine
 * Mirrors Android CurrencyFormatter & CurrencyConversionService to prevent drift or inconsistency.
 */

import { CURRENCY_MAP, DEFAULT_BASE_CURRENCY, SUPPORTED_CURRENCIES } from './config.js';

// ---------- Safe DOM Builder (XSS-safe by default: uses textContent, never raw HTML for untrusted values) ----------

export function safeUrl(raw) {
  if (!raw || typeof raw !== 'string') return null;
  try {
    const parsed = new URL(raw, window.location.origin);
    if (parsed.protocol === 'https:' || parsed.protocol === 'http:') return parsed.href;
  } catch {
    return null;
  }
  return null;
}

export function el(tag, attrs = {}, children = []) {
  const lowerTag = String(tag).toLowerCase();
  const node = document.createElement(tag);
  let hasDeferredValue = false;
  let deferredValue = '';
  for (const [k, v] of Object.entries(attrs || {})) {
    if (v === null || v === undefined || v === false) continue;
    if (k === 'className') {
      node.className = v;
    } else if (k === 'text') {
      node.textContent = String(v);
    } else if (k === 'value') {
      deferredValue = String(v);
      hasDeferredValue = true;
    } else if (k === 'checked' && lowerTag === 'input') {
      node.checked = Boolean(v);
    } else if (k === 'selected' && lowerTag === 'option') {
      node.selected = Boolean(v);
    } else if (k === 'dataset' && typeof v === 'object') {
      for (const [dk, dv] of Object.entries(v)) {
        node.dataset[dk] = String(dv);
      }
    } else if (k === 'style' && typeof v === 'object') {
      Object.assign(node.style, v);
    } else if (k.startsWith('on') && typeof v === 'function') {
      node.addEventListener(k.slice(2).toLowerCase(), v);
    } else if (k === 'href' || k === 'src') {
      const checked = safeUrl(String(v));
      if (checked) node.setAttribute(k, checked);
      else if (k === 'src' && String(v).startsWith('assets/')) node.setAttribute(k, String(v));
    } else if (v === true) {
      node.setAttribute(k, '');
    } else {
      node.setAttribute(k, String(v));
    }
  }
  const list = Array.isArray(children) ? children : [children];
  for (const child of list) {
    if (child === null || child === undefined || child === false) continue;
    if (child instanceof Node) {
      node.appendChild(child);
    } else {
      node.appendChild(document.createTextNode(String(child)));
    }
  }
  if (hasDeferredValue) {
    if (lowerTag === 'textarea' || lowerTag === 'select' || lowerTag === 'input' || lowerTag === 'option') {
      node.value = deferredValue;
    } else {
      node.setAttribute('value', deferredValue);
    }
  }
  return node;
}

export function clearAndAppend(container, ...nodes) {
  container.replaceChildren(...nodes.flat().filter((n) => n !== null && n !== undefined && n !== false));
}

// ---------- Currency & FX ----------

export function normalizeCurrency(code) {
  const clean = String(code || '').trim().toUpperCase();
  return CURRENCY_MAP[clean] ? clean : DEFAULT_BASE_CURRENCY;
}

export function getCurrencyMeta(code) {
  return CURRENCY_MAP[normalizeCurrency(code)] || CURRENCY_MAP[DEFAULT_BASE_CURRENCY];
}

export function roundCurrency(value, currencyCode = DEFAULT_BASE_CURRENCY) {
  const num = Number(value);
  if (!Number.isFinite(num)) return 0;
  const decimals = getCurrencyMeta(currencyCode).decimals;
  const factor = 10 ** decimals;
  return Math.round((num + Number.EPSILON) * factor) / factor;
}

export function formatMoney(amount, currencyCode = DEFAULT_BASE_CURRENCY, opts = {}) {
  const meta = getCurrencyMeta(currencyCode);
  const safe = Number.isFinite(Number(amount)) ? Number(amount) : 0;
  const absFormatted = new Intl.NumberFormat('en-US', {
    minimumFractionDigits: meta.decimals,
    maximumFractionDigits: meta.decimals
  }).format(Math.abs(safe));
  const prefix = safe < 0 ? '-' : (opts.signed && safe > 0 ? '+' : '');
  const spacer = meta.symbol.length > 1 || meta.symbol.endsWith('.') ? ' ' : '';
  const body = `${prefix}${meta.symbol}${spacer}${absFormatted}`;
  return opts.showCode ? `${body} ${meta.code}` : body;
}

export function formatCompact(amount, currencyCode = DEFAULT_BASE_CURRENCY) {
  const meta = getCurrencyMeta(currencyCode);
  const safe = Number.isFinite(Number(amount)) ? Number(amount) : 0;
  const abs = Math.abs(safe);
  const sign = safe < 0 ? '-' : '';
  const spacer = meta.symbol.length > 1 || meta.symbol.endsWith('.') ? ' ' : '';
  if (abs >= 1_000_000) return `${sign}${meta.symbol}${spacer}${(abs / 1_000_000).toFixed(1)}M`;
  if (abs >= 1_000) return `${sign}${meta.symbol}${spacer}${(abs / 1_000).toFixed(1)}K`;
  return formatMoney(safe, currencyCode);
}

/**
 * Computes FX quote between two currencies using synced Firestore exchangeRates overrides first,
 * then reference fallback rates matching Android SupportedCurrency.fallbackRatePerUsd.
 */
export function getExchangeQuote(fromCode, toCode, exchangeRates = []) {
  const from = normalizeCurrency(fromCode);
  const to = normalizeCurrency(toCode);
  if (from === to) return { rate: 1.0, isManual: false, isEstimated: false, timestampMillis: Date.now() };

  // Check direct manual/cached pair stored in Firestore users/{uid}/exchangeRates
  const direct = exchangeRates.find(
    (r) => String(r.baseCurrency).toUpperCase() === from && String(r.targetCurrency).toUpperCase() === to && Number(r.rate) > 0
  );
  if (direct) {
    return {
      rate: Number(direct.rate),
      isManual: Boolean(direct.manualOverride),
      isEstimated: !direct.manualOverride,
      timestampMillis: Number(direct.rateTimestampMillis || direct.clientUpdatedAtMillis || 0)
    };
  }
  const inverse = exchangeRates.find(
    (r) => String(r.baseCurrency).toUpperCase() === to && String(r.targetCurrency).toUpperCase() === from && Number(r.rate) > 0
  );
  if (inverse) {
    return {
      rate: 1 / Number(inverse.rate),
      isManual: Boolean(inverse.manualOverride),
      isEstimated: !inverse.manualOverride,
      timestampMillis: Number(inverse.rateTimestampMillis || inverse.clientUpdatedAtMillis || 0)
    };
  }

  // Fallback cross rate via USD matching Android SupportedCurrency
  const usdOverrides = {};
  for (const r of exchangeRates) {
    if (String(r.baseCurrency).toUpperCase() === 'USD' && Number(r.rate) > 0) {
      usdOverrides[String(r.targetCurrency).toUpperCase()] = { rate: Number(r.rate), manual: Boolean(r.manualOverride), ts: Number(r.rateTimestampMillis || 0) };
    }
  }
  const fromRate = usdOverrides[from]?.rate ?? getCurrencyMeta(from).ratePerUsd;
  const toRate = usdOverrides[to]?.rate ?? getCurrencyMeta(to).ratePerUsd;
  const isManual = Boolean(usdOverrides[from]?.manual || usdOverrides[to]?.manual);
  return {
    rate: fromRate > 0 ? toRate / fromRate : 1.0,
    isManual,
    isEstimated: !isManual,
    timestampMillis: Math.max(usdOverrides[from]?.ts || 0, usdOverrides[to]?.ts || 0)
  };
}

export function convertMoney(amount, fromCode, toCode, exchangeRates = []) {
  const safe = Number.isFinite(Number(amount)) ? Number(amount) : 0;
  const from = normalizeCurrency(fromCode);
  const to = normalizeCurrency(toCode);
  if (from === to) return roundCurrency(safe, to);
  const quote = getExchangeQuote(from, to, exchangeRates);
  return roundCurrency(safe * quote.rate, to);
}

export function resolveHistoricalAmount(tx, targetBaseCurrency, exchangeRates = []) {
  const target = normalizeCurrency(targetBaseCurrency);
  const origCur = normalizeCurrency(tx.currency);
  const origAmt = Number(tx.amount) || 0;
  if (origCur === target) return origAmt;
  if (tx.baseCurrency && normalizeCurrency(tx.baseCurrency) === target) {
    if (Number(tx.convertedAmount) > 0) return Number(tx.convertedAmount);
    if (Number(tx.exchangeRate) > 0) return roundCurrency(origAmt * Number(tx.exchangeRate), target);
  }
  return convertMoney(origAmt, origCur, target, exchangeRates);
}

// ---------- Dates & CSV ----------

export function formatDate(millis) {
  if (!millis) return '—';
  return new Intl.DateTimeFormat('en-US', { year: 'numeric', month: 'short', day: 'numeric' }).format(new Date(Number(millis)));
}

export function formatDateInput(millis = Date.now()) {
  const d = new Date(Number(millis));
  const y = d.getFullYear();
  const m = String(d.getMonth() + 1).padStart(2, '0');
  const day = String(d.getDate()).padStart(2, '0');
  return `${y}-${m}-${day}`;
}

export function parseDateInput(value) {
  if (!value) return Date.now();
  const d = new Date(`${value}T12:00:00`);
  return Number.isNaN(d.getTime()) ? Date.now() : d.getTime();
}

export function startOfMonth(millis = Date.now()) {
  const d = new Date(millis);
  return new Date(d.getFullYear(), d.getMonth(), 1, 0, 0, 0, 0).getTime();
}

export function endOfMonth(millis = Date.now()) {
  const d = new Date(millis);
  return new Date(d.getFullYear(), d.getMonth() + 1, 0, 23, 59, 59, 999).getTime();
}

export function escapeCsvCell(value) {
  const str = String(value ?? '').replace(/[\r\n]+/g, ' ');
  // Neutralize formula injection in spreadsheet tools
  const safe = /^[=+\-@\t]/.test(str) ? `'${str}` : str;
  return /[",]/.test(safe) ? `"${safe.replace(/"/g, '""')}"` : safe;
}

export function downloadCsv(filename, headers, rows) {
  const lines = [headers.map(escapeCsvCell).join(',')];
  for (const row of rows) {
    lines.push(row.map(escapeCsvCell).join(','));
  }
  const blob = new Blob([lines.join('\n')], { type: 'text/csv;charset=utf-8;' });
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url;
  a.download = filename;
  document.body.appendChild(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}

export function generateId(prefix) {
  const rand = typeof crypto !== 'undefined' && crypto.randomUUID
    ? crypto.randomUUID().replace(/-/g, '')
    : `${Date.now()}_${Math.random().toString(36).slice(2, 12)}`;
  return `${prefix}_${rand}`.replace(/[^a-zA-Z0-9_-]/g, '_').slice(0, 64);
}

export function getCurrencyOptions() {
  return SUPPORTED_CURRENCIES;
}

export function validatePositiveNumber(raw, max = 1_000_000_000) {
  const n = Number(raw);
  if (!Number.isFinite(n) || n <= 0 || n > max) return null;
  return n;
}

export function validateNonNegativeNumber(raw, max = 1_000_000_000) {
  const n = Number(raw);
  if (!Number.isFinite(n) || n < 0 || n > max) return null;
  return n;
}
