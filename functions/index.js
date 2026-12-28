/**
 * PrasaTek SpendFlow — Privileged Server-Side Admin Cloud Functions (v2)
 *
 * All callable functions verify:
 *   1. Valid Firebase Auth session (request.auth != null)
 *   2. Signed JWT custom claim (admin === true || superAdmin === true || role === 'super_admin')
 *      (except completeFirstLoginPasswordChange, which only clears the caller's own flag)
 *
 * Zero unrestricted access to users' private financial records, raw SMS, or OTP codes.
 * Zero hardcoded credentials or secrets.
 */

const { onCall, HttpsError } = require('firebase-functions/v2/https');
const { initializeApp } = require('firebase-admin/app');
const { getAuth } = require('firebase-admin/auth');
const { getFirestore, FieldValue } = require('firebase-admin/firestore');

initializeApp();

const DATABASE_ID =
  process.env.FIRESTORE_DATABASE_ID ||
  'ai-studio-android-spendwis-faf74635-fc58-4c98-ab7b-446c75b101a1';

function getDb() {
  return getFirestore(DATABASE_ID);
}

function hasAdminTokenClaim(token) {
  return (
    token?.admin === true ||
    token?.superAdmin === true ||
    token?.role === 'super_admin' ||
    token?.role === 'superadmin'
  );
}

async function assertAdmin(request) {
  if (!request.auth) {
    throw new HttpsError('unauthenticated', 'Authentication is required.');
  }
  const token = request.auth.token || {};
  if (hasAdminTokenClaim(token)) {
    return request.auth;
  }
  // Fallback bridge for existing server-managed users/{uid} admin record (never client-writable)
  const userDoc = await getDb().collection('users').doc(request.auth.uid).get();
  const data = userDoc.exists ? userDoc.data() : null;
  if (data && data.admin === true && (data.role === 'superadmin' || data.role === 'super_admin')) {
    return request.auth;
  }
  throw new HttpsError('permission-denied', 'Administrator authorization is required.');
}

function cleanString(value, maxLen) {
  return String(value ?? '').trim().slice(0, maxLen);
}

async function appendAuditLog(actor, action, target, summary) {
  await getDb().collection('auditLogs').add({
    actorUid: actor.uid,
    ...(actor.token?.email ? { actorEmail: cleanString(actor.token.email, 160) } : {}),
    action: cleanString(action, 64),
    target: cleanString(target, 160),
    summary: cleanString(summary, 400),
    createdAt: FieldValue.serverTimestamp()
  });
}

/**
 * Assigns or revokes admin custom claims for a target user UID and invalidates their refresh tokens.
 */
exports.setUserRole = onCall(async (request) => {
  const actor = await assertAdmin(request);
  const targetUid = cleanString(request.data?.targetUid, 128);
  const makeAdmin = Boolean(request.data?.isAdmin);

  if (!targetUid) {
    throw new HttpsError('invalid-argument', 'targetUid is required.');
  }
  if (targetUid === actor.uid && !makeAdmin) {
    throw new HttpsError('failed-precondition', 'You cannot revoke your own administrator role.');
  }

  const auth = getAuth();
  const nextClaims = makeAdmin
    ? { admin: true, superAdmin: true, role: 'superadmin' }
    : { admin: false, superAdmin: false, role: 'user' };

  await auth.setCustomUserClaims(targetUid, nextClaims);
  await auth.revokeRefreshTokens(targetUid);
  await getDb().collection('users').doc(targetUid).set(
    {
      admin: makeAdmin,
      role: makeAdmin ? 'superadmin' : 'user',
      updatedAt: FieldValue.serverTimestamp()
    },
    { merge: true }
  );
  await getDb().collection('userDirectory').doc(targetUid).set(
    {
      roleNote: makeAdmin ? 'Super Admin' : 'User',
      updatedAt: FieldValue.serverTimestamp()
    },
    { merge: true }
  );
  await appendAuditLog(
    actor,
    makeAdmin ? 'ADMIN_ROLE_GRANT' : 'ADMIN_ROLE_REVOKE',
    targetUid,
    `${makeAdmin ? 'Granted' : 'Revoked'} admin custom claim via Cloud Function`
  );
  return { ok: true, targetUid, isAdmin: makeAdmin };
});

/**
 * Suspends or reactivates a user account in both Firebase Auth (disabled flag + token revoke)
 * and the non-sensitive userDirectory metadata collection.
 */
