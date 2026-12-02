"""Local device action dispatcher bridged through SWIFT Sentinel Gate."""

from __future__ import annotations

import os
import platform
from collections.abc import Awaitable, Callable
from pathlib import Path
from typing import Any

from ..sentinel.gate import SentinelDecision, SentinelGate

LOCAL_ACTIONS: tuple[str, ...] = (
    "info",
    "files",
    "file.get",
    "notify",
)


class HubActionDispatcher:
    """Executes cross-device Hub actions cleanly with Sentinel gating and safe path containment."""

    def __init__(
        self,
        sentinel: SentinelGate,
        workspace_root: str | Path | None = None,
        extra_handlers: dict[str, Callable[[dict[str, Any]], Awaitable[dict[str, Any]]]] | None = None,
    ) -> None:
        self.sentinel = sentinel
        self.workspace_root = Path(workspace_root or os.getcwd()).resolve()
        self._extra = dict(extra_handlers or {})

    def _safe_resolve(self, rel_path: str) -> Path:
        raw = (rel_path or ".").strip()
        if ".." in Path(raw).parts:
            raise ValueError("Path traversal '..' is not allowed.")
        target = (self.workspace_root / raw).resolve()
        if target != self.workspace_root and self.workspace_root not in target.parents:
            raise ValueError("Requested path escapes workspace root.")
        return target

    async def dispatch(
        self,
        action: str,
        args: dict[str, Any] | None = None,
        conversation_id: str = "hub",
        explicitly_confirmed: bool = False,
    ) -> tuple[bool, dict[str, Any]]:
        clean_action = action.strip()
        payload = args or {}
        target = str(payload.get("path") or payload.get("arg") or "*")
        verdict = self.sentinel.evaluate(
            tool_id=clean_action,
            target=target,
            conversation_id=conversation_id,
            explicitly_confirmed=explicitly_confirmed,
        )
        if verdict.decision != SentinelDecision.ALLOW:
            self.sentinel.audit.record(
                tool_id=clean_action,
                target=target,
                risk=verdict.risk.value,
                decision=verdict.decision.value,
                outcome=verdict.reason,
            )
            return False, {"error": "approval_required", "message": verdict.reason}

        if clean_action in self._extra:
            result = await self._extra[clean_action](payload)
        elif clean_action == "info":
            result = {
                "product": "SWIFT",
                "version": "3.4.0",
                "system": platform.system(),
                "machine": platform.machine(),
                "python": platform.python_version(),
            }
        elif clean_action == "files":
            p = self._safe_resolve(str(payload.get("path") or "."))
            entries = sorted(e.name for e in p.iterdir())[:200] if p.is_dir() else [p.name]
            result = {"path": str(p), "entries": entries}
        elif clean_action == "file.get":
            p = self._safe_resolve(str(payload.get("path") or ""))
            if not p.is_file():
                return False, {"error": "not_found", "message": "Requested file does not exist."}
            text = p.read_text(encoding="utf-8", errors="replace")[:32_000]
            redacted, _ = self.sentinel.redact_secrets(text)
            result = {"path": str(p), "content": redacted}
        elif clean_action == "notify":
            msg = str(payload.get("message") or payload.get("arg") or "").strip()
            result = {"delivered": bool(msg), "message": msg}
        else:
            return False, {"error": "unsupported_action", "message": f"Unsupported action '{clean_action}'."}

        self.sentinel.grants.consume_if_once(verdict.matched_grant)
        self.sentinel.audit.record(
            tool_id=clean_action,
            target=target,
            risk=verdict.risk.value,
            decision=SentinelDecision.ALLOW.value,
            outcome=f"Completed {clean_action}",
        )
        return True, result
