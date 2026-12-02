"""Async multi-device Hub router derived cleanly from nanoMuse `cloud/nanomuse_cloud/hub.py`.

Zero shell execution happens in the relay: it only authenticates paired sockets, tracks
per-account online device presence, enforces `web` caller-only isolation, and forwards
`call` -> `result` / `event` frames safely between devices.
"""

from __future__ import annotations

import asyncio
import json
import re
import time
import uuid
from collections.abc import Awaitable, Callable
from dataclasses import dataclass, field
from typing import Any

from .db import RelayDatabase

KINDS = frozenset({"phone", "desktop", "computer", "web", "agent"})
_ID_RE = re.compile(r"^[A-Za-z0-9._:-]{3,80}$")
CALL_TTL_S = 15 * 60.0


@dataclass
class ConnectedPeer:
    account_id: str
    device_id: str
    name: str
    kind: str
    os: str
    version: str
    actions: list[str]
    send_frame: Callable[[dict[str, Any]], Awaitable[None]]
    connected_at: float = field(default_factory=time.time)

    def descriptor(self) -> dict[str, Any]:
        return {
            "id": self.device_id,
            "name": self.name,
            "kind": self.kind,
            "os": self.os,
            "version": self.version,
            "online": True,
            "actions": list(self.actions),
        }


@dataclass
class PendingCall:
    call_id: str
    account_id: str
    caller_device_id: str
    target_device_id: str
    created_at: float = field(default_factory=time.time)


