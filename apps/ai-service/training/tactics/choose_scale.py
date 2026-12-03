"""Chooses how much weight the tactic model gets in the fusion, on DEVELOPMENT sets only, then
scores the untouched sets once with the chosen value.

    python training/tactics/choose_scale.py

Development: main + holdout + fresh (already used to tune the rules, so they cost nothing more).
Test: final + victim (other side only), never used for any tuning.
Rule, fixed before looking at results: maximise recall(>=MEDIUM) - false-alarm rate(>=MEDIUM) on
development, subject to a HIGH false-alarm rate of at most 2%; ties go to the smaller scale.
"""
from __future__ import annotations

import argparse
import sys
from dataclasses import replace
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
sys.path.insert(0, str(ROOT))
from ai_service.config import Settings  # noqa: E402
from ai_service.detector import Detector  # noqa: E402
from ai_service.fast_model import FastModel  # noqa: E402
from ai_service.rules import RuleEngine  # noqa: E402
from ai_service.tactics import TacticModel  # noqa: E402
from ai_service.urls import BlockList, UrlChecker  # noqa: E402
from training import eval_cases, eval_final, eval_victim  # noqa: E402
from training.tactics.evaluate_tactics import conversations, mcnemar, rates  # noqa: E402

GRID = (0.0, 0.1, 0.2, 0.3, 0.4, 0.5, 0.6, 0.8, 1.0)
MAX_HIGH_FPR = 0.02
FLAGGED = {"MEDIUM", "HIGH"}


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--scale", type=float, help="skip selection and score the test sets with this scale (report it as post-hoc)")
    args = parser.parse_args()
    models = ROOT / "models"
    base_settings = Settings.from_env()
    urls = UrlChecker(BlockList.load(models))
    fast = FastModel.load(models)
    tactics = TacticModel.load(models)
    dev = eval_cases.cases() + eval_cases.holdout() + eval_cases.fresh()
    test = eval_final.final() + eval_victim.victim_cases()

    def detector(scale):
        return Detector(replace(base_settings, tactic_weight_scale=scale), RuleEngine(), urls, fast, tactic_model=tactics)

    print(f"development: {len(dev)} conversations; test: {len(test)}\n")
    if args.scale is not None:
        best = (args.scale, None)
        print(f"scale {args.scale} given on the command line: POST-HOC, not chosen by the pre-set rule")
    else:
        best = None
    print(f"{'scale':>6s} {'recall>=MED':>11s} {'recall HIGH':>11s} {'FPR>=MED':>9s} {'FPR HIGH':>9s} {'score':>6s}")
    for scale in ([] if args.scale is not None else GRID):
        r = rates(conversations(detector(scale), dev, False))
        allowed = r[3] <= MAX_HIGH_FPR
        score = r[0] - r[2]
        print(f"{scale:>6.1f} {r[0]:>11.2f} {r[1]:>11.2f} {r[2]:>9.2f} {r[3]:>9.2f} {score:>6.2f}{'' if allowed else '  (HIGH FPR too high)'}")
        if allowed and (best is None or score > best[1] + 1e-9):
            best = (scale, score)
    scale = best[0]
    print(f"\nchosen scale: {scale}")

    baseline = Detector(base_settings, RuleEngine(), urls, fast)
    a = conversations(baseline, test, False)
    b = conversations(detector(scale), test, False)
    ra, rb = rates(a), rates(b)
    labels = {c: l for c, l, _ in test}
    la, lb = {c: v.level for c, _, v in a}, {c: v.level for c, _, v in b}
    gained = [c for c in la if labels[c] and la[c] not in FLAGGED and lb[c] in FLAGGED]
    lost = [c for c in la if labels[c] and la[c] in FLAGGED and lb[c] not in FLAGGED]
    new_fp = [c for c in la if not labels[c] and la[c] not in FLAGGED and lb[c] in FLAGGED]
    print(f"\ntest (final + victim, other side), scored once:")
    print(f"  L1+L2            recall>=MED {ra[0]:.2f}  recall HIGH {ra[1]:.2f}  FPR>=MED {ra[2]:.2f}  FPR HIGH {ra[3]:.2f}")
    print(f"  + tactics x{scale:<4}  recall>=MED {rb[0]:.2f}  recall HIGH {rb[1]:.2f}  FPR>=MED {rb[2]:.2f}  FPR HIGH {rb[3]:.2f}")
    print(f"  scams gained {gained}, lost {lost}, new false alarms {new_fp}; McNemar p = {mcnemar(len(gained), len(lost)):.3f}")


if __name__ == "__main__":
    main()
