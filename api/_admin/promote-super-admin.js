/**
 * POST /api/admin/promote-super-admin
 *
 * One-time First Super Admin Initialization endpoint strictly for the existing account admin@prasatek.lk.
 *
 * Security:
 * - Permanently disabled (503 bootstrap_disabled) when ADMIN_BOOTSTRAP_DISABLED=true in Vercel env vars.
 * - Disabled (503 bootstrap_secret_missing) unless ADMIN_BOOTSTRAP_SECRET (24+ chars) is configured.
 * - Requires header: X-Admin-Bootstrap-Secret matching ADMIN_BOOTSTRAP_SECRET (timing-safe).
 * - Never callable by normal users via Firebase Auth ID token alone.
 * - Strictly rejects repeated initialization (409 already_initialized) via Firestore lock
 *   adminBootstrapState/first_super_admin AND existing Super Admin claim checks.
 * - Never accepts arbitrary target emails, UIDs, or role overrides from the request body.
 * - Supports { "action": "disable" } (authorized by either a verified Super Admin Firebase ID Token
 *   OR X-Admin-Bootstrap-Secret) to permanently lock the endpoint in Firestore.
 * - After initialization, set ADMIN_BOOTSTRAP_DISABLED=true and remove ADMIN_BOOTSTRAP_SECRET in Vercel.
 */

const { getFirebaseAdmin } = require('../_lib/firebaseAdmin');
const { handlePreflightAndMethod, sendJson, readJsonBody, normalizeEmail } = require('../_lib/httpUtils');
const { verifySuperAdminRequest, AuthTokenError } = require('../_lib/verifyFirebaseToken');
const {
  ALLOWED_BOOTSTRAP_ADMIN_EMAIL,
  isInitializationEnvDisabled,
  verifyBootstrapSecret,
  disableFirstSuperAdminInitialization,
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

function resolveAdminSdk(deps, env) {
  return deps.auth && deps.db
    ? { auth: deps.auth, db: deps.db, FieldValue: deps.FieldValue || null }
    : getFirebaseAdmin({ env });
}

function createPromoteSuperAdminHandler(deps = {}) {
  return async function handler(req, res) {
    if (typeof res?.setHeader === 'function') {
      res.setHeader('X-SpendFlow-Handler-Version', 'admin-promote-v3');
    }
    const env = deps.env || process.env;
    if (!handlePreflightAndMethod(req, res, 'POST', env)) return;

    if (isInitializationEnvDisabled(env)) {
      console.warn('[API:promote-super-admin] Rejected request (reason=bootstrap_disabled)');
      sendJson(res, 503, {
        ok: false,
        error: 'bootstrap_disabled',
        message: 'First Super Admin initialization has been permanently disabled on the server.'
      });
      return;
    }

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

    let body = {};
    try {
      body = await readJsonBody(req);
    } catch (err) {
      sendJson(res, err.statusCode || 400, { ok: false, error: 'invalid_json', message: err.message });
      return;
    }

    const requestedAction = typeof body.action === 'string' ? body.action.trim().toLowerCase() : 'initialize';
    const nowMs = typeof deps.now === 'function' ? deps.now() : Date.now();

    if (requestedAction === 'disable') {
      let actorUid = 'server_bootstrap';
      let actorEmail = 'server-bootstrap';
      const hasSecretHeader = Boolean(headerLookup.value);
      const authHeader = readSingleHeader(req, 'authorization');

      if (hasSecretHeader) {
        const secretCheck = verifyBootstrapSecret(headerLookup.value, env);
        if (!secretCheck.ok) {
          sendJson(res, secretCheck.statusCode, {
            ok: false,
            error: secretCheck.error,
            message: secretCheck.message
          });
          return;
        }
      } else if (authHeader.value) {
        try {
          const adminUser = await verifySuperAdminRequest(req, {
            authOverride: deps.auth || null,
            checkRevoked: true,
            env
          });
          actorUid = adminUser.uid;
          actorEmail = adminUser.email || 'superadmin';
        } catch (err) {
          const status = err instanceof AuthTokenError ? err.statusCode : 401;
          sendJson(res, status, {
            ok: false,
            error: err?.code || 'unauthorized',
            message: err?.message || 'Administrator access is required to disable initialization.'
          });
          return;
        }
      } else {
        sendJson(res, 403, {
          ok: false,
          error: 'unauthorized_disable',
          message: 'Provide a verified Super Admin Bearer token or valid X-Admin-Bootstrap-Secret header.'
        });
        return;
      }

      let admin;
      try {
        admin = resolveAdminSdk(deps, env);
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
        const result = await disableFirstSuperAdminInitialization({
          db: admin.db,
          FieldValue: admin.FieldValue,
          actorUid,
          actorEmail,
          reason: typeof body.reason === 'string' && body.reason.trim() ? body.reason.trim() : 'manually_disabled',
          nowMs
        });
        sendJson(res, 200, result);
      } catch (err) {
        console.error(`[API:promote-super-admin] Disable failed (code=${err?.code || 'internal_error'})`);
        sendJson(res, err?.statusCode || 500, {
          ok: false,
          error: err?.code || 'internal_error',
          message: 'Unable to disable initialization endpoint right now.'
        });
      }
      return;
    }

    if (requestedAction !== 'initialize') {
      sendJson(res, 400, {
        ok: false,
        error: 'invalid_action',
        message: 'Unsupported action. Use "initialize" (default) or "disable".'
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

    const requestedEmail = body.email !== undefined && body.email !== null && String(body.email).trim() !== ''
      ? normalizeEmail(body.email)
      : ALLOWED_BOOTSTRAP_ADMIN_EMAIL;
    if (requestedEmail !== ALLOWED_BOOTSTRAP_ADMIN_EMAIL) {
      sendJson(res, 403, {
        ok: false,
        error: 'forbidden_target_email',
        message: 'Only the designated administrator account can be initialized through this endpoint.'
      });
      return;
    }

    let admin;
    try {
      admin = resolveAdminSdk(deps, env);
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
        oneTimeOnly: true,
        nowMs
      });
      sendJson(res, 200, result);
    } catch (err) {
      const status = err?.statusCode || 500;
      console.error(`[API:promote-super-admin] Initialization failed (code=${err?.code || 'internal_error'})`);
      sendJson(res, status, {
        ok: false,
        error: err?.code || 'internal_error',
        message: status < 500 ? err.message : 'Unable to initialize administrator account right now.'
      });
    }
  };
}

module.exports = createPromoteSuperAdminHandler();
module.exports.createPromoteSuperAdminHandler = createPromoteSuperAdminHandler;
