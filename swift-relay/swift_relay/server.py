"""Standalone asyncio HTTP + RFC-6455 WebSocket server for SWIFT Hub Relay.

Works out-of-the-box on Python 3.11+ stdlib (`python3 -m swift_relay.server`), and also
exposes `create_fastapi_app()` when optional FastAPI/Uvicorn cloud dependencies are installed.
"""

from __future__ import annotations

import argparse
import asyncio
import base64
import hashlib
import json
import os
import struct
from typing import Any

from .db import RelayDatabase
from .hub import ConnectedPeer, HubRouter

_WS_MAGIC = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"


def _ws_accept(client_key: str) -> str:
    digest = hashlib.sha1((client_key.strip() + _WS_MAGIC).encode("utf-8")).digest()
    return base64.b64encode(digest).decode("ascii")


def encode_ws_frame(opcode: int, payload: bytes) -> bytes:
    header = bytearray([0x80 | (opcode & 0x0F)])
    n = len(payload)
    if n < 126:
        header.append(n)
    elif n < 65536:
        header.append(126)
        header.extend(struct.pack("!H", n))
    else:
        header.append(127)
        header.extend(struct.pack("!Q", n))
    return bytes(header) + payload


async def read_ws_frame(reader: asyncio.StreamReader) -> tuple[int, bytes] | None:
    try:
        head = await reader.readexactly(2)
    except (asyncio.IncompleteReadError, ConnectionResetError):
        return None
    b1, b2 = head[0], head[1]
    opcode = b1 & 0x0F
    masked = bool(b2 & 0x80)
    length = b2 & 0x7F
    if length == 126:
        length = struct.unpack("!H", await reader.readexactly(2))[0]
    elif length == 127:
        length = struct.unpack("!Q", await reader.readexactly(8))[0]
    mask = await reader.readexactly(4) if masked else b""
    payload = bytearray(await reader.readexactly(length)) if length else bytearray()
    if masked:
        for i in range(len(payload)):
            payload[i] ^= mask[i % 4]
    return opcode, bytes(payload)


