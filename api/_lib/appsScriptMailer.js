/**
 * PrasaTek SpendFlow — Centralized Google Apps Script Email Service (CommonJS, Node 20+).
 *
 * Uses server-side environment variables ONLY (never exposed to Web or Android clients):
 *   - GOOGLE_APPS_SCRIPT_URL
 *   - GOOGLE_APPS_SCRIPT_SHARED_SECRET
 *
 * Existing Apps Script request contract (preserved strictly):
 *   POST JSON: { secret, to, subject, htmlBody, textBody }
 *
 * Never logs secrets, OTP codes, password reset links, or verification links.
 * Never reports an email as accepted unless Apps Script responds HTTP 2xx with ok/success=true.
 */

const { isValidEmail, maskEmail } = require('./httpUtils');

const DEFAULT_SENDER_EMAIL = 'prasateksystemsolutions@gmail.com';
const DEFAULT_REPLY_TO_EMAIL = 'prasateksystemsolutions@gmail.com';
const DEFAULT_SENDER_NAME = 'PrasaTek SpendFlow';
const DEFAULT_TAGLINE = 'Personal Finance & Multi-Currency Management';
const DEFAULT_TIMEOUT_MS = 12_000;
const ALLOWED_SCRIPT_HOSTS = new Set([
  'script.google.com',
  'script.googleusercontent.com'
]);

function escapeHtml(value) {
  return String(value ?? '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');
}

function isSafeHttpsUrl(rawUrl) {
  if (!rawUrl || typeof rawUrl !== 'string') return false;
  try {
    const parsed = new URL(rawUrl.trim());
    return parsed.protocol === 'https:' && Boolean(parsed.hostname);
  } catch {
    return false;
  }
}

