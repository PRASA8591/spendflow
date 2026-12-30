const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { Readable } = require('node:stream');

const rbac = require('../../api/_lib/rbacService');
const { createUsersHandler } = require('../../api/_admin/users');
const { createRolesHandler } = require('../../api/_admin/roles');
const { createSecurityHandler } = require('../../api/_admin/security');

function createMockFirestore(seed = {}) {
  const store = new Map();
  for (const [col, docs] of Object.entries(seed)) {
    const colMap = new Map();
    for (const [id, data] of Object.entries(docs)) {
      colMap.set(id, structuredClone(data));
    }
    store.set(col, colMap);
  }
  let autoSeq = 1;
  const ensureCol = (name) => {
    if (!store.has(name)) store.set(name, new Map());
    return store.get(name);
  };
  const makeSnap = (id, data) => ({
    id,
    exists: data !== undefined,
    data: () => (data === undefined ? undefined : structuredClone(data))
  });
  const makeQuery = (colName, sortField = null, sortDir = 'asc', limitNum = null) => ({
    orderBy(field, dir = 'asc') {
      return makeQuery(colName, field, dir, limitNum);
    },
    limit(n) {
      return makeQuery(colName, sortField, sortDir, n);
    },
    async get() {
      const col = ensureCol(colName);
      let items = Array.from(col.entries()).map(([id, data]) => ({ id, data }));
      if (sortField) {
        items.sort((a, b) => {
          const av = Date.parse(a.data?.[sortField] || '') || 0;
          const bv = Date.parse(b.data?.[sortField] || '') || 0;
          return sortDir === 'desc' ? bv - av : av - bv;
        });
      }
      if (limitNum) items = items.slice(0, limitNum);
      return { docs: items.map((it) => makeSnap(it.id, it.data)) };
    }
  });
  return {
    _store: store,
    collection(colName) {
      return {
        ...makeQuery(colName),
        async add(data) {
          const id = `doc_${autoSeq++}`;
          ensureCol(colName).set(id, structuredClone(data));
          return { id };
        },
        doc(id) {
          return {
            async get() {
              const col = ensureCol(colName);
              return makeSnap(id, col.get(id));
            },
            async set(data, opts = {}) {
              const col = ensureCol(colName);
              const existing = col.get(id) || {};
              col.set(id, opts.merge ? { ...existing, ...structuredClone(data) } : structuredClone(data));
            },
            async delete() {
              ensureCol(colName).delete(id);
            }
          };
        }
      };
    }
  };
}

function createMockAuth(seedUsers = {}, tokens = {}) {
  const users = new Map();
  const revoked = [];
  for (const [uid, u] of Object.entries(seedUsers)) {
    users.set(uid, structuredClone(u));
  }
  let seq = 1;
  return {
    _users: users,
    _revoked: revoked,
    async verifyIdToken(token) {
      const decoded = tokens[token];
      if (!decoded) {
        const err = new Error('Invalid token');
        err.code = 'auth/argument-error';
        throw err;
      }
      return structuredClone(decoded);
    },
    async listUsers() {
      return { users: Array.from(users.values()).map((u) => structuredClone(u)) };
    },
    async getUser(uid) {
      const u = users.get(uid);
      if (!u) {
        const err = new Error('Not found');
        err.code = 'auth/user-not-found';
        throw err;
      }
      return structuredClone(u);
    },
    async createUser(payload) {
      for (const u of users.values()) {
        if (u.email === payload.email) {
          const err = new Error('Exists');
          err.code = 'auth/email-already-exists';
          throw err;
        }
      }
      const uid = `created_${seq++}`;
      const rec = {
        uid,
        email: payload.email,
        displayName: payload.displayName || '',
        emailVerified: Boolean(payload.emailVerified),
        disabled: Boolean(payload.disabled),
        customClaims: {},
        providerData: [{ providerId: 'password' }],
        metadata: { creationTime: new Date().toISOString(), lastSignInTime: null }
      };
      users.set(uid, rec);
      return structuredClone(rec);
    },
    async updateUser(uid, updates) {
      const u = users.get(uid);
      if (!u) {
        const err = new Error('Not found');
        err.code = 'auth/user-not-found';
        throw err;
      }
      Object.assign(u, updates);
      return structuredClone(u);
    },
    async setCustomUserClaims(uid, claims) {
      const u = users.get(uid);
      if (!u) throw new Error('missing');
      u.customClaims = structuredClone(claims);
    },
    async revokeRefreshTokens(uid) {
      revoked.push(uid);
    },
    async deleteUser(uid) {
      if (!users.has(uid)) {
        const err = new Error('Not found');
        err.code = 'auth/user-not-found';
        throw err;
      }
      users.delete(uid);
    }
  };
}

