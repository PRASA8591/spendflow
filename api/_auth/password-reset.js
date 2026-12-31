/**
 * POST /api/auth/password-reset
 *
 * Generates a legitimate Firebase Auth password reset link using the Firebase Admin SDK
 * and delivers it exclusively via the centralized Google Apps Script email service.
 *
 * Security guarantees:
 *  - Never uses Firebase client-side sendPasswordResetEmail().
 *  - Applies multi-key rate limiting (by UID/IP, hashed email, and hashed IP).
 *  - Returns a generic non-enumerating success response for public/self-service requests
 *    so callers cannot probe whether an account exists.
 *  - Supports admin-initiated resets (verified Bearer token with admin/superAdmin claim + source: 'admin'),
 *    using the admin password reset template and writing a server-side audit log.
 *  - Never logs or returns the generated password reset link or Apps Script secrets.
 */

const { getFirebaseAdmin } = require('../_lib/firebaseAdmin');
const {
  handlePreflightAndMethod,
  sendJson,
  readJsonBody,
  normalizeEmail,
  isValidEmail,
  getClientIp
} = require('../_lib/httpUtils');
const { verifyFirebaseRequest } = require('../_lib/verifyFirebaseToken');
const { sendTemplatedEmail } = require('../_lib/appsScriptMailer');
const { enforceRequestRateLimits } = require('../_lib/otpService');
const { writeServerAuditLog } = require('../_lib/rbacService');

const GENERIC_RESET_MESSAGE =
  'If an account matches that email address, a password reset link will be sent shortly. Please check your inbox and spam folder.';

const CONTINUE_URI_ERROR_CODES = new Set([
  'auth/unauthorized-continue-uri',
  'auth/invalid-continue-uri',
  'auth/missing-continue-uri'
]);

function isAdminUser(authUser) {
  if (!authUser) return false;
  const claims = authUser.claims || {};
  const role = String(claims.role || '').toLowerCase();
  return (
    claims.admin === true ||
    claims.superAdmin === true ||
    role === 'superadmin' ||
    role === 'super_admin' ||
    role === 'admin'
  );
}

async function generateResetLinkSafe(auth, email, actionSettings) {
  if (!actionSettings) {
    return auth.generatePasswordResetLink(email);
  }
  try {
    return await auth.generatePasswordResetLink(email, actionSettings);
  } catch (err) {
    const code = String(err?.code || '').toLowerCase();
    if (CONTINUE_URI_ERROR_CODES.has(code)) {
      return auth.generatePasswordResetLink(email);
    }
    throw err;
  }
}

