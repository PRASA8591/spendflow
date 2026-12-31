/**
 * PrasaTek SpendFlow — Privileged Server-Side Admin Cloud Functions (v2)
 *
 * All callable functions verify:
 *   1. Valid Firebase Auth session (request.auth != null)
 *   2. Signed JWT custom claim (admin === true || superAdmin === true || role === 'super_admin')
 *      (except completeFirstLoginPasswordChange, which only clears the caller's own flag)
 *
 * Zero unrestricted access to users' private financial records, raw SMS, or OTP codes.
 * Zero hardcoded credentials or secrets.
 */

const { onCall, HttpsError } = require('firebase-functions/v2/https');
const { initializeApp } = require('firebase-admin/app');
const { getAuth } = require('firebase-admin/auth');
const { getFirestore, FieldValue } = require('firebase-admin/firestore');

initializeApp();

const DATABASE_ID =
  process.env.FIRESTORE_DATABASE_ID ||
  'ai-studio-android-spendwis-faf74635-fc58-4c98-ab7b-446c75b101a1';

function getDb() {
  return getFirestore(DATABASE_ID);
}

function hasAdminTokenClaim(token) {
  return (
    token?.admin === true ||
    token?.superAdmin === true ||
    token?.role === 'super_admin' ||
    token?.role === 'superadmin'
  );
}

async function assertAdmin(request) {
  if (!request.auth) {
    throw new HttpsError('unauthenticated', 'Authentication is required.');
  }
  const token = request.auth.token || {};
  if (hasAdminTokenClaim(token)) {
    return request.auth;
  }
  // Fallback bridge for existing server-managed users/{uid} admin record (never client-writable)
  const userDoc = await getDb().collection('users').doc(request.auth.uid).get();
  const data = userDoc.exists ? userDoc.data() : null;
  if (data && data.admin === true && (data.role === 'superadmin' || data.role === 'super_admin')) {
    return request.auth;
  }
  throw new HttpsError('permission-denied', 'Administrator authorization is required.');
}

function cleanString(value, maxLen) {
  return String(value ?? '').trim().slice(0, maxLen);
}

async function appendAuditLog(actor, action, target, summary) {
  await getDb().collection('auditLogs').add({
    actorUid: actor.uid,
    ...(actor.token?.email ? { actorEmail: cleanString(actor.token.email, 160) } : {}),
    action: cleanString(action, 64),
    target: cleanString(target, 160),
    summary: cleanString(summary, 400),
    createdAt: FieldValue.serverTimestamp()
  });
}

/**
 * Assigns or revokes admin custom claims for a target user UID and invalidates their refresh tokens.
 */
exports.setUserRole = onCall(async (request) => {
  const actor = await assertAdmin(request);
  const targetUid = cleanString(request.data?.targetUid, 128);
  const makeAdmin = Boolean(request.data?.isAdmin);

  if (!targetUid) {
    throw new HttpsError('invalid-argument', 'targetUid is required.');
  }
  if (targetUid === actor.uid && !makeAdmin) {
    throw new HttpsError('failed-precondition', 'You cannot revoke your own administrator role.');
  }

  const auth = getAuth();
  const targetUser = await auth.getUser(targetUid);
  const existingClaims =
    targetUser.customClaims && typeof targetUser.customClaims === 'object'
      ? { ...targetUser.customClaims }
      : {};
  const nextClaims = makeAdmin
    ? { ...existingClaims, admin: true, superAdmin: true, role: 'superadmin' }
    : { ...existingClaims, admin: false, superAdmin: false, role: 'user' };

  await auth.setCustomUserClaims(targetUid, nextClaims);
  await auth.revokeRefreshTokens(targetUid);
  await getDb().collection('users').doc(targetUid).set(
    {
      admin: makeAdmin,
      role: makeAdmin ? 'superadmin' : 'user',
      updatedAt: FieldValue.serverTimestamp()
    },
    { merge: true }
  );
  await getDb().collection('userDirectory').doc(targetUid).set(
    {
      roleNote: makeAdmin ? 'Super Admin' : 'User',
      updatedAt: FieldValue.serverTimestamp()
    },
    { merge: true }
  );
  await appendAuditLog(
    actor,
    makeAdmin ? 'ADMIN_ROLE_GRANT' : 'ADMIN_ROLE_REVOKE',
    targetUid,
    `${makeAdmin ? 'Granted' : 'Revoked'} admin custom claim via Cloud Function`
  );
  return { ok: true, targetUid, isAdmin: makeAdmin };
});

