"""SWIFT Memory package (SQLite persistence, word+CJK bigram recall, 25-step undo, JSON portability)."""

from .consolidate import consolidate_memories
from .store import MemoryItem, MemoryStore, tokenize_with_bigrams

__all__ = [
    "MemoryItem",
    "MemoryStore",
    "consolidate_memories",
    "tokenize_with_bigrams",
]
