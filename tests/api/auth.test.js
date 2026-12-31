/**
 * Comprehensive unit & integration contract tests for PrasaTek SpendFlow Vercel API routes.
 * Covers all 13 requested scenarios using Node's built-in test runner (zero external deps).
 */

const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { createRequestOtpHandler } = require('../../api/_auth/register/request-otp');
const { createVerifyOtpHandler } = require('../../api/_auth/register/verify-otp');
const { createSendVerificationHandler } = require('../../api/_auth/send-verification');
const { createPasswordResetHandler, GENERIC_RESET_MESSAGE } = require('../../api/_auth/password-reset');
const {
  DEFAULT_REPLY_TO_EMAIL,
  EMAIL_TEMPLATES,
  buildTemplateEmail,
  sendViaAppsScript
} = require('../../api/_lib/appsScriptMailer');
const { hashKey, hashOtp } = require('../../api/_lib/otpService');
const {
  EXPECTED_PROJECT_ID,
  FirebaseAdminConfigError,
  getFirebaseAdmin,
  isGcpManagedRuntime,
  parseServiceAccountFromEnv
} = require('../../api/_lib/firebaseAdmin');

const TEST_ENV = {
  GOOGLE_APPS_SCRIPT_URL: 'https://script.google.com/macros/s/test-deploy-id/exec',
  GOOGLE_APPS_SCRIPT_SHARED_SECRET: 'test-shared-secret-value-987654',
  OTP_HASH_SECRET: 'test-otp-hash-secret-value-abcdef123456',
  APP_BASE_URL: 'https://prasatek-spendflow.vercel.app',
  ALLOWED_ORIGINS: 'https://prasatek-spendflow.vercel.app'
};

function createFakeFirestore() {
  const store = new Map();
  const makeRef = (col, id) => {
    const key = `${col}/${id}`;
    return {
      key,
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
      },
      async update(data) {
        if (!store.has(key)) throw new Error('Doc does not exist');
        store.set(key, { ...store.get(key), ...structuredClone(data) });
      },
      async delete() {
        store.delete(key);
      }
    };
  };
  return {
    _store: store,
    collection(col) {
      return {
        doc(id) {
          return makeRef(col, id);
        },
        async add(data) {
          const id = `auto_${store.size + 1}`;
          store.set(`${col}/${id}`, structuredClone(data));
          return { id };
        }
      };
    },
    async runTransaction(fn) {
      const tx = {
        get: (ref) => ref.get(),
        set: (ref, data, opts) => {
          if (opts && opts.merge && store.has(ref.key)) {
            store.set(ref.key, { ...store.get(ref.key), ...structuredClone(data) });
          } else {
            store.set(ref.key, structuredClone(data));
          }
        },
        update: (ref, data) => {
          const prev = store.get(ref.key) || {};
          store.set(ref.key, { ...prev, ...structuredClone(data) });
        }
      };
      return fn(tx);
    }
  };
}

