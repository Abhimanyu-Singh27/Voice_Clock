const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const test = require('node:test');

const root = path.join(__dirname, '..');
const html = fs.readFileSync(path.join(root, 'www', 'index.html'), 'utf8');
const source = fs.readFileSync(path.join(root, 'www', 'script.js'), 'utf8');
const mainActivity = fs.readFileSync(path.join(root, 'android', 'app', 'src', 'main', 'java', 'com', 'voiceclock', 'vc', 'MainActivity.java'), 'utf8');
const manifest = fs.readFileSync(path.join(root, 'android', 'app', 'src', 'main', 'AndroidManifest.xml'), 'utf8');

test('the APK has no email setup UI or Brevo credentials', () => {
  assert.doesNotMatch(html, /emailConfigModal|settingEmailConfigBtn|btnOpenEmailConfig|brevoApiKeyInput/);
  assert.doesNotMatch(source, /saveEmailServiceConfig|getEmailServiceConfig/);
  assert.doesNotMatch(mainActivity, /sendBrevoEmail|getBrevoApiKeyNative|saveBrevoConfigNative/);
  assert.doesNotMatch(manifest, /RECORD_AUDIO/);
});

test('the app sends and verifies OTPs only through the configured Worker URL', () => {
  assert.match(html, /email-service-config\.js/);
  assert.match(source, /emailServiceRequest\('\/otp\/send'/);
  assert.match(source, /emailServiceRequest\('\/otp\/verify'/);
  assert.match(source, /await verifyOtpEmail\(pendingVcAccount\.email, enteredOtp\)/);
  assert.match(mainActivity, /AlarmPreferences\.clearBrevoConfig\(this\)/);
});

test('email Worker restricts origins and exposes only send and verify routes', async () => {
  const { default: worker } = await import('../email-worker/src/index.js');
  const options = await worker.fetch(new Request('https://worker.example/otp/send', {
    method: 'OPTIONS', headers: { Origin: 'https://localhost' }
  }), {});
  assert.equal(options.status, 204);

  const blocked = await worker.fetch(new Request('https://worker.example/otp/send', {
    method: 'POST', headers: { Origin: 'https://not-the-app.example', 'content-type': 'application/json' }, body: '{}'
  }), {});
  assert.equal(blocked.status, 403);

  const unknown = await worker.fetch(new Request('https://worker.example/admin/config', {
    method: 'POST', headers: { Origin: 'https://localhost', 'content-type': 'application/json' }, body: '{}'
  }), {});
  assert.equal(unknown.status, 404);
});

test('email Worker rejects malformed recipient and OTP requests without provider secrets', async () => {
  const { default: worker } = await import('../email-worker/src/index.js');
  const send = await worker.fetch(new Request('https://worker.example/otp/send', {
    method: 'POST', headers: { Origin: 'https://localhost', 'content-type': 'application/json' }, body: JSON.stringify({ email: 'bad' })
  }), {});
  assert.equal(send.status, 400);

  const verify = await worker.fetch(new Request('https://worker.example/otp/verify', {
    method: 'POST', headers: { Origin: 'https://localhost', 'content-type': 'application/json' }, body: JSON.stringify({ email: 'valid@example.com', otp: '123' })
  }), {});
  assert.equal(verify.status, 400);

  const oversized = await worker.fetch(new Request('https://worker.example/otp/send', {
    method: 'POST', headers: { Origin: 'https://localhost', 'content-type': 'application/json' }, body: JSON.stringify({ email: 'x'.repeat(5000) })
  }), {});
  assert.equal(oversized.status, 400);
});

test('family reminder Worker stores messages and returns the recipient inbox without external publishing', async () => {
  const { default: worker } = await import('../email-worker/src/index.js');
  const rows = [];
  const db = {
    prepare(sql) {
      return { bind(...args) {
        return {
          async run() {
            rows.push({ key: args[0], target: args[1], payload: args[4], createdAt: args[5], expiresAt: args[6] });
            return { meta: { changes: 1 } };
          },
          async all() {
            return { results: rows.filter(row => row.target === args[0] && row.createdAt >= args[1] && row.expiresAt > args[2])
              .map(row => ({ payload: row.payload, created_at: row.createdAt })) };
          }
        };
      } };
    }
  };
  const payload = {
    type: 'reminder_request', reminderId: 'REM123', senderName: 'Sender',
    senderVcId: 'VC-AAAA-BBBB-CCCC-DDDD', title: 'Take medicine',
    timeIso: '2030-01-01T09:00:00.000Z', repeat: 'once', repeatDays: [], voice: 'female_1'
  };
  const env = { OTP_DB: db };
  const response = await worker.fetch(new Request('https://worker.example/family/publish', {
    method: 'POST', headers: { Origin: 'https://localhost', 'content-type': 'application/json' },
    body: JSON.stringify({ targetVcId: 'vceeeeffffgggghhhh', payload })
  }), env);
  assert.equal(response.status, 200);
  assert.equal(rows.length, 1);
  assert.equal(JSON.parse(rows[0].payload).reminderId, 'REM123');

  const poll = await worker.fetch(new Request('https://worker.example/family/poll?vcId=vceeeeffffgggghhhh&since=0', {
    headers: { Origin: 'https://localhost' }
  }), env);
  assert.equal(poll.status, 200);
  assert.equal((await poll.json()).messages[0].message.includes('Take medicine'), true);

  const invalid = await worker.fetch(new Request('https://worker.example/family/publish', {
    method: 'POST', headers: { Origin: 'https://localhost', 'content-type': 'application/json' },
    body: JSON.stringify({ targetVcId: 'bad-id', payload })
  }), env);
  assert.equal(invalid.status, 400);
});
