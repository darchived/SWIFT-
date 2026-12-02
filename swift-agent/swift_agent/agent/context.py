"""Context window budgeting and turn compaction (derived from nanoMuse context.py)."""

from __future__ import annotations

from dataclasses import dataclass


def estimate_tokens(text: str) -> int:
    return max(1, len(text) // 4) if text else 0


def compact_history_turns(
    turns: list[tuple[str, str]],
    max_history_chars: int = 6000,
    keep_recent_turns: int = 6,
) -> str:
    if not turns:
        return ""
    recent = turns[-keep_recent_turns:]
    older = turns[:-keep_recent_turns] if len(turns) > keep_recent_turns else []

    parts: list[str] = []
    if older:
        snippets = [
            f"User asked '{u[:48]}' -> SWIFT: '{a[:64]}'"
            for u, a in older[-6:]
        ]
        summary_body = " | ".join(snippets)[: max_history_chars // 3]
        parts.append(f"[Earlier conversation summary: {summary_body}]")

    total = sum(len(p) for p in parts)
    for user_msg, assistant_msg in recent:
        block = f"User: {user_msg[:800]}\nSWIFT: {assistant_msg[:1200]}"
        if total + len(block) + 1 > max_history_chars and parts:
            break
        parts.append(block)
        total += len(block) + 1

    return "\n".join(parts).strip()


@dataclass
class ContextFitter:
    max_history_chars: int = 6000
    keep_recent_turns: int = 6

    def build_prompt_context(
        self,
        turns: list[tuple[str, str]],
        memories_block: str = "",
        system_prompt: str = "",
    ) -> str:
        budget = max(1200, self.max_history_chars - len(memories_block))
        history_block = compact_history_turns(
            turns=turns,
            max_history_chars=budget,
            keep_recent_turns=self.keep_recent_turns,
        )
        sections = [s for s in (system_prompt.strip(), memories_block.strip(), history_block) if s]
        return "\n\n".join(sections)