async function invoke(handler, body = {}, token = '') {
  const headers = {};
  if (token) headers.authorization = `Bearer ${token}`;
  const req = Readable.from([JSON.stringify(body)]);
  req.method = 'POST';
  req.headers = headers;
  req.body = body;

  let statusCode = 200;
  let out = '';
  const res = {
    setHeader() {},
    get statusCode() { return statusCode; },
    set statusCode(v) { statusCode = v; },
    end(chunk) { if (chunk) out += String(chunk); }
  };
  await handler(req, res);
  return { status: statusCode, json: out ? JSON.parse(out) : null };
}

function makeFixture() {
  const now = new Date().toISOString();
  const auth = createMockAuth(
    {
      super_1: {
        uid: 'super_1',
        email: 'admin@prasatek.lk',
        displayName: 'Super Admin',
        emailVerified: true,
        disabled: false,
        customClaims: { role: 'superadmin', admin: true, superAdmin: true, team: 'core' },
        providerData: [{ providerId: 'password' }],
        metadata: { creationTime: now, lastSignInTime: now }
      },
      admin_1: {
        uid: 'admin_1',
        email: 'ops@prasatek.lk',
        displayName: 'Ops Admin',
        emailVerified: true,
        disabled: false,
        customClaims: { role: 'admin', admin: true, superAdmin: false },
        providerData: [{ providerId: 'password' }],
        metadata: { creationTime: now, lastSignInTime: now }
      },
      user_1: {
        uid: 'user_1',
        email: 'customer@example.com',
        displayName: 'Customer One',
        emailVerified: false,
        disabled: false,
        customClaims: { role: 'user', tier: 'gold' },
        providerData: [{ providerId: 'google.com' }],
        metadata: { creationTime: '2026-10-01T10:00:00.000Z', lastSignInTime: now }
      }
    },
    {
      'tok.super.valid': { uid: 'super_1', email: 'admin@prasatek.lk', email_verified: true, role: 'superadmin', admin: true, superAdmin: true },
      'tok.admin.valid': { uid: 'admin_1', email: 'ops@prasatek.lk', email_verified: true, role: 'admin', admin: true, superAdmin: false },
      'tok.user.valid': { uid: 'user_1', email: 'customer@example.com', email_verified: false, role: 'user' }
    }
  );
  const db = createMockFirestore({
    userDirectory: {
      super_1: { userId: 'super_1', email: 'admin@prasatek.lk', displayName: 'Super Admin', role: 'superadmin', accountStatus: 'active', baseCurrency: 'LKR', createdAt: now },
      admin_1: { userId: 'admin_1', email: 'ops@prasatek.lk', displayName: 'Ops Admin', role: 'admin', accountStatus: 'active', baseCurrency: 'LKR', createdAt: now },
      user_1: { userId: 'user_1', email: 'customer@example.com', displayName: 'Customer One', role: 'user', accountStatus: 'active', baseCurrency: 'USD', createdAt: '2026-10-01T10:00:00.000Z' }
    },
    users: {
      user_1: { admin: false, role: 'user', transactionsCount: 42 }
    },
    tempAdminRateLimits: {
      hashed_ip_abc: { attempts: 3, lockedUntilMs: Date.now() + 60_000, ip: '203.0.113.99' }
    },
    emailDeliveryLogs: {
      m1: { status: 'sent', createdAt: now },
      m2: { status: 'failed', createdAt: now }
    }
  });
  const deps = { authOverride: auth, dbOverride: db, fieldValueOverride: { serverTimestamp: () => new Date().toISOString() } };
  return {
    auth,
    db,
    usersHandler: createUsersHandler(deps),
    rolesHandler: createRolesHandler(deps),
    securityHandler: createSecurityHandler(deps)
  };
}

test('RBAC helper redacts sensitive keys and preserves permission matrix integrity', () => {
  const sanitized = rbac.sanitizeForLog({
    email: 'a@b.com',
    password: 'secret-password',
    privateKey: '-----BEGIN',
    rawIp: '1.2.3.4',
    nested: { apiKey: 'xyz', ok: true }
  });
  assert.equal(sanitized.password, '[redacted]');
  assert.equal(sanitized.privateKey, '[redacted]');
  assert.equal(sanitized.rawIp, '[redacted]');
  assert.equal(sanitized.nested.apiKey, '[redacted]');
  assert.equal(sanitized.nested.ok, true);
  assert.equal(rbac.DEFAULT_ROLES.length, 4);
  assert.equal(rbac.isSuperAdminClaimSet({ role: 'admin', admin: true }), false);
  assert.equal(rbac.isSuperAdminClaimSet({ role: 'superadmin', admin: true, superAdmin: true }), true);
});

