"""L3 (new): fine-tuned ViSoBERT tactic classifier, 8 sigmoid outputs (ONNX INT8).

Same 8 tactics as the L4 LLM tagger and docs/tactic-annotation-guide.md. The model says which
tactics a message USES, not whether it is a scam: a parent asking for school fees urgently has
money_request and urgency. The fusion layer decides what the combination means.

Files, created by training/tactics/train_tactics.py and export_tactics.py:
    <model_dir>/tactics/model.int8.onnx, tokenizer.json, thresholds.json
If they are missing, loading returns None and the service runs without this layer.
"""
from __future__ import annotations

import json
import logging
from collections import OrderedDict
from pathlib import Path

import numpy as np

log = logging.getLogger(__name__)

TAGS = ("urgency", "authority", "threat", "secrecy", "reward", "money_request", "credential_request", "app_install")
PRESSURE = ("urgency", "authority", "threat", "secrecy", "reward")
REQUESTS = ("money_request", "credential_request", "app_install")
MAX_LEN = 128
PAD_ID = 1


class TacticModel:
    def __init__(self, session, tokenizer, thresholds: dict[str, float], cache_size: int = 2048) -> None:
        self._session = session
        self._tokenizer = tokenizer
        self.thresholds = thresholds
        self._cache: OrderedDict[str, np.ndarray] = OrderedDict()
        self._cache_size = cache_size

    @staticmethod
    def load(model_dir: Path) -> "TacticModel | None":
        folder = model_dir / "tactics"
        files = [folder / "model.int8.onnx", folder / "tokenizer.json", folder / "thresholds.json"]
        if not all(f.exists() for f in files):
            log.warning("tactic model not found in %s; running without it", folder)
            return None
        import onnxruntime as ort
        from tokenizers import Tokenizer

        options = ort.SessionOptions()
        options.intra_op_num_threads = 2
        session = ort.InferenceSession(str(files[0]), options, providers=["CPUExecutionProvider"])
        tokenizer = Tokenizer.from_file(str(files[1]))
        tokenizer.enable_truncation(max_length=MAX_LEN)
        tokenizer.enable_padding(pad_id=PAD_ID, pad_token="<pad>")
        thresholds = json.loads(files[2].read_text(encoding="utf-8"))
        model = TacticModel(session, tokenizer, {t: float(thresholds[t]) for t in TAGS})
        model.predict(["xin chào"])   # warm-up
        return model

    def predict(self, texts: list[str]) -> list[dict[str, float]]:
        """Per text, the probability of each tactic. Lines already seen come from a cache."""
        # Answers are built from this local dict, never re-read from the cache: adding new lines can
        # evict a line this same call already looked up.
        found: dict[str, np.ndarray] = {}
        for t in texts:
            if t in self._cache:
                self._cache.move_to_end(t)
                found[t] = self._cache[t]
        missing = list(dict.fromkeys(t for t in texts if t not in found))
        if missing:
            enc = self._tokenizer.encode_batch(missing)
            feed = {"input_ids": np.array([e.ids for e in enc], dtype=np.int64),
                    "attention_mask": np.array([e.attention_mask for e in enc], dtype=np.int64)}
            probs = 1.0 / (1.0 + np.exp(-self._session.run(None, feed)[0]))
            for text, row in zip(missing, probs):
                found[text] = row
                self._cache[text] = row
            while len(self._cache) > self._cache_size:
                self._cache.popitem(last=False)
        return [dict(zip(TAGS, (float(p) for p in found[t]))) for t in texts]

    def present(self, probs: dict[str, float]) -> set[str]:
        return {t for t in TAGS if probs[t] >= self.thresholds[t]}
