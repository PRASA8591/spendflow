/**
 * Shared RBAC, Permission Matrix, Audit Logging, and Admin Authorization Service.
 * Single source of truth for PrasaTek SpendFlow Enterprise Super Admin Control Center.
 *
 * Security invariants:
 * - Frontend visibility is never authorization; every admin API route enforces RBAC here.
 * - Normal admins/managers cannot assign, modify, or delete the Super Admin role or users.
 * - The last active Super Admin account can never be deleted, disabled, suspended, or demoted.
 * - Sensitive keys (passwords, tokens, private keys, secrets, raw IPs) are stripped from logs/responses.
 */

const { getFirebaseAdmin } = require('./firebaseAdmin');
const { verifyFirebaseRequest, AuthTokenError } = require('./verifyFirebaseToken');

const MODULES = ['dashboard', 'users', 'roles', 'permissions', 'security', 'audit', 'settings'];
const ACTIONS = ['view', 'create', 'edit', 'delete', 'manage', 'export'];

const MODULE_LABELS = {
  dashboard: 'Overview Dashboard',
  users: 'User Management',
  roles: 'Role Management',
  permissions: 'Permission Management',
  security: 'Security Center',
  audit: 'Audit Logs',
  settings: 'System Settings'
};

function makeAllPermissions() {
  const out = {};
  for (const mod of MODULES) {
    out[mod] = [...ACTIONS];
  }
  return out;
}

function makeEmptyPermissions() {
  const out = {};
  for (const mod of MODULES) {
    out[mod] = [];
  }
  return out;
}

const DEFAULT_ROLES = [
  {
    id: 'superadmin',
    name: 'Super Admin',
    description: 'Full unrestricted platform governance across users, RBAC, security, audit logs, and system settings.',
    isSystem: true,
    isProtected: true,
    priority: 100,
    permissions: makeAllPermissions()
  },
  {
    id: 'admin',
    name: 'Admin',
    description: 'Operational administrator for user management, monitoring, security events, and platform settings. Cannot manage Super Admin privileges.',
    isSystem: true,
    isProtected: false,
    priority: 80,
    permissions: {
      dashboard: ['view', 'export'],
      users: ['view', 'create', 'edit', 'delete', 'manage', 'export'],
      roles: ['view', 'export'],
      permissions: ['view'],
      security: ['view', 'manage', 'export'],
      audit: ['view', 'export'],
      settings: ['view', 'edit', 'manage']
    }
  },
  {
    id: 'manager',
    name: 'Manager',
    description: 'Read-oriented operations manager with export access to dashboard, user directory, security events, and audit logs.',
    isSystem: true,
    isProtected: false,
    priority: 50,
    permissions: {
      dashboard: ['view', 'export'],
      users: ['view', 'export'],
      roles: ['view'],
      permissions: ['view'],
      security: ['view'],
      audit: ['view', 'export'],
      settings: ['view']
    }
  },
  {
    id: 'user',
    name: 'Standard User',
    description: 'Standard SpendFlow customer account with access only to personal financial data.',
    isSystem: true,
    isProtected: false,
    priority: 10,
    permissions: makeEmptyPermissions()
  }
];

const DEFAULT_ROLE_MAP = new Map(DEFAULT_ROLES.map((r) => [r.id, r]));

const SENSITIVE_KEY_RE = /(password|secret|token|private.?key|api.?key|authorization|cookie|credential|raw.?ip|service.?account)/i;

function sanitizeForLog(value, depth = 0) {
  if (depth > 4) return '[truncated]';
  if (value === null || value === undefined) return null;
  if (typeof value === 'boolean' || typeof value === 'number') return value;
  if (typeof value === 'string') return value.slice(0, 500);
  if (Array.isArray(value)) {
    return value.slice(0, 50).map((item) => sanitizeForLog(item, depth + 1));
  }
  if (typeof value === 'object') {
    const out = {};
    for (const [k, v] of Object.entries(value).slice(0, 40)) {
      if (SENSITIVE_KEY_RE.test(k)) {
        out[k] = '[redacted]';
      } else {
        out[k] = sanitizeForLog(v, depth + 1);
      }
    }
    return out;
  }
  return String(value).slice(0, 200);
}

