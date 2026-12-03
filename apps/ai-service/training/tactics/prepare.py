"""Builds the labelling files from the generated messages.

    python training/tactics/prepare.py

1. Reads data/raw_*.jsonl (written by generator agents, no labels).
2. Drops exact duplicates and near-duplicates (char 3-5-gram cosine > 0.9), keeping the first.
3. Writes data/messages.jsonl (id, batch, scenario, text): the master list.
4. Writes data/to_label_{1..4}.jsonl with only id and text, shuffled across batches, so labellers
   cannot tell from the batch or scenario name whether a message is a scam.
5. Writes data/to_label_B.jsonl: 300 messages, stratified by batch, for an independent second
   labeller (agreement), and review_sample.csv for human reviewers.
"""
from __future__ import annotations

import csv
import glob
import json
import random
import sys
from pathlib import Path

import numpy as np
from sklearn.feature_extraction.text import TfidfVectorizer

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parents[1]))
from ai_service.text import normalize  # noqa: E402

DATA = HERE / "data"
NEAR_DUP = 0.9
CHUNKS = 4
SAMPLE_B = 300


def main() -> None:
    rows = []
    for path in sorted(glob.glob(str(DATA / "raw_*.jsonl"))):
        rows += [json.loads(line) for line in open(path, encoding="utf-8") if line.strip()]
    plains = [normalize(r["text"], apply_mask=False).plain for r in rows]
    matrix = TfidfVectorizer(analyzer="char_wb", ngram_range=(3, 5), sublinear_tf=True).fit_transform(plains)

    kept: list[int] = []
    for i in range(len(rows)):
        if kept:
            sims = (matrix[i] @ matrix[kept].T).toarray()[0]
            if sims.max() > NEAR_DUP:
                continue
        kept.append(i)
    master = [rows[i] for i in kept]
    print(f"{len(rows)} generated, {len(master)} kept after removing duplicates")
    for batch in sorted({r["batch"] for r in rows}):
        print(f"  batch {batch}: {sum(r['batch'] == batch for r in master)}")

    with open(DATA / "messages.jsonl", "w", encoding="utf-8") as handle:
        for r in master:
            handle.write(json.dumps({k: r[k] for k in ("id", "batch", "scenario", "text")}, ensure_ascii=False) + "\n")

    rng = random.Random(20261128)
    shuffled = master[:]
    rng.shuffle(shuffled)
    size = -(-len(shuffled) // CHUNKS)
    for n in range(CHUNKS):
        with open(DATA / f"to_label_{n + 1}.jsonl", "w", encoding="utf-8") as handle:
            for r in shuffled[n * size:(n + 1) * size]:
                handle.write(json.dumps({"id": r["id"], "text": r["text"]}, ensure_ascii=False) + "\n")

    by_batch: dict[str, list[dict]] = {}
    for r in master:
        by_batch.setdefault(r["batch"], []).append(r)
    per = SAMPLE_B // len(by_batch)
    sample = [r for items in by_batch.values() for r in rng.sample(items, min(per, len(items)))]
    rest = [r for r in master if r not in sample]
    sample += rng.sample(rest, SAMPLE_B - len(sample))
    rng.shuffle(sample)
    with open(DATA / "to_label_B.jsonl", "w", encoding="utf-8") as handle:
        for r in sample:
            handle.write(json.dumps({"id": r["id"], "text": r["text"]}, ensure_ascii=False) + "\n")
    with open(HERE / "review_sample.csv", "w", encoding="utf-8-sig", newline="") as handle:
        writer = csv.writer(handle)
        writer.writerow(["id", "text", "urgency", "authority", "threat", "secrecy", "reward",
                         "money_request", "credential_request", "app_install", "note"])
        for r in sample:
            writer.writerow([r["id"], r["text"], *[""] * 9])
    print(f"wrote {CHUNKS} labelling chunks of up to {size}, a {len(sample)}-message agreement sample and review_sample.csv")


if __name__ == "__main__":
    main()
