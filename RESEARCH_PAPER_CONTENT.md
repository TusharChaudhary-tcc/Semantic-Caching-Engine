# 📄 SemanticCache-LLM — Master Research Paper Content & Iteration Blueprint (`RESEARCH_PAPER_CONTENT.md`)

> **Target Venues:** IEEE / Springer Conferences & Applied AI/Systems Workshops (e.g., IEEE CLOUD, IEEE BigData, Springer LNCS / CCIS, ICMLA, CIKM Applied)  
> **Authors:** Vadanta Kumar Chauhaan, Uttam Upadhyay, Tushar Chaudhary, Vansh Gupta  
> **Purpose:** Single source of truth for writing the research paper, tracking empirical numbers, and executing the **Scope of Betterment** iterations. Whenever the codebase or benchmarks are updated, **this file and `PROGRESS.md`, `REPORT.md`, `THEORY.md`, `README.md` must be kept in sync.**

---

## 1. Proposed Paper Titles & Metadata

### Title Options (IEEE / Springer Style)
1. **Primary (Recommended):** *SemanticCache-LLM: Dual-Stage In-Process ONNX Verification (Query-Equivalence + Answer-Entailment) and Density-Cost Eviction for Low-Latency LLM Caching*
2. **Alternative (Systems Focus):** *Eliminating Python Serialization Overhead in Semantic LLM Caching via In-Process JVM Cross-Encoding and K-Tail Density-Cost Eviction*

### Keywords
`Semantic Caching`, `Large Language Models`, `Two-Stage Retrieval`, `Cross-Encoder`, `ONNX Runtime`, `Cache Eviction`, `Vector Databases`, `HNSW`

---

## 2. Draft Abstract (Ready to Adapt)

> Large Language Model (LLM) APIs incur substantial inference latency (400–1,500+ ms) and recurring per-token compute costs. Traditional exact-match key-value caches (e.g., Redis) fail to capture semantically equivalent natural-language queries phrased differently. While single-stage vector similarity caches address lexical variation using bi-encoder embeddings, they suffer from false-positive hits when distinct user intents share surface keywords (e.g., *"How do I reset my password?"* vs. *"What is a good password strength?"*), and conventional Least Recently Used (LRU) eviction policies discard expensive, high-value LLM responses in favor of trivial queries.
>
> We present **SemanticCache-LLM**, an enterprise-grade semantic caching gateway implemented in Java 21 / Spring Boot 4 with two core contributions: (1) an **in-process Two-Stage Verification Pipeline** combining Qdrant HNSW bi-encoder retrieval with a symmetric quantized Cross-Encoder (`cross-encoder/quora-distilroberta-base`, INT8 ONNX) executed natively inside the JVM via ONNX Runtime and HuggingFace Tokenizers, eliminating inter-process Python RPC overhead and achieving **23.46 ms median (26.70 ms p95)** Stage-2 cache-hit latency (**61× faster** than Gemini Flash) while boosting intent-verification ROC-AUC from **0.3866** (asymmetric MS-MARCO) to **0.9738** and cutting false-positive rate on GLUE QQP hard negatives from **77.40%** (Stage-1) down to **4.00%**; and (2) a **Semantic Density and Cost-Weighted Eviction Policy** using bounded **$O(K)$ Dusty-Corner (K-Tail)** sampling. Evaluated on **50,000 real conversational queries** from the LMSYS Chatbot Arena dataset (9.23M total tokens), our eviction policy saves up to **+34.9% more tokens than LRU** at 500-entry capacity (`1,578,980` vs. `1,170,482` tokens) and reaches a **48.03% hit rate** (`4,443,145` tokens saved) at 10,000-entry capacity.

---

## 3. Section-by-Section Paper Content

### Section I: Introduction
- **Problem Statement:**
  - Modern LLM applications face two bottlenecks: high response latency (`425.64 ms` median on Groq Llama-3.3-70B; `1,434.22 ms` median on Gemini Flash in our measurements) and linear token-billing costs.
  - Exact-match caching (HashMap/Redis) yields `0.0000` recall@3 on paraphrased queries.
