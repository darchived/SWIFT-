# SWIFT — Cross-Device AI Assistant Ecosystem (v3.4.0)

<p align="left">
  <img src="app/src/main/res/drawable/swift_logo.png" alt="SWIFT Logo" width="84" />
</p>

**SWIFT** is a unified, open-source cross-device AI assistant built on the [nanoMuse](https://github.com/nano-muse/nanoMuse) architectural foundation while preserving SWIFT's original dark-glass Material 3 Android interface, mobile-matched Windows Desktop Companion, and cohesive brand identity.

- **Product:** SWIFT
- **Creator:** St3rLight
- **Developers:** Akalali Devs
- **Contributors:** Bash Group
- **License:** GNU GPL v3.0 or later (`GPL-3.0-or-later`)

---

## Ecosystem Architecture

| Component | Path | Stack | Role |
|---|---|---|---|
| **SWIFT Android** | `app/` | Kotlin · Jetpack Compose · M3 | Primary mobile assistant, Floating HUD, Accessibility automation, Sentinel Gate, Hold Coordinator, Memory & Hub client |
| **SWIFT Windows Companion** | `windows-companion/` | C# · .NET 8 WPF | Mobile-matched PC companion, Win32 `SendInput` & DPI screenshot operator, Windows Sentinel Gate, Hub client |
| **SWIFT Agent Runtime** | `swift-agent/` | Python 3.11+ · SQLite | Standalone agent core (`SentinelGate`, `HoldRegistry`, `MemoryStore`, `ContextFitter`, `ComputerOperator`, `HubService`) |
| **SWIFT Hub Relay** | `swift-relay/` | Python 3.11+ · WebSocket `/v1/hub` | Zero-execution multi-device router for `hello`, `welcome`, `devices`, `call`, `result`, and pairing tokens |
| **SWIFT Web Console** | `swift-web/` | React · TypeScript · Vite | Browser fleet manager, live Hold Takeover/Resume banner, JSON memory view, and Sentinel audit viewer |

See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) for the complete protocol specification.

---

## Key Capabilities (v3.4.0)

1. **Sentinel Capability Gate & Secret Redaction** (`SwiftSentinelGate`, `WindowsSentinelGate`, `swift_agent.sentinel`): Classifies actions (`LOW` / `MEDIUM` / `HIGH` / `CRITICAL`), binds approvals to `(tool, target, conversation, lifetime)`, scrubs tokens/keys before display or logging, and records a filterable Security Audit trail.
2. **Human-in-the-Loop Takeover Holds** (`SwiftHoldCoordinator`, `HoldRegistry`): Pauses phone or desktop UI automation instantaneously on agent handoff (`swift-hold`) or user takeover, resuming cleanly with a single tap.
3. **Ranked Memory & 25-Step Undo** (`SwiftMemoryManager`, `MemoryStore`): Word + CJK bigram relevance ranking, 25-step undo rollback, and portable JSON export/import.
4. **Cross-Device `/v1/hub` Protocol**: Outbound WebSocket connections from Android, Windows, `swift-agent`, and `swift-web` through `swift-relay` alongside existing Google-account Firestore & LAN Bridge pairing.

---

## Quick Verification & Build Commands

### 1. Android APK & Tests
```bash
gradle :app:testDebugUnitTest --tests "com.example.SwiftFoundationMigrationTest"
gradle :app:assembleDebug
```

### 2. SWIFT Agent Runtime (`swift-agent`)
```bash
PYTHONPATH=swift-agent python3 -m unittest discover -s swift-agent/tests -v
```

### 3. SWIFT Hub Relay (`swift-relay`)
```bash
PYTHONPATH=swift-relay python3 -m unittest discover -s swift-relay/tests -v
# Start local loopback relay:
PYTHONPATH=swift-relay python3 -m swift_relay.server --host 127.0.0.1 --port 8765 --dev-open
```

### 4. SWIFT Web Console (`swift-web`)
```bash
npm --prefix swift-web install
npm --prefix swift-web test
npm --prefix swift-web run build
```

### 5. SWIFT Windows Companion (`windows-companion` — Windows 10/11 with .NET 8 SDK)
```powershell
cd windows-companion
.\build-and-publish.ps1
```

---

## Automated GitHub Actions Build & Releases

Pushing or transferring this repository to GitHub automatically triggers `.github/workflows/swift-build-release.yml`:

- **On every push / PR (`main`, `master`) or manual run:**
  - Runs `swift-agent`, `swift-relay`, `swift-web`, and Android Robolectric unit tests.
  - Builds **`SWIFT-<version>.apk`** (`app-debug.apk`, plus optional signed release APK when `RELEASE_KEYSTORE_BASE64`, `RELEASE_STORE_PASSWORD`, and `RELEASE_KEY_PASSWORD` secrets are configured).
  - Packages clean **`SWIFT-<version>-Source-Code.zip`**, **`SWIFT-<version>-OpenSource-Ecosystem.zip`**, **`SWIFT-<version>-Windows-Companion-Source.zip`**, and **`SWIFT-<version>-Web-Console-dist.zip`**.
  - Compiles **`SWIFT-<version>-Windows-Companion-win-x64.zip`** (`SwiftCompanion.exe`) on `windows-latest`.
- **On version tag push (e.g., `git tag v3.4.0 && git push origin v3.4.0`):**
  - Automatically creates a **GitHub Release** and attaches the APK, Source Code ZIPs, Web Console bundle, and Windows `.exe` package.

