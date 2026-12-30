#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Reproducible, pinned-source INT8 release preparation; no Android SDK needed."""
import argparse
import hashlib
import json
import re
from pathlib import Path
import shutil
import tempfile
import urllib.request
import zipfile

import numpy as np
import onnxruntime as ort
from onnxruntime.quantization import QuantType, quantize_dynamic

CATALOG = Path(__file__).resolve().parents[1] / "app/src/main/assets/gector-models.json"
SAMPLES = {
    "pt-br": ["A casa são muito bonito.", "Nós vai ao cinema.", "Voce esta cansada?", "Vou a praia.", "Hoje eu acordei cedo e estou bem."],
    "pt-pt": ["A casa são muito bonito.", "Nós vai ao cinema.", "Voce esta cansada?", "Vou a praia.", "Hoje acordei cedo e estou bem."],
    "en": ["She go to school every day.", "I has a book.", "They is happy.", "This is a good day."],
    "es": ["Ella tienen un libro.", "Las casas son bonito.", "Nosotros va al cine.", "Hoy hace buen tiempo."],
    "fr": [
        "Les maisons est grandes.", "Je suis aller au cinéma.", "Nous parle français.", "Il fait beau aujourd'hui.",
        "Je suis très heureux de vous rencontrer.", "Les enfants jouent dans le jardin.",
        "Elle mange une pomme.", "Nous avons parlé hier.", "Ils est fatigués.",
        "Je veux aller à la plage.", "Les fleurs est belles.", "Tu parle très vite.",
        "Il a des livres intéressants.", "Nous sont partis tôt.",
    ],
    "de": ["Ich haben ein Buch.", "Wir geht ins Kino.", "Die Kinder spielt.", "Heute ist ein schöner Tag."],
    "it": ["Io hanno un libro.", "Noi va al cinema.", "Le case sono bello.", "Oggi è una bella giornata."],
    "nl": ["Ik hebben een boek.", "Wij gaat naar school.", "De kinderen speelt.", "Vandaag is een mooie dag."],
}

def sha(path):
    with path.open("rb") as f:
        return hashlib.file_digest(f, "sha256").hexdigest()

def fetch(pack, entry, source):
    dest = source / entry["name"]
    if not dest.exists():
        url = f'https://huggingface.co/proofbird/gector-bert-{pack["id"]}/resolve/{pack["revision"]}/{entry["name"]}'
        with urllib.request.urlopen(url, timeout=120) as response, dest.open("wb") as out:
            shutil.copyfileobj(response, out)
    if dest.stat().st_size != entry["size"] or sha(dest) != entry["sha256"]:
        raise ValueError(f"Source verification failed: {entry['name']}")

def decisions(model, source, samples):
    cfg = json.loads((source / "config.json").read_text())
    defaults = json.loads((source / "gector-meta.json").read_text())["defaults"]
    keep = next(int(k) for k, v in cfg["id2label"].items() if v == cfg.get("keep_label", "$KEEP"))
    wrong = next(int(k) for k, v in cfg["d_id2label"].items() if v == cfg.get("incorrect_label", "$INCORRECT"))
    threshold = max(0.8, defaults.get("min_error_prob", 0.8))
    vocab = json.loads((source / "tokenizer.json").read_text())["model"]["vocab"]
    def encode(sample):
        ids = [vocab["[CLS]"]]
        starts = [0]
        for word in re.findall(r"[\w]+(?:['’][\w]+)?|[^\s]", sample):
            starts.append(len(ids))
            for part in re.findall(r"[^\W_]+|[^\s]", word):
                start = 0
                pieces = []
                while start < len(part):
                    found = False
                    for end in range(len(part), start, -1):
                        piece = ("" if start == 0 else "##") + part[start:end]
                        if piece in vocab:
                            pieces.append(vocab[piece])
                            start = end
                            found = True
                            break
                    if not found:
                        pieces = [vocab["[UNK]"]]
                        break
                ids.extend(pieces)
        return np.array([ids + [vocab["[SEP]"]]], dtype=np.int64), starts
    options = ort.SessionOptions()
    options.intra_op_num_threads = 2
    options.inter_op_num_threads = 1
    session = ort.InferenceSession(str(model), sess_options=options, providers=["CPUExecutionProvider"])
    def softmax(x):
        e = np.exp(x - x.max(axis=-1, keepdims=True))
        return e / e.sum(axis=-1, keepdims=True)
    results = []
    for sample in samples:
        ids, starts = encode(sample)
        outputs = session.run(["logits_labels", "logits_d"], {"input_ids": ids, "attention_mask": np.ones_like(ids)})
        assert all(np.isfinite(y).all() for y in outputs)
        lp, dp = [softmax(y[0]) for y in outputs]
        best = np.argmax(lp, axis=-1)
        tags = []
        if np.any(dp[starts, wrong] >= threshold):
            for i in starts:
                k = best[i]
                if k != keep and lp[i,k] >= threshold and lp[i,k] > lp[i,keep] + defaults.get("keep_confidence", 0):
                    tags.append((i, int(k)))
        results.append(tags)
    return results

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--id", choices=SAMPLES, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--source", type=Path, help="Optional cache of original files")
    args = parser.parse_args()
    pack = next(p for p in json.loads(CATALOG.read_text()) if p["id"] == args.id)
    original = next(f for f in pack["files"] if f["name"] == "model.onnx")
    args.output.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="gector-") as tmp:
        source = args.source or Path(tmp)
        source.mkdir(parents=True, exist_ok=True)
        for entry in pack["files"]:
            fetch(pack, entry, source)
        target = args.output / "model.onnx"
        # French crosses the edit-confidence threshold with per-tensor weights.
        # Per-channel INT8 preserves each projection channel's scale; keep the
        # same strict FP32 parity gate and the existing method for other packs.
        per_channel = args.id == "fr"
        quantize_dynamic(str(source / "model.onnx"), str(target), weight_type=QuantType.QInt8,
                         op_types_to_quantize=["MatMul", "Gemm", "Gather"],
                         per_channel=per_channel)
        reference = decisions(source / "model.onnx", source, SAMPLES[args.id])
        compact = decisions(target, source, SAMPLES[args.id])
        print("FP32:", reference, "\nINT8:", compact)
        # Refuse publication if high-confidence edit decisions differ in the smoke corpus.
        if not any(reference) or reference != compact:
            raise RuntimeError("INT8 smoke comparison did not pass; original remains available")
        size = target.stat().st_size
        if size > original["size"] / 2:
            raise RuntimeError("Quantized model too large")
        manifest = {"id": args.id, "revision": pack["revision"], "originalSha256": original["sha256"],
                    "size": size, "sha256": sha(target)}
        (args.output / "manifest.json").write_text(json.dumps(manifest, indent=2) + "\n")
        with zipfile.ZipFile(args.output / "notices.zip", "w", zipfile.ZIP_DEFLATED) as z:
            for name in ("LICENSE", "NOTICE"):
                z.write(source / name, name)
            z.writestr("CHANGES.txt", f"Proofbird GECToR {args.id}\n"
                       f"Original revision: {pack['revision']}\nLicense: {pack['license']}\n"
                       f"FrostKeys modified the ONNX weights using dynamic QInt8 quantization "
                       f"({'per-channel' if per_channel else 'per-tensor'}).\n"
                       "Original: https://huggingface.co/proofbird/gector-bert-" + args.id + "\n")
        print(json.dumps(manifest))
if __name__ == "__main__":
    main()
