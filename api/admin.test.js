/**
 * Unit tests for Super Admin promotion, claim preservation, and backend authorization guards.
 */

const { test } = require('node:test');
const assert = require('node:assert/strict');
const { createPromoteSuperAdminHandler } = require('./admin/promote-super-admin');
const { createVerifyAdminAccessHandler } = require('./admin/verify-access');
const {
  ALLOWED_BOOTSTRAP_ADMIN_EMAIL,
  verifyBootstrapSecret
} = require('./_lib/adminPromotionService');
const { hasSuperAdminClaim } = require('./_lib/verifyFirebaseToken');

const BOOTSTRAP_SECRET = 'test-bootstrap-secret-at-least-32-chars-xyz';

function createFakeFirestore() {
  const store = new Map();
  const makeRef = (col, id) => {
    const key = `${col}/${id}`;
    return {
      async get() {
        const val = store.get(key);
        return { exists: val !== undefined, data: () => (val ? structuredClone(val) : undefined) };
      },
      async set(data, opts) {
        if (opts && opts.merge && store.has(key)) {
          store.set(key, { ...store.get(key), ...structuredClone(data) });
        } else {
          store.set(key, structuredClone(data));
        }
      }
    };
  };
  return {
    _store: store,
    collection(col) {
      return {
        doc(id) { return makeRef(col, id); },
        async add(data) {
          const id = `log_${store.size + 1}`;
          store.set(`${col}/${id}`, structuredClone(data));
          return { id };
        }
      };
    }
  };
}

function makeRes() {
  const headers = new Map();
  return {
    statusCode: 200,
    bodyText: '',
    setHeader(k, v) { headers.set(String(k).toLowerCase(), v); },
    getHeader(k) { return headers.get(String(k).toLowerCase()); },
    end(chunk = '') { this.bodyText = String(chunk); },
    json() { return this.bodyText ? JSON.parse(this.bodyText) : {}; }
  };
}

function makeReq({ method = 'POST', headers = {}, body = {} } = {}) {
  return { method, headers, body };
}

test('1. Bootstrap secret check returns safe diagnostic codes without leaking secrets', () => {
  const missingEnv = verifyBootstrapSecret('anything', {});
  assert.equal(missingEnv.statusCode, 503);
  assert.equal(missingEnv.error, 'bootstrap_secret_missing');

  const shortEnv = verifyBootstrapSecret('too-short', { ADMIN_BOOTSTRAP_SECRET: 'short' });
  assert.equal(shortEnv.statusCode, 503);
  assert.equal(shortEnv.error, 'bootstrap_secret_too_short');

  const missingHdr = verifyBootstrapSecret('', { ADMIN_BOOTSTRAP_SECRET: BOOTSTRAP_SECRET });
  assert.equal(missingHdr.statusCode, 403);
  assert.equal(missingHdr.error, 'missing_bootstrap_secret_header');
  assert.equal(missingHdr.diagnostic.headerPresent, false);

  const wrongSecret = verifyBootstrapSecret('wrong-secret-value-at-least-32-chars', { ADMIN_BOOTSTRAP_SECRET: BOOTSTRAP_SECRET });
  assert.equal(wrongSecret.statusCode, 403);
  assert.equal(wrongSecret.error, 'invalid_bootstrap_secret');
  assert.equal(wrongSecret.diagnostic.headerPresent, true);
  assert.equal(wrongSecret.diagnostic.lengthMatches, false);
  assert.ok(!wrongSecret.message.includes(BOOTSTRAP_SECRET));

  const wrappedCfg = verifyBootstrapSecret(BOOTSTRAP_SECRET, { ADMIN_BOOTSTRAP_SECRET: `"${BOOTSTRAP_SECRET}"` });
  assert.equal(wrappedCfg.statusCode, 403);
  assert.equal(wrappedCfg.error, 'invalid_bootstrap_secret');
  assert.equal(wrappedCfg.diagnostic.configuredWrappedInQuotes, true);
  assert.equal(wrappedCfg.diagnostic.providedWrappedInQuotes, false);

  assert.equal(verifyBootstrapSecret(BOOTSTRAP_SECRET, { ADMIN_BOOTSTRAP_SECRET: BOOTSTRAP_SECRET }).ok, true);
  assert.equal(verifyBootstrapSecret(`  ${BOOTSTRAP_SECRET}  `, { ADMIN_BOOTSTRAP_SECRET: ` ${BOOTSTRAP_SECRET}\n` }).ok, true);
});