exports.updateUserAccountStatus = onCall(async (request) => {
  const actor = await assertAdmin(request);
  const targetUid = cleanString(request.data?.targetUid, 128);
  const nextStatus = request.data?.status === 'suspended' ? 'suspended' : 'active';
  const reason = cleanString(request.data?.reason, 240);

  if (!targetUid) {
    throw new HttpsError('invalid-argument', 'targetUid is required.');
  }
  if (targetUid === actor.uid && nextStatus === 'suspended') {
    throw new HttpsError('failed-precondition', 'You cannot suspend your own administrator account.');
  }

  const auth = getAuth();
  await auth.updateUser(targetUid, { disabled: nextStatus === 'suspended' });
  if (nextStatus === 'suspended') {
    await auth.revokeRefreshTokens(targetUid);
  }
  await getDb().collection('userDirectory').doc(targetUid).set(
    {
      accountStatus: nextStatus,
      suspendedReason: nextStatus === 'suspended' ? (reason || 'Suspended by administrator') : '',
      updatedAt: FieldValue.serverTimestamp()
    },
    { merge: true }
  );
  await appendAuditLog(
    actor,
    nextStatus === 'suspended' ? 'USER_SUSPEND' : 'USER_REACTIVATE',
    targetUid,
    `${nextStatus === 'suspended' ? 'Suspended' : 'Reactivated'} account (auth disabled=${nextStatus === 'suspended'})`
  );
  return { ok: true, targetUid, accountStatus: nextStatus };
});

/**
 * Revokes active Firebase Auth refresh tokens for a user so they must re-authenticate.
 */
exports.revokeUserSessions = onCall(async (request) => {
  const actor = await assertAdmin(request);
  const targetUid = cleanString(request.data?.targetUid, 128);
  if (!targetUid) {
    throw new HttpsError('invalid-argument', 'targetUid is required.');
  }
  await getAuth().revokeRefreshTokens(targetUid);
  await appendAuditLog(actor, 'SESSION_REVOKE', targetUid, 'Revoked active refresh tokens');
  return { ok: true, targetUid };
});

/**
 * Generates a one-time password reset link for secure delivery to the target user.
 */
exports.generatePasswordReset = onCall(async (request) => {
  const actor = await assertAdmin(request);
  const email = cleanString(request.data?.email, 160).toLowerCase();
  if (!email || !email.includes('@')) {
    throw new HttpsError('invalid-argument', 'A valid user email is required.');
  }
  const resetLink = await getAuth().generatePasswordResetLink(email);
  await appendAuditLog(actor, 'PASSWORD_RESET_LINK', email, 'Generated password reset instructions link');
  return { ok: true, email, resetLink };
});

/**
 * Called by an authenticated user immediately after updating their temporary bootstrap password.
 * Clears only the caller's own mustChangePassword custom claim and directory flag.
 */
exports.completeFirstLoginPasswordChange = onCall(async (request) => {
  if (!request.auth) {
    throw new HttpsError('unauthenticated', 'Authentication is required.');
  }
  const uid = request.auth.uid;
  const auth = getAuth();
  const user = await auth.getUser(uid);
  const existingClaims = user.customClaims || {};
  await auth.setCustomUserClaims(uid, {
    ...existingClaims,
    mustChangePassword: false
  });
  await getDb().collection('userDirectory').doc(uid).set(
    {
      mustChangePassword: false,
      updatedAt: FieldValue.serverTimestamp()
    },
    { merge: true }
  );
  if (hasAdminTokenClaim(existingClaims)) {
    await appendAuditLog(request.auth, 'ADMIN_PASSWORD_CHANGED', uid, 'Completed forced first-login password change');
  }
  return { ok: true };
});

/**
 * Returns aggregated non-sensitive counts only (never private financial records).
 */
exports.getAdminDashboardStats = onCall(async (request) => {
  await assertAdmin(request);
  const db = getDb();
  const [dirSnap, annSnap, auditSnap] = await Promise.all([
    db.collection('userDirectory').get(),
    db.collection('adminAnnouncements').get(),
    db.collection('auditLogs').get()
  ]);
  const users = dirSnap.docs.map((d) => d.data());
  return {
    totalUsers: users.length,
    activeUsers: users.filter((u) => u.accountStatus !== 'suspended').length,
    suspendedUsers: users.filter((u) => u.accountStatus === 'suspended').length,
    mustChangePasswordCount: users.filter((u) => u.mustChangePassword === true).length,
    totalAnnouncements: annSnap.size,
    totalAuditLogs: auditSnap.size
  };
});