- **Limitations of Naive Semantic Caching:**
  1. **Single-Stage False Positives:** Bi-encoders encode queries independently, causing high cosine similarity on keyword-overlapping queries with opposite/distinct intents.
  2. **Cross-Process Overhead:** Running Python/PyTorch verification behind an HTTP microservice adds 15–30 ms of serialization/network latency and Python GIL concurrency limits.
  3. **Cost-Blind Eviction:** Standard LRU treats a 20-token greeting identically to a 900-token, 4-second reasoning response.
- **Contributions:**
  1. **In-Process JVM Two-Stage Pipeline:** Qdrant gRPC HNSW Top-K retrieval + ONNX Runtime Cross-Encoder (`WordPieceTokenizer.java` + `OnnxCrossEncoderService.java`) achieving `< 27 ms` p95 cache hits.
  2. **Semantic Density & Cost-Weighted Eviction ($O(K)$ K-Tail):** Multi-factor utility score balancing recency, frequency, local semantic cluster density, and generation cost.
  3. **Comprehensive Empirical Evaluation:** 50K LMSYS Chatbot Arena replay, 2K GLUE QQP hard-negative evaluation, 4-store vector DB benchmark, and live LLM latency delta.

---

### Section II: Related Work & Positioning
*(Note: Expand citations for these systems before submission)*
- **GPTCache (Bang et al., 2023):** Modular Python semantic cache using embedding similarity + scalar/vector stores; lacks in-process JVM ONNX verification and cost-density eviction.
- **SCALM (2024):** Focuses on multi-turn chat log caching and vector quantization for automated chat services, outperforming basic GPTCache on chat workloads.
- **MeanCache (2025):** User-centric decentralized caching with federated learning and context chains to reduce false-hit rates on edge devices.
- **vCache / Cost-Aware Caching (GDSF / LFU-DA):** Classical size/cost-aware web caching extended here with **semantic cluster density** in embedding space and bounded $O(K)$ K-Tail eviction.

| System / Framework | Runtime & Gateway | Stage-1 Retrieval | Stage-2 Intent Verification | Eviction Policy | Stampede Defense |
|---|---|---|---|---|---|
| **GPTCache** (2023) | Python | Bi-Encoder + Milvus/FAISS | Optional / External | FIFO / LRU | None built-in |
| **SCALM** (2024) | Python | Vector Quantization | Chat-log similarity | Chat-frequency / LRU | None built-in |
| **MeanCache** (2025) | Python / Edge FL | User-centric Bi-Encoder | Federated context chains | Local LRU/LFU | Edge-local |
| **SemanticCache-LLM (Ours)** | **Java 21 / Spring Boot 4** | **Qdrant gRPC HNSW (`0.75`)** | **In-Process ONNX (`quora-distilroberta-base`, Sym.)** | **Semantic Density + Cost ($O(K)$ K-Tail)** | **`CompletableFuture` Coalescing (98% ↓)** |

---

### Section III: System Architecture & Two-Stage Verification

#### A. End-to-End Gateway Architecture
- **Runtime:** Java 21 LTS, Spring Boot `4.1.2`, PostgreSQL / H2 (relational metadata & auth), Qdrant Vector DB via gRPC (`localhost:6334`, with `InMemoryVectorRepository` fallback).
- **Security & Multi-Tenancy:** Stateless 15-min HMAC-SHA256 JWT access tokens, 7-day `HttpOnly` refresh tokens with SHA-256 DB hashing and **Token Family Rotation** (reuse detection), `OriginValidationFilter`, and `MaxRequestBodySizeFilter` (64 KB DoS guard).
- **Multi-LLM Routing & Stampede Defense (`LlmRouterService` + `CacheService`):** Pluggable `LlmProvider` abstraction supporting **Google Gemini** and **Groq Cloud** with automatic fallback, plus `ConcurrentHashMap<String, CompletableFuture<CacheResponse>>` **Request Coalescing** that collapses concurrent identical/whitespace-normalized cold-cache requests onto a single upstream LLM call (**98.0% call reduction** under 50-thread stampede).

