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

function extractBearerToken(req) {
  const header = req?.headers?.authorization || req?.headers?.Authorization;
  if (!header || typeof header !== 'string') {
    throw new AuthTokenError('missing_auth_header', 'Missing Authorization: Bearer header.', 401);
  }
  const match = header.match(/^Bearer\s+(.+)$/i);
  if (!match || !match[1] || !match[1].trim()) {
    throw new AuthTokenError('malformed_auth_header', 'Authorization header must use Bearer token format.', 401);
  }
  return match[1].trim();
}

async function verifyFirebaseRequest(req, { authOverride = null, checkRevoked = true } = {}) {
  const token = extractBearerToken(req);
  const auth = authOverride || getFirebaseAdmin().auth;

  let decoded;
  try {
    decoded = await auth.verifyIdToken(token, checkRevoked);
  } catch (err) {
    const code = String(err?.code || '').toLowerCase();
    if (code.includes('expired')) {
      throw new AuthTokenError('token_expired', 'Firebase ID token has expired. Please sign in again.', 401);
    }
    if (code.includes('revoked')) {
      throw new AuthTokenError('token_revoked', 'Firebase session has been revoked. Please sign in again.', 401);
    }
    if (code.includes('disabled')) {
      throw new AuthTokenError('user_disabled', 'This user account has been disabled.', 403);
    }
    throw new AuthTokenError('invalid_token', 'Invalid Firebase ID token.', 401);
  }

  if (!decoded || typeof decoded.uid !== 'string' || !decoded.uid.trim()) {
    throw new AuthTokenError('invalid_token', 'Verified token is missing a valid UID.', 401);
  }

  const email = typeof decoded.email === 'string' ? decoded.email.trim().toLowerCase() : '';
  return {
    uid: decoded.uid,
    email,
    emailVerified: Boolean(decoded.email_verified),
    claims: decoded
  };
}

module.exports = {
  AuthTokenError,
  extractBearerToken,
  verifyFirebaseRequest
};
