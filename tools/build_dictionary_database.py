#!/usr/bin/env python3
"""Build offline VELORA Myanmar/Pali lexicons from the user-authorized upstream sources.

No spelling correction, deduplication, or OCR cleanup is performed. Every extracted
record is retained as a line; the runtime index may maintain its own lookup structure.
"""
from __future__ import annotations
import csv, io, json, os, re, sqlite3, sys, urllib.request, urllib.parse
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "app/src/main/assets/dict"
CACHE = ROOT / ".dictionary-source-cache"
OUT.mkdir(parents=True, exist_ok=True); CACHE.mkdir(parents=True, exist_ok=True)
UA = "VELORA-Keyboard-Dictionary-Builder/1.0"
MY = []; PALI = []; PHRASES = []; ENPALI = []; PALI_ENTRIES = []

def get(url: str, timeout=180) -> bytes:
    req = urllib.request.Request(url, headers={"User-Agent": UA})
    with urllib.request.urlopen(req, timeout=timeout) as r: return r.read()

def save_cache(name: str, url: str) -> Path:
    p = CACHE / name
    if not p.exists() or p.stat().st_size == 0: p.write_bytes(get(url))
    return p

def add_line(bucket, value):
    if value is None: return
    s = str(value).strip().replace("\r", "")
    if s and not s.startswith("#"): bucket.append(s)

def github_tree(owner, repo, branch, selector):
    url = f"https://api.github.com/repos/{owner}/{repo}/git/trees/{branch}?recursive=1"
    data = json.loads(get(url))
    for item in data.get("tree", []):
        path = item.get("path", "")
        if item.get("type") == "blob" and selector(path):
            raw = f"https://raw.githubusercontent.com/{owner}/{repo}/{branch}/" + urllib.parse.quote(path)
            try:
                content = get(raw, 240).decode("utf-8-sig", "replace")
                yield path, content
            except Exception as e: print(f"WARN {owner}/{repo}/{path}: {e}", file=sys.stderr)

# 1) Kanaung: include every text/list/dictionary file without filtering entries.
for path, content in github_tree("kanaung", "wordlists", "master",
        lambda p: p.lower().endswith((".list", ".dic", ".txt"))):
    for line in content.splitlines(): add_line(MY, line)

# 2) Awesome Myanmar Wordlists: import all text wordlists and phrase/classification files.
for path, content in github_tree("chanmratekoko", "Awesome-Myanmar-Wordlists-Dictionary-Collection", "master",
        lambda p: p.lower().endswith((".txt", ".list", ".dic"))):
    for line in content.splitlines():
        if "classify_data/" in path: add_line(PHRASES, line)
        else: add_line(MY, line)

# 3) Pali conjunct inventory (keep transliteration + Burmese form as a phrase/data row).
conj = get("https://raw.githubusercontent.com/ohbendy/Myanmar-font-resources/master/Burmese%20Pali%20conjuncts.txt").decode("utf-8-sig","replace")
for line in conj.splitlines():
    if not line.strip() or line.lower().startswith("pali conjunct"): continue
    parts = re.split(r"\s+", line.strip(), maxsplit=1)
    if len(parts) == 2:
        add_line(PALI, parts[1]); add_line(PHRASES, line.strip())

# 4) BTHAR digitised Tipitaka Abhidhana: keep all OCR headwords and complete OCR bodies.
bthar_tree = json.loads(get("https://api.github.com/repos/bthar-mx/tipitaka-abhidhana/git/trees/main?recursive=1"))
for item in bthar_tree.get("tree", []):
    path = item.get("path", "")
    if item.get("type") != "blob" or not re.fullmatch(r"ocr/[^/]+/articles\.jsonl", path): continue
    raw = "https://raw.githubusercontent.com/bthar-mx/tipitaka-abhidhana/main/" + path
    p = save_cache("bthar-" + path.replace("/", "_"), raw)
    with p.open(encoding="utf-8") as f:
        for line in f:
            try:
                row = json.loads(line)
                add_line(PALI, row.get("headword"))
                # Keep every source article verbatim outside the hot-path suggestion index.
                PALI_ENTRIES.append(json.dumps(row, ensure_ascii=False))
                for token in re.findall(r"[\u1000-\u109F]+", str(row.get("raw", ""))):
                    add_line(PALI, token)
            except Exception: add_line(PHRASES, line.rstrip("\n"))

# 5) Pn Daza Android dictionary database linked from its README (Google Drive).
try:
    import gdown
    pndaza_db = CACHE / "pali_myanmar_dictionary.db"
    if not pndaza_db.exists():
        gdown.download(id="1xAAMVPrIBPpmb7VeI1k_Zl9WiTgwoVY8", output=str(pndaza_db), quiet=False)
    if pndaza_db.exists() and pndaza_db.stat().st_size:
        con = sqlite3.connect(str(pndaza_db))
        for (table,) in con.execute("SELECT name FROM sqlite_master WHERE type='table'"):
            try:
                cur = con.execute('SELECT * FROM "' + table.replace('"','""') + '"')
                for row in cur:
                    for value in row:
                        if isinstance(value, str):
                            add_line(PALI, value)
                            PALI_ENTRIES.append(json.dumps({"table": table, "value": value}, ensure_ascii=False))
            except Exception as e: print(f"WARN Pn Daza table {table}: {e}", file=sys.stderr)
        con.close()
except Exception as e: print(f"WARN Pn Daza Drive database: {e}", file=sys.stderr)

# 6) Pn Daza cross-platform dictionary database; extract every textual field in every table.
db = save_cache("tipitaka_abidan.db",
 "https://raw.githubusercontent.com/pndaza/tipitaka_abidan_cross_platform/master/assets/database/tipitaka_abidan.db")
