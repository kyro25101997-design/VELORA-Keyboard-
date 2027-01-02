#!/usr/bin/env python3
"""Build the offline Myanmar/Pali SQLite lexicon used by VELORA Keyboard.

Remote inputs are cached on disk (7 days by default) so CI retries do not
re-download large sources unnecessarily. DatarrX is streamed row-by-row into
the counters and is required by CI when REQUIRE_DATARRX=1.
"""
from __future__ import annotations

import json
import os
import re
import sqlite3
import sys
import time
import unicodedata
import urllib.error
import urllib.request
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DICT_DIR = ROOT / "app/src/main/assets/dict"
OUT_DB = DICT_DIR / "velora_dict.db"
CACHE_DIR = Path(os.environ.get("VELORA_SOURCE_CACHE", ROOT / ".cache/velora-dictionary-sources"))
CACHE_TTL_SECONDS = int(os.environ.get("VELORA_SOURCE_CACHE_TTL", str(7 * 24 * 60 * 60)))
REQUEST_TIMEOUT = int(os.environ.get("VELORA_HTTP_TIMEOUT", "30"))
REQUIRE_DATARRX = os.environ.get("REQUIRE_DATARRX", "0") == "1"
REQUIRE_ALL_SOURCES = os.environ.get("REQUIRE_ALL_SOURCES", "0") == "1"
MIN_DATARRX_ROWS = int(os.environ.get("MIN_DATARRX_ROWS", "300000"))

SOURCES = {
    "ohbendy_pali_conjuncts": (
        "https://raw.githubusercontent.com/ohbendy/Myanmar-font-resources/master/Burmese%20Pali%20conjuncts.txt",
        "pali", 50,
    ),
    "kanaung_wordlist": (
        "https://raw.githubusercontent.com/kanaung/wordlists/master/%E1%80%99%E1%80%BC%E1%80%94%E1%80%BA%E1%80%99%E1%80%AC%E1%80%85%E1%80%AC%E1%80%9C%E1%80%AF%E1%80%B6%E1%80%B8%E1%80%95%E1%80%B1%E1%80%AB%E1%80%84%E1%80%BA%E1%80%B8%20%E1%80%9E%E1%80%90%E1%80%BA%E1%80%95%E1%80%AF%E1%80%B6%E1%80%80%E1%80%BB%E1%80%99%E1%80%BA%E1%80%B8.txt",
        "my", 20,
    ),
    "chanmratekoko_words": (
        "https://raw.githubusercontent.com/chanmratekoko/Awesome-Myanmar-Wordlists-Dictionary-Collection/master/myanmar-data/myanmar-words.txt",
        "my", 15,
    ),
    "chanmratekoko_names": (
        "https://raw.githubusercontent.com/chanmratekoko/Awesome-Myanmar-Wordlists-Dictionary-Collection/master/myanmar-names/myanmar-names.txt",
        "my", 15,
    ),
    "myandev_jsonl": (
        "https://huggingface.co/datasets/myandev/myanmar-english-pali-dictionary/resolve/main/myanmar_english_pali_dict.jsonl",
        "jsonl", 10,
    ),
}

MYANMAR_RE = re.compile(r"[\u1000-\u109f]+")
PAREN_RE = re.compile(r"\s*[\(\[（].*?[\)\]）]")
SPLIT_RE = re.compile(r"[\s,၊။;/|]+")


def normalize(value: str) -> str:
    value = unicodedata.normalize("NFC", value.strip().replace("\u200b", ""))
    value = PAREN_RE.sub("", value).strip()
    return value.strip(" \t\r\n,၊။;:|")


def add_tokens(text: object, target: Counter[str], weight: int) -> int:
    if not isinstance(text, str) or not text:
        return 0
    added = 0
    # Extract Myanmar-script runs only. Definitions and Latin transliterations
    # cannot accidentally become dictionary entries.
    cleaned = PAREN_RE.sub("", text.replace("\u200b", ""))
    for raw in MYANMAR_RE.findall(cleaned):
        word = normalize(raw)
        if 1 <= len(word) <= 60:
            target[word] += weight
            added += 1
    return added


