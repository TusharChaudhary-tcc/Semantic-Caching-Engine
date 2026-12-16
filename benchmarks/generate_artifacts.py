"""
Step 4: Generate Publication-Grade Figures (300 DPI) & LaTeX Tables for the Research Paper.

Reads CSV/JSON outputs from benchmarks/results/ and produces:
- benchmarks/results/figures/fig1_eviction_hit_rate.png
- benchmarks/results/figures/fig2_hit_rate_timeseries.png
- benchmarks/results/figures/fig3_two_stage_roc_fpr.png
- benchmarks/results/figures/fig4_latency_delta.png
- benchmarks/results/figures/fig5_db_comparison.png
- benchmarks/results/tables.tex
"""

from __future__ import annotations

import json
from pathlib import Path
import matplotlib.pyplot as plt
import pandas as pd
import seaborn as sns

RESULTS_DIR = Path(__file__).resolve().parent / "results"
FIG_DIR = RESULTS_DIR / "figures"

sns.set_theme(style="whitegrid", context="paper", font_scale=1.2)
PALETTE = {
    "exact": "#7f8c8d",
    "lru": "#e67e22",
    "lfu": "#3498db",
    "lfu_da": "#9b59b6",
    "gdsf": "#1abc9c",
    "semantic_density": "#27ae60",
}
LABELS = {
    "exact": "Exact Match (Redis)",
    "lru": "Semantic + LRU",
    "lfu": "Semantic + LFU",
    "lfu_da": "Semantic + LFU-DA (K-Tail)",
    "gdsf": "Semantic + GDSF (K-Tail)",
    "semantic_density": "Semantic Density + Cost (Ours)",
}
POLICY_ORDER = ["exact", "lru", "lfu", "lfu_da", "gdsf", "semantic_density"]


def plot_eviction_hit_rate() -> None:
    df = pd.read_csv(RESULTS_DIR / "eviction_benchmark.csv")
    df["Policy"] = df["policy"].map(LABELS)

    fig, axes = plt.subplots(1, 2, figsize=(12, 4.8))
    sns.barplot(
        data=df,
        x="capacity",
        y="hit_rate_pct",
        hue="Policy",
        palette=[PALETTE[p] for p in POLICY_ORDER],
        ax=axes[0],
    )
    axes[0].set_title("Cache Hit Ratio Across Cache Capacities (50K Queries)")
    axes[0].set_xlabel("Cache Capacity (Entries)")
    axes[0].set_ylabel("Cache Hit Ratio (%)")
    axes[0].legend(title="Eviction Policy", fontsize=8)

    sns.barplot(
        data=df,
        x="capacity",
        y="cost_saved_usd",
        hue="Policy",
        palette=[PALETTE[p] for p in POLICY_ORDER],
        ax=axes[1],
    )
    axes[1].set_title("Estimated LLM API Cost Saved ($ USD)")
    axes[1].set_xlabel("Cache Capacity (Entries)")
    axes[1].set_ylabel("Cost Saved ($ USD)")
    axes[1].get_legend().remove()

    plt.tight_layout()
    plt.savefig(FIG_DIR / "fig1_eviction_hit_rate.png", dpi=300)
    plt.close()


def plot_timeseries() -> None:
    df = pd.read_csv(RESULTS_DIR / "eviction_timeseries.csv")
    sub = df[df["capacity"] == 1000].copy()
    sub["Policy"] = sub["policy"].map(LABELS)

    plt.figure(figsize=(8.5, 4.8))
    for pol in POLICY_ORDER:
        p_df = sub[sub["policy"] == pol]
        plt.plot(
            p_df["queries_processed"],
            p_df["cumulative_hit_rate_pct"],
            label=LABELS[pol],
            color=PALETTE[pol],
            linewidth=2.4 if pol == "semantic_density" else 1.8,
        )
    plt.title("Cumulative Cache Hit Ratio Over Time (Capacity = 1,000 Entries)")
    plt.xlabel("Queries Processed")
    plt.ylabel("Cumulative Hit Ratio (%)")
    plt.legend()
    plt.tight_layout()
    plt.savefig(FIG_DIR / "fig2_hit_rate_timeseries.png", dpi=300)
    plt.close()


def plot_two_stage() -> None:
    df = pd.read_csv(RESULTS_DIR / "two_stage_sweep.csv")
    s1 = df[df["pipeline"] == "Stage-1 Bi-Encoder"]

    fig, axes = plt.subplots(1, 2, figsize=(13, 5.0))

    # Left: FPR across Stage-2 thresholds for symmetric models vs Stage-1 @ 0.75
    s1_fpr_75 = float(s1[s1["stage1_threshold"] == 0.75]["fpr"].iloc[0]) * 100
    axes[0].axhline(y=s1_fpr_75, color="#e74c3c", linestyle=":", linewidth=2.2, label="Stage-1 Only (Cosine >= 0.75)")

    model_styles = [
        ("ms-marco-MiniLM-L-6-v2", "#95a5a6", "o", "MS-MARCO MiniLM (Asymmetric)"),
        ("stsb-roberta-base", "#f39c12", "s", "STS-B RoBERTa-base"),
        ("bge-reranker-base", "#3498db", "D", "BGE-Reranker-base (Sym)"),
        ("quora-distilroberta-base", "#27ae60", "^", "Quora-DistilRoBERTa (Sym, Ours)"),
    ]
    for model_key, color, marker, label in model_styles:
        sub = df[(df["model"] == model_key) & (df["symmetry"] == "symmetric")]
        if not sub.empty:
            axes[0].plot(sub["stage2_threshold"], sub["fpr"] * 100, marker=marker, color=color, linewidth=2.2, label=label)
            axes[1].plot(sub["stage2_threshold"], sub["precision"] * 100, marker=marker, color=color, linewidth=2.2, label=label)

    axes[0].set_title("False Positive Rate (FPR) on QQP Hard Negatives")
    axes[0].set_xlabel("Stage-2 Cross-Encoder Threshold")
    axes[0].set_ylabel("False Positive Rate (%)")
    axes[0].legend(fontsize=8.5)

    s1_prec_75 = float(s1[s1["stage1_threshold"] == 0.75]["precision"].iloc[0]) * 100
    axes[1].axhline(y=s1_prec_75, color="#e74c3c", linestyle=":", linewidth=2.2, label="Stage-1 Only (Cosine >= 0.75)")
    axes[1].set_title("Intent Verification Precision: Asymmetric vs. Symmetric")
    axes[1].set_xlabel("Stage-2 Cross-Encoder Threshold")
    axes[1].set_ylabel("Precision (%)")
    axes[1].legend(fontsize=8.5)

    plt.tight_layout()
    plt.savefig(FIG_DIR / "fig3_two_stage_roc_fpr.png", dpi=300)
    plt.close()


