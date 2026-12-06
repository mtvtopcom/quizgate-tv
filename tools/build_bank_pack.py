#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""把内置 27 份题库打成官方下载包 + manifest.json。

产物：
    dist/banks/k12-all-20261204.zip   约 16MB（解压约 67MB）
    dist/banks/manifest.json          电视端从 {升级源}banks/manifest.json 读取

电视端包格式与用户题库一致：
    meta.json
    q_<subject>_<grade>.json   {version:1, items:[...]}

上传（与 APK 同一个根地址）：
    https://7789.cn/y/quizgate-tv/banks/manifest.json
    https://7789.cn/y/quizgate-tv/banks/k12-all-20261204.zip

先传 zip，再传 manifest；manifest 的 sha256/bytes 必须与实际文件一致。
"""
from __future__ import annotations

import argparse
import hashlib
import json
import zipfile
from datetime import date
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
QUIZ = ROOT / "app/src/main/assets/quiz"
SUBJECTS = ("chinese", "math", "english")
BANK_ID = "k12-all-20261204"
BANK_NAME = "K12 全科题库 2026-12"


def sha256(p: Path) -> str:
    h = hashlib.sha256()
    with p.open("rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", default=str(ROOT / "dist/banks"))
    ap.add_argument("--name", default=BANK_NAME)
    args = ap.parse_args()

    out = Path(args.out)
    out.mkdir(parents=True, exist_ok=True)
    counts = json.loads((QUIZ / "counts.json").read_text(encoding="utf-8"))["counts"]
    total = sum(sum(v[1:]) for v in counts.values())

    meta = {
        "version": 1,
        "name": args.name,
        "createdAt": 1765000000000,
        "count": total,
        "counts": counts,
    }

    zip_path = out / f"{BANK_ID}.zip"
    with zipfile.ZipFile(zip_path, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as z:
        z.writestr("meta.json", json.dumps(meta, ensure_ascii=False, separators=(",", ":")))
        for key in SUBJECTS:
            for grade in range(1, 10):
                p = QUIZ / f"{key}_grade_{grade}.json"
                src = json.loads(p.read_text(encoding="utf-8"))
                shard = {"version": 1, "items": src["items"]}
                z.writestr(f"q_{key}_{grade}.json",
                           json.dumps(shard, ensure_ascii=False, separators=(",", ":")))

    size = zip_path.stat().st_size
    manifest = {
        "version": 1,
        "updated": date.today().isoformat(),
        "banks": [{
            "id": BANK_ID,
            "name": args.name,
            "desc": "小学到初中 · 语文 / 数学 / 英语 · 与内置题库同源",
            "url": zip_path.name,
            "sha256": sha256(zip_path),
            "bytes": size,
            "count": total,
        }],
    }
    (out / "manifest.json").write_text(
        json.dumps(manifest, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")

    print(f"zip={zip_path} bytes={size:,} ({size / 1048576:.1f} MB) items={total}")
    print(f"sha256={manifest['banks'][0]['sha256']}")
    print(f"manifest={out / 'manifest.json'}")
    print("上传顺序：先 zip，后 manifest；两者都在 {升级源}banks/ 下。")


if __name__ == "__main__":
    main()
