"""SQLite MemoryStore with word + CJK bigram ranking, 25-step undo log, and JSON export/import."""

from __future__ import annotations

import json
import re
import sqlite3
import time
import uuid
from dataclasses import dataclass
from pathlib import Path
from typing import Any

MAX_UNDO_STEPS = 25
_CJK_RE = re.compile(r"[\u4e00-\u9fff\u3040-\u30ff\uac00-\ud7af]")
_WORD_RE = re.compile(r"[a-z0-9_]+")


def tokenize_with_bigrams(text: str) -> set[str]:
    """Extract lowercase alphanumeric words plus CJK character bigrams (adapted from nanoMuse)."""
    lowered = text.lower()
    tokens: set[str] = set(_WORD_RE.findall(lowered))
    cjk_runs = re.findall(r"[\u4e00-\u9fff\u3040-\u30ff\uac00-\ud7af]+", lowered)
    for run in cjk_runs:
        if len(run) == 1:
            tokens.add(run)
        else:
            for idx in range(len(run) - 1):
                tokens.add(run[idx : idx + 2])
    return tokens


@dataclass(frozen=True)
class MemoryItem:
    id: str
    user_id: str
    key: str
    value: str
    category: str
    created_at_ms: int
    updated_at_ms: int

    def to_dict(self) -> dict[str, Any]:
        return {
            "id": self.id,
            "user_id": self.user_id,
            "key": self.key,
            "value": self.value,
            "category": self.category,
            "created_at_ms": self.created_at_ms,
            "updated_at_ms": self.updated_at_ms,
        }


