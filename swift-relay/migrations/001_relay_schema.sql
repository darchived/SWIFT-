-- SWIFT Hub Relay SQLite Schema (v3.4.0)
-- Derived cleanly from nanoMuse cloud relay device & handoff tables.

PRAGMA journal_mode = WAL;
PRAGMA foreign_keys = ON;

CREATE TABLE IF NOT EXISTS relay_devices (
    id TEXT PRIMARY KEY,
    account_id TEXT NOT NULL DEFAULT 'default',
    name TEXT NOT NULL,
    kind TEXT NOT NULL, -- phone | desktop | computer | web | agent
    os TEXT NOT NULL DEFAULT '',
    version TEXT NOT NULL DEFAULT '3.4.0',
    actions_json TEXT NOT NULL DEFAULT '[]',
    online INTEGER NOT NULL DEFAULT 0,
    last_seen_ms INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_relay_devices_account
    ON relay_devices(account_id, online);

CREATE TABLE IF NOT EXISTS relay_pairing_tokens (
    token_hash TEXT PRIMARY KEY,
    account_id TEXT NOT NULL,
    label TEXT NOT NULL DEFAULT '',
    created_at_ms INTEGER NOT NULL,
    expires_at_ms INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS relay_handoff_log (
    id TEXT PRIMARY KEY,
    account_id TEXT NOT NULL,
    from_device_id TEXT NOT NULL,
    to_device_id TEXT NOT NULL,
    action TEXT NOT NULL,
    status TEXT NOT NULL,
    created_at_ms INTEGER NOT NULL
);