class HubRouter:
    """In-memory connection registry + persistent DB device presence coordinator."""

    def __init__(
        self,
        db: RelayDatabase,
        shared_token: str | None = None,
        allow_dev_open: bool = False,
    ) -> None:
        self.db = db
        self.shared_token = (shared_token or "").strip()
        self.allow_dev_open = allow_dev_open
        self._peers: dict[str, dict[str, ConnectedPeer]] = {}
        self._pending_calls: dict[str, PendingCall] = {}
        self._lock = asyncio.Lock()

    def authenticate_token(self, raw_token: str | None) -> str | None:
        token = (raw_token or "").strip()
        if token.lower().startswith("bearer "):
            token = token[7:].strip()
        if self.shared_token and token == self.shared_token:
            return "default"
        db_account = self.db.verify_token(token)
        if db_account:
            return db_account
        if self.allow_dev_open:
            return "default"
        return None

    async def register_hello(
        self,
        frame: dict[str, Any],
        send_frame: Callable[[dict[str, Any]], Awaitable[None]],
        header_token: str | None = None,
    ) -> ConnectedPeer | None:
        account_id = self.authenticate_token(frame.get("key") or header_token)
        if not account_id:
            await send_frame(
                {"type": "error", "code": "unauthorized", "message": "Invalid or missing relay token."}
            )
            return None

        dev = frame.get("device")
        if not isinstance(dev, dict):
            await send_frame({"type": "error", "code": "bad_hello", "message": "Missing device object."})
            return None

        device_id = str(dev.get("id") or "").strip()
        if not _ID_RE.match(device_id):
            await send_frame({"type": "error", "code": "bad_device_id", "message": "Invalid device id."})
            return None

        kind = str(dev.get("kind") or "phone").strip().lower()
        if kind not in KINDS:
            kind = "phone"
        name = str(dev.get("name") or device_id).strip()[:64] or device_id
        os_name = str(dev.get("os") or "").strip()[:48]
        version = str(dev.get("version") or "3.4.0").strip()[:24]
        raw_actions = dev.get("actions")
        actions = (
            [str(a).strip()[:40] for a in raw_actions if str(a).strip()]
            if isinstance(raw_actions, list)
            else []
        )

        peer = ConnectedPeer(
            account_id=account_id,
            device_id=device_id,
            name=name,
            kind=kind,
            os=os_name,
            version=version,
            actions=actions,
            send_frame=send_frame,
        )

        async with self._lock:
            acct_peers = self._peers.setdefault(account_id, {})
            acct_peers[device_id] = peer
            self.db.upsert_device(
                account_id=account_id,
                device_id=device_id,
                name=name,
                kind=kind,
                os_name=os_name,
                version=version,
                actions=actions,
                online=True,
            )
            snapshot = self._snapshot_devices_locked(account_id)

        await send_frame(
            {
                "type": "welcome",
                "device_id": device_id,
                "devices": snapshot,
                "server": {"product": "SWIFT Relay", "version": "3.4.0"},
            }
        )
        await self._broadcast_devices(account_id, exclude_id=device_id)
        return peer

    async def disconnect(self, peer: ConnectedPeer | None) -> None:
        if peer is None:
            return
        async with self._lock:
            acct_peers = self._peers.get(peer.account_id, {})
            current = acct_peers.get(peer.device_id)
            if current is peer:
                acct_peers.pop(peer.device_id, None)
                self.db.set_online(peer.device_id, False)
        await self._broadcast_devices(peer.account_id)

    def online_count(self) -> int:
        return sum(len(m) for m in self._peers.values())

    def _snapshot_devices_locked(self, account_id: str) -> list[dict[str, Any]]:
        live = self._peers.get(account_id, {})
        stored = {d.id: d.to_dict() for d in self.db.list_devices(account_id)}
        for dev_id, peer in live.items():
            stored[dev_id] = peer.descriptor()
        return list(stored.values())

    async def _broadcast_devices(self, account_id: str, exclude_id: str | None = None) -> None:
        async with self._lock:
            peers = list(self._peers.get(account_id, {}).values())
            snapshot = self._snapshot_devices_locked(account_id)
        msg = {"type": "devices", "devices": snapshot}
        for p in peers:
            if exclude_id and p.device_id == exclude_id:
                continue
            try:
                await p.send_frame(msg)
            except Exception:
                pass

    def _resolve_target_locked(self, account_id: str, selector: str) -> ConnectedPeer | None:
        peers = self._peers.get(account_id, {})
        if selector in peers:
            return peers[selector]
        # Allow selector by kind ("desktop", "computer", "phone")
        norm = selector.strip().lower()
        for p in peers.values():
            if norm in ("desktop", "computer") and p.kind in ("desktop", "computer"):
                return p
            if norm == "phone" and p.kind == "phone":
                return p
        return None

    async def handle_frame(self, peer: ConnectedPeer, frame: dict[str, Any]) -> None:
        ftype = str(frame.get("type") or "")
        if ftype == "ping":
            await peer.send_frame({"type": "pong", "ts": int(time.time() * 1000)})
            return

        if ftype == "devices":
            async with self._lock:
                snapshot = self._snapshot_devices_locked(peer.account_id)
            await peer.send_frame({"type": "devices", "devices": snapshot})
            return

        if ftype == "call":
            call_id = str(frame.get("id") or f"c_{uuid.uuid4().hex[:8]}")
            target_sel = str(frame.get("to") or "").strip()
            action = str(frame.get("action") or "").strip()
            args = frame.get("args") if isinstance(frame.get("args"), dict) else {}

            async with self._lock:
                target = self._resolve_target_locked(peer.account_id, target_sel)
                if target is None:
                    await peer.send_frame(
                        {
                            "type": "error",
                            "id": call_id,
                            "code": "device_offline",
                            "message": f"Target device '{target_sel}' is offline.",
                        }
                    )
                    return
                if target.kind == "web":
                    await peer.send_frame(
                        {
                            "type": "error",
                            "id": call_id,
                            "code": "not_controllable",
                            "message": "Web console sessions cannot be remotely controlled.",
                        }
                    )
                    return
                self._pending_calls[call_id] = PendingCall(
                    call_id=call_id,
                    account_id=peer.account_id,
                    caller_device_id=peer.device_id,
                    target_device_id=target.device_id,
                )
                self.db.record_handoff(peer.account_id, peer.device_id, target.device_id, action, "forwarded")

            await target.send_frame(
                {
                    "type": "call",
                    "id": call_id,
                    "from": {"id": peer.device_id, "name": peer.name, "kind": peer.kind},
                    "action": action,
                    "args": args,
                }
            )
            return

        if ftype in ("result", "event"):
            call_id = str(frame.get("id") or "")
            caller_peer: ConnectedPeer | None = None
            async with self._lock:
                pending = (
                    self._pending_calls.pop(call_id, None)
                    if ftype == "result"
                    else self._pending_calls.get(call_id)
                )
                if pending and pending.account_id == peer.account_id:
                    caller_peer = self._peers.get(peer.account_id, {}).get(pending.caller_device_id)
            if caller_peer is not None:
                forwarded = dict(frame)
                forwarded["from"] = peer.device_id
                await caller_peer.send_frame(forwarded)
            return