function createFakeAuth(tokens) {
  const updatedUsers = new Map();
  return {
    _updatedUsers: updatedUsers,
    async verifyIdToken(token, checkRevoked) {
      assert.equal(checkRevoked, true);
      const entry = tokens[token];
      if (!entry) {
        const err = new Error('Decoding Firebase ID token failed.');
        err.code = 'auth/argument-error';
        throw err;
      }
      if (entry instanceof Error) throw entry;
      return entry;
    },
    async updateUser(uid, patch) {
      updatedUsers.set(uid, { ...(updatedUsers.get(uid) || {}), ...patch });
      return { uid, ...patch };
    },
    async generateEmailVerificationLink(email) {
      return `https://spendwise-63ade.firebaseapp.com/__/auth/action?mode=verifyEmail&oobCode=fake_${encodeURIComponent(email)}`;
    },
    async generatePasswordResetLink(email) {
      if (email === 'missing@example.com') {
        const err = new Error('No user record');
        err.code = 'auth/user-not-found';
        throw err;
      }
      return `https://spendwise-63ade.firebaseapp.com/__/auth/action?mode=resetPassword&oobCode=reset_fake`;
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
  return {
    method,
    headers: { 'x-forwarded-for': '203.0.113.10', ...headers },
    body
  };
}

test('1-4. Firebase ID Token validation: valid, invalid, expired, revoked, missing header, spoofed body email/uid', async () => {
  const db = createFakeFirestore();
  const expiredErr = Object.assign(new Error('Token expired'), { code: 'auth/id-token-expired' });
  const revokedErr = Object.assign(new Error('Token revoked'), { code: 'auth/id-token-revoked' });
  const auth = createFakeAuth({
    'valid-tok': { uid: 'uid_alice', email: 'alice@example.com', email_verified: false },
    'expired-tok': expiredErr,
    'revoked-tok': revokedErr
  });

  const capturedBodies = [];
  const fetchImpl = async (url, init) => {
    capturedBodies.push({ url, body: JSON.parse(init.body) });
    return new Response(JSON.stringify({ ok: true, messageId: 'gas_1' }), { status: 200 });
  };

  const handler = createRequestOtpHandler({ auth, db, env: TEST_ENV, fetchImpl, now: () => 1_735_300_000_000 });

  // 4. Missing Authorization header
  let res = makeRes();
  await handler(makeReq({ body: {} }), res);
  assert.equal(res.statusCode, 401);
  assert.equal(res.json().error, 'missing_auth_header');

  // 2. Invalid Firebase ID Token
  res = makeRes();
  await handler(makeReq({ headers: { authorization: 'Bearer bogus-tok' } }), res);
  assert.equal(res.statusCode, 401);
  assert.equal(res.json().error, 'invalid_token');

  // 3. Expired Firebase ID Token
  res = makeRes();
  await handler(makeReq({ headers: { authorization: 'Bearer expired-tok' } }), res);
  assert.equal(res.statusCode, 401);
  assert.equal(res.json().error, 'token_expired');

  // Revoked token rejected
  res = makeRes();
  await handler(makeReq({ headers: { authorization: 'Bearer revoked-tok' } }), res);
  assert.equal(res.statusCode, 401);
  assert.equal(res.json().error, 'token_revoked');

  // Spoofed email/uid in body rejected (never trusts body identity)
  res = makeRes();
  await handler(makeReq({ headers: { authorization: 'Bearer valid-tok' }, body: { email: 'victim@example.com' } }), res);
  assert.equal(res.statusCode, 403);
  assert.equal(res.json().error, 'email_mismatch');

  res = makeRes();
  await handler(makeReq({ headers: { authorization: 'Bearer valid-tok' }, body: { uid: 'other_uid' } }), res);
  assert.equal(res.statusCode, 403);
  assert.equal(res.json().error, 'uid_mismatch');

  // 1. Valid Firebase ID Token succeeds & sends exact Apps Script payload
  res = makeRes();
  await handler(makeReq({ headers: { authorization: 'Bearer valid-tok' }, body: {} }), res);
  assert.equal(res.statusCode, 200);
  const data = res.json();
  assert.equal(data.ok, true);
  assert.equal(data.emailAccepted, true);
  assert.equal(data.firebaseEmailVerified, false); // never auto-marked verified
  assert.equal(capturedBodies.length, 1);
  assert.equal(capturedBodies[0].url, TEST_ENV.GOOGLE_APPS_SCRIPT_URL);
  assert.equal(capturedBodies[0].body.secret, TEST_ENV.GOOGLE_APPS_SCRIPT_SHARED_SECRET);
  assert.equal(capturedBodies[0].body.to, 'alice@example.com');
  assert.equal(capturedBodies[0].body.subject, 'PrasaTek SpendFlow Email Verification');
  assert.ok(capturedBodies[0].body.htmlBody);
  assert.ok(capturedBodies[0].body.textBody);
  assert.equal(auth._updatedUsers.size, 0); // NEVER marked verified merely because email was sent

  // Confirm stored OTP challenge contains ONLY hashed OTP, never plaintext 6-digit code
  const ch = db._store.get(`otpChallenges/${data.challengeId}`);
  assert.ok(ch);
  assert.ok(/^[0-9a-f]{64}$/.test(ch.otpHash));
  assert.equal(ch.otp, undefined);
});

test('5-8. Apps Script mailer: valid request, invalid recipient, unavailable/timeout, wrong shared secret, quota error', async () => {
  // 5. Valid request
  const okRes = await sendViaAppsScript(
    { to: 'user@example.com', subject: 'Hello', htmlBody: '<p>Hi</p>', textBody: 'Hi' },
    {
      env: TEST_ENV,
      fetchImpl: async () => new Response(JSON.stringify({ ok: true, id: 'm1' }), { status: 200 })
    }
  );
  assert.equal(okRes.accepted, true);

  // 6. Invalid recipient
  const badTo = await sendViaAppsScript(
    { to: 'not-an-email', subject: 'Hello', htmlBody: '<p>Hi</p>', textBody: 'Hi' },
    { env: TEST_ENV, fetchImpl: async () => { throw new Error('Should not be called'); } }
  );
  assert.equal(badTo.accepted, false);
  assert.equal(badTo.errorCode, 'invalid_recipient');

  // 7. Apps Script unavailable / network failure
  const netDown = await sendViaAppsScript(
    { to: 'user@example.com', subject: 'Hello', htmlBody: '<p>Hi</p>', textBody: 'Hi' },
    { env: TEST_ENV, fetchImpl: async () => { throw new Error('ECONNREFUSED'); } }
  );
  assert.equal(netDown.accepted, false);
  assert.equal(netDown.errorCode, 'network_error');
  assert.equal(netDown.statusCode, 503);

  // Timeout failure
  const timedOut = await sendViaAppsScript(
    { to: 'user@example.com', subject: 'Hello', htmlBody: '<p>Hi</p>', textBody: 'Hi' },
    {
      env: TEST_ENV,
      timeoutMs: 25,
      fetchImpl: async (_url, init) => new Promise((_resolve, reject) => {
        init.signal.addEventListener('abort', () => {
          const e = new Error('aborted');
          e.name = 'AbortError';
          reject(e);
        });
      })
    }
  );
  assert.equal(timedOut.accepted, false);
  assert.equal(timedOut.errorCode, 'timeout');
  assert.equal(timedOut.statusCode, 504);

  // 8. Wrong shared secret rejected
  const badSecret = await sendViaAppsScript(
    { to: 'user@example.com', subject: 'Hello', htmlBody: '<p>Hi</p>', textBody: 'Hi' },
    {
      env: TEST_ENV,
      fetchImpl: async () => new Response(JSON.stringify({ ok: false, error: 'Invalid secret' }), { status: 403 })
    }
  );
  assert.equal(badSecret.accepted, false);
  assert.equal(badSecret.errorCode, 'invalid_secret');

  // Daily quota exceeded
  const quota = await sendViaAppsScript(
    { to: 'user@example.com', subject: 'Hello', htmlBody: '<p>Hi</p>', textBody: 'Hi' },
    {
      env: TEST_ENV,
      fetchImpl: async () => new Response(JSON.stringify({ ok: false, error: 'Service invoked too many times for one day: email' }), { status: 429 })
    }
  );
  assert.equal(quota.accepted, false);
  assert.equal(quota.errorCode, 'quota_exceeded');
  assert.equal(quota.statusCode, 429);

  // Untrusted SSRF URL blocked
  const badUrl = await sendViaAppsScript(
    { to: 'user@example.com', subject: 'Hello', htmlBody: '<p>Hi</p>', textBody: 'Hi' },
    {
      env: { ...TEST_ENV, GOOGLE_APPS_SCRIPT_URL: 'https://evil.example.com/hook' },
      fetchImpl: async () => { throw new Error('Should not be called'); }
    }
  );
  assert.equal(badUrl.accepted, false);
  assert.equal(badUrl.errorCode, 'not_configured');
});

test('9-10. OTP expiry, emailHash binding, single-use enforcement, and trusted post-OTP Firebase verification', async () => {
  const db = createFakeFirestore();
  const auth = createFakeAuth({
    'tok-u1': { uid: 'u1', email: 'user1@example.com', email_verified: false },
    'tok-u1-changed': { uid: 'u1', email: 'other@example.com', email_verified: false }
  });
  let currentNow = 1_735_300_000_000;
  const verifyHandler = createVerifyOtpHandler({ auth, db, env: TEST_ENV, now: () => currentNow });

  // Seed valid challenge hashed with OTP_HASH_SECRET
  const chId = 'ch_valid_1';
  const otp = '482913';
  await db.collection('otpChallenges').doc(chId).set({
    challengeId: chId,
    uid: 'u1',
    emailHash: hashKey('recipient', 'user1@example.com', TEST_ENV.OTP_HASH_SECRET),
    purpose: 'register_verify',
    otpHash: hashOtp(otp, chId, 'u1', TEST_ENV.OTP_HASH_SECRET),
    attempts: 0,
    maxAttempts: 5,
    consumed: false,
    expiresAtMs: currentNow + 600_000
  });

  // Email change mismatch rejected BEFORE consuming the code
  let res = makeRes();
  await verifyHandler(makeReq({ headers: { authorization: 'Bearer tok-u1-changed' }, body: { challengeId: chId, otp } }), res);
  assert.equal(res.statusCode, 403);
  assert.equal(res.json().error, 'email_mismatch');
  assert.equal(auth._updatedUsers.size, 0);

  // First valid use succeeds, marks customEmailVerified AND calls Admin updateUser({ emailVerified: true })
  res = makeRes();
  await verifyHandler(makeReq({ headers: { authorization: 'Bearer tok-u1' }, body: { challengeId: chId, otp } }), res);
  assert.equal(res.statusCode, 200);
  assert.equal(res.json().customEmailVerified, true);
  assert.equal(res.json().firebaseEmailVerified, true);
  assert.deepEqual(auth._updatedUsers.get('u1'), { emailVerified: true });

  // 10. Duplicate use fails with 409
  res = makeRes();
  await verifyHandler(makeReq({ headers: { authorization: 'Bearer tok-u1' }, body: { challengeId: chId, otp } }), res);
  assert.equal(res.statusCode, 409);
  assert.equal(res.json().error, 'otp_already_used');

  // 9. Expired OTP fails with 410
  const expId = 'ch_expired_1';
  await db.collection('otpChallenges').doc(expId).set({
    challengeId: expId,
    uid: 'u1',
    emailHash: hashKey('recipient', 'user1@example.com', TEST_ENV.OTP_HASH_SECRET),
    purpose: 'register_verify',
    otpHash: hashOtp('123456', expId, 'u1', TEST_ENV.OTP_HASH_SECRET),
    attempts: 0,
    maxAttempts: 5,
    consumed: false,
    expiresAtMs: currentNow + 60_000
  });
  currentNow += 120_000;
  res = makeRes();
  await verifyHandler(makeReq({ headers: { authorization: 'Bearer tok-u1' }, body: { challengeId: expId, otp: '123456' } }), res);
  assert.equal(res.statusCode, 410);
  assert.equal(res.json().error, 'otp_expired');
});

test('11. Resend cooldown returns 429 with Retry-After and cleans up failed delivery challenge', async () => {
  const db = createFakeFirestore();
  const auth = createFakeAuth({
    'tok-cd': { uid: 'uid_cd', email: 'cooldown@example.com', email_verified: false }
  });
  let nowMs = 1_735_300_000_000;
  const okFetch = async () => new Response(JSON.stringify({ ok: true, id: 'ok1' }), { status: 200 });
  const handler = createRequestOtpHandler({ auth, db, env: TEST_ENV, fetchImpl: okFetch, now: () => nowMs });

  let res = makeRes();
  await handler(makeReq({ headers: { authorization: 'Bearer tok-cd' } }), res);
  assert.equal(res.statusCode, 200);

  // Immediate repeat within 60s returns 429
  nowMs += 10_000;
  res = makeRes();
  await handler(makeReq({ headers: { authorization: 'Bearer tok-cd' } }), res);
  assert.equal(res.statusCode, 429);
  assert.equal(res.json().error, 'resend_cooldown');
  assert.equal(res.json().retryAfterSeconds, 50);
  assert.equal(res.getHeader('retry-after'), '50');

  // After 61s, retry succeeds
  nowMs += 51_000;
  res = makeRes();
  await handler(makeReq({ headers: { authorization: 'Bearer tok-cd' } }), res);
  assert.equal(res.statusCode, 200);

  // Delivery failure invalidates challenge instead of falsely succeeding
  const failHandler = createRequestOtpHandler({
    auth,
    db,
    env: TEST_ENV,
    fetchImpl: async () => new Response(JSON.stringify({ ok: false, error: 'down' }), { status: 500 }),
    now: () => nowMs + 70_000
  });
  const countBefore = Array.from(db._store.keys()).filter((k) => k.startsWith('otpChallenges/')).length;
  res = makeRes();
  await failHandler(makeReq({ headers: { authorization: 'Bearer tok-cd' } }), res);
  assert.equal(res.statusCode, 502);
  assert.equal(res.json().emailAccepted, false);
  const countAfter = Array.from(db._store.keys()).filter((k) => k.startsWith('otpChallenges/')).length;
  assert.equal(countAfter, countBefore);
});

test('12-13. Android & Web client contract on send-verification and password-reset endpoints', async () => {
  const db = createFakeFirestore();
  const auth = createFakeAuth({
    'tok-android': { uid: 'uid_and', email: 'android@example.com', email_verified: false },
    'tok-web': { uid: 'uid_web', email: 'web@example.com', email_verified: false }
  });
  const sent = [];
  const fetchImpl = async (_url, init) => {
    sent.push(JSON.parse(init.body));
    return new Response(JSON.stringify({ ok: true, id: `m_${sent.length}` }), { status: 200 });
  };
  const sendVerify = createSendVerificationHandler({ auth, db, env: TEST_ENV, fetchImpl, now: () => 1_735_300_000_000 });
  const pwdReset = createPasswordResetHandler({ auth, db, env: TEST_ENV, fetchImpl, now: () => 1_735_300_000_000 });

  // 12. Android verification link request
  let res = makeRes();
  await sendVerify(makeReq({
    headers: { authorization: 'Bearer tok-android', 'x-client-platform': 'android' },
    body: {}
  }), res);
  assert.equal(res.statusCode, 200);
  assert.equal(res.json().emailAccepted, true);
  assert.equal(res.json().firebaseEmailVerified, false);

  // 13. Web verification link request with strict origin CORS reflection (never '*')
  res = makeRes();
  await sendVerify(makeReq({
    headers: {
      authorization: 'Bearer tok-web',
      'x-client-platform': 'web',
      origin: 'https://prasatek-spendflow.vercel.app'
    },
    body: {}
  }), res);
  assert.equal(res.statusCode, 200);
  assert.equal(res.getHeader('access-control-allow-origin'), 'https://prasatek-spendflow.vercel.app');

  // Password reset hides non-existent accounts with identical non-enumerating generic response
  res = makeRes();
  await pwdReset(makeReq({ body: { email: 'missing@example.com' } }), res);
  assert.equal(res.statusCode, 200);
  const missingBody = res.json();
  assert.equal(missingBody.ok, true);
  assert.equal(missingBody.provider, 'google_apps_script');
  assert.equal(missingBody.message, GENERIC_RESET_MESSAGE);
  assert.equal('emailAccepted' in missingBody, false);

  // Password reset delivers via Apps Script for valid account and returns IDENTICAL generic response
  res = makeRes();
  await pwdReset(makeReq({ headers: { 'x-forwarded-for': '203.0.113.25' }, body: { email: 'web@example.com' } }), res);
  assert.equal(res.statusCode, 200);
  const existingBody = res.json();
  assert.deepEqual(existingBody, missingBody);
  assert.equal(sent.length, 3);
  assert.equal(sent[2].secret, TEST_ENV.GOOGLE_APPS_SCRIPT_SHARED_SECRET);
  assert.equal(sent[2].to, 'web@example.com');
  assert.ok(sent[2].htmlBody.includes('Reset Password'));
  assert.ok(sent[2].htmlBody.includes('prasateksystemsolutions@gmail.com'));
  assert.ok(sent[2].textBody.includes('https://spendwise-63ade.firebaseapp.com/__/auth/action?mode=resetPassword'));
  assert.ok(!JSON.stringify(existingBody).includes('oobCode='));
});

test('14. Placeholder tokens rejected with friendly messages (no technical jargon leaked)', async () => {
  const db = createFakeFirestore();
  let verifyCalled = false;
  const auth = {
    async verifyIdToken() {
      verifyCalled = true;
      throw new Error('Should not be called for placeholder tokens');
    }
  };
  const handler = createRequestOtpHandler({
    auth,
    db,
    env: TEST_ENV,
    fetchImpl: async () => { throw new Error('Should not send email'); },
    now: () => 1_735_300_000_000
  });

  const placeholders = [
    'Bearer Firebase ID Token',
    'Bearer <idToken>',
    'Bearer <Firebase ID Token>',
    'Bearer null',
    'Bearer undefined'
  ];

  for (const header of placeholders) {
    const res = makeRes();
    await handler(makeReq({ headers: { authorization: header } }), res);
    assert.equal(res.statusCode, 401);
    const body = res.json();
    assert.equal(body.error, 'invalid_token');
    assert.ok(body.message && !/firebase id token|bearer|authorization/i.test(body.message), `Leaked technical wording: ${body.message}`);
  }
  assert.equal(verifyCalled, false);
});

test('15. Admin SDK credential errors return 503 server_auth_unconfigured instead of 401 invalid_token', async () => {
  const db = createFakeFirestore();
  const credErr = Object.assign(new Error('Could not load the default credentials.'), { code: 'app/invalid-credential' });
  const auth = {
    async verifyIdToken() {
      throw credErr;
    }
  };
  const handler = createRequestOtpHandler({
    auth,
    db,
    env: TEST_ENV,
    fetchImpl: async () => { throw new Error('Should not send email'); },
    now: () => 1_735_300_000_000
  });

  const res = makeRes();
  await handler(makeReq({ headers: { authorization: 'Bearer header.payload.signature' } }), res);
  assert.equal(res.statusCode, 503);
  const body = res.json();
  assert.equal(body.error, 'server_auth_unconfigured');
  assert.ok(body.message && !/firebase id token|bearer|default credentials/i.test(body.message), `Leaked technical wording: ${body.message}`);
});

test('16. Newly registered unverified user token succeeds and sends hashed OTP via Apps Script', async () => {
  const db = createFakeFirestore();
  const jwt = 'eyJhbGciOiJSUzI1NiJ9.eyJ1aWQiOiJuZXdfdXNlciJ9.c2lnbmF0dXJl';
  const auth = createFakeAuth({
    [jwt]: { uid: 'uid_new_reg', email: 'newuser@example.com', email_verified: false }
  });
  const sent = [];
  const handler = createRequestOtpHandler({
    auth,
    db,
    env: TEST_ENV,
    fetchImpl: async (url, init) => {
      sent.push({ url, body: JSON.parse(init.body) });
      return new Response(JSON.stringify({ ok: true, id: 'gas_new_1' }), { status: 200 });
    },
    now: () => 1_735_300_000_000
  });

  const res = makeRes();
  await handler(makeReq({ headers: { authorization: `Bearer ${jwt}` }, body: {} }), res);
  assert.equal(res.statusCode, 200);
  const data = res.json();
  assert.equal(data.ok, true);
  assert.equal(data.emailAccepted, true);
  assert.equal(data.firebaseEmailVerified, false);
  assert.equal(sent.length, 1);
  assert.equal(sent[0].body.to, 'newuser@example.com');
  assert.equal(sent[0].body.secret, TEST_ENV.GOOGLE_APPS_SCRIPT_SHARED_SECRET);
  assert.equal(auth._updatedUsers.size, 0);
});

const FAKE_PEM_ESCAPED = '-----BEGIN PRIVATE KEY-----\\nMIIEvQIBADANBgkqhkiG9w0BAQEFAASCBKcwggSj\\n-----END PRIVATE KEY-----\\n';
const FAKE_PEM_DOUBLE_ESCAPED = '-----BEGIN PRIVATE KEY-----\\\\nMIIEvQIBADANBgkqhkiG9w0BAQEFAASCBKcwggSj\\\\n-----END PRIVATE KEY-----\\\\n';

test('17. Firebase Admin SDK refuses metadata-server fallback on Vercel and validates credentials strictly', () => {
  let appDefaultCalled = false;
  let initCalls = 0;
  let certArgs = null;
  const fakeApps = [];

  const makeFakeSdk = () => ({
    getApps: () => fakeApps,
    cert: (cfg) => {
      certArgs = cfg;
      return { type: 'cert', ...cfg };
    },
    applicationDefault: () => {
      appDefaultCalled = true;
      return { type: 'adc' };
    },
    initializeApp: (cfg) => {
      initCalls += 1;
      const app = { name: '[DEFAULT]', options: cfg };
      fakeApps.push(app);
      return app;
    },
    getAuth: (app) => ({ _app: app, verifyIdToken: async () => ({}) }),
    getFirestore: (app, dbId) => ({ _app: app, _dbId: dbId }),
    FieldValue: { serverTimestamp: () => 'TS' }
  });

  // Missing creds on Vercel MUST throw instead of calling applicationDefault()
  assert.equal(isGcpManagedRuntime({ VERCEL: '1', GOOGLE_APPLICATION_CREDENTIALS: '/tmp/fake.json' }), false);
  assert.throws(
    () => getFirebaseAdmin({ env: { VERCEL: '1', VERCEL_ENV: 'production' }, adminSdk: makeFakeSdk() }),
    (err) => err instanceof FirebaseAdminConfigError && err.code === 'firebase_admin_missing_credentials' && err.statusCode === 503
  );
  assert.equal(appDefaultCalled, false);
  assert.equal(initCalls, 0);

  // Partial individual env vars MUST throw firebase_admin_incomplete_credentials
  assert.throws(
    () => parseServiceAccountFromEnv({ FIREBASE_CLIENT_EMAIL: 'svc@spendwise-63ade.iam.gserviceaccount.com' }),
    (err) => err instanceof FirebaseAdminConfigError && err.code === 'firebase_admin_incomplete_credentials'
  );

  // Invalid JSON MUST throw firebase_admin_invalid_json
  assert.throws(
    () => parseServiceAccountFromEnv({ FIREBASE_SERVICE_ACCOUNT_JSON: '{not-valid-json' }),
    (err) => err instanceof FirebaseAdminConfigError && err.code === 'firebase_admin_invalid_json'
  );

  // Wrong project ID MUST throw firebase_admin_project_mismatch
  assert.throws(
    () => parseServiceAccountFromEnv({
      FIREBASE_SERVICE_ACCOUNT_JSON: JSON.stringify({
        project_id: 'other-project-id',
        client_email: 'firebase-adminsdk@other-project-id.iam.gserviceaccount.com',
        private_key: FAKE_PEM_ESCAPED
      })
    }),
    (err) => err instanceof FirebaseAdminConfigError && err.code === 'firebase_admin_project_mismatch'
  );

  // Missing PEM markers MUST throw firebase_admin_invalid_private_key
  assert.throws(
    () => parseServiceAccountFromEnv({
      FIREBASE_PROJECT_ID: EXPECTED_PROJECT_ID,
      FIREBASE_CLIENT_EMAIL: 'firebase-adminsdk@spendwise-63ade.iam.gserviceaccount.com',
      FIREBASE_PRIVATE_KEY: 'not-a-pem-key'
    }),
    (err) => err instanceof FirebaseAdminConfigError && err.code === 'firebase_admin_invalid_private_key'
  );

  // Valid FIREBASE_SERVICE_ACCOUNT_JSON initializes with cert({ projectId, clientEmail, privateKey }) and real newlines
  const jsonEnv = {
    VERCEL: '1',
    FIREBASE_SERVICE_ACCOUNT_JSON: JSON.stringify({
      project_id: EXPECTED_PROJECT_ID,
      client_email: 'firebase-adminsdk@spendwise-63ade.iam.gserviceaccount.com',
      private_key: FAKE_PEM_ESCAPED
    })
  };
  const sdk = makeFakeSdk();
  getFirebaseAdmin({ env: jsonEnv, adminSdk: sdk });
  assert.equal(initCalls, 1);
  assert.equal(certArgs.projectId, EXPECTED_PROJECT_ID);
  assert.equal(certArgs.clientEmail, 'firebase-adminsdk@spendwise-63ade.iam.gserviceaccount.com');
  assert.ok(certArgs.privateKey.includes('-----BEGIN PRIVATE KEY-----\nMIIEvQIB'));
  assert.ok(!certArgs.privateKey.includes('\\n'));

  // Calling again reuses the existing Firebase Admin app instance (never initializes a duplicate app)
  getFirebaseAdmin({ env: jsonEnv, adminSdk: sdk });
  assert.equal(initCalls, 1);
  assert.equal(appDefaultCalled, false);
});

test('18. Separate Vercel env vars with surrounding quotes and double-escaped newlines parse cleanly', () => {
  const parsed = parseServiceAccountFromEnv({
    FIREBASE_PROJECT_ID: `"${EXPECTED_PROJECT_ID}"`,
    FIREBASE_CLIENT_EMAIL: '"firebase-adminsdk@spendwise-63ade.iam.gserviceaccount.com"',
    FIREBASE_PRIVATE_KEY: `"${FAKE_PEM_DOUBLE_ESCAPED}"`
  });
  assert.equal(parsed.source, 'env_vars');
  assert.equal(parsed.credentials.projectId, EXPECTED_PROJECT_ID);
  assert.equal(parsed.credentials.clientEmail, 'firebase-adminsdk@spendwise-63ade.iam.gserviceaccount.com');
  assert.ok(parsed.credentials.privateKey.includes('-----BEGIN PRIVATE KEY-----\nMIIEvQIB'));
  assert.ok(!parsed.credentials.privateKey.includes('\\n'));
});

test('19. request-otp returns 503 server_auth_unconfigured (not 401) when Vercel Admin creds are missing', async () => {
  const handler = createRequestOtpHandler({
    env: { ...TEST_ENV, VERCEL: '1', VERCEL_ENV: 'production' },
    fetchImpl: async () => { throw new Error('Should not call Apps Script'); },
    now: () => 1_735_300_000_000
  });
  const jwt = 'eyJhbGciOiJSUzI1NiJ9.eyJ1aWQiOiJuZXdfdXNlciJ9.c2lnbmF0dXJl';
  const res = makeRes();
  await handler(makeReq({ headers: { authorization: `Bearer ${jwt}` }, body: {} }), res);
  assert.equal(res.statusCode, 503);
  const body = res.json();
  assert.equal(body.error, 'server_auth_unconfigured');
  assert.ok(!/private_key|service account|default credentials|firebase id token/i.test(body.message));
});

test('20. Centralized Apps Script email templates escape HTML, validate HTTPS URLs, and include branding + reply-to', () => {
  assert.equal(DEFAULT_REPLY_TO_EMAIL, 'prasateksystemsolutions@gmail.com');
  for (const key of [
    'registration_otp',
    'email_verification',
    'password_reset',
    'admin_password_reset',
    'account_notification',
    'admin_notification',
    'diagnostic_test'
  ]) {
    assert.equal(typeof EMAIL_TEMPLATES[key], 'function');
  }

  const xssTpl = buildTemplateEmail('account_notification', {
    subject: 'Alert',
    heading: '<script>alert(1)</script>',
    message: 'Body <b>text</b>\n\nSecond paragraph',
    actionLabel: 'Open',
    actionUrl: 'javascript:alert(1)',
    securityNotice: 'Keep your account safe.',
    displayName: 'Alice <img src=x>'
  });
  assert.ok(!xssTpl.htmlBody.includes('<script>'));
  assert.ok(!xssTpl.htmlBody.includes('javascript:alert(1)'));
  assert.ok(xssTpl.htmlBody.includes('&lt;script&gt;alert(1)&lt;/script&gt;'));
  assert.ok(xssTpl.htmlBody.includes('PrasaTek SpendFlow'));
  assert.ok(xssTpl.htmlBody.includes('prasateksystemsolutions@gmail.com'));
  assert.ok(xssTpl.htmlBody.includes('Security Notice:'));
  assert.ok(xssTpl.textBody.includes('prasateksystemsolutions@gmail.com'));

  const resetTpl = buildTemplateEmail('password_reset', {
    resetLink: 'https://spendwise-63ade.firebaseapp.com/__/auth/action?mode=resetPassword&oobCode=abc123'
  });
  assert.ok(resetTpl.htmlBody.includes('Reset Password'));
  assert.ok(resetTpl.htmlBody.includes('https://spendwise-63ade.firebaseapp.com/__/auth/action?mode=resetPassword&amp;oobCode=abc123'));
  assert.ok(resetTpl.textBody.includes('https://spendwise-63ade.firebaseapp.com/__/auth/action?mode=resetPassword&oobCode=abc123'));
});

test('21. Admin-initiated password reset enforces admin claim, audits without link, retries continue-URI, validates email, and rate-limits', async () => {
  const db = createFakeFirestore();
  let callCount = 0;
  const auth = {
    async verifyIdToken(token, checkRevoked) {
      assert.equal(checkRevoked, true);
      if (token === 'tok-super') return { uid: 'uid_super', email: 'admin@prasatek.lk', email_verified: true, admin: true, superAdmin: true, role: 'superadmin' };
      if (token === 'tok-user') return { uid: 'uid_user', email: 'user@example.com', email_verified: true, role: 'user' };
      throw Object.assign(new Error('invalid'), { code: 'auth/argument-error' });
    },
    async generatePasswordResetLink(_email, actionSettings) {
      callCount += 1;
      if (actionSettings) {
        throw Object.assign(new Error('Unauthorized continue URI'), { code: 'auth/unauthorized-continue-uri' });
      }
      return 'https://spendwise-63ade.firebaseapp.com/__/auth/action?mode=resetPassword&oobCode=secret_reset_code';
    }
  };
  const sent = [];
  const fetchImpl = async (_url, init) => {
    sent.push(JSON.parse(init.body));
    return new Response(JSON.stringify({ ok: true, id: `adm_${sent.length}` }), { status: 200 });
  };
  const handler = createPasswordResetHandler({ auth, db, env: TEST_ENV, fetchImpl, now: () => 1_735_300_000_000 });

  // Non-admin blocked from source: 'admin'
  let res = makeRes();
  await handler(makeReq({ headers: { authorization: 'Bearer tok-user' }, body: { email: 'victim@example.com', source: 'admin' } }), res);
  assert.equal(res.statusCode, 403);

  // Invalid email format rejected safely
  res = makeRes();
  await handler(makeReq({ body: { email: 'not-an-email' } }), res);
  assert.equal(res.statusCode, 400);
  assert.equal(res.json().error, 'invalid_recipient');

  // Admin reset succeeds, retries without unauthorized continue URI, sends via Apps Script, logs audit without link
  res = makeRes();
  await handler(makeReq({ headers: { authorization: 'Bearer tok-super' }, body: { email: 'target@example.com', source: 'admin' } }), res);
  assert.equal(res.statusCode, 200);
  assert.equal(res.json().emailAccepted, true);
  assert.equal(res.json().provider, 'google_apps_script');
  assert.equal(callCount, 2);
  assert.equal(sent.length, 1);
  assert.ok(sent[0].htmlBody.includes('administrator initiated a password reset'));
  assert.equal(sent[0].secret, TEST_ENV.GOOGLE_APPS_SCRIPT_SHARED_SECRET);

  const auditEntries = Array.from(db._store.entries()).filter(([k]) => k.startsWith('auditLogs/')).map(([, v]) => v);
  assert.equal(auditEntries.length, 1);
  assert.equal(auditEntries[0].action, 'PASSWORD_RESET_EMAIL');
  assert.ok(!JSON.stringify(auditEntries[0]).includes('secret_reset_code'));

  const mailLogs = Array.from(db._store.entries()).filter(([k]) => k.startsWith('emailDeliveryLogs/')).map(([, v]) => v);
  assert.equal(mailLogs.length, 1);
  assert.equal(mailLogs[0].accepted, true);
  assert.equal(mailLogs[0].status, 'accepted');
  assert.ok(!JSON.stringify(mailLogs[0]).includes('secret_reset_code'));

  // Repeat within cooldown returns 429 rate_limited
  res = makeRes();
  await handler(makeReq({ headers: { authorization: 'Bearer tok-super' }, body: { email: 'target@example.com', source: 'admin' } }), res);
  assert.equal(res.statusCode, 429);
  assert.equal(res.json().error, 'rate_limited');
});

test('22. Web frontend and Cloud Functions contain zero direct Firebase client email sends or Resend fallback', () => {
  const root = path.resolve(__dirname, '..', '..');
  const firebaseSvc = fs.readFileSync(path.join(root, 'js', 'firebase-service.js'), 'utf8');
  const functionsJs = fs.readFileSync(path.join(root, 'functions', 'index.js'), 'utf8');
  const envExample = fs.readFileSync(path.join(root, '.env.example'), 'utf8');

  assert.ok(!firebaseSvc.includes('sendPasswordResetEmail'), 'Web firebase-service.js must not import/call sendPasswordResetEmail');
  assert.ok(!firebaseSvc.includes('sendEmailVerification'), 'Web firebase-service.js must not import/call sendEmailVerification');
  assert.ok(firebaseSvc.includes("'/api/auth/password-reset'"));
  assert.ok(firebaseSvc.includes("'/api/auth/send-verification'"));
  assert.ok(firebaseSvc.includes("source: 'admin'"));
  assert.ok(firebaseSvc.includes('applyActionCode'), 'Action code verification handling must remain intact');

  assert.ok(!functionsJs.includes('api.resend.com'), 'Cloud Functions must not fall back to Resend');
  assert.ok(!functionsJs.includes('use_firebase_client'), 'Cloud Functions must not direct clients to Firebase default email');
  assert.ok(!envExample.includes('RESEND_API_KEY'));
});
