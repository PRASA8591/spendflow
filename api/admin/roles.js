/**
 * Protected Enterprise Admin Control Center — Role & Permission Management API
 * Route: POST /api/admin/roles
 *
 * Actions (strictly RBAC-enforced server-side):
 *  - list              (roles.view)       -> All roles (system + custom), user counts, modules, actions
 *  - create            (roles.create)     -> Create a custom role in Firestore adminRoles/{roleId}
 *  - update            (roles.edit)       -> Update custom or non-protected role name, description, permissions
 *  - assignPermissions (permissions.edit) -> Update a role's permission matrix
 *  - delete            (roles.delete)     -> Delete an unused custom role (blocks system roles & roles with assigned users)
 *  - usersByRole       (roles.view)       -> List users assigned to a specific role
 */

const { handlePreflightAndMethod, sendJson, readJsonBody } = require('../_lib/httpUtils');
const { AuthTokenError } = require('../_lib/verifyFirebaseToken');
const {
  MODULES,
  ACTIONS,
  MODULE_LABELS,
  requireAdminPermission,
  normalizeRoleId,
  normalizePermissions,
  listAllAuthUsers,
  loadDirectoryMap,
  buildUserRecord,
  writeServerAuditLog
} = require('../_lib/rbacService');

function cleanText(val, max = 120) {
  return String(val ?? '').trim().slice(0, max);
}

function getActionPermission(action) {
  switch (action) {
    case 'list':
    case 'usersByRole':
      return ['roles', 'view'];
    case 'create':
      return ['roles', 'create'];
    case 'update':
      return ['roles', 'edit'];
    case 'assignPermissions':
      return ['permissions', 'edit'];
    case 'delete':
      return ['roles', 'delete'];
    default:
      return ['roles', 'view'];
  }
}

