"""Combines L1 (rules, links), L2 (fast text model), L3 (tactic model), L4 (LLM tagger), behaviour and
victim state into one decision.

Every input becomes a number, the numbers are added on the log-odds scale, and a sigmoid gives the
probability. The weights below are hand-set starting values. Once labelled conversations exist,
fit a logistic regression on the same `Features.values` and replace WEIGHTS with its coefficients
(see docs/ai-service.md). A layer that is missing or timed out contributes nothing.
"""
from __future__ import annotations

import math
from dataclasses import dataclass, field

LOW, MEDIUM, HIGH = "LOW", "MEDIUM", "HIGH"

L2_CLIP = (-1.2, 6.0)  # keeps the fast model from cancelling a rule hit on its own

WEIGHTS: dict[str, float] = {
    "bias": -3.2,
    # text, L1
    "action_request": 0.6,
    "rule_evidence": 1.0,   # sum of RULE_WEIGHTS over the distinct rule codes found
    "authority_secrecy_money": 2.5,
    "url_risk": 3.0,
    # text, L2
    "l2_max_logit": 0.5,
    "l2_top3_logit": 0.3,
    "escalation": 1.0,
    # text, L3 tactic model
    "tactic_evidence": 1.0,   # tactic model: sum of TACTIC_WEIGHTS x probability (max over lines), capped
    "tactic_pressure_x_request": 1.5,   # strongest pressure tactic x strongest request, over the conversation
    # text, L4
    "llm_evidence": 1.0,      # sum of llm_tagger.TAG_WEIGHTS for the tags found (0 when the tagger is off)
    # victim state
    "victim_evidence": 1.0,   # sum of VICTIM_WEIGHTS over the victim codes found, gated and capped
    # behaviour
    "call_active": 1.8,
    "field_paste": 0.8,
    "bg_then_confirm": 0.9,
    "new_payee": 0.9,
    "amount_high": 1.0,
    "amount_very_high": 0.5,
    "fast_confirm": 0.4,
    "repeated_confirm": 0.5,
    "frequent_edits": 0.3,
}
# Log-odds each rule code adds. Hand-set from how specific the phrase is to scams; learn them later.
RULE_WEIGHTS: dict[str, float] = {
    "OTP_REQUEST": 3.2, "SAFE_ACCOUNT": 3.5, "IMPERSONATION": 1.8, "SECRECY": 1.8, "URGENCY": 0.7,
    "THREAT": 1.2, "REMOTE_APP": 2.8, "TASK_SCAM": 3.0, "INVESTMENT": 2.6, "PRIZE": 2.6,
    "LOAN_FEE": 2.8, "MONEY_REQUEST": 1.0, "ACCOUNT_IN_CHAT": 0.8,
    "ADVANCE_FEE": 2.2, "GIFTCARD_REQUEST": 2.8, "NEW_NUMBER_CLAIM": 1.2, "ISOLATION": 1.2,
}
RULE_EVIDENCE_CAP = 7.0

# Victim-state evidence (victim.py). Counted ONLY when the other side already shows scam evidence
# (VICTIM_GATE), so genuine fear or confusion in a normal chat adds nothing.
VICTIM_WEIGHTS: dict[str, float] = {
    "VICTIM_COERCED": 1.6, "VICTIM_DISCLOSURE": 2.0, "VICTIM_COMPLIANCE": 0.9,
    "VICTIM_FEAR": 0.8, "VICTIM_CONFUSION": 0.5, "VICTIM_DOUBT": 0.6,
}
VICTIM_CAP = 3.0
VICTIM_GATE = {"rule_evidence": 0.5, "url_risk": 0.4, "l2_p": 0.3, "tactic": 0.5}

# Same weights as the L4 tagger (llm_tagger.TAG_WEIGHTS), applied to probabilities instead of yes/no.
TACTIC_WEIGHTS: dict[str, float] = {
    "urgency": 0.5, "authority": 1.0, "threat": 0.8, "secrecy": 1.2, "reward": 1.2,
    "money_request": 0.8, "credential_request": 2.0, "app_install": 1.8,
}
TACTIC_CAP = 4.0
TACTIC_PRESSURE = ("urgency", "authority", "threat", "secrecy", "reward")
TACTIC_REQUESTS = ("money_request", "credential_request", "app_install")

T_MEDIUM = 0.35   # without the tactic model; hand-set
T_HIGH = 0.80     # HIGH can send the money down the red lane
# With the tactic model on, every score is higher. Chosen on the calibration half of the external
# TeleAntiFraud set (training/calibrate_thresholds.py) and checked on the other half.
# Rule fixed before choosing: lowest thresholds with <= 5% false alarms at MEDIUM and <= 1% at HIGH.
T_MEDIUM_TACTICS = 0.64
T_HIGH_TACTICS = 0.90

# Combinations that are HIGH whatever the numbers say.
HARD_HIGH: tuple[frozenset[str], ...] = (
    frozenset({"OTP_REQUEST", "IMPERSONATION"}),
    frozenset({"SAFE_ACCOUNT"}),
    frozenset({"IMPERSONATION", "SECRECY", "MONEY_REQUEST"}),
    frozenset({"LINK_BRAND_IMPERSONATION", "OTP_REQUEST"}),
    frozenset({"CALL_ACTIVE", "NEW_PAYEE", "ACCOUNT_PASTED"}),
    frozenset({"CALL_ACTIVE", "NEW_PAYEE", "APP_BACKGROUNDED"}),
)


def scaled_weights(tactic_scale: float) -> dict[str, float]:
    """WEIGHTS with the two tactic-model weights multiplied by tactic_scale."""
    weights = dict(WEIGHTS)
    for key in ("tactic_evidence", "tactic_pressure_x_request"):
        weights[key] = WEIGHTS[key] * tactic_scale
    return weights


