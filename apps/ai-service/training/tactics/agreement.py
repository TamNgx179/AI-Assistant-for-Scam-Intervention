"""Inter-annotator agreement per tactic label (Cohen's kappa).

    python training/tactics/agreement.py                       # labeller A vs labeller B (agents)
    python training/tactics/agreement.py --human review.csv    # a human-filled review_sample.csv vs A

A kappa below 0.7 means the label is not defined clearly enough to trust its F1 score: fix the
guide (docs/tactic-annotation-guide.md) and relabel before relying on it.
"""
from __future__ import annotations

import argparse
import csv
import glob
import json
from pathlib import Path

from sklearn.metrics import cohen_kappa_score

DATA = Path(__file__).resolve().parent / "data"
TAGS = ("urgency", "authority", "threat", "secrecy", "reward", "money_request", "credential_request", "app_install")
THRESHOLD = 0.7


def read_jsonl_labels(paths) -> dict[str, set[str]]:
    out: dict[str, set[str]] = {}
    for path in paths:
        for line in open(path, encoding="utf-8"):
            if line.strip():
                row = json.loads(line)
                out[row["id"]] = set(row["labels"])
    return out


def read_csv_labels(path: str) -> dict[str, set[str]]:
    out = {}
    with open(path, encoding="utf-8-sig", newline="") as handle:
        for row in csv.DictReader(handle):
            out[row["id"]] = {t for t in TAGS if str(row.get(t, "")).strip().lower() in ("1", "x", "true", "yes", "có")}
    return out


def compare(a: dict[str, set[str]], b: dict[str, set[str]]) -> list[tuple[str, int, int, float, float]]:
    ids = sorted(set(a) & set(b))
    rows = []
    for tag in TAGS:
        x = [int(tag in a[i]) for i in ids]
        y = [int(tag in b[i]) for i in ids]
        agree = sum(p == q for p, q in zip(x, y)) / len(ids)
        kappa = cohen_kappa_score(x, y) if len(set(x) | set(y)) > 1 else 1.0
        rows.append((tag, sum(x), sum(y), agree, kappa))
    return rows


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--human", help="review_sample.csv filled in by a person")
    args = parser.parse_args()
    a = read_jsonl_labels(sorted(glob.glob(str(DATA / "labels_A_*.jsonl"))))
    if args.human:
        b, name = read_csv_labels(args.human), "human"
    else:
        b, name = read_jsonl_labels([DATA / "labels_B.jsonl"]), "labeller B"
    ids = set(a) & set(b)
    print(f"labeller A vs {name}: {len(ids)} shared messages\n")
    print(f"{'label':20s} {'A':>4s} {name[:10]:>10s} {'agree':>6s} {'kappa':>6s}")
    for tag, na, nb, agree, kappa in compare(a, b):
        flag = "" if kappa >= THRESHOLD else "  < 0.7: tighten the guide"
        print(f"{tag:20s} {na:>4d} {nb:>10d} {agree:>6.2f} {kappa:>6.2f}{flag}")
    exact = sum(a[i] == b[i] for i in ids) / len(ids)
    print(f"\nmessages with identical label sets: {exact:.2f}")


if __name__ == "__main__":
    main()