function createRolesHandler(deps = {}) {
  return async function adminRolesHandler(req, res) {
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
    const validActions = new Set(['list', 'create', 'update', 'assignPermissions', 'delete', 'usersByRole']);
    if (!validActions.has(action)) {
      sendJson(res, 400, { ok: false, error: 'invalid_action', message: 'Unsupported roles action.' });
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

    const { authUser: actor, isSuperAdmin: actorIsSuper, roleMap, auth, db, FieldValue } = ctx;

    try {
      if (action === 'list') {
        const [authUsers, dirMap] = await Promise.all([listAllAuthUsers(auth), loadDirectoryMap(db)]);
        const counts = {};
        for (const u of authUsers) {
          const rec = buildUserRecord(u, dirMap.get(u.uid));
          counts[rec.role] = (counts[rec.role] || 0) + 1;
        }
        const roles = Array.from(roleMap.values())
          .sort((a, b) => (b.priority || 0) - (a.priority || 0) || a.name.localeCompare(b.name))
          .map((r) => ({ ...r, userCount: counts[r.id] || 0 }));

        sendJson(res, 200, {
          ok: true,
          roles,
          modules: MODULES.map((m) => ({ id: m, label: MODULE_LABELS[m] || m })),
          actions: ACTIONS
        });
        return;
      }

      if (action === 'usersByRole') {
        const roleId = normalizeRoleId(body.roleId);
        const [authUsers, dirMap] = await Promise.all([listAllAuthUsers(auth), loadDirectoryMap(db)]);
        const matched = authUsers
          .map((u) => buildUserRecord(u, dirMap.get(u.uid)))
          .filter((u) => u.role === roleId);
        sendJson(res, 200, { ok: true, roleId, users: matched });
        return;
      }

      if (action === 'create') {
        const rawId = cleanText(body.id || body.name, 40);
        const roleId = normalizeRoleId(rawId);
        const name = cleanText(body.name, 60);
        const description = cleanText(body.description || '', 240);
        const permissions = normalizePermissions(body.permissions || {});

        if (!roleId || roleId === 'user' || roleId.length < 2) {
          sendJson(res, 400, { ok: false, error: 'invalid_role_id', message: 'Provide a valid role name (at least 2 characters).' });
          return;
        }
        if (!name) {
          sendJson(res, 400, { ok: false, error: 'missing_name', message: 'Role display name is required.' });
          return;
        }
        if (roleMap.has(roleId)) {
          sendJson(res, 409, { ok: false, error: 'role_exists', message: `A role with ID "${roleId}" already exists.` });
          return;
        }
        if (!actorIsSuper && (permissions.roles.includes('manage') || permissions.roles.includes('delete') || permissions.permissions.includes('manage'))) {
          sendJson(res, 403, { ok: false, error: 'escalation_blocked', message: 'Only a Super Admin can grant role/permission management rights.' });
          return;
        }

        const nowTs = FieldValue?.serverTimestamp ? FieldValue.serverTimestamp() : new Date().toISOString();
        const docPayload = {
          id: roleId,
          name,
          description,
          isSystem: false,
          isProtected: false,
          priority: 30,
          permissions,
          createdByUid: actor.uid,
          updatedByUid: actor.uid,
          createdAt: nowTs,
          updatedAt: nowTs
        };
        if (db && typeof db.collection === 'function') {
          await db.collection('adminRoles').doc(roleId).set(docPayload);
        }

        await writeServerAuditLog(db, FieldValue, {
          actorUid: actor.uid,
          actorEmail: actor.email,
          action: 'ROLE_CREATE',
          target: roleId,
          summary: `Created custom role "${name}" (${roleId})`,
          previousValue: null,
          newValue: { id: roleId, name, description, permissions }
        });

        sendJson(res, 201, { ok: true, role: { ...docPayload, userCount: 0 }, message: `Role "${name}" created.` });
        return;
      }

      if (action === 'update' || action === 'assignPermissions') {
        const roleId = normalizeRoleId(body.roleId || body.id);
        if (!roleId || !roleMap.has(roleId)) {
          sendJson(res, 404, { ok: false, error: 'role_not_found', message: 'Role not found.' });
          return;
        }
        const existing = roleMap.get(roleId);
        if (existing.isProtected || roleId === 'superadmin') {
          sendJson(res, 403, {
            ok: false,
            error: 'role_protected',
            message: 'The Super Admin role is immutable and protected to prevent lockout.'
          });
          return;
        }

        const nextName = action === 'update' && body.name !== undefined ? cleanText(body.name, 60) : existing.name;
        const nextDesc = action === 'update' && body.description !== undefined ? cleanText(body.description, 240) : existing.description;
        const nextPerms = body.permissions !== undefined ? normalizePermissions(body.permissions) : existing.permissions;

        if (!nextName) {
          sendJson(res, 400, { ok: false, error: 'missing_name', message: 'Role display name cannot be empty.' });
          return;
        }
        if (!actorIsSuper && (nextPerms.roles.includes('manage') || nextPerms.roles.includes('delete') || nextPerms.permissions.includes('manage'))) {
          sendJson(res, 403, { ok: false, error: 'escalation_blocked', message: 'Only a Super Admin can grant role/permission management rights.' });
          return;
        }

        const nowTs = FieldValue?.serverTimestamp ? FieldValue.serverTimestamp() : new Date().toISOString();
        const updatedDoc = {
          id: roleId,
          name: nextName,
          description: nextDesc,
          isSystem: Boolean(existing.isSystem),
          isProtected: false,
          priority: existing.priority || 30,
          permissions: nextPerms,
          updatedByUid: actor.uid,
          updatedAt: nowTs
        };
        if (db && typeof db.collection === 'function') {
          await db.collection('adminRoles').doc(roleId).set(updatedDoc, { merge: true });
        }

        await writeServerAuditLog(db, FieldValue, {
          actorUid: actor.uid,
          actorEmail: actor.email,
          action: action === 'assignPermissions' ? 'ROLE_PERMISSIONS_UPDATE' : 'ROLE_UPDATE',
          target: roleId,
          summary: `Updated ${action === 'assignPermissions' ? 'permissions for' : 'role'} "${nextName}"`,
          previousValue: { name: existing.name, description: existing.description, permissions: existing.permissions },
          newValue: { name: nextName, description: nextDesc, permissions: nextPerms }
        });

        sendJson(res, 200, { ok: true, role: updatedDoc, message: `Role "${nextName}" updated.` });
        return;
      }

      if (action === 'delete') {
        const roleId = normalizeRoleId(body.roleId || body.id);
        if (!roleId || !roleMap.has(roleId)) {
          sendJson(res, 404, { ok: false, error: 'role_not_found', message: 'Role not found.' });
          return;
        }
        const existing = roleMap.get(roleId);
        if (existing.isSystem || existing.isProtected) {
          sendJson(res, 403, { ok: false, error: 'system_role_protected', message: 'Default system roles cannot be deleted.' });
          return;
        }

        const [authUsers, dirMap] = await Promise.all([listAllAuthUsers(auth), loadDirectoryMap(db)]);
        const assignedCount = authUsers
          .map((u) => buildUserRecord(u, dirMap.get(u.uid)))
          .filter((u) => u.role === roleId).length;
        if (assignedCount > 0) {
          sendJson(res, 409, {
            ok: false,
            error: 'role_in_use',
            message: `Cannot delete "${existing.name}" because ${assignedCount} user(s) are currently assigned to it.`
          });
          return;
        }

        if (db && typeof db.collection === 'function') {
          await db.collection('adminRoles').doc(roleId).delete();
        }

        await writeServerAuditLog(db, FieldValue, {
          actorUid: actor.uid,
          actorEmail: actor.email,
          action: 'ROLE_DELETE',
          target: roleId,
          summary: `Deleted unused custom role "${existing.name}"`,
          previousValue: { id: roleId, name: existing.name, permissions: existing.permissions },
          newValue: null
        });

        sendJson(res, 200, { ok: true, roleId, message: `Role "${existing.name}" deleted.` });
      }
    } catch (err) {
      console.error(`[AdminRoles] Action ${action} failed (code=${err?.code || err?.name || 'unknown'})`);
      sendJson(res, 500, { ok: false, error: 'admin_roles_error', message: 'Could not complete the requested role action.' });
    }
  };
}

module.exports = createRolesHandler();
module.exports.createRolesHandler = createRolesHandler;
