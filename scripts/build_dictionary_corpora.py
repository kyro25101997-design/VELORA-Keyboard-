#!/usr/bin/env python3
"""Fetch and compile the requested Myanmar/Pali source corpora for offline suggestions.

Source records are retained in the generated text lexicons without spelling correction.
The Android prefix index may internally collapse duplicate candidates for display.
"""
from __future__ import annotations
import io, json, os, re, tarfile, urllib.request, zipfile, sqlite3, urllib.parse
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "app/src/main/assets/dict"
CACHE = ROOT / "build/dictionary-sources"
CACHE.mkdir(parents=True, exist_ok=True)
OUT.mkdir(parents=True, exist_ok=True)
UA = "VELORA-Keyboard-dictionary-builder/1.0"

SOURCES = [
 ("pndaza-pali-myanmar", "https://codeload.github.com/pndaza/pali-myanmar-dictionary/tar.gz/refs/heads/master"),
 ("pndaza-tipitaka-cross-platform", "https://codeload.github.com/pndaza/tipitaka_abidan_cross_platform/tar.gz/refs/heads/master"),
 ("bthar-tipitaka-abhidhana", "https://codeload.github.com/bthar-mx/tipitaka-abhidhana/tar.gz/refs/heads/main"),
 ("kanaung-wordlists", "https://codeload.github.com/kanaung/wordlists/tar.gz/refs/heads/master"),
 ("awesome-myanmar-wordlists", "https://codeload.github.com/chanmratekoko/Awesome-Myanmar-Wordlists-Dictionary-Collection/tar.gz/refs/heads/master"),
 ("ohbendy-pali-conjuncts", "https://raw.githubusercontent.com/ohbendy/Myanmar-font-resources/master/Burmese%20Pali%20conjuncts.txt"),
]
MY_RE = re.compile(r"[\u1000-\u109f\uAA60-\uAA7F]+")
WORD_RE = re.compile(r"[\u1000-\u109f\uAA60-\uAA7F]+(?:[\u1039\u103a][\u1000-\u109f]+)*")
EN_RE = re.compile(r"[A-Za-z][A-Za-z'’-]{1,}")
my_words, pali_words, pali_phrases, ep_rows = [], [], [], []
raw_files = []

# Keep all dictionaries already shipped by the #683 baseline.
for filename, target in [
    ("my_mm_words_full.txt", my_words),
    ("pali_words_full.txt", pali_words),
    ("pali_phrases.txt", pali_phrases),
    ("english_pali.tsv", ep_rows),
]:
    existing = OUT / filename
    if existing.exists():
        target.extend(existing.read_text(encoding="utf-8", errors="ignore").splitlines())

def get(url: str, dest: Path):
    req = urllib.request.Request(url, headers={"User-Agent": UA})
    with urllib.request.urlopen(req, timeout=180) as response, dest.open("wb") as f:
        while True:
            chunk = response.read(1024 * 1024)
            if not chunk: break
            f.write(chunk)

def scan_text(text: str):
    # Preserve every occurrence; no spell-checking, normalization, or deduplication here.
    tokens = WORD_RE.findall(text)
    my_words.extend(tokens)
    if len(tokens) >= 2:
        pali_words.extend(tokens)
    for line in text.splitlines():
        line = line.strip()
        if len(WORD_RE.findall(line)) >= 2 and len(line) <= 240:
            pali_phrases.append(line)

def walk_json(value):
    if isinstance(value, dict):
        keys = {str(k).lower(): v for k, v in value.items()}
        my = keys.get("myanmar_word") or keys.get("word") or keys.get("headword")
        en = keys.get("english_meaning") or keys.get("english") or keys.get("meaning_en")
        pa = keys.get("pali_meaning") or keys.get("pali") or keys.get("definition")
        if isinstance(en, str) and isinstance(pa, str):
            for e in EN_RE.findall(en):
                for p in WORD_RE.findall(pa):
                    ep_rows.append(e.lower() + "\t" + p)
        for v in value.values(): walk_json(v)
    elif isinstance(value, list):
        for v in value: walk_json(v)
    elif isinstance(value, str):
        scan_text(value)

def read_file(name: str, data: bytes):
    suffix = Path(name).suffix.lower()
    try: text = data.decode("utf-8-sig", errors="ignore")
    except Exception: return
    if suffix in (".json", ".jsonl"):
        for line in text.splitlines():
            try: walk_json(json.loads(line))
            except Exception:
                try: walk_json(json.loads(text))
                except Exception: scan_text(text)
                break
    else:
        scan_text(text)
        # Tab-separated conjunct mapping: keep the Myanmar output side.
        for line in text.splitlines():
            parts = re.split(r"\t+", line.strip())
            if len(parts) >= 2 and WORD_RE.search(parts[-1]):
                pali_words.extend(WORD_RE.findall(parts[-1]))

