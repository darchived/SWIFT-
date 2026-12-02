"""Hold-aware ComputerOperator bridging coordinate mapping and desktop automation."""

from __future__ import annotations

from collections.abc import Awaitable, Callable
from dataclasses import dataclass

from ..agent.holds import HoldRegistry
from .coords import Mapping, picture_size


@dataclass(frozen=True)
class ScreenPoint:
    x: int
    y: int


class ComputerOperator:
    def __init__(
        self,
        screen_w: int = 1920,
        screen_h: int = 1080,
        holds: HoldRegistry | None = None,
    ) -> None:
        self.screen_w = screen_w
        self.screen_h = screen_h
        img_w, img_h = picture_size(screen_w, screen_h)
        self.mapping = Mapping(screen_w=screen_w, screen_h=screen_h, image_w=img_w, image_h=img_h)
        self.holds = holds

    async def click_normalized(
        self,
        thread_id: str,
        nx: float,
        ny: float,
        perform: Callable[[ScreenPoint], Awaitable[bool]],
    ) -> tuple[bool, ScreenPoint]:
        if self.holds is not None:
            released = await self.holds.wait_if_held(thread_id, "desktop")
            if not released:
                return False, ScreenPoint(0, 0)
        sx, sy = self.mapping.norm_to_screen(nx, ny)
        pt = ScreenPoint(x=sx, y=sy)
        ok = await perform(pt)
        return ok, pt
