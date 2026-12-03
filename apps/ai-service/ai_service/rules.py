"""L1: deterministic pattern rules loaded from data/rules.yaml.

Rules only add evidence. A text that matches nothing is not declared safe by this layer.
"""
from __future__ import annotations

import re
from dataclasses import dataclass
from pathlib import Path

import yaml

DEFAULT_RULES = Path(__file__).parent / "data" / "rules.yaml"

# A warning such as "khong chia se ma OTP" or "khong cai ung dung la" looks like a request. For rules
# of kind "action" a negation right before the match, or inside it, cancels the match.
_NEGATION_BEFORE = re.compile(r"(khong|dung|chua bao gio|khong bao gio|tuyet doi khong)\s+(duoc\s+|nen\s+|hay\s+|bao gio\s+)?$")
_NEGATION_INSIDE = re.compile(r"\b(khong|dung|chua bao gio)\b")
# Warnings phrased as "no one will ever ask ...": a strong negation earlier in the same sentence.
_NEGATION_WIDE = re.compile(r"\b(khong ai|khong bao gio|khong ben nao|khong to chuc nao|khong co quyen)\b")
_SENTENCE_END = re.compile(r"[.!?;:\n]")

# kind -> used by the fusion layer to tell "asks for something" from "applies pressure".
ACTION, PRESSURE, BAIT = "action", "pressure", "bait"


@dataclass(frozen=True)
class RuleHit:
    code: str
    kind: str


@dataclass(frozen=True)
class _Rule:
    code: str
    kind: str
    patterns: tuple[re.Pattern[str], ...]
    raw_patterns: tuple[re.Pattern[str], ...]
    unless_before: re.Pattern[str] | None


class RuleEngine:
    def __init__(self, path: Path = DEFAULT_RULES) -> None:
        with open(path, encoding="utf-8") as handle:
            raw = yaml.safe_load(handle)
        self._rules = tuple(
            _Rule(
                code=item["code"],
                kind=item["kind"],
                patterns=tuple(re.compile(p) for p in item["patterns"]),
                raw_patterns=tuple(re.compile(p) for p in item.get("raw_patterns", ())),
                unless_before=re.compile(item["unless_before"]) if item.get("unless_before") else (
                    _NEGATION_BEFORE if item["kind"] == ACTION else None),
            )
            for item in raw["rules"]
        )

    @property
    def codes(self) -> list[str]:
        return [rule.code for rule in self._rules]

    def match(self, plain: str, raw: str | None = None) -> list[RuleHit]:
        """Rule hits for one normalized line (see text.normalize).

        `raw` is the same line lower-cased with its diacritics; only raw_patterns read it.
        """
        hits: list[RuleHit] = []
        for rule in self._rules:
            if self._matches(rule, rule.patterns, plain) or (raw and self._matches(rule, rule.raw_patterns, raw)):
                hits.append(RuleHit(rule.code, rule.kind))
        return hits

    @staticmethod
    def _matches(rule: _Rule, patterns: tuple[re.Pattern[str], ...], text: str) -> bool:
        for pattern in patterns:
            for found in pattern.finditer(text):
                before = text[max(0, found.start() - 30):found.start()]
                if rule.unless_before and rule.unless_before.search(before):
                    continue
                if rule.kind == ACTION:
                    if _NEGATION_INSIDE.search(found.group(0)):
                        continue
                    sentence = text[max(0, found.start() - 80):found.start()]
                    last_break = max((m.end() for m in _SENTENCE_END.finditer(sentence)), default=0)
                    if _NEGATION_WIDE.search(sentence[last_break:]):
                        continue
                return True
        return False