test('All Admin Control Center endpoints reject unauthenticated and normal users', async () => {
  const { usersHandler, rolesHandler, securityHandler } = makeFixture();

  const cases = [
    [usersHandler, { action: 'list' }],
    [rolesHandler, { action: 'list' }],
    [securityHandler, { action: 'overview' }]
  ];
  for (const [handler, payload] of cases) {
    const unauth = await invoke(handler, payload);
    assert.equal(unauth.status, 401);

    const normal = await invoke(handler, payload, 'tok.user.valid');
    assert.equal(normal.status, 403);
  }
});

test('Normal Admin cannot escalate to Super Admin or modify Super Admin role/accounts', async () => {
  const { usersHandler, rolesHandler } = makeFixture();

  const createSuper = await invoke(usersHandler, { action: 'create', email: 'hack@example.com', role: 'superadmin' }, 'tok.admin.valid');
  assert.equal(createSuper.status, 403);

  const promoteSelf = await invoke(usersHandler, { action: 'setRole', uid: 'admin_1', role: 'superadmin' }, 'tok.admin.valid');
  assert.equal(promoteSelf.status, 403);

  const suspendSuper = await invoke(usersHandler, { action: 'setStatus', uid: 'super_1', status: 'suspended' }, 'tok.admin.valid');
  assert.equal(suspendSuper.status, 403);

  const editSuperRole = await invoke(rolesHandler, { action: 'assignPermissions', roleId: 'superadmin', permissions: {} }, 'tok.admin.valid');
  assert.equal(editSuperRole.status, 403);
});

test('Last active Super Admin cannot be demoted, disabled, suspended, or deleted', async () => {
  const { usersHandler } = makeFixture();

  const demote = await invoke(usersHandler, { action: 'setRole', uid: 'super_1', role: 'admin' }, 'tok.super.valid');
  assert.equal(demote.status, 409);
  assert.equal(demote.json.error, 'last_superadmin');

  const selfSuspend = await invoke(usersHandler, { action: 'setStatus', uid: 'super_1', status: 'suspended' }, 'tok.super.valid');
  assert.equal(selfSuspend.status, 409);
  assert.equal(selfSuspend.json.error, 'self_lockout');

  const selfDelete = await invoke(usersHandler, { action: 'delete', uid: 'super_1' }, 'tok.super.valid');
  assert.equal(selfDelete.status, 409);
  assert.equal(selfDelete.json.error, 'self_delete');
});

test('Overview returns real computed statistics and chart series', async () => {
  const { usersHandler } = makeFixture();
  const res = await invoke(usersHandler, { action: 'overview' }, 'tok.super.valid');
  assert.equal(res.status, 200);
  assert.equal(res.json.stats.totalUsers, 3);
  assert.equal(res.json.stats.activeUsers, 3);
  assert.equal(res.json.stats.superAdmins, 1);
  assert.equal(res.json.stats.totalAdmins, 2);
  assert.equal(res.json.stats.registrationSeries.length, 14);
});

test('Full user lifecycle preserves unrelated claims, revokes tokens, and preserves financial records on delete', async () => {
  const { auth, db, usersHandler } = makeFixture();

  // Create
  const created = await invoke(usersHandler, { action: 'create', email: 'new@prasatek.lk', displayName: 'New Member', role: 'manager', baseCurrency: 'USD' }, 'tok.super.valid');
  assert.equal(created.status, 201);
  const newUid = created.json.user.uid;

  // Edit
  const updated = await invoke(usersHandler, { action: 'update', uid: newUid, displayName: 'Renamed Member', roleNote: 'Finance Ops' }, 'tok.super.valid');
  assert.equal(updated.status, 200);
  assert.equal(updated.json.user.displayName, 'Renamed Member');

  // Role change preserves unrelated custom claims (tier: 'gold')
  const roleRes = await invoke(usersHandler, { action: 'setRole', uid: 'user_1', role: 'manager' }, 'tok.super.valid');
  assert.equal(roleRes.status, 200);
  assert.equal(auth._users.get('user_1').customClaims.tier, 'gold');
  assert.equal(auth._users.get('user_1').customClaims.role, 'manager');

  // Suspend disables auth + revokes refresh tokens
  const susp = await invoke(usersHandler, { action: 'setStatus', uid: 'user_1', status: 'suspended', reason: 'Review' }, 'tok.super.valid');
  assert.equal(susp.status, 200);
  assert.equal(auth._users.get('user_1').disabled, true);
  assert.ok(auth._revoked.includes('user_1'));

  // Restore re-enables auth
  const restore = await invoke(usersHandler, { action: 'setStatus', uid: 'user_1', status: 'active' }, 'tok.super.valid');
  assert.equal(restore.status, 200);
  assert.equal(auth._users.get('user_1').disabled, false);

  // Safe delete preserves /users/{uid} financial fields
  const del = await invoke(usersHandler, { action: 'delete', uid: 'user_1' }, 'tok.super.valid');
  assert.equal(del.status, 200);
  assert.equal(del.json.financialRecordsPreserved, true);
  assert.equal(auth._users.has('user_1'), false);
  assert.equal(db._store.get('userDirectory').has('user_1'), false);
  assert.equal(db._store.get('users').get('user_1').transactionsCount, 42);
  assert.equal(db._store.get('users').get('user_1').accountDeleted, true);

  // Verify permanent audit entries with previousValue & newValue
  const auditDocs = Array.from(db._store.get('auditLogs').values());
  assert.ok(auditDocs.some((l) => l.action === 'USER_CREATE'));
  assert.ok(auditDocs.some((l) => l.action === 'ROLE_CHANGE' && l.previousValue?.role === 'user' && l.newValue?.role === 'manager'));
  assert.ok(auditDocs.some((l) => l.action === 'USER_SUSPEND'));
  assert.ok(auditDocs.some((l) => l.action === 'USER_DELETE'));
});

