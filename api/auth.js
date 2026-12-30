/**
 * Consolidated Vercel Serverless Function: /api/auth/*
 * Single Hobby-plan function entry point preserving all original /api/auth/* URLs verbatim.
 *
 * Routed endpoints (delegated directly with zero header/body/auth mutation):
 *  - POST /api/auth/password-reset
 *  - POST /api/auth/send-verification
 *  - POST /api/auth/register/request-otp
 *  - POST /api/auth/register/verify-otp
 */

const { createAllowlistRouter } = require('./_lib/routerUtils');

const AUTH_ROUTES = {
  'password-reset': require('./_auth/password-reset'),
  'send-verification': require('./_auth/send-verification'),
  'register/request-otp': require('./_auth/register/request-otp'),
  'register/verify-otp': require('./_auth/register/verify-otp')
};

const authRouter = createAllowlistRouter('/api/auth', AUTH_ROUTES);

module.exports = authRouter;
module.exports.AUTH_ROUTES = AUTH_ROUTES;
module.exports.createAuthRouter = (overrides = {}, opts = {}) =>
  createAllowlistRouter('/api/auth', { ...AUTH_ROUTES, ...overrides }, opts);