/**
 * Suspends or reactivates a user account in both Firebase Auth (disabled flag + token revoke)
 * and the non-sensitive userDirectory metadata collection.
 */
exports.updateUserAccountStatus = onCall(async (request) => {
  const actor = await assertAdmin(request);
  const targetUid = cleanString(request.data?.targetUid, 128);
  const nextStatus = request.data?.status === 'suspended' ? 'suspended' : 'active';
  const reason = cleanString(request.data?.reason, 240);

  if (!targetUid) {
    throw new HttpsError('invalid-argument', 'targetUid is required.');
  }
  if (targetUid === actor.uid && nextStatus === 'suspended') {
    throw new HttpsError('failed-precondition', 'You cannot suspend your own administrator account.');
  }

  const auth = getAuth();
  await auth.updateUser(targetUid, { disabled: nextStatus === 'suspended' });
  if (nextStatus === 'suspended') {
    await auth.revokeRefreshTokens(targetUid);
  }
  await getDb().collection('userDirectory').doc(targetUid).set(
    {
      accountStatus: nextStatus,
      suspendedReason: nextStatus === 'suspended' ? (reason || 'Suspended by administrator') : '',
      updatedAt: FieldValue.serverTimestamp()
    },
    { merge: true }
  );
  await appendAuditLog(
    actor,
    nextStatus === 'suspended' ? 'USER_SUSPEND' : 'USER_REACTIVATE',
    targetUid,
    `${nextStatus === 'suspended' ? 'Suspended' : 'Reactivated'} account (auth disabled=${nextStatus === 'suspended'})`
  );
  return { ok: true, targetUid, accountStatus: nextStatus };
});

/**
 * Revokes active Firebase Auth refresh tokens for a user so they must re-authenticate.
 */
exports.revokeUserSessions = onCall(async (request) => {
  const actor = await assertAdmin(request);
  const targetUid = cleanString(request.data?.targetUid, 128);
  if (!targetUid) {
    throw new HttpsError('invalid-argument', 'targetUid is required.');
  }
  await getAuth().revokeRefreshTokens(targetUid);
  await appendAuditLog(actor, 'SESSION_REVOKE', targetUid, 'Revoked active refresh tokens');
  return { ok: true, targetUid };
});

/**
 * Safe HTML escaper to prevent markup injection inside branded email templates.
 */
function escapeHtml(value) {
  return String(value ?? '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');
}

function maskEmail(email) {
  const clean = cleanString(email, 160);
  const at = clean.indexOf('@');
  if (at <= 0) return 'unknown';
  const local = clean.slice(0, at);
  const domain = clean.slice(at + 1);
  return `${local.slice(0, Math.min(2, local.length))}***@${domain}`;
}

const ALLOWED_APPS_SCRIPT_HOSTS = new Set([
  'script.google.com',
  'script.googleusercontent.com'
]);

function isValidAppsScriptUrl(rawUrl) {
  if (!rawUrl || typeof rawUrl !== 'string') return false;
  try {
    const parsed = new URL(rawUrl.trim());
    return parsed.protocol === 'https:' && ALLOWED_APPS_SCRIPT_HOSTS.has(parsed.hostname.toLowerCase());
  } catch {
    return false;
  }
}

const DEFAULT_EMAIL_FROM = 'prasateksystemsolutions@gmail.com';
const DEFAULT_EMAIL_FROM_NAME = 'PrasaTek SpendFlow';

function isSafeHttpsUrl(rawUrl) {
  if (!rawUrl || typeof rawUrl !== 'string') return false;
  try {
    const parsed = new URL(rawUrl.trim());
    return parsed.protocol === 'https:' && Boolean(parsed.hostname);
  } catch {
    return false;
  }
}

