"""Does reading the victim's own words improve detection? Uses training/eval_victim.py, written by an
independent agent that never saw the rules (the victim rules were also written without reading it).

    python training/evaluate_victim.py

Part 1, chat (AnalyzeConversation): other side only vs + victim rules.
Part 2, verification dialogue (Converse): rules before vs + victim rules.
Part 3, do victims sound different in scams? Share of scam and normal chats with each victim code.
L4 (LLM tactic tagger) needs OPENAI_API_KEY and is reported as not run when it is missing.
"""
from __future__ import annotations

import os
import sys
from math import comb
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))
from ai_service import dialogue  # noqa: E402
from ai_service.config import Settings  # noqa: E402
from ai_service.detector import Detector  # noqa: E402
from ai_service.fast_model import FastModel  # noqa: E402
from ai_service.rules import RuleEngine  # noqa: E402
from ai_service.urls import BlockList, UrlChecker  # noqa: E402
from ai_service.victim import CODES, VictimReader  # noqa: E402
from training.eval_victim import converse_cases, victim_cases  # noqa: E402

FLAGGED = {"MEDIUM", "HIGH"}


def mcnemar(b: int, c: int) -> float:
    """Exact two-sided McNemar p-value for b vs c discordant pairs."""
    n = b + c
    if n == 0:
        return 1.0
    k = min(b, c)
    return min(1.0, 2 * sum(comb(n, i) for i in range(k + 1)) / 2 ** n)


def chat(detector: Detector, use_self: bool):
    out = []
    for cid, label, lines in victim_cases():
        others = [(t, i * 4000) for i, (r, t) in enumerate(lines) if r == "O"]
        selves = [t for r, t in lines if r == "S"] if use_self else None
        out.append((cid, label, detector.analyze_conversation(others, selves)))
    return out


def summarize(results):
    scam = [v for _, l, v in results if l == 1]
    ok = [v for _, l, v in results if l == 0]
    rate = lambda vs, lv: sum(v.level in lv for v in vs) / len(vs)
    return rate(scam, FLAGGED), rate(scam, {"HIGH"}), rate(ok, FLAGGED), rate(ok, {"HIGH"})


def converse_run(engine, victims):
    out = []
    for cid, label, turns in converse_cases():
        questions, answers, result = [], [], None
        for question, answer in turns:
            result = dialogue.converse(engine, answers, questions, answer, victims)
            questions.append(question)
            answers.append(answer)
            if result.recommendation:
                break
        out.append((cid, label, result.recommendation or "STILL_ASKING"))
    return out


def main() -> None:
    models = ROOT / "models"
    settings = Settings.from_env()
    urls = UrlChecker(BlockList.load(models))
    fast = FastModel.load(models)
    rows = victim_cases()
    print(f"independent set: {len(rows)} chats ({sum(l for _, l, _ in rows)} scam), "
          f"{len(converse_cases())} verification dialogues\n")

    # ---- Part 1
    configs = {
        "A other side only (L1+L2)": (Detector(settings, RuleEngine(), urls, fast), False),
        "B + victim rules": (Detector(settings, RuleEngine(), urls, fast), True),
    }
    print("Part 1: chat")
    print(f"{'config':28s} {'recall>=MED':>11s} {'recall HIGH':>11s} {'FPR>=MED':>9s} {'FPR HIGH':>9s}")
    results = {}
    for name, (detector, use_self) in configs.items():
        results[name] = chat(detector, use_self)
        r = summarize(results[name])
        print(f"{name:28s} {r[0]:>11.2f} {r[1]:>11.2f} {r[2]:>9.2f} {r[3]:>9.2f}")
    print(f"{'D + L4 LLM tactics':28s} " + ("not run (OPENAI_API_KEY missing)" if not os.environ.get("OPENAI_API_KEY") else "run with AI_ENABLE_LLM_TAGGER"))

    base = {cid: v for cid, _, v in results["A other side only (L1+L2)"]}
    labels = {cid: l for cid, l, _ in rows}
    for name in list(results)[1:]:
        new = {cid: v for cid, _, v in results[name]}
        gained = [c for c in base if labels[c] and base[c].level not in FLAGGED and new[c].level in FLAGGED]
        lost = [c for c in base if labels[c] and base[c].level in FLAGGED and new[c].level not in FLAGGED]
        fp_new = [c for c in base if not labels[c] and base[c].level not in FLAGGED and new[c].level in FLAGGED]
        up_high = [c for c in base if labels[c] and base[c].level != "HIGH" and new[c].level == "HIGH"]
        print(f"\n  {name} vs A: scams newly flagged {gained}, newly missed {lost}, "
              f"new false alarms {fp_new}; McNemar p (flagged) = {mcnemar(len(gained), len(lost)):.3f}")
        print(f"  scams raised to HIGH: {up_high}; McNemar p (HIGH) = "
              f"{mcnemar(len(up_high), sum(1 for c in base if labels[c] and base[c].level == 'HIGH' and new[c].level != 'HIGH')):.3f}")
        vulnerable = [c for c, l, v in results[name] if "VULNERABLE_UNDER_PRESSURE" in v.reasons]
        print(f"  VULNERABLE_UNDER_PRESSURE: {sum(labels[c] for c in vulnerable)} scam, {sum(1 - labels[c] for c in vulnerable)} normal")

    # ---- Part 2
    print("\nPart 2: verification dialogue (Converse)")
    engine = RuleEngine()
    runs = {"rules before": None, "+ victim rules": VictimReader()}
    print(f"{'config':22s} {'coerced: cancel':>15s} {'unsure':>7s} {'released':>9s} {'asking':>7s} | "
          f"{'genuine: released':>17s} {'unsure':>7s} {'cancel':>7s} {'asking':>7s}")
    for name, victims in runs.items():
        res = converse_run(engine, victims)
        def share(label, outcome):
            xs = [o for _, l, o in res if l == label]
            return sum(o == outcome for o in xs) / len(xs)
        print(f"{name:22s} {share(1, 'CANCEL_SUGGESTED'):>15.2f} {share(1, 'UNSURE'):>7.2f} {share(1, 'RELEASE_OK'):>9.2f} {share(1, 'STILL_ASKING'):>7.2f} | "
              f"{share(0, 'RELEASE_OK'):>17.2f} {share(0, 'UNSURE'):>7.2f} {share(0, 'CANCEL_SUGGESTED'):>7.2f} {share(0, 'STILL_ASKING'):>7.2f}")
    print("  'asking' = the dialogue had no decision after the turns in the data (the platform allows 6).")

    # ---- Part 3
    print("\nPart 3: do victims sound different? (share of chats where the code appears in the user's lines)")
    reader = VictimReader()
    states = [(l, reader.read([t for r, t in lines if r == "S"])) for _, l, lines in rows]
    n_scam = sum(l for l, _ in states)
    n_ok = len(states) - n_scam
    print(f"{'code':20s} {'scam':>6s} {'normal':>7s}")
    for code in CODES:
        s = sum(1 for l, st in states if l and code in st.codes) / n_scam
        o = sum(1 for l, st in states if not l and code in st.codes) / n_ok
        print(f"{code:20s} {s:>6.2f} {o:>7.2f}")


if __name__ == "__main__":
    main()
