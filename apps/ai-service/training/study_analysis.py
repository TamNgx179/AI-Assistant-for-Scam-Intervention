"""Analysis for the pressure study (docs/pressure-study.md). Within-subject: each participant makes one
transfer under a calm request and one under a pressured request.

    python training/study_analysis.py results.csv
    python training/study_analysis.py --power            # sample size for the primary outcome

CSV columns (one row per participant and condition):
    participant, condition (calm | pressure), order (calm_first | pressure_first),
    ms_to_confirm, background_count, confirm_attempts, account_pasted (0/1),
    proceeded (0/1: the participant confirmed the transfer, before any intervention),
    sent (0/1: the money was finally released), risk_level (LOW | MEDIUM | HIGH | empty)

Primary outcome (decided before the study): ms_to_confirm, pressure vs calm, Wilcoxon signed-rank.
Everything else is secondary and Holm-corrected. Nothing here fabricates data: run it on real exports.
"""
from __future__ import annotations

import argparse
import csv
import sys
from dataclasses import dataclass
from math import comb

import numpy as np
from scipy import stats

CONTINUOUS = ("ms_to_confirm", "background_count", "confirm_attempts")
BINARY = ("account_pasted", "proceeded", "sent", "flagged")
PRIMARY = "ms_to_confirm"
REQUIRED = {"participant", "condition", "order", "ms_to_confirm", "background_count", "confirm_attempts",
            "account_pasted", "proceeded", "sent", "risk_level"}


@dataclass
class Result:
    measure: str
    n: int
    calm: str
    pressure: str
    effect: str
    p: float
    p_adj: float = float("nan")


def load(path: str) -> dict[str, dict[str, dict[str, float]]]:
    with open(path, encoding="utf-8-sig", newline="") as handle:
        reader = csv.DictReader(handle)
        missing = REQUIRED - set(reader.fieldnames or [])
        if missing:
            raise SystemExit(f"missing columns: {sorted(missing)}")
        rows = list(reader)
    data: dict[str, dict[str, dict[str, float]]] = {}
    for row in rows:
        condition = row["condition"].strip().lower()
        if condition not in ("calm", "pressure"):
            raise SystemExit(f"bad condition {row['condition']!r} for participant {row['participant']}")
        values = {k: float(row[k]) for k in CONTINUOUS}
        values.update({k: float(row[k]) for k in ("account_pasted", "proceeded", "sent")})
        values["flagged"] = 1.0 if row["risk_level"].strip().upper() in ("MEDIUM", "HIGH") else 0.0
        values["order_pressure_first"] = 1.0 if row["order"].strip().lower() == "pressure_first" else 0.0
        data.setdefault(row["participant"].strip(), {})[condition] = values
    incomplete = [p for p, c in data.items() if len(c) != 2]
    if incomplete:
        print(f"dropping participants without both conditions: {incomplete}", file=sys.stderr)
    return {p: c for p, c in data.items() if len(c) == 2}


def mcnemar_exact(b: int, c: int) -> float:
    n = b + c
    return 1.0 if n == 0 else min(1.0, 2 * sum(comb(n, i) for i in range(min(b, c) + 1)) / 2 ** n)


def paired_continuous(data, measure: str, rng: np.random.Generator) -> Result:
    calm = np.array([d["calm"][measure] for d in data.values()])
    pressure = np.array([d["pressure"][measure] for d in data.values()])
    diff = pressure - calm
    if np.all(diff == 0):
        p = 1.0
        rbc = 0.0
    else:
        test = stats.wilcoxon(pressure, calm, zero_method="wilcox", alternative="two-sided")
        p = float(test.pvalue)
        nonzero = diff[diff != 0]
        ranks = stats.rankdata(np.abs(nonzero))
        rbc = float((ranks[nonzero > 0].sum() - ranks[nonzero < 0].sum()) / ranks.sum())   # rank-biserial
    boots = [np.median(rng.choice(diff, size=len(diff), replace=True)) for _ in range(5000)]
    lo, hi = np.percentile(boots, [2.5, 97.5])
    return Result(measure, len(diff), f"median {np.median(calm):.0f}", f"median {np.median(pressure):.0f}",
                  f"median diff {np.median(diff):.0f} (95% CI {lo:.0f} to {hi:.0f}), r = {rbc:.2f}", p)


