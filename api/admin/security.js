/**
 * Protected Enterprise Admin Control Center — Security Center & Audit Logs API
 * Route: POST /api/admin/security
 *
 * Actions (strictly RBAC-enforced server-side):
 *  - overview    (security.view)  -> Safe security posture summary: suspended/disabled accounts, recent sign-ins,
 *                                    admin login failed attempt counters (NO raw IPs, secrets, or tokens),
 *                                    role/permission changes, email delivery summary
 *  - auditLogs   (audit.view)     -> Search, filter (action/actor/target), paginate permanent audit logs
 *  - exportAudit (audit.export)   -> Safe CSV-ready audit log export (sanitized)
 */

const { handlePreflightAndMethod, sendJson, readJsonBody } = require('../_lib/httpUtils');
const { AuthTokenError } = require('../_lib/verifyFirebaseToken');
const {
  requireAdminPermission,
  listAllAuthUsers,
  loadDirectoryMap,
  buildUserRecord,
  toIsoTimestamp
} = require('../_lib/rbacService');

function cleanText(val, max = 120) {
  return String(val ?? '').trim().slice(0, max);
}

const SECURITY_ACTION_SET = new Set([
  'ROLE_CHANGE',
  'ROLE_CREATE',
  'ROLE_UPDATE',
  'ROLE_DELETE',
  'ROLE_PERMISSIONS_UPDATE',
  'USER_PERMISSIONS_UPDATE',
  'USER_SUSPEND',
  'USER_DISABLE',
  'USER_RESTORE',
  'USER_DELETE',
  'USER_CREATE',
  'PASSWORD_RESET_EMAIL',
  'SYSTEM_CONFIG_UPDATE',
  'TEMP_ADMIN_LOGIN',
  'FIRST_SUPER_ADMIN_INIT'
]);

function normalizeAuditDoc(d) {
  const data = typeof d.data === 'function' ? (d.data() || {}) : {};
  return {
    id: d.id,
    actorUid: String(data.actorUid || ''),
    actorEmail: String(data.actorEmail || ''),
    action: String(data.action || ''),
    target: String(data.target || ''),
    summary: String(data.summary || ''),
    previousValue: data.previousValue ?? null,
    newValue: data.newValue ?? null,
    details: data.details ?? null,
    createdAt: toIsoTimestamp(data.createdAt)
  };
}

function getActionPermission(action) {
  switch (action) {
    case 'overview':
      return ['security', 'view'];
    case 'auditLogs':
      return ['audit', 'view'];
    case 'exportAudit':
      return ['audit', 'export'];
    default:
      return ['security', 'view'];
  }
}

