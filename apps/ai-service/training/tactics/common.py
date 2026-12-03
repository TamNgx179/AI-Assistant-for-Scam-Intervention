"""Data, split, metrics and baselines shared by train_tactics.py (GPU env) and evaluate_tactics.py
(service env, no torch). See train_tactics.py for what each piece does."""
from __future__ import annotations

import glob
import json
import sys
from pathlib import Path

import numpy as np
from sklearn.feature_extraction.text import TfidfVectorizer
from sklearn.linear_model import LogisticRegression
from sklearn.metrics import f1_score, precision_score, recall_score
from sklearn.model_selection import GroupShuffleSplit
from sklearn.pipeline import FeatureUnion

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
sys.path.insert(0, str(ROOT))
from ai_service.rules import RuleEngine  # noqa: E402
from ai_service.text import normalize  # noqa: E402

TAGS = ("urgency", "authority", "threat", "secrecy", "reward", "money_request", "credential_request", "app_install")
# The sentiment-tuned ViSoBERT was also compared as a starting point (val macro-F1 0.794 vs 0.801) and dropped.
CHECKPOINTS = {"base": "5CD-AI/visobert-14gb-corpus"}
# L1 rule codes -> tactic, for the rules baseline.
RULE_TO_TAG = {
    "URGENCY": "urgency", "IMPERSONATION": "authority", "THREAT": "threat", "SECRECY": "secrecy",
    "ISOLATION": "secrecy", "TASK_SCAM": "reward", "INVESTMENT": "reward", "PRIZE": "reward",
    "MONEY_REQUEST": "money_request", "SAFE_ACCOUNT": "money_request", "LOAN_FEE": "money_request",
    "ADVANCE_FEE": "money_request", "GIFTCARD_REQUEST": "money_request", "ACCOUNT_IN_CHAT": "money_request",
    "OTP_REQUEST": "credential_request", "REMOTE_APP": "app_install",
}
OUT = ROOT / "models" / "tactics"
MAX_LEN = 128
SEED = 13


def load():
    messages = {json.loads(l)["id"]: json.loads(l) for l in open(HERE / "data" / "messages.jsonl", encoding="utf-8") if l.strip()}
    labels = {}
    for path in sorted(glob.glob(str(HERE / "data" / "labels_A_*.jsonl"))):
        for line in open(path, encoding="utf-8"):
            if line.strip():
                row = json.loads(line)
                labels[row["id"]] = set(row["labels"])
    ids = [i for i in messages if i in labels]
    texts = [messages[i]["text"] for i in ids]
    y = np.array([[int(t in labels[i]) for t in TAGS] for i in ids])
    groups = np.array([f'{messages[i]["batch"]}:{messages[i]["scenario"]}' for i in ids])
    return ids, texts, y, groups


def split(groups):
    outer = GroupShuffleSplit(n_splits=1, test_size=0.2, random_state=SEED)
    trainval, test = next(outer.split(groups, groups=groups))
    inner = GroupShuffleSplit(n_splits=1, test_size=0.18, random_state=SEED)
    tr, va = next(inner.split(trainval, groups=groups[trainval]))
    return trainval[tr], trainval[va], test


def best_thresholds(y, p):
    out = []
    for j in range(y.shape[1]):
        grid = np.linspace(0.05, 0.95, 37)
        scores = [f1_score(y[:, j], p[:, j] >= t, zero_division=0) for t in grid]
        out.append(float(grid[int(np.argmax(scores))]))
    return np.array(out)


def report(y, pred):
    per = {t: {"precision": round(float(precision_score(y[:, j], pred[:, j], zero_division=0)), 3),
               "recall": round(float(recall_score(y[:, j], pred[:, j], zero_division=0)), 3),
               "f1": round(float(f1_score(y[:, j], pred[:, j], zero_division=0)), 3),
               "support": int(y[:, j].sum())} for j, t in enumerate(TAGS)}
    return {"macro_f1": round(float(f1_score(y, pred, average="macro", zero_division=0)), 3),
            "micro_f1": round(float(f1_score(y, pred, average="micro", zero_division=0)), 3),
            "exact_match": round(float((y == pred).all(1).mean()), 3), "per_tag": per}


# ---------------------------------------------------------------- baselines

def rules_baseline(texts):
    engine = RuleEngine()
    out = np.zeros((len(texts), len(TAGS)), dtype=int)
    for i, text in enumerate(texts):
        n = normalize(text)
        for hit in engine.match(n.plain, n.original.lower()):
            tag = RULE_TO_TAG.get(hit.code)
            if tag:
                out[i, TAGS.index(tag)] = 1
    return out


def tfidf_baseline(texts, y, tr, va, te):
    plain = [normalize(t).plain for t in texts]
    vec = FeatureUnion([("c", TfidfVectorizer(analyzer="char_wb", ngram_range=(2, 5), min_df=2, sublinear_tf=True)),
                        ("w", TfidfVectorizer(analyzer="word", ngram_range=(1, 2), sublinear_tf=True))])
    X = vec.fit_transform([plain[i] for i in tr])
    Xv, Xt = vec.transform([plain[i] for i in va]), vec.transform([plain[i] for i in te])
    pv, pt = np.zeros((len(va), len(TAGS))), np.zeros((len(te), len(TAGS)))
    for j in range(len(TAGS)):
        clf = LogisticRegression(C=4.0, max_iter=3000, class_weight="balanced").fit(X, y[tr, j])
        pv[:, j], pt[:, j] = clf.predict_proba(Xv)[:, 1], clf.predict_proba(Xt)[:, 1]
    th = best_thresholds(y[va], pv)
    return (pt >= th).astype(int)