test('2. Promote endpoint handles header casing, duplicate headers, missing/invalid secrets, arbitrary emails, and missing accounts', async () => {
  const db = createFakeFirestore();
  const auth = {
    async getUserByEmail(email) {
      if (email === ALLOWED_BOOTSTRAP_ADMIN_EMAIL) {
        const e = new Error('Not found');
        e.code = 'auth/user-not-found';
        throw e;
      }
      throw new Error('Unexpected lookup');
    },
    async setCustomUserClaims() { throw new Error('Should not be called'); }
  };

  const handler = createPromoteSuperAdminHandler({
    auth,
    db,
    env: { ADMIN_BOOTSTRAP_SECRET: BOOTSTRAP_SECRET }
  });

  // Missing env var -> 503 bootstrap_secret_missing
  const disabledHandler = createPromoteSuperAdminHandler({ auth, db, env: {} });
  let res = makeRes();
  await disabledHandler(makeReq({ body: { email: ALLOWED_BOOTSTRAP_ADMIN_EMAIL } }), res);
  assert.equal(res.statusCode, 503);
  assert.equal(res.getHeader('x-spendflow-handler-version'), 'admin-promote-v2');
  assert.equal(res.json().error, 'bootstrap_secret_missing');

  // Missing secret header -> 403 missing_bootstrap_secret_header
  res = makeRes();
  await handler(makeReq({ body: { email: ALLOWED_BOOTSTRAP_ADMIN_EMAIL } }), res);
  assert.equal(res.statusCode, 403);
  assert.equal(res.json().error, 'missing_bootstrap_secret_header');

  // Invalid secret header -> 403 invalid_bootstrap_secret (no secret echoed)
  res = makeRes();
  await handler(makeReq({
    headers: { 'X-Admin-Bootstrap-Secret': 'wrong-secret-value-at-least-32-chars' },
    body: { email: ALLOWED_BOOTSTRAP_ADMIN_EMAIL }
  }), res);
  assert.equal(res.statusCode, 403);
  assert.equal(res.json().error, 'invalid_bootstrap_secret');
  assert.ok(!res.bodyText.includes(BOOTSTRAP_SECRET));

  // Duplicate conflicting headers -> 400 duplicate_bootstrap_secret_header
  res = makeRes();
  await handler(makeReq({
    headers: { 'x-admin-bootstrap-secret': [BOOTSTRAP_SECRET, 'other'] },
    body: { email: ALLOWED_BOOTSTRAP_ADMIN_EMAIL }
  }), res);
  assert.equal(res.statusCode, 400);
  assert.equal(res.json().error, 'duplicate_bootstrap_secret_header');

  // Arbitrary target email -> 403 forbidden_target_email (even with mixed-case header)
  res = makeRes();
  await handler(makeReq({
    headers: { 'X-Admin-Bootstrap-Secret': BOOTSTRAP_SECRET },
    body: { email: 'normal@example.com' }
  }), res);
  assert.equal(res.statusCode, 403);
  assert.equal(res.json().error, 'forbidden_target_email');

  // Web Fetch Headers instance supported cleanly
  res = makeRes();
  await handler({
    method: 'POST',
    headers: new Headers({ 'X-Admin-Bootstrap-Secret': BOOTSTRAP_SECRET }),
    body: { email: ALLOWED_BOOTSTRAP_ADMIN_EMAIL }
  }, res);
  assert.equal(res.statusCode, 404);
  assert.equal(res.json().error, 'admin_user_not_found');

  // Missing Firebase Auth record with lowercase header -> 404
  res = makeRes();
  await handler(makeReq({
    headers: { 'x-admin-bootstrap-secret': BOOTSTRAP_SECRET },
    body: { email: ALLOWED_BOOTSTRAP_ADMIN_EMAIL }
  }), res);
  assert.equal(res.statusCode, 404);
  assert.equal(res.json().error, 'admin_user_not_found');
});

