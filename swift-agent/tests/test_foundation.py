"""Comprehensive unit tests for swift_agent core foundation modules."""

from __future__ import annotations

import asyncio
import tempfile
import unittest
from pathlib import Path

from swift_agent.agent.context import ContextFitter, compact_history_turns, estimate_tokens
from swift_agent.agent.core import SwiftAgentCore
from swift_agent.agent.holds import HoldRegistry
from swift_agent.computer.coords import Mapping, box_centre, from_norm, picture_size, smart_resize
from swift_agent.computer.operator import ComputerOperator
from swift_agent.fences import extract_and_strip, strip_all_fences
from swift_agent.hub.actions import HubActionDispatcher
from swift_agent.hub.service import HubService, build_call_frame, build_hello_frame
from swift_agent.memory.consolidate import consolidate_memories
from swift_agent.memory.store import MemoryStore, tokenize_with_bigrams
from swift_agent.schema import DeviceDescriptor
from swift_agent.sentinel.gate import SentinelDecision, SentinelGate


class TestFencesAndContext(unittest.TestCase):
    def test_extract_and_strip_complete_and_partial_fences(self) -> None:
        raw = (
            "Hello St3rLight, saving your preference now.\n"
            "```swift-memory\n"
            '{"key": "editor", "value": "VS Code", "category": "PREFERENCE"}\n'
            "```\n"
            "```swift-hold\n"
            '{"surface": "browser", "reason": "Complete 2FA login"}\n'
            "```\n"
            "```swift-handoff\n"
            '{"target": "Windows PC", "task": "open_app Chrome"}\n'
            "```"
        )
        res = extract_and_strip(raw)
        self.assertEqual(res.visible_text, "Hello St3rLight, saving your preference now.")
        self.assertEqual(len(res.memory_directives), 1)
        self.assertEqual(res.memory_directives[0].key, "editor")
        self.assertEqual(len(res.hold_directives), 1)
        self.assertEqual(res.hold_directives[0].surface, "browser")
        self.assertEqual(len(res.handoff_directives), 1)

        partial = "Working on it.\n```swift-memory\n{\"key\": \"half"
        self.assertEqual(strip_all_fences(partial), "Working on it.")

    def test_context_compaction_keeps_recent_and_summarizes_older(self) -> None:
        turns = [(f"Question {i}", f"Answer {i}") for i in range(10)]
        compacted = compact_history_turns(turns, max_history_chars=2500, keep_recent_turns=4)
        self.assertIn("[Earlier conversation summary:", compacted)
        self.assertIn("Question 9", compacted)
        self.assertGreater(estimate_tokens(compacted), 0)

        fitter = ContextFitter(max_history_chars=2500, keep_recent_turns=3)
        prompt = fitter.build_prompt_context(turns, memories_block="- [PREFERENCE] theme: dark", system_prompt="Be concise")
        self.assertIn("Be concise", prompt)
        self.assertIn("theme: dark", prompt)


class TestMemoryStore(unittest.TestCase):
    def test_bigram_recall_undo_and_json_roundtrip(self) -> None:
        store = MemoryStore(":memory:", user_id="st3rlight")
        store.remember("editor", "JetBrains Rider", "PREFERENCE")
        store.remember("greeting_jp", "東京の天気を教えて", "HABIT")
        self.assertTrue(store.can_undo())

        tokens = tokenize_with_bigrams("東京天気")
        self.assertIn("東京", tokens)

        ranked = store.recall_ranked("東京")
        self.assertEqual(ranked[0].key, "greeting_jp")

        exported = store.export_json()
        summary = store.undo()
        self.assertIsNotNone(summary)
        self.assertEqual(len(store.list_all()), 1)

        imported = store.import_json(exported)
        self.assertEqual(imported, 2)
        self.assertEqual(len(store.list_all()), 2)

        # Duplicate consolidation
        store._conn.execute(
            "INSERT INTO swift_memories VALUES ('dup1','st3rlight','editor','JetBrains Rider','PREFERENCE',1,1)"
        )
        store._conn.commit()
        removed = consolidate_memories(store)
        self.assertEqual(removed, 1)


