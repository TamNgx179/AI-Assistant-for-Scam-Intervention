"""Exports the fine-tuned tactic model (models/tactics/hf) to ONNX INT8 for the service and checks that
quantization does not change its decisions.

    .venv-train/Scripts/python training/tactics/export_tactics.py

Writes models/tactics/{model.int8.onnx, export.json}; keeps tokenizer.json and thresholds.json.
Uses per-channel dynamic quantization of MatMul weights only, the variant that drifted least for
an earlier ViSoBERT export.
"""
from __future__ import annotations

import json
import sys
from pathlib import Path

import numpy as np
import onnxruntime as ort
import torch
from onnxruntime.quantization import QuantType, quantize_dynamic
from tokenizers import Tokenizer
from transformers import AutoModelForSequenceClassification

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parents[1]))
from training.tactics.train_tactics import TAGS, load, split  # noqa: E402

OUT = HERE.parents[1] / "models" / "tactics"


def main() -> int:
    tok = Tokenizer.from_file(str(OUT / "tokenizer.json"))
    tok.enable_truncation(max_length=128)
    tok.enable_padding(pad_id=1, pad_token="<pad>")
    thresholds = json.loads((OUT / "thresholds.json").read_text(encoding="utf-8"))
    th = np.array([thresholds[t] for t in TAGS])
    model = AutoModelForSequenceClassification.from_pretrained(OUT / "hf", use_kernels=False).eval()

    sample = tok.encode_batch(["Anh chuyển giúp em 5 triệu gấp nhé", "Cuối tuần đi cà phê không?"])
    ids = torch.tensor([e.ids for e in sample])
    mask = torch.tensor([e.attention_mask for e in sample])
    fp32 = OUT / "model.fp32.onnx"
    torch.onnx.export(
        model, (ids, mask), str(fp32), input_names=["input_ids", "attention_mask"], output_names=["logits"],
        dynamic_axes={"input_ids": {0: "batch", 1: "seq"}, "attention_mask": {0: "batch", 1: "seq"}, "logits": {0: "batch"}},
        opset_version=17, dynamo=False,
    )
    int8 = OUT / "model.int8.onnx"
    quantize_dynamic(str(fp32), str(int8), weight_type=QuantType.QInt8, per_channel=True, op_types_to_quantize=["MatMul"])

    _, texts, _, groups = load()
    _, _, te = split(groups)
    test_texts = [texts[i] for i in te]
    session = ort.InferenceSession(str(int8), providers=["CPUExecutionProvider"])
    ref, got = [], []
    for k in range(0, len(test_texts), 32):
        enc = tok.encode_batch(test_texts[k:k + 32])
        a = np.array([e.ids for e in enc], dtype=np.int64)
        m = np.array([e.attention_mask for e in enc], dtype=np.int64)
        with torch.no_grad():
            ref.append(torch.sigmoid(model(input_ids=torch.tensor(a), attention_mask=torch.tensor(m)).logits).numpy())
        got.append(1 / (1 + np.exp(-session.run(None, {"input_ids": a, "attention_mask": m})[0])))
    ref, got = np.concatenate(ref), np.concatenate(got)
    report = {
        "messages": len(test_texts),
        "max_abs_prob_diff": round(float(np.abs(ref - got).max()), 4),
        "mean_abs_prob_diff": round(float(np.abs(ref - got).mean()), 4),
        "decision_agreement": round(float(((ref >= th) == (got >= th)).mean()), 4),
        "int8_mb": round(int8.stat().st_size / 1e6, 1),
        "fp32_mb": round(fp32.stat().st_size / 1e6, 1),
    }
    fp32.unlink()
    (OUT / "export.json").write_text(json.dumps(report, indent=2), encoding="utf-8")
    print(json.dumps(report, indent=2))
    return 0


if __name__ == "__main__":
    sys.exit(main())