function normalizeRoleId(raw) {
  const clean = String(raw ?? '').trim().toLowerCase().replace(/\s+/g, '_');
  if (!clean) return 'user';
  if (clean === 'super_admin' || clean === 'superadmin') return 'superadmin';
  return clean.replace(/[^a-z0-9_-]/g, '').slice(0, 40) || 'user';
}

function normalizePermissions(raw) {
  const out = makeEmptyPermissions();
  if (!raw || typeof raw !== 'object') return out;
  for (const mod of MODULES) {
    const list = Array.isArray(raw[mod]) ? raw[mod] : [];
    const valid = new Set();
    for (const act of list) {
      const clean = String(act || '').trim().toLowerCase();
      if (ACTIONS.includes(clean)) valid.add(clean);
    }
    out[mod] = ACTIONS.filter((a) => valid.has(a));
  }
  return out;
}

function mergePermissions(basePerms, customPerms) {
  const base = normalizePermissions(basePerms);
  if (!customPerms || typeof customPerms !== 'object') return base;
  const out = {};
  for (const mod of MODULES) {
    const set = new Set(base[mod]);
    const extra = Array.isArray(customPerms[mod]) ? customPerms[mod] : [];
    for (const act of extra) {
      const clean = String(act || '').trim().toLowerCase();
      if (ACTIONS.includes(clean)) set.add(clean);
    }
    out[mod] = ACTIONS.filter((a) => set.has(a));
  }
  return out;
}

function hasPermission(permissions, moduleName, action) {
  if (!permissions || typeof permissions !== 'object') return false;
  const modList = permissions[moduleName];
  if (!Array.isArray(modList)) return false;
  return modList.includes(action) || (action !== 'delete' && modList.includes('manage'));
}

function isSuperAdminClaimSet(claims) {
  if (!claims || typeof claims !== 'object') return false;
  const role = normalizeRoleId(claims.role);
  if (claims.superAdmin === true || role === 'superadmin') return true;
  // Backward compatibility: legacy tokens issued with { admin: true } and no lower role
  if (claims.admin === true && !claims.role) return true;
  return false;
}

function resolveRoleIdFromClaims(claims) {
  if (!claims || typeof claims !== 'object') return 'user';
  if (isSuperAdminClaimSet(claims)) return 'superadmin';
  const role = normalizeRoleId(claims.role);
  if (role && role !== 'user') return role;
  if (claims.admin === true) return 'admin';
  return 'user';
}

function resolveEffectiveUserRole(authUser, directoryDoc = null) {
  const claimRole = resolveRoleIdFromClaims(authUser?.customClaims || authUser?.claims || authUser);
  if (claimRole && claimRole !== 'user') return claimRole;
  const dirRole = normalizeRoleId(directoryDoc?.role);
  return dirRole || 'user';
}

function getBackendDeps({ authOverride = null, dbOverride = null, fieldValueOverride = null, env = process.env } = {}) {
  if (authOverride && dbOverride) {
    return {
      auth: authOverride,
      db: dbOverride,
      FieldValue: fieldValueOverride || { serverTimestamp: () => new Date().toISOString() }
    };
  }
  const admin = getFirebaseAdmin({ env });
  return {
    auth: authOverride || admin.auth,
    db: dbOverride || admin.db,
    FieldValue: fieldValueOverride || admin.FieldValue
  };
}

