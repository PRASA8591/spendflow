/**
 * Unit tests for Super Admin promotion, claim preservation, and backend authorization guards.
 */

const fs = require('node:fs');
const path = require('node:path');
const { test } = require('node:test');
const assert = require('node:assert/strict');
const { createPromoteSuperAdminHandler } = require('../../api/_admin/promote-super-admin');
const { createVerifyAdminAccessHandler } = require('../../api/_admin/verify-access');
const {
  ALLOWED_BOOTSTRAP_ADMIN_EMAIL,
  BOOTSTRAP_LOCK_COLLECTION,
  BOOTSTRAP_LOCK_DOC_ID,
  verifyBootstrapSecret
} = require('../../api/_lib/adminPromotionService');
const { hasSuperAdminClaim } = require('../../api/_lib/verifyFirebaseToken');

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
    async runTransaction(fn) {
      const tx = {
        async get(ref) { return ref.get(); },
        set(ref, data, opts) { return ref.set(data, opts); }
      };
      return fn(tx);
    },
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
  assert.equal(res.getHeader('x-spendflow-handler-version'), 'admin-promote-v3');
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

  // One-time lock persisted as initialized + disabled
  const lockDoc = db._store.get(`${BOOTSTRAP_LOCK_COLLECTION}/${BOOTSTRAP_LOCK_DOC_ID}`);
  assert.equal(lockDoc.initialized, true);
  assert.equal(lockDoc.disabled, true);
  assert.equal(lockDoc.status, 'completed');
  assert.equal(lockDoc.targetUid, existingUid);
  assert.equal(data.initialized, true);
  assert.equal(data.oneTimeLockActive, true);
  assert.ok(typeof data.disableInstructions === 'string' && data.disableInstructions.includes('ADMIN_BOOTSTRAP_DISABLED'));

  // Audit log appended
  const logs = Array.from(db._store.entries()).filter(([k]) => k.startsWith('auditLogs/'));
  assert.equal(logs.length, 1);
  assert.equal(logs[0][1].action, 'ADMIN_BOOTSTRAP_INITIALIZED');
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

test('5. Repeated initialization is rejected by Firestore lock AND by existing Super Admin claims', async () => {
  const db = createFakeFirestore();
  let setClaimsCalls = 0;
  let userClaims = { team: 'core' };

  const auth = {
    async getUserByEmail(email) {
      assert.equal(email, ALLOWED_BOOTSTRAP_ADMIN_EMAIL);
      return {
        uid: 'uid_admin_once',
        email: ALLOWED_BOOTSTRAP_ADMIN_EMAIL,
        emailVerified: true,
        displayName: 'PrasaTek Admin',
        customClaims: userClaims
      };
    },
    async setCustomUserClaims(uid, claims) {
      setClaimsCalls += 1;
      userClaims = claims;
    }
  };

  const handler = createPromoteSuperAdminHandler({
    auth,
    db,
    env: { ADMIN_BOOTSTRAP_SECRET: BOOTSTRAP_SECRET },
    now: () => 1_735_500_000_000
  });

  // First call succeeds
  let res = makeRes();
  await handler(makeReq({ headers: { 'x-admin-bootstrap-secret': BOOTSTRAP_SECRET }, body: {} }), res);
  assert.equal(res.statusCode, 200);
  assert.equal(setClaimsCalls, 1);

  // Second call is rejected with 409 already_initialized and never touches claims again
  res = makeRes();
  await handler(makeReq({ headers: { 'x-admin-bootstrap-secret': BOOTSTRAP_SECRET }, body: {} }), res);
  assert.equal(res.statusCode, 409);
  assert.equal(res.json().error, 'already_initialized');
  assert.equal(setClaimsCalls, 1);

  // Even on a fresh DB with no lock doc yet, already-initialized claims lock & return 409
  const freshDb = createFakeFirestore();
  const freshHandler = createPromoteSuperAdminHandler({
    auth,
    db: freshDb,
    env: { ADMIN_BOOTSTRAP_SECRET: BOOTSTRAP_SECRET }
  });
  res = makeRes();
  await freshHandler(makeReq({ headers: { 'x-admin-bootstrap-secret': BOOTSTRAP_SECRET }, body: {} }), res);
  assert.equal(res.statusCode, 409);
  assert.equal(res.json().error, 'already_initialized');
  assert.equal(setClaimsCalls, 1);
  assert.equal(freshDb._store.get(`${BOOTSTRAP_LOCK_COLLECTION}/${BOOTSTRAP_LOCK_DOC_ID}`).initialized, true);
  assert.equal(freshDb._store.get(`${BOOTSTRAP_LOCK_COLLECTION}/${BOOTSTRAP_LOCK_DOC_ID}`).disabled, true);
});

