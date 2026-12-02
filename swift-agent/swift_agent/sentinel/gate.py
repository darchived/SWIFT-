"""Sentinel Gate orchestrator combining policy rules, scoped capability grants, and audit."""

from __future__ import annotations

from dataclasses import dataclass
from enum import Enum
from pathlib import Path

from .audit import AuditStore
from .grants import Grant, GrantStore
from .policy import PolicyRule, RiskLevel, classify_risk, redact_secrets


class SentinelDecision(str, Enum):
    ALLOW = "ALLOW"
    NEED_APPROVAL = "NEED_APPROVAL"
    DENY = "DENY"


@dataclass(frozen=True)
class SentinelVerdict:
    decision: SentinelDecision
    risk: RiskLevel
    reason: str
    matched_grant: Grant | None = None


class SentinelGate:
    def __init__(
        self,
        db_path: str | Path | None = None,
        rules: list[PolicyRule] | None = None,
    ) -> None:
        self.grants = GrantStore()
        self.audit = AuditStore(db_path=db_path)
        self.rules = list(rules or [])

    def evaluate(
        self,
        tool_id: str,
        target: str = "*",
        conversation_id: str = "default",
        explicitly_confirmed: bool = False,
    ) -> SentinelVerdict:
        clean_tool = tool_id.strip().lower()
        clean_target = (target or "*").strip()
        risk = classify_risk(clean_tool, clean_target)

        for rule in self.rules:
            if rule.matches(clean_tool, clean_target):
                if rule.action == "deny":
                    return SentinelVerdict(
                        decision=SentinelDecision.DENY,
                        risk=risk,
                        reason=f"Denied by policy rule matching {rule.tool_pattern}.",
                    )
                if rule.action == "ask" and not explicitly_confirmed:
                    active = self.grants.find_active(clean_tool, clean_target, conversation_id)
                    if active is None:
                        return SentinelVerdict(
                            decision=SentinelDecision.NEED_APPROVAL,
                            risk=risk,
                            reason=f"Rule requires approval for '{clean_tool}' on '{clean_target}'.",
                        )
                    return SentinelVerdict(
                        decision=SentinelDecision.ALLOW,
                        risk=risk,
                        reason="Approved via active capability grant.",
                        matched_grant=active,
                    )

        active_grant = self.grants.find_active(clean_tool, clean_target, conversation_id)
        if risk == RiskLevel.CRITICAL and not explicitly_confirmed:
            if active_grant is None:
                return SentinelVerdict(
                    decision=SentinelDecision.NEED_APPROVAL,
                    risk=risk,
                    reason=f"Critical action '{clean_tool}' targeting '{clean_target}' requires explicit user confirmation.",
                )
            return SentinelVerdict(
                decision=SentinelDecision.ALLOW,
                risk=risk,
                reason="Approved via active capability grant.",
                matched_grant=active_grant,
            )

        return SentinelVerdict(
            decision=SentinelDecision.ALLOW,
            risk=risk,
            reason="Capability grant verified." if active_grant else "Permitted under SWIFT policy.",
            matched_grant=active_grant,
        )

    @staticmethod
    def redact_secrets(raw_text: str) -> tuple[str, int]:
        return redact_secrets(raw_text)
