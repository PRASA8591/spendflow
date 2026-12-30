/**
 * Shared Firebase Admin SDK initialization (CommonJS, Node 20+).
 * Uses firebase-admin directly — zero jwks-rsa or jose dependencies (no ERR_REQUIRE_ESM).
 *
 * Supported credential environment variables (server-side ONLY):
 *  - Option A: FIREBASE_SERVICE_ACCOUNT_JSON (full service account JSON string)
 *  - Option B: FIREBASE_PROJECT_ID + FIREBASE_CLIENT_EMAIL + FIREBASE_PRIVATE_KEY
 *  - GCP-only: Application Default Credentials (ONLY on real GCP runtimes, never on Vercel)
 *
 * Never logs the service account JSON, private key, or tokens.
 */

const EXPECTED_PROJECT_ID = 'spendwise-63ade';
const DATABASE_ID =
  process.env.FIRESTORE_DATABASE_ID ||
  'ai-studio-android-spendwis-faf74635-fc58-4c98-ab7b-446c75b101a1';
const DEFAULT_PROJECT_ID = (process.env.FIREBASE_PROJECT_ID || EXPECTED_PROJECT_ID).trim();

class FirebaseAdminConfigError extends Error {
  constructor(code, message, statusCode = 503) {
    super(message);
    this.name = 'FirebaseAdminConfigError';
    this.code = code;
    this.statusCode = statusCode;
  }
}

let cachedApp = null;
let cachedAuth = null;
let cachedDb = null;
let cachedFieldValue = null;

function stripWrappingQuotes(value) {
  let out = String(value ?? '').trim();
  if (
    out.length >= 2 &&
    ((out.startsWith('"') && out.endsWith('"')) || (out.startsWith("'") && out.endsWith("'")))
  ) {
    out = out.slice(1, -1).trim();
  }
  return out;
}

function normalizePrivateKey(rawKey) {
  if (typeof rawKey !== 'string') return '';
  let key = stripWrappingQuotes(rawKey);
  // Handle double-escaped newlines ("\\n") and single-escaped newlines ("\n") plus CRLF
  key = key.replace(/\\\\n/g, '\n').replace(/\\n/g, '\n').replace(/\r\n/g, '\n').trim();
  return key;
}

function isValidPemPrivateKey(key) {
  return (
    typeof key === 'string' &&
    ((key.includes('-----BEGIN PRIVATE KEY-----') && key.includes('-----END PRIVATE KEY-----')) ||
      (key.includes('-----BEGIN RSA PRIVATE KEY-----') && key.includes('-----END RSA PRIVATE KEY-----')))
  );
}

function validateNormalizedCredentials({ projectId, clientEmail, privateKey }, source) {
  const cleanProjectId = stripWrappingQuotes(projectId);
  const cleanClientEmail = stripWrappingQuotes(clientEmail);
  const cleanPrivateKey = normalizePrivateKey(privateKey);

  const missing = [];
  if (!cleanProjectId) missing.push('project_id');
  if (!cleanClientEmail) missing.push('client_email');
  if (!cleanPrivateKey) missing.push('private_key');

  if (missing.length > 0) {
    console.error(`[FirebaseAdmin] Incomplete credentials from ${source}: missing [${missing.join(', ')}]`);
    throw new FirebaseAdminConfigError(
      'firebase_admin_incomplete_credentials',
      'Email verification service is temporarily unavailable. Please try again later.'
    );
  }

  if (cleanProjectId !== EXPECTED_PROJECT_ID) {
    console.error(
      `[FirebaseAdmin] Project ID mismatch from ${source}: expected ${EXPECTED_PROJECT_ID}, received ${cleanProjectId}`
    );
    throw new FirebaseAdminConfigError(
      'firebase_admin_project_mismatch',
      'Email verification service is temporarily unavailable. Please try again later.'
    );
  }

  if (!cleanClientEmail.includes('@')) {
    console.error(`[FirebaseAdmin] Invalid client_email format from ${source}`);
    throw new FirebaseAdminConfigError(
      'firebase_admin_incomplete_credentials',
      'Email verification service is temporarily unavailable. Please try again later.'
    );
  }

  if (!isValidPemPrivateKey(cleanPrivateKey)) {
    console.error(
      `[FirebaseAdmin] Invalid private_key PEM format from ${source} (missing BEGIN/END PRIVATE KEY markers)`
    );
    throw new FirebaseAdminConfigError(
      'firebase_admin_invalid_private_key',
      'Email verification service is temporarily unavailable. Please try again later.'
    );
  }

  return {
    projectId: cleanProjectId,
    clientEmail: cleanClientEmail,
    privateKey: cleanPrivateKey
  };
}

