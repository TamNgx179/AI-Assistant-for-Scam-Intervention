"""Victim state: signs of fear, confusion, coercion and hurried compliance in the protected user's
own words. Used in two places:

- Converse: the user's answers to verification questions (the RPC exists to read them).
- AnalyzeConversation: the protected member's own chat lines, ONLY when AI_USE_SELF_LINES=true.
  docs/ai-service-handoff.md asks the AI not to infer risk from the protected member's words, so this
  is off by default and needs the platform team's agreement.

Victim signals never raise risk on their own. A frightened person is not a scam; the fusion layer
counts them only when the other side also shows scam evidence (see fusion.VICTIM_GATE).

The categories come from the rules in data/victim.yaml. A sentiment model was tried here and removed:
polarity cannot tell fear from anger or confusion from calm, and it changed no decision.
"""
from __future__ import annotations

from dataclasses import dataclass, field
from pathlib import Path

from .rules import RuleEngine
from .text import normalize

VICTIM_RULES = Path(__file__).parent / "data" / "victim.yaml"
CODES = ("VICTIM_FEAR", "VICTIM_CONFUSION", "VICTIM_COERCED", "VICTIM_COMPLIANCE", "VICTIM_DISCLOSURE", "VICTIM_DOUBT")


@dataclass
class VictimState:
    codes: set[str] = field(default_factory=set)
    lines: int = 0

    def has(self, *codes: str) -> bool:
        return any(c in self.codes for c in codes)


class VictimReader:
    def __init__(self, path: Path = VICTIM_RULES) -> None:
        self._engine = RuleEngine(path)

    def read(self, texts: list[str]) -> VictimState:
        texts = [t for t in texts if t and t.strip()]
        state = VictimState(lines=len(texts))
        normalized = [normalize(t) for t in texts]
        for n in normalized:
            state.codes |= {h.code for h in self._engine.match(n.plain, n.original.lower())}
        return state
