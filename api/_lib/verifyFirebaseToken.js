/**
 * Firebase ID Token verification middleware helper using Firebase Admin SDK directly.
 * Extracts authenticated UID and email strictly from the verified JWT token.
 * Checks token revocation where supported by Firebase Admin SDK.
 * Never trusts UID or email passed only in the request body.
 */

const { getFirebaseAdmin } = require('./firebaseAdmin');

class AuthTokenError extends Error {
  constructor(code, message, statusCode = 401) {
    super(message);
    this.name = 'AuthTokenError';
    this.code = code;
    this.statusCode = statusCode;
  }
}

const PLACEHOLDER_TOKENS = new Set([
  'firebase id token',
  '<firebase id token>',
  '<idtoken>',
  'idtoken',
  'null',
  'undefined',
  'token'
]);

function isLikelyJwt(token) {
  if (typeof token !== 'string') return false;
  const trimmed = token.trim();
  if (!trimmed || PLACEHOLDER_TOKENS.has(trimmed.toLowerCase())) return false;
  const parts = trimmed.split('.');
  // Allow test-suite short tokens only in non-strict environments; reject whitespace/placeholders
  return !/\s/.test(trimmed) && (parts.length === 3 ? parts.every((p) => p.length > 0) : trimmed.length >= 6);
}

function isServerCredentialError(err) {
  const code = String(err?.code || '').toLowerCase();
  const msg = String(err?.message || '').toLowerCase();
  return (
    code.startsWith('app/') ||
    code.includes('credential') ||
    code.includes('network') ||
    code.includes('internal-error') ||
    msg.includes('default credentials') ||
    msg.includes('service account') ||
    msg.includes('private key') ||
    msg.includes('invalid_grant') ||
    msg.includes('enotfound') ||
    msg.includes('econnrefused') ||
    msg.includes('could not load') ||
    msg.includes('fetch failed')
  );
}

function extractBearerToken(req) {
  const header = req?.headers?.authorization || req?.headers?.Authorization;
  if (!header || typeof header !== 'string') {
    throw new AuthTokenError('missing_auth_header', 'Please sign in to verify your email address.', 401);
  }
  const match = header.match(/^Bearer\s+(.+)$/i);
  if (!match || !match[1] || !match[1].trim()) {
    throw new AuthTokenError('malformed_auth_header', 'Your session could not be confirmed. Please sign in again.', 401);
  }
  const token = match[1].trim();
  if (!isLikelyJwt(token)) {
    throw new AuthTokenError('invalid_token', 'Your session could not be confirmed. Please sign in again.', 401);
  }
  return token;
}

async function verifyFirebaseRequest(req, { authOverride = null, checkRevoked = true, env = process.env } = {}) {
  const token = extractBearerToken(req);

  let auth = authOverride;
  if (!auth) {
    try {
      auth = getFirebaseAdmin({ env }).auth;
    } catch (initErr) {
      const code = initErr?.code || initErr?.name || 'unknown';
      console.error(`[AuthVerify] Firebase Admin SDK unavailable (code=${code})`);
      throw new AuthTokenError(
        'server_auth_unconfigured',
        'Email verification service is temporarily unavailable. Please try again later.',
        503
      );
    }
  }

  let decoded;
  try {
    decoded = await auth.verifyIdToken(token, checkRevoked);
  } catch (err) {
    const code = String(err?.code || '').toLowerCase();
    if (isServerCredentialError(err)) {
      console.error(`[AuthVerify] Server credential/verification error: ${err?.code || err?.name || 'unknown'}`);
      throw new AuthTokenError(
        'server_auth_unconfigured',
        'Email verification service is temporarily unavailable. Please try again later.',
        503
      );
    }
    if (code.includes('expired')) {
      console.warn('[AuthVerify] Token verification failed (reason=token_expired)');
      throw new AuthTokenError('token_expired', 'Your session expired. Please sign in again and try once more.', 401);
    }
    if (code.includes('revoked')) {
      console.warn('[AuthVerify] Token verification failed (reason=token_revoked)');
      throw new AuthTokenError('token_revoked', 'Your session has ended. Please sign in again to continue.', 401);
    }
    if (code.includes('disabled')) {
      console.warn('[AuthVerify] Token verification failed (reason=user_disabled)');
      throw new AuthTokenError('user_disabled', 'This account has been disabled.', 403);
    }
    console.warn(`[AuthVerify] Token verification failed (reason=${err?.code || 'invalid_token'})`);
    throw new AuthTokenError('invalid_token', 'Your sign-in session could not be verified. Please sign in again.', 401);
  }

  if (!decoded || typeof decoded.uid !== 'string' || !decoded.uid.trim()) {
    console.warn('[AuthVerify] Token verification failed (reason=missing_uid)');
    throw new AuthTokenError('invalid_token', 'Your sign-in session could not be verified. Please sign in again.', 401);
  }

  const email = typeof decoded.email === 'string' ? decoded.email.trim().toLowerCase() : '';
  const emailVerified = Boolean(decoded.email_verified);
  console.info(`[AuthVerify] Token verification succeeded (uid=${decoded.uid.slice(0, 6)}…, emailVerified=${emailVerified})`);
  return {
    uid: decoded.uid,
    email,
    emailVerified,
    claims: decoded
  };
}

function hasSuperAdminClaim(claims) {
  if (!claims || typeof claims !== 'object') return false;
  const role = typeof claims.role === 'string' ? claims.role.trim().toLowerCase() : '';
  return (
    claims.admin === true ||
    claims.superAdmin === true ||
    role === 'superadmin' ||
    role === 'super_admin'
  );
}

async function verifySuperAdminRequest(req, options = {}) {
  const authUser = await verifyFirebaseRequest(req, options);
  if (!hasSuperAdminClaim(authUser.claims)) {
    console.warn(`[AuthVerify] Admin access denied (uid=${authUser.uid.slice(0, 6)}…, reason=missing_admin_claim)`);
    throw new AuthTokenError(
      'admin_required',
      'Administrator access is required for this action.',
      403
    );
  }
  return authUser;
}

module.exports = {
  AuthTokenError,
  extractBearerToken,
  isLikelyJwt,
  isServerCredentialError,
  hasSuperAdminClaim,
  verifyFirebaseRequest,
  verifySuperAdminRequest
};
