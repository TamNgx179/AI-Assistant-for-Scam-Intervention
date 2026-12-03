"""L2: TF-IDF (character and word n-grams) + logistic regression, with calibrated output.

The model reads two views of each line: the normalized text without diacritics (robust to typing
without accents) and the lower-cased original with diacritics (tones carry meaning). Its raw score
goes through a Platt sigmoid fitted on out-of-fold predictions, so the number the fusion layer
receives behaves like a probability.

Trained by training/train_fast.py into <model_dir>/fast.joblib. If the file is missing the layer is
simply absent and the fusion works without it.
"""
from __future__ import annotations

import logging
import math
from pathlib import Path

import joblib
from sklearn.base import BaseEstimator, TransformerMixin
from sklearn.feature_extraction.text import TfidfVectorizer
from sklearn.linear_model import LogisticRegression
from sklearn.pipeline import FeatureUnion, Pipeline

log = logging.getLogger(__name__)
SEP = "\x1f"


class Column(BaseEstimator, TransformerMixin):
    """Picks one view out of "plain<SEP>original"."""

    def __init__(self, index: int = 0) -> None:
        self.index = index

    def fit(self, X, y=None):
        return self

    def transform(self, X):
        return [x.split(SEP)[self.index] for x in X]


def join(plain: str, original: str) -> str:
    return plain + SEP + original.lower().replace(SEP, " ")


def make_pipeline(with_original: bool = True, c: float = 4.0) -> Pipeline:
    parts = [
        ("char", Pipeline([("c", Column(0)), ("v", TfidfVectorizer(analyzer="char_wb", ngram_range=(2, 5), min_df=2, sublinear_tf=True))])),
        ("word", Pipeline([("c", Column(0)), ("v", TfidfVectorizer(analyzer="word", ngram_range=(1, 2), min_df=1, sublinear_tf=True))])),
    ]
    if with_original:
        parts.append(("char_orig", Pipeline([("c", Column(1)), ("v", TfidfVectorizer(analyzer="char_wb", ngram_range=(2, 4), min_df=2, sublinear_tf=True))])))
    return Pipeline([("features", FeatureUnion(parts)), ("clf", LogisticRegression(C=c, max_iter=3000, class_weight="balanced"))])


class FastModel:
    def __init__(self, pipeline: Pipeline, platt: tuple[float, float] | None = None) -> None:
        self._pipeline = pipeline
        self._platt = platt

    @staticmethod
    def load(model_dir: Path) -> "FastModel | None":
        path = model_dir / "fast.joblib"
        if not path.exists():
            log.warning("fast model not found at %s; running without L2", path)
            return None
        return joblib.load(path)

    def predict(self, plain_texts: list[str], original_texts: list[str] | None = None) -> list[float]:
        if not plain_texts:
            return []
        originals = original_texts if original_texts is not None else plain_texts
        rows = [join(p, o) for p, o in zip(plain_texts, originals)]
        scores = self._pipeline.decision_function(rows)
        if self._platt is None:
            return [1.0 / (1.0 + math.exp(-float(s))) for s in scores]
        a, b = self._platt
        return [1.0 / (1.0 + math.exp(-(a * float(s) + b))) for s in scores]