def cached_fetch(url: str, label: str) -> str:
    CACHE_DIR.mkdir(parents=True, exist_ok=True)
    cache_file = CACHE_DIR / (re.sub(r"[^A-Za-z0-9_.-]+", "_", label) + ".txt")
    if cache_file.exists() and time.time() - cache_file.stat().st_mtime < CACHE_TTL_SECONDS:
        print(f"SOURCE_CACHE_HIT={label} bytes={cache_file.stat().st_size}")
        return cache_file.read_text(encoding="utf-8", errors="replace")

    last_error: Exception | None = None
    for attempt in range(1, 4):
        try:
            request = urllib.request.Request(url, headers={"User-Agent": "VELORA-Dictionary-Builder/1.0"})
            with urllib.request.urlopen(request, timeout=REQUEST_TIMEOUT) as response:
                data = response.read()
            text = data.decode("utf-8-sig", errors="replace")
            tmp = cache_file.with_suffix(".tmp")
            tmp.write_text(text, encoding="utf-8")
            tmp.replace(cache_file)
            print(f"SOURCE_FETCH_OK={label} bytes={len(data)} attempt={attempt}")
            return text
        except Exception as error:
            last_error = error
            print(f"SOURCE_FETCH_RETRY={label} attempt={attempt}/3 error={error}", file=sys.stderr)
            time.sleep(min(attempt * 3, 8))

    if cache_file.exists():
        print(f"SOURCE_STALE_CACHE_FALLBACK={label}", file=sys.stderr)
        return cache_file.read_text(encoding="utf-8", errors="replace")
    raise RuntimeError(f"Could not fetch {label}: {last_error}")


def add_text_source(label: str, url: str, lang: str, weight: int,
                    counters: dict[str, Counter[str]], statuses: dict[str, str]) -> None:
    try:
        text = cached_fetch(url, label)
        target = counters[lang]
        tokens = 0
        for line in text.splitlines():
            # Headword resources commonly put explanations after a tab or
            # punctuation. Only the leading field is treated as the headword.
            head = re.split(r"[\t=|:–—-]", line, maxsplit=1)[0]
            tokens += add_tokens(head, target, weight)
        statuses[label] = f"OK tokens={tokens}"
        print(f"SOURCE_ROWS={label} lines={len(text.splitlines())} tokens={tokens}")
    except Exception as error:
        statuses[label] = f"FAILED {error}"
        print(f"SOURCE_FAILED={label} error={error}", file=sys.stderr)


def add_huggingface_jsonl(counters: dict[str, Counter[str]], statuses: dict[str, str]) -> None:
    label = "myandev_jsonl"
    url = SOURCES[label][0]
    try:
        text = cached_fetch(url, label)
        my_count = 0
        pali_count = 0
        rows = 0
        for line_number, line in enumerate(text.splitlines(), 1):
            if not line.strip():
                continue
            try:
                row = json.loads(line)
            except json.JSONDecodeError as error:
                print(f"JSONL_BAD_ROW line={line_number} error={error}", file=sys.stderr)
                continue
            rows += 1
            my_count += add_tokens(row.get("myanmar_word"), counters["my"], 10)
            pali_count += add_tokens(row.get("pali_meaning"), counters["pali"], 10)
        statuses[label] = f"OK rows={rows} my_tokens={my_count} pali_tokens={pali_count}"
        print(f"MYANDEV_ROWS={rows} MY_TOKENS={my_count} PALI_TOKENS={pali_count}")
    except Exception as error:
        statuses[label] = f"FAILED {error}"
        print(f"SOURCE_FAILED={label} error={error}", file=sys.stderr)


def add_datarrx(counters: dict[str, Counter[str]], statuses: dict[str, str]) -> int:
    label = "DatarrX/pali-myanmar-dictionary-corpus"
    try:
        from datasets import DownloadConfig, load_dataset

        cache_dir = str(CACHE_DIR / "huggingface")
        download_config = DownloadConfig(max_retries=2)
        print("DATARRX_DOWNLOAD_START=1 cache_dir=" + cache_dir)
        dataset = load_dataset(
            "DatarrX/pali-myanmar-dictionary-corpus",
            split="train",
            cache_dir=cache_dir,
            download_config=download_config,
        )
        columns = set(dataset.column_names)
        if "word" not in columns:
            raise KeyError(f"Dataset has no 'word' column; columns={sorted(columns)}")
        rows = len(dataset)
        tokens = 0
        for value in dataset["word"]:
            tokens += add_tokens(value, counters["pali"], 5)
        statuses["datarrx"] = f"OK rows={rows} tokens={tokens}"
        print(f"DATARRX_STATUS=OK DATARRX_ROWS={rows} DATARRX_PALI_TOKENS={tokens}")
        return rows
    except Exception as error:
        statuses["datarrx"] = f"FAILED {type(error).__name__}: {error}"
        print(f"DATARRX_STATUS=FAILED error={type(error).__name__}: {error}", file=sys.stderr)
        return 0