async function loadRoleMap(db) {
  const roleMap = new Map();
  for (const def of DEFAULT_ROLES) {
    roleMap.set(def.id, {
      ...def,
      permissions: normalizePermissions(def.permissions)
    });
  }
  if (!db || typeof db.collection !== 'function') return roleMap;
  try {
    const snap = await db.collection('adminRoles').get();
    const docs = snap?.docs || [];
    for (const d of docs) {
      const data = typeof d.data === 'function' ? (d.data() || {}) : {};
      const id = normalizeRoleId(d.id || data.id);
      if (!id || id === 'superadmin') continue; // Super Admin role is immutable & protected
      const base = DEFAULT_ROLE_MAP.get(id);
      roleMap.set(id, {
        id,
        name: String(data.name || base?.name || id).trim().slice(0, 60),
        description: String(data.description || base?.description || '').trim().slice(0, 240),
        isSystem: Boolean(base?.isSystem || data.isSystem),
        isProtected: false,
        priority: Number.isFinite(Number(data.priority)) ? Number(data.priority) : (base?.priority ?? 30),
        permissions: normalizePermissions(data.permissions || base?.permissions),
        updatedAt: data.updatedAt || null,
        updatedByUid: data.updatedByUid || null
      });
    }
  } catch (err) {
    console.warn(`[RBAC] Could not read adminRoles collection (using defaults): ${err?.code || err?.message || 'unknown'}`);
  }
  return roleMap;
}

async function requireAdminPermission(req, moduleName, action, options = {}) {
  const authUser = await verifyFirebaseRequest(req, {
    authOverride: options.authOverride,
    checkRevoked: true,
    env: options.env || process.env
  });

  let deps;
  try {
    deps = getBackendDeps(options);
  } catch (initErr) {
    console.error(`[RBAC] Firebase Admin unavailable (code=${initErr?.code || initErr?.name || 'unknown'})`);
    throw new AuthTokenError('server_auth_unconfigured', 'Admin service is temporarily unavailable.', 503);
  }

  const { auth, db, FieldValue } = deps;
  const roleMap = await loadRoleMap(db);

  // Check directory entry for account status and custom per-user permissions
  let dirData = null;
  if (db && typeof db.collection === 'function') {
    try {
      const snap = await db.collection('userDirectory').doc(authUser.uid).get();
      if (snap && snap.exists) {
        dirData = typeof snap.data === 'function' ? snap.data() : null;
      }
    } catch {
      dirData = null;
    }
  }

  const callerIsSuper = isSuperAdminClaimSet(authUser.claims);
  if (!callerIsSuper && dirData && (dirData.accountStatus === 'suspended' || dirData.accountStatus === 'disabled')) {
    throw new AuthTokenError('account_disabled', 'Your account is currently disabled or suspended.', 403);
  }

  const roleId = resolveRoleIdFromClaims(authUser.claims);
  const roleDef = roleMap.get(roleId) || DEFAULT_ROLE_MAP.get('user');
  const basePerms = callerIsSuper ? makeAllPermissions() : normalizePermissions(roleDef?.permissions);
  const effectivePerms = callerIsSuper
    ? makeAllPermissions()
    : mergePermissions(basePerms, dirData?.customPermissions);

  const allowed = callerIsSuper || hasPermission(effectivePerms, moduleName, action);
  if (!allowed) {
    console.warn(
      `[RBAC] Permission denied (uid=${authUser.uid.slice(0, 6)}…, role=${roleId}, need=${moduleName}.${action})`
    );
    throw new AuthTokenError(
      'permission_denied',
      `You do not have permission to ${action} ${MODULE_LABELS[moduleName] || moduleName}.`,
      403
    );
  }

  return {
    authUser,
    roleId,
    isSuperAdmin: callerIsSuper,
    permissions: effectivePerms,
    roleMap,
    auth,
    db,
    FieldValue
  };
}

function toIsoTimestamp(val) {
  if (!val) return null;
  if (typeof val === 'string') return val;
  if (typeof val === 'number' && Number.isFinite(val)) return new Date(val).toISOString();
  if (typeof val.toDate === 'function') {
    try { return val.toDate().toISOString(); } catch { return null; }
  }
  if (val instanceof Date) return val.toISOString();
  if (typeof val.seconds === 'number') return new Date(val.seconds * 1000).toISOString();
  return null;
}

async function listAllAuthUsers(auth, maxUsers = 1000) {
  if (!auth || typeof auth.listUsers !== 'function') return [];
  const users = [];
  let pageToken;
  do {
    const res = await auth.listUsers(Math.min(1000, maxUsers - users.length), pageToken);
    if (Array.isArray(res?.users)) users.push(...res.users);
    pageToken = res?.pageToken;
  } while (pageToken && users.length < maxUsers);
  return users;
}

