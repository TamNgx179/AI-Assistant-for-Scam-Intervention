"""Scores the detector on an external labelled dataset that was never used for training or tuning.

    python training/evaluate_external.py <folder with tele28k_scam.json and tele28k_harmless.json>

Built for the Vietnamese localisation of TeleAntiFraud-28k in github.com/hoangvt2501/data_scam
(files localization/tele28k_scam.json and tele28k_harmless.json). These are PHONE-CALL transcripts:
"người gọi" (caller) is treated as the other side, "người nghe" (listener) as the protected user.
The repository has no licence: keep the data outside this repo and do not redistribute it.

Configurations (same weights and thresholds as the service):
  A  L1 + L2      B  A + tactic model      D  A + victim words      E  B + victim words
(C, sentiment, was removed: it never changed a result; see docs/ai-service.md.)
"""
from __future__ import annotations

import argparse
import collections
import json
import sys
import time
from pathlib import Path

import numpy as np
from sklearn.metrics import average_precision_score, roc_auc_score

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))
from ai_service.config import Settings  # noqa: E402
from ai_service.detector import Detector  # noqa: E402
from ai_service.fast_model import FastModel  # noqa: E402
from ai_service.rules import RuleEngine  # noqa: E402
from ai_service.tactics import TacticModel  # noqa: E402
from ai_service.urls import BlockList, UrlChecker  # noqa: E402

FLAGGED = {"MEDIUM", "HIGH"}
CALLER, LISTENER = "người gọi", "người nghe"


def load(folder: Path):
    rows = []
    for name, label in (("tele28k_scam.json", 1), ("tele28k_harmless.json", 0)):
        path = next((p for p in (folder / name, folder / f"localization__{name}") if p.exists()), None)
        if path is None:
            raise SystemExit(f"{name} not found in {folder}")
        for item in json.load(open(path, encoding="utf-8")):
            turns = item["dialogue"]
            # A few roles have typos ("nguelle gọi"); classify by the last word.
            others = [t["content"] for t in turns if t["role"].strip().endswith("gọi")]
            selves = [t["content"] for t in turns if t["role"].strip().endswith("nghe")]
            rows.append({"id": f"{label}-{item['_id']}", "label": label,
                         "scam_type": item.get("label_name", "harmless"), "others": others, "selves": selves})
    return rows


def run(detector: Detector, rows, use_self: bool):
    out = []
    for r in rows:
        others = [(t, i * 4000) for i, t in enumerate(r["others"])]
        out.append(detector.analyze_conversation(others, r["selves"] if use_self else None))
    return out


def recall_at_fpr(y, p, fpr):
    negatives = np.sort(p[y == 0])[::-1]
    allowed = int(np.floor(fpr * len(negatives)))
    threshold = negatives[allowed] if allowed < len(negatives) else -1.0
    return float((p[y == 1] > threshold).mean())


