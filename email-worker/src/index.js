const encoder = new TextEncoder();

function json(body, status, origin) {
  return new Response(JSON.stringify(body), {
    status,
    headers: {
      'content-type': 'application/json; charset=utf-8',
      'cache-control': 'no-store',
      'vary': 'Origin',
      'access-control-allow-origin': origin,
      'access-control-allow-methods': 'POST, OPTIONS',
      'access-control-allow-headers': 'content-type'
    }
  });
}

function safeOrigin(request, env) {
  const origin = request.headers.get('Origin') || '';
  const allowed = (env.ALLOWED_ORIGINS || 'https://localhost,http://localhost,https://abhimanyu-singh27.github.io')
    .split(',').map(value => value.trim()).filter(Boolean);
  return allowed.includes(origin) ? origin : null;
}

function validEmail(value) {
  return typeof value === 'string' && value.length <= 254 && /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(value);
}

async function readJson(request) {
  const contentLength = Number(request.headers.get('content-length') || 0);
  if (contentLength > 4096) return null;
  if (!request.body) return null;
  const reader = request.body.getReader();
  const chunks = [];
  let size = 0;
  try {
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      size += value.byteLength;
      if (size > 4096) {
        await reader.cancel();
        return null;
      }
      chunks.push(value);
    }
    const bytes = new Uint8Array(size);
    let offset = 0;
    for (const chunk of chunks) {
      bytes.set(chunk, offset);
      offset += chunk.length;
    }
    return JSON.parse(new TextDecoder('utf-8', { fatal: true }).decode(bytes));
  } catch {
    return null;
  } finally {
    reader.releaseLock();
  }
}

function escapeHtml(value) {
  return String(value || '').replace(/[&<>"']/g, ch => ({
    '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'
  })[ch]);
}

async function sha256(value) {
  const digest = await crypto.subtle.digest('SHA-256', encoder.encode(value));
  return [...new Uint8Array(digest)].map(byte => byte.toString(16).padStart(2, '0')).join('');
}

async function otpDigest(emailHash, otp, secret) {
  const key = await crypto.subtle.importKey(
    'raw', encoder.encode(secret), { name: 'HMAC', hash: 'SHA-256' }, false, ['sign']
  );
  const digest = await crypto.subtle.sign('HMAC', key, encoder.encode(`${emailHash}:${otp}`));
  return [...new Uint8Array(digest)].map(byte => byte.toString(16).padStart(2, '0')).join('');
}

function sameDigest(left, right) {
  if (typeof left !== 'string' || typeof right !== 'string' || left.length !== right.length) return false;
  let diff = 0;
  for (let i = 0; i < left.length; i++) diff |= left.charCodeAt(i) ^ right.charCodeAt(i);
  return diff === 0;
}