async function loadDirectoryMap(db) {
  const map = new Map();
  if (!db || typeof db.collection !== 'function') return map;
  try {
    const snap = await db.collection('userDirectory').get();
    for (const d of snap?.docs || []) {
      map.set(d.id, typeof d.data === 'function' ? (d.data() || {}) : {});
    }
  } catch (err) {
    console.warn(`[RBAC] Could not read userDirectory: ${err?.code || err?.message || 'unknown'}`);
  }
  return map;
}

async function countActiveSuperAdmins(auth, db, excludeUid = null) {
  const authUsers = await listAllAuthUsers(auth);
  const dirMap = await loadDirectoryMap(db);
  let count = 0;
  for (const u of authUsers) {
    if (excludeUid && u.uid === excludeUid) continue;
    if (u.disabled) continue;
    const dir = dirMap.get(u.uid);
    if (dir && (dir.accountStatus === 'suspended' || dir.accountStatus === 'disabled')) continue;
    if (isSuperAdminClaimSet(u.customClaims)) {
      count += 1;
    }
  }
  return count;
}

function buildUserRecord(authUser, dirDoc = {}) {
  const roleId = resolveEffectiveUserRole(authUser, dirDoc);
  const claims = authUser.customClaims || {};
  let status = 'active';
  if (authUser.disabled) {
    status = dirDoc?.accountStatus === 'suspended' ? 'suspended' : 'disabled';
  } else if (dirDoc?.accountStatus === 'suspended' || dirDoc?.accountStatus === 'disabled') {
    status = dirDoc.accountStatus;
  }
  return {
    uid: authUser.uid,
    email: authUser.email || dirDoc?.email || '',
    displayName: authUser.displayName || dirDoc?.displayName || '',
    emailVerified: Boolean(authUser.emailVerified),
    disabled: Boolean(authUser.disabled),
    accountStatus: status,
    suspendedReason: String(dirDoc?.suspendedReason || ''),
    role: roleId,
    isSuperAdmin: isSuperAdminClaimSet(claims),
    customPermissions: dirDoc?.customPermissions ? normalizePermissions(dirDoc.customPermissions) : null,
    baseCurrency: String(dirDoc?.baseCurrency || 'LKR'),
    roleNote: String(dirDoc?.roleNote || ''),
    platform: String(dirDoc?.platform || 'unknown'),
    appVersion: String(dirDoc?.appVersion || ''),
    syncHealth: String(dirDoc?.syncHealth || ''),
    providers: Array.isArray(authUser.providerData)
      ? authUser.providerData.map((p) => p?.providerId).filter(Boolean)
      : [],
    createdAt: toIsoTimestamp(authUser.metadata?.creationTime || dirDoc?.createdAt),
    lastSignInAt: toIsoTimestamp(authUser.metadata?.lastSignInTime || dirDoc?.lastSeenAt),
    lastSeenAt: toIsoTimestamp(dirDoc?.lastSeenAt || authUser.metadata?.lastSignInTime)
  };
}

async function writeServerAuditLog(db, FieldValue, {
  actorUid,
  actorEmail = '',
  action,
  target,
  summary = '',
  previousValue = null,
  newValue = null,
  details = null
}) {
  if (!db || typeof db.collection !== 'function') return null;
  const payload = {
    actorUid: String(actorUid || 'system').slice(0, 128),
    actorEmail: String(actorEmail || '').trim().toLowerCase().slice(0, 160),
    action: String(action || 'ADMIN_ACTION').trim().toUpperCase().slice(0, 64),
    target: String(target || '').trim().slice(0, 200),
    summary: String(summary || `${action} on ${target}`).trim().slice(0, 400),
    previousValue: sanitizeForLog(previousValue),
    newValue: sanitizeForLog(newValue),
    details: sanitizeForLog(details),
    createdAt: FieldValue?.serverTimestamp ? FieldValue.serverTimestamp() : new Date().toISOString()
  };
  try {
    const ref = await db.collection('auditLogs').add(payload);
    return ref?.id || null;
  } catch (err) {
    console.error(`[AuditLog] Failed to write audit entry (${payload.action}): ${err?.code || err?.message || 'unknown'}`);
    return null;
  }
}

