"""Fine-tunes ViSoBERT for multi-label manipulation-tactic classification (8 sigmoid outputs) and
compares it with two baselines on the same held-out split.

    .venv-train/Scripts/python training/tactics/train_tactics.py [--epochs 6]

Data: data/messages.jsonl + data/labels_A_*.jsonl (generated and labelled by separate agents, see
docs/tactic-annotation-guide.md). The split is by scenario (batch + scenario name): test messages
come from scenarios the model never saw in training.

Baselines on the same test split:
  rules   L1 rule codes mapped to the 8 tactics (no training)
  tfidf   TF-IDF character + word n-grams, one logistic regression per tactic
The ViSoBERT checkpoint with the best validation macro-F1 is saved to models/tactics/hf/.
Thresholds are chosen per tactic on validation and applied unchanged to test.
"""
from __future__ import annotations

import argparse
import json
import math
import random
import sys
import time
from pathlib import Path

import numpy as np
import torch
from huggingface_hub import hf_hub_download
from tokenizers import Tokenizer
from sklearn.metrics import f1_score
from transformers import AutoModelForSequenceClassification, get_linear_schedule_with_warmup

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
sys.path.insert(0, str(ROOT))

from training.tactics.common import (  # noqa: E402
    CHECKPOINTS, MAX_LEN, OUT, SEED, TAGS, best_thresholds, load, report, rules_baseline, split, tfidf_baseline,
)


# ---------------------------------------------------------------- ViSoBERT

def tokenizer_for(model_id):
    tok = Tokenizer.from_file(hf_hub_download(model_id, "tokenizer.json"))
    tok.enable_truncation(max_length=MAX_LEN)
    tok.enable_padding(pad_id=1, pad_token="<pad>")
    return tok


def batches(tok, texts, labels, size, shuffle, rng):
    order = list(range(len(texts)))
    if shuffle:
        rng.shuffle(order)
    for k in range(0, len(order), size):
        idx = order[k:k + size]
        enc = tok.encode_batch([texts[i] for i in idx])
        yield (torch.tensor([e.ids for e in enc]), torch.tensor([e.attention_mask for e in enc]),
               torch.tensor(labels[idx], dtype=torch.float32) if labels is not None else None)


@torch.no_grad()
def predict(model, tok, texts, device):
    model.eval()
    out = []
    for ids, mask, _ in batches(tok, texts, None, 64, False, None):
        with torch.autocast("cuda", dtype=torch.float16, enabled=device == "cuda"):
            logits = model(input_ids=ids.to(device), attention_mask=mask.to(device)).logits
        out.append(torch.sigmoid(logits.float()).cpu().numpy())
    return np.concatenate(out)