test('6. Unauthorized/normal users cannot initialize or disable initialization', async () => {
  const db = createFakeFirestore();
  const auth = {
    async verifyIdToken(token) {
      if (token === 'normal-user-jwt') {
        return { uid: 'uid_normal', email: 'normal@example.com', email_verified: true };
      }
      if (token === 'super-admin-jwt') {
        return {
          uid: 'uid_admin',
          email: ALLOWED_BOOTSTRAP_ADMIN_EMAIL,
          email_verified: true,
          admin: true,
          superAdmin: true,
          role: 'superadmin'
        };
      }
      throw Object.assign(new Error('Invalid token'), { code: 'auth/argument-error' });
    },
    async getUserByEmail() { throw new Error('Should not be called for unauthorized caller'); },
    async setCustomUserClaims() { throw new Error('Should not be called for unauthorized caller'); }
  };

  const handler = createPromoteSuperAdminHandler({
    auth,
    db,
    env: { ADMIN_BOOTSTRAP_SECRET: BOOTSTRAP_SECRET }
  });

  // Normal user Bearer token trying to initialize -> 403 missing_bootstrap_secret_header
  let res = makeRes();
  await handler(makeReq({
    headers: { authorization: 'Bearer normal-user-jwt' },
    body: { email: ALLOWED_BOOTSTRAP_ADMIN_EMAIL }
  }), res);
  assert.equal(res.statusCode, 403);
  assert.equal(res.json().error, 'missing_bootstrap_secret_header');

  // Even a Super Admin Bearer token without bootstrap secret cannot re-initialize
  res = makeRes();
  await handler(makeReq({
    headers: { authorization: 'Bearer super-admin-jwt' },
    body: { action: 'initialize' }
  }), res);
  assert.equal(res.statusCode, 403);
  assert.equal(res.json().error, 'missing_bootstrap_secret_header');

  // Unauthenticated disable request -> 403 unauthorized_disable
  res = makeRes();
  await handler(makeReq({ body: { action: 'disable' } }), res);
  assert.equal(res.statusCode, 403);
  assert.equal(res.json().error, 'unauthorized_disable');

  // Normal user Bearer token trying to disable -> 403 admin_required
  res = makeRes();
  await handler(makeReq({
    headers: { authorization: 'Bearer normal-user-jwt' },
    body: { action: 'disable' }
  }), res);
  assert.equal(res.statusCode, 403);
  assert.equal(res.json().error, 'admin_required');

  // Unknown action rejected cleanly -> 400
  res = makeRes();
  await handler(makeReq({ body: { action: 'promote_anyone' } }), res);
  assert.equal(res.statusCode, 400);
  assert.equal(res.json().error, 'invalid_action');

  // Verified Super Admin can permanently disable even after ADMIN_BOOTSTRAP_SECRET is removed
  const handlerNoSecret = createPromoteSuperAdminHandler({ auth, db, env: {} });
  res = makeRes();
  await handlerNoSecret(makeReq({
    headers: { authorization: 'Bearer super-admin-jwt' },
    body: { action: 'disable', reason: 'post_setup_lockdown' }
  }), res);
  assert.equal(res.statusCode, 200);
  assert.equal(res.json().disabled, true);
  assert.equal(db._store.get(`${BOOTSTRAP_LOCK_COLLECTION}/${BOOTSTRAP_LOCK_DOC_ID}`).disabled, true);

  // After disable, even valid bootstrap secret is rejected (403 bootstrap_disabled)
  res = makeRes();
  await handler(makeReq({
    headers: { 'x-admin-bootstrap-secret': BOOTSTRAP_SECRET },
    body: { action: 'initialize' }
  }), res);
  assert.equal(res.statusCode, 403);
  assert.equal(res.json().error, 'bootstrap_disabled');
});

