#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Download and verify approved packages, then smoke-test the Termux binary."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import subprocess
import tempfile
from urllib.request import urlopen

HERE = Path(__file__).resolve().parent
ASSETS = HERE.parent.parent / "app/src/main/assets"
DEFAULT_WORK = Path(os.environ.get("BERGAMOT_WORK", Path.home() / ".cache/bergamot-work"))
LEGACY_BASE = "https://storage.googleapis.com/bergamot-models-sandbox/0.3.3"
MOZILLA_BASE = "https://firefox-settings-attachments.cdn.mozilla.net"
SAMPLES = {
    "en": "Good morning, how are you today?",
    "pt": "Bom dia, como você está hoje?",
    "ja": "こんにちは。今日は元気ですか？",
    "ko": "안녕하세요. 오늘 기분이 어떠세요?",
    "ru": "Доброе утро, как вы сегодня?",
    "ar": "صباح الخير، كيف حالك اليوم؟",
}


def read_catalog():
    catalog = {}
    for name in ("bergamot-0.3.3.json", "bergamot-mozilla-v1.json", "bergamot-mozilla-v2.json"):
        for pair, model in json.loads((ASSETS / name).read_text()).items():
            catalog.setdefault(pair, model)
    return catalog


def verify(path, spec):
    if not path.is_file() or path.stat().st_size != spec["size"]:
        return False
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(65536), b""):
            digest.update(chunk)
    return digest.hexdigest() == spec["expectedSha256Hash"]


def download(pair, key, spec, directory):
    name = key + (".spm" if key in ("vocab", "srcvocab", "trgvocab") else ".bin")
    path = directory / name
    if verify(path, spec):
        return
    location = spec.get("attachmentLocation")
    url = f"{MOZILLA_BASE}/{location}" if location else f"{LEGACY_BASE}/{pair}/{spec['name']}"
    print(f"Downloading {pair}/{name} ({spec['size'] / 1048576:.1f} MiB)", flush=True)
    fd, tmp_name = tempfile.mkstemp(prefix=name + ".", dir=directory)
    tmp = Path(tmp_name)
    try:
        with os.fdopen(fd, "wb") as out, urlopen(url, timeout=60) as stream:
            received = 0
            for chunk in iter(lambda: stream.read(65536), b""):
                received += len(chunk)
                if received > spec["size"]:
                    raise ValueError(f"Unexpected size: {url}")
                out.write(chunk)
        if not verify(tmp, spec):
            raise ValueError(f"Hash or size mismatch: {url}")
        tmp.replace(path)
    finally:
        tmp.unlink(missing_ok=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("pairs", nargs="*", default=["enpt", "enja", "jaen"])
    parser.add_argument("--work", type=Path, default=DEFAULT_WORK)
    parser.add_argument("--download-only", action="store_true")
    parser.add_argument("--text", help="Custom source text (one direction only)")
    args = parser.parse_args()
    if args.text is not None and len(args.pairs) != 1:
        parser.error("--text requires exactly one direction")
    catalog = read_catalog()
    binary = args.work / "build-arm64-v8a/bergamot_smoke"
    if not args.download_only and not binary.is_file():
        parser.error(f"Build the native library first: {binary} not found")
    for pair in args.pairs:
        if pair not in catalog:
            parser.error(f"Unknown direction: {pair}")
        if not args.download_only and args.text is None and pair[:2] not in SAMPLES:
            parser.error(f"Use --text to provide a sample in {pair[:2]}")
    failures = []
    for pair in args.pairs:
        model = catalog[pair]
        directory = args.work / "smoke-models" / pair
        directory.mkdir(parents=True, exist_ok=True)
        keys = ["model", "lex"] + (["vocab"] if "vocab" in model else ["srcvocab", "trgvocab"])
        try:
            for key in keys:
                download(pair, key, model[key], directory)
            if not args.download_only:
                # Separate processes prevent one failed model from hiding the
                # result of the other directions.
                subprocess.run(
                    [str(binary), str(directory), pair[:2] + "->" + pair[2:],
                     args.text if args.text is not None else SAMPLES[pair[:2]]],
                    check=True,
                )
        except (OSError, ValueError, subprocess.CalledProcessError) as error:
            failures.append(pair)
            print(f"{pair}: FAILED ({error})", flush=True)
        else:
            print(f"{pair}: OK", flush=True)
    print("Failed directions:", ", ".join(failures) if failures else "none")
    return 1 if failures else 0


if __name__ == "__main__":
    raise SystemExit(main())
