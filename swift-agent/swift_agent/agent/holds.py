"""Human-in-the-Loop Takeover Holds registry (derived from nanoMuse holds.py)."""

from __future__ import annotations

import asyncio
import time
import uuid
from collections.abc import Callable
from dataclasses import dataclass, field
from typing import Any

SURFACES = ("phone_ui", "browser", "desktop")
HAND_OVER_TIMEOUT_S = 600.0


def new_hold_id() -> str:
    return "h_" + uuid.uuid4().hex[:10]


@dataclass
class Hold:
    id: str
    thread: str
    surface: str
    by: str  # "user" | "agent"
    reason: str = ""
    status: str = "on"  # "on" | "off"
    ts: float = field(default_factory=time.time)
    done_ts: float | None = None
    released: asyncio.Event = field(default_factory=asyncio.Event, repr=False)

    @property
    def is_open(self) -> bool:
        return self.status == "on"

    def to_event(self) -> dict[str, Any]:
        out: dict[str, Any] = {
            "type": "hold",
            "id": self.id,
            "thread": self.thread,
            "surface": self.surface,
            "status": self.status,
            "by": self.by,
            "reason": self.reason,
            "ts": self.ts,
        }
        if self.done_ts is not None:
            out["done_ts"] = self.done_ts
        return out


class HoldRegistry:
    """Maintains at most one open hold per (thread, surface)."""

    def __init__(self, emit: Callable[[dict[str, Any]], None] | None = None) -> None:
        self._holds: dict[tuple[str, str], Hold] = {}
        self._by_id: dict[str, Hold] = {}
        self._emit = emit

    def open_hold(self, thread: str, surface: str, by: str, reason: str = "") -> Hold:
        norm_surface = surface if surface in SURFACES else "phone_ui"
        key = (thread, norm_surface)
        existing = self._holds.get(key)
        if existing and existing.is_open:
            return existing
        hold = Hold(
            id=new_hold_id(),
            thread=thread,
            surface=norm_surface,
            by=by,
            reason=reason.strip() or "Waiting for manual user action.",
        )
        self._holds[key] = hold
        self._by_id[hold.id] = hold
        if self._emit:
            self._emit(hold.to_event())
        return hold

    def release(self, hold_id: str) -> Hold | None:
        hold = self._by_id.get(hold_id)
        if not hold or not hold.is_open:
            return None
        hold.status = "off"
        hold.done_ts = time.time()
        hold.released.set()
        self._holds.pop((hold.thread, hold.surface), None)
        if self._emit:
            self._emit(hold.to_event())
        return hold

    def active_holds(self, thread: str | None = None) -> list[Hold]:
        holds = [h for h in self._holds.values() if h.is_open]
        if thread is not None:
            holds = [h for h in holds if h.thread == thread]
        return holds

    def is_held(self, thread: str, surface: str) -> bool:
        h = self._holds.get((thread, surface))
        return bool(h and h.is_open)

    async def wait_if_held(
        self, thread: str, surface: str, timeout_s: float = HAND_OVER_TIMEOUT_S
    ) -> bool:
        hold = self._holds.get((thread, surface))
        if not hold or not hold.is_open:
            return True
        try:
            await asyncio.wait_for(hold.released.wait(), timeout=timeout_s)
            return True
        except asyncio.TimeoutError:
            return False
