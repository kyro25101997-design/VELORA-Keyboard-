#!/usr/bin/env python3
"""Build the offline Myanmar/Pali SQLite lexicon used by VELORA Keyboard.

Remote inputs are cached on disk (7 days by default) so CI retries do not
re-download large sources unnecessarily. DatarrX is streamed row-by-row into
the counters and is required by CI when REQUIRE_DATARRX=1.
"""
from __future__ import annotations

import json
import os
import io
import csv
import re
import sqlite3
import subprocess
import sys
import time
import unicodedata
import urllib.error
import urllib.request
import zipfile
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
        "https://raw.githubusercontent.com/sannlynnhtun-coding/kanaung-wordlists/master/%E1%80%99%E1%80%BC%E1%80%94%E1%80%BA%E1%80%99%E1%80%AC%E2%80%8B%E1%80%85%E1%80%AC%E1%80%9C%E1%80%AF%E1%80%B6%E1%80%B8%E2%80%8B%E1%80%95%E1%80%B1%E1%80%AB%E1%80%84%E1%80%BA%E1%80%B8%E2%80%8B%20%E1%80%9E%E1%80%90%E1%80%BA%E1%80%95%E1%80%AF%E1%80%B6%E1%80%80%E1%80%BB%E1%80%99%E1%80%BA%E1%80%B8%E2%80%8B.txt",
        "my", 20,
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
            if label == "ohbendy_pali_conjuncts" and "\t" in line:
                head = line.rsplit("\t", 1)[-1]
            else:
                head = re.split(r"[\t=|:–—-]", line, maxsplit=1)[0]
            tokens += add_tokens(head, target, weight)
        statuses[label] = f"OK tokens={tokens}"
        print(f"SOURCE_ROWS={label} lines={len(text.splitlines())} tokens={tokens}")
    except Exception as error:
        statuses[label] = f"FAILED {error}"
        print(f"SOURCE_FAILED={label} error={error}", file=sys.stderr)


def cached_fetch_bytes(url: str, label: str, suffix: str = ".zip") -> bytes:
    CACHE_DIR.mkdir(parents=True, exist_ok=True)
    cache_file = CACHE_DIR / (re.sub(r"[^A-Za-z0-9_.-]+", "_", label) + suffix)
    if cache_file.exists() and time.time() - cache_file.stat().st_mtime < CACHE_TTL_SECONDS:
        print(f"SOURCE_CACHE_HIT={label} bytes={cache_file.stat().st_size}")
        return cache_file.read_bytes()
    last_error: Exception | None = None
    for attempt in range(1, 4):
        try:
            request = urllib.request.Request(url, headers={"User-Agent": "VELORA-Dictionary-Builder/1.0"})
            with urllib.request.urlopen(request, timeout=REQUEST_TIMEOUT) as response:
                data = response.read()
            temp = cache_file.with_suffix(cache_file.suffix + ".tmp")
            temp.write_bytes(data)
            temp.replace(cache_file)
            print(f"SOURCE_FETCH_OK={label} bytes={len(data)} attempt={attempt}")
            return data
        except Exception as error:
            last_error = error
            print(f"SOURCE_FETCH_RETRY={label} attempt={attempt}/3 error={error}", file=sys.stderr)
            time.sleep(min(attempt * 3, 8))
    if cache_file.exists():
        print(f"SOURCE_STALE_CACHE_FALLBACK={label}", file=sys.stderr)
        return cache_file.read_bytes()
    raise RuntimeError(f"Could not fetch {label}: {last_error}")


