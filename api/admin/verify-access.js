/**
 * POST /api/admin/verify-access
 *
 * Protected Admin Panel API endpoint verifying Super Admin authorization strictly
 * via Firebase ID Token custom claims (never email-only checks or client body fields).
 */

const { handlePreflightAndMethod, sendJson } = require('../_lib/httpUtils');
const { verifySuperAdminRequest, AuthTokenError } = require('../_lib/verifyFirebaseToken');

function createVerifyAdminAccessHandler(deps = {}) {
  return async function handler(req, res) {
    const env = deps.env || process.env;
    if (!handlePreflightAndMethod(req, res, 'POST', env)) return;

    try {
      const adminUser = await verifySuperAdminRequest(req, {
        authOverride: deps.auth || null,
        checkRevoked: true,
        env
      });
      sendJson(res, 200, {
        ok: true,
        isSuperAdmin: true,
        uid: adminUser.uid,
        email: adminUser.email,
        role: adminUser.claims?.role || 'superadmin',
        authorizationSource: 'custom_claim'
      });
    } catch (err) {
      const status = err instanceof AuthTokenError ? err.statusCode : 401;
      sendJson(res, status, {
        ok: false,
        isSuperAdmin: false,
        error: err?.code || 'unauthorized',
        message: err?.message || 'Administrator access is required.'
      });
    }
  };
}

module.exports = createVerifyAdminAccessHandler();
module.exports.createVerifyAdminAccessHandler = createVerifyAdminAccessHandler;