con = sqlite3.connect(str(db))
for (table,) in con.execute("SELECT name FROM sqlite_master WHERE type='table'"):
    quoted = '"' + table.replace('"','""') + '"'
    try:
        cur = con.execute(f"SELECT * FROM {quoted}")
        cols = [d[0].lower() for d in cur.description or []]
        for row in cur:
            values = dict(zip(cols, row))
            for key, value in values.items():
                if not isinstance(value, str) or not value.strip(): continue
                if any(k in key for k in ("pali","word","head","term","title")): add_line(PALI, value)
                # Keep complete definitions in a separate asset, not in the per-keystroke index.
                PALI_ENTRIES.append(json.dumps({"table": table, "column": key, "value": value}, ensure_ascii=False))
    except Exception as e: print(f"WARN sqlite table {table}: {e}", file=sys.stderr)
con.close()

# 7/8) Hugging Face datasets: fetch every parquet/CSV/JSONL/JSON/TSV source file.
def hf_dataset(dataset, tag):
    api = f"https://huggingface.co/api/datasets/{dataset}/tree/main?recursive=true&expand=false"
    try: files = json.loads(get(api))
    except Exception as e: print(f"WARN HF listing {dataset}: {e}", file=sys.stderr); return
    for item in files:
        path = item.get("path", "")
        if not path.lower().endswith((".parquet", ".csv", ".jsonl", ".json", ".tsv")): continue
        url = f"https://huggingface.co/datasets/{dataset}/resolve/main/" + urllib.parse.quote(path)
        try:
            p = save_cache(tag + "-" + re.sub(r"[^A-Za-z0-9_.-]", "_", path), url)
            if path.lower().endswith(".parquet"):
                try:
                    import pyarrow.parquet as pq
                    table = pq.read_table(p)
                    for row in table.to_pylist():
                        vals = list(row.values())
                        strings = [value for value in vals if isinstance(value, str)]
                        if tag == "hf-english-pali" and len(strings) >= 2:
                            add_line(ENPALI, strings[0] + "\\t" + strings[-1])
                        for value in strings:
                            add_line(PALI if tag == "hf-pali" else MY, value)
                except ImportError: print("WARN pyarrow unavailable; parquet skipped", file=sys.stderr)
            elif path.lower().endswith(".csv"):
                with p.open(encoding="utf-8-sig", newline="") as f:
                    for row in csv.DictReader(f):
                        vals = list(row.values())
                        if tag == "hf-english-pali" and len(vals) >= 2:
                            add_line(ENPALI, str(vals[0]) + "\t" + str(vals[-1]))
                        for v in vals: add_line(PALI if tag == "hf-pali" else MY, v)
            else:
                text = p.read_text(encoding="utf-8-sig", errors="replace")
                for line in text.splitlines():
                    try:
                        obj = json.loads(line)
                        vals = obj.values() if isinstance(obj, dict) else obj if isinstance(obj, list) else [obj]
                        strings = [v for v in vals if isinstance(v, str)]
                        if tag == "hf-english-pali" and len(strings) >= 2:
                            add_line(ENPALI, strings[0] + "\\t" + strings[-1])
                        for v in strings:
                            add_line(PALI if tag == "hf-pali" else MY, v)
                    except Exception: add_line(PALI if tag == "hf-pali" else MY, line)
        except Exception as e: print(f"WARN HF file {dataset}/{path}: {e}", file=sys.stderr)

hf_dataset("DatarrX/pali-myanmar-dictionary-corpus", "hf-pali")
hf_dataset("myandev/myanmar-english-pali-dictionary", "hf-english-pali")

# Retain all original #683 lexicon records as well as every newly imported source record.
def seed(name):
    p = OUT / name
    if not p.exists(): return []
    return [line for line in p.read_text(encoding="utf-8", errors="replace").splitlines() if line.strip()]
MY = seed("my_mm_words_full.txt") + MY
PALI = seed("pali_words_full.txt") + PALI
PHRASES = seed("pali_phrases.txt") + PHRASES
ENPALI = seed("english_pali.tsv") + ENPALI

# Emit complete raw line collections. Intentionally do not sort, deduplicate, or spell-check.
def write(name, rows):
    target = OUT / name
    target.write_text("\n".join(rows) + ("\n" if rows else ""), encoding="utf-8")
    print(f"{target}: {len(rows):,} rows, {target.stat().st_size:,} bytes")

write("my_mm_words_full.txt", MY)
write("pali_words_full.txt", PALI)
write("pali_phrases.txt", PHRASES)
write("english_pali.tsv", ENPALI)
write("pali_dictionary_entries.jsonl", PALI_ENTRIES)

(OUT / "UPSTREAM_SOURCES.txt").write_text(
"""VELORA Keyboard dictionary source imports
- https://github.com/pndaza/pali-myanmar-dictionary (upstream companion project; data link in README)
- https://github.com/pndaza/tipitaka_abidan_cross_platform
- https://github.com/bthar-mx/tipitaka-abhidhana
- https://huggingface.co/datasets/DatarrX/pali-myanmar-dictionary-corpus
- https://huggingface.co/datasets/myandev/myanmar-english-pali-dictionary
- https://github.com/ohbendy/Myanmar-font-resources/blob/master/Burmese%20Pali%20conjuncts.txt
- https://github.com/kanaung/wordlists
- https://github.com/chanmratekoko/Awesome-Myanmar-Wordlists-Dictionary-Collection

Import policy: retain source records as supplied; no spelling/OCR correction or deduplication.
Dataset owners' attribution and license terms remain applicable. See upstream repositories.
""", encoding="utf-8")
