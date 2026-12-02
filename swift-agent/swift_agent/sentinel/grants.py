"""Capability-bound approval grants (bound to tool, target, conversation, and lifetime)."""

from __future__ import annotations

import time
import uuid
from dataclasses import dataclass
from typing import Literal

GrantScope = Literal["once", "15m", "session", "conversation"]

_SCOPE_DURATION_S: dict[str, float] = {
    "once": 60.0,
    "15m": 15 * 60.0,
    "session": 4 * 60 * 60.0,
    "conversation": 24 * 60 * 60.0,
}


def normalize_scope(scope: str | None) -> str:
    if not scope:
        return "once"
    s = scope.strip().lower()
    if s == "task":
        s = "conversation"
    return s if s in _SCOPE_DURATION_S else "once"


def _normalize_target(target: str | None) -> str:
    clean = (target or "*").strip().lower()
    return (clean or "*")[:96]


def _grant_key(tool_id: str, target_scope: str, conversation_id: str) -> str:
    return f"{tool_id.strip().lower()}::{target_scope}::{conversation_id}"


@dataclass
class Grant:
    id: str
    tool_id: str
    target_scope: str
    conversation_id: str
    scope: str
    granted_at: float
    expires_at: float
    uses_remaining: int

    def is_valid(self, now: float | None = None) -> bool:
        t = time.time() if now is None else now
        return t <= self.expires_at and self.uses_remaining > 0


class GrantStore:
    def __init__(self) -> None:
        self._grants: dict[str, Grant] = {}

    def grant(
        self,
        tool_id: str,
        target: str = "*",
        conversation_id: str = "default",
        scope: str = "session",
    ) -> Grant:
        norm_scope = normalize_scope(scope)
        clean_tool = tool_id.strip().lower()
        clean_target = _normalize_target(target)
        now = time.time()
        g = Grant(
            id="g_" + uuid.uuid4().hex[:10],
            tool_id=clean_tool,
            target_scope=clean_target,
            conversation_id=conversation_id,
            scope=norm_scope,
            granted_at=now,
            expires_at=now + _SCOPE_DURATION_S[norm_scope],
            uses_remaining=1 if norm_scope == "once" else 1_000_000,
        )
        self._grants[_grant_key(clean_tool, clean_target, conversation_id)] = g
        return g

    def find_active(self, tool_id: str, target: str, conversation_id: str) -> Grant | None:
        self.prune_expired()
        clean_tool = tool_id.strip().lower()
        clean_target = _normalize_target(target)
        candidates = (
            _grant_key(clean_tool, clean_target, conversation_id),
            _grant_key(clean_tool, "*", conversation_id),
            _grant_key(clean_tool, clean_target, "*"),
            _grant_key(clean_tool, "*", "*"),
        )
        now = time.time()
        for key in candidates:
            g = self._grants.get(key)
            if g and g.is_valid(now):
                return g
        return None

    def consume_if_once(self, grant: Grant | None) -> None:
        if grant is None:
            return
        if grant.scope == "once":
            grant.uses_remaining = max(0, grant.uses_remaining - 1)
            if not grant.is_valid():
                self._grants.pop(
                    _grant_key(grant.tool_id, grant.target_scope, grant.conversation_id),
                    None,
                )

    def revoke_all(self) -> None:
        self._grants.clear()

    def prune_expired(self) -> None:
        now = time.time()
        expired = [k for k, v in self._grants.items() if not v.is_valid(now)]
        for k in expired:
            self._grants.pop(k, None)
