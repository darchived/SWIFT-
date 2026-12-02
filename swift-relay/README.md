# SWIFT Hub Relay (`swift-relay`)

Cross-device WebSocket and HTTP relay for **SWIFT** (Android, Windows Companion, Web Console, and `swift-agent`), derived cleanly from [nanoMuse](https://github.com/nano-muse/nanoMuse) `cloud/nanomuse_cloud/` under **GPL-3.0-or-later**.

- **Creator:** St3rLight
- **Developers:** Akalali Devs
- **Contributors:** Bash Group

## Running Locally (Zero External Dependencies Required)

```bash
cp .env.example .env
PYTHONPATH=. python3 -m swift_relay.server --host 127.0.0.1 --port 8765
```

Endpoints:
- `GET /health` — relay health and online device count
- `GET /v1/devices` — registered devices for the authenticated account
- `WS /v1/hub` — outbound device WebSocket speaking `hello`, `welcome`, `devices`, `call`, `result`, `event`, `handoff`, and `ping`

## Running Tests

```bash
PYTHONPATH=. python3 -m unittest discover -s tests -v
```
