/**
 * Shared HTTP utilities for Vercel CommonJS API handlers.
 * Enforces strict origin allowlisting (never wildcard '*' on authenticated endpoints),
 * safe JSON body parsing, email validation, and client IP extraction.
 */

const EMAIL_REGEX = /^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}$/;

function getAllowedOrigins(env = process.env) {
  const configured = String(env.ALLOWED_ORIGINS || '')
    .split(',')
    .map((s) => s.trim())
    .filter(Boolean);
  return new Set(configured);
}

function applyCorsHeaders(req, res, env = process.env) {
  const origin = req.headers?.origin;
  if (origin && typeof origin === 'string') {
    const allowed = getAllowedOrigins(env);
    const host = String(req.headers?.['x-forwarded-host'] || req.headers?.host || '').trim();
    let sameHost = false;
    try {
      sameHost = Boolean(host && new URL(origin).host === host);
    } catch {
      sameHost = false;
    }
    if (sameHost || allowed.has(origin)) {
      res.setHeader('Access-Control-Allow-Origin', origin);
      res.setHeader('Vary', 'Origin');
    }
  }
  res.setHeader('Access-Control-Allow-Methods', 'POST, OPTIONS');
  res.setHeader('Access-Control-Allow-Headers', 'Content-Type, Authorization, X-Client-Platform');
  res.setHeader('X-Content-Type-Options', 'nosniff');
}

function sendJson(res, statusCode, payload) {
  res.statusCode = statusCode;
  res.setHeader('Content-Type', 'application/json; charset=utf-8');
  res.setHeader('Cache-Control', 'no-store');
  res.end(JSON.stringify(payload));
}

function handlePreflightAndMethod(req, res, expectedMethod = 'POST', env = process.env) {
  applyCorsHeaders(req, res, env);
  if (req.method === 'OPTIONS') {
    res.statusCode = 204;
    res.end();
    return false;
  }
  if (req.method !== expectedMethod) {
    res.setHeader('Allow', `${expectedMethod}, OPTIONS`);
    sendJson(res, 405, { ok: false, error: 'method_not_allowed', message: `Use ${expectedMethod}.` });
    return false;
  }
  return true;
}

async function readJsonBody(req, maxBytes = 16_384) {
  if (req.body && typeof req.body === 'object' && !Buffer.isBuffer(req.body)) {
    return req.body;
  }
  if (typeof req.body === 'string') {
    if (!req.body.trim()) return {};
    return JSON.parse(req.body);
  }
  if (Buffer.isBuffer(req.body)) {
    const str = req.body.toString('utf8');
    return str.trim() ? JSON.parse(str) : {};
  }
  return new Promise((resolve, reject) => {
    let total = 0;
    const chunks = [];
    req.on('data', (chunk) => {
      total += chunk.length;
      if (total > maxBytes) {
        reject(Object.assign(new Error('Request body too large.'), { statusCode: 413 }));
        req.destroy();
        return;
      }
      chunks.push(chunk);
    });
    req.on('end', () => {
      try {
        const raw = Buffer.concat(chunks).toString('utf8').trim();
        resolve(raw ? JSON.parse(raw) : {});
      } catch {
        reject(Object.assign(new Error('Invalid JSON payload.'), { statusCode: 400 }));
      }
    });
    req.on('error', () => reject(Object.assign(new Error('Unable to read request body.'), { statusCode: 400 })));
  });
}

function normalizeEmail(raw) {
  return String(raw ?? '').trim().toLowerCase();
}

function isValidEmail(email) {
  return typeof email === 'string' && email.length >= 5 && email.length <= 160 && EMAIL_REGEX.test(email);
}

function maskEmail(email) {
  const clean = normalizeEmail(email);
  const at = clean.indexOf('@');
  if (at <= 0) return 'unknown';
  const local = clean.slice(0, at);
  const domain = clean.slice(at + 1);
  return `${local.slice(0, Math.min(2, local.length))}***@${domain}`;
}

function getClientIp(req) {
  const fwd = String(req.headers?.['x-forwarded-for'] || '').trim();
  if (fwd) {
    return fwd.split(',')[0].trim().slice(0, 64);
  }
  const realIp = String(req.headers?.['x-real-ip'] || '').trim();
  if (realIp) return realIp.slice(0, 64);
  return String(req.socket?.remoteAddress || 'unknown').slice(0, 64);
}

module.exports = {
  applyCorsHeaders,
  sendJson,
  handlePreflightAndMethod,
  readJsonBody,
  normalizeEmail,
  isValidEmail,
  maskEmail,
  getClientIp
};