def paired_binary(data, measure: str) -> Result:
    calm = np.array([d["calm"][measure] for d in data.values()], dtype=int)
    pressure = np.array([d["pressure"][measure] for d in data.values()], dtype=int)
    only_pressure = int(((pressure == 1) & (calm == 0)).sum())
    only_calm = int(((pressure == 0) & (calm == 1)).sum())
    return Result(measure, len(calm), f"{calm.mean():.2f}", f"{pressure.mean():.2f}",
                  f"discordant: pressure-only {only_pressure}, calm-only {only_calm}", mcnemar_exact(only_pressure, only_calm))


def holm(results: list[Result]) -> None:
    order = sorted(range(len(results)), key=lambda i: results[i].p)
    running = 0.0
    for rank, i in enumerate(order):
        running = max(running, min(1.0, (len(results) - rank) * results[i].p))
        results[i].p_adj = running


def order_effect(data) -> str:
    """Carry-over check: is the pressure-minus-calm difference in the primary outcome different
    between participants who had pressure first and those who had calm first?"""
    first = [d["pressure"][PRIMARY] - d["calm"][PRIMARY] for d in data.values() if d["calm"]["order_pressure_first"]]
    second = [d["pressure"][PRIMARY] - d["calm"][PRIMARY] for d in data.values() if not d["calm"]["order_pressure_first"]]
    if len(first) < 2 or len(second) < 2:
        return "order effect: not enough participants in each order"
    p = stats.mannwhitneyu(first, second, alternative="two-sided").pvalue
    return f"order effect on {PRIMARY} difference (Mann-Whitney, pressure-first n={len(first)} vs calm-first n={len(second)}): p = {p:.3f}"


def analyze(data, seed: int = 0) -> tuple[Result, list[Result], str]:
    rng = np.random.default_rng(seed)
    primary = paired_continuous(data, PRIMARY, rng)
    secondary = [paired_continuous(data, m, rng) for m in CONTINUOUS if m != PRIMARY]
    secondary += [paired_binary(data, m) for m in BINARY]
    holm(secondary)
    return primary, secondary, order_effect(data)


def power_table(effects=(0.4, 0.5, 0.6, 0.8), alpha: float = 0.05) -> list[tuple[float, int]]:
    """Participants needed for 80% power, paired t-test (Wilcoxon needs about 5% more)."""
    out = []
    for d in effects:
        n = 4
        while True:
            df = n - 1
            t_crit = stats.t.ppf(1 - alpha / 2, df)
            power = 1 - stats.nct.cdf(t_crit, df, d * np.sqrt(n)) + stats.nct.cdf(-t_crit, df, d * np.sqrt(n))
            if power >= 0.8:
                break
            n += 1
        out.append((d, int(np.ceil(n * 1.05))))
    return out


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("csv", nargs="?")
    parser.add_argument("--power", action="store_true")
    args = parser.parse_args()
    if args.power or not args.csv:
        print("participants for 80% power, two-sided alpha 0.05 (paired, +5% for Wilcoxon):")
        for d, n in power_table():
            print(f"  effect size d = {d:.1f}: {n}")
        if not args.csv:
            return
    data = load(args.csv)
    if len(data) < 6:
        raise SystemExit(f"only {len(data)} complete participants; need at least 6 for a signed-rank test")
    primary, secondary, order = analyze(data)
    print(f"{len(data)} participants\n\nPRIMARY ({PRIMARY}, Wilcoxon signed-rank)")
    print(f"  calm {primary.calm}, pressure {primary.pressure}; {primary.effect}; p = {primary.p:.4f}")
    print("\nSECONDARY (Holm-corrected)")
    for r in secondary:
        print(f"  {r.measure:18s} calm {r.calm:>12s}  pressure {r.pressure:>12s}  {r.effect};  p = {r.p:.4f}, Holm p = {r.p_adj:.4f}")
    print(f"\n{order}")
    print("\n'flagged' = the AI marked the transfer MEDIUM or HIGH: does the system notice the pressure trials?")


if __name__ == "__main__":
    main()
