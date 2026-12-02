-- SWIFT Core Agent Runtime SQLite Schema (v3.4.0)
-- Derived cleanly from nanoMuse core memory, sentinel, and hold models.

PRAGMA journal_mode = WAL;
PRAGMA foreign_keys = ON;

CREATE TABLE IF NOT EXISTS swift_memories (
    id TEXT PRIMARY KEY,
    user_id TEXT NOT NULL DEFAULT 'default',
    mem_key TEXT NOT NULL,
    mem_value TEXT NOT NULL,
    category TEXT NOT NULL DEFAULT 'PREFERENCE',
    created_at_ms INTEGER NOT NULL,
    updated_at_ms INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_swift_memories_user_key
    ON swift_memories(user_id, mem_key);

CREATE TABLE IF NOT EXISTS swift_memory_undo (
    id TEXT PRIMARY KEY,
    user_id TEXT NOT NULL DEFAULT 'default',
    action TEXT NOT NULL,
    summary TEXT NOT NULL,
    snapshot_json TEXT NOT NULL,
    created_at_ms INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS swift_sentinel_audit (
    id TEXT PRIMARY KEY,
    timestamp_ms INTEGER NOT NULL,
    tool_id TEXT NOT NULL,
    target TEXT NOT NULL,
    risk TEXT NOT NULL,
    decision TEXT NOT NULL,
    outcome TEXT NOT NULL,
    redacted_secret_count INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE IF NOT EXISTS swift_holds (
    id TEXT PRIMARY KEY,
    thread_id TEXT NOT NULL,
    surface TEXT NOT NULL,
    actor TEXT NOT NULL,
    reason TEXT NOT NULL,
    status TEXT NOT NULL,
    started_at_ms INTEGER NOT NULL,
    done_at_ms INTEGER
);