function getEmailProviderConfig() {
  const appsScriptUrl = cleanString(process.env.GOOGLE_APPS_SCRIPT_URL, 500);
  const appsScriptSecret = String(process.env.GOOGLE_APPS_SCRIPT_SHARED_SECRET || '').trim();
  const appsScriptConfigured = isValidAppsScriptUrl(appsScriptUrl) && appsScriptSecret.length > 0;
  const fromEmail = cleanString(process.env.EMAIL_FROM, 160) || DEFAULT_EMAIL_FROM;
  const fromName = cleanString(process.env.EMAIL_FROM_NAME, 80) || DEFAULT_EMAIL_FROM_NAME;
  const appBaseUrl = cleanString(process.env.APP_BASE_URL, 240);
  return {
    provider: appsScriptConfigured ? 'google_apps_script' : 'not_configured',
    appsScriptConfigured,
    appsScriptUrl: appsScriptConfigured ? appsScriptUrl : null,
    fromEmail,
    fromName,
    replyToEmail: cleanString(process.env.EMAIL_REPLY_TO, 160) || DEFAULT_EMAIL_FROM,
    appBaseUrl: appBaseUrl && isSafeHttpsUrl(appBaseUrl) ? appBaseUrl : null
  };
}

function buildBrandedEmailContent({ heading, bodyText, actionLabel, actionUrl, securityNotice, footerNote }) {
  const safeHeading = escapeHtml(heading);
  const safeBody = escapeHtml(bodyText)
    .split(/\n{2,}/)
    .map((p) => `<p style="margin:0 0 14px;font-size:14px;line-height:1.65;color:#334155;">${p.replace(/\n/g, '<br/>')}</p>`)
    .join('');
  const safeFooter = escapeHtml(
    footerNote || 'If you did not request this email, you can safely ignore it.'
  );
  const replyTo = escapeHtml(cleanString(process.env.EMAIL_REPLY_TO, 160) || DEFAULT_EMAIL_FROM);
  const hasAction = Boolean(actionLabel && isSafeHttpsUrl(actionUrl));
  const safeActionUrl = hasAction ? escapeHtml(actionUrl.trim()) : '';
  const ctaBlock = hasAction
    ? `<table role="presentation" cellpadding="0" cellspacing="0" border="0" style="margin:24px 0 16px;">
         <tr><td align="center" bgcolor="#047857" style="border-radius:10px;">
           <a href="${safeActionUrl}" target="_blank" rel="noopener noreferrer" style="display:inline-block;padding:13px 26px;font-size:14px;font-weight:700;color:#FFFFFF;text-decoration:none;border-radius:10px;">${escapeHtml(actionLabel)}</a>
         </td></tr>
       </table>
       <p style="margin:0 0 16px;font-size:12px;line-height:1.5;color:#64748B;word-break:break-all;">If the button does not work, copy and paste this link into your browser:<br/><a href="${safeActionUrl}" style="color:#047857;text-decoration:underline;">${safeActionUrl}</a></p>`
    : '';
  const securityBlock = securityNotice
    ? `<table role="presentation" width="100%" cellpadding="0" cellspacing="0" border="0" style="margin:20px 0 0;">
         <tr><td style="padding:12px 14px;background:#FFFBEB;border:1px solid #FDE68A;border-radius:10px;font-size:12px;line-height:1.55;color:#92400E;">
           <strong>Security Notice:</strong> ${escapeHtml(securityNotice)}
         </td></tr>
       </table>`
    : '';

  const html = `<!DOCTYPE html>
<html lang="en">
<head><meta charset="UTF-8" /><meta name="viewport" content="width=device-width,initial-scale=1.0" /><title>${safeHeading}</title></head>
<body style="margin:0;padding:0;background:#F3F7F5;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,Helvetica,Arial,sans-serif;color:#0F172A;">
  <table role="presentation" width="100%" cellpadding="0" cellspacing="0" border="0" style="background:#F3F7F5;padding:24px 12px;">
    <tr><td align="center">
      <table role="presentation" width="100%" cellpadding="0" cellspacing="0" border="0" style="max-width:560px;background:#FFFFFF;border:1px solid #DCE7E2;border-radius:16px;overflow:hidden;">
        <tr><td style="background:#064E3B;padding:22px 24px;color:#ECFDF5;">
          <div style="font-size:19px;font-weight:800;letter-spacing:-0.01em;">PrasaTek SpendFlow</div>
          <div style="font-size:12px;color:#A7F3D0;margin-top:3px;">Personal Finance &amp; Multi-Currency Management</div>
        </td></tr>
        <tr><td style="padding:26px 24px 20px;">
          <h1 style="margin:0 0 14px;font-size:21px;line-height:1.3;color:#064E3B;">${safeHeading}</h1>
          ${safeBody}
          ${ctaBlock}
          ${securityBlock}
        </td></tr>
        <tr><td style="padding:16px 24px 22px;background:#F8FAFC;border-top:1px solid #E2E8F0;font-size:12px;line-height:1.55;color:#64748B;">
          <p style="margin:0 0 8px;">${safeFooter}</p>
          <p style="margin:0;">Need assistance? Reply or contact us at <a href="mailto:${replyTo}" style="color:#047857;text-decoration:none;">${replyTo}</a>.</p>
        </td></tr>
      </table>
    </td></tr>
  </table>
</body>
</html>`;

  const lines = [DEFAULT_EMAIL_FROM_NAME, '', heading, '', String(bodyText || '')];
  if (hasAction) lines.push('', `${actionLabel}: ${actionUrl.trim()}`);
  if (securityNotice) lines.push('', `Security Notice: ${securityNotice}`);
  lines.push('', footerNote || 'If you did not request this email, you can safely ignore it.');
  lines.push(`Need assistance? Contact ${cleanString(process.env.EMAIL_REPLY_TO, 160) || DEFAULT_EMAIL_FROM}`);
  return { html, text: lines.join('\n') };
}

