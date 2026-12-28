#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Generate FrostKeys' compact pair lookup from xsalazar/emoji-kitchen-backend metadata.

Usage: python3 tools/update-emoji-kitchen.py /path/to/metadata.json
Only the codepoints, dates, and URL orientation are kept; no artwork is downloaded.
"""
import gzip
import json
import re
import struct
import sys
from pathlib import Path

BASE = "https://www.gstatic.com/android/keyboard/emojikitchen/"
OUTPUT = Path(__file__).resolve().parents[1] / "app/src/main/assets/emojikitchen/emojikitchen_data.bin.gz"


def u(codepoint):
    if not re.fullmatch(r"[0-9a-f]+(?:-[0-9a-f]+)*", codepoint):
        raise ValueError(f"Invalid codepoint: {codepoint}")
    return "-".join("u" + part for part in codepoint.split("-"))


def generate(metadata):
    emojis = metadata["knownSupportedEmoji"]
    indices = {emoji: i for i, emoji in enumerate(emojis)}
    assert len(indices) == len(emojis) <= 65535
    pairs = {}
    for x, entry in metadata["data"].items():
        for y, records in entry["combinations"].items():
            latest = [record for record in records if record["isLatest"]]
            if not latest:
                continue
            assert len(latest) == 1
            record = latest[0]
            a, b, date = record["leftEmojiCodepoint"], record["rightEmojiCodepoint"], record["date"]
            assert {a, b} == {x, y} and a in indices and b in indices
            assert re.fullmatch(r"\d{8}", date)
            assert record["gStaticUrl"] == f"{BASE}{date}/{u(a)}/{u(a)}_{u(b)}.png"
            key = tuple(sorted((indices[a], indices[b])))
            value = (indices[a], indices[b], date)
            assert key not in pairs or pairs[key] == value
            pairs[key] = value
    dates = sorted({date for _, _, date in pairs.values()})
    assert len(dates) <= 128
    date_ids = {date: i for i, date in enumerate(dates)}
    rows = [[] for _ in emojis]
    for a, b, date in pairs.values():
        rows[a].append((b, 0x80 | date_ids[date]))
        if a != b:
            rows[b].append((a, date_ids[date]))
    result = bytearray(struct.pack(">H", len(emojis)))
    for emoji in emojis:
        value = emoji.encode("ascii")
        result += bytes([len(value)]) + value
    result += bytes([len(dates)])
    for date in dates:
        result += bytes([len(date)]) + date.encode("ascii")
    for row in rows:
        result += struct.pack(">H", len(row))
        for other, flags in sorted(row):
            result += struct.pack(">HB", other, flags)
    return gzip.compress(result, compresslevel=9, mtime=0), len(emojis), len(pairs)


if __name__ == "__main__":
    with open(sys.argv[1], encoding="utf-8") as source:
        compressed, emoji_count, pair_count = generate(json.load(source))
    OUTPUT.write_bytes(compressed)
    print(f"{emoji_count} emojis, {pair_count} unordered pairs, {len(compressed)} compressed bytes")