test('7. ADMIN_BOOTSTRAP_DISABLED env kill-switch permanently blocks endpoint immediately', async () => {
  const db = createFakeFirestore();
  const auth = {
    async getUserByEmail() { throw new Error('Must not touch Auth when disabled'); },
    async setCustomUserClaims() { throw new Error('Must not touch Auth when disabled'); }
  };

  assert.equal(
    verifyBootstrapSecret(BOOTSTRAP_SECRET, {
      ADMIN_BOOTSTRAP_SECRET: BOOTSTRAP_SECRET,
      ADMIN_BOOTSTRAP_DISABLED: 'true'
    }).error,
    'bootstrap_disabled'
  );

  const handler = createPromoteSuperAdminHandler({
    auth,
    db,
    env: {
      ADMIN_BOOTSTRAP_SECRET: BOOTSTRAP_SECRET,
      ADMIN_BOOTSTRAP_DISABLED: 'true'
    }
  });

  const res = makeRes();
  await handler(makeReq({
    headers: { 'x-admin-bootstrap-secret': BOOTSTRAP_SECRET },
    body: { email: ALLOWED_BOOTSTRAP_ADMIN_EMAIL }
  }), res);
  assert.equal(res.statusCode, 503);
  assert.equal(res.json().error, 'bootstrap_disabled');
});

test('8. Failed setCustomUserClaims releases pending lock so transient errors do not brick setup', async () => {
  const db = createFakeFirestore();
  let failOnce = true;

  const auth = {
    async getUserByEmail() {
      return {
        uid: 'uid_retry',
        email: ALLOWED_BOOTSTRAP_ADMIN_EMAIL,
        emailVerified: true,
        displayName: 'PrasaTek Admin',
        customClaims: { existing: 'ok' }
      };
    },
    async setCustomUserClaims(uid, claims) {
      if (failOnce) {
        failOnce = false;
        throw Object.assign(new Error('Transient failure'), { code: 'internal-error' });
      }
      assert.equal(claims.existing, 'ok');
      assert.equal(claims.role, 'superadmin');
    }
  };

  const handler = createPromoteSuperAdminHandler({
    auth,
    db,
    env: { ADMIN_BOOTSTRAP_SECRET: BOOTSTRAP_SECRET }
  });

  // First attempt fails -> lock released (status=failed, initialized=false, disabled=false)
  let res = makeRes();
  await handler(makeReq({ headers: { 'x-admin-bootstrap-secret': BOOTSTRAP_SECRET }, body: {} }), res);
  assert.equal(res.statusCode, 500);
  const failedLock = db._store.get(`${BOOTSTRAP_LOCK_COLLECTION}/${BOOTSTRAP_LOCK_DOC_ID}`);
  assert.equal(failedLock.initialized, false);
  assert.equal(failedLock.disabled, false);
  assert.equal(failedLock.status, 'failed');

  // Retry succeeds and locks permanently
  res = makeRes();
  await handler(makeReq({ headers: { 'x-admin-bootstrap-secret': BOOTSTRAP_SECRET }, body: {} }), res);
  assert.equal(res.statusCode, 200);
  assert.equal(db._store.get(`${BOOTSTRAP_LOCK_COLLECTION}/${BOOTSTRAP_LOCK_DOC_ID}`).initialized, true);
});

