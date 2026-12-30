/**
 * Reusable server-side Super Admin promotion helper (CommonJS, Node 20+).
 *
 * Security invariants:
 * - Strictly targets the existing account for admin@prasatek.lk (never creates duplicates).
 * - Preserves unrelated existing Firebase Auth custom claims.
 * - Sets { admin: true, superAdmin: true, role: "superadmin" } via Firebase Admin SDK.
 * - Syncs server-protected users/{uid} and userDirectory/{uid} role display metadata.
 * - Requires a high-entropy ADMIN_BOOTSTRAP_SECRET (24+ chars) verified via timingSafeEqual
 *   for one-time HTTP bootstrap. Disabled (503) when the secret is unset.
 * - Never exposes credentials, private keys, or tokens.
 */

const crypto = require('node:crypto');

const ALLOWED_BOOTSTRAP_ADMIN_EMAIL = 'admin@prasatek.lk';
const MIN_BOOTSTRAP_SECRET_LENGTH = 24;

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

function verifyBootstrapSecret(providedSecret, env = process.env) {
  const rawConfigured = env.ADMIN_BOOTSTRAP_SECRET;
  const configured = typeof rawConfigured === 'string' ? rawConfigured.trim() : '';

  if (!configured) {
    return {
      ok: false,
      statusCode: 503,
      error: 'bootstrap_secret_missing',
      message: 'One-time admin promotion endpoint is disabled because ADMIN_BOOTSTRAP_SECRET is not configured on the server.',
      diagnostic: { reason: 'bootstrap_secret_missing' }
    };
  }

  if (configured.length < MIN_BOOTSTRAP_SECRET_LENGTH) {
    return {
      ok: false,
      statusCode: 503,
      error: 'bootstrap_secret_too_short',
      message: `One-time admin promotion endpoint is disabled because ADMIN_BOOTSTRAP_SECRET must be at least ${MIN_BOOTSTRAP_SECRET_LENGTH} characters.`,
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

async function promoteExistingSuperAdmin({
  auth,
  db,
  FieldValue = null,
  email = ALLOWED_BOOTSTRAP_ADMIN_EMAIL,
  actorUid = 'server_bootstrap',
  actorEmail = 'admin-bootstrap',
  forcePasswordChange = false,
  nowMs = Date.now()
}) {
  const targetEmail = normalizeEmail(email);
  if (targetEmail !== ALLOWED_BOOTSTRAP_ADMIN_EMAIL) {
    const err = new Error('This promotion endpoint only supports the designated administrator account.');
    err.code = 'forbidden_target_email';
    err.statusCode = 403;
    throw err;
  }

  let user;
  try {
    user = await auth.getUserByEmail(targetEmail);
  } catch (lookupErr) {
    const code = String(lookupErr?.code || '').toLowerCase();
    if (code.includes('user-not-found')) {
      const err = new Error(`Existing Firebase Auth account not found for ${targetEmail}.`);
      err.code = 'admin_user_not_found';
      err.statusCode = 404;
      throw err;
    }
    throw lookupErr;
  }

  const existingClaims =
    user.customClaims && typeof user.customClaims === 'object' ? { ...user.customClaims } : {};
  const alreadySuperAdmin =
    existingClaims.admin === true &&
    existingClaims.superAdmin === true &&
    existingClaims.role === 'superadmin';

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

  await auth.setCustomUserClaims(user.uid, nextClaims);

  const serverTs = FieldValue ? FieldValue.serverTimestamp() : new Date(nowMs);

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

  // Append immutable audit trail
  await db.collection('auditLogs').add({
    actorUid: String(actorUid).slice(0, 128),
    actorEmail: String(actorEmail).slice(0, 160),
    action: 'ADMIN_ROLE_GRANT',
    target: user.uid,
    summary: `Promoted existing account ${targetEmail} to SUPER ADMIN ({ admin: true, superAdmin: true, role: "superadmin" }) preserving ${preservedClaimKeys.length} existing claim(s).`,
    createdAt: serverTs
  });

  console.info(
    `[AdminPromotion] Promoted existing UID=${user.uid.slice(0, 8)}… (${targetEmail}) to superadmin (alreadySuperAdmin=${alreadySuperAdmin}, preservedClaims=${preservedClaimKeys.length})`
  );

  return {
    ok: true,
    uid: user.uid,
    email: user.email || targetEmail,
    admin: true,
    superAdmin: true,
    role: 'superadmin',
    alreadySuperAdmin,
    preservedClaimKeys,
    mustRefreshToken: true,
    message: `Account ${targetEmail} promoted to SUPER ADMIN. Sign out and back in (or refresh role) to load the updated claims.`
  };
}

module.exports = {
  ALLOWED_BOOTSTRAP_ADMIN_EMAIL,
  MIN_BOOTSTRAP_SECRET_LENGTH,
  verifyBootstrapSecret,
  promoteExistingSuperAdmin
};
