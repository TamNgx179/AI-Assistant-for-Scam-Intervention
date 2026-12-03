"""Behaviour features from the transfer session. Numbers and event types only, never typed text.

`call_active` only says a call was observed. It is not proof of fraud and its absence is not proof
of safety (docs/ai-service-handoff.md, Part17), so it is a weighted signal, never a verdict alone.
"""
from __future__ import annotations

from collections.abc import Iterable
from dataclasses import dataclass, field

FAST_CONFIRM_MS = 6_000
BACKGROUND_CONFIRM_WINDOW_MS = 30_000


@dataclass
class Behaviour:
    features: dict[str, float] = field(default_factory=dict)
    codes: set[str] = field(default_factory=set)       # reason codes for the platform
    signals: list[str] = field(default_factory=list)   # pressure_signals for ScoreSession


def _mark(b: Behaviour, feature: str, code: str, signal: str | None = None) -> None:
    b.features[feature] = 1.0
    b.codes.add(code)
    if signal:
        b.signals.append(signal)


def _context(b: Behaviour, is_new_payee: bool | None, amount_vs_baseline: float | None) -> None:
    if is_new_payee:
        _mark(b, "new_payee", "NEW_PAYEE")
    if amount_vs_baseline is not None and amount_vs_baseline > 3:
        _mark(b, "amount_high", "AMOUNT_ABOVE_BASELINE", "amount_above_baseline")
        if amount_vs_baseline > 10:
            b.features["amount_very_high"] = 1.0


def from_events(events: Iterable, is_new_payee: bool | None, amount_vs_baseline: float | None) -> Behaviour:
    """ScoreSession: `events` are SessionEvent messages (type, at_ms)."""
    b = Behaviour()
    ordered = sorted(events, key=lambda e: e.at_ms)
    counts: dict[str, int] = {}
    for event in ordered:
        counts[event.type] = counts.get(event.type, 0) + 1

    if counts.get("call_active"):
        _mark(b, "call_active", "CALL_ACTIVE", "call_active")
    if counts.get("field_paste"):
        _mark(b, "field_paste", "ACCOUNT_PASTED", "field_paste")
    if counts.get("app_background"):
        b.codes.add("APP_BACKGROUNDED")
        b.signals.append("app_background")
    backgrounds = [e.at_ms for e in ordered if e.type == "app_background"]
    confirms = [e.at_ms for e in ordered if e.type == "confirm_tap"]
    if any(0 <= t - bg <= BACKGROUND_CONFIRM_WINDOW_MS for t in confirms for bg in backgrounds):
        _mark(b, "bg_then_confirm", "BACKGROUND_THEN_CONFIRM", "background_then_confirm")
    if confirms and confirms[0] < FAST_CONFIRM_MS:
        _mark(b, "fast_confirm", "FAST_CONFIRM", "fast_confirm")
    if len(confirms) >= 3:
        _mark(b, "repeated_confirm", "REPEATED_CONFIRM", "repeated_confirm")
    if counts.get("amount_edit", 0) >= 3 or counts.get("payee_change", 0) >= 2:
        b.codes.add("FREQUENT_EDITS")
        b.features["frequent_edits"] = 1.0
        b.signals.append("frequent_edits")
    _context(b, is_new_payee, amount_vs_baseline)
    return b


def from_assess(
    *, time_to_confirm_ms: int, account_pasted: bool, background_count: int, confirm_tap_count: int,
    is_new_payee: bool | None, amount_vs_baseline: float | None,
) -> Behaviour:
    """Assess: the platform has already summarised the session into four numbers."""
    b = Behaviour()
    if account_pasted:
        _mark(b, "field_paste", "ACCOUNT_PASTED")
    if background_count >= 1:
        b.codes.add("APP_BACKGROUNDED")
        if time_to_confirm_ms and time_to_confirm_ms <= BACKGROUND_CONFIRM_WINDOW_MS * 2:
            b.features["bg_then_confirm"] = 1.0
    if 0 < time_to_confirm_ms < FAST_CONFIRM_MS:
        _mark(b, "fast_confirm", "FAST_CONFIRM")
    if confirm_tap_count >= 3:
        _mark(b, "repeated_confirm", "REPEATED_CONFIRM")
    _context(b, is_new_payee, amount_vs_baseline)
    return b