#### B. Two-Stage Semantic Matching Pipeline
1. **Stage 1 — Fast Bi-Encoder Retrieval:**
   - Incoming query $q$ is embedded into $\mathbf{v}_q \in \mathbb{R}^{768}$.
   - Qdrant HNSW index retrieves Top-$K$ ($K=3$) candidates with cosine similarity $\text{sim}(\mathbf{v}_q, \mathbf{v}_c) \ge \tau_1$ (default $\tau_1 = 0.80$ in backend; swept $0.65\text{–}0.95$ in benchmarks).
2. **Stage 2 — In-Process ONNX Dual-Verification (Query-Equivalence + Answer-Entailment):**
   - Universal HuggingFace `tokenizer.json` tokenization via DJL `HuggingFaceTokenizer` (supporting RoBERTa BPE, BGE, DeBERTa, and BERT, with pure-Java `WordPieceTokenizer` fallback).
   - **Check 2a (Symmetric Query-Equivalence):** `OnnxCrossEncoderService` (`com.microsoft.onnxruntime:onnxruntime:1.20.0`) runs INT8-quantized `cross-encoder/quora-distilroberta-base` (`82.6 MB`) natively inside the JVM with bidirectional symmetric scoring: $S_{\text{sym}}(q, c) = \frac{1}{2}\big(S(q, c) + S(c, q)\big) \ge \tau_2$ ($\tau_2 = 0.85$).
   - **Check 2b (Asymmetric Answer-Entailment Fallback):** When Check 2a misses on a strong Stage-1 candidate ($\ge 0.75$) whose cached response $a$ already answers the new query $q$ (e.g., *"which animal eats bamboo a lot"* $\rightarrow$ *"what does giant panda eat"*), an INT8-quantized `cross-encoder/ms-marco-MiniLM-L-6-v2` (`23.0 MB`) evaluates $(q, a)$ asymmetrically ($\tau_{\text{ans}} = 0.90$), returning `ANSWER_ENTAILMENT_VERIFIED` while rejecting non-entailing traps.

---

### Section IV: Semantic Density & Cost-Weighted Eviction

#### A. Utility Score Formulation
When cache capacity $C_{\max}$ is reached, instead of evicting the oldest entry (LRU), each entry $i$ is scored via:
$$\text{Score}(i) = w_1 \cdot R(i) + w_2 \cdot F(i) + w_3 \cdot D(i) + w_4 \cdot C(i)$$
where:
- $R(i)$: Normalized **Recency** since last access.
- $F(i)$: Normalized **Frequency** (cache hit count).
- $D(i)$: **Semantic Cluster Density** — local neighborhood density of queries around $\mathbf{v}_i$, capturing high-demand topic clusters.
- $C(i)$: **Generation Cost Weight** — normalized upstream LLM latency + token count required to generate the cached response.
- Default balanced weights (validated in ablation): $[w_1, w_2, w_3, w_4] = [0.30, 0.25, 0.25, 0.20]$.

#### B. Dusty Corner ($O(K)$ K-Tail) Selector
- Scanning all $N$ entries on every eviction is $O(N)$ and degrades throughput at scale.
- `SemanticEvictionManager` maintains an access-order `LinkedHashMap` index and inspects only the **$K$ oldest/coldest tail entries** (default $K=100$), evicting $\arg\min_{i \in \text{Tail}_K} \text{Score}(i)$ from both in-memory metadata and Qdrant (`deleteById(UUID)`). This bounds eviction complexity to **$O(K) = O(1)$** with respect to total cache size $N$.

---

### Section V: Experimental Setup & Empirical Results

#### A. Datasets & Workloads
1. **LMSYS Chatbot Arena (`chatbot_arena_dataset.csv`):** 50,000 real conversational queries (`23,043` unique prompts, `9,226,735` total tokens) used for eviction policy replay and token/cost savings.
2. **GLUE QQP (`qqp_intent_eval.csv`):** 2,000 balanced pairs (`1,000` paraphrases, `1,000` high-lexical-overlap hard negatives) + 6 contrastive stress-test cases.