function buildBrandedEmail({
  preheader = '',
  heading,
  greeting = '',
  bodyText,
  otpCode = null,
  actionLabel = null,
  actionUrl = null,
  securityNotice = null,
  footerNote = null,
  replyToEmail = DEFAULT_REPLY_TO_EMAIL
}) {
  const safeSender = escapeHtml(DEFAULT_SENDER_NAME);
  const safeTagline = escapeHtml(DEFAULT_TAGLINE);
  const safePreheader = escapeHtml(preheader || heading || DEFAULT_SENDER_NAME);
  const safeHeading = escapeHtml(heading);
  const safeGreeting = greeting ? `<p style="margin:0 0 12px;font-size:15px;line-height:1.5;color:#0F172A;font-weight:600;">${escapeHtml(greeting)}</p>` : '';
  const safeBody = escapeHtml(bodyText)
    .split(/\n{2,}/)
    .map((para) => `<p style="margin:0 0 14px;font-size:14px;line-height:1.65;color:#334155;">${para.replace(/\n/g, '<br/>')}</p>`)
    .join('');

  const safeReplyTo = isValidEmail(String(replyToEmail || '').trim().toLowerCase())
    ? String(replyToEmail).trim().toLowerCase()
    : DEFAULT_REPLY_TO_EMAIL;

  const safeFooter = escapeHtml(
    footerNote || 'If you did not request this email, you can safely ignore it.'
  );

  const otpBlock = otpCode
    ? `<table role="presentation" width="100%" cellpadding="0" cellspacing="0" border="0" style="margin:20px 0;">
         <tr>
           <td style="padding:18px 16px;background:#ECFDF5;border:1px dashed #047857;border-radius:12px;text-align:center;">
             <div style="font-size:11px;color:#065F46;font-weight:700;letter-spacing:0.08em;text-transform:uppercase;">Verification Code</div>
             <div style="margin-top:8px;font-size:30px;font-weight:800;letter-spacing:0.26em;color:#064E3B;font-family:'Courier New',Courier,monospace;">${escapeHtml(otpCode)}</div>
           </td>
         </tr>
       </table>`
    : '';

  const hasSafeAction = Boolean(actionLabel && isSafeHttpsUrl(actionUrl));
  const safeActionUrl = hasSafeAction ? escapeHtml(actionUrl.trim()) : '';
  const safeActionLabel = hasSafeAction ? escapeHtml(actionLabel) : '';

  const ctaBlock = hasSafeAction
    ? `<table role="presentation" cellpadding="0" cellspacing="0" border="0" style="margin:24px 0 16px;">
         <tr>
           <td align="center" bgcolor="#047857" style="border-radius:10px;">
             <a href="${safeActionUrl}" target="_blank" rel="noopener noreferrer" style="display:inline-block;padding:13px 26px;font-size:14px;font-weight:700;color:#FFFFFF;text-decoration:none;border-radius:10px;">${safeActionLabel}</a>
           </td>
         </tr>
       </table>
       <p style="margin:0 0 16px;font-size:12px;line-height:1.5;color:#64748B;word-break:break-all;">
         If the button does not work, copy and paste this link into your browser:<br/>
         <a href="${safeActionUrl}" style="color:#047857;text-decoration:underline;">${safeActionUrl}</a>
       </p>`
    : '';

  const securityBlock = securityNotice
    ? `<table role="presentation" width="100%" cellpadding="0" cellspacing="0" border="0" style="margin:20px 0 0;">
         <tr>
           <td style="padding:12px 14px;background:#FFFBEB;border:1px solid #FDE68A;border-radius:10px;font-size:12px;line-height:1.55;color:#92400E;">
             <strong>Security Notice:</strong> ${escapeHtml(securityNotice)}
           </td>
         </tr>
       </table>`
    : '';

  const htmlBody = `<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="UTF-8" />
  <meta name="viewport" content="width=device-width,initial-scale=1.0" />
  <title>${safeHeading}</title>
</head>
<body style="margin:0;padding:0;background:#F3F7F5;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,Helvetica,Arial,sans-serif;color:#0F172A;">
  <div style="display:none;font-size:1px;line-height:1px;max-height:0;max-width:0;opacity:0;overflow:hidden;">${safePreheader}</div>
  <table role="presentation" width="100%" cellpadding="0" cellspacing="0" border="0" style="background:#F3F7F5;padding:24px 12px;">
    <tr>
      <td align="center">
        <table role="presentation" width="100%" cellpadding="0" cellspacing="0" border="0" style="max-width:560px;background:#FFFFFF;border:1px solid #DCE7E2;border-radius:16px;overflow:hidden;">
          <tr>
            <td style="background:#064E3B;padding:22px 24px;color:#ECFDF5;">
              <div style="font-size:19px;font-weight:800;letter-spacing:-0.01em;">${safeSender}</div>
              <div style="font-size:12px;color:#A7F3D0;margin-top:3px;">${safeTagline}</div>
            </td>
          </tr>
          <tr>
            <td style="padding:26px 24px 20px;">
              <h1 style="margin:0 0 14px;font-size:21px;line-height:1.3;color:#064E3B;">${safeHeading}</h1>
              ${safeGreeting}
              ${safeBody}
              ${otpBlock}
              ${ctaBlock}
              ${securityBlock}
            </td>
          </tr>
          <tr>
            <td style="padding:16px 24px 22px;background:#F8FAFC;border-top:1px solid #E2E8F0;font-size:12px;line-height:1.55;color:#64748B;">
              <p style="margin:0 0 8px;">${safeFooter}</p>
              <p style="margin:0;">Need assistance? Reply or contact us at <a href="mailto:${escapeHtml(safeReplyTo)}" style="color:#047857;text-decoration:none;">${escapeHtml(safeReplyTo)}</a>.</p>
              <p style="margin:8px 0 0;color:#94A3B8;font-size:11px;">&copy; ${new Date().getUTCFullYear()} ${safeSender}. All rights reserved.</p>
            </td>
          </tr>
        </table>
      </td>
    </tr>
  </table>
</body>
</html>`;

  const lines = [DEFAULT_SENDER_NAME, DEFAULT_TAGLINE, '', heading];
  if (greeting) lines.push('', greeting);
  lines.push('', String(bodyText || ''));
  if (otpCode) lines.push('', `Verification Code: ${otpCode}`);
  if (hasSafeAction) lines.push('', `${actionLabel}: ${actionUrl.trim()}`);
  if (securityNotice) lines.push('', `Security Notice: ${securityNotice}`);
  lines.push('', footerNote || 'If you did not request this email, you can safely ignore it.');
  lines.push(`Need assistance? Contact ${safeReplyTo}`);
  const textBody = lines.join('\n');

  return { htmlBody, textBody };
}

