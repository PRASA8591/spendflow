/**
 * POST /api/auth/password-reset
 *
 * Generates a Firebase Auth password reset link on the server and delivers it via
 * Google Apps Script. Uses a generic non-enumerating success response when an account
 * is not found so attackers cannot probe registered email addresses.
 * Never logs the reset link.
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
const { buildBrandedEmail, sendViaAppsScript } = require('../_lib/appsScriptMailer');
const { enforceRequestRateLimits } = require('../_lib/otpService');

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

    // Optional Bearer token (for signed-in user or admin-initiated resets)
    let authUser = null;
    if (req.headers?.authorization || req.headers?.Authorization) {
      try {
        authUser = await verifyFirebaseRequest(req, { authOverride: deps.auth || null, checkRevoked: true, env });
      } catch (err) {
        sendJson(res, err.statusCode || 401, { ok: false, error: err.code || 'unauthorized', message: err.message });
        return;
      }
    }

    const email = normalizeEmail(body.email || authUser?.email || '');
    if (!isValidEmail(email)) {
      sendJson(res, 400, { ok: false, error: 'invalid_recipient', message: 'A valid email address is required.' });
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
        message: 'Email verification service is temporarily unavailable. Please try again later.'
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
      const actionSettings = appBaseUrl && /^https:\/\//i.test(appBaseUrl) ? { url: appBaseUrl } : undefined;

      let resetLink;
      try {
        resetLink = await admin.auth.generatePasswordResetLink(email, actionSettings);
      } catch (genErr) {
        const code = String(genErr?.code || '').toLowerCase();
        if (code.includes('user-not-found')) {
          sendJson(res, 200, {
            ok: true,
            emailAccepted: false,
            message: 'If an account matches that email, a password reset link will be sent.'
          });
          return;
        }
        throw genErr;
      }

      const { htmlBody, textBody } = buildBrandedEmail({
        heading: 'Reset Your Password',
        bodyText:
          'We received a request to reset your PrasaTek SpendFlow password.\nClick the button below to choose a new password. This link expires automatically.',
        actionLabel: 'Reset Password',
        actionUrl: resetLink,
        footerNote:
          'If you did not request a password reset, you can safely ignore this email.'
      });

      const delivery = await sendViaAppsScript(
        {
          to: email,
          subject: 'Reset your PrasaTek SpendFlow password',
          htmlBody,
          textBody,
          type: 'password_reset',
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

      sendJson(res, 200, {
        ok: true,
        emailAccepted: true,
        provider: 'google_apps_script',
        message: 'Password reset link sent. Please check your inbox and spam folder.'
      });
    } catch (err) {
      const status = err?.statusCode || 500;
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
