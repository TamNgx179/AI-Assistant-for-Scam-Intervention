"""Chooses T_MEDIUM_TACTICS and T_HIGH_TACTICS (fusion.py): the thresholds used when the tactic model
is on. It raises every score, so the hand-set thresholds made it flag 11% of harmless calls.

    python training/calibrate_thresholds.py <folder with tele28k_scam.json and tele28k_harmless.json>

Data: the external TeleAntiFraud set (see evaluate_external.py). Two disjoint stratified samples:
  test         1,500 dialogues, the same seed-7 sample already reported in docs/ai-service.md
               (nothing was ever tuned on it)
  calibration  1,500 other dialogues (seed 11)
Rule, fixed before running:
  T_MEDIUM = lowest threshold with false alarms (>= MEDIUM) <= 5% on calibration
  T_HIGH   = lowest threshold with false alarms at HIGH <= 1% on calibration (and >= T_MEDIUM)
Then both are applied unchanged to the test sample and to the internal final + victim sets.
"""
from __future__ import annotations

import sys
from pathlib import Path

import numpy as np

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))
from ai_service.config import Settings  # noqa: E402
from ai_service.detector import Detector  # noqa: E402
from ai_service.fast_model import FastModel  # noqa: E402
from ai_service.fusion import HARD_HIGH, T_HIGH, T_MEDIUM  # noqa: E402
from ai_service.rules import RuleEngine  # noqa: E402
from ai_service.tactics import TacticModel  # noqa: E402
from ai_service.urls import BlockList, UrlChecker  # noqa: E402
from training import eval_final, eval_victim  # noqa: E402
from training.evaluate_external import load  # noqa: E402

MAX_FPR_MEDIUM = 0.05
MAX_FPR_HIGH = 0.01
GRID = np.round(np.arange(0.20, 0.995, 0.01), 2)


def stratified(rows, size, rng, exclude=frozenset()):
    pool = [r for r in rows if r["id"] not in exclude]
    share = sum(r["label"] for r in rows) / len(rows)
    n_scam = round(size * share)
    scam = [r for r in pool if r["label"]]
    harmless = [r for r in pool if not r["label"]]
    return ([scam[i] for i in rng.choice(len(scam), n_scam, replace=False)]
            + [harmless[i] for i in rng.choice(len(harmless), size - n_scam, replace=False)])


def score(detector, convs):
    """(label, probability, forced-HIGH) per conversation; levels are recomputed from these."""
    out = []
    for label, others in convs:
        v = detector.analyze_conversation([(t, i * 4000) for i, t in enumerate(others)])
        forced = any(combo <= set(v.reasons) for combo in HARD_HIGH)
        out.append((label, v.probability, forced))
    return out


def levels(scored, t_medium, t_high):
    y = np.array([s[0] for s in scored])
    p = np.array([s[1] for s in scored])
    forced = np.array([s[2] for s in scored])
    high = (p >= t_high) | forced
    flagged = high | (p >= t_medium)
    return y, flagged, high


def report(name, scored, t_medium, t_high):
    y, flagged, high = levels(scored, t_medium, t_high)
    print(f"  {name:34s} recall {flagged[y == 1].mean():.2f}  false alarms {flagged[y == 0].mean():.3f}  "
          f"recall HIGH {high[y == 1].mean():.2f}  false alarms HIGH {high[y == 0].mean():.3f}")


def main() -> None:
    folder = Path(sys.argv[1])
    rows = load(folder)
    test = stratified(rows, 1500, np.random.default_rng(7))            # same draw as evaluate_external --sample 1500
    calibration = stratified(rows, 1500, np.random.default_rng(11), exclude={r["id"] for r in test})
    assert not {r["id"] for r in test} & {r["id"] for r in calibration}
    as_convs = lambda rs: [(r["label"], r["others"]) for r in rs]

    models = ROOT / "models"
    settings = Settings.from_env()
    urls = UrlChecker(BlockList.load(models))
    fast = FastModel.load(models)
    tactics = TacticModel.load(models)
    base = Detector(settings, RuleEngine(), urls, fast)
    with_tactics = Detector(settings, RuleEngine(), urls, fast, tactic_model=tactics)

    print(f"calibration {len(calibration)} dialogues, test {len(test)} dialogues (disjoint)\n")
    cal = score(with_tactics, as_convs(calibration))
    y = np.array([s[0] for s in cal])
    t_medium = next(t for t in GRID if levels(cal, t, 1.01)[1][y == 0].mean() <= MAX_FPR_MEDIUM)
    t_high = next(t for t in GRID if t >= t_medium and levels(cal, t_medium, t)[2][y == 0].mean() <= MAX_FPR_HIGH)
    print(f"chosen on calibration: T_MEDIUM_TACTICS = {t_medium}, T_HIGH_TACTICS = {t_high}")
    report("calibration, tactics, chosen", cal, t_medium, t_high)

    print("\ntest (never tuned on):")
    report("L1+L2, current thresholds", score(base, as_convs(test)), T_MEDIUM, T_HIGH)
    tst = score(with_tactics, as_convs(test))
    report("+ tactics, old thresholds 0.35/0.80", tst, T_MEDIUM, T_HIGH)
    report("+ tactics, calibrated", tst, t_medium, t_high)

    internal = [(l, [t for r, t in lines if r == "O"]) for _, l, lines in eval_final.final() + eval_victim.victim_cases()]
    print("\ninternal final + victim sets (84 chats, never tuned on):")
    report("L1+L2, current thresholds", score(base, internal), T_MEDIUM, T_HIGH)
    report("+ tactics, calibrated", score(with_tactics, internal), t_medium, t_high)


if __name__ == "__main__":
    main()