/**
 * Centralized PrasaTek SpendFlow email template builders.
 */
const EMAIL_TEMPLATES = {
  registration_otp: ({ otpCode, expiresInMinutes = 10, displayName = '' } = {}) => ({
    subject: 'PrasaTek SpendFlow Email Verification',
    type: 'register_otp',
    ...buildBrandedEmail({
      preheader: `Your 6-digit PrasaTek SpendFlow verification code expires in ${expiresInMinutes} minutes.`,
      heading: 'Verify Your Email Address',
      greeting: displayName ? `Hello ${displayName},` : '',
      bodyText:
        `Enter the 6-digit verification code below in PrasaTek SpendFlow to confirm your email address.\n\nThis code expires in ${expiresInMinutes} minutes and can only be used once.`,
      otpCode,
      securityNotice:
        'Never share this verification code with anyone. PrasaTek SpendFlow staff will never ask for your code.',
      footerNote:
        'If you did not create a PrasaTek SpendFlow account, you can safely ignore this email.'
    })
  }),

  email_verification: ({ verifyLink, displayName = '' } = {}) => ({
    subject: 'Verify your PrasaTek SpendFlow email address',
    type: 'firebase_email_verification',
    ...buildBrandedEmail({
      preheader: 'Confirm your email address to protect your PrasaTek SpendFlow account.',
      heading: 'Verify Your Email Address',
      greeting: displayName ? `Hello ${displayName},` : '',
      bodyText:
        'Please confirm your email address to protect your PrasaTek SpendFlow account and enable secure account recovery.\n\nClick the button below to complete verification. This link expires automatically.',
      actionLabel: 'Verify Email Address',
      actionUrl: verifyLink,
      securityNotice:
        'Only click this link if you recently requested email verification for your PrasaTek SpendFlow account.',
      footerNote:
        'If you did not expect this email, you can safely ignore it.'
    })
  }),

  password_reset: ({ resetLink, displayName = '' } = {}) => ({
    subject: 'Reset your PrasaTek SpendFlow password',
    type: 'password_reset',
    ...buildBrandedEmail({
      preheader: 'Use this secure link to choose a new PrasaTek SpendFlow password.',
      heading: 'Reset Your Password',
      greeting: displayName ? `Hello ${displayName},` : '',
      bodyText:
        'We received a request to reset the password for your PrasaTek SpendFlow account.\n\nClick the button below to choose a new password. For your protection, this link expires automatically and can only be used once.',
      actionLabel: 'Reset Password',
      actionUrl: resetLink,
      securityNotice:
        'If you did not request a password reset, no changes have been made to your account. Do not forward or share this link with anyone.',
      footerNote:
        'If you have concerns about your account security, please contact our support team.'
    })
  }),

  admin_password_reset: ({ resetLink, displayName = '' } = {}) => ({
    subject: 'Reset your PrasaTek SpendFlow password',
    type: 'admin_password_reset',
    ...buildBrandedEmail({
      preheader: 'An administrator initiated a password reset for your PrasaTek SpendFlow account.',
      heading: 'Password Reset Request',
      greeting: displayName ? `Hello ${displayName},` : '',
      bodyText:
        'A PrasaTek SpendFlow administrator initiated a password reset for your account.\n\nClick the button below to set a new password securely. This link expires automatically and can only be used once.',
      actionLabel: 'Set New Password',
      actionUrl: resetLink,
      securityNotice:
        'If you were not expecting this reset, please contact support immediately and do not share this link.',
      footerNote:
        'This message was sent on behalf of your PrasaTek SpendFlow administrator.'
    })
  }),

  account_notification: ({ subject, heading, message, actionLabel = null, actionUrl = null, securityNotice = null, displayName = '' } = {}) => ({
    subject: String(subject || 'PrasaTek SpendFlow Account Notification').trim().slice(0, 160),
    type: 'account_notification',
    ...buildBrandedEmail({
      preheader: String(heading || subject || 'Account update from PrasaTek SpendFlow'),
      heading: heading || 'Account Notification',
      greeting: displayName ? `Hello ${displayName},` : '',
      bodyText: message || '',
      actionLabel,
      actionUrl,
      securityNotice
    })
  }),

  admin_notification: ({ subject, heading, message, actionLabel = null, actionUrl = null, securityNotice = null } = {}) => ({
    subject: String(subject || 'PrasaTek SpendFlow Admin Notification').trim().slice(0, 160),
    type: 'admin_notification',
    ...buildBrandedEmail({
      preheader: String(heading || subject || 'Administrative notification from PrasaTek SpendFlow'),
      heading: heading || 'Administrative Notification',
      bodyText: message || '',
      actionLabel,
      actionUrl,
      securityNotice,
      footerNote: 'This administrative alert was generated automatically by PrasaTek SpendFlow.'
    })
  }),

  diagnostic_test: ({ recipientLabel = '' } = {}) => ({
    subject: 'PrasaTek SpendFlow — Email System Diagnostic Test',
    type: 'diagnostic_test',
    ...buildBrandedEmail({
      preheader: 'Diagnostic check confirming Google Apps Script email delivery.',
      heading: 'Email Delivery Check',
      greeting: recipientLabel ? `Hello ${recipientLabel},` : '',
      bodyText:
        'This diagnostic email confirms that the PrasaTek SpendFlow Google Apps Script email service is reachable and accepting outbound messages.',
      footerNote: 'Sent from the PrasaTek SpendFlow Admin Panel diagnostic tool.'
    })
  })
};