class RelayServer:
    def __init__(
        self,
        host: str = "127.0.0.1",
        port: int = 8765,
        db_path: str = ":memory:",
        shared_token: str | None = None,
        allow_dev_open: bool = False,
    ) -> None:
        self.host = host
        self.port = port
        self.db = RelayDatabase(db_path)
        self.router = HubRouter(self.db, shared_token=shared_token, allow_dev_open=allow_dev_open)
        self._server: asyncio.AbstractServer | None = None

    async def start(self) -> int:
        self._server = await asyncio.start_server(self._handle_client, self.host, self.port)
        sock = self._server.sockets[0]
        self.port = int(sock.getsockname()[1])
        return self.port

    async def stop(self) -> None:
        if self._server is not None:
            self._server.close()
            await self._server.wait_closed()
            self._server = None

    async def _send_http(
        self,
        writer: asyncio.StreamWriter,
        status: int,
        reason: str,
        payload: dict[str, Any],
    ) -> None:
        body = json.dumps(payload).encode("utf-8")
        headers = (
            f"HTTP/1.1 {status} {reason}\r\n"
            "Content-Type: application/json\r\n"
            f"Content-Length: {len(body)}\r\n"
            "Access-Control-Allow-Origin: *\r\n"
            "Connection: close\r\n\r\n"
        ).encode("utf-8")
        writer.write(headers + body)
        await writer.drain()
        writer.close()

    async def _handle_client(
        self,
        reader: asyncio.StreamReader,
        writer: asyncio.StreamWriter,
    ) -> None:
        peer: ConnectedPeer | None = None
        try:
            raw_head = await reader.readuntil(b"\r\n\r\n")
        except Exception:
            writer.close()
            return

        lines = raw_head.decode("utf-8", errors="replace").split("\r\n")
        if not lines or " " not in lines[0]:
            writer.close()
            return
        method, path, *_ = lines[0].split(" ")
        path = path.split("?", 1)[0]
        headers: dict[str, str] = {}
        for line in lines[1:]:
            if ":" in line:
                k, v = line.split(":", 1)
                headers[k.strip().lower()] = v.strip()

        if headers.get("upgrade", "").lower() == "websocket" and path == "/v1/hub":
            ws_key = headers.get("sec-websocket-key")
            if not ws_key:
                await self._send_http(writer, 400, "Bad Request", {"error": "missing_ws_key"})
                return
            accept = _ws_accept(ws_key)
            writer.write(
                (
                    "HTTP/1.1 101 Switching Protocols\r\n"
                    "Upgrade: websocket\r\n"
                    "Connection: Upgrade\r\n"
                    f"Sec-WebSocket-Accept: {accept}\r\n\r\n"
                ).encode("utf-8")
            )
            await writer.drain()

            write_lock = asyncio.Lock()

            async def send_ws_json(obj: dict[str, Any]) -> None:
                data = json.dumps(obj).encode("utf-8")
                async with write_lock:
                    writer.write(encode_ws_frame(0x1, data))
                    await writer.drain()

            try:
                while True:
                    frame_in = await read_ws_frame(reader)
                    if frame_in is None:
                        break
                    opcode, payload = frame_in
                    if opcode == 0x8:  # close
                        try:
                            async with write_lock:
                                writer.write(encode_ws_frame(0x8, b""))
                                await writer.drain()
                        except (ConnectionResetError, BrokenPipeError, OSError):
                            pass
                        break
                    if opcode == 0x9:  # ping -> pong
                        async with write_lock:
                            writer.write(encode_ws_frame(0xA, payload))
                            await writer.drain()
                        continue
                    if opcode != 0x1:
                        continue
                    try:
                        msg = json.loads(payload.decode("utf-8"))
                    except ValueError:
                        await send_ws_json({"type": "error", "code": "bad_json", "message": "Malformed JSON frame."})
                        continue
                    if not isinstance(msg, dict):
                        continue
                    if peer is None:
                        if msg.get("type") != "hello":
                            await send_ws_json({"type": "error", "code": "need_hello", "message": "Send hello first."})
                            continue
                        peer = await self.router.register_hello(
                            msg, send_ws_json, header_token=headers.get("authorization")
                        )
                        if peer is None:
                            break
                    else:
                        await self.router.handle_frame(peer, msg)
            finally:
                await self.router.disconnect(peer)
                writer.close()
            return

        if method == "GET" and path == "/health":
            await self._send_http(
                writer,
                200,
                "OK",
                {
                    "ok": True,
                    "product": "SWIFT Relay",
                    "version": "3.4.0",
                    "online_devices": self.router.online_count(),
                },
            )
            return

        if method == "GET" and path == "/v1/devices":
            account_id = self.router.authenticate_token(headers.get("authorization"))
            if not account_id:
                await self._send_http(writer, 401, "Unauthorized", {"error": "unauthorized"})
                return
            devices = [d.to_dict() for d in self.db.list_devices(account_id)]
            await self._send_http(writer, 200, "OK", {"devices": devices})
            return

        await self._send_http(writer, 404, "Not Found", {"error": "not_found"})


async def _run_cli(args: argparse.Namespace) -> None:
    srv = RelayServer(
        host=args.host,
        port=args.port,
        db_path=args.db,
        shared_token=os.getenv("SWIFT_RELAY_SHARED_TOKEN"),
        allow_dev_open=args.dev_open or os.getenv("SWIFT_RELAY_ALLOW_DEV_OPEN", "").lower() == "true",
    )
    bound_port = await srv.start()
    print(f"SWIFT Relay v3.4.0 listening on http://{args.host}:{bound_port} (ws://{args.host}:{bound_port}/v1/hub)")
    try:
        while True:
            await asyncio.sleep(3600)
    except (asyncio.CancelledError, KeyboardInterrupt):
        await srv.stop()


def main() -> None:
    parser = argparse.ArgumentParser(description="SWIFT Hub Relay Server")
    parser.add_argument("--host", default=os.getenv("SWIFT_RELAY_HOST", "127.0.0.1"))
    parser.add_argument("--port", type=int, default=int(os.getenv("SWIFT_RELAY_PORT", "8765")))
    parser.add_argument("--db", default=os.getenv("SWIFT_RELAY_DB", "./swift_relay.sqlite3"))
    parser.add_argument("--dev-open", action="store_true", help="Allow local loopback connections without pairing token")
    args = parser.parse_args()
    asyncio.run(_run_cli(args))


if __name__ == "__main__":
    main()
