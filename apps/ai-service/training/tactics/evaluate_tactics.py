"""Evaluates the exported tactic model (models/tactics, ONNX INT8) in the service environment.

    python training/tactics/evaluate_tactics.py

1. Tactic detection on the held-out test split (scenarios never seen in training): per-tactic F1
   for the model, TF-IDF and L1 rules, and paired bootstrap 95% intervals for the macro-F1 gain.
2. Scam detection on the conversation sets: L1+L2 with and without the tactic model, and with the
   victim's own words (independent set). McNemar on scams flagged.
3. Claim A with learned tactics: share of scams when the other side uses pressure + a request.
L4 (LLM tagger) needs OPENAI_API_KEY and is reported as not run without it.
"""
from __future__ import annotations

import os
import sys
from math import comb
from pathlib import Path

import numpy as np
from sklearn.metrics import f1_score

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
sys.path.insert(0, str(ROOT))
from ai_service.config import Settings  # noqa: E402
from ai_service.detector import Detector  # noqa: E402
from ai_service.fast_model import FastModel  # noqa: E402
from ai_service.rules import RuleEngine  # noqa: E402
from ai_service.tactics import PRESSURE, REQUESTS, TacticModel  # noqa: E402
from ai_service.urls import BlockList, UrlChecker  # noqa: E402
from training import eval_cases, eval_final, eval_victim  # noqa: E402
from training.tactics.common import TAGS, load, report, rules_baseline, split, tfidf_baseline  # noqa: E402

FLAGGED = {"MEDIUM", "HIGH"}


def mcnemar(b: int, c: int) -> float:
    n = b + c
    return 1.0 if n == 0 else min(1.0, 2 * sum(comb(n, i) for i in range(min(b, c) + 1)) / 2 ** n)


def bootstrap_gain(y, a, b, n=2000, seed=0):
    """95% interval of macro-F1(a) - macro-F1(b), resampling test messages."""
    rng = np.random.default_rng(seed)
    gains = []
    for _ in range(n):
        idx = rng.integers(0, len(y), len(y))
        gains.append(f1_score(y[idx], a[idx], average="macro", zero_division=0)
                     - f1_score(y[idx], b[idx], average="macro", zero_division=0))
    point = f1_score(y, a, average="macro", zero_division=0) - f1_score(y, b, average="macro", zero_division=0)
    lo, hi = np.percentile(gains, [2.5, 97.5])
    return point, lo, hi


def part1(model: TacticModel) -> None:
    ids, texts, y, groups = load()
    tr, va, te = split(groups)
    test_texts = [texts[i] for i in te]
    probs = model.predict(test_texts)
    pred_model = np.array([[int(p[t] >= model.thresholds[t]) for t in TAGS] for p in probs])
    pred_tfidf = tfidf_baseline(texts, y, tr, va, te)
    pred_rules = rules_baseline(test_texts)
    yt = y[te]
    runs = {"rules": pred_rules, "tfidf": pred_tfidf, "visobert (INT8)": pred_model}
    reports = {k: report(yt, v) for k, v in runs.items()}
    print(f"Part 1: tactic detection, {len(te)} test messages from {len(set(groups[te]))} unseen scenarios")
    print(f"{'':16s} " + " ".join(f"{k:>16s}" for k in runs) + f" {'support':>8s}")
    for t in TAGS:
        print(f"{t:16s} " + " ".join(f"{reports[k]['per_tag'][t]['f1']:>16.3f}" for k in runs) + f" {reports['rules']['per_tag'][t]['support']:>8d}")
    print(f"{'macro-F1':16s} " + " ".join(f"{reports[k]['macro_f1']:>16.3f}" for k in runs))
    print(f"{'micro-F1':16s} " + " ".join(f"{reports[k]['micro_f1']:>16.3f}" for k in runs))
    for other in ("tfidf", "rules"):
        point, lo, hi = bootstrap_gain(yt, pred_model, runs[other])
        print(f"macro-F1 gain over {other}: {point:+.3f} (95% CI {lo:+.3f} to {hi:+.3f})")
    print("L4 LLM tagger:", "not run (OPENAI_API_KEY missing)" if not os.environ.get("OPENAI_API_KEY") else "set AI_ENABLE_LLM_TAGGER to compare")


