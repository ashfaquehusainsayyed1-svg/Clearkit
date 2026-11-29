import concurrent.futures
import hashlib
import io
import json
import os
import random
import re
import time
import urllib.request
from pathlib import Path

import numpy as np
from PIL import Image, ImageOps

UA = "ClearKitCleanRoomResearch/1.0 (dataset-audit)"
BASE_DIR = Path(__file__).resolve().parent
OUT_DIR = BASE_DIR / "cc0_natural"
MANIFEST_PATH = BASE_DIR / "cc0_manifest.json"
CANDIDATES_PATH = BASE_DIR / "candidates.json"
TARGET_COUNT = 1150


def save_manifest_atomic(records):
    manifest = {
        "dataset_name": "ClearKit-CC0-Natural-1K",
        "license": "CC0 1.0 Universal (Public Domain Dedication)",
        "total_images": len(records),
        "images": records,
    }
    tmp = BASE_DIR / "cc0_manifest.json.tmp"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(manifest, f, indent=2)
        f.flush()
        os.fsync(f.fileno())
    os.replace(tmp, MANIFEST_PATH)


def scan_existing_images(candidates_by_idx):
    existing_records = []
    seen_sha = set()
    used_indices = set()
    if MANIFEST_PATH.exists():
        try:
            old = json.loads(MANIFEST_PATH.read_text())
            for item in old.get("images", []):
                p = OUT_DIR / item["filename"]
                if p.exists() and p.stat().st_size > 1024:
                    sha = hashlib.sha256(p.read_bytes()).hexdigest()
                    if sha == item.get("sha256") and sha not in seen_sha:
                        seen_sha.add(sha)
                        existing_records.append(item)
                        m = re.match(r"cc0_(\d+)\.png$", item["filename"])
                        if m:
                            used_indices.add(int(m.group(1)))
        except Exception:
            pass

    known_files = {r["filename"] for r in existing_records}
    for p in sorted(OUT_DIR.glob("cc0_*.png")):
        if p.name in known_files:
            continue
        try:
            raw_bytes = p.read_bytes()
            img = Image.open(io.BytesIO(raw_bytes)).convert("L")
            arr = np.asarray(img, dtype=np.float32) / 255.0
            sha = hashlib.sha256(raw_bytes).hexdigest()
            if sha in seen_sha:
                p.unlink(missing_ok=True)
                continue
            seen_sha.add(sha)
            m = re.match(r"cc0_(\d+)\.png$", p.name)
            idx_num = int(m.group(1)) if m else -1
            if idx_num >= 0:
                used_indices.add(idx_num)
            cand = candidates_by_idx.get(idx_num, {})
            gx = float(np.abs(np.diff(arr, axis=1)).mean())
            gy = float(np.abs(np.diff(arr, axis=0)).mean())
            existing_records.append({
                "filename": p.name,
                "sha256": sha,
                "width": img.size[0],
                "height": img.size[1],
                "std": round(float(arr.std()), 4),
                "grad": round(gx + gy, 4),
                "title": cand.get("title", p.name),
                "orig_url": cand.get("orig_url", ""),
                "license": cand.get("license", "CC0 1.0 Universal (Public Domain Dedication)"),
                "license_url": cand.get("license_url", "https://creativecommons.org/publicdomain/zero/1.0/"),
                "artist": cand.get("artist", "Unknown"),
                "query": cand.get("query", ""),
            })
        except Exception:
            p.unlink(missing_ok=True)

    return existing_records, seen_sha, used_indices


def fetch_and_validate(idx_item):
    idx, item = idx_item
    out_path = OUT_DIR / f"cc0_{idx:05d}.png"
    url = item["url"]
    for attempt in range(3):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": UA})
            with urllib.request.urlopen(req, timeout=20) as resp:
                raw = resp.read()
            img = Image.open(io.BytesIO(raw))
            img = ImageOps.exif_transpose(img).convert("L")
            w, h = img.size
            if min(w, h) < 256:
                return None
            if min(w, h) > 512:
                scale = 512.0 / min(w, h)
                img = img.resize((max(256, int(round(w * scale))), max(256, int(round(h * scale)))), Image.Resampling.BICUBIC)
            arr = np.asarray(img, dtype=np.float32) / 255.0
            std = float(arr.std())
            mean = float(arr.mean())
            white_frac = float((arr > 0.94).mean())
            dark_frac = float((arr < 0.05).mean())
            if std < 0.08 or white_frac > 0.55 or dark_frac > 0.65 or mean > 0.88 or mean < 0.08:
                return None
            gx = np.abs(np.diff(arr, axis=1)).mean()
            gy = np.abs(np.diff(arr, axis=0)).mean()
            if (gx + gy) < 0.020:
                return None
            buf = io.BytesIO()
            img.save(buf, format="PNG", optimize=False)
            png_bytes = buf.getvalue()
            tmp_img = OUT_DIR / f".tmp_cc0_{idx:05d}.png"
            tmp_img.write_bytes(png_bytes)
            os.replace(tmp_img, out_path)
            sha = hashlib.sha256(png_bytes).hexdigest()
            return {
                "filename": out_path.name,
                "sha256": sha,
                "width": img.size[0],
                "height": img.size[1],
                "std": round(std, 4),
                "grad": round(float(gx + gy), 4),
                "title": item["title"],
                "orig_url": item.get("orig_url", ""),
                "license": item["license"],
                "license_url": item["license_url"],
                "artist": item.get("artist", "Unknown"),
                "query": item.get("query", ""),
            }
        except Exception:
            time.sleep(0.2 * (attempt + 1))
    return None


def main():
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    cands = json.loads(CANDIDATES_PATH.read_text())
    random.Random(42).shuffle(cands)
    candidates_by_idx = {i: c for i, c in enumerate(cands)}

    records, seen_sha, used_indices = scan_existing_images(candidates_by_idx)
    known_titles = {r["title"] for r in records}
    save_manifest_atomic(records)
    print(f"Resumed CC0 dataset: {len(records)} existing verified images preserved.", flush=True)

    if len(records) >= TARGET_COUNT:
        print(f"Target {TARGET_COUNT} already satisfied ({len(records)} images).", flush=True)
        return

    next_slot = (max(used_indices) + 1) if used_indices else 0
    remaining = [c for c in cands if c["title"] not in known_titles]
    t0 = time.time()
    pos = 0

    with concurrent.futures.ThreadPoolExecutor(max_workers=12) as ex:
        while pos < len(remaining) and len(records) < TARGET_COUNT:
            batch_items = []
            for k in range(min(140, len(remaining) - pos)):
                batch_items.append((next_slot, remaining[pos]))
                next_slot += 1
                pos += 1
            for res in ex.map(fetch_and_validate, batch_items):
                if res is None:
                    continue
                if res["sha256"] in seen_sha:
                    (OUT_DIR / res["filename"]).unlink(missing_ok=True)
                    continue
                seen_sha.add(res["sha256"])
                records.append(res)
                if len(records) >= TARGET_COUNT:
                    break
            save_manifest_atomic(records)
            print(f"[{time.time()-t0:.1f}s] Validated {len(records)}/{TARGET_COUNT} natural CC0 photos (persistent)", flush=True)

    print(f"DONE: {len(records)} verified CC0 natural photos saved persistently.", flush=True)


if __name__ == "__main__":
    main()