def logit(p: float, eps: float = 1e-4) -> float:
    p = min(max(p, eps), 1 - eps)
    return math.log(p / (1 - p))


@dataclass
class LineSignals:
    """What the layers found in one line written by the other party (or in one transfer note)."""
    hits: dict[str, str] = field(default_factory=dict)   # rule code -> kind (action | pressure | bait)
    url_risk: float = 0.0
    url_codes: set[str] = field(default_factory=set)
    p_fast: float | None = None   # L2, P(scam)
    tactics: dict[str, float] | None = None   # L3 tactic model: probability per tactic
    tactic_codes: set[str] = field(default_factory=set)   # tactics above their thresholds
    at_ms: int = 0


@dataclass
class Decision:
    level: str
    probability: float
    reasons: list[str]
    contributions: dict[str, float]


def other_side_suspicious(values: dict[str, float]) -> bool:
    l2_p = 1.0 / (1.0 + math.exp(-values["l2_max_logit"])) if "l2_max_logit" in values else 0.0
    return (values.get("rule_evidence", 0.0) >= VICTIM_GATE["rule_evidence"]
            or values.get("url_risk", 0.0) >= VICTIM_GATE["url_risk"]
            or l2_p >= VICTIM_GATE["l2_p"]
            or values.get("tactic_pressure_x_request", 0.0) >= VICTIM_GATE["tactic"])


def add_victim(values: dict[str, float], codes: set[str], victim) -> None:
    """victim: victim.VictimState or None. Mutates values and codes."""
    if victim is None or not victim.codes:
        return
    gate = other_side_suspicious(values)
    codes |= victim.codes                      # always reported, for evaluation and logs
    if not gate:
        return
    evidence = min(VICTIM_CAP, sum(VICTIM_WEIGHTS.get(c, 0.0) for c in victim.codes))
    if evidence:
        values["victim_evidence"] = evidence
    pressure = {"URGENCY", "THREAT", "SECRECY", "IMPERSONATION", "ISOLATION"} & codes
    if pressure and victim.has("VICTIM_FEAR", "VICTIM_COERCED", "VICTIM_COMPLIANCE", "VICTIM_CONFUSION"):
        codes.add("VULNERABLE_UNDER_PRESSURE")


def build_features(lines: list[LineSignals], behaviour: dict[str, float] | None = None) -> tuple[dict[str, float], set[str]]:
    values: dict[str, float] = dict(behaviour or {})
    codes: set[str] = set()
    if lines:
        kinds: dict[str, str] = {}
        for line in lines:
            kinds.update(line.hits)
            codes |= line.url_codes
        codes |= set(kinds)
        has_action = "action" in kinds.values()
        values["action_request"] = 1.0 if has_action else 0.0
        values["rule_evidence"] = min(RULE_EVIDENCE_CAP, sum(RULE_WEIGHTS.get(code, 0.0) for code in kinds))
        values["authority_secrecy_money"] = float({"IMPERSONATION", "SECRECY"} <= set(kinds) and has_action)
        values["url_risk"] = max(line.url_risk for line in lines)

        fast = [line.p_fast for line in lines if line.p_fast is not None]
        if fast:
            ranked = sorted(fast, reverse=True)
            values["l2_max_logit"] = min(max(logit(ranked[0]), L2_CLIP[0]), L2_CLIP[1])
            values["l2_top3_logit"] = min(max(logit(sum(ranked[:3]) / len(ranked[:3])), L2_CLIP[0]), L2_CLIP[1])
        tactic_lines = [line.tactics for line in lines if line.tactics]
        if tactic_lines:
            strongest = {t: max(probs[t] for probs in tactic_lines) for t in TACTIC_WEIGHTS}
            values["tactic_evidence"] = min(TACTIC_CAP, sum(TACTIC_WEIGHTS[t] * p for t, p in strongest.items()))
            values["tactic_pressure_x_request"] = max(strongest[t] for t in TACTIC_PRESSURE) * max(strongest[t] for t in TACTIC_REQUESTS)
            for line in lines:
                codes |= {f"TACTIC_{t.upper()}" for t in line.tactic_codes}
        scored = [line.p_fast for line in sorted(lines, key=lambda l: l.at_ms) if line.p_fast is not None]
        if len(scored) >= 4:
            half = len(scored) // 2
            values["escalation"] = max(0.0, sum(scored[half:]) / (len(scored) - half) - sum(scored[:half]) / half)
    return values, codes


def fuse(
    lines: list[LineSignals],
    behaviour: dict[str, float] | None = None,
    behaviour_codes: set[str] | None = None,
    weights: dict[str, float] = WEIGHTS,
    t_medium: float = T_MEDIUM,
    t_high: float = T_HIGH,
    victim=None,
) -> Decision:
    values, codes = build_features(lines, behaviour)
    codes |= behaviour_codes or set()
    add_victim(values, codes, victim)
    contributions = {k: weights[k] * v for k, v in values.items() if k in weights and v}
    z = weights["bias"] + sum(contributions.values())
    p = 1.0 / (1.0 + math.exp(-z))

    level = HIGH if p >= t_high else MEDIUM if p >= t_medium else LOW
    if any(combo <= codes for combo in HARD_HIGH):
        level = HIGH

    reasons = sorted(codes)
    if contributions.get("l2_max_logit", 0) + contributions.get("l2_top3_logit", 0) > 1.0:
        reasons.append("TEXT_MODEL_SCAM")
    return Decision(level, p, reasons, contributions)