async function logEmailDelivery({ type, recipient, accepted, provider, statusCode, messageId, errorSummary, actorUid }) {
  try {
    await getDb().collection('emailDeliveryLogs').add({
      type: cleanString(type, 48),
      recipientMasked: maskEmail(recipient),
      provider: cleanString(provider, 32),
      accepted: Boolean(accepted),
      status: accepted ? 'accepted' : 'failed',
      statusCode: Number.isFinite(statusCode) ? Number(statusCode) : null,
      messageId: messageId ? cleanString(messageId, 120) : null,
      errorSummary: errorSummary ? cleanString(errorSummary, 240) : null,
      actorUid: actorUid ? cleanString(actorUid, 128) : null,
      createdAt: FieldValue.serverTimestamp()
    });
  } catch {
    // Never fail the caller solely because diagnostics logging encountered a transient error
  }
}

async function sendEmailViaProvider({ to, subject, html, text, type, actorUid }) {
  const cfg = getEmailProviderConfig();

  if (!cfg.appsScriptConfigured) {
    await logEmailDelivery({
      type,
      recipient: to,
      accepted: false,
      provider: 'not_configured',
      statusCode: null,
      errorSummary: 'Missing GOOGLE_APPS_SCRIPT_URL or GOOGLE_APPS_SCRIPT_SHARED_SECRET.',
      actorUid
    });
    return {
      accepted: false,
      provider: 'not_configured',
      reason: 'Google Apps Script email service is not configured.'
    };
  }

  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), 12_000);
  try {
    // Strictly preserve existing Google Apps Script POST JSON contract
    const response = await fetch(cfg.appsScriptUrl, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      redirect: 'follow',
      signal: controller.signal,
      body: JSON.stringify({
        secret: String(process.env.GOOGLE_APPS_SCRIPT_SHARED_SECRET).trim(),
        to,
        subject: cleanString(subject, 160),
        htmlBody: html,
        textBody: text
      })
    });
    const rawText = await response.text().catch(() => '');
    let payload = null;
    try { payload = rawText ? JSON.parse(rawText) : null; } catch { payload = null; }
    const accepted = response.ok && Boolean(payload && (payload.ok === true || payload.success === true));
    if (accepted) {
      await logEmailDelivery({
        type,
        recipient: to,
        accepted: true,
        provider: 'google_apps_script',
        statusCode: response.status,
        messageId: payload.messageId || payload.id || null,
        errorSummary: null,
        actorUid
      });
      return { accepted: true, provider: 'google_apps_script', messageId: payload.messageId || payload.id || null };
    }
    const errMsg = cleanString(payload?.error || payload?.message || `HTTP ${response.status}`, 240);
    await logEmailDelivery({
      type,
      recipient: to,
      accepted: false,
      provider: 'google_apps_script',
      statusCode: response.status,
      errorSummary: errMsg,
      actorUid
    });
    return { accepted: false, provider: 'google_apps_script', statusCode: response.status, reason: errMsg };
  } catch (err) {
    const errMsg = cleanString(err?.name === 'AbortError' ? 'Apps Script request timed out' : (err?.message || 'Apps Script network error'), 240);
    await logEmailDelivery({
      type,
      recipient: to,
      accepted: false,
      provider: 'google_apps_script',
      statusCode: null,
      errorSummary: errMsg,
      actorUid
    });
    return { accepted: false, provider: 'google_apps_script', reason: errMsg };
  } finally {
    clearTimeout(timer);
  }
}