function parseJsonServiceAccount(rawJson) {
  const trimmed = String(rawJson ?? '').trim();
  let parsed;
  try {
    parsed = JSON.parse(trimmed);
  } catch {
    // Retry once if Vercel value was accidentally wrapped in outer quotes
    const unwrapped = stripWrappingQuotes(trimmed);
    try {
      parsed = JSON.parse(unwrapped);
    } catch {
      console.error('[FirebaseAdmin] FIREBASE_SERVICE_ACCOUNT_JSON is not valid JSON.');
      throw new FirebaseAdminConfigError(
        'firebase_admin_invalid_json',
        'Email verification service is temporarily unavailable. Please try again later.'
      );
    }
  }

  if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
    console.error('[FirebaseAdmin] FIREBASE_SERVICE_ACCOUNT_JSON must be a JSON object.');
    throw new FirebaseAdminConfigError(
      'firebase_admin_invalid_json',
      'Email verification service is temporarily unavailable. Please try again later.'
    );
  }

  return validateNormalizedCredentials(
    {
      projectId: parsed.project_id || parsed.projectId,
      clientEmail: parsed.client_email || parsed.clientEmail,
      privateKey: parsed.private_key || parsed.privateKey
    },
    'FIREBASE_SERVICE_ACCOUNT_JSON'
  );
}

function parseServiceAccountFromEnv(env = process.env) {
  const rawJson = env.FIREBASE_SERVICE_ACCOUNT_JSON;
  if (typeof rawJson === 'string' && rawJson.trim().length > 0) {
    return {
      credentials: parseJsonServiceAccount(rawJson),
      source: 'FIREBASE_SERVICE_ACCOUNT_JSON'
    };
  }

  const rawClientEmail = env.FIREBASE_CLIENT_EMAIL;
  const rawPrivateKey = env.FIREBASE_PRIVATE_KEY;
  const hasEmail = typeof rawClientEmail === 'string' && rawClientEmail.trim().length > 0;
  const hasKey = typeof rawPrivateKey === 'string' && rawPrivateKey.trim().length > 0;

  if (hasEmail || hasKey) {
    const missingVars = [];
    if (!hasEmail) missingVars.push('FIREBASE_CLIENT_EMAIL');
    if (!hasKey) missingVars.push('FIREBASE_PRIVATE_KEY');
    if (missingVars.length > 0) {
      console.error(
        `[FirebaseAdmin] Partial service account env vars detected; missing: ${missingVars.join(', ')}`
      );
      throw new FirebaseAdminConfigError(
        'firebase_admin_incomplete_credentials',
        'Email verification service is temporarily unavailable. Please try again later.'
      );
    }
    const projectId = env.FIREBASE_PROJECT_ID || EXPECTED_PROJECT_ID;
    return {
      credentials: validateNormalizedCredentials(
        {
          projectId,
          clientEmail: rawClientEmail,
          privateKey: rawPrivateKey
        },
        'FIREBASE_CLIENT_EMAIL/FIREBASE_PRIVATE_KEY'
      ),
      source: 'env_vars'
    };
  }

  return null;
}

function isGcpManagedRuntime(env = process.env) {
  if (env.VERCEL || env.VERCEL_ENV) return false;
  return Boolean(
    env.GOOGLE_APPLICATION_CREDENTIALS ||
      env.K_SERVICE ||
      env.FUNCTION_TARGET ||
      env.FUNCTION_NAME ||
      env.GAE_ENV
  );
}

function loadDefaultAdminSdk() {
  const { initializeApp, getApps, cert, applicationDefault } = require('firebase-admin/app');
  const { getAuth } = require('firebase-admin/auth');
  const { getFirestore, FieldValue } = require('firebase-admin/firestore');
  return { initializeApp, getApps, cert, applicationDefault, getAuth, getFirestore, FieldValue };
}

