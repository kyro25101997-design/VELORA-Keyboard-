#!/usr/bin/env python3
"""Build the VELORA emoji asset from the official Unicode emoji-test.txt."""
from __future__ import annotations

import argparse
import json
import re
import urllib.request
from collections import OrderedDict
from pathlib import Path

SOURCE_URL = "https://unicode.org/Public/emoji/latest/emoji-test.txt"
CATEGORY_MAP = OrderedDict([
    ("Smileys & Emotion", ("😀", "Smileys & Emotion")),
    ("People & Body", ("👤", "People & Body")),
    ("Animals & Nature", ("🐻", "Animals & Nature")),
    ("Food & Drink", ("🍔", "Food & Drink")),
    ("Travel & Places", ("🚗", "Travel & Places")),
    ("Activities", ("⚽", "Activities")),
    ("Objects", ("💡", "Objects")),
    ("Symbols", ("💕", "Symbols")),
    ("Flags", ("🚩", "Flags")),
])
MODIFIERS = set(range(0x1F3FB, 0x1F400))


def download_text(url: str) -> str:
    request = urllib.request.Request(url, headers={"User-Agent": "VELORA-Emoji-Dataset-Builder/1.0"})
    with urllib.request.urlopen(request, timeout=45) as response:
        return response.read().decode("utf-8")


def build_dataset(source: str) -> dict:
    groups: dict[str, list[str]] = {name: [] for name in CATEGORY_MAP}
    variants: dict[str, list[str]] = {}
    current_group: str | None = None
    seen: set[str] = set()

    for raw_line in source.splitlines():
        line = raw_line.strip()
        group_match = re.match(r"#\s*group:\s*(.+)$", line)
        if group_match:
            current_group = group_match.group(1).strip()
            continue
        if not line or line.startswith("#") or current_group not in groups:
            continue
        match = re.match(r"([0-9A-F ]+)\s*;\s*([a-z-]+)\s*#", line)
        if not match or match.group(2) != "fully-qualified":
            continue
        codepoints = [int(value, 16) for value in match.group(1).split()]
        emoji = "".join(chr(value) for value in codepoints)
        has_modifier = any(value in MODIFIERS for value in codepoints)
        if has_modifier:
            base = "".join(chr(value) for value in codepoints if value not in MODIFIERS)
            variants.setdefault(base, [])
            if emoji not in variants[base]:
                variants[base].append(emoji)
            continue
        if emoji not in seen:
            groups[current_group].append(emoji)
            seen.add(emoji)

    categories = []
    for unicode_group, (icon, title) in CATEGORY_MAP.items():
        categories.append({
            "id": re.sub(r"[^a-z]+", "-", unicode_group.lower()).strip("-"),
            "name": title,
            "icon": icon,
            "emojis": groups[unicode_group],
        })
    # Keep only variants whose unmodified base is present in a visible category.
    visible = {emoji for values in groups.values() for emoji in values}
    variants = {base: values for base, values in variants.items() if base in visible}
    return {
        "source": SOURCE_URL,
        "categories": categories,
        "skinToneVariants": variants,
    }


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--output", default="app/src/main/assets/emoji/all_emojis.json")
    parser.add_argument("--source-file", help="Use a previously downloaded emoji-test.txt")
    args = parser.parse_args()
    source = Path(args.source_file).read_text(encoding="utf-8") if args.source_file else download_text(SOURCE_URL)
    dataset = build_dataset(source)
    total = sum(len(category["emojis"]) for category in dataset["categories"])
    if total < 1000:
        raise SystemExit(f"Refusing to write incomplete emoji dataset: only {total} base emojis")
    output = Path(args.output)
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(json.dumps(dataset, ensure_ascii=False, separators=(",", ":")) + "\n", encoding="utf-8")
    print(f"Generated {output}: {total} base emojis, {sum(map(len, dataset['skinToneVariants'].values()))} skin-tone variants")


if __name__ == "__main__":
    main()