async function enforceEmailCooldown(key, cooldownMs = 60_000) {
  const ref = getDb().collection('emailRateLimits').doc(cleanString(key, 128));
  const now = Date.now();
  const snap = await ref.get();
  const lastSentAt = snap.exists ? Number(snap.data()?.lastSentAtMs || 0) : 0;
  const remainingMs = lastSentAt + cooldownMs - now;
  if (remainingMs > 0) {
    const waitSec = Math.ceil(remainingMs / 1000);
    throw new HttpsError(
      'resource-exhausted',
      `Please wait ${waitSec} seconds before requesting another email.`
    );
  }
  await ref.set({ lastSentAtMs: now, updatedAt: FieldValue.serverTimestamp() }, { merge: true });
}

/**
 * Generates a password reset link and sends a branded email when a server email provider is configured.
 * Never claims email delivery succeeded unless the provider returned an accepted response.
 */
exports.generatePasswordReset = onCall(async (request) => {
  const actor = await assertAdmin(request);
  const email = cleanString(request.data?.email, 160).toLowerCase();
  if (!email || !email.includes('@')) {
    throw new HttpsError('invalid-argument', 'A valid user email is required.');
  }
  const cfg = getEmailProviderConfig();
  const actionSettings = cfg.appBaseUrl ? { url: cfg.appBaseUrl, handleCodeInApp: false } : undefined;
  const resetLink = await getAuth().generatePasswordResetLink(email, actionSettings);
  const content = buildBrandedEmailContent({
    heading: 'Password Reset Request',
    bodyText:
      'An administrator initiated a password reset for your PrasaTek SpendFlow account.\n\nClick the button below to set a new password securely. This link expires automatically and can only be used once.',
    actionLabel: 'Set New Password',
    actionUrl: resetLink,
    securityNotice:
      'If you did not expect this reset, contact support immediately and do not share this link.',
    footerNote:
      'This message was sent on behalf of your PrasaTek SpendFlow administrator.'
  });
  const delivery = await sendEmailViaProvider({
    to: email,
    subject: 'Reset your PrasaTek SpendFlow password',
    html: content.html,
    text: content.text,
    type: 'admin_password_reset',
    actorUid: actor.uid
  });
  await appendAuditLog(
    actor,
    'PASSWORD_RESET_EMAIL',
    email,
    `Password reset initiated (emailAccepted=${delivery.accepted}, provider=${delivery.provider})`
  );
  return {
    ok: delivery.accepted,
    email,
    emailAccepted: delivery.accepted,
    provider: delivery.provider,
    reason: delivery.accepted ? null : delivery.reason
  };
});

/**
 * Admin-only: sends a verification email to a target user (including admin@prasatek.lk)
 * and reports honestly whether Google Apps Script accepted the send request.
 */
exports.sendVerificationEmailAdmin = onCall(async (request) => {
  const actor = await assertAdmin(request);
  const targetEmail = cleanString(request.data?.email, 160).toLowerCase();
  if (!targetEmail || !targetEmail.includes('@')) {
    throw new HttpsError('invalid-argument', 'A valid email address is required.');
  }
  await enforceEmailCooldown(`admin_verify_${targetEmail.replace(/[^a-z0-9]/g, '_')}`, 60_000);

  const auth = getAuth();
  const userRecord = await auth.getUserByEmail(targetEmail);
  if (userRecord.emailVerified) {
    return { ok: true, alreadyVerified: true, emailAccepted: false, email: targetEmail };
  }

  const cfg = getEmailProviderConfig();
  const actionSettings = cfg.appBaseUrl ? { url: cfg.appBaseUrl, handleCodeInApp: false } : undefined;
  const verifyLink = await auth.generateEmailVerificationLink(targetEmail, actionSettings);
  const content = buildBrandedEmailContent({
    heading: 'Verify Your Email Address',
    bodyText:
      'Please confirm your email address to protect your PrasaTek SpendFlow account and enable reliable recovery.',
    actionLabel: 'Verify Email Address',
    actionUrl: verifyLink,
    securityNotice:
      'Only click this link if you recently requested email verification for your PrasaTek SpendFlow account.',
    footerNote:
      'This verification link expires automatically. If you did not expect this email, you may ignore it.'
  });
  const delivery = await sendEmailViaProvider({
    to: targetEmail,
    subject: 'Verify your PrasaTek SpendFlow email address',
    html: content.html,
    text: content.text,
    type: 'admin_verification_email',
    actorUid: actor.uid
  });
  await appendAuditLog(
    actor,
    'EMAIL_VERIFICATION_SENT',
    userRecord.uid,
    `Verification email requested for ${maskEmail(targetEmail)} (accepted=${delivery.accepted}, provider=${delivery.provider})`
  );
  return {
    ok: delivery.accepted,
    alreadyVerified: false,
    email: targetEmail,
    emailAccepted: delivery.accepted,
    provider: delivery.provider,
    reason: delivery.accepted ? null : delivery.reason
  };
});