function getFirebaseAdmin({ env = process.env, adminSdk = null } = {}) {
  const useCache = !adminSdk && env === process.env;
  if (useCache && cachedApp && cachedAuth && cachedDb && cachedFieldValue) {
    return { app: cachedApp, auth: cachedAuth, db: cachedDb, FieldValue: cachedFieldValue };
  }

  let preParsed = null;
  if (!adminSdk) {
    preParsed = parseServiceAccountFromEnv(env);
    if (!preParsed && !isGcpManagedRuntime(env)) {
      console.error(
        '[FirebaseAdmin] Missing service account credentials. Set FIREBASE_SERVICE_ACCOUNT_JSON OR (FIREBASE_PROJECT_ID, FIREBASE_CLIENT_EMAIL, FIREBASE_PRIVATE_KEY) in Vercel Environment Variables. Refusing metadata-server fallback.'
      );
      throw new FirebaseAdminConfigError(
        'firebase_admin_missing_credentials',
        'Email verification service is temporarily unavailable. Please try again later.'
      );
    }
  }

  const sdk = adminSdk || loadDefaultAdminSdk();
  const databaseId = env.FIRESTORE_DATABASE_ID || DATABASE_ID;

  let app;
  const existingApps = sdk.getApps();
  if (existingApps.length > 0) {
    app = existingApps[0];
  } else {
    const parsed = preParsed || parseServiceAccountFromEnv(env);
    if (parsed) {
      try {
        app = sdk.initializeApp({
          credential: sdk.cert({
            projectId: parsed.credentials.projectId,
            clientEmail: parsed.credentials.clientEmail,
            privateKey: parsed.credentials.privateKey
          }),
          projectId: parsed.credentials.projectId
        });
        console.info(
          `[FirebaseAdmin] Initialization succeeded (projectId=${parsed.credentials.projectId}, source=${parsed.source}, databaseId=${databaseId})`
        );
      } catch (err) {
        if (err instanceof FirebaseAdminConfigError) throw err;
        console.error(
          `[FirebaseAdmin] initializeApp failed with cert (source=${parsed.source}, code=${err?.code || err?.name || 'unknown'})`
        );
        throw new FirebaseAdminConfigError(
          'firebase_admin_init_failed',
          'Email verification service is temporarily unavailable. Please try again later.'
        );
      }
    } else if (isGcpManagedRuntime(env)) {
      app = sdk.initializeApp({
        credential: sdk.applicationDefault(),
        projectId: (env.FIREBASE_PROJECT_ID || EXPECTED_PROJECT_ID).trim()
      });
      console.info(
        `[FirebaseAdmin] Initialization succeeded (projectId=${(env.FIREBASE_PROJECT_ID || EXPECTED_PROJECT_ID).trim()}, source=application_default, databaseId=${databaseId})`
      );
    } else {
      console.error(
        '[FirebaseAdmin] Missing service account credentials. Set FIREBASE_SERVICE_ACCOUNT_JSON OR (FIREBASE_PROJECT_ID, FIREBASE_CLIENT_EMAIL, FIREBASE_PRIVATE_KEY) in Vercel Environment Variables. Refusing metadata-server fallback.'
      );
      throw new FirebaseAdminConfigError(
        'firebase_admin_missing_credentials',
        'Email verification service is temporarily unavailable. Please try again later.'
      );
    }
  }

  const auth = sdk.getAuth(app);
  const db = sdk.getFirestore(app, databaseId);
  const FieldValue = sdk.FieldValue;

  if (useCache) {
    cachedApp = app;
    cachedAuth = auth;
    cachedDb = db;
    cachedFieldValue = FieldValue;
  }

  return { app, auth, db, FieldValue };
}

function resetFirebaseAdminCacheForTest() {
  cachedApp = null;
  cachedAuth = null;
  cachedDb = null;
  cachedFieldValue = null;
}

module.exports = {
  EXPECTED_PROJECT_ID,
  DATABASE_ID,
  DEFAULT_PROJECT_ID,
  FirebaseAdminConfigError,
  normalizePrivateKey,
  parseServiceAccountFromEnv,
  isGcpManagedRuntime,
  getFirebaseAdmin,
  resetFirebaseAdminCacheForTest
};
