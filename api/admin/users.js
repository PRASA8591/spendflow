/**
 * Protected Enterprise Admin Control Center — Users & Dashboard API
 * Route: POST /api/admin/users
 *
 * Actions (each strictly RBAC-enforced server-side):
 *  - overview       (dashboard.view)   -> Real server-computed dashboard stats, charts, recent users & audit activity
 *  - list           (users.view)       -> Search, filter (role/status), sort, and paginate Firebase Auth + userDirectory
 *  - detail         (users.view)       -> Single user profile, Auth metadata, claims summary, recent audit entries (NO financial records)
 *  - create         (users.create)     -> Create Firebase Auth user + userDirectory entry (NO hardcoded passwords)
 *  - update         (users.edit)       -> Update displayName, baseCurrency, roleNote
 *  - setRole        (users.manage)     -> Update Firebase Auth custom claims preserving unrelated claims + protect Super Admin
 *  - setPermissions (permissions.edit) -> Assign per-user custom permissions
 *  - setStatus      (users.manage)     -> Activate / Disable / Suspend account (+ revoke refresh tokens when disabling/suspending)
 *  - delete         (users.delete)     -> Safely delete Auth + directory metadata while preserving /users/{uid} financial history
 */

const { handlePreflightAndMethod, sendJson, readJsonBody, normalizeEmail, isValidEmail } = require('../_lib/httpUtils');
const { AuthTokenError } = require('../_lib/verifyFirebaseToken');
const {
  requireAdminPermission,
  listAllAuthUsers,
  loadDirectoryMap,
  buildUserRecord,
  buildAdminDashboardStats,
  countActiveSuperAdmins,
  normalizeRoleId,
  normalizePermissions,
  isSuperAdminClaimSet,
  writeServerAuditLog,
  toIsoTimestamp
} = require('../_lib/rbacService');

const ALLOWED_CURRENCIES = new Set(['LKR', 'USD', 'EUR', 'GBP', 'AUD', 'CAD', 'SGD', 'INR', 'JPY', 'AED']);
const VALID_STATUSES = new Set(['active', 'disabled', 'suspended']);

function cleanText(val, max = 120) {
  return String(val ?? '').trim().slice(0, max);
}

function getActionPermission(action) {
  switch (action) {
    case 'overview':
      return ['dashboard', 'view'];
    case 'list':
    case 'detail':
      return ['users', 'view'];
    case 'create':
      return ['users', 'create'];
    case 'update':
      return ['users', 'edit'];
    case 'setRole':
    case 'setStatus':
      return ['users', 'manage'];
    case 'setPermissions':
      return ['permissions', 'edit'];
    case 'delete':
      return ['users', 'delete'];
    default:
      return ['users', 'view'];
  }
}

async function fetchRecentAuditLogs(db, limitCount = 12, targetFilter = null) {
  if (!db || typeof db.collection !== 'function') return [];
  try {
    const snap = await db.collection('auditLogs').orderBy('createdAt', 'desc').limit(targetFilter ? 100 : limitCount).get();
    const rows = (snap?.docs || []).map((d) => {
      const data = typeof d.data === 'function' ? (d.data() || {}) : {};
      return {
        id: d.id,
        actorUid: data.actorUid || '',
        actorEmail: data.actorEmail || '',
        action: data.action || '',
        target: data.target || '',
        summary: data.summary || '',
        previousValue: data.previousValue ?? null,
        newValue: data.newValue ?? null,
        details: data.details ?? null,
        createdAt: toIsoTimestamp(data.createdAt)
      };
    });
    if (targetFilter) {
      return rows.filter((r) => r.target === targetFilter || r.actorUid === targetFilter).slice(0, limitCount);
    }
    return rows;
  } catch {
    return [];
  }
}

function sortUsers(list, sortBy = 'createdAt', sortDir = 'desc') {
  const dir = sortDir === 'asc' ? 1 : -1;
  return [...list].sort((a, b) => {
    switch (sortBy) {
      case 'email':
        return a.email.localeCompare(b.email) * dir;
      case 'displayName':
        return (a.displayName || a.email).localeCompare(b.displayName || b.email) * dir;
      case 'role':
        return a.role.localeCompare(b.role) * dir;
      case 'status':
        return a.accountStatus.localeCompare(b.accountStatus) * dir;
      case 'lastSignInAt':
        return ((Date.parse(a.lastSignInAt || '') || 0) - (Date.parse(b.lastSignInAt || '') || 0)) * dir;
      case 'createdAt':
      default:
        return ((Date.parse(a.createdAt || '') || 0) - (Date.parse(b.createdAt || '') || 0)) * dir;
    }
  });
}