function buildTemplateEmail(templateKey, params = {}) {
  const builder = EMAIL_TEMPLATES[templateKey];
  if (typeof builder !== 'function') {
    throw new Error(`Unknown email template: ${String(templateKey || '')}`);
  }
  return builder(params);
}

function validateAppsScriptUrl(rawUrl) {
  if (!rawUrl || typeof rawUrl !== 'string') return { ok: false, reason: 'Missing GOOGLE_APPS_SCRIPT_URL.' };
  let parsed;
  try {
    parsed = new URL(rawUrl.trim());
  } catch {
    return { ok: false, reason: 'GOOGLE_APPS_SCRIPT_URL is not a valid URL.' };
  }
  if (parsed.protocol !== 'https:') {
    return { ok: false, reason: 'GOOGLE_APPS_SCRIPT_URL must use HTTPS.' };
  }
  if (!ALLOWED_SCRIPT_HOSTS.has(parsed.hostname.toLowerCase())) {
    return { ok: false, reason: 'GOOGLE_APPS_SCRIPT_URL must point to script.google.com or script.googleusercontent.com.' };
  }
  return { ok: true, url: parsed.toString() };
}

function getAppsScriptConfig(env = process.env) {
  const urlCheck = validateAppsScriptUrl(env.GOOGLE_APPS_SCRIPT_URL || '');
  const secret = String(env.GOOGLE_APPS_SCRIPT_SHARED_SECRET || '').trim();
  const configured = urlCheck.ok && secret.length > 0;
  return {
    configured,
    url: urlCheck.ok ? urlCheck.url : '',
    urlError: urlCheck.ok ? null : urlCheck.reason,
    hasSecret: secret.length > 0,
    senderName: String(env.EMAIL_FROM_NAME || DEFAULT_SENDER_NAME).trim(),
    senderEmail: String(env.EMAIL_FROM || DEFAULT_SENDER_EMAIL).trim(),
    replyToEmail: String(env.EMAIL_REPLY_TO || DEFAULT_REPLY_TO_EMAIL).trim()
  };
}

