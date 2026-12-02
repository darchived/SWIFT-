"""Integration & unit tests for SWIFT Hub Relay (`swift-relay`) over real loopback sockets."""

from __future__ import annotations

import asyncio
import base64
import json
import os
import struct
import unittest
from typing import Any

from swift_relay.db import RelayDatabase
from swift_relay.server import RelayServer, encode_ws_frame, read_ws_frame


async def _ws_connect(host: str, port: int, token: str) -> tuple[asyncio.StreamReader, asyncio.StreamWriter]:
    reader, writer = await asyncio.open_connection(host, port)
    key = base64.b64encode(os.urandom(16)).decode("ascii")
    req = (
        f"GET /v1/hub HTTP/1.1\r\n"
        f"Host: {host}:{port}\r\n"
        "Upgrade: websocket\r\n"
        "Connection: Upgrade\r\n"
        f"Sec-WebSocket-Key: {key}\r\n"
        "Sec-WebSocket-Version: 13\r\n"
        f"Authorization: Bearer {token}\r\n\r\n"
    ).encode("utf-8")
    writer.write(req)
    await writer.drain()
    resp = await reader.readuntil(b"\r\n\r\n")
    assert b"101 Switching Protocols" in resp
    return reader, writer


async def _ws_send_masked_json(writer: asyncio.StreamWriter, obj: dict[str, Any]) -> None:
    payload = json.dumps(obj).encode("utf-8")
    mask = os.urandom(4)
    n = len(payload)
    header = bytearray([0x81])
    if n < 126:
        header.append(0x80 | n)
    elif n < 65536:
        header.append(0x80 | 126)
        header.extend(struct.pack("!H", n))
    else:
        header.append(0x80 | 127)
        header.extend(struct.pack("!Q", n))
    header.extend(mask)
    masked = bytes(payload[i] ^ mask[i % 4] for i in range(n))
    writer.write(bytes(header) + masked)
    await writer.drain()


async def _ws_recv_json(reader: asyncio.StreamReader) -> dict[str, Any]:
    frame = await read_ws_frame(reader)
    assert frame is not None
    opcode, payload = frame
    assert opcode == 0x1
    return json.loads(payload.decode("utf-8"))


class TestRelayDatabase(unittest.TestCase):
    def test_pairing_token_hash_and_devices(self) -> None:
        db = RelayDatabase(":memory:")
        token = db.issue_pairing_token("acct_1", label="Pixel + PC")
        self.assertTrue(token.startswith("sw_"))
        self.assertEqual(db.verify_token(token), "acct_1")
        self.assertIsNone(db.verify_token("sw_wrong_token"))

        db.upsert_device("acct_1", "phone_1", "Pixel 9", "phone", "Android 15", "3.4.0", ["open_app"], True)
        devs = db.list_devices("acct_1")
        self.assertEqual(len(devs), 1)
        self.assertEqual(devs[0].name, "Pixel 9")


class TestRelayWebSocketRouting(unittest.IsolatedAsyncioTestCase):
    async def test_health_and_cross_device_call_routing(self) -> None:
        server = RelayServer(host="127.0.0.1", port=0, db_path=":memory:", shared_token="test-relay-token")
        port = await server.start()
        try:
            # 1) HTTP /health
            hr, hw = await asyncio.open_connection("127.0.0.1", port)
            hw.write(b"GET /health HTTP/1.1\r\nHost: localhost\r\n\r\n")
            await hw.drain()
            raw = await hr.read()
            hw.close()
            self.assertIn(b'"ok": true', raw)

            # 2) Connect Windows desktop & Android phone over RFC-6455 WS
            win_r, win_w = await _ws_connect("127.0.0.1", port, "test-relay-token")
            await _ws_send_masked_json(
                win_w,
                {
                    "type": "hello",
                    "device": {
                        "id": "win-pc-1",
                        "name": "St3rLight PC",
                        "kind": "desktop",
                        "os": "Windows 11",
                        "version": "3.4.0",
                        "actions": ["desktop_screenshot", "open_app"],
                    },
                },
            )
            win_welcome = await _ws_recv_json(win_r)
            self.assertEqual(win_welcome["type"], "welcome")
            self.assertEqual(win_welcome["device_id"], "win-pc-1")

            ph_r, ph_w = await _ws_connect("127.0.0.1", port, "test-relay-token")
            await _ws_send_masked_json(
                ph_w,
                {
                    "type": "hello",
                    "device": {
                        "id": "android-1",
                        "name": "SWIFT Phone",
                        "kind": "phone",
                        "os": "Android 15",
                        "version": "3.4.0",
                        "actions": ["tap_screen"],
                    },
                },
            )
            ph_welcome = await _ws_recv_json(ph_r)
            self.assertEqual(len(ph_welcome["devices"]), 2)
            # Windows receives broadcast `devices`
            win_devices_msg = await _ws_recv_json(win_r)
            self.assertEqual(win_devices_msg["type"], "devices")

            # 3) Phone sends `call` to `desktop` selector -> Windows receives -> replies `result`
            await _ws_send_masked_json(
                ph_w,
                {"type": "call", "id": "c_42", "to": "desktop", "action": "desktop_screenshot", "args": {}},
            )
            forwarded_call = await _ws_recv_json(win_r)
            self.assertEqual(forwarded_call["type"], "call")
            self.assertEqual(forwarded_call["id"], "c_42")
            self.assertEqual(forwarded_call["action"], "desktop_screenshot")

            await _ws_send_masked_json(
                win_w,
                {"type": "result", "id": "c_42", "ok": True, "body": {"message": "Captured 1920x1080"}},
            )
            call_result = await _ws_recv_json(ph_r)
            self.assertEqual(call_result["type"], "result")
            self.assertTrue(call_result["ok"])
            self.assertEqual(call_result["body"]["message"], "Captured 1920x1080")

            # 4) Close cleanly
            win_w.write(encode_ws_frame(0x8, b""))
            ph_w.write(encode_ws_frame(0x8, b""))
            win_w.close()
            ph_w.close()
        finally:
            await server.stop()


if __name__ == "__main__":
    unittest.main()
