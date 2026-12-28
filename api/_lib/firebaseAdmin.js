/**
 * Shared Firebase Admin SDK initialization (CommonJS, Node 20+).
 * Uses firebase-admin directly — zero jwks-rsa or jose dependencies (no ERR_REQUIRE_ESM).
 *
 * Supported credential environment variables (server-side only):
 *  - FIREBASE_SERVICE_ACCOUNT_JSON (full JSON string)
 *  - FIREBASE_PROJECT_ID + FIREBASE_CLIENT_EMAIL + FIREBASE_PRIVATE_KEY
 *  - Application Default Credentials (GCP / Cloud Functions)
 */

const DATABASE_ID =
  process.env.FIRESTORE_DATABASE_ID ||
  'ai-studio-android-spendwis-faf74635-fc58-4c98-ab7b-446c75b101a1';

const DEFAULT_PROJECT_ID = process.env.FIREBASE_PROJECT_ID || 'spendwise-63ade';

let cachedApp = null;
let cachedAuth = null;
let cachedDb = null;
let cachedFieldValue = null;

function parseServiceAccountFromEnv() {
  const rawJson = process.env.FIREBASE_SERVICE_ACCOUNT_JSON;
  if (rawJson && rawJson.trim()) {
    const parsed = JSON.parse(rawJson);
    if (parsed.private_key && typeof parsed.private_key === 'string') {
      parsed.private_key = parsed.private_key.replace(/\\n/g, '\n');
    }
    return parsed;
  }
  const clientEmail = process.env.FIREBASE_CLIENT_EMAIL;
  const privateKey = process.env.FIREBASE_PRIVATE_KEY;
  if (clientEmail && privateKey) {
    return {
      projectId: DEFAULT_PROJECT_ID,
      clientEmail: clientEmail.trim(),
      privateKey: privateKey.replace(/\\n/g, '\n')
    };
  }
  return null;
}

function getFirebaseAdmin() {
  if (cachedApp && cachedAuth && cachedDb && cachedFieldValue) {
    return { app: cachedApp, auth: cachedAuth, db: cachedDb, FieldValue: cachedFieldValue };
  }

  const { initializeApp, getApps, cert, applicationDefault } = require('firebase-admin/app');
  const { getAuth } = require('firebase-admin/auth');
  const { getFirestore, FieldValue } = require('firebase-admin/firestore');

  const existingApps = getApps();
  if (existingApps.length > 0) {
    cachedApp = existingApps[0];
  } else {
    const serviceAccount = parseServiceAccountFromEnv();
    if (serviceAccount) {
      cachedApp = initializeApp({
        credential: cert(serviceAccount),
        projectId: serviceAccount.projectId || serviceAccount.project_id || DEFAULT_PROJECT_ID
      });
    } else {
      cachedApp = initializeApp({
        credential: applicationDefault(),
        projectId: DEFAULT_PROJECT_ID
      });
    }
  }

  cachedAuth = getAuth(cachedApp);
  cachedDb = getFirestore(cachedApp, DATABASE_ID);
  cachedFieldValue = FieldValue;

  return { app: cachedApp, auth: cachedAuth, db: cachedDb, FieldValue: cachedFieldValue };
}

module.exports = {
  DATABASE_ID,
  DEFAULT_PROJECT_ID,
  getFirebaseAdmin
};
