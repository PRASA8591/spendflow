/**
 * POST /api/auth/register/verify-otp
 *
 * Verifies a hashed OTP code inside a Firestore transaction (single-use, expiry, max 5 attempts).
 * Records customEmailVerified=true on userDirectory/{uid} — clearly distinguished from
 * Firebase Authentication's built-in emailVerified claim.
 */

const { getFirebaseAdmin } = require('../../_lib/firebaseAdmin');
const { handlePreflightAndMethod, sendJson, readJsonBody } = require('../../_lib/httpUtils');
const { verifyFirebaseRequest, AuthTokenError } = require('../../_lib/verifyFirebaseToken');
const { verifyAndConsumeOtp } = require('../../_lib/otpService');

function createVerifyOtpHandler(deps = {}) {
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

    if (body.uid && String(body.uid).trim() !== authUser.uid) {
      sendJson(res, 403, { ok: false, error: 'uid_mismatch', message: 'Request UID does not match authenticated token.' });
      return;
    }

    let admin;
    try {
      admin = deps.db
        ? { auth: deps.auth || null, db: deps.db, FieldValue: deps.FieldValue || null }
        : getFirebaseAdmin({ env });
    } catch (initErr) {
      console.error(`[API:verify-otp] Firebase Admin SDK unavailable (code=${initErr?.code || initErr?.name || 'unknown'})`);
      sendJson(res, 503, {
        ok: false,
        verified: false,
        error: 'server_auth_unconfigured',
        message: 'Email verification service is temporarily unavailable. Please try again later.'
      });
      return;
    }
    const nowMs = typeof deps.now === 'function' ? deps.now() : Date.now();

    try {
      const verification = await verifyAndConsumeOtp(admin.db, {
        challengeId: body.challengeId,
        otpCode: body.otp || body.code,
        uid: authUser.uid,
        email: authUser.email,
        env,
        nowMs
      });

      if (!verification.ok) {
        sendJson(res, verification.statusCode || 400, {
          ok: false,
          verified: false,
          error: verification.errorCode,
          message: verification.message
        });
        return;
      }

      // Only mark Firebase Auth emailVerified=true AFTER trusted backend OTP validation succeeded
      let firebaseEmailVerified = Boolean(authUser.emailVerified);
      if (!firebaseEmailVerified && admin.auth && typeof admin.auth.updateUser === 'function') {
        try {
          await admin.auth.updateUser(authUser.uid, { emailVerified: true });
          firebaseEmailVerified = true;
        } catch (updErr) {
          console.warn(`[API:verify-otp] Could not update Firebase emailVerified (${updErr?.code || 'unknown'}) for uid=${authUser.uid.slice(0, 6)}…`);
        }
      }

      await admin.db.collection('userDirectory').doc(authUser.uid).set(
        {
          customEmailVerified: true,
          customEmailVerifiedAtMs: nowMs,
          ...(firebaseEmailVerified ? { emailVerified: true } : {}),
          updatedAt: admin.FieldValue ? admin.FieldValue.serverTimestamp() : new Date(nowMs)
        },
        { merge: true }
      );

      console.info(`[API:verify-otp] OTP verified for uid=${authUser.uid.slice(0, 6)}… firebaseEmailVerified=${firebaseEmailVerified}`);
      sendJson(res, 200, {
        ok: true,
        verified: true,
        customEmailVerified: true,
        firebaseEmailVerified,
        message: firebaseEmailVerified
          ? 'Your email address has been verified successfully!'
          : 'Verification code confirmed. Click Refresh Status after syncing.'
      });
    } catch (err) {
      const status = err?.statusCode || 500;
      sendJson(res, status, {
        ok: false,
        verified: false,
        error: err?.code || 'internal_error',
        message: status === 503 ? err.message : 'Unable to verify code right now.'
      });
    }
  };
}

module.exports = createVerifyOtpHandler();
module.exports.createVerifyOtpHandler = createVerifyOtpHandler;
