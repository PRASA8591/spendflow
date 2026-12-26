/**
 * PrasaTek SpendFlow — Server-Side Super Admin Custom Claim CLI
 *
 * Sets or revokes the Firebase Auth JWT custom claims `{ role: 'super_admin', superAdmin: true }`
 * for a target user email using the Firebase Admin SDK (NEVER run in browser code).
 *
 * Prerequisites:
 *   npm install firebase-admin  (in a trusted admin/server folder)
 *   export GOOGLE_APPLICATION_CREDENTIALS=/path/to/serviceAccountKey.json
 *
 * Usage:
 *   node scripts/set-super-admin.mjs punsaraprasanna@gmail.com
 *   node scripts/set-super-admin.mjs punsaraprasanna@gmail.com --revoke
 */

import process from 'node:process';

const args = process.argv.slice(2);
const revoke = args.includes('--revoke');
const email = args.find((a) => !a.startsWith('--'));

if (!email || !email.includes('@')) {
  console.error('Usage: node scripts/set-super-admin.mjs <user-email> [--revoke]');
  process.exit(1);
}

if (!process.env.GOOGLE_APPLICATION_CREDENTIALS) {
  console.error('Missing GOOGLE_APPLICATION_CREDENTIALS environment variable.');
  console.error('Set it to your Firebase Admin service account JSON path (never commit that file).');
  process.exit(1);
}

const { initializeApp, applicationDefault } = await import('firebase-admin/app');
const { getAuth } = await import('firebase-admin/auth');

initializeApp({
  credential: applicationDefault(),
  projectId: process.env.FIREBASE_PROJECT_ID || 'spendwise-63ade'
});

const auth = getAuth();
const user = await auth.getUserByEmail(email.trim());

if (revoke) {
  await auth.setCustomUserClaims(user.uid, { role: 'user', superAdmin: false });
  await auth.revokeRefreshTokens(user.uid);
  console.log(`Revoked Super Admin claim for ${user.email} (UID: ${user.uid}).`);
} else {
  await auth.setCustomUserClaims(user.uid, { role: 'super_admin', superAdmin: true });
  await auth.revokeRefreshTokens(user.uid);
  console.log(`Granted Super Admin claim ({ role: "super_admin", superAdmin: true }) to ${user.email} (UID: ${user.uid}).`);
  console.log('The user should sign out and sign in again (or click "Re-verify Claim") to load the refreshed token.');
}
