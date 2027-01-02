CREATE TABLE IF NOT EXISTS family_messages (
  message_key TEXT PRIMARY KEY,
  target_vc_id TEXT NOT NULL,
  reminder_id TEXT NOT NULL,
  message_type TEXT NOT NULL,
  payload TEXT NOT NULL,
  created_at INTEGER NOT NULL,
  expires_at INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS family_messages_target_created
  ON family_messages (target_vc_id, created_at);

CREATE INDEX IF NOT EXISTS family_messages_expiry
  ON family_messages (expires_at);