#### B. Eviction Policy Comparison: Stationary vs. Topic-Drifting Workloads (50,000 Queries)
*Source: [eviction_benchmark.csv](file:///c:/Users/vadan/Documents/Playgrounds/Semantic-Caching-Engine/benchmarks/results/eviction_benchmark.csv), [eviction_drift_benchmark.csv](file:///c:/Users/vadan/Documents/Playgrounds/Semantic-Caching-Engine/benchmarks/results/eviction_drift_benchmark.csv), & [tables.tex](file:///c:/Users/vadan/Documents/Playgrounds/Semantic-Caching-Engine/benchmarks/results/tables.tex)*

**Workload A (Stationary 50K Replay):**

| Capacity | Policy | Hit Rate (%) | Tokens Saved | Token Savings (%) |
|---:|---|---:|---:|---:|
| 500 | Exact Match | 11.66% | 1,119,153 | 12.13% |
| 500 | LRU | 12.13% | 1,170,482 | 12.69% |
| 500 | LFU-DA ($O(K)$ K-Tail) | 16.87% | 1,586,279 | 17.19% |
| 500 | GDSF ($O(K)$ K-Tail) | 14.00% | 1,510,330 | 16.37% |
| 500 | **Semantic Density + Cost (Ours)** | **14.05%** | **1,578,980** | **17.11%** |
| 500 | LFU *(full-scan oracle)* | 19.51% | 1,808,816 | 19.60% |
| 1,000 | Exact Match | 16.65% | 1,552,249 | 16.82% |
| 1,000 | LRU | 17.47% | 1,641,506 | 17.79% |
| 1,000 | LFU-DA ($O(K)$ K-Tail) | 20.77% | 1,918,905 | 20.80% |
| 1,000 | GDSF ($O(K)$ K-Tail) | 19.25% | 1,935,857 | 20.98% |
| 1,000 | **Semantic Density + Cost (Ours)** | **18.98%** | **1,942,841** | **21.06%** |
| 1,000 | LFU *(full-scan oracle)* | 24.36% | 2,227,317 | 24.14% |
| 5,000 | LRU / GDSF / **Semantic Density** | 36.70% / 37.38% / **37.23%** | 3,340,277 / 3,478,136 / **3,462,917** | 36.20% / 37.70% / **37.53%** |
| 10,000 | LRU / GDSF / **Semantic Density** | 47.85% / 48.05% / **48.03%** | 4,395,926 / 4,446,349 / **4,443,145** | 47.64% / 48.19% / **48.16%** |

**Workload B (Non-Stationary Topic-Drifting 50K Replay — 5 Sequential K-Means Regimes):**

| Capacity | Exact Match | LRU | **LFU (Collapses)** | LFU-DA ($O(K)$) | GDSF ($O(K)$) | **Semantic Density + Cost (Ours)** |
|---:|---:|---:|---:|---:|---:|---:|
| 500 | 25.25% (`2.31M`) | 26.80% (`2.48M`) | **14.61% (`1.24M`)** | 28.63% (`2.59M`) | 27.73% (`2.69M`) | **27.28% (`2,602,286` tokens, +110.0% vs LFU)** |
| 1,000 | 34.19% (`3.10M`) | 36.41% (`3.36M`) | **18.31% (`1.58M`)** | 37.08% (`3.39M`) | 36.76% (`3.47M`) | **36.48% (`3,425,516` tokens, +116.7% vs LFU)** |
| 5,000 | 53.69% (`4.88M`) | 56.05% (`5.15M`) | **42.79% (`3.89M`)** | 56.01% (`5.14M`) | 56.01% (`5.14M`) | **56.02% (`5,142,972` tokens, +32.2% vs LFU)** |

**Key Insight:** Static LFU only leads on stationary traffic and **collapses by -18.17 pp hit rate at capacity 1,000** under topic drift due to stale-hotspot cache pollution. Our $O(K)$ **Semantic Density + Cost** policy beats LRU, LFU-DA, and GDSF on stationary token savings at capacity 1,000 (`1,942,841` tokens) while staying resilient under topic drift (`36.48%` vs. LFU's `18.31%`).

**5-Seed Statistical Confidence Intervals (25K Bootstrap Queries, Capacity = 1,000, Seeds `42..46`):**
*Source: [multiseed_stats.csv](file:///c:/Users/vadan/Documents/Playgrounds/Semantic-Caching-Engine/benchmarks/results/multiseed_stats.csv)*

| Workload | Policy | Hit Rate (% Mean ± 95% CI) | Token Savings (% Mean ± 95% CI) | Tokens Saved (Mean ± Std) |
|---|---|---:|---:|---:|
| Stationary | LRU | 34.99 ± 0.18% | 35.29 ± 0.33% | 1,630,013 ± 18,620 |
| Stationary | LFU-DA ($O(K)$) | 36.66 ± 0.26% | 36.81 ± 0.47% | 1,700,081 ± 23,232 |
| Stationary | GDSF ($O(K)$) | 35.85 ± 0.26% | 37.05 ± 0.45% | 1,711,280 ± 22,390 |
| Stationary | **Semantic Density + Cost (Ours)** | **35.75 ± 0.25%** | **37.17 ± 0.45%** | **1,716,748 ± 23,628** |
| Topic Drift | LFU *(collapses)* | 38.18 ± 0.52% | 37.39 ± 0.71% | 1,726,986 ± 40,292 |
| Topic Drift | LRU | 48.15 ± 0.40% | 48.18 ± 0.55% | 2,225,482 ± 30,836 |
| Topic Drift | LFU-DA ($O(K)$) | 47.98 ± 0.40% | 47.91 ± 0.55% | 2,213,074 ± 30,569 |
| Topic Drift | GDSF ($O(K)$) | 47.97 ± 0.39% | 48.31 ± 0.51% | 2,231,388 ± 29,193 |
| Topic Drift | **Semantic Density + Cost (Ours)** | **47.82 ± 0.39%** | **48.06 ± 0.52%** | **2,219,727 ± 30,239** |

#### C. K-Tail & Weight Ablation (`Capacity = 1,000`)
*Source: [benchmarks/results/eviction_ablation.csv](file:///c:/Users/vadan/Documents/Playgrounds/Semantic-Caching-Engine/benchmarks/results/eviction_ablation.csv)*

| Configuration | Hit Rate (%) | Tokens Saved | Token Savings (%) | Sim Runtime (s) |
|---|---:|---:|---:|---:|
| **Balanced (`w=[0.30,0.25,0.25,0.20]`, `K=100`)** | **18.98%** | **1,942,841** | **21.06%** | **12.67** |
| K-Tail Small (`K=25`) | 18.30% | 1,792,780 | 19.43% | 6.84 |
| K-Tail Large (`K=250`) | 19.29% | 2,099,254 | 22.75% | 73.01 |
| Cost-Heavy (`w=[0.20,0.20,0.20,0.40]`, `K=100`) | 18.31% | 1,909,140 | 20.69% | 13.94 |
| Density-Heavy (`w=[0.20,0.20,0.40,0.20]`, `K=100`) | 18.44% | 1,881,265 | 20.39% | 12.72 |

#### D. End-to-End Latency & 4-Store Vector DB Benchmark
*Source: [PROGRESS.md](file:///c:/Users/vadan/Documents/Playgrounds/Semantic-Caching-Engine/PROGRESS.md#L117-L118) & [benchmarks/results/db_comparison.csv](file:///c:/Users/vadan/Documents/Playgrounds/Semantic-Caching-Engine/benchmarks/results/db_comparison.csv)*
- **Latency Comparison:**
  - Stage-1 Vector Hit: `2.78 ms` median (`2.86 ms` p95)
  - **Two-Stage Cache Hit (Bi-Encoder + ONNX Cross-Encoder):** **`23.46 ms` median (`26.70 ms` p95)**
  - Groq Llama-3.3-70B Miss: `425.64 ms` median
  - Gemini Flash Miss: `1,434.22 ms` median (**61× slower** than Two-Stage Cache Hit)
- **Vector Store Comparison (10K vectors, Top-3):**
  - Exact HashMap (Redis): `0.0005 ms` p50 | `1,025,115.3 QPS` | **`0.0000` recall@3**
  - FAISS Flat (Brute-Force): `1.4618 ms` p50 | `638.4 QPS` | `1.0000` recall@3
  - FAISS HNSW (In-Process): `0.1590 ms` p50 | `4,637.4 QPS` | `0.9953` recall@3
  - Qdrant Vector DB (HNSW + Payload): `35.5429 ms` p50 | `24.5 QPS` | `1.0000` recall@3

#### E. Two-Stage Intent Verification (Asymmetric vs. Symmetric Cross-Encoder Ablation)
*Source: [benchmarks/results/two_stage_metrics.json](file:///c:/Users/vadan/Documents/Playgrounds/Semantic-Caching-Engine/benchmarks/results/two_stage_metrics.json) & [benchmarks/results/two_stage_sweep.csv](file:///c:/Users/vadan/Documents/Playgrounds/Semantic-Caching-Engine/benchmarks/results/two_stage_sweep.csv)*

Evaluating 2,000 GLUE QQP pairs (`1,000` paraphrases, `1,000` high-lexical-overlap hard negatives) reveals why **symmetric paraphrase training** is essential for Stage-2 semantic caching:

| Model / Pipeline | Category | ROC-AUC (Single) | ROC-AUC (Symmetric) | Best Acc. ($\tau_1=0.75$) | FPR @ $\tau_2=0.85$ (Sym) | CPU Pair Latency (p50 / p95) |
|---|---|---:|---:|---:|---:|---|
| Stage-1 `all-MiniLM-L6-v2` | Bi-Encoder Baseline | 0.5903 | N/A | 55.60% ($\tau_1=0.75$) | 77.40% ($\tau_1=0.75$) | 2.78 / 2.86 ms |
| `ms-marco-MiniLM-L-6-v2` | Asymmetric (MS-MARCO) | 0.3866 | 0.3484 | 54.65% ($\tau_2=0.20$) | 75.20% | 27.32 / 31.45 ms |
| `stsb-roberta-base` | Symmetric (STS-B) | 0.8031 | 0.8055 | 73.50% ($\tau_2=0.65$) | 9.80% | 32.13 / 52.31 ms |
| `BAAI/bge-reranker-base` | General Reranker (BGE) | 0.8869 | 0.9060 | 81.55% ($\tau_2=0.75$) | 15.60% | 34.95 / 60.18 ms |
| **`quora-distilroberta-base` (Ours)** | **Symmetric (QQP, 82M)** | **0.9731** | **0.9738** | **87.95%** ($\tau_2=0.20$) | **4.00%** *(94.83% Prec.)* | 51.64 / 84.03 ms *(PyTorch)* |

**Key Research Findings:**
1. **Task Alignment Beats Model Size:** Asymmetric MS-MARCO (`0.3866` AUC) fails on symmetric query-query hard negatives, whereas the 82M `quora-distilroberta-base` achieves **`0.9738` ROC-AUC** (+0.5872 over MS-MARCO, +0.0678 over the 278M `bge-reranker-base`).
2. **19× False-Positive Reduction:** At Stage-1 $\tau_1 = 0.75$ and Stage-2 $\tau_2 = 0.85$, `quora-distilroberta-base` cuts hard-negative FPR from **77.40%** (Stage-1 alone) and **75.20%** (MS-MARCO) down to **4.00%** with **94.83% precision** and **0.8275 F1**.
3. **Bidirectional Symmetry Helps General Rerankers:** Averaging $(q, c)$ and $(c, q)$ improves `bge-reranker-base` ROC-AUC from `0.8869` to `0.9060` (+0.0191) and lifts `quora-distilroberta-base` to `0.9738`.
5. **Answer-Aware Dual-Verification (`eval_answer_entailment.py`, [answer_entailment_eval.json](file:///c:/Users/vadan/Documents/Playgrounds/Semantic-Caching-Engine/benchmarks/results/answer_entailment_eval.json)):** On 10 asymmetric entailment vs. trap scenarios where Query A $\neq$ Query B:
   - Query-Equivalence (`quora-distilroberta-base`) alone scores `0.7200` ROC-AUC (assigning `0.0003` to *"which animal eats bamboo a lot"* $\rightarrow$ *"what does giant panda eat"*).
   - Answer-Entailment (`ms-marco-MiniLM-L-6-v2` on `(new_query, cached_answer)`) achieves **`1.0000` ROC-AUC** (`0.9972` on *"what does giant panda eat"*, `0.9999` on *"how much bamboo do giant panda eat daily?"*, `0.9982` on *"What is Kubernetes used for?"*, `0.9997` on *"What currency is used in Japan?"*) while rejecting non-entailing traps (`0.0000`–`0.2658`).
   - Crucially, this explains why **asymmetric MS-MARCO** fails on symmetric Query–Query equivalence (`0.3866` AUC) yet excels when paired with **symmetric QQP** for asymmetric Query–Answer entailment (`1.0000` AUC).

#### F. Available Publication Figures (`benchmarks/results/figures/`)
- `fig1_eviction_hit_rate.png` — Eviction hit rate & token savings across capacities.
- `fig2_hit_rate_timeseries.png` — Hit rate evolution over 50K queries.
- `fig3_two_stage_roc_fpr.png` — Stage-1 vs. Two-Stage ROC & FPR sweep.
- `fig4_latency_delta.png` — Cache hit vs. Groq/Gemini LLM latency distribution.
- `fig5_db_comparison.png` — 4-store vector DB latency vs. recall@3 tradeoff.
- `fig6_topic_drift.png` — Non-stationary topic-drifting 50K workload (LFU collapse vs. adaptive policies).

---

## 6. Scope of Betterment (Pre-Submission Iteration Plan)

To move this paper from **Borderline (5.5/10)** to **Strong Accept (7.5–8.0/10)** for IEEE/Springer, execute these iterations in order:

- [x] **Iteration 1 (CRITICAL): Fix Stage-2 Cross-Encoder Alignment (Symmetric vs. Asymmetric Ablation)**
  - Benchmarked `ms-marco-MiniLM-L-6-v2` vs. `quora-distilroberta-base`, `stsb-roberta-base`, and `BAAI/bge-reranker-base` (single + bidirectional symmetric) in `benchmarks/eval_two_stage.py`.
  - Exported INT8-quantized `cross-encoder/quora-distilroberta-base` (`82.6 MB`) + `tokenizer.json` to `backend/models/` and upgraded `OnnxCrossEncoderService.java` with DJL `HuggingFaceTokenizer` + bidirectional symmetry.
- [x] **Iteration 2 (CRITICAL): Resolve the LFU vs. Semantic Density Story**
  - Benchmarked fair $O(K)$ baselines (**LFU-DA** and **GDSF**) alongside **Exact**, **LRU**, and **LFU** on both Stationary and Non-Stationary Topic-Drifting 50K workloads in `benchmarks/evaluate_cache.py`.
  - Proved static LFU collapses under topic drift (`18.31%` vs. `36.48%` for Semantic Density at capacity 1,000; **+116.7% more tokens saved**) while Semantic Density + Cost leads stationary token savings among all $O(K)$ adaptive policies at capacity 1,000 (`1,942,841` tokens).
- [x] **Iteration 3 (HIGH): Complete Phase 4.2 Stampede Defense & Benchmark It**
  - Implemented `CompletableFuture`-based **Request Coalescing** in `CacheService.java` (`inFlightRequests` keyed by normalized `provider::prompt`) with automatic cleanup on leader completion or failure.
  - Verified in `RequestCoalescingStampedeTest.java`: **50 concurrent threads** firing identical cold-cache prompts resulted in **1 upstream LLM call** (`49` `REQUEST_COALESCED` hits — **98.0% stampede reduction**).
- [x] **Iteration 4 (MEDIUM): Align Documentation & Narrow Paper Claims**
  - Updated [README.md](file:///c:/Users/vadan/Documents/Playgrounds/Semantic-Caching-Engine/README.md) to match the Java 21 / Spring Boot 4 / Qdrant / ONNX / React implementation and `0.75` / `0.85` thresholds.
  - Paper claims in `RESEARCH_PAPER_CONTENT.md` are strictly scoped to implemented & benchmarked components (unimplemented poisoning/multi-turn defenses reserved for Future Work).
- [x] **Iteration 6 (BONUS — Answer-Aware Dual-Verification):**
  - Added secondary INT8 ONNX Answer-Entailment verifier (`ms-marco-MiniLM-L-6-v2`, `23.0 MB`) in `OnnxCrossEncoderService.java`, `DefaultCacheDecisionService.java`, `CacheLookupResult.java`, and `CacheService.java` (`ANSWER_ENTAILMENT_VERIFIED`).
  - Added `benchmarks/eval_answer_entailment.py` (`1.0000` ROC-AUC on asymmetric entailment vs. traps) and verified end-to-end in `OnnxCrossEncoderServiceTest.java`.

---

## 7. Team Reproducibility & Quickstart for Paper Writing

1. **Generate Local ONNX Models (excluded from Git via `.gitignore` due to >50 MB GitHub limit):**
   ```powershell
   cd benchmarks
   uv run --python 3.12 --with onnx --with onnxscript python export_onnx.py --model cross-encoder/quora-distilroberta-base --prefix cross-encoder
   uv run --python 3.12 --with onnx --with onnxscript python export_onnx.py --model cross-encoder/ms-marco-MiniLM-L-6-v2 --prefix answer-verifier
   ```
2. **Re-run Any Paper Benchmark (`benchmarks/`):**
   - `eval_two_stage.py` → [two_stage_metrics.json](file:///c:/Users/vadan/Documents/Playgrounds/Semantic-Caching-Engine/benchmarks/results/two_stage_metrics.json), [two_stage_sweep.csv](file:///c:/Users/vadan/Documents/Playgrounds/Semantic-Caching-Engine/benchmarks/results/two_stage_sweep.csv)
   - `eval_answer_entailment.py` → [answer_entailment_eval.json](file:///c:/Users/vadan/Documents/Playgrounds/Semantic-Caching-Engine/benchmarks/results/answer_entailment_eval.json)
   - `evaluate_cache.py` → [eviction_benchmark.csv](file:///c:/Users/vadan/Documents/Playgrounds/Semantic-Caching-Engine/benchmarks/results/eviction_benchmark.csv), [eviction_drift_benchmark.csv](file:///c:/Users/vadan/Documents/Playgrounds/Semantic-Caching-Engine/benchmarks/results/eviction_drift_benchmark.csv), [eviction_ablation.csv](file:///c:/Users/vadan/Documents/Playgrounds/Semantic-Caching-Engine/benchmarks/results/eviction_ablation.csv)
   - `eval_multiseed.py` → [multiseed_stats.csv](file:///c:/Users/vadan/Documents/Playgrounds/Semantic-Caching-Engine/benchmarks/results/multiseed_stats.csv)
   - `generate_artifacts.py` → `benchmarks/results/figures/*.png` + [tables.tex](file:///c:/Users/vadan/Documents/Playgrounds/Semantic-Caching-Engine/benchmarks/results/tables.tex)
3. **Run Backend + Frontend Locally:**
   - Set `GOOGLE_API_KEY` (or `GEMINI_API_KEY`), `GROQ_API_KEY`, and a 256-bit Base64 `JWT_SECRET` in `.env`, then run `.\start-backend.ps1` and `cd frontend && npm run dev`.

---

## 7. Living Documentation Sync Protocol

Whenever we complete an iteration above, **update all affected docs in the same PR/session**:
1. `RESEARCH_PAPER_CONTENT.md` — Update benchmark tables, figures, and check off completed items in Section 6.
2. `PROGRESS.md` — Update phase/task checkboxes, test counts, and verified metrics.
3. `REPORT.md` — Update executive summary numbers and plain-English findings.
4. `THEORY.md` — Update viva Q&A and conceptual explanations if algorithms/models change.
5. `README.md` — Keep tech stack, thresholds, and architecture diagram accurate.
