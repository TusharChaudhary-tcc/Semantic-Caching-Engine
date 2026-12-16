"""
Step 1: Two-Stage Pipeline Accuracy, False Positive Rate (FPR), and Latency Benchmark.

Compares:
- Stage 1 Only (Bi-Encoder Cosine Similarity across thresholds 0.65 .. 0.95)
- Stage 2 Cross-Encoder Ablation (Asymmetric MS-MARCO vs. Symmetric Paraphrase / Rerankers):
  1. cross-encoder/ms-marco-MiniLM-L-6-v2   (Asymmetric retrieval baseline)
  2. cross-encoder/quora-distilroberta-base (Symmetric QQP paraphrase specialist, 82M)
  3. cross-encoder/stsb-roberta-base        (STS-B semantic similarity, 125M)
  4. BAAI/bge-reranker-base                 (Modern general-purpose reranker, 278M)
- Both single-direction (q, c) and bidirectional symmetric 0.5*(s(q,c)+s(c,q)) scoring.

Outputs:
- benchmarks/results/two_stage_sweep.csv
- benchmarks/results/two_stage_metrics.json
"""

from __future__ import annotations

import json
import time
from pathlib import Path
import numpy as np
import pandas as pd
from sentence_transformers import CrossEncoder, SentenceTransformer
from sklearn.metrics import accuracy_score, f1_score, precision_score, recall_score, roc_auc_score

BENCH_DIR = Path(__file__).resolve().parent
QQP_CSV = BENCH_DIR / "data" / "qqp_intent_eval.csv"
RESULTS_DIR = BENCH_DIR / "results"

BI_ENCODER_MODEL = "sentence-transformers/all-MiniLM-L6-v2"

CROSS_ENCODER_CANDIDATES = [
    ("ms-marco-MiniLM-L-6-v2", "cross-encoder/ms-marco-MiniLM-L-6-v2", "Asymmetric (MS-MARCO)"),
    ("quora-distilroberta-base", "cross-encoder/quora-distilroberta-base", "Symmetric (QQP)"),
    ("stsb-roberta-base", "cross-encoder/stsb-roberta-base", "Symmetric (STS-B)"),
    ("bge-reranker-base", "BAAI/bge-reranker-base", "General Reranker (BGE)"),
]


def sigmoid(x: np.ndarray) -> np.ndarray:
    return 1.0 / (1.0 + np.exp(-np.clip(x, -50.0, 50.0)))


def to_probability(raw: np.ndarray) -> np.ndarray:
    arr = np.asarray(raw, dtype=float)
    if arr.ndim == 2 and arr.shape[1] == 2:
        # 2-class logits -> softmax positive class
        exp_a = np.exp(arr - np.max(arr, axis=1, keepdims=True))
        return exp_a[:, 1] / np.sum(exp_a, axis=1, keepdims=True)
    arr = arr.reshape(-1)
    if float(np.min(arr)) < 0.0 or float(np.max(arr)) > 1.0:
        return sigmoid(arr)
    return arr


def benchmark_pair_latency_ms(model: CrossEncoder, pairs: list[tuple[str, str]], warmup: int = 5) -> tuple[float, float]:
    for p in pairs[:warmup]:
        model.predict([p], show_progress_bar=False)
    latencies = []
    for p in pairs:
        t0 = time.perf_counter()
        model.predict([p], show_progress_bar=False)
        latencies.append((time.perf_counter() - t0) * 1000.0)
    return round(float(np.percentile(latencies, 50)), 2), round(float(np.percentile(latencies, 95)), 2)


def compute_metrics(y_true: np.ndarray, y_pred: np.ndarray) -> dict[str, float]:
    fp = int(np.sum((y_pred == 1) & (y_true == 0)))
    tn = int(np.sum((y_pred == 0) & (y_true == 0)))
    fpr = fp / max(1, fp + tn)
    return {
        "accuracy": round(float(accuracy_score(y_true, y_pred)), 4),
        "precision": round(float(precision_score(y_true, y_pred, zero_division=0)), 4),
        "recall": round(float(recall_score(y_true, y_pred, zero_division=0)), 4),
        "f1": round(float(f1_score(y_true, y_pred, zero_division=0)), 4),
        "fpr": round(float(fpr), 4),
    }


