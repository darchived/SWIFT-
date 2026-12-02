# SWIFT Agent Runtime (`swift-agent`)

Open-source Python 3.11+ agent runtime powering **SWIFT**, derived from the [nanoMuse](https://github.com/nano-muse/nanoMuse) architecture (GPL-3.0-or-later).

- **Product:** SWIFT  
- **Creator:** St3rLight  
- **Developers:** Akalali Devs  
- **Contributors:** Bash Group  

## Architecture
- `swift_agent/fences.py`: Streaming & final extraction for `swift-memory`, `swift-hold`, `swift-handoff` protocol fences.
- `swift_agent/agent/`: Core agent loop (`core.py`), context budget & history compaction (`context.py`), and Human-in-the-Loop Takeover Holds (`holds.py`).
- `swift_agent/sentinel/`: Capability grants (`grants.py`), policy risk classification (`policy.py`), secret redaction & gate (`gate.py`), and SQLite-backed audit log (`audit.py`).
- `swift_agent/memory/`: SQLite memory store with word+CJK bigram ranked recall, 25-step undo history, and JSON export/import (`store.py`, `consolidate.py`).
- `swift_agent/hub/`: Device action registry & `/v1/hub` frame builder/dispatcher (`actions.py`, `service.py`).
- `swift_agent/computer/`: UI-TARS smart-resize / 0–1000 norm coordinate mapper (`coords.py`) and hold-aware operator wrapper (`operator.py`).

## Run Tests
```bash
PYTHONPATH=swift-agent python3 -m unittest discover -s swift-agent/tests -v
```
