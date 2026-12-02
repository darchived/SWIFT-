"""Risk classification, declarative policy rules, and secret redaction for SWIFT Sentinel."""

from __future__ import annotations

import re
from dataclasses import dataclass
from enum import Enum
from fnmatch import fnmatch


class RiskLevel(str, Enum):
    LOW = "low"
    MEDIUM = "medium"
    HIGH = "high"
    CRITICAL = "critical"


CRITICAL_TOOLS = frozenset({
    "uninstall_app",
    "run_autonomous_ui_task",
    "remote_lock_pc",
    "delete_file",
    "format_disk",
    "factory_reset",
})

HIGH_RISK_TOOLS = frozenset({
    "tap_screen",
    "click_element",
    "type_text",
    "scroll_screen",
    "navigate_system",
    "save_file",
    "run_sandbox_script",
    "run_macro",
    "save_macro",
    "send_file_to_pc",
    "send_pc_command",
    "compose_sms",
    "dial_phone",
    "dismiss_notification",
    "write_clipboard",
    "desktop_click",
    "desktop_type",
    "desktop_hotkey",
    "shell",
    "file.put",
})

MEDIUM_RISK_TOOLS = frozenset({
    "open_app",
    "close_app",
    "take_screenshot",
    "start_screen_recording",
    "capture_photo",
    "record_audio",
    "get_notifications",
    "get_location",
    "get_location_history",
    "read_clipboard",
    "get_clipboard_history",
    "fetch_webpage",
    "scan_wifi_networks",
    "scan_bluetooth_devices",
    "list_directory",
    "desktop_screenshot",
    "desktop_windows",
    "files",
    "file.get",
    "screen",
})

_DANGEROUS_TARGET_KEYWORDS = ("factory reset", "wipe", "format", "rm -rf", "del /s /q")

_SECRET_PATTERNS: list[re.Pattern[str]] = [
    re.compile(r"AIza[0-9A-Za-z\-_]{30,}"),
    re.compile(r"sk-[A-Za-z0-9\-_]{20,}"),
    re.compile(r"ghp_[A-Za-z0-9]{20,}"),
    re.compile(r"github_pat_[A-Za-z0-9_]{20,}"),
    re.compile(r"xox[baprs]-[A-Za-z0-9-]{10,}"),
    re.compile(r"(?i)(bearer\s+)[A-Za-z0-9\-._~+/]+=*"),
]


@dataclass(frozen=True)
class PolicyRule:
    tool_pattern: str
    target_pattern: str = "*"
    action: str = "allow"  # allow | ask | deny

    def matches(self, tool_id: str, target: str) -> bool:
        return fnmatch(tool_id.lower(), self.tool_pattern.lower()) and fnmatch(
            target.lower(), self.target_pattern.lower()
        )


def classify_risk(tool_id: str, target: str = "") -> RiskLevel:
    clean_tool = tool_id.strip().lower()
    clean_target = target.strip().lower()
    if clean_tool in CRITICAL_TOOLS or any(k in clean_target for k in _DANGEROUS_TARGET_KEYWORDS):
        return RiskLevel.CRITICAL
    if clean_tool in HIGH_RISK_TOOLS:
        return RiskLevel.HIGH
    if clean_tool in MEDIUM_RISK_TOOLS:
        return RiskLevel.MEDIUM
    return RiskLevel.LOW


def redact_secrets(raw_text: str) -> tuple[str, int]:
    if not raw_text:
        return raw_text, 0
    out = raw_text
    hits = 0

    def _sub(m: re.Match[str]) -> str:
        nonlocal hits
        hits += 1
        prefix = m.group(1) if m.lastindex and m.group(1) else ""
        return f"{prefix}[REDACTED_SECRET]"

    for pattern in _SECRET_PATTERNS:
        out = pattern.sub(_sub, out)
    return out, hits
