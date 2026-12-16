"""
Iteration 5: Multi-Seed Statistical Confidence Interval Benchmark (5 Seeds).

Evaluates 5 independent random seeds (bootstrap samples of 25,000 queries at capacity=1000)
across LRU, LFU, LFU-DA, GDSF, and Semantic Density + Cost on both Stationary and Topic-Drifting
workloads to report Mean +/- Std and 95% Confidence Intervals for the IEEE/Springer paper.

Outputs:
- benchmarks/results/multiseed_stats.csv
"""

from __future__ import annotations

from pathlib import Path
import numpy as np
import pandas as pd

from evaluate_cache import (
    ARENA_CSV,
    RESULTS_DIR,
    build_topic_drifting_workload,
    load_or_compute_embeddings,
    run_single_simulation,
)

SEEDS = [42, 43, 44, 45, 46]
SAMPLE_SIZE = 25_000
CAPACITY = 1_000
POLICIES = ["lru", "lfu", "lfu_da", "gdsf", "semantic_density"]


def summarize_ci(values: list[float]) -> tuple[float, float, float]:
    arr = np.asarray(values, dtype=float)
    mean = float(np.mean(arr))
    std = float(np.std(arr, ddof=1)) if len(arr) > 1 else 0.0
    ci95 = 1.96 * std / np.sqrt(len(arr))
    return round(mean, 2), round(std, 2), round(float(ci95), 2)


def main() -> None:
    RESULTS_DIR.mkdir(parents=True, exist_ok=True)
    df = pd.read_csv(ARENA_CSV)
    unique_embs, inverse_idx = load_or_compute_embeddings(df)

    raw_rows = []
    for seed in SEEDS:
        rng = np.random.default_rng(seed)
        idx = rng.choice(len(df), size=SAMPLE_SIZE, replace=True)
        # Preserve temporal ordering for stationary sample
        idx.sort()
        sub_df = df.iloc[idx].reset_index(drop=True)
        sub_inv = inverse_idx[idx]

        drift_df, drift_inv = build_topic_drifting_workload(sub_df, unique_embs, sub_inv)

        for workload_name, w_df, w_inv in [
            ("stationary", sub_df, sub_inv),
            ("topic_drift", drift_df, drift_inv),
        ]:
            for pol in POLICIES:
                s, _ = run_single_simulation(w_df, unique_embs, w_inv, CAPACITY, pol)
                raw_rows.append(
                    {
                        "seed": seed,
                        "workload": workload_name,
                        "policy": pol,
                        "hit_rate_pct": s["hit_rate_pct"],
                        "tokens_saved": s["tokens_saved"],
                        "token_savings_pct": s["token_savings_pct"],
                    }
                )
        print(f"Completed seed {seed}")

    raw_df = pd.DataFrame(raw_rows)
    summary_rows = []
    for workload_name in ["stationary", "topic_drift"]:
        for pol in POLICIES:
            sub = raw_df[(raw_df["workload"] == workload_name) & (raw_df["policy"] == pol)]
            hr_m, hr_s, hr_ci = summarize_ci(sub["hit_rate_pct"].tolist())
            ts_m, ts_s, ts_ci = summarize_ci(sub["token_savings_pct"].tolist())
            tok_m, tok_s, tok_ci = summarize_ci(sub["tokens_saved"].tolist())
            summary_rows.append(
                {
                    "workload": workload_name,
                    "policy": pol,
                    "hit_rate_mean": hr_m,
                    "hit_rate_std": hr_s,
                    "hit_rate_ci95": hr_ci,
                    "token_savings_mean": ts_m,
                    "token_savings_std": ts_s,
                    "token_savings_ci95": ts_ci,
                    "tokens_saved_mean": int(round(tok_m)),
                    "tokens_saved_std": int(round(tok_s)),
                }
            )

    out_df = pd.DataFrame(summary_rows)
    out_df.to_csv(RESULTS_DIR / "multiseed_stats.csv", index=False)
    print("\nSaved multiseed_stats.csv:")
    print(out_df.to_string(index=False))


if __name__ == "__main__":
    main()