def run_two_stage_eval() -> None:
    RESULTS_DIR.mkdir(parents=True, exist_ok=True)
    df = pd.read_csv(QQP_CSV)
    q1_list = df["question1"].astype(str).tolist()
    q2_list = df["question2"].astype(str).tolist()
    y_true = df["label"].to_numpy(dtype=int)

    print(f"Loaded {len(df):,} QQP pairs ({y_true.sum()} positives, {(1 - y_true).sum()} hard negatives).")

    print(f"Encoding Stage-1 Bi-Encoder ({BI_ENCODER_MODEL})...")
    bi_encoder = SentenceTransformer(BI_ENCODER_MODEL)
    emb1 = bi_encoder.encode(q1_list, batch_size=128, normalize_embeddings=True, show_progress_bar=True)
    emb2 = bi_encoder.encode(q2_list, batch_size=128, normalize_embeddings=True, show_progress_bar=True)
    stage1_cos = np.sum(emb1 * emb2, axis=1)
    stage1_auc = round(float(roc_auc_score(y_true, stage1_cos)), 4)

    sweep_rows = []
    stage1_thresholds = [0.65, 0.70, 0.75, 0.80, 0.85, 0.90, 0.95]
    for th in stage1_thresholds:
        y_pred_s1 = (stage1_cos >= th).astype(int)
        m = compute_metrics(y_true, y_pred_s1)
        sweep_rows.append(
            {
                "pipeline": "Stage-1 Bi-Encoder",
                "model": "all-MiniLM-L6-v2",
                "symmetry": "N/A",
                "stage1_threshold": th,
                "stage2_threshold": None,
                **m,
            }
        )

    stress_pairs = [
        ("How do I reset my password?", "I forgot my password, how can I reset it?", 1),
        ("How do I reset my password?", "What is a good password strength?", 0),
        ("How to sort a list in Python?", "What is the syntax to sort a Python array?", 1),
        ("How to sort a list in Python?", "How to reverse a list in Python?", 0),
        ("Explain Docker vs Kubernetes", "What is the difference between Docker and Kubernetes?", 1),
        ("Explain Docker vs Kubernetes", "How do I install Docker on Ubuntu?", 0),
    ]
    s_e1 = bi_encoder.encode([p[0] for p in stress_pairs], normalize_embeddings=True)
    s_e2 = bi_encoder.encode([p[1] for p in stress_pairs], normalize_embeddings=True)
    s_cos = np.sum(s_e1 * s_e2, axis=1)

    pairs_ab = list(zip(q1_list, q2_list))
    pairs_ba = list(zip(q2_list, q1_list))
    latency_sample = pairs_ab[:50]

    model_summaries = {}
    best_model_key = None
    best_auc = -1.0

    for short_name, model_id, category in CROSS_ENCODER_CANDIDATES:
        print(f"\nScoring Stage-2 Cross-Encoder ({model_id})...")
        ce = CrossEncoder(model_id, device="cpu")
        prob_ab = to_probability(ce.predict(pairs_ab, batch_size=64, show_progress_bar=True))
        prob_ba = to_probability(ce.predict(pairs_ba, batch_size=64, show_progress_bar=True))
        prob_sym = 0.5 * (prob_ab + prob_ba)

        auc_ab = round(float(roc_auc_score(y_true, prob_ab)), 4)
        auc_sym = round(float(roc_auc_score(y_true, prob_sym)), 4)
        p50_ms, p95_ms = benchmark_pair_latency_ms(ce, latency_sample)

        if auc_sym > best_auc:
            best_auc = auc_sym
            best_model_key = short_name

        # Sweep Stage-2 thresholds at Stage-1 gate = 0.75
        stage2_thresholds = [0.20, 0.35, 0.50, 0.65, 0.75, 0.85]
        for sym_label, probs in [("single", prob_ab), ("symmetric", prob_sym)]:
            for s2_th in stage2_thresholds:
                y_pred_2s = ((stage1_cos >= 0.75) & (probs >= s2_th)).astype(int)
                m = compute_metrics(y_true, y_pred_2s)
                sweep_rows.append(
                    {
                        "pipeline": f"Two-Stage ({short_name})",
                        "model": short_name,
                        "symmetry": sym_label,
                        "stage1_threshold": 0.75,
                        "stage2_threshold": s2_th,
                        **m,
                    }
                )

        # Contrastive stress tests (symmetric)
        s_ab = to_probability(ce.predict([(p[0], p[1]) for p in stress_pairs], show_progress_bar=False))
        s_ba = to_probability(ce.predict([(p[1], p[0]) for p in stress_pairs], show_progress_bar=False))
        s_sym = 0.5 * (s_ab + s_ba)

        stress_results = []
        for i, (qa, qb, lbl) in enumerate(stress_pairs):
            stress_results.append(
                {
                    "query_a": qa,
                    "query_b": qb,
                    "true_intent_match": lbl,
                    "stage1_cosine": round(float(s_cos[i]), 4),
                    "stage2_single": round(float(s_ab[i]), 4),
                    "stage2_symmetric": round(float(s_sym[i]), 4),
                }
            )

        model_summaries[short_name] = {
            "model_id": model_id,
            "category": category,
            "roc_auc_single": auc_ab,
            "roc_auc_symmetric": auc_sym,
            "cpu_pair_p50_ms": p50_ms,
            "cpu_pair_p95_ms": p95_ms,
            "stress_test_cases": stress_results,
        }
        print(
            f"  -> {short_name}: ROC-AUC single={auc_ab}, symmetric={auc_sym} | "
            f"CPU p50={p50_ms}ms, p95={p95_ms}ms"
        )

    sweep_df = pd.DataFrame(sweep_rows)
    sweep_df.to_csv(RESULTS_DIR / "two_stage_sweep.csv", index=False)

    summary = {
        "dataset": "GLUE QQP (1000 positives, 1000 high-lexical-overlap negatives)",
        "bi_encoder_model": BI_ENCODER_MODEL,
        "stage1_roc_auc": stage1_auc,
        "best_stage2_model": best_model_key,
        "best_stage2_roc_auc": best_auc,
        "candidates": model_summaries,
    }
    with open(RESULTS_DIR / "two_stage_metrics.json", "w", encoding="utf-8") as f:
        json.dump(summary, f, indent=2)

    print("\nSaved two_stage_sweep.csv and two_stage_metrics.json")


if __name__ == "__main__":
    run_two_stage_eval()