async function sendOtp(request, env, origin) {
  const body = await readJson(request);
  if (!body) return json({ error: 'Invalid request.' }, 400, origin);

  const email = String(body.email || '').trim().toLowerCase();
  const name = String(body.name || 'Voice Clock user').trim().slice(0, 80);
  if (!validEmail(email)) return json({ error: 'Enter a valid email address.' }, 400, origin);
  if (!env.OTP_DB || !env.BREVO_API_KEY || !env.BREVO_SENDER_EMAIL || !env.OTP_HMAC_SECRET) {
    return json({ error: 'Email verification is not configured on the server.' }, 503, origin);
  }

  const now = Date.now();
  const ip = request.headers.get('CF-Connecting-IP') || 'unknown';
  const ipHash = await sha256(ip);
  const rate = await env.OTP_DB.prepare(`
    INSERT INTO otp_ip_limits (ip_hash, window_start, sent_count)
    VALUES (?, ?, 1)
    ON CONFLICT(ip_hash) DO UPDATE SET
      window_start = CASE WHEN otp_ip_limits.window_start <= ? THEN excluded.window_start ELSE otp_ip_limits.window_start END,
      sent_count = CASE WHEN otp_ip_limits.window_start <= ? THEN 1 ELSE otp_ip_limits.sent_count + 1 END
    WHERE otp_ip_limits.window_start <= ? OR otp_ip_limits.sent_count < 15
  `).bind(ipHash, now, now - 60 * 60 * 1000, now - 60 * 60 * 1000, now - 60 * 60 * 1000).run();
  if (!rate.meta || rate.meta.changes !== 1) {
    return json({ error: 'Too many verification emails. Try again later.' }, 429, origin);
  }

  const emailHash = await sha256(email);
  const otp = String(crypto.getRandomValues(new Uint32Array(1))[0] % 90000000 + 10000000);
  const codeHash = await otpDigest(emailHash, otp, env.OTP_HMAC_SECRET);
  const saved = await env.OTP_DB.prepare(`
    INSERT INTO otp_codes (email_hash, code_hash, expires_at, cooldown_until, attempts)
    VALUES (?, ?, ?, ?, 0)
    ON CONFLICT(email_hash) DO UPDATE SET
      code_hash = excluded.code_hash,
      expires_at = excluded.expires_at,
      cooldown_until = excluded.cooldown_until,
      attempts = 0
    WHERE otp_codes.cooldown_until <= ?
  `).bind(emailHash, codeHash, now + 10 * 60 * 1000, now + 60 * 1000, now).run();
  if (!saved.meta || saved.meta.changes !== 1) {
    return json({ error: 'Wait one minute before requesting another code.' }, 429, origin);
  }

  const safeName = escapeHtml(name);
  const htmlContent = `<!doctype html><html><body style="font-family:Arial,sans-serif;color:#172033"><h2>Voice Clock verification</h2><p>Hello ${safeName},</p><p>Your 8-digit verification code is:</p><p style="font:700 32px monospace;letter-spacing:6px">${otp}</p><p>This code expires in 10 minutes. Ignore this email if you did not request it.</p></body></html>`;
  let response;
  try {
    response = await fetch('https://api.brevo.com/v3/smtp/email', {
      method: 'POST',
      headers: {
        accept: 'application/json',
        'api-key': env.BREVO_API_KEY,
        'content-type': 'application/json'
      },
      body: JSON.stringify({
        sender: { name: env.BREVO_SENDER_NAME || 'Voice Clock', email: env.BREVO_SENDER_EMAIL },
        to: [{ email, name }],
        subject: 'Your Voice Clock Verification Code',
        htmlContent
      })
    });
  } catch {
    await env.OTP_DB.prepare('DELETE FROM otp_codes WHERE email_hash = ? AND code_hash = ?').bind(emailHash, codeHash).run();
    return json({ error: 'Email delivery is temporarily unavailable.' }, 502, origin);
  }

  if (!response.ok) {
    await env.OTP_DB.prepare('DELETE FROM otp_codes WHERE email_hash = ? AND code_hash = ?').bind(emailHash, codeHash).run();
    return json({ error: 'Email delivery failed. Try again later.' }, 502, origin);
  }
  return json({ success: true, expiresInSeconds: 600 }, 200, origin);
}

async function verifyOtp(request, env, origin) {
  const body = await readJson(request);
  if (!body) return json({ error: 'Invalid request.' }, 400, origin);
  const email = String(body.email || '').trim().toLowerCase();
  const otp = String(body.otp || '').trim();
  if (!validEmail(email) || !/^\d{8}$/.test(otp)) return json({ error: 'Invalid verification code.' }, 400, origin);
  if (!env.OTP_DB || !env.OTP_HMAC_SECRET) return json({ error: 'Email verification is not configured on the server.' }, 503, origin);

  const emailHash = await sha256(email);
  const now = Date.now();
  // Reserve an attempt atomically, including under concurrent requests.
  const record = await env.OTP_DB.prepare(`
    UPDATE otp_codes SET attempts = attempts + 1
    WHERE email_hash = ? AND expires_at > ? AND attempts < 5
    RETURNING code_hash
  `).bind(emailHash, now).first();
  if (!record) {
    return json({ error: 'Code expired or unavailable. Request a new code.' }, 400, origin);
  }

  const suppliedHash = await otpDigest(emailHash, otp, env.OTP_HMAC_SECRET);
  if (!sameDigest(record.code_hash, suppliedHash)) {
    return json({ error: 'Incorrect verification code.' }, 400, origin);
  }
  const consumed = await env.OTP_DB.prepare(
    'DELETE FROM otp_codes WHERE email_hash = ? AND code_hash = ? AND expires_at > ?'
  ).bind(emailHash, suppliedHash, Date.now()).run();
  if (consumed.meta?.changes !== 1) {
    return json({ error: 'Code expired or already used. Request a new code.' }, 400, origin);
  }
  return json({ success: true }, 200, origin);
}

function validVcId(value) {
  return typeof value === 'string' && /^vc[a-z0-9]{16}$/i.test(value.replace(/[^a-z0-9]/gi, ''));
}

