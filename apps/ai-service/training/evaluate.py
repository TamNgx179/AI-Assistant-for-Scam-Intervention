"""Ablation on the hand-written smoke sets: L1 only, L1 + L2, and L1 + L2 + the tactic model.

    python training/evaluate.py [--verbose]

Recall is measured on scam conversations, false-positive rate on benign ones. MEDIUM makes the
platform ask questions; HIGH can send the transfer to the red lane, so both are reported.
"""
from __future__ import annotations

import statistics
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from ai_service.config import Settings  # noqa: E402
from ai_service.detector import Detector  # noqa: E402
from ai_service.fast_model import FastModel  # noqa: E402
from ai_service.rules import RuleEngine  # noqa: E402
from ai_service.tactics import TacticModel  # noqa: E402
from ai_service.urls import BlockList, UrlChecker  # noqa: E402
from training.eval_cases import cases, fresh, holdout  # noqa: E402


def run(detector: Detector, rows):
    results, times = [], []
    for cid, label, lines in rows:
        others = [(text, i * 4000) for i, (role, text) in enumerate(lines) if role == "O"]
        start = time.perf_counter()
        verdict = detector.analyze_conversation(others)
        times.append((time.perf_counter() - start) * 1000)
        results.append((cid, label, verdict))
    return results, times


def summarize(results, times):
    scam = [v for _, label, v in results if label == 1]
    ok = [v for _, label, v in results if label == 0]
    rate = lambda vs, levels: sum(v.level in levels for v in vs) / len(vs)
    return {
        "recall>=MED": rate(scam, {"MEDIUM", "HIGH"}), "recall HIGH": rate(scam, {"HIGH"}),
        "FPR>=MED": rate(ok, {"MEDIUM", "HIGH"}), "FPR HIGH": rate(ok, {"HIGH"}),
        "p50 ms": statistics.median(times), "p95 ms": sorted(times)[int(0.95 * len(times)) - 1],
    }


def main() -> None:
    verbose = "--verbose" in sys.argv
    settings = Settings.from_env()
    fast = FastModel.load(settings.model_dir)
    tactics = TacticModel.load(settings.model_dir)
    configs = {"L1 rules+links": (None, None), "L1+L2": (fast, None)}
    if tactics is not None:
        configs["L1+L2+tactics"] = (fast, tactics)
    rows = fresh() if "--fresh" in sys.argv else holdout() if "--holdout" in sys.argv else cases()
    print(f"{len(rows)} cases ({sum(l for _, l, _ in rows)} scam)\n")
    header = f"{'config':16s} {'recall>=MED':>11s} {'recall HIGH':>11s} {'FPR>=MED':>9s} {'FPR HIGH':>9s} {'p50 ms':>7s} {'p95 ms':>7s}"
    print(header)
    last = None
    for name, (f, s) in configs.items():
        detector = Detector(settings, RuleEngine(), UrlChecker(BlockList.load(settings.model_dir)), f, tactic_model=s)
        results, times = run(detector, rows)
        m = summarize(results, times)
        print(f"{name:16s} {m['recall>=MED']:>11.2f} {m['recall HIGH']:>11.2f} {m['FPR>=MED']:>9.2f} {m['FPR HIGH']:>9.2f} {m['p50 ms']:>7.0f} {m['p95 ms']:>7.0f}")
        last = results
    if verbose and last:
        print("\nfull pipeline, mistakes:")
        for cid, label, v in last:
            if (label == 1 and v.level == "LOW") or (label == 0 and v.level != "LOW"):
                print(f"  {cid} label={'scam' if label else 'ok'} -> {v.level} p={v.probability:.2f} {v.reasons}")


if __name__ == "__main__":
    main()
