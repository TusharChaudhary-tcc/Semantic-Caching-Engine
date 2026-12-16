"""
Iteration 6: Dual-Verification (Query-Equivalence + Answer-Entailment) Benchmark.

Evaluates combining:
- Check 1 (Symmetric Query-Query): cross-encoder/quora-distilroberta-base
- Check 2 (Asymmetric Query-Answer Entailment): cross-encoder/ms-marco-MiniLM-L-6-v2

Tests contrastive scenarios where Query A != Query B, yet Cached Answer A DOES (or DOES NOT)
answer Query B (e.g., user's Giant Panda bamboo scenario vs. password reset/strength traps).

Outputs:
- benchmarks/results/answer_entailment_eval.json
"""

from __future__ import annotations

import json
from pathlib import Path
import numpy as np
from sentence_transformers import CrossEncoder, SentenceTransformer
from sklearn.metrics import accuracy_score, f1_score, roc_auc_score

BENCH_DIR = Path(__file__).resolve().parent
RESULTS_DIR = BENCH_DIR / "results"


def sigmoid(x: np.ndarray) -> np.ndarray:
    return 1.0 / (1.0 + np.exp(-np.clip(x, -50.0, 50.0)))


def main() -> None:
    RESULTS_DIR.mkdir(parents=True, exist_ok=True)
    bi = SentenceTransformer("sentence-transformers/all-MiniLM-L6-v2")
    q_ce = CrossEncoder("cross-encoder/quora-distilroberta-base", device="cpu")
    a_ce = CrossEncoder("cross-encoder/ms-marco-MiniLM-L-6-v2", device="cpu")

    # Contrastive (cached_query, cached_answer, new_query, answer_entails_new_query)
    cases = [
        (
            "which animal eats bamboo a lot",
            "The most famous animal that eats bamboo is the Giant Panda. Bamboo makes up about 99% of its diet, and an adult panda needs to eat 20 to 40 pounds (9 to 18 kg) of bamboo every day.",
            "what does giant panda eat",
            1,
        ),
        (
            "who eats bamboo a lot",
            "The most famous animal that eats bamboo is the Giant Panda. Bamboo accounts for 99% of its diet, and an adult panda eats about 20 to 40 pounds of bamboo every day.",
            "how much bamboo do giant panda eat daily?",
            1,
        ),
        (
            "How do I reset my password?",
            "To reset your password, click 'Forgot Password' on the login screen, enter your registered email, and follow the reset link sent to your inbox.",
            "What is a good password strength?",
            0,
        ),
        (
            "What is a good password strength?",
            "A strong password should be at least 12 characters long and combine uppercase letters, lowercase letters, numbers, and special symbols.",
            "How do I reset my password?",
            0,
        ),
        (
            "Explain Docker vs Kubernetes",
            "Docker is a containerization platform for packaging applications into isolated containers, while Kubernetes is a container orchestration system for scheduling and scaling containers across clusters.",
            "How do I install Docker on Ubuntu?",
            0,
        ),
        (
            "Explain Docker vs Kubernetes",
            "Docker is a containerization platform for packaging applications into isolated containers, while Kubernetes is a container orchestration system for scheduling and scaling containers across clusters.",
            "What is Kubernetes used for?",
            1,
        ),
        (
            "How to sort a list in Python?",
            "You can sort a Python list in-place using list.sort(), or return a new sorted list using the built-in sorted(my_list) function.",
            "How to reverse a list in Python?",
            0,
        ),
        (
            "What is the capital and currency of Japan?",
            "The capital of Japan is Tokyo, and its official currency is the Japanese Yen (JPY).",
            "What currency is used in Japan?",
            1,
        ),
        (
            "What is the capital and currency of Japan?",
            "The capital of Japan is Tokyo, and its official currency is the Japanese Yen (JPY).",
            "What is the population of Japan?",
            0,
        ),
        (
            "Explain photosynthesis and its equation",
            "Photosynthesis is the process by which green plants convert sunlight, water, and carbon dioxide into glucose and oxygen: 6CO2 + 6H2O + light -> C6H12O6 + 6O2.",
            "What is the chemical equation for photosynthesis?",
            1,
        ),
    ]

    rows = []
    y_true = []
    q_scores = []
    a_scores = []

    for q_cached, ans_cached, q_new, label in cases:
        e1 = bi.encode([q_cached], normalize_embeddings=True)[0]
        e2 = bi.encode([q_new], normalize_embeddings=True)[0]
        s1 = float(np.dot(e1, e2))

        q_ab = float(q_ce.predict([(q_new, q_cached)], show_progress_bar=False)[0])
        q_ba = float(q_ce.predict([(q_cached, q_new)], show_progress_bar=False)[0])
        s2_q = 0.5 * (q_ab + q_ba)

        raw_a = float(a_ce.predict([(q_new, ans_cached)], show_progress_bar=False)[0])
        s2_a = float(sigmoid(np.array([raw_a]))[0]) if (raw_a < 0.0 or raw_a > 1.0) else raw_a

        y_true.append(label)
        q_scores.append(s2_q)
        a_scores.append(s2_a)
        rows.append(
            {
                "cached_query": q_cached,
                "new_query": q_new,
                "answer_entails": label,
                "stage1_cosine": round(s1, 4),
                "stage2_query_equiv": round(s2_q, 4),
                "stage2_answer_entailment": round(s2_a, 4),
            }
        )

    y_arr = np.asarray(y_true)
    a_arr = np.asarray(a_scores)
    q_arr = np.asarray(q_scores)
    best_th = 0.50
    best_acc = -1.0
    for th in [0.30, 0.40, 0.50, 0.60, 0.70, 0.80]:
        acc = float(accuracy_score(y_arr, (a_arr >= th).astype(int)))
        if acc > best_acc:
            best_acc = acc
            best_th = th

    out = {
        "cases": len(cases),
        "query_equiv_roc_auc_on_asymmetric_entailment": round(float(roc_auc_score(y_arr, q_arr)), 4),
        "answer_entailment_roc_auc": round(float(roc_auc_score(y_arr, a_arr)), 4),
        "best_answer_threshold": best_th,
        "best_answer_accuracy": round(best_acc, 4),
        "best_answer_f1": round(float(f1_score(y_arr, (a_arr >= best_th).astype(int))), 4),
        "details": rows,
    }
    with open(RESULTS_DIR / "answer_entailment_eval.json", "w", encoding="utf-8") as f:
        json.dump(out, f, indent=2)
    print(json.dumps(out, indent=2))


if __name__ == "__main__":
    main()
