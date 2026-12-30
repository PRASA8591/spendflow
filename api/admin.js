/**
 * Consolidated Vercel Serverless Function: /api/admin/*
 * Single Hobby-plan function entry point preserving all original /api/admin/* URLs verbatim.
 *
 * Routed endpoints (delegated directly with zero header/body/auth mutation):
 *  - POST /api/admin/promote-super-admin
 *  - POST /api/admin/temporary-login
 *  - POST /api/admin/verify-access
 *  - POST /api/admin/users
 *  - POST /api/admin/roles
 *  - POST /api/admin/security
 */

const { createAllowlistRouter } = require('./_lib/routerUtils');

const ADMIN_ROUTES = {
  'promote-super-admin': require('./_admin/promote-super-admin'),
  'temporary-login': require('./_admin/temporary-login'),
  'verify-access': require('./_admin/verify-access'),
  users: require('./_admin/users'),
  roles: require('./_admin/roles'),
  security: require('./_admin/security')
};

const adminRouter = createAllowlistRouter('/api/admin', ADMIN_ROUTES);

module.exports = adminRouter;
module.exports.ADMIN_ROUTES = ADMIN_ROUTES;
module.exports.createAdminRouter = (overrides = {}, opts = {}) =>
  createAllowlistRouter('/api/admin', { ...ADMIN_ROUTES, ...overrides }, opts);
