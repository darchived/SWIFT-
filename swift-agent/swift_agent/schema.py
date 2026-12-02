"""Unified schema models shared across SWIFT Agent, Hub Relay, and Clients."""

from __future__ import annotations

from dataclasses import dataclass, field
from typing import Any


@dataclass
class DeviceDescriptor:
    id: str
    name: str
    kind: str = "phone"  # phone | desktop | web | agent
    os: str = ""
    version: str = "3.4.0"
    online: bool = True
    actions: list[str] = field(default_factory=list)

    def to_dict(self) -> dict[str, Any]:
        return {
            "id": self.id,
            "name": self.name,
            "kind": self.kind,
            "os": self.os,
            "version": self.version,
            "online": self.online,
            "actions": list(self.actions),
        }


@dataclass
class ToolInvocation:
    tool_id: str
    target: str = "*"
    conversation_id: str = "default"
    args: dict[str, Any] = field(default_factory=dict)


@dataclass
class ToolOutcome:
    ok: bool
    message: str
    data: dict[str, Any] = field(default_factory=dict)
