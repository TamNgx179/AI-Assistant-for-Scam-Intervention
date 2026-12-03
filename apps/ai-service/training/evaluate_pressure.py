"""Claim A of the pressure hypothesis: do scammers' pressure tactics separate scams from normal chats,
and does "pressure + request" say more than "request" alone?

    python training/evaluate_pressure.py [--set final|fresh|holdout|main|all]

Uses only the other member's lines and the L1 rule codes. Reports:
  - the 2x2 table request x pressure, the share of scams in each cell, and odds ratios;
  - ROC-AUC of the number of distinct pressure tactics and of L2 for comparison.
The rules were tuned on main, holdout and fresh; read `final` as the least contaminated result.
"""
from __future__ import annotations

import argparse
import sys
from pathlib import Path

import numpy as np
from sklearn.metrics import roc_auc_score

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))
from ai_service.fast_model import FastModel  # noqa: E402
from ai_service.rules import ACTION, RuleEngine  # noqa: E402
from ai_service.text import normalize  # noqa: E402
from training import eval_cases, eval_final  # noqa: E402

PRESSURE = {"URGENCY", "THREAT", "SECRECY", "IMPERSONATION", "ISOLATION", "NEW_NUMBER_CLAIM"}
SETS = {"main": eval_cases.cases, "holdout": eval_cases.holdout, "fresh": eval_cases.fresh, "final": eval_final.final}


def odds_ratio(a: int, b: int, c: int, d: int) -> tuple[float, float, float]:
    """OR of (a/b) vs (c/d) with the Haldane 0.5 correction, and a 95% Wald interval."""
    a, b, c, d = (x + 0.5 for x in (a, b, c, d))
    log_or = np.log((a * d) / (b * c))
    se = np.sqrt(1 / a + 1 / b + 1 / c + 1 / d)
    return float(np.exp(log_or)), float(np.exp(log_or - 1.96 * se)), float(np.exp(log_or + 1.96 * se))


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--set", default="final", choices=[*SETS, "all"])
    which = parser.parse_args().set
    rows = [r for name in (SETS if which == "all" else [which]) for r in SETS[name]()]

    engine = RuleEngine()
    fast = FastModel.load(ROOT / "models")
    y, n_pressure, request, l2 = [], [], [], []
    for _, label, lines in rows:
        others = [t for role, t in lines if role == "O"]
        normalized = [normalize(t) for t in others]
        codes, kinds = set(), set()
        for n in normalized:
            for hit in engine.match(n.plain, n.original.lower()):
                codes.add(hit.code)
                kinds.add(hit.kind)
        y.append(label)
        n_pressure.append(len(codes & PRESSURE))
        request.append(ACTION in kinds)
        if fast:
            l2.append(max(fast.predict([n.plain for n in normalized], [n.original for n in normalized])))
    y, n_pressure, request = np.array(y), np.array(n_pressure), np.array(request)
    pressure = n_pressure > 0

    print(f"set={which}  {len(y)} conversations ({int(y.sum())} scam)\n")
    print(f"{'other side has':28s} {'scam':>5s} {'normal':>7s} {'share scam':>11s}")
    cells = {}
    for name, mask in [("request + pressure", request & pressure), ("request only", request & ~pressure),
                       ("pressure only", ~request & pressure), ("neither", ~request & ~pressure)]:
        s, o = int((y[mask] == 1).sum()), int((y[mask] == 0).sum())
        cells[name] = (s, o)
        share = f"{s / (s + o):.2f}" if s + o else "-"
        print(f"{name:28s} {s:>5d} {o:>7d} {share:>11s}")

    (a, b), (c, d) = cells["request + pressure"], cells["request only"]
    or_, lo, hi = odds_ratio(a, b, c, d)
    print(f"\nodds of scam, request+pressure vs request only: OR {or_:.1f} (95% CI {lo:.1f}-{hi:.1f})")
    s_p, o_p = int((y[pressure] == 1).sum()), int((y[pressure] == 0).sum())
    s_n, o_n = int((y[~pressure] == 1).sum()), int((y[~pressure] == 0).sum())
    or_, lo, hi = odds_ratio(s_p, o_p, s_n, o_n)
    print(f"odds of scam, any pressure vs none:             OR {or_:.1f} (95% CI {lo:.1f}-{hi:.1f})")

    print("\nROC-AUC (scam vs normal):")
    print(f"  number of pressure tactics   {roc_auc_score(y, n_pressure):.2f}")
    if l2:
        print(f"  L2 text model (max line)     {roc_auc_score(y, l2):.2f}")
    print("\nSmall samples: read the intervals, not just the point estimates.")


if __name__ == "__main__":
    main()