test('3. Promote endpoint preserves unrelated custom claims and updates users/{uid}, userDirectory/{uid}, and auditLogs', async () => {
  const db = createFakeFirestore();
  const existingUid = 'uid_existing_admin_123';
  let capturedClaims = null;

  await db.collection('users').doc(existingUid).set({ existingField: 'keep-me' });
  await db.collection('userDirectory').doc(existingUid).set({
    userId: existingUid,
    displayName: 'PrasaTek Admin',
    baseCurrency: 'LKR',
    createdAt: 'orig-ts'
  });

  const auth = {
    async getUserByEmail(email) {
      assert.equal(email, ALLOWED_BOOTSTRAP_ADMIN_EMAIL);
      return {
        uid: existingUid,
        email: ALLOWED_BOOTSTRAP_ADMIN_EMAIL,
        emailVerified: true,
        displayName: 'PrasaTek Admin',
        customClaims: { orgTier: 'enterprise', betaTester: true }
      };
    },
    async setCustomUserClaims(uid, claims) {
      assert.equal(uid, existingUid);
      capturedClaims = claims;
    }
  };

  const handler = createPromoteSuperAdminHandler({
    auth,
    db,
    env: { ADMIN_BOOTSTRAP_SECRET: BOOTSTRAP_SECRET },
    now: () => 1_735_500_000_000
  });

  const res = makeRes();
  await handler(makeReq({
    headers: { 'x-admin-bootstrap-secret': BOOTSTRAP_SECRET },
    body: {}
  }), res);

  assert.equal(res.statusCode, 200);
  const data = res.json();
  assert.equal(data.ok, true);
  assert.equal(data.uid, existingUid);
  assert.equal(data.role, 'superadmin');
  assert.equal(data.mustRefreshToken, true);
  assert.deepEqual(data.preservedClaimKeys.sort(), ['betaTester', 'orgTier']);

  // Claims merged cleanly without overwriting unrelated existing claims
  assert.deepEqual(capturedClaims, {
    orgTier: 'enterprise',
    betaTester: true,
    admin: true,
    superAdmin: true,
    role: 'superadmin'
  });

  // Firestore users/{uid} updated cleanly without wiping existing field
  const userDoc = db._store.get(`users/${existingUid}`);
  assert.equal(userDoc.admin, true);
  assert.equal(userDoc.role, 'superadmin');
  assert.equal(userDoc.existingField, 'keep-me');

  // userDirectory/{uid} updated with roleNote Super Admin and preserves baseCurrency/createdAt
  const dirDoc = db._store.get(`userDirectory/${existingUid}`);
  assert.equal(dirDoc.roleNote, 'Super Admin');
  assert.equal(dirDoc.baseCurrency, 'LKR');
  assert.equal(dirDoc.createdAt, 'orig-ts');

  // Audit log appended
  const logs = Array.from(db._store.entries()).filter(([k]) => k.startsWith('auditLogs/'));
  assert.equal(logs.length, 1);
  assert.equal(logs[0][1].action, 'ADMIN_ROLE_GRANT');
  assert.equal(logs[0][1].target, existingUid);
});

test('4. verify-access enforces Firebase ID Token custom claims (never email-only check)', async () => {
  const auth = {
    async verifyIdToken(token) {
      if (token === 'normal-email-spoof') {
        // Even if email is admin@prasatek.lk, missing custom claim MUST be denied!
        return { uid: 'uid_no_claim', email: ALLOWED_BOOTSTRAP_ADMIN_EMAIL, email_verified: true };
      }
      if (token === 'super-admin-jwt') {
        return {
          uid: 'uid_real_admin',
          email: ALLOWED_BOOTSTRAP_ADMIN_EMAIL,
          email_verified: true,
          admin: true,
          superAdmin: true,
          role: 'superadmin'
        };
      }
      throw Object.assign(new Error('Invalid token'), { code: 'auth/argument-error' });
    }
  };

  assert.equal(hasSuperAdminClaim({ email: ALLOWED_BOOTSTRAP_ADMIN_EMAIL }), false);
  assert.equal(hasSuperAdminClaim({ admin: true, role: 'superadmin' }), true);
  assert.equal(hasSuperAdminClaim({ role: 'super_admin' }), true);

  const handler = createVerifyAdminAccessHandler({ auth });

  // Unauthenticated -> 401
  let res = makeRes();
  await handler(makeReq(), res);
  assert.equal(res.statusCode, 401);

  // Normal user (even matching email, no claim) -> 403
  res = makeRes();
  await handler(makeReq({ headers: { authorization: 'Bearer normal-email-spoof' } }), res);
  assert.equal(res.statusCode, 403);
  assert.equal(res.json().error, 'admin_required');

  // Verified Super Admin claim -> 200
  res = makeRes();
  await handler(makeReq({ headers: { authorization: 'Bearer super-admin-jwt' } }), res);
  assert.equal(res.statusCode, 200);
  assert.equal(res.json().isSuperAdmin, true);
  assert.equal(res.json().role, 'superadmin');
  assert.equal(res.json().uid, 'uid_real_admin');
});
