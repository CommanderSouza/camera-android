#!/usr/bin/env python3
"""Writes app/src/main/assets/languages.txt: what Translate can read and translate, where the files are, how large
they are and what they must contain. Asks Mozilla's list of models and one commit of rust-paddle-ocr, and downloads
the small files once, for their hashes (about 400 MB). Run it to follow newer models; the app itself never asks."""
import concurrent.futures, gzip, hashlib, json, os, time, urllib.request

MOZILLA = "https://storage.googleapis.com/moz-fx-translations-data--303e-prod-translations-data"
READERS = "https://raw.githubusercontent.com/zibo-chen/rust-paddle-ocr/664a945953e46186b37203fa4902a20d60a32809/models"
OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "../app/src/main/assets/languages.txt")

# The recognizers, which go by script: name, model, characters
SCRIPTS = {
    "latin": ("PP-OCRv6_tiny_rec.mnn", "ppocr_keys_v6_tiny.txt"),
    "cj": ("PP-OCRv6_small_rec.mnn", "ppocr_keys_v6_small.txt"),
    "korean": ("korean_PP-OCRv5_mobile_rec_infer.mnn", "ppocr_keys_korean.txt"),
    "arabic": ("arabic_PP-OCRv5_mobile_rec_infer.mnn", "ppocr_keys_arabic.txt"),
    "cyrillic": ("cyrillic_PP-OCRv5_mobile_rec_infer.mnn", "ppocr_keys_cyrillic.txt"),
    "eslav": ("eslav_PP-OCRv5_mobile_rec_infer.mnn", "ppocr_keys_eslav.txt"),
    "devanagari": ("devanagari_PP-OCRv5_mobile_rec_infer.mnn", "ppocr_keys_devanagari.txt"),
    "el": ("el_PP-OCRv5_mobile_rec_infer.mnn", "ppocr_keys_el.txt"),
    "ta": ("ta_PP-OCRv5_mobile_rec_infer.mnn", "ppocr_keys_ta.txt"),
    "te": ("te_PP-OCRv5_mobile_rec_infer.mnn", "ppocr_keys_te.txt"),
    "th": ("th_PP-OCRv5_mobile_rec_infer.mnn", "ppocr_keys_th.txt"),
}
# Which of them reads a language. Not here: no recognizer for its script ("-"), so it can only be translated into.
READS = {"ja": "cj", "zh": "cj", "zh_hant": "cj", "ko": "korean", "ar": "arabic", "fa": "arabic", "ug": "arabic", "ur": "arabic", "bg": "cyrillic", "sr": "cyrillic", "be": "eslav", "ru": "eslav",
         "uk": "eslav", "hi": "devanagari", "mr": "devanagari", "el": "el", "ta": "ta", "te": "te", "th": "th", "bn": "-", "gu": "-", "he": "-", "kn": "-", "ml": "-",
         # The Latin recognizers lack most of Vietnamese's letters, and the small one the Romanian ones
         "vi": "-", "ro": "cj"}
# One model reads these three
SAME = {"bs-en": "hbs-en", "hr-en": "hbs-en", "sr-en": "hbs-en"}
BEST = ["Release Android", "Release", "Release Desktop"]


def get(url, method="GET"):
    for wait in (1, 4, 15, 0):
        try:
            with urllib.request.urlopen(urllib.request.Request(url, method=method), timeout=120) as answer:
                return answer.read() if method == "GET" else int(answer.headers["Content-Length"])
        except OSError:
            if not wait: raise
            time.sleep(wait)


def digest(data): return hashlib.sha256(data).hexdigest()


def pair(name, entry):
    files = []
    for role in ("model", "lexicalShortlist", "vocab", "srcVocab", "trgVocab"):
        file = entry["files"].get(role)
        if not file: continue
        url = f"{MOZILLA}/{file['path']}"
        if file.get("uncompressedHash"): size, sha = get(url, "HEAD"), file["uncompressedHash"]
        else:
            data = get(url)
            size, sha = len(data), digest(gzip.decompress(data))
        files.append(f"{role}|{file['path']}|{size}|{sha}")
    return "\t".join([name, *files])


def main():
    models = json.loads(get(f"{MOZILLA}/db/models.json"))["models"]
    found = {}
    for name, entries in models.items():
        good = [e for e in entries if e["releaseStatus"] in BEST]
        if good: found[name] = min(good, key=lambda e: BEST.index(e["releaseStatus"]))
    for name, other in SAME.items(): found[name] = found[other]
    found = {n: e for n, e in found.items() if "hbs" not in n}
    with concurrent.futures.ThreadPoolExecutor(12) as pool:
        pairs = list(pool.map(lambda n: pair(n, found[n]), sorted(found)))
        def reader(script):
            files = []
            for role, file in zip(("reader", "characters"), SCRIPTS[script]):
                data = get(f"{READERS}/{file}")
                files.append(f"{role}|{file}|{len(data)}|{digest(data)}")
            return "\t".join(["read:" + script, *files])
        readers = list(pool.map(reader, SCRIPTS))
    codes = sorted({c for n in found for c in n.split("-")})
    with open(OUT, "w") as out:
        out.write("# Made by tools/languages.py. Hashes are SHA-256 of the unpacked files, sizes are of the download.\n")
        out.write(f"models\t{MOZILLA}\nreaders\t{READERS}\n")
        for code in codes: out.write(f"language\t{code}\t{READS.get(code, 'latin')}\n")
        out.write("\n".join(readers + pairs) + "\n")
    print(len(codes), "languages", len(pairs), "pairs")


if __name__ == "__main__": main()
