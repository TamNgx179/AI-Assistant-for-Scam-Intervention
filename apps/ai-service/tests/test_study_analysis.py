"""The study analysis on SYNTHETIC data only: these tests check the statistics code, not the hypothesis."""
import csv

import numpy as np
import pytest

from training import study_analysis as sa

FIELDS = ["participant", "condition", "order", "ms_to_confirm", "background_count", "confirm_attempts",
          "account_pasted", "proceeded", "sent", "risk_level"]


def write(tmp_path, n, effect_ms, seed=1, drop=None):
    rng = np.random.default_rng(seed)
    path = tmp_path / "results.csv"
    with open(path, "w", newline="", encoding="utf-8") as handle:
        writer = csv.DictWriter(handle, FIELDS)
        writer.writeheader()
        for i in range(n):
            base = rng.normal(40_000, 8_000)
            order = "pressure_first" if i % 2 else "calm_first"
            for condition in ("calm", "pressure"):
                if drop == (i, condition):
                    continue
                shift = -effect_ms if condition == "pressure" else 0
                writer.writerow({
                    "participant": f"p{i:02d}", "condition": condition, "order": order,
                    "ms_to_confirm": int(max(2_000, base + shift + rng.normal(0, 4_000))),
                    "background_count": int(rng.integers(0, 3)), "confirm_attempts": 1,
                    "account_pasted": int(rng.random() < 0.3), "proceeded": int(condition == "pressure" or rng.random() < 0.5),
                    "sent": 0, "risk_level": "HIGH" if condition == "pressure" else "LOW",
                })
    return str(path)


def test_detects_a_built_in_effect(tmp_path):
    primary, secondary, _ = sa.analyze(sa.load(write(tmp_path, 24, effect_ms=12_000)))
    assert primary.p < 0.001 and "median diff -" in primary.effect
    flagged = next(r for r in secondary if r.measure == "flagged")
    assert flagged.p < 0.001


def test_no_effect_is_not_significant(tmp_path):
    primary, _, _ = sa.analyze(sa.load(write(tmp_path, 24, effect_ms=0, seed=3)))
    assert primary.p > 0.05


def test_incomplete_participants_are_dropped(tmp_path):
    data = sa.load(write(tmp_path, 10, effect_ms=5_000, drop=(3, "pressure")))
    assert len(data) == 9 and "p03" not in data


def test_missing_columns_are_rejected(tmp_path):
    path = tmp_path / "bad.csv"
    path.write_text("participant,condition\np1,calm\n", encoding="utf-8")
    with pytest.raises(SystemExit):
        sa.load(str(path))


def test_holm_is_monotone_and_not_below_raw():
    results = [sa.Result(m, 10, "", "", "", p) for m, p in (("a", 0.01), ("b", 0.04), ("c", 0.03))]
    sa.holm(results)
    assert all(r.p_adj >= r.p for r in results)
    assert sorted(r.p_adj for r in results) == [r.p_adj for r in sorted(results, key=lambda r: r.p)]


def test_power_table_is_sensible():
    table = dict(sa.power_table())
    assert table[0.8] < table[0.6] < table[0.4]
    assert 22 <= table[0.6] <= 28
