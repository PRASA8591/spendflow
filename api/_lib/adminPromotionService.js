/**
 * Reusable server-side First Super Admin Initialization & Promotion service (CommonJS, Node 20+).
 *
 * Security invariants:
 * - Strictly targets the existing Firebase Auth account for admin@prasatek.lk (never creates duplicates).
 * - Preserves all unrelated existing Firebase Auth custom claims and Firestore user data.
 * - Assigns { admin: true, superAdmin: true, role: "superadmin" } via Firebase Admin SDK.
 * - Enforces one-time initialization via server-only Firestore lock:
 *     adminBootstrapState/first_super_admin
 *   plus checking whether the target account already holds Super Admin claims.
 * - Requires a high-entropy ADMIN_BOOTSTRAP_SECRET (24+ chars) verified via timingSafeEqual.
 * - Supports permanent disablement via ADMIN_BOOTSTRAP_DISABLED=true env kill-switch AND/OR
 *   setting disabled: true in adminBootstrapState/first_super_admin.
 * - Never exposes credentials, private keys, or secrets in responses or logs.
 */

const crypto = require('node:crypto');

const ALLOWED_BOOTSTRAP_ADMIN_EMAIL = 'admin@prasatek.lk';
const MIN_BOOTSTRAP_SECRET_LENGTH = 24;
const BOOTSTRAP_LOCK_COLLECTION = 'adminBootstrapState';
const BOOTSTRAP_LOCK_DOC_ID = 'first_super_admin';
const IN_PROGRESS_LOCK_TTL_MS = 5 * 60 * 1000;

function normalizeEmail(raw) {
  return String(raw ?? '').trim().toLowerCase();
}

function hashDigest(value) {
  return crypto.createHash('sha256').update(String(value ?? ''), 'utf8').digest();
}

function isWrappedInQuotes(value) {
  return (
    typeof value === 'string' &&
    value.length >= 2 &&
    ((value.startsWith('"') && value.endsWith('"')) || (value.startsWith("'") && value.endsWith("'")))
  );
}

function isTruthyEnvFlag(value) {
  if (typeof value !== 'string') return false;
  const normalized = value.trim().toLowerCase();
  return normalized === 'true' || normalized === '1' || normalized === 'yes';
}

function isInitializationEnvDisabled(env = process.env) {
  return isTruthyEnvFlag(env?.ADMIN_BOOTSTRAP_DISABLED) || isTruthyEnvFlag(env?.DISABLE_ADMIN_BOOTSTRAP);
}

function isSuperAdminClaimSet(claims) {
  if (!claims || typeof claims !== 'object') return false;
  return (
    claims.admin === true &&
    claims.superAdmin === true &&
    claims.role === 'superadmin'
  );
}

function getLockRef(db) {
  return db.collection(BOOTSTRAP_LOCK_COLLECTION).doc(BOOTSTRAP_LOCK_DOC_ID);
}

async function readBootstrapLock(db) {
  const ref = getLockRef(db);
  const snap = await ref.get();
  if (!snap || !snap.exists) {
    return {
      exists: false,
      initialized: false,
      disabled: false,
      status: 'uninitialized',
      data: null
    };
  }
  const data = snap.data() || {};
  return {
    exists: true,
    initialized: data.initialized === true,
    disabled: data.disabled === true,
    status: typeof data.status === 'string' ? data.status : (data.initialized ? 'completed' : 'uninitialized'),
    data
  };
}

function createHttpError(code, message, statusCode) {
  const err = new Error(message);
  err.code = code;
  err.statusCode = statusCode;
  return err;
}

