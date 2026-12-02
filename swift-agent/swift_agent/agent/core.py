"""Core SWIFT agent turn orchestration tying Fences, Context, Memory, Sentinel, Holds, and Hub together."""

from __future__ import annotations

from collections.abc import Awaitable, Callable
from dataclasses import dataclass, field
from typing import Any

from ..fences import extract_and_strip
from ..memory.store import MemoryStore
from ..sentinel.gate import SentinelDecision, SentinelGate
from .context import ContextFitter
from .holds import HoldRegistry


@dataclass
class AgentTurnResult:
    visible_text: str
    memories_saved: int = 0
    holds_opened: int = 0
    handoffs_queued: list[dict[str, str]] = field(default_factory=list)


class SwiftAgentCore:
    """Single coherent SWIFT foundation runtime coordinator."""

    def __init__(
        self,
        memory: MemoryStore,
        sentinel: SentinelGate,
        holds: HoldRegistry,
        context_fitter: ContextFitter | None = None,
    ) -> None:
        self.memory = memory
        self.sentinel = sentinel
        self.holds = holds
        self.context_fitter = context_fitter or ContextFitter()
        self.turns: dict[str, list[tuple[str, str]]] = {}

    def build_prompt(self, thread_id: str, user_text: str, system_prompt: str = "") -> str:
        history = self.turns.get(thread_id, [])
        mem_block = self.memory.format_for_prompt(query_hint=user_text)
        base = self.context_fitter.build_prompt_context(
            turns=history,
            memories_block=mem_block,
            system_prompt=system_prompt,
        )
        return f"{base}\n\nUser: {user_text}".strip()

    def process_model_output(self, thread_id: str, user_text: str, raw_model_text: str) -> AgentTurnResult:
        extracted = extract_and_strip(raw_model_text)
        saved = 0
        for mem in extracted.memory_directives:
            self.memory.remember(mem.key, mem.value, mem.category)
            saved += 1

        opened_holds = 0
        for h in extracted.hold_directives:
            self.holds.open_hold(thread=thread_id, surface=h.surface, by="agent", reason=h.reason)
            opened_holds += 1

        queued_handoffs = [
            {"target": f.target, "task": f.task} for f in extracted.handoff_directives
        ]

        visible = extracted.visible_text or raw_model_text.strip()
        history = self.turns.setdefault(thread_id, [])
        history.append((user_text, visible))
        if len(history) > 20:
            del history[:-20]

        return AgentTurnResult(
            visible_text=visible,
            memories_saved=saved,
            holds_opened=opened_holds,
            handoffs_queued=queued_handoffs,
        )

    async def execute_tool(
        self,
        thread_id: str,
        tool_id: str,
        target: str,
        runner: Callable[[], Awaitable[str]],
        explicitly_confirmed: bool = False,
        surface: str | None = None,
    ) -> tuple[bool, str]:
        if surface:
            released = await self.holds.wait_if_held(thread_id, surface)
            if not released:
                return False, f"Timed out waiting for user Hold release on {surface}."

        verdict = self.sentinel.evaluate(
            tool_id=tool_id,
            target=target,
            conversation_id=thread_id,
            explicitly_confirmed=explicitly_confirmed,
        )
        if verdict.decision != SentinelDecision.ALLOW:
            self.sentinel.audit.record(
                tool_id=tool_id,
                target=target,
                risk=verdict.risk.value,
                decision=verdict.decision.value,
                outcome=verdict.reason,
            )
            return False, verdict.reason

        raw_result = await runner()
        redacted, secret_hits = self.sentinel.redact_secrets(raw_result)
        self.sentinel.grants.consume_if_once(verdict.matched_grant)
        self.sentinel.audit.record(
            tool_id=tool_id,
            target=target,
            risk=verdict.risk.value,
            decision=SentinelDecision.ALLOW.value,
            outcome=redacted,
            redacted_secret_count=secret_hits,
        )
        return True, redacted