function createPasswordResetHandler(deps = {}) {
  return async function handler(req, res) {
    if (!handlePreflightAndMethod(req, res, 'POST', deps.env || process.env)) return;

    let body = {};
    try {
      body = await readJsonBody(req);
    } catch (err) {
      sendJson(res, err.statusCode || 400, { ok: false, error: 'invalid_json', message: err.message });
      return;
    }

    const env = deps.env || process.env;

    // Optional Bearer token (for signed-in user or verified admin-initiated resets)
    let authUser = null;
    if (req.headers?.authorization || req.headers?.Authorization) {
      try {
        authUser = await verifyFirebaseRequest(req, { authOverride: deps.auth || null, checkRevoked: true, env });
      } catch (err) {
        sendJson(res, err.statusCode || 401, { ok: false, error: err.code || 'unauthorized', message: err.message });
        return;
      }
    }

    const isAdminInitiated = Boolean(body.source === 'admin' && isAdminUser(authUser));
    if (body.source === 'admin' && !isAdminInitiated) {
      sendJson(res, 403, { ok: false, error: 'forbidden', message: 'Administrator authorization is required for admin-initiated resets.' });
      return;
    }

    const email = normalizeEmail(body.email || authUser?.email || '');
    if (!isValidEmail(email)) {
      sendJson(res, 400, {
        ok: false,
        error: 'invalid_recipient',
        message: 'Please enter a valid email address.'
      });
      return;
    }

    let admin;
    try {
      admin = deps.auth && deps.db
        ? { auth: deps.auth, db: deps.db, FieldValue: deps.FieldValue || null }
        : getFirebaseAdmin({ env });
    } catch (initErr) {
      console.error(`[API:password-reset] Firebase Admin SDK unavailable (code=${initErr?.code || initErr?.name || 'unknown'})`);
      sendJson(res, 503, {
        ok: false,
        emailAccepted: false,
        error: 'server_auth_unconfigured',
        message: 'Password reset email service is temporarily unavailable. Please try again later.'
      });
      return;
    }

    const nowMs = typeof deps.now === 'function' ? deps.now() : Date.now();
    const ip = getClientIp(req);

    try {
      const limit = await enforceRequestRateLimits(admin.db, {
        uid: authUser?.uid || `anon_${ip}`,
        email,
        ip,
        env,
        nowMs,
        purpose: 'pwd_reset'
      });
      if (!limit.allowed) {
        res.setHeader('Retry-After', String(limit.retryAfterSeconds));
        sendJson(res, 429, {
          ok: false,
          error: 'rate_limited',
          retryAfterSeconds: limit.retryAfterSeconds,
          message: `Please wait ${limit.retryAfterSeconds} seconds before requesting another password reset email.`
        });
        return;
      }

      const appBaseUrl = String(env.APP_BASE_URL || '').trim();
      const actionSettings = appBaseUrl && /^https:\/\//i.test(appBaseUrl)
        ? { url: appBaseUrl, handleCodeInApp: false }
        : undefined;

      let resetLink;
      try {
        resetLink = await generateResetLinkSafe(admin.auth, email, actionSettings);
      } catch (genErr) {
        const code = String(genErr?.code || '').toLowerCase();
        if (code.includes('user-not-found')) {
          if (isAdminInitiated) {
            sendJson(res, 404, {
              ok: false,
              emailAccepted: false,
              error: 'user_not_found',
              message: 'No account was found for that email address.'
            });
            return;
          }
          // Public/self-service: identical non-enumerating success response
          sendJson(res, 200, {
            ok: true,
            provider: 'google_apps_script',
            message: GENERIC_RESET_MESSAGE
          });
          return;
        }
        throw genErr;
      }

      const templateKey = isAdminInitiated ? 'admin_password_reset' : 'password_reset';
      const delivery = await sendTemplatedEmail(
        templateKey,
        {
          to: email,
          resetLink,
          actorUid: authUser?.uid || null
        },
        {
          fetchImpl: deps.fetchImpl || globalThis.fetch,
          env,
          timeoutMs: deps.timeoutMs,
          db: admin.db,
          FieldValue: admin.FieldValue
        }
      );

      if (!delivery.accepted) {
        sendJson(res, delivery.statusCode || 502, {
          ok: false,
          emailAccepted: false,
          error: delivery.errorCode || 'delivery_failed',
          message: delivery.reason || 'Unable to deliver password reset email.'
        });
        return;
      }

      if (isAdminInitiated) {
        await writeServerAuditLog(admin.db, admin.FieldValue, {
          actorUid: authUser.uid,
          actorEmail: authUser.email,
          action: 'PASSWORD_RESET_EMAIL',
          target: email,
          summary: `Sent password reset email via Google Apps Script to ${email}`
        });
        sendJson(res, 200, {
          ok: true,
          emailAccepted: true,
          provider: 'google_apps_script',
          message: 'Password reset link sent via PrasaTek SpendFlow email service.'
        });
        return;
      }

      // Public/self-service: identical generic response to prevent account enumeration
      sendJson(res, 200, {
        ok: true,
        provider: 'google_apps_script',
        message: GENERIC_RESET_MESSAGE
      });
    } catch (err) {
      const status = err?.statusCode || 500;
      console.warn(`[API:password-reset] Error (code=${err?.code || 'internal'})`);
      sendJson(res, status, {
        ok: false,
        emailAccepted: false,
        error: err?.code || 'internal_error',
        message: status === 503 ? err.message : 'Unable to process password reset request right now.'
      });
    }
  };
}

module.exports = createPasswordResetHandler();
module.exports.createPasswordResetHandler = createPasswordResetHandler;
module.exports.GENERIC_RESET_MESSAGE = GENERIC_RESET_MESSAGE;