def plot_latency_delta() -> None:
    df = pd.read_csv(RESULTS_DIR / "latency_distribution.csv")
    order = [
        "Stage-1 Vector Hit",
        "Two-Stage Cache Hit",
        "Groq LLM Miss (Llama-3.3-70B)",
        "Gemini LLM Miss (Flash)",
    ]
    plt.figure(figsize=(9, 4.8))
    ax = sns.boxplot(data=df, x="latency_ms", y="path", order=order, palette="viridis")
    ax.set_xscale("log")
    plt.title("End-to-End Latency Distribution (Log Scale): Cache Hit vs. LLM Miss")
    plt.xlabel("Latency (ms, log scale)")
    plt.ylabel("")
    plt.tight_layout()
    plt.savefig(FIG_DIR / "fig4_latency_delta.png", dpi=300)
    plt.close()


def plot_db_comparison() -> None:
    df = pd.read_csv(RESULTS_DIR / "db_comparison.csv")
    plt.figure(figsize=(8.5, 4.5))
    sns.barplot(data=df, x="database", y="p95_ms", palette="mako")
    plt.title("Vector Store p95 Query Latency Comparison (10K Vectors, Top-3)")
    plt.xlabel("Engine / Baseline")
    plt.ylabel("p95 Query Latency (ms)")
    plt.xticks(rotation=15)
    plt.tight_layout()
    plt.savefig(FIG_DIR / "fig5_db_comparison.png", dpi=300)
    plt.close()


def plot_topic_drift() -> None:
    drift_path = RESULTS_DIR / "eviction_drift_benchmark.csv"
    if not drift_path.exists():
        return
    df = pd.read_csv(drift_path)
    df["Policy"] = df["policy"].map(LABELS)
    plt.figure(figsize=(10, 4.8))
    sns.barplot(
        data=df,
        x="capacity",
        y="hit_rate_pct",
        hue="Policy",
        palette=[PALETTE[p] for p in POLICY_ORDER],
    )
    plt.title("Non-Stationary Topic-Drifting 50K Workload: LFU Collapse vs. Adaptive Policies")
    plt.xlabel("Cache Capacity (Entries)")
    plt.ylabel("Cache Hit Ratio (%)")
    plt.legend(title="Eviction Policy", fontsize=8.5)
    plt.tight_layout()
    plt.savefig(FIG_DIR / "fig6_topic_drift.png", dpi=300)
    plt.close()


def export_latex_tables() -> None:
    ev_df = pd.read_csv(RESULTS_DIR / "eviction_benchmark.csv")
    ts_df = pd.read_csv(RESULTS_DIR / "two_stage_sweep.csv")
    db_df = pd.read_csv(RESULTS_DIR / "db_comparison.csv")
    ab_df = pd.read_csv(RESULTS_DIR / "eviction_ablation.csv")
    drift_path = RESULTS_DIR / "eviction_drift_benchmark.csv"

    tex_parts = [
        "% Auto-generated LaTeX tables for SemanticCache-LLM Research Paper\n",
        "% Table 1: Eviction Policy Comparison (Stationary)\n",
        ev_df.to_latex(index=False, float_format="%.2f"),
        "\n% Table 2: Two-Stage Intent Verification Sweep\n",
        ts_df.to_latex(index=False, float_format="%.4f"),
        "\n% Table 3: Vector Store Performance Comparison\n",
        db_df.to_latex(index=False, float_format="%.4f"),
        "\n% Table 4: K-Tail & Weight Ablation (Capacity = 1000)\n",
        ab_df[["config_name", "hit_rate_pct", "token_savings_pct", "cost_saved_usd"]].to_latex(index=False, float_format="%.2f"),
    ]
    if drift_path.exists():
        drift_df = pd.read_csv(drift_path)
        tex_parts.append("\n% Table 5: Non-Stationary Topic-Drifting Eviction Comparison\n")
        tex_parts.append(drift_df.to_latex(index=False, float_format="%.2f"))
    with open(RESULTS_DIR / "tables.tex", "w", encoding="utf-8") as f:
        f.write("\n".join(tex_parts))


def main() -> None:
    FIG_DIR.mkdir(parents=True, exist_ok=True)
    plot_eviction_hit_rate()
    plot_timeseries()
    plot_two_stage()
    plot_latency_delta()
    plot_db_comparison()
    plot_topic_drift()
    export_latex_tables()
    print(f"Generated 5 publication-grade figures in {FIG_DIR} and LaTeX tables in {RESULTS_DIR / 'tables.tex'}")


if __name__ == "__main__":
    main()
