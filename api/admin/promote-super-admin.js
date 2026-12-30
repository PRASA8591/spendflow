/**
 * POST /api/admin/promote-super-admin
 *
 * One-time, server-side promotion endpoint strictly for the existing account admin@prasatek.lk.
 *
 * Security:
 * - Disabled (503) unless ADMIN_BOOTSTRAP_SECRET (24+ chars) is configured in Vercel env vars.
 * - Requires header: X-Admin-Bootstrap-Secret matching ADMIN_BOOTSTRAP_SECRET (timing-safe).
 * - Never callable by normal users via Firebase Auth ID token alone.
 * - Never accepts arbitrary target emails, UIDs, or role overrides from the request body.
 * - After confirming promotion, REMOVE ADMIN_BOOTSTRAP_SECRET from Vercel to disable this route.
 */

const { getFirebaseAdmin } = require('../_lib/firebaseAdmin');
const { handlePreflightAndMethod, sendJson, readJsonBody, normalizeEmail } = require('../_lib/httpUtils');
const {
  ALLOWED_BOOTSTRAP_ADMIN_EMAIL,
  verifyBootstrapSecret,
  promoteExistingSuperAdmin
} = require('../_lib/adminPromotionService');

function readSingleHeader(req, headerName) {
  const target = headerName.toLowerCase();
  const headers = req?.headers;
  if (!headers) return { value: '', duplicate: false };

  if (typeof headers.get === 'function') {
    const val = headers.get(target);
    return { value: typeof val === 'string' ? val : '', duplicate: false };
  }

  const values = [];
  for (const [key, rawVal] of Object.entries(headers)) {
    if (String(key).toLowerCase() !== target) continue;
    if (Array.isArray(rawVal)) {
      for (const item of rawVal) {
        if (typeof item === 'string' && item.trim() !== '') values.push(item);
      }
    } else if (typeof rawVal === 'string' && rawVal.trim() !== '') {
      values.push(rawVal);
    }
  }

  if (values.length > 1) return { value: '', duplicate: true };
  return { value: values[0] || '', duplicate: false };
}

function createPromoteSuperAdminHandler(deps = {}) {
  return async function handler(req, res) {
    if (typeof res?.setHeader === 'function') {
      res.setHeader('X-SpendFlow-Handler-Version', 'admin-promote-v2');
    }
    const env = deps.env || process.env;
    if (!handlePreflightAndMethod(req, res, 'POST', env)) return;

    const headerLookup = readSingleHeader(req, 'x-admin-bootstrap-secret');
    if (headerLookup.duplicate) {
      console.warn('[API:promote-super-admin] Rejected request (reason=duplicate_bootstrap_secret_header)');
      sendJson(res, 400, {
        ok: false,
        error: 'duplicate_bootstrap_secret_header',
        message: 'Provide exactly one X-Admin-Bootstrap-Secret header.'
      });
      return;
    }

    const secretCheck = verifyBootstrapSecret(headerLookup.value, env);
    if (!secretCheck.ok) {
      const diag = secretCheck.diagnostic || {};
      console.warn(
        `[API:promote-super-admin] Authorization rejected (error=${secretCheck.error}, status=${secretCheck.statusCode}, headerPresent=${Boolean(diag.headerPresent)}, lengthMatches=${diag.lengthMatches ?? 'n/a'}, configuredWrappedInQuotes=${diag.configuredWrappedInQuotes ?? 'n/a'}, providedWrappedInQuotes=${diag.providedWrappedInQuotes ?? 'n/a'})`
      );
      sendJson(res, secretCheck.statusCode, {
        ok: false,
        error: secretCheck.error,
        message: secretCheck.message
      });
      return;
    }

    let body = {};
    try {
      body = await readJsonBody(req);
    } catch (err) {
      sendJson(res, err.statusCode || 400, { ok: false, error: 'invalid_json', message: err.message });
      return;
    }

    const requestedEmail = body.email !== undefined && body.email !== null && String(body.email).trim() !== ''
      ? normalizeEmail(body.email)
      : ALLOWED_BOOTSTRAP_ADMIN_EMAIL;
    if (requestedEmail !== ALLOWED_BOOTSTRAP_ADMIN_EMAIL) {
      sendJson(res, 403, {
        ok: false,
        error: 'forbidden_target_email',
        message: 'Only the designated administrator account can be promoted through this endpoint.'
      });
      return;
    }

    let admin;
    try {
      admin = deps.auth && deps.db
        ? { auth: deps.auth, db: deps.db, FieldValue: deps.FieldValue || null }
        : getFirebaseAdmin({ env });
    } catch (initErr) {
      console.error(`[API:promote-super-admin] Firebase Admin SDK unavailable (code=${initErr?.code || initErr?.name || 'unknown'})`);
      sendJson(res, 503, {
        ok: false,
        error: 'server_auth_unconfigured',
        message: 'Server authentication service is temporarily unavailable.'
      });
      return;
    }

    try {
      const result = await promoteExistingSuperAdmin({
        auth: admin.auth,
        db: admin.db,
        FieldValue: admin.FieldValue,
        email: ALLOWED_BOOTSTRAP_ADMIN_EMAIL,
        actorUid: 'vercel_one_time_bootstrap',
        actorEmail: 'server-bootstrap',
        forcePasswordChange: false,
        nowMs: typeof deps.now === 'function' ? deps.now() : Date.now()
      });
      sendJson(res, 200, result);
    } catch (err) {
      const status = err?.statusCode || 500;
      console.error(`[API:promote-super-admin] Promotion failed (code=${err?.code || 'internal_error'})`);
      sendJson(res, status, {
        ok: false,
        error: err?.code || 'internal_error',
        message: status < 500 ? err.message : 'Unable to promote administrator account right now.'
      });
    }
  };
}

module.exports = createPromoteSuperAdminHandler();
module.exports.createPromoteSuperAdminHandler = createPromoteSuperAdminHandler;