function verifyBootstrapSecret(providedSecret, env = process.env) {
  if (isInitializationEnvDisabled(env)) {
    return {
      ok: false,
      statusCode: 503,
      error: 'bootstrap_disabled',
      message: 'First Super Admin initialization has been permanently disabled on the server.',
      diagnostic: { reason: 'bootstrap_disabled' }
    };
  }

  const rawConfigured = env.ADMIN_BOOTSTRAP_SECRET;
  const configured = typeof rawConfigured === 'string' ? rawConfigured.trim() : '';

  if (!configured) {
    return {
      ok: false,
      statusCode: 503,
      error: 'bootstrap_secret_missing',
      message: 'One-time admin initialization endpoint is disabled because ADMIN_BOOTSTRAP_SECRET is not configured on the server.',
      diagnostic: { reason: 'bootstrap_secret_missing' }
    };
  }

  if (configured.length < MIN_BOOTSTRAP_SECRET_LENGTH) {
    return {
      ok: false,
      statusCode: 503,
      error: 'bootstrap_secret_too_short',
      message: `One-time admin initialization endpoint is disabled because ADMIN_BOOTSTRAP_SECRET must be at least ${MIN_BOOTSTRAP_SECRET_LENGTH} characters.`,
      diagnostic: { reason: 'bootstrap_secret_too_short', minLength: MIN_BOOTSTRAP_SECRET_LENGTH }
    };
  }

  const provided = typeof providedSecret === 'string' ? providedSecret.trim() : '';
  if (!provided) {
    return {
      ok: false,
      statusCode: 403,
      error: 'missing_bootstrap_secret_header',
      message: 'Missing X-Admin-Bootstrap-Secret header.',
      diagnostic: {
        reason: 'missing_bootstrap_secret_header',
        headerPresent: false
      }
    };
  }

  const a = hashDigest(configured);
  const b = hashDigest(provided);
  if (!crypto.timingSafeEqual(a, b)) {
    return {
      ok: false,
      statusCode: 403,
      error: 'invalid_bootstrap_secret',
      message: 'The provided X-Admin-Bootstrap-Secret does not match the server configuration.',
      diagnostic: {
        reason: 'invalid_bootstrap_secret',
        headerPresent: true,
        lengthMatches: configured.length === provided.length,
        configuredWrappedInQuotes: isWrappedInQuotes(configured),
        providedWrappedInQuotes: isWrappedInQuotes(provided)
      }
    };
  }

  return { ok: true };
}

function assertLockAllowsInitialization(lockData, nowMs) {
  if (!lockData) return;
  if (lockData.initialized === true) {
    throw createHttpError(
      'already_initialized',
      'The first Super Admin has already been initialized. Repeated initialization is not allowed.',
      409
    );
  }
  if (lockData.disabled === true) {
    throw createHttpError(
      'bootstrap_disabled',
      'First Super Admin initialization has been permanently disabled.',
      403
    );
  }
  if (
    lockData.status === 'in_progress' &&
    typeof lockData.startedAtMs === 'number' &&
    nowMs - lockData.startedAtMs < IN_PROGRESS_LOCK_TTL_MS
  ) {
    throw createHttpError(
      'initialization_in_progress',
      'First Super Admin initialization is already in progress. Please wait and check the result.',
      409
    );
  }
}

async function claimBootstrapLock({ db, targetEmail, actorUid, serverTs, nowMs }) {
  const lockRef = getLockRef(db);
  const pendingPayload = {
    status: 'in_progress',
    initialized: false,
    disabled: false,
    targetEmail,
    actorUid: String(actorUid).slice(0, 128),
    startedAt: serverTs,
    startedAtMs: nowMs,
    updatedAt: serverTs
  };

  if (typeof db.runTransaction === 'function') {
    await db.runTransaction(async (tx) => {
      const snap = await tx.get(lockRef);
      if (snap && snap.exists) {
        assertLockAllowsInitialization(snap.data() || {}, nowMs);
      }
      tx.set(lockRef, pendingPayload, { merge: true });
    });
    return;
  }

  const snap = await lockRef.get();
  if (snap && snap.exists) {
    assertLockAllowsInitialization(snap.data() || {}, nowMs);
  }
  await lockRef.set(pendingPayload, { merge: true });
}

async function releaseBootstrapLockOnFailure({ db, errorCode, serverTs, nowMs }) {
  try {
    await getLockRef(db).set(
      {
        status: 'failed',
        initialized: false,
        disabled: false,
        lastErrorCode: String(errorCode || 'unknown').slice(0, 80),
        failedAt: serverTs,
        failedAtMs: nowMs,
        updatedAt: serverTs
      },
      { merge: true }
    );
  } catch (releaseErr) {
    console.error(`[AdminInit] Failed to release pending lock (code=${releaseErr?.code || 'unknown'})`);
  }
}

async function finalizeBootstrapLock({
  db,
  targetEmail,
  targetUid,
  actorUid,
  actorEmail,
  serverTs,
  nowMs,
  reason = 'first_super_admin_initialized'
}) {
  await getLockRef(db).set(
    {
      status: 'completed',
      initialized: true,
      disabled: true,
      targetEmail,
      targetUid,
      initializedByUid: String(actorUid).slice(0, 128),
      initializedByEmail: String(actorEmail).slice(0, 160),
      initializedAt: serverTs,
      initializedAtMs: nowMs,
      disabledAt: serverTs,
      disabledAtMs: nowMs,
      disabledReason: reason,
      updatedAt: serverTs
    },
    { merge: true }
  );
}

