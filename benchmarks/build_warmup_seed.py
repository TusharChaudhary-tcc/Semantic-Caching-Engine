"""
Generate a compact pre-embedded cache warm-up seed file for Spring Boot startup.

Selects the Top N most frequent unique Q&A pairs from Knowledge/chatbot_arena_dataset.csv,
computes real 768-dimensional embeddings using Google's gemini-embedding-001
(taskType=SEMANTIC_SIMILARITY, matching GeminiEmbeddingService.java), and writes
backend/src/main/resources/seed/warmup_cache.json.

Usage:
    uv run --python 3.12 python build_warmup_seed.py --limit 150
"""

from __future__ import annotations

import argparse
import json
import os
from pathlib import Path
import time
import urllib.error
import urllib.request
import uuid
import pandas as pd

BENCH_DIR = Path(__file__).resolve().parent
ROOT_DIR = BENCH_DIR.parent
ARENA_CSV = ROOT_DIR / "Knowledge" / "chatbot_arena_dataset.csv"
ENV_FILE = ROOT_DIR / ".env"
OUT_JSON = ROOT_DIR / "backend" / "src" / "main" / "resources" / "seed" / "warmup_cache.json"


def load_api_key() -> str:
    for var in ("GOOGLE_API_KEY", "GEMINI_API_KEY"):
        val = os.environ.get(var, "").strip()
        if val:
            return val
    if ENV_FILE.exists():
        for line in ENV_FILE.read_text(encoding="utf-8").splitlines():
            line = line.strip()
            if not line or line.startswith("#") or "=" not in line:
                continue
            k, v = line.split("=", 1)
            if k.strip() in ("GOOGLE_API_KEY", "GEMINI_API_KEY") and v.strip():
                return v.strip()
    raise RuntimeError("GOOGLE_API_KEY or GEMINI_API_KEY must be set in env or .env")


def batch_embed_gemini(prompts: list[str], api_key: str) -> list[list[float]]:
    url = f"https://generativelanguage.googleapis.com/v1beta/models/gemini-embedding-001:batchEmbedContents?key={api_key}"
    requests_payload = [
        {
            "model": "models/gemini-embedding-001",
            "content": {"parts": [{"text": p}]},
            "taskType": "SEMANTIC_SIMILARITY",
            "outputDimensionality": 768,
        }
        for p in prompts
    ]
    body = json.dumps({"requests": requests_payload}).encode("utf-8")
    for attempt in range(3):
        req = urllib.request.Request(
            url,
            data=body,
            headers={"Content-Type": "application/json"},
            method="POST",
        )
        try:
            with urllib.request.urlopen(req, timeout=30) as resp:
                data = json.loads(resp.read().decode("utf-8"))
            return [[round(float(x), 6) for x in emb["values"]] for emb in data["embeddings"]]
        except urllib.error.HTTPError as exc:
            if exc.code == 429 and attempt < 2:
                print("  Rate limit (429) hit; waiting 62s before retry...")
                time.sleep(62)
                continue
            raise
    raise RuntimeError("Failed to batch embed after retries")


def main() -> None:
    parser = argparse.ArgumentParser(description="Build warmup_cache.json from dataset")
    parser.add_argument("--limit", type=int, default=150)
    args = parser.parse_args()

    api_key = load_api_key()
    df = pd.read_csv(ARENA_CSV)
    # Filter clean, self-contained questions/instructions (>= 12 chars) and rank by frequency
    df = df[df["prompt"].astype(str).str.len().between(12, 500) & df["response"].astype(str).str.len().between(12, 1800)]
    freq = df["prompt"].value_counts()
    top_prompts = freq.head(args.limit).index.tolist()

    # Representative row per top prompt
    first_rows = df.drop_duplicates(subset=["prompt"]).set_index("prompt")

    records = []
    batch_size = 50
    for start in range(0, len(top_prompts), batch_size):
        batch = top_prompts[start : start + batch_size]
        print(f"Embedding batch {start // batch_size + 1} ({len(batch)} prompts) via gemini-embedding-001...")
        vectors = batch_embed_gemini(batch, api_key)
        for prompt_text, vec in zip(batch, vectors):
            row = first_rows.loc[prompt_text]
            records.append(
                {
                    "id": str(uuid.uuid5(uuid.NAMESPACE_URL, f"warmup::{prompt_text}")),
                    "prompt": str(prompt_text).strip(),
                    "answer": str(row["response"]).strip(),
                    "model": "dataset-warmup",
                    "embeddingModel": "gemini-embedding-001",
                    "estimatedTokens": int(row["estimated_tokens"]),
                    "generationLatencyMs": int(row["generation_latency_ms"]),
                    "datasetFrequency": int(freq[prompt_text]),
                    "vector": vec,
                }
            )

    OUT_JSON.parent.mkdir(parents=True, exist_ok=True)
    OUT_JSON.write_text(json.dumps(records), encoding="utf-8")
    size_kb = OUT_JSON.stat().st_size / 1024.0
    print(f"\nSaved {len(records)} pre-embedded dataset entries to {OUT_JSON} ({size_kb:.1f} KB)")
    print("\nTop 10 seeded dataset prompts:")
    for r in records[:10]:
        print(f"  [{r['datasetFrequency']}x] {r['prompt']}")


if __name__ == "__main__":
    main()
