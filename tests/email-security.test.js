const assert = require('node:assert/strict');
const test = require('node:test');
const { createHash, createHmac } = require('node:crypto');
let DatabaseSync;
try { ({ DatabaseSync } = require('node:sqlite')); } catch {}

test('concurrent OTP verification consumes a code once and limits attempts', {
  skip: !DatabaseSync && 'Node SQLite is unavailable'
}, async () => {
  const { default: worker } = await import('../email-worker/src/index.js');
  const db = new DatabaseSync(':memory:');
  db.exec('CREATE TABLE otp_codes (email_hash TEXT PRIMARY KEY, code_hash TEXT, expires_at INTEGER, cooldown_until INTEGER, attempts INTEGER)');
  const email = 'test@example.com';
  const hash = createHash('sha256').update(email).digest('hex');
  const secret = 'test-only-secret';
  const code = '12345678';
  const digest = createHmac('sha256', secret).update(hash + ':' + code).digest('hex');
  const insert = db.prepare('INSERT OR REPLACE INTO otp_codes VALUES (?, ?, ?, ?, 0)');
  const reset = () => insert.run(hash, digest, Date.now() + 600000, Date.now());
  const adapter = {
    prepare(sql) {
      return { bind(...args) {
        const statement = db.prepare(sql);
        return {
          async first() { return statement.get(...args); },
          async run() { return { meta: { changes: Number(statement.run(...args).changes) } }; }
        };
      } };
    }
  };
  const verify = otp => worker.fetch(new Request('https://worker.example/otp/verify', {
    method: 'POST', headers: { Origin: 'https://localhost' }, body: JSON.stringify({ email, otp })
  }), { OTP_DB: adapter, OTP_HMAC_SECRET: secret });
  try {
    reset();
    const duplicates = await Promise.all(Array.from({ length: 8 }, () => verify(code)));
    assert.equal(duplicates.filter(response => response.status === 200).length, 1);
    reset();
    const guesses = await Promise.all(Array.from({ length: 8 }, () => verify('87654321')));
    assert.equal(guesses.filter(response => response.status === 200).length, 0);
    assert.equal(db.prepare('SELECT attempts FROM otp_codes').get().attempts, 5);
    assert.equal((await verify(code)).status, 400);
  } finally {
    db.close();
  }
});
