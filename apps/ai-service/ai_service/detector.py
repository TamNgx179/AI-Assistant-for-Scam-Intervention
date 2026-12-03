"""The detection pipeline: runs L1 (rules, links), L2 (TF-IDF), L3 (tactic model), optional L4 (LLM tagger),
behaviour and victim-state scoring, then fuses them. No gRPC in here."""
from __future__ import annotations

import logging
from collections.abc import Iterable, Sequence
from concurrent.futures import ThreadPoolExecutor, TimeoutError as FutureTimeout
from dataclasses import dataclass

from . import behaviour as behaviour_mod
from .config import Settings
from .fast_model import FastModel
from .fusion import HIGH, LOW, T_HIGH, T_HIGH_TACTICS, T_MEDIUM, T_MEDIUM_TACTICS, Decision, LineSignals, fuse as _fuse, scaled_weights
from .llm_tagger import LlmTagger, evidence
from .questions import first_question
from .rules import RuleEngine
from .tactics import TacticModel
from .text import normalize
from .urls import BlockList, UrlChecker
from .victim import VictimReader, VictimState

log = logging.getLogger(__name__)

MAX_LINE_CHARS = 600
MAX_CHAT_LINES = 20
# AnalyzeConversation asks the LLM tagger only when the fused probability lies in this band.
LLM_BAND = (0.10, 0.80)


@dataclass
class Verdict:
    level: str
    reasons: list[str]
    interrupt: bool
    question: str | None
    signals: list[str]
    probability: float


class Detector:
    def __init__(self, settings: Settings, engine: RuleEngine, urls: UrlChecker,
                 fast: FastModel | None, *, tagger: LlmTagger | None = None,
                 tactic_model: TacticModel | None = None) -> None:
        self.settings = settings
        self.engine = engine
        self.urls = urls
        self.fast = fast
        self.tagger = tagger
        self.tactic_model = tactic_model
        self._weights = scaled_weights(settings.tactic_weight_scale)
        # The tactic model shifts every score up, so it comes with its own thresholds (fusion.py).
        self._thresholds = (T_MEDIUM_TACTICS, T_HIGH_TACTICS) if tactic_model is not None else (T_MEDIUM, T_HIGH)
        # Rules on the protected user's own words (victim.py).
        self.victims = VictimReader()
        # One thread for L3 so a slow model can be abandoned (see _bounded) without blocking the request.
        self._l3_pool = ThreadPoolExecutor(max_workers=1, thread_name_prefix="l3")

    @staticmethod
    def build(settings: Settings) -> "Detector":
        fast = FastModel.load(settings.model_dir) if settings.enable_fast_model else None
        return Detector(
            settings, RuleEngine(), UrlChecker(BlockList.load(settings.model_dir)), fast,
            tagger=LlmTagger.from_settings(settings),
            tactic_model=TacticModel.load(settings.model_dir) if settings.enable_tactic_model else None,
        )

    def fuse(self, *args, **kwargs) -> Decision:
        t_medium, t_high = self._thresholds
        return _fuse(*args, weights=self._weights, t_medium=t_medium, t_high=t_high, **kwargs)

    # ------------------------------------------------------------ layers

    def _signals(self, texts: Sequence[str], at_ms: Sequence[int]) -> list[LineSignals]:
        normalized = [normalize(t[:MAX_LINE_CHARS]) for t in texts]
        p_fast = self.fast.predict([n.plain for n in normalized], [n.original for n in normalized]) if self.fast else [None] * len(normalized)
        lines: list[LineSignals] = []
        for n, p, at in zip(normalized, p_fast, at_ms):
            hits = {h.code: h.kind for h in self.engine.match(n.plain, n.original.lower())}
            url = self.urls.check(n.plain)
            lines.append(LineSignals(hits=hits, url_risk=url.risk, url_codes=url.codes, p_fast=p, at_ms=at))

        if self.tactic_model is not None and lines:
            probs = self._bounded(self.tactic_model.predict, [n.original for n in normalized], "tactic model")
            if probs is not None:
                for line, p in zip(lines, probs):
                    line.tactics = p
                    line.tactic_codes = self.tactic_model.present(p)
        return lines

    def _bounded(self, fn, texts, name):
        """Runs a model with the model time budget; a slow or broken model contributes nothing."""
        future = self._l3_pool.submit(fn, texts)
        try:
            return future.result(timeout=self.settings.model_budget_ms / 1000)
        except FutureTimeout:
            log.warning("%s exceeded %d ms; continuing without it", name, self.settings.model_budget_ms)
            return None
        except Exception:   # a broken model must never break the answer
            log.exception("%s failed; continuing without it", name)
            return None

    @staticmethod
    def _verdict(decision: Decision, behaviour: behaviour_mod.Behaviour | None = None) -> Verdict:
        interrupt = decision.level == HIGH
        return Verdict(
            level=decision.level,
            reasons=decision.reasons,
            interrupt=interrupt,
            question=first_question(decision.reasons) if interrupt else None,
            signals=behaviour.signals if behaviour else [],
            probability=decision.probability,
        )

    # ------------------------------------------------------------ RPCs

    def score_session(self, events: Iterable, is_new_payee: bool | None, amount_vs_baseline: float | None) -> Verdict:
        b = behaviour_mod.from_events(events, is_new_payee, amount_vs_baseline)
        return self._verdict(self.fuse([], b.features, b.codes), b)

    def assess(self, *, note: str, is_new_payee: bool | None, amount_vs_baseline: float | None,
               time_to_confirm_ms: int, account_pasted: bool, background_count: int, confirm_tap_count: int) -> Verdict:
        b = behaviour_mod.from_assess(
            time_to_confirm_ms=time_to_confirm_ms, account_pasted=account_pasted, background_count=background_count,
            confirm_tap_count=confirm_tap_count, is_new_payee=is_new_payee, amount_vs_baseline=amount_vs_baseline,
        )
        lines = self._signals([note], [0]) if note.strip() else []
        return self._verdict(self.fuse(lines, b.features, b.codes), b)

    def read_victim(self, texts: list[str]) -> VictimState:
        return self.victims.read([t[:MAX_LINE_CHARS] for t in texts][-MAX_CHAT_LINES:])

    def analyze_conversation(self, others: list[tuple[str, int]], selves: list[str] | None = None) -> Verdict:
        """`others`: (masked text, at_ms) of the lines written by the OTHER member, oldest first.
        `selves`: the protected member's own lines. The server passes them only when
        AI_USE_SELF_LINES=true; they can raise risk only next to scam evidence from the other side."""
        others = [(t, a) for t, a in others if t.strip()][-MAX_CHAT_LINES:]
        if not others:
            return Verdict(LOW, [], False, None, [], 0.0)
        lines = self._signals([t for t, _ in others], [a for _, a in others])
        victim = self.read_victim(selves) if selves else None
        decision = self.fuse(lines, victim=victim)
        # L4 only when the cheaper layers are unsure: the call costs money and time, and the text leaves the service.
        if self.tagger is not None and LLM_BAND[0] <= decision.probability < LLM_BAND[1]:
            tags = self.tagger.tag([t for t, _ in others])
            if tags:
                decision = self.fuse(lines, {"llm_evidence": evidence(tags)}, {f"LLM_{t.upper()}" for t in tags}, victim=victim)
        return self._verdict(decision)
