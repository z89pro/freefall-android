"""Targeted tests for first-class "android" platform support."""

import asyncio
import json
from pathlib import Path

import pytest
from brain_host import as_brain_host
from jsonschema import Draft202012Validator

from freefall import platforms
from freefall.brain.loop import GLOBAL_COMBOS, global_shortcut
from freefall.brain.prompt import DRAW_SECTION, system_prompt
from freefall.commands import Command, parse_line
from freefall.config import Config
from freefall.safety.gate import SafetyGate
from freefall.server.dispatch import MissingKey, WireGate
from freefall.server.session import Session, slow_local_hint

SPEC = json.loads((Path(__file__).resolve().parents[1] / "protocol" / "freefall-protocol.v1.json").read_text("utf-8"))
VALIDATOR = Draft202012Validator(SPEC)


def test_protocol_spec_accepts_android_platform():
    assert "android" in SPEC["$defs"]["SessionCreate"]["properties"]["platform"]["enum"]
    env = {
        "type": "session.create",
        "data": {
            "client": "freefall-android/0.1",
            "mode": "dry-run",
            "modes": ["dry-run", "background", "drive", "guide"],
            "platform": "android",
            "capabilities": ["ax.query", "ax.elements"],
        },
    }
    assert not list(VALIDATOR.iter_errors(env))


def test_platforms_includes_android():
    assert "android" in platforms.PLATFORMS
    assert platforms.PLATFORM_NAMES["android"] == "Android"
    assert platforms.resolve_platform("android") == "android"


def test_android_prompt_uses_touch_and_accessibility_actions():
    prompt = system_prompt(platform="android")
    assert "Android device" in prompt
    for expected in ("tap", "scroll", "back", "home", "app_switch", "type", "press #N"):
        assert expected in prompt, expected
    for desktop in ("cmd+l", "cmd+t", "cmd+space", "ctrl+l", "ctrl+t", "menu bar", "macOS", "Windows", "Linux"):
        assert desktop not in prompt, desktop
    assert DRAW_SECTION in prompt
    assert DRAW_SECTION not in system_prompt(platform="android", draw=False)
    assert "0-1000 grid" in system_prompt("norm1000", platform="android")

    guide = system_prompt(platform="android", guide=True)
    assert "their Mac" not in guide
    assert "Android" in guide


def test_android_global_shortcuts_and_background_refusal():
    from freefall.act.events import HeldState, plan_events
    from freefall.act.keys import ANDROID_KEYS, KEY_CODES
    from freefall.act.mapping import Mapping

    assert ANDROID_KEYS == frozenset({"back", "app_switch"})
    assert not (ANDROID_KEYS & set(KEY_CODES))
    assert "android" in GLOBAL_COMBOS
    for combo in ("cmd+space", "cmd+tab", "alt+tab", "win"):
        assert global_shortcut(parse_line(f"press {combo}", width=100, height=100), "android"), combo
    mapping = Mapping(100, 100, 0.0, 0.0, 100.0, 100.0, 0)
    for nav in ("home", "enter", "escape", "backspace", "back", "app_switch"):
        cmd = parse_line(f"press {nav}", width=100, height=100)
        assert isinstance(cmd, Command), nav
        assert not global_shortcut(cmd, "android"), nav
        evs = plan_events(cmd, mapping, HeldState())
        assert len(evs) == 2 and evs[0].kind == "key_down" and evs[1].kind == "key_up"
        if nav in ANDROID_KEYS:
            assert evs[0].keycode is None
            assert evs[0].describe() == f"key_down({nav}=none)"
    with pytest.raises(KeyError):
        plan_events(Command("hold", {"key": "nope"}, raw="hold nope"), mapping, HeldState())


def test_android_session_create_and_gate(monkeypatch):
    as_brain_host(monkeypatch, "linux")

    async def run():
        s = Session(Config(provider="fake", decider="fake"))
        try:
            await s.create({"mode": "dry-run", "modes": ["dry-run"], "platform": "android"})
            return s.platform, s.brain().cfg.platform, WireGate(s, None).platform
        finally:
            s.tasks.close()

    assert asyncio.run(run()) == ("android", "android", "android")
    assert SafetyGate(platform="android").platform == "android"


def test_android_missing_key_and_slow_local_hint(monkeypatch):
    monkeypatch.delenv("FREEFALL_APP_KEYS", raising=False)
    err = MissingKey("openrouter", "OPENROUTER_API_KEY", platform="android")
    msg = str(err)
    assert msg.startswith("No key for OpenRouter.")
    assert "OPENROUTER_API_KEY" in msg
    assert "brain" in msg

    local_cfg = Config(provider="ollama:qwen", decider="local")
    hint = slow_local_hint(local_cfg, "android")
    assert "Android" in hint
    assert "Max frame width" in hint


@pytest.mark.parametrize("bad", ["ios", "amiga"])
def test_unknown_platform_still_rejected(bad):
    with pytest.raises(ValueError):
        platforms.resolve_platform(bad)