def conversations(detector, rows, use_self):
    out = []
    for cid, label, lines in rows:
        others = [(t, i * 4000) for i, (r, t) in enumerate(lines) if r == "O"]
        selves = [t for r, t in lines if r == "S"] if use_self else None
        out.append((cid, label, detector.analyze_conversation(others, selves)))
    return out


def rates(results):
    scam = [v for _, l, v in results if l]
    ok = [v for _, l, v in results if not l]
    r = lambda vs, lv: sum(v.level in lv for v in vs) / len(vs)
    return r(scam, FLAGGED), r(scam, {"HIGH"}), r(ok, FLAGGED), r(ok, {"HIGH"})


def part2(model: TacticModel) -> None:
    models = ROOT / "models"
    settings = Settings.from_env()
    urls = UrlChecker(BlockList.load(models))
    fast = FastModel.load(models)
    base = Detector(settings, RuleEngine(), urls, fast)
    with_tactics = Detector(settings, RuleEngine(), urls, fast, tactic_model=model)
    sets = [("final (tuned never)", eval_final.final(), False), ("victim set, other side", eval_victim.victim_cases(), False),
            ("victim set, + victim words", eval_victim.victim_cases(), True), ("fresh (tuned)", eval_cases.fresh(), False),
            ("main (tuned)", eval_cases.cases(), False)]
    print("\nPart 2: scam detection (recall >= MEDIUM / HIGH, false alarms >= MEDIUM / HIGH)")
    print(f"{'set':28s} {'L1+L2':>24s} {'+ tactic model':>24s}  changes")
    pooled = [0, 0, 0]
    for name, rows, use_self in sets:
        a = conversations(base, rows, use_self)
        b = conversations(with_tactics, rows, use_self)
        ra, rb = rates(a), rates(b)
        labels = {c: l for c, l, _ in rows}
        la = {c: v.level for c, _, v in a}
        lb = {c: v.level for c, _, v in b}
        gained = [c for c in la if labels[c] and la[c] not in FLAGGED and lb[c] in FLAGGED]
        lost = [c for c in la if labels[c] and la[c] in FLAGGED and lb[c] not in FLAGGED]
        new_fp = [c for c in la if not labels[c] and la[c] not in FLAGGED and lb[c] in FLAGGED]
        fixed_fp = [c for c in la if not labels[c] and la[c] in FLAGGED and lb[c] not in FLAGGED]
        if "tuned never" in name or name == "victim set, other side":
            pooled[0] += len(gained); pooled[1] += len(lost); pooled[2] += len(new_fp)
        fmt = lambda r: f"{r[0]:.2f}/{r[1]:.2f}  {r[2]:.2f}/{r[3]:.2f}"
        print(f"{name:28s} {fmt(ra):>24s} {fmt(rb):>24s}  +{gained} -{lost} new FP {new_fp} fixed FP {fixed_fp}")
    print(f"pooled final + victim (other side): scams gained {pooled[0]}, lost {pooled[1]}, new false alarms {pooled[2]}; "
          f"McNemar p = {mcnemar(pooled[0], pooled[1]):.3f}")


def part3(model: TacticModel) -> None:
    rows = eval_final.final() + eval_victim.victim_cases()
    cells = {}
    for _, label, lines in rows:
        others = [t for r, t in lines if r == "O"]
        present = set().union(*(model.present(p) for p in model.predict(others))) if others else set()
        key = (bool(present & set(PRESSURE)), bool(present & set(REQUESTS)))
        s, o = cells.get(key, (0, 0))
        cells[key] = (s + label, o + (1 - label))
    print("\nPart 3: claim A with learned tactics (final + victim sets, other side only)")
    names = {(True, True): "pressure + request", (False, True): "request only", (True, False): "pressure only", (False, False): "neither"}
    for key, name in names.items():
        s, o = cells.get(key, (0, 0))
        share = f"{s / (s + o):.2f}" if s + o else "-"
        print(f"  {name:20s} scam {s:>3d}  normal {o:>3d}  share scam {share}")


def main() -> None:
    model = TacticModel.load(ROOT / "models")
    if model is None:
        raise SystemExit("run training/tactics/train_tactics.py and export_tactics.py first")
    part1(model)
    part2(model)
    part3(model)


if __name__ == "__main__":
    main()