function buildAdminDashboardStats(users, recentAuditLogs = []) {
  const now = Date.now();
  const sevenDaysAgo = now - 7 * 86400_000;
  const thirtyDaysAgo = now - 30 * 86400_000;

  let totalUsers = users.length;
  let activeUsers = 0;
  let disabledUsers = 0;
  let suspendedUsers = 0;
  let verifiedUsers = 0;
  let totalAdmins = 0;
  let superAdmins = 0;
  let newLast7Days = 0;
  let newLast30Days = 0;

  const roleCounts = {};
  const statusCounts = { active: 0, disabled: 0, suspended: 0 };
  const dailyRegistrations = new Map();

  // Seed last 14 days so chart axis is accurate even with 0 signups on a day
  for (let i = 13; i >= 0; i -= 1) {
    const d = new Date(now - i * 86400_000);
    const key = d.toISOString().slice(0, 10);
    dailyRegistrations.set(key, 0);
  }

  for (const u of users) {
    if (u.accountStatus === 'suspended') {
      suspendedUsers += 1;
      statusCounts.suspended += 1;
    } else if (u.accountStatus === 'disabled' || u.disabled) {
      disabledUsers += 1;
      statusCounts.disabled += 1;
    } else {
      activeUsers += 1;
      statusCounts.active += 1;
    }

    if (u.emailVerified) verifiedUsers += 1;

    const r = u.role || 'user';
    roleCounts[r] = (roleCounts[r] || 0) + 1;
    if (u.isSuperAdmin || r === 'superadmin') {
      superAdmins += 1;
      totalAdmins += 1;
    } else if (r === 'admin') {
      totalAdmins += 1;
    }

    if (u.createdAt) {
      const ts = Date.parse(u.createdAt);
      if (Number.isFinite(ts)) {
        if (ts >= sevenDaysAgo) newLast7Days += 1;
        if (ts >= thirtyDaysAgo) newLast30Days += 1;
        const dayKey = new Date(ts).toISOString().slice(0, 10);
        if (dailyRegistrations.has(dayKey)) {
          dailyRegistrations.set(dayKey, dailyRegistrations.get(dayKey) + 1);
        }
      }
    }
  }

  const recentUsers = [...users]
    .sort((a, b) => (Date.parse(b.createdAt || '') || 0) - (Date.parse(a.createdAt || '') || 0))
    .slice(0, 8);

  return {
    totalUsers,
    activeUsers,
    disabledUsers,
    suspendedUsers,
    verifiedUsers,
    unverifiedUsers: Math.max(0, totalUsers - verifiedUsers),
    totalAdmins,
    superAdmins,
    newLast7Days,
    newLast30Days,
    roleCounts,
    statusCounts,
    registrationSeries: Array.from(dailyRegistrations.entries()).map(([date, count]) => ({ date, count })),
    recentUsers,
    recentActivities: recentAuditLogs.slice(0, 10)
  };
}

module.exports = {
  MODULES,
  ACTIONS,
  MODULE_LABELS,
  DEFAULT_ROLES,
  DEFAULT_ROLE_MAP,
  makeAllPermissions,
  makeEmptyPermissions,
  sanitizeForLog,
  normalizeRoleId,
  normalizePermissions,
  mergePermissions,
  hasPermission,
  isSuperAdminClaimSet,
  resolveRoleIdFromClaims,
  resolveEffectiveUserRole,
  getBackendDeps,
  loadRoleMap,
  requireAdminPermission,
  toIsoTimestamp,
  listAllAuthUsers,
  loadDirectoryMap,
  countActiveSuperAdmins,
  buildUserRecord,
  writeServerAuditLog,
  buildAdminDashboardStats
};