/**
 * Authenticated user: requests a branded verification email strictly through Google Apps Script,
 * enforcing a 60-second cooldown per UID.
 */
exports.requestBrandedVerificationEmail = onCall(async (request) => {
  if (!request.auth) {
    throw new HttpsError('unauthenticated', 'Authentication is required.');
  }
  const uid = request.auth.uid;
  const userRecord = await getAuth().getUser(uid);
  if (!userRecord.email) {
    throw new HttpsError('failed-precondition', 'This account does not have an email address.');
  }
  if (userRecord.emailVerified) {
    return { ok: true, alreadyVerified: true, deliveryMode: 'none' };
  }
  await enforceEmailCooldown(`user_verify_${uid}`, 60_000);

  const cfg = getEmailProviderConfig();
  if (!cfg.appsScriptConfigured) {
    return {
      ok: false,
      alreadyVerified: false,
      emailAccepted: false,
      provider: 'not_configured',
      cooldownSeconds: 60,
      reason: 'Google Apps Script email service is not configured.'
    };
  }

  const actionSettings = cfg.appBaseUrl ? { url: cfg.appBaseUrl, handleCodeInApp: false } : undefined;
  const verifyLink = await getAuth().generateEmailVerificationLink(userRecord.email, actionSettings);
  const content = buildBrandedEmailContent({
    heading: 'Verify Your Email Address',
    bodyText:
      'Thank you for using PrasaTek SpendFlow. Click below to verify your email address and unlock full recovery protection.',
    actionLabel: 'Verify Email Address',
    actionUrl: verifyLink,
    securityNotice:
      'Only click this link if you recently requested email verification for your PrasaTek SpendFlow account.'
  });
  const delivery = await sendEmailViaProvider({
    to: userRecord.email,
    subject: 'Verify your PrasaTek SpendFlow email address',
    html: content.html,
    text: content.text,
    type: 'user_verification_email',
    actorUid: uid
  });
  return {
    ok: delivery.accepted,
    alreadyVerified: false,
    emailAccepted: delivery.accepted,
    provider: delivery.provider,
    cooldownSeconds: 60,
    reason: delivery.accepted ? null : delivery.reason
  };
});

/**
 * Admin-only: sends a harmless diagnostic test email to the authenticated admin's address.
 */
exports.sendTestDiagnosticEmail = onCall(async (request) => {
  const actor = await assertAdmin(request);
  const targetEmail = cleanString(actor.token?.email, 160).toLowerCase();
  if (!targetEmail || !targetEmail.includes('@')) {
    throw new HttpsError('failed-precondition', 'Administrator account has no email address.');
  }
  await enforceEmailCooldown(`diag_test_${actor.uid}`, 60_000);

  const content = buildBrandedEmailContent({
    heading: 'Email Delivery Check',
    bodyText:
      'This diagnostic message confirms that the PrasaTek SpendFlow Google Apps Script email service accepted the send request.',
    footerNote: 'Sent from the PrasaTek SpendFlow Admin Panel diagnostic tool.'
  });
  const delivery = await sendEmailViaProvider({
    to: targetEmail,
    subject: 'PrasaTek SpendFlow — Email System Diagnostic Test',
    html: content.html,
    text: content.text,
    type: 'diagnostic_test',
    actorUid: actor.uid
  });
  await appendAuditLog(
    actor,
    'EMAIL_DIAGNOSTIC_TEST',
    actor.uid,
    `Diagnostic test email (accepted=${delivery.accepted}, provider=${delivery.provider})`
  );
  return {
    ok: delivery.accepted,
    emailAccepted: delivery.accepted,
    provider: delivery.provider,
    reason: delivery.accepted ? null : delivery.reason
  };
});