class TestSentinelHoldsAndCore(unittest.IsolatedAsyncioTestCase):
    async def test_sentinel_critical_gate_grants_redaction_and_holds(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            db = Path(td) / "swift.sqlite3"
            gate = SentinelGate(db_path=db)
            holds = HoldRegistry()
            mem = MemoryStore(db_path=db)
            core = SwiftAgentCore(memory=mem, sentinel=gate, holds=holds)

            # Critical action without grant should require approval
            ok, msg = await core.execute_tool(
                thread_id="t1",
                tool_id="delete_file",
                target="roblox.exe",
                runner=self._noop_secret_runner,
            )
            self.assertFalse(ok)
            self.assertIn("requires explicit user confirmation", msg)

            # Scoped ONCE grant allows once and consumes grant
            gate.grants.grant("delete_file", "roblox.exe", "t1", scope="once")
            ok2, msg2 = await core.execute_tool(
                thread_id="t1",
                tool_id="delete_file",
                target="roblox.exe",
                runner=self._noop_secret_runner,
            )
            self.assertTrue(ok2)
            self.assertNotIn("sk-live-secret-12345678901234567890", msg2)
            self.assertIn("[REDACTED_SECRET]", msg2)

            verdict_after = gate.evaluate("delete_file", "roblox.exe", "t1")
            self.assertEqual(verdict_after.decision, SentinelDecision.NEED_APPROVAL)

            # Hold takeover & resume
            hold = holds.open_hold(thread="t1", surface="desktop", by="user", reason="User solving captcha")
            self.assertTrue(holds.is_held("t1", "desktop"))

            async def release_soon() -> None:
                await asyncio.sleep(0.05)
                holds.release(hold.id)

            asyncio.create_task(release_soon())
            released = await holds.wait_if_held("t1", "desktop", timeout_s=2.0)
            self.assertTrue(released)
            self.assertFalse(holds.is_held("t1", "desktop"))

            # Audit persisted
            self.assertGreaterEqual(len(gate.audit.recent(10)), 2)

    async def _noop_secret_runner(self) -> str:
        return "Completed with token sk-live-secret-12345678901234567890 cleanly."

    async def test_computer_coords_and_hub_service(self) -> None:
        w, h = smart_resize(1080, 1920)
        self.assertEqual(w % 28, 0)
        self.assertEqual(h % 28, 0)
        pw, ph = picture_size(3840, 2160)
        self.assertLessEqual(pw * ph, 2_100_000)
        self.assertEqual(box_centre([100, 200, 300, 400]), (200.0, 300.0))
        px, py = from_norm(500, 500, 1000, 1000)
        self.assertEqual((px, py), (500.0, 500.0))

        holds = HoldRegistry()
        op = ComputerOperator(1920, 1080, holds=holds)
        ok, pt = await op.click_normalized("t2", 500, 500, lambda p: self._return_true(p.x > 0))
        self.assertTrue(ok)
        self.assertEqual((pt.x, pt.y), (960, 540))

        with tempfile.TemporaryDirectory() as td:
            sample = Path(td) / "hello.txt"
            sample.write_text("Bearer supersecrettoken123456", encoding="utf-8")
            gate = SentinelGate()
            dispatcher = HubActionDispatcher(gate, workspace_root=td)
            dev = DeviceDescriptor(id="dev-1", name="SWIFT Agent", kind="agent", os="Linux")
            service = HubService(dev, dispatcher)
            self.assertEqual(build_hello_frame(dev)["type"], "hello")
            call = build_call_frame("dev-1", "file.get", {"path": "hello.txt"})
            res = await service.handle_frame(call)
            assert res is not None
            self.assertTrue(res["ok"])
            self.assertIn("[REDACTED_SECRET]", res["body"]["content"])

    async def _return_true(self, flag: bool) -> bool:
        return flag


if __name__ == "__main__":
    unittest.main()
