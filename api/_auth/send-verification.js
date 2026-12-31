/**
 * POST /api/auth/send-verification
 *
 * Generates an official Firebase Auth email verification link on the server
 * and delivers it via Google Apps Script (so Firebase emailVerified updates
 * genuinely when the user clicks the link).
 *
 * Never marks emailVerified as true upon email delivery.
 * Never logs the generated verification action link.
 */

const { getFirebaseAdmin } = require('../_lib/firebaseAdmin');
const {
  handlePreflightAndMethod,
  sendJson,
  readJsonBody,
  normalizeEmail,
  isValidEmail,
  maskEmail,
  getClientIp
} = require('../_lib/httpUtils');
const { verifyFirebaseRequest, AuthTokenError } = require('../_lib/verifyFirebaseToken');
const { sendTemplatedEmail } = require('../_lib/appsScriptMailer');
const { enforceRequestRateLimits } = require('../_lib/otpService');

const CONTINUE_URI_ERROR_CODES = new Set([
  'auth/unauthorized-continue-uri',
  'auth/invalid-continue-uri',
  'auth/missing-continue-uri'
]);

function createSendVerificationHandler(deps = {}) {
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

    let authUser;
    try {
      authUser = await verifyFirebaseRequest(req, { authOverride: deps.auth || null, checkRevoked: true, env });
    } catch (err) {
      const status = err instanceof AuthTokenError ? err.statusCode : 401;
      sendJson(res, status, { ok: false, error: err.code || 'unauthorized', message: err.message });
      return;
    }

    const bodyEmail = body.email !== undefined && body.email !== null && String(body.email).trim() !== ''
      ? normalizeEmail(body.email)
      : '';
    if (bodyEmail && bodyEmail !== authUser.email) {
      sendJson(res, 403, { ok: false, error: 'email_mismatch', message: 'Verification email can only be requested for your own account email.' });
      return;
    }

    const recipient = authUser.email;
    if (!isValidEmail(recipient)) {
      sendJson(res, 400, { ok: false, error: 'invalid_recipient', message: 'Authenticated account does not have a valid email address.' });
      return;
    }

    if (authUser.emailVerified) {
      sendJson(res, 200, {
        ok: true,
        alreadyVerified: true,
        emailAccepted: false,
        firebaseEmailVerified: true,
        message: 'Email address is already verified.'
      });
      return;
    }

    let admin;
    try {
      admin = deps.auth && deps.db
        ? { auth: deps.auth, db: deps.db, FieldValue: deps.FieldValue || null }
        : getFirebaseAdmin({ env });
    } catch (initErr) {
      console.error(`[API:send-verification] Firebase Admin SDK unavailable (code=${initErr?.code || initErr?.name || 'unknown'})`);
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
        uid: authUser.uid,
        email: recipient,
        ip,
        env,
        nowMs,
        purpose: 'verify_link'
      });
      if (!limit.allowed) {
        res.setHeader('Retry-After', String(limit.retryAfterSeconds));
        sendJson(res, 429, {
          ok: false,
          error: limit.reason === 'cooldown' ? 'resend_cooldown' : 'rate_limited',
          retryAfterSeconds: limit.retryAfterSeconds,
          message: `Please wait ${limit.retryAfterSeconds} seconds before requesting another verification email.`
        });
        return;
      }

      const appBaseUrl = String(env.APP_BASE_URL || '').trim();
      const actionSettings = appBaseUrl && /^https:\/\//i.test(appBaseUrl)
        ? { url: appBaseUrl, handleCodeInApp: false }
        : undefined;
      let verifyLink;
      if (actionSettings) {
        try {
          verifyLink = await admin.auth.generateEmailVerificationLink(recipient, actionSettings);
        } catch (linkErr) {
          const code = String(linkErr?.code || '').toLowerCase();
          if (CONTINUE_URI_ERROR_CODES.has(code)) {
            verifyLink = await admin.auth.generateEmailVerificationLink(recipient);
          } else {
            throw linkErr;
          }
        }
      } else {
        verifyLink = await admin.auth.generateEmailVerificationLink(recipient);
      }

      const delivery = await sendTemplatedEmail(
        'email_verification',
        {
          to: recipient,
          verifyLink,
          actorUid: authUser.uid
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
        console.warn(`[API:send-verification] Delivery rejected (${delivery.errorCode}) for uid=${authUser.uid.slice(0, 6)}…`);
        sendJson(res, delivery.statusCode || 502, {
          ok: false,
          emailAccepted: false,
          error: delivery.errorCode || 'delivery_failed',
          message: delivery.reason || 'Failed to send verification email.'
        });
        return;
      }

      console.info(`[API:send-verification] Verification link email accepted for uid=${authUser.uid.slice(0, 6)}… to=${maskEmail(recipient)}`);
      sendJson(res, 200, {
        ok: true,
        emailAccepted: true,
        provider: 'google_apps_script',
        cooldownSeconds: 60,
        firebaseEmailVerified: false,
        message: 'Verification email sent. Open the link in your inbox (check spam) and refresh your status.'
      });
    } catch (err) {
      const status = err?.statusCode || 500;
      console.warn(`[API:send-verification] Error (${err?.code || 'internal'}) for uid=${authUser.uid.slice(0, 6)}…`);
      sendJson(res, status, {
        ok: false,
        emailAccepted: false,
        error: err?.code || 'internal_error',
        message: status === 503 ? err.message : 'Unable to send verification email right now.'
      });
    }
  };
}

module.exports = createSendVerificationHandler();
module.exports.createSendVerificationHandler = createSendVerificationHandler;