def process_archive(label: str, data: bytes):
    with tarfile.open(fileobj=io.BytesIO(data), mode="r:gz") as tf:
        for member in tf.getmembers():
            if not member.isfile() or member.size > 80 * 1024 * 1024: continue
            suffix = Path(member.name).suffix.lower()
            if suffix not in (".txt",".md",".json",".jsonl",".tsv",".csv",".xml",".sql",".db",".sqlite",".sqlite3"):
                continue
            f = tf.extractfile(member)
            if not f: continue
            payload = f.read()
            if suffix in (".db", ".sqlite", ".sqlite3"):
                db_path = CACHE / (label + "-" + Path(member.name).name)
                db_path.write_bytes(payload)
                try:
                    con = sqlite3.connect(str(db_path))
                    for (table,) in con.execute("SELECT name FROM sqlite_master WHERE type='table'"):
                        cur = con.execute('SELECT * FROM "' + table.replace('"','""') + '"')
                        for row in cur:
                            for value in row:
                                if isinstance(value, str): scan_text(value)
                    con.close()
                except Exception as e: print("SQLite import warning:", member.name, e)
            else:
                read_file(member.name, payload)

def process_huggingface(dataset: str, label: str):
    api = f"https://huggingface.co/api/datasets/{dataset}/tree/main?recursive=true&expand=false"
    try:
        req = urllib.request.Request(api, headers={"User-Agent": UA})
        with urllib.request.urlopen(req, timeout=180) as response:
            files = json.loads(response.read().decode("utf-8"))
    except Exception as e:
        print("Hugging Face listing warning:", dataset, e); return
    for item in files:
        name = item.get("path", "")
        suffix = Path(name).suffix.lower()
        if suffix not in (".parquet", ".jsonl", ".json", ".csv", ".tsv"): continue
        url = f"https://huggingface.co/datasets/{dataset}/resolve/main/" + urllib.parse.quote(name)
        dest = CACHE / (label + "-" + re.sub(r"[^A-Za-z0-9_.-]", "_", name))
        try:
            if not dest.exists(): get(url, dest)
            if suffix == ".parquet":
                import pyarrow.parquet as pq
                for row in pq.read_table(dest).to_pylist(): walk_json(row)
            else:
                read_file(name, dest.read_bytes())
        except Exception as e:
            print("Hugging Face file warning:", dataset, name, e)

for label, url in SOURCES:
    dest = CACHE / (label + (".txt" if url.endswith(".txt") else ".bin"))
    print("Downloading", label, url)
    get(url, dest)
    data = dest.read_bytes()
    if url.endswith(".tar.gz"):
        process_archive(label, data)
    else:
        read_file(label + (".jsonl" if ".jsonl" in url else ".txt"), data)

# Pn Daza's Android dictionary README links the full database separately on Google Drive.
try:
    import gdown
    pndaza_db = CACHE / "pndaza-pali-myanmar-dictionary.db"
    if not pndaza_db.exists():
        gdown.download(id="1xAAMVPrIBPpmb7VeI1k_Zl9WiTgwoVY8", output=str(pndaza_db), quiet=False)
    if pndaza_db.exists() and pndaza_db.stat().st_size:
        con = sqlite3.connect(str(pndaza_db))
        for (table,) in con.execute("SELECT name FROM sqlite_master WHERE type='table'"):
            try:
                cur = con.execute('SELECT * FROM "' + table.replace('"','""') + '"')
                for row in cur:
                    for value in row:
                        if isinstance(value, str): scan_text(value)
            except Exception as e: print("Pn Daza SQLite warning:", table, e)
        con.close()
except Exception as e:
    print("Pn Daza Drive database warning:", e)

# Import every shard from both Hugging Face dataset repositories.
process_huggingface("DatarrX/pali-myanmar-dictionary-corpus", "datarrx-pali")
process_huggingface("myandev/myanmar-english-pali-dictionary", "myandev-myanmar-english-pali")

def write_lines(name, rows):
    path = OUT / name
    with path.open("w", encoding="utf-8", newline="\n") as f:
        for value in rows:
            value = str(value).strip()
            if value: f.write(value + "\n")
    print(name, "entries:", len(rows), "bytes:", path.stat().st_size)

write_lines("my_mm_words_full.txt", my_words)
write_lines("pali_words_full.txt", pali_words)
write_lines("pali_phrases.txt", pali_phrases)
write_lines("english_pali.tsv", ep_rows)

(OUT / "ALL-SOURCE-ATTRIBUTION.txt").write_text(
"""VELORA Keyboard dictionary source manifest
- https://github.com/pndaza/pali-myanmar-dictionary
- https://github.com/pndaza/tipitaka_abidan_cross_platform
- https://github.com/bthar-mx/tipitaka-abhidhana
- https://huggingface.co/datasets/DatarrX/pali-myanmar-dictionary-corpus
- https://huggingface.co/datasets/myandev/myanmar-english-pali-dictionary
- https://github.com/ohbendy/Myanmar-font-resources/blob/master/Burmese%20Pali%20conjuncts.txt
- https://github.com/kanaung/wordlists
- https://github.com/chanmratekoko/Awesome-Myanmar-Wordlists-Dictionary-Collection

Generated at build time from upstream default branches. Raw source spellings and repeated
occurrences are not corrected or deduplicated by this ingestion script. The runtime
suggestion index may collapse duplicate display candidates. Source-specific notices and
redistribution terms remain applicable.
""", encoding="utf-8")
