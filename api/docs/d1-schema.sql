-- Optional D1 upgrade (not required to run).
-- Current design is stateless: HMAC-signed session cookie, signed API
-- keys and HMAC email-code challenges, so sign-in/checks burn zero KV
-- writes and need no database. Add D1 only when exact global usage
-- counts or instant key revocation are needed.
CREATE TABLE IF NOT EXISTS users (
  sub TEXT PRIMARY KEY,            -- google:<id> or email:<address>
  email TEXT NOT NULL,
  name TEXT,
  provider TEXT NOT NULL,
  key_version INTEGER NOT NULL DEFAULT 1,
  created_at INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS revoked_keys (
  sub TEXT NOT NULL,
  key_version INTEGER NOT NULL,
  revoked_at INTEGER NOT NULL,
  PRIMARY KEY (sub, key_version)
);
CREATE TABLE IF NOT EXISTS usage_daily (
  sub TEXT NOT NULL,
  day TEXT NOT NULL,               -- YYYY-MM-DD UTC
  checks INTEGER NOT NULL DEFAULT 0,
  PRIMARY KEY (sub, day)
);
