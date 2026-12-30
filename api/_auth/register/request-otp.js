/**
 * POST /api/auth/register/request-otp
 *
 * Generates a cryptographically secure 6-digit OTP, stores ONLY its HMAC-SHA256 hash
 * in Firestore (otpChallenges), and sends the code via Google Apps Script.
 *
 * Auth: Requires Authorization: Bearer <Firebase ID Token>.
 * Uses UID and email strictly from the verified token (never trusts body UID/email).
 * Never logs OTP values and never marks Firebase emailVerified as true.
 */

const { getFirebaseAdmin } = require('../../_lib/firebaseAdmin');
const {
  handlePreflightAndMethod,
  sendJson,
  readJsonBody,
  normalizeEmail,
  isValidEmail,
  maskEmail,
  getClientIp
} = require('../../_lib/httpUtils');
const { verifyFirebaseRequest, AuthTokenError } = require('../../_lib/verifyFirebaseToken');
const { buildBrandedEmail, sendViaAppsScript } = require('../../_lib/appsScriptMailer');
const {
  enforceRequestRateLimits,
  createOtpChallenge,
  deleteOtpChallenge
} = require('../../_lib/otpService');

function createRequestOtpHandler(deps = {}) {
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

    // Strictly reject spoofed uid or email supplied in request body
    if (body.uid && String(body.uid).trim() !== authUser.uid) {
      sendJson(res, 403, { ok: false, error: 'uid_mismatch', message: 'Request UID does not match authenticated token.' });
      return;
    }
    const bodyEmail = body.email !== undefined && body.email !== null && String(body.email).trim() !== ''
      ? normalizeEmail(body.email)
      : '';
    if (bodyEmail && bodyEmail !== authUser.email) {
      sendJson(res, 403, { ok: false, error: 'email_mismatch', message: 'Recipient email must match your authenticated Firebase account.' });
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
        message: 'Your email address is already verified in Firebase Authentication.'
      });
      return;
    }

    let admin;
    try {
      admin = deps.db ? { db: deps.db, FieldValue: deps.FieldValue || null } : getFirebaseAdmin({ env });
    } catch (initErr) {
      console.error(`[API:request-otp] Firebase Admin SDK unavailable (code=${initErr?.code || initErr?.name || 'unknown'})`);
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
        purpose: 'otp'
      });
      if (!limit.allowed) {
        res.setHeader('Retry-After', String(limit.retryAfterSeconds));
        sendJson(res, 429, {
          ok: false,
          error: limit.reason === 'cooldown' ? 'resend_cooldown' : 'rate_limited',
          retryAfterSeconds: limit.retryAfterSeconds,
          message: `Please wait ${limit.retryAfterSeconds} seconds before requesting another verification code.`
        });
        return;
      }

      const challenge = await createOtpChallenge(admin.db, {
        uid: authUser.uid,
        email: recipient,
        purpose: 'register_verify',
        env,
        nowMs
      });

      const { htmlBody, textBody } = buildBrandedEmail({
        heading: 'Your Verification Code',
        bodyText:
          'Enter this 6-digit verification code in PrasaTek SpendFlow to confirm your email address. This code expires in 10 minutes and can only be used once.',
        otpCode: challenge.otp,
        footerNote:
          'Never share this code with anyone. If you did not request this email, you can safely ignore it.'
      });

      const delivery = await sendViaAppsScript(
        {
          to: recipient,
          subject: 'PrasaTek SpendFlow Email Verification',
          htmlBody,
          textBody,
          type: 'register_otp',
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
        // Invalidate the unused challenge so it cannot linger when delivery failed
        await deleteOtpChallenge(admin.db, challenge.challengeId);
        console.warn(`[API:request-otp] Delivery rejected (${delivery.errorCode}) for uid=${authUser.uid.slice(0, 6)}…`);
        sendJson(res, delivery.statusCode || 502, {
          ok: false,
          emailAccepted: false,
          error: delivery.errorCode || 'delivery_failed',
          message: delivery.reason || 'Failed to send verification email.'
        });
        return;
      }

      console.info(`[API:request-otp] OTP email accepted for uid=${authUser.uid.slice(0, 6)}… to=${maskEmail(recipient)}`);
      sendJson(res, 200, {
        ok: true,
        emailAccepted: true,
        provider: 'google_apps_script',
        challengeId: challenge.challengeId,
        expiresInSeconds: challenge.expiresInSeconds,
        cooldownSeconds: 60,
        firebaseEmailVerified: false,
        message: 'Verification code sent. Check your inbox and spam folder.'
      });
    } catch (err) {
      const status = err?.statusCode || 500;
      console.warn(`[API:request-otp] Error (${err?.code || 'internal'}) for uid=${authUser.uid.slice(0, 6)}…`);
      sendJson(res, status, {
        ok: false,
        emailAccepted: false,
        error: err?.code || 'internal_error',
        message: status === 503 ? err.message : 'Unable to process verification request right now.'
      });
    }
  };
}

module.exports = createRequestOtpHandler();
module.exports.createRequestOtpHandler = createRequestOtpHandler;
