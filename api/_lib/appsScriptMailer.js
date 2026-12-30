/**
 * Google Apps Script Server-to-Server Email Client (CommonJS, Node 20+).
 *
 * Uses environment variables ONLY (never exposed to Web or Android clients):
 *   - GOOGLE_APPS_SCRIPT_URL
 *   - GOOGLE_APPS_SCRIPT_SHARED_SECRET
 *
 * Sends POST JSON containing: { secret, to, subject, htmlBody, textBody }
 * Never reports an email as accepted unless Apps Script responds HTTP 2xx with ok/success=true.
 */

const { isValidEmail, maskEmail } = require('./httpUtils');

const DEFAULT_SENDER_EMAIL = 'prasateksystemsolutions@gmail.com';
const DEFAULT_SENDER_NAME = 'PrasaTek SpendFlow';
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

function buildBrandedEmail({ heading, bodyText, otpCode = null, actionLabel = null, actionUrl = null, footerNote = null }) {
  const safeHeading = escapeHtml(heading);
  const safeBody = escapeHtml(bodyText).replace(/\n/g, '<br/>');
  const safeFooter = escapeHtml(
    footerNote || 'If you did not request this email, you can safely ignore it.'
  );
  const otpBlock = otpCode
    ? `<div style="margin:20px 0;padding:16px;background:#ECFDF5;border:1px dashed #047857;border-radius:12px;text-align:center;">
         <div style="font-size:12px;color:#065F46;font-weight:700;letter-spacing:0.06em;text-transform:uppercase;">Verification Code</div>
         <div style="margin-top:6px;font-size:28px;font-weight:800;letter-spacing:0.24em;color:#064E3B;font-family:monospace;">${escapeHtml(otpCode)}</div>
       </div>`
    : '';
  const ctaBlock =
    actionUrl && actionLabel && /^https:\/\//i.test(actionUrl)
      ? `<p style="margin:24px 0;"><a href="${escapeHtml(actionUrl)}" style="display:inline-block;padding:12px 24px;background:#047857;color:#ffffff;text-decoration:none;border-radius:10px;font-weight:700;">${escapeHtml(actionLabel)}</a></p>`
      : '';

  const htmlBody = `<!DOCTYPE html>
<html lang="en">
<body style="margin:0;padding:24px;background:#F3F7F5;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,sans-serif;color:#0F172A;">
  <div style="max-width:560px;margin:0 auto;background:#FFFFFF;border:1px solid #DCE7E2;border-radius:16px;overflow:hidden;">
    <div style="background:#064E3B;padding:20px 24px;color:#ECFDF5;">
      <div style="font-size:18px;font-weight:800;">${DEFAULT_SENDER_NAME}</div>
      <div style="font-size:12px;color:#A7F3D0;margin-top:2px;">Personal Finance &amp; Multi-Currency Management</div>
    </div>
    <div style="padding:24px;">
      <h1 style="margin:0 0 12px;font-size:20px;color:#064E3B;">${safeHeading}</h1>
      <p style="margin:0 0 16px;font-size:14px;line-height:1.6;color:#334155;">${safeBody}</p>
      ${otpBlock}
      ${ctaBlock}
      <p style="margin:24px 0 0;padding-top:16px;border-top:1px solid #E2E8F0;font-size:12px;line-height:1.5;color:#64748B;">${safeFooter}</p>
    </div>
  </div>
</body>
</html>`;

  const lines = [DEFAULT_SENDER_NAME, '', heading, '', bodyText];
  if (otpCode) lines.push('', `Verification Code: ${otpCode}`);
  if (actionUrl && actionLabel && /^https:\/\//i.test(actionUrl)) lines.push('', `${actionLabel}: ${actionUrl}`);
  lines.push('', footerNote || 'If you did not request this email, you can safely ignore it.');
  const textBody = lines.join('\n');

  return { htmlBody, textBody };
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
    senderEmail: String(env.EMAIL_FROM || DEFAULT_SENDER_EMAIL).trim()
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
    let statusCode = response.status >= 400 ? 502 : 502;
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

module.exports = {
  DEFAULT_SENDER_EMAIL,
  DEFAULT_SENDER_NAME,
  escapeHtml,
  buildBrandedEmail,
  validateAppsScriptUrl,
  getAppsScriptConfig,
  sendViaAppsScript
};