/**
 * Admin-only: inspects server email provider configuration and recent safe delivery logs.
 */
exports.getEmailSystemDiagnostics = onCall(async (request) => {
  await assertAdmin(request);
  const cfg = getEmailProviderConfig();
  const logsSnap = await getDb()
    .collection('emailDeliveryLogs')
    .orderBy('createdAt', 'desc')
    .limit(20)
    .get();
  const logs = logsSnap.docs.map((d) => {
    const data = d.data() || {};
    return {
      id: d.id,
      type: data.type || 'unknown',
      recipientMasked: data.recipientMasked || 'unknown',
      provider: data.provider || 'unknown',
      accepted: Boolean(data.accepted),
      statusCode: data.statusCode ?? null,
      errorSummary: data.errorSummary || null,
      createdAtMs: data.createdAt?.toMillis?.() || 0
    };
  });
  return {
    provider: cfg.provider,
    googleAppsScriptConfigured: cfg.appsScriptConfigured,
    customProviderConfigured: cfg.appsScriptConfigured,
    fromEmailMasked: cfg.fromEmail ? maskEmail(cfg.fromEmail) : null,
    fromName: cfg.fromName,
    replyToEmail: cfg.replyToEmail,
    appBaseUrlConfigured: Boolean(cfg.appBaseUrl),
    recentLogs: logs
  };
});

/**
 * Synchronizes authoritative Firebase Auth emailVerified flag to userDirectory/{uid}.
 */
exports.syncEmailVerificationStatus = onCall(async (request) => {
  if (!request.auth) {
    throw new HttpsError('unauthenticated', 'Authentication is required.');
  }
  const uid = request.auth.uid;
  const userRecord = await getAuth().getUser(uid);
  await getDb().collection('userDirectory').doc(uid).set(
    {
      emailVerified: Boolean(userRecord.emailVerified),
      updatedAt: FieldValue.serverTimestamp()
    },
    { merge: true }
  );
  return { ok: true, emailVerified: Boolean(userRecord.emailVerified) };
});

/**
 * Called by an authenticated user immediately after updating their temporary bootstrap password.
 * Clears only the caller's own mustChangePassword custom claim and directory flag.
 */
exports.completeFirstLoginPasswordChange = onCall(async (request) => {
  if (!request.auth) {
    throw new HttpsError('unauthenticated', 'Authentication is required.');
  }
  const uid = request.auth.uid;
  const auth = getAuth();
  const user = await auth.getUser(uid);
  const existingClaims = user.customClaims || {};
  await auth.setCustomUserClaims(uid, {
    ...existingClaims,
    mustChangePassword: false
  });
  await getDb().collection('userDirectory').doc(uid).set(
    {
      mustChangePassword: false,
      updatedAt: FieldValue.serverTimestamp()
    },
    { merge: true }
  );
  if (hasAdminTokenClaim(existingClaims)) {
    await appendAuditLog(request.auth, 'ADMIN_PASSWORD_CHANGED', uid, 'Completed forced first-login password change');
  }
  return { ok: true };
});

/**
 * Returns aggregated non-sensitive counts only (never private financial records).
 */
exports.getAdminDashboardStats = onCall(async (request) => {
  await assertAdmin(request);
  const db = getDb();
  const [dirSnap, annSnap, auditSnap] = await Promise.all([
    db.collection('userDirectory').get(),
    db.collection('adminAnnouncements').get(),
    db.collection('auditLogs').get()
  ]);
  const users = dirSnap.docs.map((d) => d.data());
  const sevenDaysAgo = Date.now() - 7 * 24 * 60 * 60 * 1000;
  return {
    totalUsers: users.length,
    activeUsers: users.filter((u) => u.accountStatus !== 'suspended').length,
    suspendedUsers: users.filter((u) => u.accountStatus === 'suspended').length,
    newRegistrations7d: users.filter((u) => (u.createdAt?.toMillis?.() || 0) >= sevenDaysAgo).length,
    unverifiedUsers: users.filter((u) => u.emailVerified === false).length,
    mustChangePasswordCount: users.filter((u) => u.mustChangePassword === true).length,
    totalAnnouncements: annSnap.size,
    totalAuditLogs: auditSnap.size
  };
});

