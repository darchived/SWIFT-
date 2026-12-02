"""Hub frame builders and service router matching Android/Windows/Relay/Web contracts."""

from __future__ import annotations

import uuid
from typing import Any

from ..schema import DeviceDescriptor
from .actions import HubActionDispatcher, LOCAL_ACTIONS


def build_hello_frame(
    device: DeviceDescriptor,
    auth_key: str | None = None,
) -> dict[str, Any]:
    frame: dict[str, Any] = {
        "type": "hello",
        "device": device.to_dict(),
    }
    if auth_key:
        frame["key"] = auth_key
    return frame


def build_call_frame(
    target_device_id: str,
    action: str,
    args: dict[str, Any] | None = None,
    call_id: str | None = None,
) -> dict[str, Any]:
    return {
        "type": "call",
        "id": call_id or ("c_" + uuid.uuid4().hex[:8]),
        "to": target_device_id,
        "action": action,
        "args": dict(args or {}),
    }


def build_result_frame(
    call_id: str,
    ok: bool,
    body: dict[str, Any] | None = None,
    error: str | None = None,
    message: str | None = None,
) -> dict[str, Any]:
    if ok:
        return {
            "type": "result",
            "id": call_id,
            "ok": True,
            "body": dict(body or {}),
        }
    return {
        "type": "result",
        "id": call_id,
        "ok": False,
        "error": error or "execution_failed",
        "message": message or "Action failed.",
    }


class HubService:
    """Processes incoming Hub `call` frames on an agent node."""

    def __init__(self, device: DeviceDescriptor, dispatcher: HubActionDispatcher) -> None:
        self.device = device
        if not self.device.actions:
            self.device.actions = list(LOCAL_ACTIONS)
        self.dispatcher = dispatcher

    def hello_frame(self, auth_key: str | None = None) -> dict[str, Any]:
        return build_hello_frame(self.device, auth_key=auth_key)

    async def handle_frame(self, frame: dict[str, Any]) -> dict[str, Any] | None:
        if frame.get("type") != "call":
            return None
        call_id = str(frame.get("id") or "")
        action = str(frame.get("action") or "")
        args = frame.get("args") if isinstance(frame.get("args"), dict) else {}
        ok, payload = await self.dispatcher.dispatch(action=action, args=args)
        if ok:
            return build_result_frame(call_id=call_id, ok=True, body=payload)
        return build_result_frame(
            call_id=call_id,
            ok=False,
            error=str(payload.get("error") or "execution_failed"),
            message=str(payload.get("message") or "Action failed."),
        )