test('Custom role CRUD blocks deleting system roles and roles in use', async () => {
  const { rolesHandler, usersHandler } = makeFixture();

  const create = await invoke(rolesHandler, {
    action: 'create',
    name: 'Support Analyst',
    description: 'Read-only customer triage',
    permissions: { dashboard: ['view'], users: ['view'] }
  }, 'tok.super.valid');
  assert.equal(create.status, 201);
  const roleId = create.json.role.id;

  const delSystem = await invoke(rolesHandler, { action: 'delete', roleId: 'admin' }, 'tok.super.valid');
  assert.equal(delSystem.status, 403);

  await invoke(usersHandler, { action: 'setRole', uid: 'user_1', role: roleId }, 'tok.super.valid');
  const delInUse = await invoke(rolesHandler, { action: 'delete', roleId }, 'tok.super.valid');
  assert.equal(delInUse.status, 409);

  await invoke(usersHandler, { action: 'setRole', uid: 'user_1', role: 'user' }, 'tok.super.valid');
  const delUnused = await invoke(rolesHandler, { action: 'delete', roleId }, 'tok.super.valid');
  assert.equal(delUnused.status, 200);
});

test('Security Center sanitizes diagnostics and never exposes raw IPs or secrets', async () => {
  const { securityHandler, usersHandler } = makeFixture();
  await invoke(usersHandler, { action: 'setStatus', uid: 'user_1', status: 'suspended', reason: 'Audit' }, 'tok.super.valid');

  const sec = await invoke(securityHandler, { action: 'overview' }, 'tok.super.valid');
  assert.equal(sec.status, 200);
  assert.equal(sec.json.summary.failedTempAdminAttempts, 3);
  assert.equal(sec.json.summary.lockedTempAdminBuckets, 1);
  assert.equal(sec.json.summary.restrictedAccountsCount, 1);
  assert.equal(sec.json.summary.emailDeliverySummary.sent, 1);
  assert.equal(sec.json.summary.emailDeliverySummary.failed, 1);

  const rawText = JSON.stringify(sec.json);
  assert.equal(rawText.includes('203.0.113.99'), false);
  assert.equal(rawText.includes('hashed_ip_abc'), false);

  const logs = await invoke(securityHandler, { action: 'auditLogs', actionFilter: 'USER_SUSPEND' }, 'tok.super.valid');
  assert.equal(logs.status, 200);
  assert.equal(logs.json.total, 1);
});

test('Frontend Admin Control Center contains zero native alert/confirm/prompt dialogs', () => {
  const files = ['js/views-admin.js', 'js/views-admin-tabs.js', 'js/admin-modals.js', 'js/admin-api.js', 'js/admin-table.js', 'js/admin-charts.js'];
  for (const rel of files) {
    const src = fs.readFileSync(path.join(process.cwd(), rel), 'utf8');
    const codeOnly = src.replace(/\/\*[\s\S]*?\*\/|\/\/.*$/gm, '');
    assert.equal(/\b(window\.)?(alert|confirm|prompt)\s*\(/.test(codeOnly), false, `Native dialog call found in ${rel}`);
  }
  const modalSrc = fs.readFileSync(path.join(process.cwd(), 'js/admin-modals.js'), 'utf8');
  for (const fn of [
    'showSuccessModal',
    'showErrorModal',
    'showWarningModal',
    'showInfoModal',
    'showConfirmModal',
    'showDeleteConfirmModal',
    'openUserCreateModal',
    'openUserEditModal',
    'openRoleAssignModal',
    'openPermissionEditorModal',
    'openUserDetailModal',
    'openRoleEditorModal',
    'pushAdminToast'
  ]) {
    assert.ok(modalSrc.includes(fn), `Missing modal export: ${fn}`);
  }
});
