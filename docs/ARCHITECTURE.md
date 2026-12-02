# SWIFT Ecosystem Architecture (v3.4.0)

SWIFT unifies five interoperable components over a single coherent architecture derived from [nanoMuse](https://github.com/nano-muse/nanoMuse) while preserving SWIFT's original mobile and desktop user interfaces.

## 1. Coherent Foundation Layers

- **Structured Response Fences (`swift-memory`, `swift-hold`, `swift-handoff`):**
  - Parsed inline from streaming or completed assistant output and stripped cleanly before rendering to the user (`SwiftFoundationFences.kt`, `swift_agent/fences.py`).
- **Context Compaction (`SwiftContextFitter`, `ContextFitter`):**
  - Budgets long conversation threads under token ceilings by summarizing older turns while preserving recent context and query-relevant memories.
- **Human-in-the-Loop Takeover Holds (`SwiftHoldCoordinator`, `HoldRegistry`, `WindowsDesktopOperator`):**
  - Enforces at most one active Hold per `(thread, surface)` across `phone_ui`, `browser`, and `desktop`.
  - Automation loops suspend cleanly (`awaitHoldRelease` / `wait_if_held`) while a Hold is active and resume immediately upon release.
- **Sentinel Gate (`SwiftSentinelGate`, `WindowsSentinelGate`, `SentinelGate`):**
  - Risk classification (`LOW`, `MEDIUM`, `HIGH`, `CRITICAL`), capability grants bound to `(tool, target, conversation, lifetime)`, secret redaction, and persistent audit logging.
- **Ranked Memory & Undo (`SwiftMemoryManager`, `MemoryStore`):**
  - Tokenizes with alphanumeric + CJK bigrams for relevance-ranked prompt injection, keeps a 25-step undo log, and exports/imports portable JSON snapshots.

## 2. Multi-Device `/v1/hub` WebSocket Contract

Every participating endpoint opens an outbound WebSocket to `/v1/hub` (or uses LAN Bridge / Google-account Firestore sync on mobile & Windows):

- **Client → Relay:**
  - `hello`: Announces `{ id, name, kind, os, version, actions[] }` and optional pairing key.
  - `call`: `{ id, to, action, args }` targeting a specific device ID or kind selector (`desktop`, `phone`).
  - `result` / `event`: `{ id, ok, body | error, message }` returning command execution output.
  - `ping` / `devices`: Keepalive and roster refresh.
- **Relay → Client:**
  - `welcome`: Confirms registration and includes full account device roster.
  - `devices`: Broadcast on peer join or disconnect.
  - `call`: Forwarded only to controllable targets (`kind != "web"`), never executed inside the relay itself.