def add_collection_wordlists(counters: dict[str, Counter[str]], statuses: dict[str, str]) -> None:
    # chanmratekoko is a collection/index repository. The guessed paths
    # myanmar-data/myanmar-words.txt and myanmar-names/myanmar-names.txt do
    # not exist; import the actual Burmese wordlists and name files in its tree.
    try:
        index_text = cached_fetch(
            "https://raw.githubusercontent.com/chanmratekoko/Awesome-Myanmar-Wordlists-Dictionary-Collection/master/README.md",
            "chanmratekoko_collection_index",
        )
        if "myanmartools/myanmar-words" not in index_text:
            raise RuntimeError("collection README no longer references myanmartools wordlists")
        statuses["chanmratekoko_collection_index"] = "OK index verified"

        archive_url = "https://codeload.github.com/chanmratekoko/Awesome-Myanmar-Wordlists-Dictionary-Collection/zip/refs/heads/master"
        archive_bytes = cached_fetch_bytes(archive_url, "chanmratekoko_collection")
        tokens = 0
        files = 0
        with zipfile.ZipFile(io.BytesIO(archive_bytes)) as archive:
            names = archive.namelist()
            selected = [
                name for name in names
                if (
                    "/myanmar-names/" in name.lower()
                    and name.lower().endswith((".txt", ".json"))
                ) or name.lower().endswith((
                    "/mydict-common-words.txt",
                    "/mydict-mmnlp-words.txt",
                ))
            ]
            if not selected:
                raise RuntimeError("no Burmese word/name resources found in collection archive")
            for name in selected:
                raw = archive.read(name).decode("utf-8-sig", errors="replace")
                if name.lower().endswith(".json"):
                    def walk_json(value: object) -> int:
                        count = 0
                        if isinstance(value, str):
                            return add_tokens(value, counters["my"], 15)
                        if isinstance(value, dict):
                            for key, item in value.items():
                                count += add_tokens(str(key), counters["my"], 15)
                                count += walk_json(item)
                        elif isinstance(value, list):
                            for item in value:
                                count += walk_json(item)
                        return count
                    tokens += walk_json(json.loads(raw))
                else:
                    for line in raw.splitlines():
                        head = re.split(r"[\t=|:–—-]", line, maxsplit=1)[0]
                        tokens += add_tokens(head, counters["my"], 15)
                files += 1
        statuses["chanmratekoko_wordlists"] = f"OK files={files} tokens={tokens}"
        print(f"CHANMRATEKOKO_FILES={files} MY_TOKENS={tokens}")
    except Exception as error:
        statuses["chanmratekoko_wordlists"] = f"FAILED {type(error).__name__}: {error}"
        print(f"SOURCE_FAILED=chanmratekoko_wordlists error={error}", file=sys.stderr)

    # The collection also links the MIT-licensed myanmartools POS wordlists.
    try:
        archive_url = "https://codeload.github.com/myanmartools/myanmar-words/zip/refs/heads/master"
        archive_bytes = cached_fetch_bytes(archive_url, "myanmartools_wordlists")
        tokens = 0
        files = 0
        with zipfile.ZipFile(io.BytesIO(archive_bytes)) as archive:
            candidates = [
                name for name in archive.namelist()
                if "/text-files/" in name.lower() and name.lower().endswith((".txt", ".list", ".dic"))
            ]
            if not candidates:
                raise RuntimeError("myanmartools archive contains no text-files wordlists")
            for name in candidates:
                content = archive.read(name).decode("utf-8-sig", errors="replace")
                for line in content.splitlines():
                    head = re.split(r"[\t=|:–—-]", line, maxsplit=1)[0]
                    tokens += add_tokens(head, counters["my"], 15)
                files += 1
        statuses["myanmartools_wordlists"] = f"OK files={files} tokens={tokens} license=MIT"
        print(f"MYANMARTOOLS_FILES={files} MY_TOKENS={tokens}")
    except Exception as error:
        statuses["myanmartools_wordlists"] = f"FAILED {type(error).__name__}: {error}"
        print(f"SOURCE_FAILED=myanmartools_wordlists error={error}", file=sys.stderr)


def add_bthar_index(counters: dict[str, Counter[str]], statuses: dict[str, str]) -> None:
    url = "https://raw.githubusercontent.com/bthar-mx/tipitaka-abhidhana/main/docs/index-additions.tsv"
    try:
        text = cached_fetch(url, "bthar_tipitaka_index_additions")
        reader = csv.DictReader(text.splitlines(), delimiter="\t")
        rows = 0
        tokens = 0
        if not reader.fieldnames or "headword" not in reader.fieldnames:
            raise RuntimeError(f"TSV has no headword column: {reader.fieldnames}")
        for row in reader:
            rows += 1
            tokens += add_tokens(row.get("headword"), counters["pali"], 10)
        statuses["bthar_tipitaka_index_additions"] = f"OK rows={rows} tokens={tokens}"
        print(f"BTHAR_ROWS={rows} PALI_TOKENS={tokens}")
    except Exception as error:
        statuses["bthar_tipitaka_index_additions"] = f"FAILED {type(error).__name__}: {error}"
        print(f"SOURCE_FAILED=bthar_tipitaka_index_additions error={error}", file=sys.stderr)