def finetune(model_id, texts, y, tr, va, epochs, device):
    torch.manual_seed(SEED)
    rng = random.Random(SEED)
    tok = tokenizer_for(model_id)
    model = AutoModelForSequenceClassification.from_pretrained(
        model_id, num_labels=len(TAGS), problem_type="multi_label_classification", ignore_mismatched_sizes=True,
        use_kernels=False,   # never download and run kernel code from the Hub
    ).to(device)
    pos = y[tr].sum(0)
    pos_weight = torch.tensor(np.clip((len(tr) - pos) / np.maximum(pos, 1), 1.0, 10.0), dtype=torch.float32, device=device)
    loss_fn = torch.nn.BCEWithLogitsLoss(pos_weight=pos_weight)
    optimizer = torch.optim.AdamW(model.parameters(), lr=3e-5, weight_decay=0.01)
    steps = epochs * math.ceil(len(tr) / 16)
    scheduler = get_linear_schedule_with_warmup(optimizer, int(0.1 * steps), steps)
    scaler = torch.amp.GradScaler("cuda", enabled=device == "cuda")
    train_texts, val_texts = [texts[i] for i in tr], [texts[i] for i in va]
    best = (-1.0, None, None, 0)
    for epoch in range(epochs):
        model.train()
        for ids, mask, labels in batches(tok, train_texts, y[tr], 16, True, rng):
            optimizer.zero_grad()
            with torch.autocast("cuda", dtype=torch.float16, enabled=device == "cuda"):
                logits = model(input_ids=ids.to(device), attention_mask=mask.to(device)).logits
            loss = loss_fn(logits.float(), labels.to(device))
            scaler.scale(loss).backward()
            scaler.unscale_(optimizer)
            torch.nn.utils.clip_grad_norm_(model.parameters(), 1.0)
            scaler.step(optimizer)
            scaler.update()
            scheduler.step()
        pv = predict(model, tok, val_texts, device)
        th = best_thresholds(y[va], pv)
        macro = f1_score(y[va], pv >= th, average="macro", zero_division=0)
        print(f"  {model_id} epoch {epoch + 1}: val macro-F1 {macro:.3f}", flush=True)
        if macro > best[0]:
            best = (macro, {k: v.detach().cpu().clone() for k, v in model.state_dict().items()}, th, epoch + 1)
    model.load_state_dict(best[1])
    return model, tok, best[2], best[0], best[3]


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--epochs", type=int, default=6)
    parser.add_argument("--models", default="base")
    args = parser.parse_args()
    device = "cuda" if torch.cuda.is_available() else "cpu"

    ids, texts, y, groups = load()
    tr, va, te = split(groups)
    print(f"{len(ids)} messages; train {len(tr)}, val {len(va)}, test {len(te)}; "
          f"{len(set(groups))} scenarios ({len(set(groups[te]))} only in test); device {device}")
    print("test positives per tactic:", dict(zip(TAGS, y[te].sum(0).tolist())))

    results = {"split": {"train": len(tr), "val": len(va), "test": len(te), "seed": SEED,
                         "test_scenarios": sorted(set(groups[te]))}}
    results["rules"] = report(y[te], rules_baseline([texts[i] for i in te]))
    results["tfidf"] = report(y[te], tfidf_baseline(texts, y, tr, va, te))

    best_name, best_val, saved = None, -1.0, None
    for name in args.models.split(","):
        start = time.time()
        model, tok, th, val_macro, epoch = finetune(CHECKPOINTS[name], texts, y, tr, va, args.epochs, device)
        pt = predict(model, tok, [texts[i] for i in te], device)
        results[f"visobert_{name}"] = {**report(y[te], (pt >= th).astype(int)), "val_macro_f1": round(float(val_macro), 3),
                                       "best_epoch": epoch, "minutes": round((time.time() - start) / 60, 1)}
        if val_macro > best_val:
            best_name, best_val, saved = name, val_macro, (model, th)
        else:
            del model
        torch.cuda.empty_cache()

    model, th = saved
    OUT.mkdir(parents=True, exist_ok=True)
    model.save_pretrained(OUT / "hf")
    (OUT / "tokenizer.json").write_bytes(Path(hf_hub_download(CHECKPOINTS[best_name], "tokenizer.json")).read_bytes())
    (OUT / "thresholds.json").write_text(json.dumps(dict(zip(TAGS, [round(float(t), 3) for t in th])), indent=2), encoding="utf-8")
    results["chosen"] = {"checkpoint": CHECKPOINTS[best_name], "chosen_on": "validation macro-F1"}
    (OUT / "metrics.json").write_text(json.dumps(results, indent=2, ensure_ascii=False), encoding="utf-8")

    print(f"\n{'test (unseen scenarios)':26s} {'macro-F1':>9s} {'micro-F1':>9s} {'exact':>6s}")
    for key in [k for k in results if k not in ("split", "chosen")]:
        r = results[key]
        print(f"{key:26s} {r['macro_f1']:>9.3f} {r['micro_f1']:>9.3f} {r['exact_match']:>6.3f}")
    print(f"\nper-tactic F1 on test:")
    keys = [k for k in results if k not in ("split", "chosen")]
    print(f"{'tactic':20s} " + " ".join(f"{k[:18]:>18s}" for k in keys) + f" {'support':>8s}")
    for t in TAGS:
        print(f"{t:20s} " + " ".join(f"{results[k]['per_tag'][t]['f1']:>18.3f}" for k in keys) + f" {results[keys[0]]['per_tag'][t]['support']:>8d}")
    print(f"\nsaved {CHECKPOINTS[best_name]} fine-tune to {OUT}")


if __name__ == "__main__":
    main()
