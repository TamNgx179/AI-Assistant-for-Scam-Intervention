"""Tactic model layer: loading, caching, fusion features and detector wiring. Uses a fake ONNX
session, so the tests do not need the trained model files."""
from dataclasses import replace

import numpy as np

from ai_service.config import Settings
from ai_service.detector import Detector
from ai_service.fusion import LOW, WEIGHTS, LineSignals, fuse, scaled_weights
from ai_service.rules import RuleEngine
from ai_service.tactics import TAGS, TacticModel
from ai_service.urls import UrlChecker


class FakeTokenizer:
    def encode_batch(self, texts):
        class Enc:
            def __init__(self, text):
                self.ids = [0, len(text) % 7, 2]
                self.attention_mask = [1, 1, 1]
        return [Enc(t) for t in texts]


class FakeSession:
    """Logits: strong money_request + urgency when the text contains 'gấp', nothing otherwise."""
    def __init__(self):
        self.calls = 0
        self.texts = []

    def run(self, _, feed):
        self.calls += 1
        rows = []
        for text in self.texts[: len(feed["input_ids"])]:
            row = np.full(len(TAGS), -6.0)
            if "gấp" in text:
                row[TAGS.index("money_request")] = 6.0
                row[TAGS.index("urgency")] = 6.0
            rows.append(row)
        self.texts = self.texts[len(feed["input_ids"]):]
        return [np.array(rows)]


def fake_model():
    session = FakeSession()
    model = TacticModel(session, FakeTokenizer(), {t: 0.5 for t in TAGS})
    original = model.predict

    def predict(texts):
        session.texts = list(dict.fromkeys(t for t in texts if t not in model._cache))
        return original(texts)
    model.predict = predict
    return model, session


def test_predict_returns_probabilities_and_caches():
    model, session = fake_model()
    first = model.predict(["Chuyển gấp cho em", "Đi cà phê không"])
    assert first[0]["money_request"] > 0.99 and first[1]["money_request"] < 0.01
    assert model.present(first[0]) == {"money_request", "urgency"}
    model.predict(["Chuyển gấp cho em"])
    assert session.calls == 1   # second call served from the cache


def test_load_returns_none_without_files(tmp_path):
    assert TacticModel.load(tmp_path) is None


def test_tactic_features_need_pressure_and_request_together():
    only_request = fuse([LineSignals(tactics={**{t: 0.0 for t in TAGS}, "money_request": 0.95})])
    both = fuse([LineSignals(tactics={**{t: 0.0 for t in TAGS}, "money_request": 0.95, "secrecy": 0.95})])
    assert both.contributions["tactic_pressure_x_request"] > 0.8
    assert only_request.contributions.get("tactic_pressure_x_request", 0) == 0
    assert both.probability > only_request.probability


def test_tactic_evidence_is_capped():
    line = LineSignals(tactics={t: 1.0 for t in TAGS})
    assert fuse([line]).contributions["tactic_evidence"] == 4.0


def test_scale_zero_switches_the_tactic_weights_off():
    weights = scaled_weights(0.0)
    assert weights["tactic_evidence"] == 0 and weights["tactic_pressure_x_request"] == 0
    assert weights["rule_evidence"] == WEIGHTS["rule_evidence"]
    line = LineSignals(tactics={t: 1.0 for t in TAGS})
    assert fuse([line], weights=weights).level == LOW


def test_detector_uses_the_tactic_model_and_reports_codes():
    model, _ = fake_model()
    settings = replace(Settings.from_env(), tactic_weight_scale=1.0)
    detector = Detector(settings, RuleEngine(), UrlChecker(), None, tactic_model=model)
    verdict = detector.analyze_conversation([("Chuyển gấp cho em nhé", 0)])
    assert {"TACTIC_MONEY_REQUEST", "TACTIC_URGENCY"} <= set(verdict.reasons)
    without = Detector(settings, RuleEngine(), UrlChecker(), None)
    assert verdict.probability > without.analyze_conversation([("Chuyển gấp cho em nhé", 0)]).probability


def test_broken_tactic_model_contributes_nothing():
    class Broken:
        thresholds = {t: 0.5 for t in TAGS}
        def predict(self, texts):
            raise RuntimeError("boom")
    detector = Detector(Settings.from_env(), RuleEngine(), UrlChecker(), None, tactic_model=Broken())
    plain = Detector(Settings.from_env(), RuleEngine(), UrlChecker(), None)
    text = [("Chuyển gấp cho em nhé", 0)]
    assert detector.analyze_conversation(text).probability == plain.analyze_conversation(text).probability


def test_cache_eviction_inside_one_call_does_not_lose_answers():
    """Regression: a full cache could evict a line looked up earlier in the same call (KeyError)."""
    model, session = fake_model()
    model._cache_size = 2
    model.predict(["a gấp", "b"])                     # cache full
    out = model.predict(["a gấp", "c", "d", "e"])     # three new lines evict "a gấp" mid-call
    assert len(out) == 4 and out[0]["money_request"] > 0.99
    assert len(model._cache) <= 2


def test_thresholds_follow_whether_the_tactic_model_is_loaded(tmp_path):
    from ai_service.fusion import T_HIGH, T_HIGH_TACTICS, T_MEDIUM, T_MEDIUM_TACTICS
    model, _ = fake_model()
    with_model = Detector(Settings.from_env(), RuleEngine(), UrlChecker(), None, tactic_model=model)
    without = Detector(Settings.from_env(), RuleEngine(), UrlChecker(), None)
    assert with_model._thresholds == (T_MEDIUM_TACTICS, T_HIGH_TACTICS)
    assert without._thresholds == (T_MEDIUM, T_HIGH)
    # Default settings ask for the model; with no model files the service falls back to L1+L2 thresholds.
    fallback = Detector.build(replace(Settings.from_env(), model_dir=tmp_path))
    assert fallback.tactic_model is None and fallback._thresholds == (T_MEDIUM, T_HIGH)
