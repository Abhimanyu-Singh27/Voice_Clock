CREATE TABLE IF NOT EXISTS otp_codes (
  email_hash TEXT PRIMARY KEY,
  code_hash TEXT NOT NULL,
  expires_at INTEGER NOT NULL,
  cooldown_until INTEGER NOT NULL,
  attempts INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE IF NOT EXISTS otp_ip_limits (
  ip_hash TEXT PRIMARY KEY,
  window_start INTEGER NOT NULL,
  sent_count INTEGER NOT NULL DEFAULT 0
);