def add_repository_dictionaries(counters: dict[str, Counter[str]]) -> None:
    inputs = (
        ("my_mm_words.txt", "my", 100),
        ("my_mm_words_full.txt", "my", 5),
        ("pali_words.txt", "pali", 100),
        ("pali_words_full.txt", "pali", 5),
        ("pali_phrases.txt", "pali", 20),
    )
    for filename, lang, weight in inputs:
        path = DICT_DIR / filename
        if not path.exists():
            print(f"LOCAL_DICT_MISSING={filename}")
            continue
        tokens = 0
        with path.open("r", encoding="utf-8-sig", errors="replace") as source:
            for line in source:
                tokens += add_tokens(line, counters[lang], weight)
        print(f"LOCAL_DICT={filename} lang={lang} tokens={tokens}")


def build_database(counters: dict[str, Counter[str]]) -> None:
    DICT_DIR.mkdir(parents=True, exist_ok=True)
    temp_db = OUT_DB.with_suffix(".db.tmp")
    if temp_db.exists():
        temp_db.unlink()
    connection = sqlite3.connect(temp_db)
    try:
        cursor = connection.cursor()
        cursor.execute("PRAGMA journal_mode=OFF")
        cursor.execute("PRAGMA synchronous=OFF")
        cursor.execute("""
            CREATE TABLE words (
                lang TEXT NOT NULL,
                word TEXT NOT NULL,
                freq INTEGER NOT NULL DEFAULT 1,
                PRIMARY KEY (lang, word)
            ) WITHOUT ROWID
        """)
        cursor.executemany(
            "INSERT INTO words (lang, word, freq) VALUES ('my', ?, ?)",
            counters["my"].items(),
        )
        cursor.executemany(
            "INSERT INTO words (lang, word, freq) VALUES ('pali', ?, ?)",
            counters["pali"].items(),
        )
        cursor.execute("CREATE INDEX idx_words_lang_word_freq ON words(lang, word, freq DESC)")
        connection.commit()
        cursor.execute("VACUUM")
        cursor.execute("ANALYZE")
        connection.commit()
        integrity = cursor.execute("PRAGMA integrity_check").fetchone()[0]
        if integrity != "ok":
            raise RuntimeError(f"SQLite integrity_check failed: {integrity}")
        counts = dict(cursor.execute("SELECT lang, COUNT(*) FROM words GROUP BY lang").fetchall())
        print(f"SQLITE_INTEGRITY={integrity}")
        print(f"SQLITE_MY_WORDS={counts.get('my', 0)}")
        print(f"SQLITE_PALI_WORDS={counts.get('pali', 0)}")
        print(f"SQLITE_TOTAL_WORDS={sum(counts.values())}")
    finally:
        connection.close()
    temp_db.replace(OUT_DB)
    print(f"SQLITE_DB_BYTES={OUT_DB.stat().st_size}")
    print(f"SQLITE_DB_PATH={OUT_DB.relative_to(ROOT)}")


def main() -> int:
    CACHE_DIR.mkdir(parents=True, exist_ok=True)
    counters = {"my": Counter(), "pali": Counter()}
    statuses: dict[str, str] = {}

    for label, (url, lang, weight) in SOURCES.items():
        if label == "myandev_jsonl":
            continue
        add_text_source(label, url, lang, weight, counters, statuses)
    add_huggingface_jsonl(counters, statuses)
    datarrx_rows = add_datarrx(counters, statuses)
    add_repository_dictionaries(counters)

    print("SOURCE_STATUS_BEGIN")
    for name, status in sorted(statuses.items()):
        print(f"SOURCE_STATUS {name}: {status}")
    print("SOURCE_STATUS_END")
    print(f"UNIQUE_MY_WORDS={len(counters['my'])}")
    print(f"UNIQUE_PALI_WORDS={len(counters['pali'])}")
    print(f"DATARRX_EXPECTED_MIN_ROWS={MIN_DATARRX_ROWS}")
    print(f"DATARRX_ACTUAL_ROWS={datarrx_rows}")

    build_database(counters)

    if REQUIRE_DATARRX and datarrx_rows < MIN_DATARRX_ROWS:
        print(
            "ERROR: DatarrX dataset incomplete; SQLite was built from available sources, "
            "but CI must not report a complete dictionary build.",
            file=sys.stderr,
        )
        return 2
    failed_sources = [name for name, status in statuses.items() if status.startswith("FAILED")]
    if REQUIRE_ALL_SOURCES and failed_sources:
        print(f"ERROR: required dictionary sources failed: {', '.join(failed_sources)}", file=sys.stderr)
        return 3
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
