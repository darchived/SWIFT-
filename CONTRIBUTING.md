# Contributing to SWIFT

We welcome contributions from the community! SWIFT is maintained by **St3rLight**, **Akalali Devs**, and **Bash Group** under **GPL-3.0-or-later**.

## Core Contribution Rules

1. **Preserve Original SWIFT Visual Identity:** Changes to Android (`app/`) or Windows (`windows-companion/`) UI must preserve SWIFT's dark-glass color system (`#0C0D0F` / `#16171B` / `#38BDF8`), bottom navigation, drawer styling, and floating assistant layout.
2. **Single Coherent Agent Core:** Route new AI capabilities, fences, holds, memory updates, and tool invocations through the shared `core/foundation/` (Android), `Services/` (Windows), and `swift_agent` (Python) layers rather than introducing parallel pipelines.
3. **Never Commit Secrets:** Never add API keys, keystores, `.env` files, or Firebase service credentials to commits. Always update `.env.example` with empty placeholders.
4. **Tests Required:** Verify your changes before opening a pull request:
   - Android: `gradle :app:testDebugUnitTest`
   - Agent Runtime: `PYTHONPATH=swift-agent python3 -m unittest discover -s swift-agent/tests -v`
   - Hub Relay: `PYTHONPATH=swift-relay python3 -m unittest discover -s swift-relay/tests -v`
   - Web Console: `npm --prefix swift-web test && npm --prefix swift-web run build`

## Licensing

By submitting a pull request, you agree that your contributions are licensed under the **GNU General Public License v3.0 or later (`GPL-3.0-or-later`)** matching `LICENSE`.