function createUsersHandler(deps = {}) {
  return async function adminUsersHandler(req, res) {
    const env = deps.env || process.env;
    if (!handlePreflightAndMethod(req, res, 'POST', env)) return;

    let body = {};
    try {
      body = await readJsonBody(req, 32_768);
    } catch (err) {
      sendJson(res, err?.statusCode || 400, { ok: false, error: 'invalid_json', message: 'Invalid JSON request body.' });
      return;
    }

    const action = cleanText(body.action || 'list', 32);
    const validActions = new Set(['overview', 'list', 'detail', 'create', 'update', 'setRole', 'setPermissions', 'setStatus', 'delete']);
    if (!validActions.has(action)) {
      sendJson(res, 400, { ok: false, error: 'invalid_action', message: 'Unsupported admin users action.' });
      return;
    }

    const [mod, perm] = getActionPermission(action);
    let ctx;
    try {
      ctx = await requireAdminPermission(req, mod, perm, deps);
    } catch (err) {
      if (err instanceof AuthTokenError) {
        sendJson(res, err.statusCode, { ok: false, error: err.code, message: err.message });
        return;
      }
      sendJson(res, 500, { ok: false, error: 'internal_error', message: 'Authorization check failed.' });
      return;
    }

    const { authUser: actor, isSuperAdmin: actorIsSuper, permissions: actorPerms, roleId: actorRole, roleMap, auth, db, FieldValue } = ctx;

    try {
      if (action === 'overview') {
        const [authUsers, dirMap, recentLogs] = await Promise.all([
          listAllAuthUsers(auth),
          loadDirectoryMap(db),
          fetchRecentAuditLogs(db, 12)
        ]);
        const users = authUsers.map((u) => buildUserRecord(u, dirMap.get(u.uid)));
        const stats = buildAdminDashboardStats(users, recentLogs);
        sendJson(res, 200, {
          ok: true,
          stats,
          actor: { uid: actor.uid, email: actor.email, role: actorRole, isSuperAdmin: actorIsSuper, permissions: actorPerms }
        });
        return;
      }

      if (action === 'list') {
        const [authUsers, dirMap] = await Promise.all([listAllAuthUsers(auth), loadDirectoryMap(db)]);
        let records = authUsers.map((u) => buildUserRecord(u, dirMap.get(u.uid)));

        const search = cleanText(body.search || '', 120).toLowerCase();
        const roleFilter = body.roleFilter ? normalizeRoleId(body.roleFilter) : '';
        const statusFilter = cleanText(body.statusFilter || '', 24).toLowerCase();
        const sortBy = cleanText(body.sortBy || 'createdAt', 24);
        const sortDir = body.sortDir === 'asc' ? 'asc' : 'desc';
        const page = Math.max(0, Number.parseInt(body.page, 10) || 0);
        const pageSize = Math.min(100, Math.max(5, Number.parseInt(body.pageSize, 10) || 15));

        if (search) {
          records = records.filter((u) =>
            u.uid.toLowerCase().includes(search) ||
            u.email.toLowerCase().includes(search) ||
            u.displayName.toLowerCase().includes(search)
          );
        }
        if (roleFilter && body.roleFilter !== 'all') {
          records = records.filter((u) => u.role === roleFilter);
        }
        if (statusFilter && statusFilter !== 'all' && VALID_STATUSES.has(statusFilter)) {
          records = records.filter((u) => u.accountStatus === statusFilter);
        }

        const sorted = sortUsers(records, sortBy, sortDir);
        const total = sorted.length;
        const start = page * pageSize;
        const items = sorted.slice(start, start + pageSize);

        sendJson(res, 200, {
          ok: true,
          users: items,
          total,
          page,
          pageSize,
          totalPages: Math.max(1, Math.ceil(total / pageSize)),
          roles: Array.from(roleMap.values()).map((r) => ({ id: r.id, name: r.name, isProtected: r.isProtected }))
        });
        return;
      }

      if (action === 'detail') {
        const uid = cleanText(body.uid, 128);
        if (!uid) {
          sendJson(res, 400, { ok: false, error: 'missing_uid', message: 'User UID is required.' });
          return;
        }
        const target = await auth.getUser(uid);
        let dirDoc = {};
        if (db && typeof db.collection === 'function') {
          const snap = await db.collection('userDirectory').doc(uid).get();
          if (snap?.exists) dirDoc = snap.data() || {};
        }
        const activity = await fetchRecentAuditLogs(db, 15, uid);
        sendJson(res, 200, { ok: true, user: buildUserRecord(target, dirDoc), activity });
        return;
      }

      if (action === 'create') {
        const email = normalizeEmail(body.email);
        const displayName = cleanText(body.displayName, 80);
        const requestedRole = normalizeRoleId(body.role || 'user');
        const baseCurrency = ALLOWED_CURRENCIES.has(cleanText(body.baseCurrency, 8).toUpperCase())
          ? cleanText(body.baseCurrency, 8).toUpperCase()
          : 'LKR';
        const roleNote = cleanText(body.roleNote, 60);
        const password = typeof body.password === 'string' ? body.password : '';

        if (!isValidEmail(email)) {
          sendJson(res, 400, { ok: false, error: 'invalid_email', message: 'Please provide a valid email address.' });
          return;
        }
        if (password && password.length < 8) {
          sendJson(res, 400, { ok: false, error: 'weak_password', message: 'Temporary password must be at least 8 characters.' });
          return;
        }
        if (requestedRole === 'superadmin' && !actorIsSuper) {
          sendJson(res, 403, { ok: false, error: 'superadmin_required', message: 'Only a Super Admin can create another Super Admin account.' });
          return;
        }
        if (!roleMap.has(requestedRole)) {
          sendJson(res, 400, { ok: false, error: 'invalid_role', message: 'Selected role does not exist.' });
          return;
        }

        const createPayload = { email, displayName: displayName || undefined, emailVerified: false, disabled: false };
        if (password) createPayload.password = password;

        const created = await auth.createUser(createPayload);
        const nextClaims = {
          role: requestedRole,
          admin: requestedRole === 'superadmin' || requestedRole === 'admin',
          superAdmin: requestedRole === 'superadmin',
          ...(password ? { mustChangePassword: true } : {})
        };
        await auth.setCustomUserClaims(created.uid, nextClaims);

        const nowTs = FieldValue?.serverTimestamp ? FieldValue.serverTimestamp() : new Date().toISOString();
        const dirPayload = {
          userId: created.uid,
          email,
          displayName: displayName || email.split('@')[0],
          emailVerified: false,
          baseCurrency,
          accountStatus: 'active',
          role: requestedRole,
          roleNote,
          mustChangePassword: Boolean(password),
          platform: 'web-admin',
          appVersion: 'admin-control-center',
          syncHealth: 'healthy',
          lastSeenAt: nowTs,
          createdAt: nowTs,
          updatedAt: nowTs
        };
        if (db && typeof db.collection === 'function') {
          await db.collection('userDirectory').doc(created.uid).set(dirPayload, { merge: true });
          if (requestedRole === 'superadmin' || requestedRole === 'admin') {
            await db.collection('users').doc(created.uid).set({
              admin: true,
              superAdmin: requestedRole === 'superadmin',
              role: requestedRole,
              updatedAt: nowTs
            }, { merge: true });
          }
        }

        await writeServerAuditLog(db, FieldValue, {
          actorUid: actor.uid,
          actorEmail: actor.email,
          action: 'USER_CREATE',
          target: created.uid,
          summary: `Created user ${email} with role ${requestedRole}`,
          previousValue: null,
          newValue: { uid: created.uid, email, displayName: dirPayload.displayName, role: requestedRole, baseCurrency }
        });

        const fresh = { ...created, customClaims: nextClaims };
        sendJson(res, 201, {
          ok: true,
          user: buildUserRecord(fresh, dirPayload),
          message: `User ${email} created successfully.`
        });
        return;
      }

      if (action === 'update') {
        const uid = cleanText(body.uid, 128);
        if (!uid) {
          sendJson(res, 400, { ok: false, error: 'missing_uid', message: 'User UID is required.' });
          return;
        }
        const target = await auth.getUser(uid);
        if (isSuperAdminClaimSet(target.customClaims) && !actorIsSuper) {
          sendJson(res, 403, { ok: false, error: 'superadmin_protected', message: 'Only a Super Admin can modify a Super Admin account.' });
          return;
        }

        let dirDoc = {};
        if (db && typeof db.collection === 'function') {
          const snap = await db.collection('userDirectory').doc(uid).get();
          if (snap?.exists) dirDoc = snap.data() || {};
        }

        const displayName = body.displayName !== undefined ? cleanText(body.displayName, 80) : (target.displayName || dirDoc.displayName || '');
        const baseCurrencyRaw = body.baseCurrency !== undefined ? cleanText(body.baseCurrency, 8).toUpperCase() : (dirDoc.baseCurrency || 'LKR');
        const baseCurrency = ALLOWED_CURRENCIES.has(baseCurrencyRaw) ? baseCurrencyRaw : (dirDoc.baseCurrency || 'LKR');
        const roleNote = body.roleNote !== undefined ? cleanText(body.roleNote, 60) : (dirDoc.roleNote || '');

        const prevSnap = { displayName: target.displayName || dirDoc.displayName || '', baseCurrency: dirDoc.baseCurrency || 'LKR', roleNote: dirDoc.roleNote || '' };
        const nextSnap = { displayName, baseCurrency, roleNote };

        if (body.displayName !== undefined && displayName !== (target.displayName || '')) {
          await auth.updateUser(uid, { displayName });
        }
        const nowTs = FieldValue?.serverTimestamp ? FieldValue.serverTimestamp() : new Date().toISOString();
        if (db && typeof db.collection === 'function') {
          await db.collection('userDirectory').doc(uid).set({
            userId: uid,
            displayName,
            baseCurrency,
            roleNote,
            updatedAt: nowTs
          }, { merge: true });
        }

        await writeServerAuditLog(db, FieldValue, {
          actorUid: actor.uid,
          actorEmail: actor.email,
          action: 'USER_UPDATE',
          target: uid,
          summary: `Updated profile details for ${target.email || uid}`,
          previousValue: prevSnap,
          newValue: nextSnap
        });

        sendJson(res, 200, {
          ok: true,
          user: buildUserRecord({ ...target, displayName }, { ...dirDoc, ...nextSnap }),
          message: 'User details updated.'
        });
        return;
      }

      if (action === 'setRole') {
        const uid = cleanText(body.uid, 128);
        const nextRole = normalizeRoleId(body.role);
        if (!uid) {
          sendJson(res, 400, { ok: false, error: 'missing_uid', message: 'User UID is required.' });
          return;
        }
        if (!roleMap.has(nextRole)) {
          sendJson(res, 400, { ok: false, error: 'invalid_role', message: 'Selected role does not exist.' });
          return;
        }

        const target = await auth.getUser(uid);
        const currentClaims = target.customClaims && typeof target.customClaims === 'object' ? { ...target.customClaims } : {};
        const targetIsSuper = isSuperAdminClaimSet(currentClaims);

        if ((nextRole === 'superadmin' || targetIsSuper) && !actorIsSuper) {
          sendJson(res, 403, {
            ok: false,
            error: 'superadmin_required',
            message: 'Only a Super Admin can assign or modify the Super Admin role.'
          });
          return;
        }

        if (targetIsSuper && nextRole !== 'superadmin') {
          const remaining = await countActiveSuperAdmins(auth, db, uid);
          if (remaining < 1) {
            sendJson(res, 409, {
              ok: false,
              error: 'last_superadmin',
              message: 'Cannot demote the last active Super Admin account.'
            });
            return;
          }
        }

        const previousRole = currentClaims.role || (targetIsSuper ? 'superadmin' : (currentClaims.admin ? 'admin' : 'user'));
        // Preserve all unrelated custom claims
        const updatedClaims = {
          ...currentClaims,
          role: nextRole,
          admin: nextRole === 'superadmin' || nextRole === 'admin',
          superAdmin: nextRole === 'superadmin'
        };
        await auth.setCustomUserClaims(uid, updatedClaims);

        const nowTs = FieldValue?.serverTimestamp ? FieldValue.serverTimestamp() : new Date().toISOString();
        if (db && typeof db.collection === 'function') {
          await db.collection('userDirectory').doc(uid).set({
            userId: uid,
            role: nextRole,
            updatedAt: nowTs
          }, { merge: true });
          await db.collection('users').doc(uid).set({
            admin: nextRole === 'superadmin' || nextRole === 'admin',
            superAdmin: nextRole === 'superadmin',
            role: nextRole,
            updatedAt: nowTs
          }, { merge: true });
        }

        await writeServerAuditLog(db, FieldValue, {
          actorUid: actor.uid,
          actorEmail: actor.email,
          action: 'ROLE_CHANGE',
          target: uid,
          summary: `Changed role for ${target.email || uid} from ${previousRole} to ${nextRole}`,
          previousValue: { role: previousRole },
          newValue: { role: nextRole }
        });

        sendJson(res, 200, {
          ok: true,
          uid,
          role: nextRole,
          message: `Role updated to ${roleMap.get(nextRole)?.name || nextRole}.`
        });
        return;
      }

      if (action === 'setPermissions') {
        const uid = cleanText(body.uid, 128);
        if (!uid) {
          sendJson(res, 400, { ok: false, error: 'missing_uid', message: 'User UID is required.' });
          return;
        }
        const target = await auth.getUser(uid);
        if (isSuperAdminClaimSet(target.customClaims) && !actorIsSuper) {
          sendJson(res, 403, { ok: false, error: 'superadmin_protected', message: 'Only a Super Admin can modify Super Admin permissions.' });
          return;
        }

        const nextPerms = normalizePermissions(body.customPermissions || {});
        if (!actorIsSuper && (nextPerms.roles.includes('manage') || nextPerms.roles.includes('delete') || nextPerms.permissions.includes('manage'))) {
          sendJson(res, 403, {
            ok: false,
            error: 'escalation_blocked',
            message: 'Only a Super Admin can grant role or permission management privileges.'
          });
          return;
        }

        let prevPerms = null;
        if (db && typeof db.collection === 'function') {
          const snap = await db.collection('userDirectory').doc(uid).get();
          prevPerms = snap?.exists ? (snap.data()?.customPermissions || null) : null;
          await db.collection('userDirectory').doc(uid).set({
            userId: uid,
            customPermissions: nextPerms,
            updatedAt: FieldValue?.serverTimestamp ? FieldValue.serverTimestamp() : new Date().toISOString()
          }, { merge: true });
        }

        await writeServerAuditLog(db, FieldValue, {
          actorUid: actor.uid,
          actorEmail: actor.email,
          action: 'USER_PERMISSIONS_UPDATE',
          target: uid,
          summary: `Updated custom permissions for ${target.email || uid}`,
          previousValue: prevPerms,
          newValue: nextPerms
        });

        sendJson(res, 200, { ok: true, uid, customPermissions: nextPerms, message: 'Custom permissions updated.' });
        return;
      }

      if (action === 'setStatus') {
        const uid = cleanText(body.uid, 128);
        const status = cleanText(body.status, 24).toLowerCase();
        const reason = cleanText(body.reason || '', 240);
        if (!uid || !VALID_STATUSES.has(status)) {
          sendJson(res, 400, { ok: false, error: 'invalid_status', message: 'Valid user UID and status (active, disabled, suspended) are required.' });
          return;
        }
        if (uid === actor.uid && status !== 'active') {
          sendJson(res, 409, { ok: false, error: 'self_lockout', message: 'You cannot disable or suspend your own active session.' });
          return;
        }

        const target = await auth.getUser(uid);
        const targetIsSuper = isSuperAdminClaimSet(target.customClaims);
        if (targetIsSuper && !actorIsSuper) {
          sendJson(res, 403, { ok: false, error: 'superadmin_protected', message: 'Only a Super Admin can change a Super Admin account status.' });
          return;
        }
        if (targetIsSuper && status !== 'active') {
          const remaining = await countActiveSuperAdmins(auth, db, uid);
          if (remaining < 1) {
            sendJson(res, 409, { ok: false, error: 'last_superadmin', message: 'Cannot disable or suspend the last active Super Admin account.' });
            return;
          }
        }

        const shouldDisableAuth = status === 'disabled' || status === 'suspended';
        let prevStatus = target.disabled ? 'disabled' : 'active';
        if (db && typeof db.collection === 'function') {
          const snap = await db.collection('userDirectory').doc(uid).get();
          if (snap?.exists && snap.data()?.accountStatus) prevStatus = snap.data().accountStatus;
        }

        await auth.updateUser(uid, { disabled: shouldDisableAuth });
        if (shouldDisableAuth && typeof auth.revokeRefreshTokens === 'function') {
          await auth.revokeRefreshTokens(uid);
        }

        const nowTs = FieldValue?.serverTimestamp ? FieldValue.serverTimestamp() : new Date().toISOString();
        if (db && typeof db.collection === 'function') {
          await db.collection('userDirectory').doc(uid).set({
            userId: uid,
            accountStatus: status,
            suspendedReason: shouldDisableAuth ? (reason || `${status === 'suspended' ? 'Suspended' : 'Disabled'} by administrator`) : '',
            updatedAt: nowTs
          }, { merge: true });
        }

        const auditAction = status === 'active' ? 'USER_RESTORE' : (status === 'suspended' ? 'USER_SUSPEND' : 'USER_DISABLE');
        await writeServerAuditLog(db, FieldValue, {
          actorUid: actor.uid,
          actorEmail: actor.email,
          action: auditAction,
          target: uid,
          summary: `${status === 'active' ? 'Restored' : (status === 'suspended' ? 'Suspended' : 'Disabled')} ${target.email || uid}${reason ? ` — ${reason}` : ''}`,
          previousValue: { accountStatus: prevStatus },
          newValue: { accountStatus: status, reason: shouldDisableAuth ? reason : '' }
        });

        sendJson(res, 200, {
          ok: true,
          uid,
          accountStatus: status,
          message: `Account ${status === 'active' ? 'restored to active' : status}.`
        });
        return;
      }

      if (action === 'delete') {
        const uid = cleanText(body.uid, 128);
        if (!uid) {
          sendJson(res, 400, { ok: false, error: 'missing_uid', message: 'User UID is required.' });
          return;
        }
        if (uid === actor.uid) {
          sendJson(res, 409, { ok: false, error: 'self_delete', message: 'You cannot delete your own active administrator account.' });
          return;
        }
        const target = await auth.getUser(uid);
        const targetIsSuper = isSuperAdminClaimSet(target.customClaims);
        if (targetIsSuper && !actorIsSuper) {
          sendJson(res, 403, { ok: false, error: 'superadmin_protected', message: 'Only a Super Admin can delete a Super Admin account.' });
          return;
        }
        if (targetIsSuper) {
          const remaining = await countActiveSuperAdmins(auth, db, uid);
          if (remaining < 1) {
            sendJson(res, 409, { ok: false, error: 'last_superadmin', message: 'Cannot delete the last active Super Admin account.' });
            return;
          }
        }

        // Delete Auth identity and directory listing ONLY — preserve /users/{uid} financial history!
        await auth.deleteUser(uid);
        if (db && typeof db.collection === 'function') {
          await db.collection('userDirectory').doc(uid).delete().catch(() => {});
          await db.collection('users').doc(uid).set({
            accountDeleted: true,
            admin: false,
            superAdmin: false,
            deletedAt: FieldValue?.serverTimestamp ? FieldValue.serverTimestamp() : new Date().toISOString()
          }, { merge: true });
        }

        await writeServerAuditLog(db, FieldValue, {
          actorUid: actor.uid,
          actorEmail: actor.email,
          action: 'USER_DELETE',
          target: uid,
          summary: `Deleted auth & directory account for ${target.email || uid} (financial history preserved)`,
          previousValue: { email: target.email || '', displayName: target.displayName || '', role: target.customClaims?.role || 'user' },
          newValue: { accountDeleted: true, financialRecordsPreserved: true }
        });

        sendJson(res, 200, {
          ok: true,
          uid,
          financialRecordsPreserved: true,
          message: 'User account removed. Financial records and transaction history remain preserved.'
        });
      }
    } catch (err) {
      if (err?.code === 'auth/user-not-found') {
        sendJson(res, 404, { ok: false, error: 'user_not_found', message: 'User account was not found.' });
        return;
      }
      if (err?.code === 'auth/email-already-exists') {
        sendJson(res, 409, { ok: false, error: 'email_exists', message: 'An account with this email address already exists.' });
        return;
      }
      console.error(`[AdminUsers] Action ${action} failed (code=${err?.code || err?.name || 'unknown'})`);
      sendJson(res, 500, { ok: false, error: 'admin_users_error', message: 'Could not complete the requested user action.' });
    }
  };
}

module.exports = createUsersHandler();
module.exports.createUsersHandler = createUsersHandler;
