"""Persistent SQLite and in-memory Sentinel audit store with automatic secret redaction."""

from __future__ import annotations

import sqlite3
import time
import uuid
from dataclasses import dataclass, field
from pathlib import Path

from .policy import redact_secrets


@dataclass(frozen=True)
class AuditEntry:
    id: str
    timestamp_ms: int
    tool_id: str
    target: str
    risk: str
    decision: str
    outcome: str
    redacted_secret_count: int = 0


class AuditStore:
    def __init__(self, db_path: str | Path | None = None, max_entries: int = 200) -> None:
        self._max_entries = max_entries
        self._conn: sqlite3.Connection | None = None
        self._entries: list[AuditEntry] = []
        if db_path is not None:
            path = str(db_path)
            if path != ":memory:":
                Path(path).parent.mkdir(parents=True, exist_ok=True)
            self._conn = sqlite3.connect(path, check_same_thread=False)
            self._ensure_schema()

    def _ensure_schema(self) -> None:
        assert self._conn is not None
        self._conn.execute(
            """
            CREATE TABLE IF NOT EXISTS swift_sentinel_audit (
                id TEXT PRIMARY KEY,
                timestamp_ms INTEGER NOT NULL,
                tool_id TEXT NOT NULL,
                target TEXT NOT NULL,
                risk TEXT NOT NULL,
                decision TEXT NOT NULL,
                outcome TEXT NOT NULL,
                redacted_secret_count INTEGER NOT NULL DEFAULT 0
            )
            """
        )
        self._conn.commit()

    def record(
        self,
        tool_id: str,
        target: str,
        risk: str,
        decision: str,
        outcome: str,
        redacted_secret_count: int = 0,
    ) -> AuditEntry:
        redacted, hits = redact_secrets(outcome)
        total_redacted = redacted_secret_count + hits
        entry = AuditEntry(
            id="aud_" + uuid.uuid4().hex[:10],
            timestamp_ms=int(time.time() * 1000),
            tool_id=tool_id,
            target=target[:120],
            risk=risk,
            decision=decision,
            outcome=redacted[:400],
            redacted_secret_count=total_redacted,
        )
        self._entries.insert(0, entry)
        if len(self._entries) > self._max_entries:
            del self._entries[self._max_entries :]
        if self._conn is not None:
            self._conn.execute(
                """
                INSERT INTO swift_sentinel_audit (
                    id, timestamp_ms, tool_id, target, risk, decision, outcome, redacted_secret_count
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """,
                (
                    entry.id,
                    entry.timestamp_ms,
                    entry.tool_id,
                    entry.target,
                    entry.risk,
                    entry.decision,
                    entry.outcome,
                    entry.redacted_secret_count,
                ),
            )
            self._conn.commit()
        return entry

    def recent(self, limit: int = 50) -> list[AuditEntry]:
        if self._conn is None:
            return list(self._entries[:limit])
        rows = self._conn.execute(
            """
            SELECT id, timestamp_ms, tool_id, target, risk, decision, outcome, redacted_secret_count
            FROM swift_sentinel_audit
            ORDER BY timestamp_ms DESC
            LIMIT ?
            """,
            (max(1, int(limit)),),
        ).fetchall()
        return [AuditEntry(*row) for row in rows]
