/**
 * POST /api/admin/temporary-login
 *
 * Temporary server-side Super Admin sign-in endpoint using Firebase Custom Tokens.
 *
 * Security invariants:
 * - Active ONLY when process.env.TEMP_ADMIN_ENABLED === 'true' (strict check; disabled immediately when false/unset).
 * - Reads TEMP_ADMIN_ENABLED, TEMP_ADMIN_EMAIL, TEMP_ADMIN_PASSWORD strictly on the server.
 * - Never logs or returns environment variable values, passwords, or secrets.
 * - Verifies both submitted email and password with SHA-256 + crypto.timingSafeEqual (no short-circuiting).
 * - Applies Firestore-backed brute-force rate limiting (per hashed IP and global failure window).
 * - Creates the configured Firebase Auth account ONLY if missing (without storing the temp password in Auth),
 *   or safely reuses the existing account.
 * - Merges { admin: true, superAdmin: true, role: "superadmin" } preserving all unrelated existing claims.
 * - Does not modify existing Firestore user financial or profile data.
 * - Returns a Firebase Custom Token over Cache-Control: no-store for client signInWithCustomToken().
 */

const crypto = require('node:crypto');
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

const RATE_LIMIT_COLLECTION = 'tempAdminRateLimits';
const RATE_WINDOW_MS = 15 * 60 * 1000; // 15 minutes
const LOCKOUT_MS = 15 * 60 * 1000; // 15 minutes
const MAX_FAILED_PER_IP = 5;
const MAX_FAILED_GLOBAL = 15;
const MIN_TEMP_PASSWORD_LENGTH = 8;

function isTempAdminEnabled(env = process.env) {
  return typeof env?.TEMP_ADMIN_ENABLED === 'string' &&
    env.TEMP_ADMIN_ENABLED.trim().toLowerCase() === 'true';
}

function sha256Digest(value) {
  return crypto.createHash('sha256').update(String(value ?? ''), 'utf8').digest();
}

function safeEqual(a, b) {
  return crypto.timingSafeEqual(sha256Digest(a), sha256Digest(b));
}

function hashIpKey(ip, salt) {
  const key = crypto
    .createHmac('sha256', String(salt || 'spendflow-temp-admin-rate-limit'))
    .update(String(ip || 'unknown').trim().toLowerCase(), 'utf8')
    .digest('hex')
    .slice(0, 32);
  return `ip_${key}`;
}

function getRateLimitConfig(env) {
  const configuredEmail = normalizeEmail(env?.TEMP_ADMIN_EMAIL || '');
  const configuredPassword = typeof env?.TEMP_ADMIN_PASSWORD === 'string'
    ? env.TEMP_ADMIN_PASSWORD
    : '';
  return { configuredEmail, configuredPassword };
}

async function readRateDoc(ref) {
  const snap = await ref.get();
  return snap && snap.exists ? snap.data() || {} : {};
}

async function checkLockout(db, docIds, nowMs) {
  for (const docId of docIds) {
    const ref = db.collection(RATE_LIMIT_COLLECTION).doc(docId);
    const data = await readRateDoc(ref);
    const lockedUntilMs = Number(data.lockedUntilMs || 0);
    if (lockedUntilMs > nowMs) {
      return {
        locked: true,
        retryAfterSeconds: Math.max(1, Math.ceil((lockedUntilMs - nowMs) / 1000))
      };
    }
  }
  return { locked: false, retryAfterSeconds: 0 };
}

