"""
Export a HuggingFace Cross-Encoder sequence-classification model + tokenizer.json
to ONNX format (with optional INT8 dynamic quantization) for Java ONNX Runtime.

Usage:
    uv run python export_onnx.py --model cross-encoder/quora-distilroberta-base
"""

from __future__ import annotations

import argparse
from pathlib import Path
import numpy as np
import onnxruntime as ort
import torch
from transformers import AutoModelForSequenceClassification, AutoTokenizer

ROOT_DIR = Path(__file__).resolve().parent.parent
DEFAULT_OUT_DIR = ROOT_DIR / "backend" / "models"


def export_model(model_id: str, out_dir: Path, quantize_int8: bool = True, prefix: str = "cross-encoder") -> None:
    out_dir.mkdir(parents=True, exist_ok=True)
    print(f"Loading [{model_id}]...")
    tokenizer = AutoTokenizer.from_pretrained(model_id)
    model = AutoModelForSequenceClassification.from_pretrained(model_id)
    model.eval()

    tokenizer.save_pretrained(str(out_dir))
    tok_json = out_dir / "tokenizer.json"
    if prefix != "cross-encoder" and tok_json.exists():
        tok_json.replace(out_dir / f"{prefix}-tokenizer.json")

    sample = tokenizer(
        "How do I reset my password?",
        "I forgot my password, how can I reset it?",
        return_tensors="pt",
        padding=True,
        truncation=True,
        max_length=256,
    )

    input_names = ["input_ids", "attention_mask"]
    dynamic_axes = {
        "input_ids": {0: "batch", 1: "sequence"},
        "attention_mask": {0: "batch", 1: "sequence"},
        "logits": {0: "batch"},
    }
    inputs = (sample["input_ids"], sample["attention_mask"])

    if "token_type_ids" in sample:
        input_names.append("token_type_ids")
        dynamic_axes["token_type_ids"] = {0: "batch", 1: "sequence"}
        inputs = (sample["input_ids"], sample["attention_mask"], sample["token_type_ids"])

    fp32_path = out_dir / f"{prefix}-fp32.onnx"
    final_path = out_dir / f"{prefix}.onnx"

    print(f"Exporting ONNX graph to [{fp32_path}]...")
    with torch.no_grad():
        torch.onnx.export(
            model,
            inputs,
            str(fp32_path),
            input_names=input_names,
            output_names=["logits"],
            dynamic_axes=dynamic_axes,
            opset_version=17,
            do_constant_folding=True,
            dynamo=False,
        )

    if quantize_int8:
        try:
            from onnxruntime.quantization import QuantType, quantize_dynamic

            print(f"Applying INT8 dynamic quantization -> [{final_path}]...")
            quantize_dynamic(
                model_input=str(fp32_path),
                model_output=str(final_path),
                weight_type=QuantType.QInt8,
            )
            fp32_path.unlink(missing_ok=True)
        except Exception as exc:
            print(f"Quantization skipped ({exc}); using FP32 ONNX.")
            fp32_path.replace(final_path)
    else:
        fp32_path.replace(final_path)

    # Verify ONNX Runtime parity
    sess = ort.InferenceSession(str(final_path), providers=["CPUExecutionProvider"])
    ort_inputs = {k: sample[k].numpy() for k in input_names}
    ort_logits = sess.run(None, ort_inputs)[0]
    with torch.no_grad():
        pt_logits = model(**sample).logits.numpy()
    max_diff = float(np.max(np.abs(ort_logits - pt_logits)))
    print(f"Export complete: {final_path} ({final_path.stat().st_size / 1e6:.1f} MB) | max logit diff vs PyTorch = {max_diff:.4f}")


def main() -> None:
    parser = argparse.ArgumentParser(description="Export HuggingFace Cross-Encoder to ONNX for Java")
    parser.add_argument("--model", default="cross-encoder/quora-distilroberta-base")
    parser.add_argument("--out-dir", type=Path, default=DEFAULT_OUT_DIR)
    parser.add_argument("--prefix", default="cross-encoder")
    parser.add_argument("--no-quantize", action="store_true")
    args = parser.parse_args()
    export_model(args.model, args.out_dir, quantize_int8=not args.no_quantize, prefix=args.prefix)


if __name__ == "__main__":
    main()
