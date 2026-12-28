/**
 * Secure OTP generation, HMAC-SHA256 hashing, single-use transactional verification,
 * and multi-key rate limiting (by UID, hashed recipient, and hashed IP).
 *
 * - Never stores plaintext OTP values.
 * - Never logs OTP values.
 * - Never automatically marks Firebase Auth emailVerified as true.
 */

const crypto = require('node:crypto');

const OTP_LENGTH = 6;
const OTP_EXPIRY_MS = 10 * 60 * 1000; // 10 minutes
const OTP_RESEND_COOLDOWN_MS = 60 * 1000; // 60 seconds
const OTP_MAX_ATTEMPTS = 5;
const HOUR_MS = 60 * 60 * 1000;
const MAX_PER_UID_PER_HOUR = 5;
const MAX_PER_RECIPIENT_PER_HOUR = 5;
const MAX_PER_IP_PER_HOUR = 15;

function getOtpSecret(env = process.env) {
  const secret = String(env.OTP_HASH_SECRET || '').trim();
  if (secret.length < 16) {
    const err = new Error('OTP_HASH_SECRET must be configured with at least 16 characters.');
    err.code = 'otp_secret_missing';
    err.statusCode = 503;
    throw err;
  }
  return secret;
}

function generateSecureOtp() {
  return crypto.randomInt(0, 1_000_000).toString().padStart(OTP_LENGTH, '0');
}

function hashKey(prefix, value, secret) {
  return `${prefix}_${crypto.createHmac('sha256', secret).update(String(value).trim().toLowerCase()).digest('hex').slice(0, 32)}`;
}

function hashOtp(otpCode, challengeId, uid, secret) {
  return crypto
    .createHmac('sha256', secret)
    .update(`${challengeId}:${uid}:${String(otpCode).trim()}`)
    .digest('hex');
}

function hashesEqual(a, b) {
  const bufA = Buffer.from(String(a || ''), 'hex');
  const bufB = Buffer.from(String(b || ''), 'hex');
  if (bufA.length === 0 || bufA.length !== bufB.length) return false;
  return crypto.timingSafeEqual(bufA, bufB);
}

async function checkAndRecordRateLimit(db, docId, { cooldownMs, maxPerHour, nowMs }) {
  const ref = db.collection('otpRateLimits').doc(docId);
  const evaluate = (data) => {
    const lastSentAtMs = Number(data.lastSentAtMs || 0);
    const recent = Array.isArray(data.sentTimestamps)
      ? data.sentTimestamps.filter((ts) => Number.isFinite(ts) && ts > nowMs - HOUR_MS)
      : [];

    if (cooldownMs > 0 && lastSentAtMs + cooldownMs > nowMs) {
      return {
        allowed: false,
        reason: 'cooldown',
        retryAfterSeconds: Math.ceil((lastSentAtMs + cooldownMs - nowMs) / 1000)
      };
    }
    if (maxPerHour > 0 && recent.length >= maxPerHour) {
      const oldest = Math.min(...recent);
      return {
        allowed: false,
        reason: 'hourly_limit',
        retryAfterSeconds: Math.max(60, Math.ceil((oldest + HOUR_MS - nowMs) / 1000))
      };
    }

    recent.push(nowMs);
    return {
      allowed: true,
      retryAfterSeconds: 0,
      nextDoc: {
        lastSentAtMs: nowMs,
        sentTimestamps: recent.slice(-maxPerHour - 2),
        updatedAtMs: nowMs
      }
    };
  };

  if (typeof db.runTransaction === 'function') {
    return db.runTransaction(async (tx) => {
      const snap = await tx.get(ref);
      const data = snap.exists ? snap.data() || {} : {};
      const decision = evaluate(data);
      if (!decision.allowed) return decision;
      if (typeof tx.set === 'function') {
        tx.set(ref, decision.nextDoc, { merge: true });
      } else if (snap.exists) {
        tx.update(ref, decision.nextDoc);
      } else {
        await ref.set(decision.nextDoc, { merge: true });
      }
      return { allowed: true, retryAfterSeconds: 0 };
    });
  }

  const snap = await ref.get();
  const data = snap.exists ? snap.data() || {} : {};
  const decision = evaluate(data);
  if (!decision.allowed) return decision;
  await ref.set(decision.nextDoc, { merge: true });
  return { allowed: true, retryAfterSeconds: 0 };
}

async function enforceRequestRateLimits(db, { uid, email, ip, env = process.env, nowMs = Date.now(), purpose = 'otp' }) {
  const secret = getOtpSecret(env);
  const uidKey = hashKey(`${purpose}_uid`, uid, secret);
  const emailKey = hashKey(`${purpose}_email`, email, secret);
  const ipKey = hashKey(`${purpose}_ip`, ip || 'unknown', secret);

  const checks = [
    { key: uidKey, cooldownMs: OTP_RESEND_COOLDOWN_MS, maxPerHour: MAX_PER_UID_PER_HOUR },
    { key: emailKey, cooldownMs: OTP_RESEND_COOLDOWN_MS, maxPerHour: MAX_PER_RECIPIENT_PER_HOUR },
    { key: ipKey, cooldownMs: 0, maxPerHour: MAX_PER_IP_PER_HOUR }
  ];

  for (const check of checks) {
    const result = await checkAndRecordRateLimit(db, check.key, { ...check, nowMs });
    if (!result.allowed) {
      return result;
    }
  }
  return { allowed: true, retryAfterSeconds: 0 };
}

