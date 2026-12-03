"""Trains the L2 fast text model and writes models/fast.joblib plus models/fast.metrics.json.

    python training/train_fast.py

Cross-validation is grouped by scenario: each fold tests on scenarios the model never saw. The old
configuration (v1: no original-text view, no calibration) is scored on the same data for comparison.
"""
from __future__ import annotations

import json
import sys
from pathlib import Path

import joblib
import numpy as np
from sklearn.linear_model import LogisticRegression
from sklearn.metrics import average_precision_score, brier_score_loss, roc_auc_score
from sklearn.model_selection import GroupKFold

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from ai_service.fast_model import FastModel, join, make_pipeline  # noqa: E402
from ai_service.text import normalize  # noqa: E402
from training.dataset import build  # noqa: E402

MODELS = Path(__file__).resolve().parents[1] / "models"


def oof_scores(rows_text, y, groups, with_original):
    scores = np.zeros(len(y))
    for train, test in GroupKFold(n_splits=5).split(rows_text, y, groups):
        model = make_pipeline(with_original).fit([rows_text[i] for i in train], y[train])
        scores[test] = model.decision_function([rows_text[i] for i in test])
    return scores


def ece(y, p, bins=10):
    edges = np.linspace(0, 1, bins + 1)
    total = 0.0
    for lo, hi in zip(edges[:-1], edges[1:]):
        mask = (p >= lo) & (p < hi if hi < 1 else p <= hi)
        if mask.any():
            total += mask.mean() * abs(p[mask].mean() - y[mask].mean())
    return float(total)


def main() -> None:
    rows = build()
    texts = [join(normalize(r.text, apply_mask=False).plain, r.text) for r in rows]   # rows are already masked
    y = np.array([r.label for r in rows])
    groups = np.array([r.group for r in rows])

    sigmoid = lambda s: 1 / (1 + np.exp(-s))
    v1 = oof_scores(texts, y, groups, with_original=False)
    v2 = oof_scores(texts, y, groups, with_original=True)

    # Keep the extra original-text view only if it earns its place on grouped CV.
    use_original = average_precision_score(y, v2) > average_precision_score(y, v1) + 0.005
    chosen = v2 if use_original else v1

    # Platt scaling fitted on out-of-fold scores of the chosen configuration.
    platt = LogisticRegression(C=1e6).fit(chosen.reshape(-1, 1), y)
    a, b = float(platt.coef_[0][0]), float(platt.intercept_[0])
    calibrated = sigmoid(a * chosen + b)

    def block(scores, probs):
        return {
            "roc_auc": round(float(roc_auc_score(y, scores)), 4),
            "pr_auc": round(float(average_precision_score(y, scores)), 4),
            "brier": round(float(brier_score_loss(y, probs)), 4),
            "ece": round(ece(y, probs), 4),
        }

    metrics = {
        "rows": len(rows), "scenarios": int(len(set(groups))), "cv": "5-fold grouped by scenario",
        "v1_plain_char_word_uncalibrated": block(v1, sigmoid(v1)),
        "v2_plus_original_view_uncalibrated": block(v2, sigmoid(v2)),
        "chosen": {"with_original_view": bool(use_original), **block(chosen, calibrated), "calibration": "platt on out-of-fold scores"},
        "platt": {"a": round(a, 4), "b": round(b, 4)},
        "note": "synthetic data; do not read as production quality",
    }
    final = make_pipeline(with_original=use_original).fit(texts, y)
    MODELS.mkdir(exist_ok=True)
    joblib.dump(FastModel(final, (a, b)), MODELS / "fast.joblib", compress=3)
    (MODELS / "fast.metrics.json").write_text(json.dumps(metrics, indent=2), encoding="utf-8")
    print(json.dumps(metrics, indent=2))


if __name__ == "__main__":
    main()