function createSecurityHandler(deps = {}) {
  return async function adminSecurityHandler(req, res) {
    const env = deps.env || process.env;
    if (!handlePreflightAndMethod(req, res, 'POST', env)) return;

    let body = {};
    try {
      body = await readJsonBody(req, 16_384);
    } catch (err) {
      sendJson(res, err?.statusCode || 400, { ok: false, error: 'invalid_json', message: 'Invalid JSON request body.' });
      return;
    }

    const action = cleanText(body.action || 'overview', 32);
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

    if (!['overview', 'auditLogs', 'exportAudit'].includes(action)) {
      sendJson(res, 400, { ok: false, error: 'invalid_action', message: 'Unsupported security action.' });
      return;
    }

    const { auth, db } = ctx;

    try {
      if (action === 'overview') {
        const [authUsers, dirMap] = await Promise.all([listAllAuthUsers(auth), loadDirectoryMap(db)]);
        const users = authUsers.map((u) => buildUserRecord(u, dirMap.get(u.uid)));

        const restrictedAccounts = users.filter((u) => u.accountStatus === 'suspended' || u.accountStatus === 'disabled' || u.disabled);
        const recentSignIns = [...users]
          .filter((u) => u.lastSignInAt)
          .sort((a, b) => (Date.parse(b.lastSignInAt || '') || 0) - (Date.parse(a.lastSignInAt || '') || 0))
          .slice(0, 12)
          .map((u) => ({
            uid: u.uid,
            email: u.email,
            displayName: u.displayName,
            role: u.role,
            accountStatus: u.accountStatus,
            emailVerified: u.emailVerified,
            lastSignInAt: u.lastSignInAt,
            providers: u.providers
          }));

        // Aggregate failed attempt counters ONLY — never return raw IPs, keys, or secrets
        let failedTempAdminAttempts = 0;
        let lockedTempAdminBuckets = 0;
        let emailDeliverySummary = { sent: 0, failed: 0, total: 0 };
        let securityEvents = [];
        let roleChangeEvents = [];

        if (db && typeof db.collection === 'function') {
          try {
            const rlSnap = await db.collection('tempAdminRateLimits').get();
            const now = Date.now();
            for (const d of rlSnap?.docs || []) {
              const data = d.data() || {};
              failedTempAdminAttempts += Number(data.attempts || 0);
              if (Number(data.lockedUntilMs || 0) > now) lockedTempAdminBuckets += 1;
            }
          } catch {
            // Optional diagnostic
          }

          try {
            const mailSnap = await db.collection('emailDeliveryLogs').orderBy('createdAt', 'desc').limit(100).get();
            for (const d of mailSnap?.docs || []) {
              const data = d.data() || {};
              emailDeliverySummary.total += 1;
              if (data.status === 'sent' || data.status === 'accepted') emailDeliverySummary.sent += 1;
              else if (data.status === 'failed' || data.status === 'error') emailDeliverySummary.failed += 1;
            }
          } catch {
            // Optional diagnostic
          }

          try {
            const auditSnap = await db.collection('auditLogs').orderBy('createdAt', 'desc').limit(100).get();
            const allLogs = (auditSnap?.docs || []).map(normalizeAuditDoc);
            securityEvents = allLogs.filter((l) => SECURITY_ACTION_SET.has(l.action)).slice(0, 20);
            roleChangeEvents = allLogs.filter((l) => l.action.startsWith('ROLE_') || l.action.includes('PERMISSIONS')).slice(0, 15);
          } catch {
            securityEvents = [];
          }
        }

        sendJson(res, 200, {
          ok: true,
          summary: {
            totalAccounts: users.length,
            activeAccounts: users.length - restrictedAccounts.length,
            restrictedAccountsCount: restrictedAccounts.length,
            unverifiedEmailCount: users.filter((u) => !u.emailVerified).length,
            superAdminCount: users.filter((u) => u.isSuperAdmin).length,
            failedTempAdminAttempts,
            lockedTempAdminBuckets,
            emailDeliverySummary
          },
          restrictedAccounts,
          recentSignIns,
          securityEvents,
          roleChangeEvents
        });
        return;
      }

      // Fetch audit logs for filtering / pagination / export
      let logs = [];
      if (db && typeof db.collection === 'function') {
        const snap = await db.collection('auditLogs').orderBy('createdAt', 'desc').limit(500).get();
        logs = (snap?.docs || []).map(normalizeAuditDoc);
      }

      const search = cleanText(body.search || '', 120).toLowerCase();
      const actionFilter = cleanText(body.actionFilter || '', 64).toUpperCase();
      const actorFilter = cleanText(body.actorFilter || '', 160).toLowerCase();

      if (actionFilter && actionFilter !== 'ALL') {
        logs = logs.filter((l) => l.action === actionFilter);
      }
      if (actorFilter) {
        logs = logs.filter((l) => l.actorEmail.toLowerCase().includes(actorFilter) || l.actorUid.toLowerCase().includes(actorFilter));
      }
      if (search) {
        logs = logs.filter((l) =>
          l.action.toLowerCase().includes(search) ||
          l.target.toLowerCase().includes(search) ||
          l.summary.toLowerCase().includes(search) ||
          l.actorEmail.toLowerCase().includes(search) ||
          l.actorUid.toLowerCase().includes(search)
        );
      }

      if (action === 'exportAudit') {
        sendJson(res, 200, {
          ok: true,
          rows: logs.slice(0, 500),
          exportedAt: new Date().toISOString()
        });
        return;
      }

      const page = Math.max(0, Number.parseInt(body.page, 10) || 0);
      const pageSize = Math.min(100, Math.max(10, Number.parseInt(body.pageSize, 10) || 25));
      const total = logs.length;
      const items = logs.slice(page * pageSize, page * pageSize + pageSize);
      const actionTypes = Array.from(new Set(logs.map((l) => l.action).filter(Boolean))).sort();

      sendJson(res, 200, {
        ok: true,
        logs: items,
        total,
        page,
        pageSize,
        totalPages: Math.max(1, Math.ceil(total / pageSize)),
        actionTypes
      });
    } catch (err) {
      console.error(`[AdminSecurity] Action ${action} failed (code=${err?.code || err?.name || 'unknown'})`);
      sendJson(res, 500, { ok: false, error: 'admin_security_error', message: 'Could not load security diagnostics.' });
    }
  };
}

module.exports = createSecurityHandler();
module.exports.createSecurityHandler = createSecurityHandler;