async function createOtpChallenge(db, { uid, email, purpose = 'register_verify', env = process.env, nowMs = Date.now() }) {
  const secret = getOtpSecret(env);
  const otp = generateSecureOtp();
  const challengeId = `ch_${crypto.randomBytes(16).toString('hex')}`;
  const otpHash = hashOtp(otp, challengeId, uid, secret);
  const expiresAtMs = nowMs + OTP_EXPIRY_MS;

  await db.collection('otpChallenges').doc(challengeId).set({
    challengeId,
    uid,
    emailHash: hashKey('recipient', email, secret),
    purpose,
    otpHash,
    attempts: 0,
    maxAttempts: OTP_MAX_ATTEMPTS,
    consumed: false,
    expiresAtMs,
    createdAtMs: nowMs
  });

  // Plaintext OTP is returned ONLY in memory to the caller so it can be emailed immediately.
  return { challengeId, otp, expiresAtMs, expiresInSeconds: Math.floor(OTP_EXPIRY_MS / 1000) };
}

async function deleteOtpChallenge(db, challengeId) {
  if (!challengeId) return;
  try {
    await db.collection('otpChallenges').doc(challengeId).delete();
  } catch {
    // Non-fatal cleanup
  }
}

async function verifyAndConsumeOtp(db, { challengeId, otpCode, uid, email = '', env = process.env, nowMs = Date.now() }) {
  const secret = getOtpSecret(env);
  const cleanId = String(challengeId || '').trim();
  const cleanOtp = String(otpCode || '').trim();
  if (!cleanId || !/^\d{6}$/.test(cleanOtp)) {
    return { ok: false, errorCode: 'invalid_input', statusCode: 400, message: 'A valid 6-digit code and challengeId are required.' };
  }

  const ref = db.collection('otpChallenges').doc(cleanId);
  return db.runTransaction(async (tx) => {
    const snap = await tx.get(ref);
    if (!snap.exists) {
      return { ok: false, errorCode: 'challenge_not_found', statusCode: 400, message: 'Verification code not found or already invalidated.' };
    }
    const data = snap.data() || {};
    if (data.uid !== uid) {
      return { ok: false, errorCode: 'challenge_mismatch', statusCode: 403, message: 'Verification code does not belong to this account.' };
    }
    if (email && data.emailHash) {
      const expectedEmailHash = hashKey('recipient', email, secret);
      if (data.emailHash !== expectedEmailHash) {
        return { ok: false, errorCode: 'email_mismatch', statusCode: 403, message: 'Verification code does not match your current account email.' };
      }
    }
    if (data.consumed === true) {
      return { ok: false, errorCode: 'otp_already_used', statusCode: 409, message: 'This verification code has already been used.' };
    }
    if (Number(data.expiresAtMs || 0) <= nowMs) {
      tx.update(ref, { consumed: true, consumedReason: 'expired', updatedAtMs: nowMs });
      return { ok: false, errorCode: 'otp_expired', statusCode: 410, message: 'This verification code has expired. Please request a new code.' };
    }

    const attempts = Number(data.attempts || 0);
    const maxAttempts = Number(data.maxAttempts || OTP_MAX_ATTEMPTS);
    if (attempts >= maxAttempts) {
      tx.update(ref, { consumed: true, consumedReason: 'max_attempts', updatedAtMs: nowMs });
      return { ok: false, errorCode: 'too_many_attempts', statusCode: 429, message: 'Too many invalid attempts. Please request a new code.' };
    }

    const expectedHash = hashOtp(cleanOtp, cleanId, uid, secret);
    if (!hashesEqual(expectedHash, data.otpHash)) {
      const nextAttempts = attempts + 1;
      tx.update(ref, {
        attempts: nextAttempts,
        ...(nextAttempts >= maxAttempts ? { consumed: true, consumedReason: 'max_attempts' } : {}),
        updatedAtMs: nowMs
      });
      return { ok: false, errorCode: 'invalid_otp', statusCode: 400, message: 'Incorrect verification code.' };
    }

    tx.update(ref, {
      consumed: true,
      consumedReason: 'verified',
      consumedAtMs: nowMs,
      attempts: attempts + 1,
      updatedAtMs: nowMs
    });
    return { ok: true, purpose: data.purpose || 'register_verify' };
  });
}

module.exports = {
  OTP_EXPIRY_MS,
  OTP_RESEND_COOLDOWN_MS,
  OTP_MAX_ATTEMPTS,
  getOtpSecret,
  generateSecureOtp,
  hashKey,
  hashOtp,
  hashesEqual,
  enforceRequestRateLimits,
  createOtpChallenge,
  deleteOtpChallenge,
  verifyAndConsumeOtp
};