function isQuotaErrorText(msg) {
  return /quota|limit\s+exceeded|too\s+many\s+times\s+for\s+one\s+day|daily/i.test(String(msg || ''));
}

async function logDeliverySafe(db, FieldValue, entry) {
  if (!db) return;
  try {
    await db.collection('emailDeliveryLogs').add({
      type: String(entry.type || 'email').slice(0, 48),
      recipientMasked: maskEmail(entry.to),
      provider: 'google_apps_script',
      accepted: Boolean(entry.accepted),
      status: entry.accepted ? 'accepted' : 'failed',
      statusCode: Number.isFinite(entry.statusCode) ? Number(entry.statusCode) : null,
      messageId: entry.messageId ? String(entry.messageId).slice(0, 120) : null,
      errorSummary: entry.errorSummary ? String(entry.errorSummary).slice(0, 240) : null,
      actorUid: entry.actorUid ? String(entry.actorUid).slice(0, 128) : null,
      createdAt: FieldValue ? FieldValue.serverTimestamp() : new Date()
    });
  } catch {
    // Non-fatal diagnostics logging failure
  }
}

async function sendViaAppsScript(
  { to, subject, htmlBody, textBody, type = 'email', actorUid = null },
  {
    fetchImpl = globalThis.fetch,
    env = process.env,
    timeoutMs = DEFAULT_TIMEOUT_MS,
    db = null,
    FieldValue = null
  } = {}
) {
  const cleanTo = String(to ?? '').trim().toLowerCase();
  if (!isValidEmail(cleanTo)) {
    return {
      accepted: false,
      errorCode: 'invalid_recipient',
      statusCode: 400,
      reason: 'A valid recipient email address is required.'
    };
  }
  const cleanSubject = String(subject ?? '').trim().slice(0, 160);
  if (!cleanSubject || (!htmlBody && !textBody)) {
    return {
      accepted: false,
      errorCode: 'invalid_payload',
      statusCode: 400,
      reason: 'Email subject and body are required.'
    };
  }

  const cfg = getAppsScriptConfig(env);
  if (!cfg.configured) {
    const reason = cfg.urlError || 'GOOGLE_APPS_SCRIPT_SHARED_SECRET is not configured.';
    console.error(`[AppsScript] Email service not configured (type=${type}, hasUrl=${!cfg.urlError}, hasSecret=${cfg.hasSecret})`);
    await logDeliverySafe(db, FieldValue, {
      type, to: cleanTo, accepted: false, statusCode: null, errorSummary: reason, actorUid
    });
    return {
      accepted: false,
      errorCode: 'not_configured',
      statusCode: 503,
      reason
    };
  }

  if (typeof fetchImpl !== 'function') {
    console.error('[AppsScript] Server HTTP client unavailable.');
    return {
      accepted: false,
      errorCode: 'fetch_unavailable',
      statusCode: 500,
      reason: 'Server HTTP client is unavailable.'
    };
  }

  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);

  try {
    // Strictly preserve existing Google Apps Script POST JSON contract
    const response = await fetchImpl(cfg.url, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      redirect: 'follow',
      signal: controller.signal,
      body: JSON.stringify({
        secret: String(env.GOOGLE_APPS_SCRIPT_SHARED_SECRET).trim(),
        to: cleanTo,
        subject: cleanSubject,
        htmlBody: String(htmlBody || ''),
        textBody: String(textBody || '')
      })
    });

    const rawText = await response.text().catch(() => '');
    let parsed = null;
    try {
      parsed = rawText ? JSON.parse(rawText) : null;
    } catch {
      parsed = null;
    }

    const bodyMsg = String(parsed?.error || parsed?.message || '').trim();
    const accepted = response.ok && Boolean(parsed && (parsed.ok === true || parsed.success === true));

    if (accepted) {
      console.info(`[AppsScript] Email accepted (type=${type}, to=${maskEmail(cleanTo)}, status=${response.status})`);
      await logDeliverySafe(db, FieldValue, {
        type,
        to: cleanTo,
        accepted: true,
        statusCode: response.status,
        messageId: parsed.messageId || parsed.id || null,
        errorSummary: null,
        actorUid
      });
      return {
        accepted: true,
        provider: 'google_apps_script',
        statusCode: response.status,
        messageId: parsed.messageId || parsed.id || null
      };
    }

    const lowerMsg = bodyMsg.toLowerCase();
    let errorCode = 'delivery_failed';
    let statusCode = 502;
    let reason = bodyMsg || `Email gateway rejected the request (HTTP ${response.status}).`;

    if (response.status === 401 || response.status === 403 || /unauthorized|invalid\s*secret|wrong\s*secret/i.test(lowerMsg)) {
      errorCode = 'invalid_secret';
      statusCode = 502;
      reason = 'Email gateway rejected the shared secret configuration.';
    } else if (response.status === 429 || isQuotaErrorText(bodyMsg)) {
      errorCode = 'quota_exceeded';
      statusCode = 429;
      reason = 'Daily email sending quota reached. Please try again later.';
    }

    console.warn(`[AppsScript] Email sending failed (type=${type}, to=${maskEmail(cleanTo)}, status=${response.status}, errorCode=${errorCode})`);
    await logDeliverySafe(db, FieldValue, {
      type, to: cleanTo, accepted: false, statusCode: response.status, errorSummary: reason, actorUid
    });
    return { accepted: false, errorCode, statusCode, reason };
  } catch (err) {
    const isTimeout = err?.name === 'AbortError' || /abort|timeout/i.test(String(err?.message || ''));
    const errorCode = isTimeout ? 'timeout' : 'network_error';
    const statusCode = isTimeout ? 504 : 503;
    const reason = isTimeout
      ? 'Email gateway request timed out. Please try again later.'
      : 'Email gateway is temporarily unavailable.';
    console.error(`[AppsScript] Request failed (type=${type}, to=${maskEmail(cleanTo)}, errorCode=${errorCode})`);
    await logDeliverySafe(db, FieldValue, {
      type, to: cleanTo, accepted: false, statusCode: null, errorSummary: reason, actorUid
    });
    return { accepted: false, errorCode, statusCode, reason };
  } finally {
    clearTimeout(timer);
  }
}

async function sendTemplatedEmail(templateKey, { to, actorUid = null, type = null, ...params }, options = {}) {
  const emailPayload = buildTemplateEmail(templateKey, params);
  return sendViaAppsScript(
    {
      to,
      subject: emailPayload.subject,
      htmlBody: emailPayload.htmlBody,
      textBody: emailPayload.textBody,
      type: type || emailPayload.type,
      actorUid
    },
    options
  );
}

module.exports = {
  DEFAULT_SENDER_EMAIL,
  DEFAULT_REPLY_TO_EMAIL,
  DEFAULT_SENDER_NAME,
  DEFAULT_TAGLINE,
  EMAIL_TEMPLATES,
  escapeHtml,
  isSafeHttpsUrl,
  buildBrandedEmail,
  buildTemplateEmail,
  validateAppsScriptUrl,
  getAppsScriptConfig,
  sendViaAppsScript,
  sendTemplatedEmail
};