async function disableFirstSuperAdminInitialization({
  db,
  FieldValue = null,
  actorUid = 'server_admin',
  actorEmail = 'admin-bootstrap',
  reason = 'manually_disabled',
  nowMs = Date.now()
}) {
  const serverTs = FieldValue ? FieldValue.serverTimestamp() : new Date(nowMs);
  const existing = await readBootstrapLock(db);
  const alreadyDisabled = existing.disabled === true;

  await getLockRef(db).set(
    {
      status: existing.initialized ? 'completed' : 'disabled',
      initialized: existing.initialized,
      disabled: true,
      disabledByUid: String(actorUid).slice(0, 128),
      disabledByEmail: String(actorEmail).slice(0, 160),
      disabledAt: serverTs,
      disabledAtMs: nowMs,
      disabledReason: String(reason).slice(0, 120),
      updatedAt: serverTs
    },
    { merge: true }
  );

  if (!alreadyDisabled) {
    await db.collection('auditLogs').add({
      actorUid: String(actorUid).slice(0, 128),
      actorEmail: String(actorEmail).slice(0, 160),
      action: 'ADMIN_BOOTSTRAP_DISABLED',
      target: `${BOOTSTRAP_LOCK_COLLECTION}/${BOOTSTRAP_LOCK_DOC_ID}`,
      summary: 'Permanently disabled the first Super Admin initialization endpoint.',
      createdAt: serverTs
    });
  }

  return {
    ok: true,
    disabled: true,
    initialized: existing.initialized,
    alreadyDisabled,
    message: alreadyDisabled
      ? 'First Super Admin initialization was already permanently disabled.'
      : 'First Super Admin initialization has been permanently disabled. Also set ADMIN_BOOTSTRAP_DISABLED=true and remove ADMIN_BOOTSTRAP_SECRET in Vercel.'
  };
}

