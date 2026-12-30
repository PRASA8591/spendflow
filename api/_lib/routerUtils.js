/**
 * Shared safe sub-route extraction & allowlist dispatcher for consolidated Vercel routers.
 * Keeps Vercel Serverless Function count within Hobby plan limit (<= 12) while preserving
 * every public API URL, HTTP method, header, body, CORS rule, and security check verbatim.
 */

const { sendJson, applyCorsHeaders } = require('./httpUtils');

function normalizeRouteKey(raw) {
  if (typeof raw !== 'string') return '';
  let decoded = raw;
  try {
    decoded = decodeURIComponent(raw);
  } catch {
    return '';
  }
  const trimmed = decoded.replace(/^\/+|\/+$/g, '').trim();
  if (!trimmed || trimmed.includes('..') || trimmed.includes('\\') || trimmed.includes('\0')) {
    return '';
  }
  // Allow only simple lowercase path segments (e.g. "users", "register/request-otp", "promote-super-admin")
  if (!/^[a-z0-9-]+(?:\/[a-z0-9-]+)*$/i.test(trimmed)) {
    return '';
  }
  return trimmed.toLowerCase();
}

function resolveRouteKey(req, basePrefix) {
  // 1. Prefer rewrite query parameter __route (set by vercel.json)
  const qRoute = req?.query?.__route;
  if (Array.isArray(qRoute) && qRoute.length > 0) {
    const joined = normalizeRouteKey(qRoute.join('/'));
    if (joined) return joined;
  } else if (typeof qRoute === 'string' && qRoute.trim()) {
    const normalized = normalizeRouteKey(qRoute);
    if (normalized) return normalized;
  }

  // 2. Fallback to URL pathname (covers direct /api/<group>/<route> invocations & local tests)
  const rawUrl = String(req?.url || '');
  if (rawUrl) {
    try {
      const parsed = new URL(rawUrl, 'http://localhost');
      const queryParam = parsed.searchParams.get('__route');
      if (queryParam) {
        const fromQuery = normalizeRouteKey(queryParam);
        if (fromQuery) return fromQuery;
      }
      const pathname = parsed.pathname.replace(/\/+$/g, '');
      const prefix = String(basePrefix || '').replace(/\/+$/g, '');
      if (prefix && pathname.toLowerCase().startsWith(`${prefix.toLowerCase()}/`)) {
        const rest = pathname.slice(prefix.length + 1);
        return normalizeRouteKey(rest);
      }
    } catch {
      return '';
    }
  }
  return '';
}

function createAllowlistRouter(basePrefix, routeEntries, { env = process.env } = {}) {
  const routes = Object.create(null);
  for (const [key, handler] of Object.entries(routeEntries)) {
    if (typeof handler === 'function') {
      routes[normalizeRouteKey(key)] = handler;
    }
  }

  return async function routedHandler(req, res) {
    const key = resolveRouteKey(req, basePrefix);
    const targetHandler = key ? routes[key] : null;
    if (!targetHandler) {
      applyCorsHeaders(req, res, env);
      if (req.method === 'OPTIONS') {
        res.statusCode = 204;
        res.end();
        return;
      }
      sendJson(res, 404, {
        ok: false,
        error: 'not_found',
        message: 'API endpoint not found.'
      });
      return;
    }
    return targetHandler(req, res);
  };
}

module.exports = {
  normalizeRouteKey,
  resolveRouteKey,
  createAllowlistRouter
};