def add_sqlite_headwords(db_path: Path, label: str, weight: int,
                         counters: dict[str, Counter[str]], statuses: dict[str, str]) -> None:
    connection = sqlite3.connect(f"file:{db_path}?mode=ro", uri=True)
    try:
        tables = [
            row[0] for row in connection.execute(
                "SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%'"
            )
        ]
        total_rows = 0
        total_tokens = 0
        matched_columns = 0
        schema_details = []
        for table in tables:
            escaped_table = table.replace('"', '""')
            columns = [
                row[1] for row in connection.execute(f'PRAGMA table_info("{escaped_table}")')
            ]
            schema_details.append(f"{table}: {columns}")
            for column in columns:
                if column.lower() not in {"word", "headword", "pali_word", "lemma", "uword"}:
                    continue
                matched_columns += 1
                escaped_column = column.replace('"', '""')
                cursor = connection.execute(f'SELECT "{escaped_column}" FROM "{escaped_table}"')
                while True:
                    batch = cursor.fetchmany(2000)
                    if not batch:
                        break
                    for (value,) in batch:
                        total_rows += 1
                        total_tokens += add_tokens(value, counters["pali"], weight)
        if matched_columns == 0:
            raise RuntimeError(
                f"no word/headword columns found in {db_path.name}; schema={schema_details}"
            )
        statuses[label] = f"OK word_columns={matched_columns} rows={total_rows} tokens={total_tokens}"
        print(f"{label.upper()}_ROWS={total_rows} PALI_TOKENS={total_tokens}")
    finally:
        connection.close()


def add_pndaza_databases(counters: dict[str, Counter[str]], statuses: dict[str, str]) -> None:
    # Cross-platform repository bundles the same searchable words table used by
    # the official app. Keep the raw DB in the Actions cache, not the APK.
    try:
        url = "https://raw.githubusercontent.com/pndaza/tipitaka_abidan_cross_platform/master/assets/database/tipitaka_abidan.db"
        data = cached_fetch_bytes(url, "pndaza_cross_platform_abidan", ".db")
        db_path = CACHE_DIR / "pndaza_cross_platform_abidan.db"
        if not db_path.exists() or db_path.stat().st_size != len(data):
            db_path.write_bytes(data)
        add_sqlite_headwords(db_path, "pndaza_cross_platform_db", 50, counters, statuses)
    except Exception as error:
        statuses["pndaza_cross_platform_db"] = f"FAILED {type(error).__name__}: {error}"
        print(f"SOURCE_FAILED=pndaza_cross_platform_db error={error}", file=sys.stderr)

    # The Android repository links its original multi-source SQLite database
    # through Google Drive. Download it once and reuse it from the Actions cache.
    try:
        import gdown
        drive_db = CACHE_DIR / "pndaza_android_dictionary.db"
        if not drive_db.exists() or time.time() - drive_db.stat().st_mtime >= CACHE_TTL_SECONDS:
            temp_db = drive_db.with_suffix(".db.tmp")
            if temp_db.exists():
                temp_db.unlink()
            subprocess.run(
                [sys.executable, "-m", "gdown", "--id", "1xAAMVPrIBPpmb7VeI1k_Zl9WiTgwoVY8", "-O", str(temp_db)],
                check=True,
                timeout=180,
            )
            if not temp_db.exists() or temp_db.stat().st_size == 0:
                raise RuntimeError("Google Drive returned no Pndaza Android dictionary database")
            temp_db.replace(drive_db)
        add_sqlite_headwords(drive_db, "pndaza_android_db", 40, counters, statuses)
    except Exception as error:
        statuses["pndaza_android_db"] = f"FAILED {type(error).__name__}: {error}"
        print(f"SOURCE_FAILED=pndaza_android_db error={error}", file=sys.stderr)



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
        cursor.execute("PRAGMA page_size=4096")
        cursor.execute("PRAGMA journal_mode=OFF")
        cursor.execute("PRAGMA synchronous=OFF")
        cursor.execute("""
            CREATE TABLE words (
                lang TEXT NOT NULL,
                word TEXT NOT NULL COLLATE BINARY,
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
    add_collection_wordlists(counters, statuses)
    add_bthar_index(counters, statuses)
    add_pndaza_databases(counters, statuses)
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
