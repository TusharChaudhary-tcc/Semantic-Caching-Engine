# 🧠 SemanticCache-LLM

> **Stop re-generating the same answers. Start caching with deep intent.**
>
> Built by **Vadanta Kumar Chauhaan** , **Uttam Upadhyay** , **Tushar Chaudhary**, **Vansh Gupta**

> **Confidential project.** The contents of this repository are for authorized use only.

## 🚀 Core Idea

LLM APIs are expensive and slow. Traditional lexical caching compares the text of a new request with previous requests, so it misses questions that have the same meaning but use different words.

**SemanticCache-LLM** converts each query into a semantic vector and checks whether a sufficiently similar answer already exists. When the cached answer passes both semantic verification stages, the system returns it without sending another request to the LLM.

## 🏗️ System Workflow

The request travels through the following pipeline:

1. A user submits a query through the frontend dashboard.
2. The backend converts the text query into a vector representation.
3. The vector database retrieves semantically similar cached queries.
4. The mathematical engine compares the query vectors and applies the similarity threshold.
5. Candidates with a Stage-1 cosine similarity score of at least **75%** (`0.75`) are forwarded to Stage-2.
6. An in-process ONNX Dual-Verification pipeline evaluates candidates: first symmetric Query-Equivalence (`cross-encoder/quora-distilroberta-base`, `>= 0.85`), then Answer-Entailment fallback (`cross-encoder/ms-marco-MiniLM-L-6-v2` on `(query, cachedAnswer)`, `>= 0.90`).
7. A verified match returns the cached answer in milliseconds (and concurrent identical requests are coalesced via `CompletableFuture`). Otherwise, the query is sent to Gemini (`gemini-flash-lite-latest`) or Groq for fresh LLM processing.

```mermaid
flowchart LR
	A[User Query] --> B[Frontend Dashboard]
	B --> C[Textual Query]
	C --> D[Vector Conversion]
	D --> E[(Vector Database)]
	E --> F[Mathematical Similarity Engine]
	F -->|Similarity >= 95%| G[Cross-Encoder Verification]
	F -->|Similarity < 95%| H[LLM Processing]
	G -->|Verified match| I[Return Cached Answer]
	G -->|Not considered a match| H
	H --> J[Generate and Store New Answer]
```

![SemanticCache-LLM workflow](Knowledge/WorkFlow.png)

## 🔍 Two-Stage Semantic Matching

### Stage 1: Vector Similarity

The textual query is encoded into a vector and compared against vectors in the cache. This stage is optimized for fast candidate retrieval. The mathematical engine uses the similarity score to filter out unrelated queries before deeper processing.

### Stage 2: Cross-Encoder Verification

The top candidate is passed to a lightweight pretrained cross-encoder. It processes the query pair together and produces a relevance score, allowing the system to verify whether the cached response genuinely matches the user’s intent.

## 🛠️ Tech Stack

| Layer | Technology or responsibility |
| --- | --- |
| Frontend | React 19 + Vite dashboard (`SkyIntro.jsx`) for submitting queries and inspecting live cache diagnostics |
| Backend | Java 21 + Spring Boot `4.1.2` API gateway with JWT rotation & `CompletableFuture` request coalescing |
| Text embedding | Google Gemini `gemini-embedding-001` (768-dim) / `all-MiniLM-L6-v2` (benchmarking) |
| Vector storage | Qdrant Vector DB (gRPC HNSW) with `InMemoryVectorRepository` zero-Docker fallback |
| Similarity & Eviction | Stage-1 cosine gate (`0.75`) + Novel Semantic Density & Cost-Weighted K-Tail (`K=100`) eviction |
| Verification | In-process ONNX Runtime (`cross-encoder/quora-distilroberta-base`, INT8) + DJL `HuggingFaceTokenizer` |
| LLM layer | Multi-provider routing: Google Gemini (`gemini-3.8-flash`) & Groq Cloud (`openai/gpt-oss-20b` / `llama-3.3-70b`) |
| Dataset | `Knowledge/chatbot_arena_dataset.csv` & `benchmarks/data/qqp_intent_eval.csv` |
| Benchmarks | Python 3.12 (`uv`), FAISS, PyTorch, ONNX Runtime, Matplotlib/Seaborn |

## 📁 Knowledge Assets

- [`Core-Idea.pdf`](Knowledge/Core-Idea.pdf): Core architecture and matching concept.
- [`WorkFlow.png`](Knowledge/WorkFlow.png): Visual request workflow.
- [`chatbot_arena_dataset.csv`](Knowledge/chatbot_arena_dataset.csv): Dataset available for experimentation and evaluation.