async function recordFailedAttempt(db, docId, maxFailed, nowMs) {
  const ref = db.collection(RATE_LIMIT_COLLECTION).doc(docId);
  const evaluate = (data) => {
    const recent = Array.isArray(data.failedTimestamps)
      ? data.failedTimestamps.filter((ts) => Number.isFinite(ts) && ts > nowMs - RATE_WINDOW_MS)
      : [];
    recent.push(nowMs);
    const lockedUntilMs = recent.length >= maxFailed ? nowMs + LOCKOUT_MS : Number(data.lockedUntilMs || 0);
    return {
      failedTimestamps: recent.slice(-maxFailed - 5),
      lockedUntilMs: lockedUntilMs > nowMs ? lockedUntilMs : 0,
      updatedAtMs: nowMs
    };
  };

  if (typeof db.runTransaction === 'function') {
    await db.runTransaction(async (tx) => {
      const snap = await tx.get(ref);
      const data = snap && snap.exists ? snap.data() || {} : {};
      const next = evaluate(data);
      if (typeof tx.set === 'function') {
        tx.set(ref, next, { merge: true });
      } else {
        await ref.set(next, { merge: true });
      }
    });
    return;
  }

  const data = await readRateDoc(ref);
  await ref.set(evaluate(data), { merge: true });
}

async function clearIpRateLimit(db, ipDocId, nowMs) {
  try {
    await db.collection(RATE_LIMIT_COLLECTION).doc(ipDocId).set(
      { failedTimestamps: [], lockedUntilMs: 0, updatedAtMs: nowMs },
      { merge: true }
    );
  } catch {
    // Non-fatal cleanup
  }
}

function sendRateLimited(res, retryAfterSeconds) {
  if (typeof res?.setHeader === 'function') {
    res.setHeader('Retry-After', String(retryAfterSeconds));
  }
  sendJson(res, 429, {
    ok: false,
    error: 'too_many_requests',
    retryAfterSeconds,
    message: 'Too many failed temporary admin login attempts. Please wait before trying again.'
  });
}

function resolveAdminSdk(deps, env) {
  return deps.auth && deps.db
    ? { auth: deps.auth, db: deps.db, FieldValue: deps.FieldValue || null }
    : getFirebaseAdmin({ env });
}

function isAlreadySuperAdmin(claims) {
  return Boolean(
    claims &&
      typeof claims === 'object' &&
      claims.admin === true &&
      claims.superAdmin === true &&
      claims.role === 'superadmin'
  );
}

