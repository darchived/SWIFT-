# Third-Party Notices & Attributions

SWIFT is licensed under the **GNU General Public License v3.0 or later (GPL-3.0-or-later)** (see `LICENSE`) and integrates open-source foundations and libraries listed below.

## Core Architectural Foundation

- **nanoMuse** (`https://github.com/nano-muse/nanoMuse`) — **GPL-3.0-or-later**
  - Used for the unified cross-ecosystem architecture: Sentinel capability grants & secret redaction, Human-in-the-Loop Takeover Holds, structured markdown fence directives, memory bigram recall & undo history, vision coordinate mapping, and the `/v1/hub` multi-device WebSocket relay contract.
- **OpenMinis** (`https://github.com/OpenMinis/OpenMinis`) — **GPL-3.0**
  - Upstream open-source agent runtime heritage within nanoMuse.
- **Mika** (`wangzan101`) — **Apache License 2.0**
  - Architectural concepts for non-intrusive floating hold/overlay boundaries.
- **Remodex** (`Emanuele Di Pietro`) — **Apache License 2.0**
  - Structured patch/audit inspection inspiration via nanoMuse.
- **UI-TARS-desktop** (`https://github.com/bytedance/UI-TARS-desktop`, Copyright 2025 Bytedance, Inc.) — **Apache License 2.0**
  - `smart_resize` (`smartResizeForV15`), `from_norm`, and `box_centre` (`parseBoxToScreenCoords`) algorithms in `swift-agent/swift_agent/computer/coords.py`.

## Android Dependencies (`app/`)

- **AndroidX / Jetpack Compose / Material 3 / Navigation / Security-Crypto / Room / Credentials** — **Apache License 2.0**
- **OkHttp** (`com.squareup.okhttp3:okhttp`) — **Apache License 2.0**
- **Firebase Android SDKs (Auth, Firestore, AI Logic)** — **Apache License 2.0**
- **Coil** (`io.coil-kt:coil-compose`) — **Apache License 2.0**
- **kotlinx-coroutines / kotlinx-serialization** — **Apache License 2.0**
- **Robolectric & JUnit4 (test-only)** — **MIT / EPL-1.0**

## Web Console Dependencies (`swift-web/`)

- **React & React DOM** — **MIT**
- **Vite & `@vitejs/plugin-react`** — **MIT**
- **TypeScript** — **Apache License 2.0**

## Windows Companion (`windows-companion/`)

- **.NET 8 / WPF (`net8.0-windows`)** — **MIT**
