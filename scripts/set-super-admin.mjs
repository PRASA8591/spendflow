/**
 * PrasaTek SpendFlow — Server-Side Super Admin Bootstrap & Custom Claim CLI
 *
 * Assigns or revokes Firebase Auth JWT custom claims:
 *   { admin: true, role: "super_admin", superAdmin: true, mustChangePassword: true }
 * using the Firebase Admin SDK (NEVER embed credentials in Android, Web JS, or Git).
 *
 * Prerequisites (in a trusted admin/server shell):
 *   npm install firebase-admin
 *   export GOOGLE_APPLICATION_CREDENTIALS=/path/to/serviceAccountKey.json
 *
 * Bootstrap default initial admin (admin@prasatek.lk) with optional temporary password from env:
 *   ADMIN_TEMP_PASSWORD="<strong-one-time-password>" node scripts/set-super-admin.mjs admin@prasatek.lk --bootstrap
 *
 * Or create/upgrade admin@prasatek.lk and print a secure password-reset link (no password passed at all):
 *   node scripts/set-super-admin.mjs admin@prasatek.lk --bootstrap
 *
 * Revoke admin role:
 *   node scripts/set-super-admin.mjs admin@prasatek.lk --revoke
 */

import { createRequire } from 'node:module';
import process from 'node:process';

const require = createRequire(import.meta.url);
const { getFirebaseAdmin, EXPECTED_PROJECT_ID } = require('../api/_lib/firebaseAdmin');

const DEFAULT_ADMIN_EMAIL = 'admin@prasatek.lk';

const args = process.argv.slice(2);
const revoke = args.includes('--revoke');
const bootstrap = args.includes('--bootstrap');
const forcePasswordChange = args.includes('--force-password-change');
const keepPassword = args.includes('--no-force-password-change');
const emailArg = args.find((a) => !a.startsWith('--'));
const email = (emailArg || DEFAULT_ADMIN_EMAIL).trim().toLowerCase();

if (!email || !email.includes('@')) {
  console.error('Usage: node scripts/set-super-admin.mjs [admin-email] [--bootstrap] [--revoke] [--force-password-change]');
  process.exit(1);
}

const hasAnyCreds = Boolean(
  process.env.FIREBASE_SERVICE_ACCOUNT_JSON ||
    (process.env.FIREBASE_CLIENT_EMAIL && process.env.FIREBASE_PRIVATE_KEY) ||
    process.env.GOOGLE_APPLICATION_CREDENTIALS
);
if (!hasAnyCreds) {
  console.error('Missing Firebase Admin credentials.');
  console.error('Set FIREBASE_SERVICE_ACCOUNT_JSON, OR (FIREBASE_PROJECT_ID + FIREBASE_CLIENT_EMAIL + FIREBASE_PRIVATE_KEY), OR GOOGLE_APPLICATION_CREDENTIALS.');
  process.exit(1);
}

const { auth, db, FieldValue } = getFirebaseAdmin({ env: process.env });

let createdNewUser = false;
async function getOrCreateAdminUser() {
  try {
    return await auth.getUserByEmail(email);
  } catch (err) {
    if (!bootstrap || err?.code !== 'auth/user-not-found') {
      throw err;
    }
    const tempPassword = process.env.ADMIN_TEMP_PASSWORD;
    if (tempPassword && tempPassword.length < 10) {
      throw new Error('ADMIN_TEMP_PASSWORD must be at least 10 characters when provided.');
    }
    const markVerified = args.includes('--mark-verified');
    const created = await auth.createUser({
      email,
      emailVerified: markVerified,
      displayName: 'PrasaTek Administrator',
      ...(tempPassword ? { password: tempPassword } : {})
    });
    createdNewUser = true;
    console.log(`Created Firebase Auth user for ${email} (UID: ${created.uid}, emailVerified=${markVerified}).`);
    return created;
  }
}