function validReminderPayload(payload) {
  if (!payload || typeof payload !== 'object' || Array.isArray(payload)) return false;
  if (typeof payload.reminderId !== 'string' || !/^REM[0-9]{1,20}$/.test(payload.reminderId)) return false;
  if (payload.type === 'reminder_request') {
    return typeof payload.title === 'string' && payload.title.trim().length > 0 && payload.title.length <= 250
      && typeof payload.timeIso === 'string' && Number.isFinite(Date.parse(payload.timeIso))
      && (payload.senderName == null || (typeof payload.senderName === 'string' && payload.senderName.length <= 80))
      && (payload.senderVcId == null || validVcId(payload.senderVcId))
      && (payload.repeatDays == null || (Array.isArray(payload.repeatDays) && payload.repeatDays.length <= 7
        && payload.repeatDays.every(day => Number.isInteger(day) && day >= 0 && day <= 6)))
      && (payload.repeat == null || ['once', 'days', '1 min', '5 min', '10 min', '1 hr', '5 hr', 'custom'].includes(payload.repeat))
      && (payload.intervalMs == null || (Number.isFinite(payload.intervalMs) && payload.intervalMs >= 0))
      && (payload.voice == null || (typeof payload.voice === 'string' && payload.voice.length <= 40));
  }
  if (payload.type === 'reminder_response') {
    return ['accepted', 'rejected'].includes(payload.status)
      && (payload.responderName == null || (typeof payload.responderName === 'string' && payload.responderName.length <= 80))
      && (payload.responderVcId == null || validVcId(payload.responderVcId));
  }
  return false;
}

async function publishFamilyReminder(request, env, origin) {
  const body = await readJson(request);
  if (!body || !env.OTP_DB || !validVcId(body.targetVcId) || !validReminderPayload(body.payload)) {
    return json({ error: 'Invalid reminder request.' }, 400, origin);
  }
  const target = body.targetVcId.replace(/[^a-z0-9]/gi, '').toLowerCase();
  try {
    const response = await env.OTP_DB.prepare(`
      INSERT OR IGNORE INTO family_messages
        (message_key, target_vc_id, reminder_id, message_type, payload, created_at, expires_at)
      VALUES (?, ?, ?, ?, ?, ?, ?)
    `).bind(
      [target, body.payload.reminderId, body.payload.type, body.payload.status || ''].join(':'),
      target,
      body.payload.reminderId,
      body.payload.type,
      JSON.stringify(body.payload),
      Date.now(),
      Date.now() + 30 * 24 * 60 * 60 * 1000
    ).run();
    if (!response.meta) return json({ error: 'Reminder could not be queued.' }, 503, origin);
    return json({ success: true }, 200, origin);
  } catch {
    return json({ error: 'Reminder delivery service is temporarily unavailable.' }, 503, origin);
  }
}

async function pollFamilyReminders(request, env, origin) {
  if (!env.OTP_DB) return json({ error: 'Reminder delivery is not configured.' }, 503, origin);
  const url = new URL(request.url);
  const rawVcId = url.searchParams.get('vcId') || '';
  if (!validVcId(rawVcId)) return json({ error: 'Invalid Voice Clock ID.' }, 400, origin);
  const target = rawVcId.replace(/[^a-z0-9]/gi, '').toLowerCase();
  const requestedSince = Number(url.searchParams.get('since'));
  const since = Number.isFinite(requestedSince) && requestedSince > 0
    ? Math.max(0, requestedSince * 1000)
    : Date.now() - 24 * 60 * 60 * 1000;
  try {
    const result = await env.OTP_DB.prepare(`
      SELECT payload, created_at FROM family_messages
      WHERE target_vc_id = ? AND created_at >= ? AND expires_at > ?
      ORDER BY created_at ASC LIMIT 100
    `).bind(target, since, Date.now()).all();
    const messages = (result.results || []).map(row => ({
      time: Math.floor(Number(row.created_at) / 1000),
      message: row.payload
    }));
    return json({ success: true, messages }, 200, origin);
  } catch {
    return json({ error: 'Reminder inbox is temporarily unavailable.' }, 503, origin);
  }
}

export default {
  async fetch(request, env) {
    const origin = safeOrigin(request, env);
    if (!origin) return new Response('Origin not allowed.', { status: 403 });
    if (request.method === 'OPTIONS') {
      return new Response(null, {
        status: 204,
        headers: {
          'access-control-allow-origin': origin,
          'access-control-allow-methods': 'POST, OPTIONS',
          'access-control-allow-headers': 'content-type',
          'access-control-max-age': '86400',
          'vary': 'Origin'
        }
      });
    }
    const url = new URL(request.url);
    if (url.pathname === '/family/poll' && request.method === 'GET') return pollFamilyReminders(request, env, origin);
    if (request.method !== 'POST') return json({ error: 'Method not allowed.' }, 405, origin);
    if (url.pathname === '/otp/send') return sendOtp(request, env, origin);
    if (url.pathname === '/otp/verify') return verifyOtp(request, env, origin);
    if (url.pathname === '/family/publish') return publishFamilyReminder(request, env, origin);
    return json({ error: 'Not found.' }, 404, origin);
  }
};
