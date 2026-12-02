# Security Policy

## Reporting a Vulnerability

If you discover a security issue in SWIFT (Android, Windows Companion, `swift-agent`, `swift-relay`, or `swift-web`), please report it privately to the maintainers (**St3rLight / Akalali Devs / Bash Group**) before public disclosure.

## Built-In Security Guarantees

- **Zero Relay Execution:** `swift-relay` validates pairing tokens (stored as SHA-256 hashes) and forwards WebSocket `/v1/hub` frames only; it never executes OS tools or shell commands.
- **Sentinel Scoped Capability Grants:** Critical actions (`uninstall_app`, `delete_file`, `remote_lock_pc`, `run_autonomous_ui_task`) require explicit confirmation and issue single-use (`ONCE`) or time-bounded (`SESSION`, `TIMED_15M`) grants bound to `(tool, target, conversation)`.
- **Automatic Secret Redaction:** API keys, bearer tokens, and OAuth strings are scrubbed before audit logging and UI display across all platforms.
- **Web Caller-Only Isolation:** Web Console connections (`kind = "web"`) can inspect devices and dispatch permitted calls, and are blocked by the relay from being remote-controlled targets.