const user = await getOrCreateAdminUser();
const existingClaims = user.customClaims && typeof user.customClaims === 'object' ? { ...user.customClaims } : {};

if (revoke) {
  const nextClaims = {
    ...existingClaims,
    admin: false,
    superAdmin: false,
    role: 'user',
    mustChangePassword: false
  };
  await auth.setCustomUserClaims(user.uid, nextClaims);
  await auth.revokeRefreshTokens(user.uid);
  await db.collection('users').doc(user.uid).set({
    admin: false,
    role: 'user',
    updatedAt: FieldValue.serverTimestamp()
  }, { merge: true });
  await db.collection('userDirectory').doc(user.uid).set({
    userId: user.uid,
    roleNote: 'Revoked Admin',
    mustChangePassword: false,
    updatedAt: FieldValue.serverTimestamp()
  }, { merge: true });
  await db.collection('auditLogs').add({
    actorUid: 'cli_admin_sdk',
    actorEmail: 'server-bootstrap',
    action: 'ADMIN_ROLE_REVOKE',
    target: user.uid,
    summary: `Revoked administrator custom claim for ${email}`,
    createdAt: FieldValue.serverTimestamp()
  });
  console.log(`Revoked admin claims for ${user.email} (UID: ${user.uid}) and invalidated refresh tokens.`);
} else {
  const mustChangePassword = forcePasswordChange ? true : (createdNewUser && !keepPassword);
  const nextClaims = {
    ...existingClaims,
    admin: true,
    superAdmin: true,
    role: 'superadmin',
    ...(mustChangePassword ? { mustChangePassword: true } : {})
  };
  await auth.setCustomUserClaims(user.uid, nextClaims);
  if (createdNewUser) {
    await auth.revokeRefreshTokens(user.uid);
  }

  await db.collection('users').doc(user.uid).set({
    admin: true,
    role: 'superadmin',
    updatedAt: FieldValue.serverTimestamp()
  }, { merge: true });

  const dirRef = db.collection('userDirectory').doc(user.uid);
  const existingDir = await dirRef.get();
  const prevDir = existingDir.exists ? existingDir.data() || {} : {};
  const basePayload = {
    userId: user.uid,
    displayName: prevDir.displayName || user.displayName || 'PrasaTek Administrator',
    email: user.email || email,
    emailVerified: Boolean(user.emailVerified),
    baseCurrency: prevDir.baseCurrency || 'LKR',
    accountStatus: prevDir.accountStatus || 'active',
    roleNote: 'Super Admin',
    ...(mustChangePassword ? { mustChangePassword: true } : {}),
    lastSeenAt: FieldValue.serverTimestamp(),
    updatedAt: FieldValue.serverTimestamp()
  };
  if (!existingDir.exists || !prevDir.createdAt) {
    basePayload.createdAt = FieldValue.serverTimestamp();
  }
  await dirRef.set(basePayload, { merge: true });

  await db.collection('auditLogs').add({
    actorUid: 'cli_admin_sdk',
    actorEmail: 'server-bootstrap',
    action: 'ADMIN_ROLE_GRANT',
    target: user.uid,
    summary: `Assigned { admin: true, superAdmin: true, role: "superadmin" } to ${email} on project ${EXPECTED_PROJECT_ID}`,
    createdAt: FieldValue.serverTimestamp()
  });

  console.log(`Granted SUPER ADMIN claims to ${user.email} (UID: ${user.uid}).`);
  console.log(`mustChangePassword=${mustChangePassword}. Existing unrelated custom claims preserved.`);
  console.log('Ask the user to click "Re-verify Role" (or sign out and back in) to load the refreshed ID token.');

  if (bootstrap && createdNewUser && !process.env.ADMIN_TEMP_PASSWORD) {
    const resetLink = await auth.generatePasswordResetLink(email);
    console.log('Generated one-time password setup link (deliver securely to the admin, do not commit):');
    console.log(resetLink);
  }
}
