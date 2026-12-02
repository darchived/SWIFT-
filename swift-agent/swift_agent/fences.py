"""Structured protocol fence parsing & stripping for SWIFT.

Adapted from nanoMuse `nanomuse/fences.py` so memory updates, human holds,
and cross-device handoffs travel inline in model responses and are stripped
cleanly before display (including during partial streaming).
"""

from __future__ import annotations

import json
import re
from dataclasses import dataclass, field
from typing import Any

TAG_MEMORY = "swift-memory"
TAG_HOLD = "swift-hold"
TAG_HANDOFF = "swift-handoff"
ALL_TAGS = (TAG_MEMORY, TAG_HOLD, TAG_HANDOFF)


def _fence_re(tag: str) -> re.Pattern[str]:
    return re.compile("```" + re.escape(tag) + r"[ \t]*\r?\n(.*?)```", re.DOTALL)


def find_fences(text: str, tag: str) -> list[str]:
    if "```" + tag not in text:
        return []
    return [m.group(1) for m in _fence_re(tag).finditer(text)]


def strip_fences(text: str, tag: str) -> str:
    opener = "```" + tag
    if opener not in text:
        return text
    out = _fence_re(tag).sub("", text)
    cut = out.rfind(opener)
    if cut != -1:
        out = out[:cut]
    return out.rstrip()


def strip_all_fences(text: str) -> str:
    out = text
    for tag in ALL_TAGS:
        out = strip_fences(out, tag)
    return out.rstrip()


def _parse_json_obj(raw: str) -> dict[str, Any] | None:
    try:
        val = json.loads(raw.strip())
    except ValueError:
        return None
    return val if isinstance(val, dict) else None


@dataclass(frozen=True)
class MemoryDirective:
    key: str
    value: str
    category: str = "PREFERENCE"


@dataclass(frozen=True)
class HoldDirective:
    surface: str
    reason: str


@dataclass(frozen=True)
class HandoffDirective:
    target: str
    task: str


@dataclass
class FenceExtractionResult:
    visible_text: str
    memory_directives: list[MemoryDirective] = field(default_factory=list)
    hold_directives: list[HoldDirective] = field(default_factory=list)
    handoff_directives: list[HandoffDirective] = field(default_factory=list)


def extract_and_strip(text: str) -> FenceExtractionResult:
    if "```swift-" not in text:
        return FenceExtractionResult(visible_text=text)

    memories: list[MemoryDirective] = []
    for raw in find_fences(text, TAG_MEMORY):
        obj = _parse_json_obj(raw)
        if obj and isinstance(obj.get("key"), str) and isinstance(obj.get("value"), str):
            k = obj["key"].strip()
            v = obj["value"].strip()
            cat = str(obj.get("category") or "PREFERENCE").strip().upper() or "PREFERENCE"
            if k and v:
                memories.append(MemoryDirective(key=k, value=v, category=cat))

    holds: list[HoldDirective] = []
    for raw in find_fences(text, TAG_HOLD):
        obj = _parse_json_obj(raw)
        if obj:
            surf = str(obj.get("surface") or "phone_ui").strip().lower()
            reason = str(obj.get("reason") or "Waiting for user verification.").strip()
            holds.append(HoldDirective(surface=surf, reason=reason))

    handoffs: list[HandoffDirective] = []
    for raw in find_fences(text, TAG_HANDOFF):
        obj = _parse_json_obj(raw)
        if obj and isinstance(obj.get("target"), str) and isinstance(obj.get("task"), str):
            tgt = obj["target"].strip()
            tsk = obj["task"].strip()
            if tgt and tsk:
                handoffs.append(HandoffDirective(target=tgt, task=tsk))

    return FenceExtractionResult(
        visible_text=strip_all_fences(text),
        memory_directives=memories,
        hold_directives=holds,
        handoff_directives=handoffs,
    )