function createTemporaryAdminLoginHandler(deps = {}) {
  return async function handler(req, res) {
    if (typeof res?.setHeader === 'function') {
      res.setHeader('X-SpendFlow-Handler-Version', 'temp-admin-login-v1');
    }
    const env = deps.env || process.env;
    if (!handlePreflightAndMethod(req, res, 'POST', env)) return;

    // Immediately refuse when disabled (default-closed)
    if (!isTempAdminEnabled(env)) {
      sendJson(res, 503, {
        ok: false,
        error: 'temp_admin_disabled',
        message: 'Temporary Super Admin login is currently disabled.'
      });
      return;
    }

    const { configuredEmail, configuredPassword } = getRateLimitConfig(env);
    if (!isValidEmail(configuredEmail) || configuredPassword.length < MIN_TEMP_PASSWORD_LENGTH) {
      console.error('[API:temporary-login] Server environment variables are missing or invalid.');
      sendJson(res, 503, {
        ok: false,
        error: 'temp_admin_unconfigured',
        message: 'Temporary Super Admin login is not properly configured on the server.'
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

    const submittedEmail = typeof body.email === 'string' ? normalizeEmail(body.email) : '';
    const submittedPassword = typeof body.password === 'string' ? body.password : '';
    if (!submittedEmail || !submittedPassword) {
      sendJson(res, 400, {
        ok: false,
        error: 'missing_credentials',
        message: 'Email and password are required.'
      });
      return;
    }

    let admin;
    try {
      admin = resolveAdminSdk(deps, env);
    } catch (initErr) {
      console.error(`[API:temporary-login] Firebase Admin SDK unavailable (code=${initErr?.code || initErr?.name || 'unknown'})`);
      sendJson(res, 503, {
        ok: false,
        error: 'server_auth_unconfigured',
        message: 'Server authentication service is temporarily unavailable.'
      });
      return;
    }

    const nowMs = typeof deps.now === 'function' ? deps.now() : Date.now();
    const clientIp = getClientIp(req);
    const rateSalt = env.OTP_HASH_SECRET || configuredPassword;
    const ipDocId = hashIpKey(clientIp, rateSalt);
    const globalDocId = 'global';

    try {
      const lockState = await checkLockout(admin.db, [ipDocId, globalDocId], nowMs);
      if (lockState.locked) {
        console.warn('[API:temporary-login] Blocked locked-out request.');
        sendRateLimited(res, lockState.retryAfterSeconds);
        return;
      }
    } catch (rlErr) {
      console.error(`[API:temporary-login] Rate limit check failed (code=${rlErr?.code || rlErr?.name || 'unknown'})`);
      sendJson(res, 503, {
        ok: false,
        error: 'rate_limit_unavailable',
        message: 'Temporary login service is temporarily unavailable.'
      });
      return;
    }

    // Evaluate BOTH comparisons without short-circuiting to prevent timing oracles
    const emailMatches = safeEqual(submittedEmail, configuredEmail);
    const passwordMatches = safeEqual(submittedPassword, configuredPassword);

    if (!emailMatches || !passwordMatches) {
      try {
        await Promise.all([
          recordFailedAttempt(admin.db, ipDocId, MAX_FAILED_PER_IP, nowMs),
          recordFailedAttempt(admin.db, globalDocId, MAX_FAILED_GLOBAL, nowMs)
        ]);
      } catch (recErr) {
        console.error(`[API:temporary-login] Failed attempt tracking error (code=${recErr?.code || 'unknown'})`);
      }
      console.warn(`[API:temporary-login] Rejected invalid credentials (email=${maskEmail(submittedEmail)})`);
      sendJson(res, 401, {
        ok: false,
        error: 'invalid_credentials',
        message: 'Invalid temporary administrator credentials.'
      });
      return;
    }

    try {
      let user;
      let created = false;
      try {
        user = await admin.auth.getUserByEmail(configuredEmail);
      } catch (lookupErr) {
        const code = String(lookupErr?.code || '').toLowerCase();
        if (!code.includes('user-not-found')) {
          throw lookupErr;
        }
        // Create without persisting TEMP_ADMIN_PASSWORD in Firebase Auth so disabling the env var cuts off access immediately
        user = await admin.auth.createUser({
          email: configuredEmail,
          emailVerified: true,
          displayName: 'PrasaTek Super Admin'
        });
        created = true;
      }

      const existingClaims =
        user.customClaims && typeof user.customClaims === 'object' ? { ...user.customClaims } : {};
      const nextClaims = {
        ...existingClaims,
        admin: true,
        superAdmin: true,
        role: 'superadmin'
      };

      if (!isAlreadySuperAdmin(existingClaims)) {
        await admin.auth.setCustomUserClaims(user.uid, nextClaims);
      }

      const customToken = await admin.auth.createCustomToken(user.uid);
      await clearIpRateLimit(admin.db, ipDocId, nowMs);

      console.info(
        `[API:temporary-login] Issued custom token (uid=${user.uid.slice(0, 8)}…, email=${maskEmail(configuredEmail)}, created=${created})`
      );

      sendJson(res, 200, {
        ok: true,
        customToken,
        uid: user.uid,
        email: user.email || configuredEmail,
        admin: true,
        superAdmin: true,
        role: 'superadmin',
        created
      });
    } catch (err) {
      console.error(`[API:temporary-login] Failed to issue temporary admin session (code=${err?.code || err?.name || 'unknown'})`);
      sendJson(res, 500, {
        ok: false,
        error: 'temporary_login_failed',
        message: 'Unable to complete temporary administrator sign-in right now.'
      });
    }
  };
}

module.exports = createTemporaryAdminLoginHandler();
module.exports.createTemporaryAdminLoginHandler = createTemporaryAdminLoginHandler;
module.exports.RATE_LIMIT_COLLECTION = RATE_LIMIT_COLLECTION;
module.exports.MAX_FAILED_PER_IP = MAX_FAILED_PER_IP;
module.exports.MAX_FAILED_GLOBAL = MAX_FAILED_GLOBAL;