async function promoteExistingSuperAdmin({
  auth,
  db,
  FieldValue = null,
  email = ALLOWED_BOOTSTRAP_ADMIN_EMAIL,
  actorUid = 'server_bootstrap',
  actorEmail = 'admin-bootstrap',
  forcePasswordChange = false,
  oneTimeOnly = false,
  nowMs = Date.now()
}) {
  const targetEmail = normalizeEmail(email);
  if (targetEmail !== ALLOWED_BOOTSTRAP_ADMIN_EMAIL) {
    throw createHttpError(
      'forbidden_target_email',
      'This initialization endpoint only supports the designated administrator account.',
      403
    );
  }

  const serverTs = FieldValue ? FieldValue.serverTimestamp() : new Date(nowMs);

  // Fast-fail before lookup when one-time lock is already completed or disabled
  if (oneTimeOnly) {
    const existingLock = await readBootstrapLock(db);
    if (existingLock.exists) {
      assertLockAllowsInitialization(existingLock.data, nowMs);
    }
  }

  let user;
  try {
    user = await auth.getUserByEmail(targetEmail);
  } catch (lookupErr) {
    const code = String(lookupErr?.code || '').toLowerCase();
    if (code.includes('user-not-found')) {
      throw createHttpError(
        'admin_user_not_found',
        `Existing Firebase Auth account not found for ${targetEmail}.`,
        404
      );
    }
    throw lookupErr;
  }

  const existingClaims =
    user.customClaims && typeof user.customClaims === 'object' ? { ...user.customClaims } : {};
  const alreadySuperAdmin = isSuperAdminClaimSet(existingClaims);

  if (oneTimeOnly && alreadySuperAdmin) {
    await finalizeBootstrapLock({
      db,
      targetEmail,
      targetUid: user.uid,
      actorUid,
      actorEmail,
      serverTs,
      nowMs,
      reason: 'target_already_superadmin'
    });
    throw createHttpError(
      'already_initialized',
      'The designated administrator account is already initialized as SUPER ADMIN. Repeated initialization is not allowed.',
      409
    );
  }

  if (oneTimeOnly) {
    await claimBootstrapLock({ db, targetEmail, actorUid, serverTs, nowMs });
  }

  const nextClaims = {
    ...existingClaims,
    admin: true,
    superAdmin: true,
    role: 'superadmin'
  };
  if (forcePasswordChange) {
    nextClaims.mustChangePassword = true;
  }

  const preservedClaimKeys = Object.keys(existingClaims).filter(
    (k) => k !== 'admin' && k !== 'superAdmin' && k !== 'role' && (!forcePasswordChange || k !== 'mustChangePassword')
  );

  try {
    await auth.setCustomUserClaims(user.uid, nextClaims);
  } catch (claimErr) {
    if (oneTimeOnly) {
      await releaseBootstrapLockOnFailure({
        db,
        errorCode: claimErr?.code || claimErr?.name || 'set_claims_failed',
        serverTs,
        nowMs
      });
    }
    throw claimErr;
  }

  // Sync server-protected root users/{uid} document (owner read-only, zero client writes)
  await db.collection('users').doc(user.uid).set(
    {
      admin: true,
      role: 'superadmin',
      updatedAt: serverTs
    },
    { merge: true }
  );

  // Sync non-sensitive userDirectory/{uid} role display metadata without wiping existing fields
  const dirRef = db.collection('userDirectory').doc(user.uid);
  const existingDir = await dirRef.get();
  const dirData = existingDir.exists ? existingDir.data() || {} : {};
  const dirPatch = {
    userId: user.uid,
    displayName: dirData.displayName || user.displayName || 'PrasaTek Administrator',
    email: user.email || targetEmail,
    emailVerified: Boolean(user.emailVerified),
    baseCurrency: dirData.baseCurrency || 'LKR',
    accountStatus: dirData.accountStatus || 'active',
    roleNote: 'Super Admin',
    lastSeenAt: serverTs,
    updatedAt: serverTs
  };
  if (!existingDir.exists || !dirData.createdAt) {
    dirPatch.createdAt = serverTs;
  }
  await dirRef.set(dirPatch, { merge: true });

  // Permanently lock the one-time initialization state after successful promotion
  if (oneTimeOnly) {
    await finalizeBootstrapLock({
      db,
      targetEmail,
      targetUid: user.uid,
      actorUid,
      actorEmail,
      serverTs,
      nowMs
    });
  }

  // Append immutable audit trail
  await db.collection('auditLogs').add({
    actorUid: String(actorUid).slice(0, 128),
    actorEmail: String(actorEmail).slice(0, 160),
    action: oneTimeOnly ? 'ADMIN_BOOTSTRAP_INITIALIZED' : 'ADMIN_ROLE_GRANT',
    target: user.uid,
    summary: `Initialized existing account ${targetEmail} as SUPER ADMIN ({ admin: true, superAdmin: true, role: "superadmin" }) preserving ${preservedClaimKeys.length} existing claim(s).`,
    createdAt: serverTs
  });

  console.info(
    `[AdminPromotion] ${oneTimeOnly ? 'Initialized' : 'Promoted'} existing UID=${user.uid.slice(0, 8)}… (${targetEmail}) to superadmin (alreadySuperAdmin=${alreadySuperAdmin}, preservedClaims=${preservedClaimKeys.length}, oneTimeOnly=${oneTimeOnly})`
  );

  return {
    ok: true,
    uid: user.uid,
    email: user.email || targetEmail,
    admin: true,
    superAdmin: true,
    role: 'superadmin',
    alreadySuperAdmin,
    initialized: true,
    oneTimeLockActive: Boolean(oneTimeOnly),
    preservedClaimKeys,
    mustRefreshToken: true,
    disableInstructions: oneTimeOnly
      ? 'This endpoint is now locked against repeated use. To disable it permanently at the hosting layer as well, set ADMIN_BOOTSTRAP_DISABLED=true and remove ADMIN_BOOTSTRAP_SECRET in Vercel Environment Variables, then redeploy.'
      : undefined,
    message: `Account ${targetEmail} initialized as SUPER ADMIN. Sign out and back in (or refresh role) to load the updated claims.`
  };
}

module.exports = {
  ALLOWED_BOOTSTRAP_ADMIN_EMAIL,
  MIN_BOOTSTRAP_SECRET_LENGTH,
  BOOTSTRAP_LOCK_COLLECTION,
  BOOTSTRAP_LOCK_DOC_ID,
  isInitializationEnvDisabled,
  isSuperAdminClaimSet,
  readBootstrapLock,
  verifyBootstrapSecret,
  disableFirstSuperAdminInitialization,
  promoteExistingSuperAdmin
};