def bootstrap(y, p, fn, n=500, seed=0):
    rng = np.random.default_rng(seed)
    values = []
    for _ in range(n):
        idx = rng.integers(0, len(y), len(y))
        values.append(fn(y[idx], p[idx]))
    return np.percentile(values, [2.5, 97.5])


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("folder", type=Path)
    parser.add_argument("--configs", default="A,B,D,E")
    parser.add_argument("--sample", type=int, default=0, help="stratified random sample size (0 = all)")
    args = parser.parse_args()

    rows = load(args.folder)
    if args.sample and args.sample < len(rows):
        rng = np.random.default_rng(7)
        share = sum(r["label"] for r in rows) / len(rows)
        n_scam = round(args.sample * share)
        scam = [r for r in rows if r["label"]]
        harmless = [r for r in rows if not r["label"]]
        rows = ([scam[i] for i in rng.choice(len(scam), n_scam, replace=False)]
                + [harmless[i] for i in rng.choice(len(harmless), args.sample - n_scam, replace=False)])
        print(f"stratified sample of {len(rows)} (seed 7)")
    y = np.array([r["label"] for r in rows])
    print(f"{len(rows)} dialogues: {int(y.sum())} scam, {int((1 - y).sum())} harmless")

    models = ROOT / "models"
    settings = Settings.from_env()
    urls = UrlChecker(BlockList.load(models))
    fast = FastModel.load(models)
    tactics = TacticModel.load(models)
    configs = {
        "A L1+L2": (Detector(settings, RuleEngine(), urls, fast), False),
        "B +tactics": (Detector(settings, RuleEngine(), urls, fast, tactic_model=tactics), False),
        "D +victim words": (Detector(settings, RuleEngine(), urls, fast), True),
        "E +tactics+victim": (Detector(settings, RuleEngine(), urls, fast, tactic_model=tactics), True),
    }
    wanted = set(args.configs.split(","))
    results = {}
    print(f"\n{'config':22s} {'recall':>6s} {'FPR':>6s} {'recHI':>6s} {'FPR_HI':>6s} {'ROC-AUC':>15s} {'PR-AUC':>6s} "
          f"{'R@1%':>5s} {'R@5%':>5s} {'R@10%':>6s} {'ms/dlg':>6s}")
    for name, (detector, use_self) in configs.items():
        if name.split()[0] not in wanted:
            continue
        start = time.perf_counter()
        verdicts = run(detector, rows, use_self)
        ms = (time.perf_counter() - start) * 1000 / len(rows)
        results[name] = verdicts
        p = np.array([v.probability for v in verdicts])
        flagged = np.array([v.level in FLAGGED for v in verdicts])
        high = np.array([v.level == "HIGH" for v in verdicts])
        lo, hi = bootstrap(y, p, roc_auc_score)
        print(f"{name:22s} {flagged[y == 1].mean():>6.2f} {flagged[y == 0].mean():>6.2f} {high[y == 1].mean():>6.2f} "
              f"{high[y == 0].mean():>6.2f} {roc_auc_score(y, p):>6.3f} [{lo:.3f}-{hi:.3f}] {average_precision_score(y, p):>6.3f} "
              f"{recall_at_fpr(y, p, 0.01):>5.2f} {recall_at_fpr(y, p, 0.05):>5.2f} {recall_at_fpr(y, p, 0.10):>6.2f} {ms:>6.0f}")

    first = next(iter(results))
    # Paired comparison with the first configuration: same bootstrap resamples for both.
    p0 = np.array([v.probability for v in results[first]])
    rng = np.random.default_rng(1)
    draws = [rng.integers(0, len(y), len(y)) for _ in range(500)]
    for name in list(results)[1:]:
        p1 = np.array([v.probability for v in results[name]])
        deltas = [roc_auc_score(y[i], p1[i]) - roc_auc_score(y[i], p0[i]) for i in draws]
        lo, hi = np.percentile(deltas, [2.5, 97.5])
        print(f"{name} vs {first}: ROC-AUC change {roc_auc_score(y, p1) - roc_auc_score(y, p0):+.3f} (paired 95% CI {lo:+.3f} to {hi:+.3f})")
    print(f"\nrecall >= MEDIUM by scam type ({', '.join(results)}):")
    types = collections.Counter(r["scam_type"] for r in rows if r["label"])
    for scam_type, count in types.most_common():
        idx = [i for i, r in enumerate(rows) if r["scam_type"] == scam_type]
        shares = " ".join(f"{np.mean([results[k][i].level in FLAGGED for i in idx]):>5.2f}" for k in results)
        print(f"  {scam_type:38s} n={count:>4d}  {shares}")

    for name in results:
        verdicts = results[name]
        fp_codes = collections.Counter(c for v, r in zip(verdicts, rows) if not r["label"] and v.level in FLAGGED for c in v.reasons)
        fn = sum(1 for v, r in zip(verdicts, rows) if r["label"] and v.level not in FLAGGED)
        print(f"\n{name}: reason codes on false alarms (top 8): {fp_codes.most_common(8)}; scams missed: {fn}")
    print(f"\nexample misses for {first}:")
    for v, r in list((v, r) for v, r in zip(results[first], rows) if r["label"] and v.level not in FLAGGED)[:3]:
        print(f"  {r['id']} [{r['scam_type']}] p={v.probability:.2f}: {' / '.join(r['others'][:2])[:160]}")


if __name__ == "__main__":
    main()
