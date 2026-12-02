"""SQLite persistence layer for SWIFT Hub Relay devices, hashed pairing tokens, and handoffs."""

from __future__ import annotations

import hashlib
import json
import secrets
import sqlite3
import time
import uuid
from dataclasses import dataclass
from pathlib import Path
from typing import Any


def _hash_token(raw_token: str) -> str:
    return hashlib.sha256(raw_token.encode("utf-8")).hexdigest()


@dataclass(frozen=True)
class RegisteredDevice:
    id: str
    account_id: str
    name: str
    kind: str
    os: str
    version: str
    actions: list[str]
    online: bool
    last_seen_ms: int

    def to_dict(self) -> dict[str, Any]:
        return {
            "id": self.id,
            "name": self.name,
            "kind": self.kind,
            "os": self.os,
            "version": self.version,
            "actions": list(self.actions),
            "online": self.online,
            "last_seen_ms": self.last_seen_ms,
        }


class RelayDatabase:
    def __init__(self, db_path: str | Path = ":memory:") -> None:
        path = str(db_path)
        if path != ":memory:":
            Path(path).parent.mkdir(parents=True, exist_ok=True)
        self._conn = sqlite3.connect(path, check_same_thread=False)
        self._ensure_schema()

    def _ensure_schema(self) -> None:
        self._conn.executescript(
            """
            CREATE TABLE IF NOT EXISTS relay_devices (
                id TEXT PRIMARY KEY,
                account_id TEXT NOT NULL DEFAULT 'default',
                name TEXT NOT NULL,
                kind TEXT NOT NULL,
                os TEXT NOT NULL DEFAULT '',
                version TEXT NOT NULL DEFAULT '3.4.0',
                actions_json TEXT NOT NULL DEFAULT '[]',
                online INTEGER NOT NULL DEFAULT 0,
                last_seen_ms INTEGER NOT NULL
            );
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
            """
        )
        self._conn.commit()

    def issue_pairing_token(self, account_id: str, label: str = "", ttl_seconds: int = 86400) -> str:
        raw = f"sw_{secrets.token_urlsafe(24)}"
        now_ms = int(time.time() * 1000)
        exp_ms = now_ms + max(60, ttl_seconds) * 1000
        self._conn.execute(
            """
            INSERT INTO relay_pairing_tokens (token_hash, account_id, label, created_at_ms, expires_at_ms)
            VALUES (?, ?, ?, ?, ?)
            """,
            (_hash_token(raw), account_id, label[:80], now_ms, exp_ms),
        )
        self._conn.commit()
        return raw

    def verify_token(self, raw_token: str | None) -> str | None:
        if not raw_token or not raw_token.strip():
            return None
        token_hash = _hash_token(raw_token.strip())
        now_ms = int(time.time() * 1000)
        row = self._conn.execute(
            "SELECT account_id, expires_at_ms FROM relay_pairing_tokens WHERE token_hash = ?",
            (token_hash,),
        ).fetchone()
        if not row:
            return None
        account_id, expires_at_ms = row
        if now_ms > expires_at_ms:
            return None
        return str(account_id)

    def upsert_device(
        self,
        account_id: str,
        device_id: str,
        name: str,
        kind: str,
        os_name: str,
        version: str,
        actions: list[str],
        online: bool = True,
    ) -> RegisteredDevice:
        now_ms = int(time.time() * 1000)
        actions_json = json.dumps(actions)
        self._conn.execute(
            """
            INSERT INTO relay_devices (id, account_id, name, kind, os, version, actions_json, online, last_seen_ms)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(id) DO UPDATE SET
                account_id = excluded.account_id,
                name = excluded.name,
                kind = excluded.kind,
                os = excluded.os,
                version = excluded.version,
                actions_json = excluded.actions_json,
                online = excluded.online,
                last_seen_ms = excluded.last_seen_ms
            """,
            (device_id, account_id, name, kind, os_name, version, actions_json, 1 if online else 0, now_ms),
        )
        self._conn.commit()
        return RegisteredDevice(
            id=device_id,
            account_id=account_id,
            name=name,
            kind=kind,
            os=os_name,
            version=version,
            actions=list(actions),
            online=online,
            last_seen_ms=now_ms,
        )

    def set_online(self, device_id: str, online: bool) -> None:
        now_ms = int(time.time() * 1000)
        self._conn.execute(
            "UPDATE relay_devices SET online = ?, last_seen_ms = ? WHERE id = ?",
            (1 if online else 0, now_ms, device_id),
        )
        self._conn.commit()

    def list_devices(self, account_id: str) -> list[RegisteredDevice]:
        rows = self._conn.execute(
            """
            SELECT id, account_id, name, kind, os, version, actions_json, online, last_seen_ms
            FROM relay_devices
            WHERE account_id = ?
            ORDER BY online DESC, last_seen_ms DESC
            """,
            (account_id,),
        ).fetchall()
        out: list[RegisteredDevice] = []
        for row in rows:
            actions = json.loads(row[6]) if row[6] else []
            out.append(
                RegisteredDevice(
                    id=row[0],
                    account_id=row[1],
                    name=row[2],
                    kind=row[3],
                    os=row[4],
                    version=row[5],
                    actions=actions if isinstance(actions, list) else [],
                    online=bool(row[7]),
                    last_seen_ms=int(row[8]),
                )
            )
        return out

    def record_handoff(self, account_id: str, from_id: str, to_id: str, action: str, status: str) -> None:
        now_ms = int(time.time() * 1000)
        self._conn.execute(
            """
            INSERT INTO relay_handoff_log (id, account_id, from_device_id, to_device_id, action, status, created_at_ms)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            """,
            ("h_" + uuid.uuid4().hex[:10], account_id, from_id, to_id, action[:80], status[:40], now_ms),
        )
        self._conn.commit()