class MemoryStore:
    def __init__(self, db_path: str | Path = ":memory:", user_id: str = "default") -> None:
        self.user_id = user_id
        path = str(db_path)
        if path != ":memory:":
            Path(path).parent.mkdir(parents=True, exist_ok=True)
        self._conn = sqlite3.connect(path, check_same_thread=False)
        self._ensure_schema()

    def _ensure_schema(self) -> None:
        self._conn.execute(
            """
            CREATE TABLE IF NOT EXISTS swift_memories (
                id TEXT PRIMARY KEY,
                user_id TEXT NOT NULL DEFAULT 'default',
                mem_key TEXT NOT NULL,
                mem_value TEXT NOT NULL,
                category TEXT NOT NULL DEFAULT 'PREFERENCE',
                created_at_ms INTEGER NOT NULL,
                updated_at_ms INTEGER NOT NULL
            )
            """
        )
        self._conn.execute(
            """
            CREATE TABLE IF NOT EXISTS swift_memory_undo (
                id TEXT PRIMARY KEY,
                user_id TEXT NOT NULL DEFAULT 'default',
                action TEXT NOT NULL,
                summary TEXT NOT NULL,
                snapshot_json TEXT NOT NULL,
                created_at_ms INTEGER NOT NULL
            )
            """
        )
        self._conn.commit()

    def _snapshot(self) -> list[dict[str, Any]]:
        return [item.to_dict() for item in self.list_all()]

    def _push_undo(self, action: str, summary: str, snapshot: list[dict[str, Any]]) -> None:
        now_ms = int(time.time() * 1000)
        self._conn.execute(
            """
            INSERT INTO swift_memory_undo (id, user_id, action, summary, snapshot_json, created_at_ms)
            VALUES (?, ?, ?, ?, ?, ?)
            """,
            ("u_" + uuid.uuid4().hex[:10], self.user_id, action, summary[:120], json.dumps(snapshot), now_ms),
        )
        # Keep only MAX_UNDO_STEPS most recent snapshots
        rows = self._conn.execute(
            "SELECT id FROM swift_memory_undo WHERE user_id = ? ORDER BY created_at_ms DESC",
            (self.user_id,),
        ).fetchall()
        if len(rows) > MAX_UNDO_STEPS:
            stale_ids = [r[0] for r in rows[MAX_UNDO_STEPS:]]
            self._conn.executemany("DELETE FROM swift_memory_undo WHERE id = ?", [(i,) for i in stale_ids])
        self._conn.commit()

    def can_undo(self) -> bool:
        row = self._conn.execute(
            "SELECT COUNT(*) FROM swift_memory_undo WHERE user_id = ?", (self.user_id,)
        ).fetchone()
        return bool(row and row[0] > 0)

    def remember(self, key: str, value: str, category: str = "PREFERENCE") -> MemoryItem:
        clean_key = key.strip()
        clean_value = value.strip()
        clean_cat = (category or "PREFERENCE").strip().upper() or "PREFERENCE"
        if not clean_key or not clean_value:
            raise ValueError("Memory key and value must be non-empty.")

        self._push_undo("remember", f"Before saving {clean_key}", self._snapshot())
        now_ms = int(time.time() * 1000)
        existing = self._conn.execute(
            "SELECT id, created_at_ms FROM swift_memories WHERE user_id = ? AND LOWER(mem_key) = LOWER(?)",
            (self.user_id, clean_key),
        ).fetchone()
        if existing:
            mem_id, created_at = existing
            self._conn.execute(
                """
                UPDATE swift_memories
                SET mem_key = ?, mem_value = ?, category = ?, updated_at_ms = ?
                WHERE id = ?
                """,
                (clean_key, clean_value, clean_cat, now_ms, mem_id),
            )
        else:
            mem_id = "m_" + uuid.uuid4().hex[:10]
            created_at = now_ms
            self._conn.execute(
                """
                INSERT INTO swift_memories (id, user_id, mem_key, mem_value, category, created_at_ms, updated_at_ms)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """,
                (mem_id, self.user_id, clean_key, clean_value, clean_cat, created_at, now_ms),
            )
        self._conn.commit()
        return MemoryItem(
            id=mem_id,
            user_id=self.user_id,
            key=clean_key,
            value=clean_value,
            category=clean_cat,
            created_at_ms=created_at,
            updated_at_ms=now_ms,
        )

    def forget(self, key: str) -> bool:
        clean_key = key.strip()
        existing = self._conn.execute(
            "SELECT id FROM swift_memories WHERE user_id = ? AND LOWER(mem_key) = LOWER(?)",
            (self.user_id, clean_key),
        ).fetchone()
        if not existing:
            return False
        self._push_undo("forget", f"Before deleting {clean_key}", self._snapshot())
        self._conn.execute("DELETE FROM swift_memories WHERE id = ?", (existing[0],))
        self._conn.commit()
        return True

    def undo(self) -> str | None:
        row = self._conn.execute(
            """
            SELECT id, summary, snapshot_json FROM swift_memory_undo
            WHERE user_id = ?
            ORDER BY created_at_ms DESC, rowid DESC
            LIMIT 1
            """,
            (self.user_id,),
        ).fetchone()
        if not row:
            return None
        undo_id, summary, snap_json = row
        items = json.loads(snap_json)
        self._conn.execute("DELETE FROM swift_memories WHERE user_id = ?", (self.user_id,))
        for item in items:
            self._conn.execute(
                """
                INSERT INTO swift_memories (id, user_id, mem_key, mem_value, category, created_at_ms, updated_at_ms)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """,
                (
                    item["id"],
                    self.user_id,
                    item["key"],
                    item["value"],
                    item["category"],
                    int(item["created_at_ms"]),
                    int(item["updated_at_ms"]),
                ),
            )
        self._conn.execute("DELETE FROM swift_memory_undo WHERE id = ?", (undo_id,))
        self._conn.commit()
        return summary

    def list_all(self) -> list[MemoryItem]:
        rows = self._conn.execute(
            """
            SELECT id, user_id, mem_key, mem_value, category, created_at_ms, updated_at_ms
            FROM swift_memories
            WHERE user_id = ?
            ORDER BY updated_at_ms DESC
            """,
            (self.user_id,),
        ).fetchall()
        return [MemoryItem(*r) for r in rows]

    def recall_ranked(self, query: str, limit: int = 8) -> list[MemoryItem]:
        all_items = self.list_all()
        if not all_items:
            return []
        q_tokens = tokenize_with_bigrams(query)
        if not q_tokens:
            return all_items[:limit]

        scored: list[tuple[float, MemoryItem]] = []
        now_ms = int(time.time() * 1000)
        for idx, item in enumerate(all_items):
            doc_tokens = tokenize_with_bigrams(f"{item.key} {item.value} {item.category}")
            overlap = len(q_tokens & doc_tokens)
            recency_bonus = max(0.0, 0.25 - idx * 0.01)
            age_days = max(0.0, (now_ms - item.updated_at_ms) / 86_400_000.0)
            decay = 1.0 / (1.0 + 0.05 * age_days)
            score = (overlap * 2.0 + recency_bonus) * decay
            scored.append((score, item))

        scored.sort(key=lambda pair: pair[0], reverse=True)
        return [item for _, item in scored[:limit]]

    def format_for_prompt(self, query_hint: str = "", limit: int = 8) -> str:
        items = self.recall_ranked(query_hint, limit=limit) if query_hint.strip() else self.list_all()[:limit]
        if not items:
            return ""
        lines = [f"- [{it.category}] {it.key}: {it.value}" for it in items]
        return "Known user preferences & memories:\n" + "\n".join(lines)

    def export_json(self) -> str:
        payload = {
            "product": "SWIFT",
            "version": "3.4.0",
            "user_id": self.user_id,
            "exported_at_ms": int(time.time() * 1000),
            "memories": [m.to_dict() for m in self.list_all()],
        }
        return json.dumps(payload, indent=2, ensure_ascii=False)

    def import_json(self, raw_json: str) -> int:
        data = json.loads(raw_json)
        rows = data.get("memories", []) if isinstance(data, dict) else data
        if not isinstance(rows, list):
            raise ValueError("Invalid SWIFT memory export payload.")
        self._push_undo("import", "Before importing JSON memories", self._snapshot())
        imported = 0
        for row in rows:
            if not isinstance(row, dict):
                continue
            k = str(row.get("key") or "").strip()
            v = str(row.get("value") or "").strip()
            c = str(row.get("category") or "PREFERENCE").strip().upper() or "PREFERENCE"
            if not k or not v:
                continue
            now_ms = int(time.time() * 1000)
            existing = self._conn.execute(
                "SELECT id FROM swift_memories WHERE user_id = ? AND LOWER(mem_key) = LOWER(?)",
                (self.user_id, k),
            ).fetchone()
            if existing:
                self._conn.execute(
                    "UPDATE swift_memories SET mem_value = ?, category = ?, updated_at_ms = ? WHERE id = ?",
                    (v, c, now_ms, existing[0]),
                )
            else:
                self._conn.execute(
                    """
                    INSERT INTO swift_memories (id, user_id, mem_key, mem_value, category, created_at_ms, updated_at_ms)
                    VALUES (?, ?, ?, ?, ?, ?, ?)
                    """,
                    ("m_" + uuid.uuid4().hex[:10], self.user_id, k, v, c, now_ms, now_ms),
                )
            imported += 1
        self._conn.commit()
        return imported