test('9. Sidebar Sign Out button matches normal nav item sizing, alignment, and 16px icon with cache-busting', () => {
  const root = path.resolve(__dirname, '..', '..');
  const css = fs.readFileSync(path.join(root, 'css', 'app.css'), 'utf8');
  const appJs = fs.readFileSync(path.join(root, 'js', 'app.js'), 'utf8');
  const html = fs.readFileSync(path.join(root, 'index.html'), 'utf8');

  // CSS rules match .nav-item dimensions & constrain SVG to 16px inside 20px .nav-icon
  assert.match(css, /\.sidebar-footer\s*\{[^}]*padding:\s*10px 10px 12px;/s);
  assert.match(css, /\.sidebar\s+\.nav-item\.sidebar-signout-btn\s*\{[^}]*height:\s*44px;[^}]*min-height:\s*44px;[^}]*max-height:\s*44px;[^}]*padding:\s*0 12px;[^}]*gap:\s*12px;[^}]*border-radius:\s*12px;/s);
  assert.match(css, /\.sidebar\s+\.nav-item\.sidebar-signout-btn\s+\.nav-icon\s*\{[^}]*width:\s*20px;[^}]*height:\s*20px;/s);
  assert.match(css, /\.sidebar\s+\.nav-item\.sidebar-signout-btn\s+svg\s*\{[^}]*width:\s*16px;[^}]*height:\s*16px;[^}]*max-width:\s*16px;[^}]*max-height:\s*16px;/s);

  // JS wraps 16px SVG inside .nav-icon matching normal nav items
  assert.ok(appJs.includes("className: 'nav-item sidebar-signout-btn'"));
  assert.ok(appJs.includes("className: 'nav-icon sidebar-signout-icon'"));
  assert.ok(appJs.includes('makeLogoutIcon(16)'));
  assert.ok(appJs.includes("height: '44px'"));

  // Cache-busting version bumped in index.html
  assert.ok(html.includes('css/theme.css?v=2.7.3'));
  assert.ok(html.includes('css/app.css?v=2.7.3'));
  assert.ok(html.includes('css/admin.css?v=2.7.3'));
  assert.ok(html.includes('js/app.js?v=2.7.3'));

  // Zero hardcoded bootstrap secrets or removed temporary admin references in public web assets
  assert.ok(!appJs.includes('ADMIN_BOOTSTRAP_SECRET'));
  assert.ok(!html.includes('ADMIN_BOOTSTRAP_SECRET'));
  assert.ok(!appJs.includes('TEMP_ADMIN_PASSWORD'));
  assert.ok(!appJs.includes('TEMP_ADMIN_EMAIL'));
  assert.ok(!html.includes('TEMP_ADMIN_PASSWORD'));
});

test('10. Temporary Super Admin Login is completely removed while permanent auth and Super Admin claims remain intact', () => {
  const root = path.resolve(__dirname, '..', '..');
  const fbService = fs.readFileSync(path.join(root, 'js', 'firebase-service.js'), 'utf8');
  const appJs = fs.readFileSync(path.join(root, 'js', 'app.js'), 'utf8');
  const rules = fs.readFileSync(path.join(root, 'firestore.rules'), 'utf8');
  const envEx = fs.readFileSync(path.join(root, '.env.example'), 'utf8');

  // Removed endpoint and UI references
  assert.equal(fs.existsSync(path.join(root, 'api', '_admin', 'temporary-login.js')), false);
  assert.equal(fbService.includes('loginWithTemporaryAdmin'), false);
  assert.equal(fbService.includes('/api/admin/temporary-login'), false);
  assert.equal(fbService.includes('signInWithCustomToken'), false);
  assert.equal(appJs.includes('temp-admin'), false);
  assert.equal(appJs.includes('Temporary Admin Sign In'), false);
  assert.equal(rules.includes('tempAdminRateLimits'), false);
  assert.equal(envEx.includes('TEMP_ADMIN_ENABLED'), false);
  assert.equal(envEx.includes('TEMP_ADMIN_EMAIL'), false);
  assert.equal(envEx.includes('TEMP_ADMIN_PASSWORD'), false);

  // Permanent Super Admin claim verification and all normal Auth flows remain intact
  assert.ok(fbService.includes('refreshAuthClaims()'));
  assert.ok(fbService.includes('claims.superAdmin === true'));
  assert.ok(fbService.includes('export async function loginWithEmail'));
  assert.ok(fbService.includes('export async function registerWithEmail'));
  assert.ok(fbService.includes('export async function loginWithGoogle'));
  assert.ok(fbService.includes('export async function loginAsGuest'));
  assert.ok(fbService.includes('export async function sendPasswordReset'));
  assert.ok(appJs.includes('Continue with Google'));
  assert.ok(appJs.includes('Try as Guest'));
  assert.ok(appJs.includes('Forgot password?'));

  assert.equal(hasSuperAdminClaim({ admin: true, superAdmin: true, role: 'superadmin' }), true);
  assert.equal(hasSuperAdminClaim({ superAdmin: true }), true);
  assert.equal(hasSuperAdminClaim({ role: 'user' }), false);
});
