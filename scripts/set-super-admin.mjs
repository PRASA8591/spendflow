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

import process from 'node:process';

const DEFAULT_ADMIN_EMAIL = 'admin@prasatek.lk';
const DATABASE_ID = process.env.FIRESTORE_DATABASE_ID || 'ai-studio-android-spendwis-faf74635-fc58-4c98-ab7b-446c75b101a1';
const PROJECT_ID = process.env.FIREBASE_PROJECT_ID || 'spendwise-63ade';

const args = process.argv.slice(2);
const revoke = args.includes('--revoke');
const bootstrap = args.includes('--bootstrap');
const keepPassword = args.includes('--no-force-password-change');
const emailArg = args.find((a) => !a.startsWith('--'));
const email = (emailArg || DEFAULT_ADMIN_EMAIL).trim().toLowerCase();

if (!email || !email.includes('@')) {
  console.error('Usage: node scripts/set-super-admin.mjs [admin-email] [--bootstrap] [--revoke] [--no-force-password-change]');
  process.exit(1);
}

if (!process.env.GOOGLE_APPLICATION_CREDENTIALS) {
  console.error('Missing GOOGLE_APPLICATION_CREDENTIALS environment variable.');
  console.error('Point it to your Firebase Admin service account JSON file (never commit it to Git).');
  process.exit(1);
}

const { initializeApp, applicationDefault } = await import('firebase-admin/app');
const { getAuth } = await import('firebase-admin/auth');
const { getFirestore, FieldValue } = await import('firebase-admin/firestore');

initializeApp({
  credential: applicationDefault(),
  projectId: PROJECT_ID
});

const auth = getAuth();
const db = getFirestore(DATABASE_ID);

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
    console.log(`Created Firebase Auth user for ${email} (UID: ${created.uid}, emailVerified=${markVerified}).`);
    return created;
  }
}

const user = await getOrCreateAdminUser();

if (revoke) {
  await auth.setCustomUserClaims(user.uid, {
    admin: false,
    superAdmin: false,
    role: 'user',
    mustChangePassword: false
  });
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
  const mustChangePassword = !keepPassword;
  await auth.setCustomUserClaims(user.uid, {
    admin: true,
    superAdmin: true,
    role: 'superadmin',
    mustChangePassword
  });
  await auth.revokeRefreshTokens(user.uid);

  await db.collection('users').doc(user.uid).set({
    admin: true,
    role: 'superadmin',
    updatedAt: FieldValue.serverTimestamp()
  }, { merge: true });

  const dirRef = db.collection('userDirectory').doc(user.uid);
  const existingDir = await dirRef.get();
  const basePayload = {
    userId: user.uid,
    displayName: user.displayName || 'PrasaTek Administrator',
    email: user.email || email,
    baseCurrency: existingDir.exists ? (existingDir.data().baseCurrency || 'LKR') : 'LKR',
    accountStatus: 'active',
    roleNote: 'Super Admin',
    mustChangePassword,
    lastSeenAt: FieldValue.serverTimestamp(),
    updatedAt: FieldValue.serverTimestamp()
  };
  if (!existingDir.exists || !existingDir.data()?.createdAt) {
    basePayload.createdAt = FieldValue.serverTimestamp();
  }
  await dirRef.set(basePayload, { merge: true });

  await db.collection('auditLogs').add({
    actorUid: 'cli_admin_sdk',
    actorEmail: 'server-bootstrap',
    action: 'ADMIN_ROLE_GRANT',
    target: user.uid,
    summary: `Assigned { admin: true, role: "superadmin", mustChangePassword: ${mustChangePassword} } to ${email}`,
    createdAt: FieldValue.serverTimestamp()
  });

  console.log(`Granted admin claims to ${user.email} (UID: ${user.uid}).`);
  console.log(`mustChangePassword=${mustChangePassword}. User must sign in again to load the refreshed JWT.`);

  if (bootstrap && !process.env.ADMIN_TEMP_PASSWORD) {
    const resetLink = await auth.generatePasswordResetLink(email);
    console.log('Generated one-time password setup link (deliver securely to the admin, do not commit):');
    console.log(resetLink);
  }
}
