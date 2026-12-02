"""Memory consolidation helper: deduplicates overlapping entries cleanly."""

from __future__ import annotations

from .store import MemoryItem, MemoryStore


def consolidate_memories(store: MemoryStore) -> int:
    """Deduplicate identical normalized (category, key) items, returning removed count."""
    items = store.list_all()
    seen: dict[tuple[str, str], MemoryItem] = {}
    duplicates: list[str] = []
    for item in items:
        sig = (item.category.lower(), item.key.strip().lower())
        if sig in seen:
            duplicates.append(item.id)
        else:
            seen[sig] = item

    if not duplicates:
        return 0
    store._push_undo("consolidate", f"Before consolidating {len(duplicates)} duplicates", store._snapshot())
    for dup_id in duplicates:
        store._conn.execute("DELETE FROM swift_memories WHERE id = ?", (dup_id,))
    store._conn.commit()
    return len(duplicates)
