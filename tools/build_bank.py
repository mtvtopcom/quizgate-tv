#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""把「K12 全部题库」源文件重建为 App 内置的 27 份分片。

源文件是导出的中文键宽表（题目ID/知识点ID/学科/年级/...），本脚本负责：

1. 字段映射到 App 的 K12 Schema（9 个必填字段 + id）；
2. 同题干去重：同一学科下题干（忽略空白与标点）相同的，只保留最早出现的一道；
3. 选项前缀清理：四个选项都带「A / B / C / D 」标签时整体去掉，只有一个带
   （英语里 option 本身以 "A " 开头）时不动，避免误删语义；
4. 按学科 × 年级输出 `assets/quiz/<subject>_grade_<n>.json`，并重写 counts.json。

用法：
    python3 tools/build_bank.py --src ~/Downloads/K12全部题库_20261204.json
    python3 tools/build_bank.py --src ... --dry-run

源文件不随仓库提交（体积 130MB，且属于生成物料）。
"""
from __future__ import annotations

import argparse
import hashlib
import json
import re
import sys
import unicodedata
from collections import Counter, defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
QUIZ_DIR = ROOT / "app/src/main/assets/quiz"

SUBJECT = {"语文": ("chinese", "语文"), "数学": ("math", "数学"), "英语": ("english", "英语")}
GRADE_CN = {"一": 1, "二": 2, "三": 3, "四": 4, "五": 5, "六": 6, "七": 7, "八": 8, "九": 9}
DIFFICULTY = {"容易": 1, "中等": 2, "较难": 3, "难": 4}
BLOOM = {"记忆", "理解", "应用", "分析", "评价", "创造"}
SCHEMA = "k12-question-bank/v1"

# 题干归一化：只用于判重，不改变入库文本。去掉空白和常见中英文标点，
# 让「3+4=?」「3 + 4 = ？」视为同一道题。
_PUNCT = re.compile(r"[\s，。！？；：“”‘’、（）【】《》,.!?;:\"'()\[\]<>·…—\-_/\\|]+")


def norm_stem(s: str) -> str:
    return _PUNCT.sub("", unicodedata.normalize("NFKC", str(s or ""))).lower()


def parse_grade(text: str):
    """'七年级上册' -> (7, 1)；无法识别返回 (None, None)。"""
    s = str(text or "").strip()
    m = re.match(r"([一二三四五六七八九])年级([上下]?)册?", s)
    if not m:
        m = re.match(r"([1-9])年级([上下]?)册?", s)
        if not m:
            return None, None
        return int(m.group(1)), 2 if m.group(2) == "下" else 1
    return GRADE_CN[m.group(1)], 2 if m.group(2) == "下" else 1


def clean_options(raw, letter_index):
    """四个选项都带各自的 A/B/C/D 前缀时整体去掉；否则原样返回。"""
    vals = [str(x or "").strip() for x in raw]
    pats = [re.match(r"^([A-D])\s+(.+)$", v) for v in vals]
    if all(m and m.group(1) == "ABCD"[i] for i, m in enumerate(pats)):
        return [m.group(2).strip() for m in pats]
    return vals


def make_id(subject_key: str, grade: int, stem: str, options, answer: str) -> str:
    h = hashlib.sha1()
    h.update(subject_key.encode())
    h.update(str(grade).encode())
    h.update(norm_stem(stem).encode())
    h.update("\x1f".join(options).encode())
    h.update(answer.encode())
    return "q-" + h.hexdigest()[:14]


def load_source(path: Path):
    with path.open("r", encoding="utf-8") as f:
        data = json.load(f)
    if not isinstance(data, list):
        raise SystemExit("源题库必须是 JSON 数组")
    return data


def convert(data):
    items = []
    errors = Counter()
    order = []
    for idx, x in enumerate(data):
        try:
            subject_cn = str(x["学科"]).strip()
            if subject_cn not in SUBJECT:
                errors["unknown_subject"] += 1
                continue
            subject_key, subject_name = SUBJECT[subject_cn]
            grade, term = parse_grade(x["年级"])
            if not grade:
                errors["bad_grade"] += 1
                continue
            topic_id = str(x["知识点ID"]).strip()
            topic_name = str(x["知识点"]).strip()
            stem = str(x["题干"]).strip()
            raw_opts = [x["选项" + k] for k in "ABCD"]
            options = clean_options(raw_opts, None)
            answer = str(x["答案"]).strip().upper()
            explanation = str(x["解析"]).strip()
            difficulty = DIFFICULTY.get(str(x["难度"]).strip())
            bloom = str(x["认知层级"]).strip()
            if not topic_id or not topic_name or not stem or not explanation:
                errors["empty_field"] += 1
                continue
            if answer not in ("A", "B", "C", "D"):
                errors["bad_answer"] += 1
                continue
            if len(options) != 4 or any(not o for o in options):
                errors["bad_options"] += 1
                continue
            if difficulty is None:
                errors["bad_difficulty"] += 1
                continue
            if bloom not in BLOOM:
                errors["bad_bloom"] += 1
                continue
            q = {
                "topic_id": topic_id,
                "topic_name": topic_name,
                "stem": stem,
                "options": options,
                "answer": answer,
                "explanation": explanation,
                "difficulty": difficulty,
                "bloom": bloom,
                "type": "single_choice",
                "id": "",  # 去重后再生成，保证稳定
            }
            order.append((0 if grade <= 6 else 1, grade, term, idx))
            items.append(q)
        except KeyError:
            errors["missing_field"] += 1
        except Exception:
            errors["exception"] += 1

    # 按 学段 → 年级 → 册 → 源顺序排，去重时保留最早出现的一道（低年级优先）
    pairs = sorted(zip(order, items), key=lambda p: p[0])
    seen = set()
    deduped = []
    dup = 0
    for _, q in pairs:
        # 学科从 topic_id 里取（primary/junior-gX-sY-<subject>-K...），比再查表可靠
        m = re.search(r"-g\d+-s\d+-([a-z]+)-", q["topic_id"])
        subj = m.group(1) if m else ""
        key = (subj, norm_stem(q["stem"]))
        if key in seen:
            dup += 1
            continue
        seen.add(key)
        deduped.append(q)

    # id 生成 + 冲突兜底
    ids = set()
    for q in deduped:
        m = re.search(r"-g(\d+)-s\d+-([a-z]+)-", q["topic_id"])
        grade = int(m.group(1)) if m else 1
        subj = m.group(2) if m else "x"
        qid = make_id(subj, grade, q["stem"], q["options"], q["answer"])
        base = qid
        n = 1
        while qid in ids:
            n += 1
            qid = base + "-" + str(n)
        ids.add(qid)
        q["id"] = qid

    return deduped, dup, errors


def write_assets(items, out_dir: Path):
    out_dir.mkdir(parents=True, exist_ok=True)
    groups = defaultdict(list)
    for q in items:
        m = re.search(r"-g(\d+)-s\d+-([a-z]+)-", q["topic_id"])
        if not m:
            continue
        groups[(m.group(2), int(m.group(1)))].append(q)

    counts = {"version": 1, "generatedBy": "tools/build_bank.py", "counts": {}}
    for key in ("chinese", "math", "english"):
        counts["counts"][key] = [0] * 10

    total = 0
    for (subject_key, grade), qs in sorted(groups.items()):
        subject_name = {"chinese": "语文", "math": "数学", "english": "英语"}[subject_key]
        doc = {
            "version": 3,
            "schema": SCHEMA,
            "subject": subject_name,
            "grade": grade,
            "items": qs,
        }
        p = out_dir / f"{subject_key}_grade_{grade}.json"
        p.write_text(json.dumps(doc, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")
        counts["counts"][subject_key][grade] = len(qs)
        total += len(qs)

    (out_dir / "counts.json").write_text(
        json.dumps(counts, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    return total, counts


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--src", required=True, help="K12全部题库_*.json")
    ap.add_argument("--out", default=str(QUIZ_DIR))
    ap.add_argument("--dry-run", action="store_true")
    args = ap.parse_args()

    src = Path(args.src).expanduser()
    if not src.exists():
        raise SystemExit(f"找不到源文件: {src}")
    data = load_source(src)
    items, dup, errors = convert(data)
    total, counts = write_assets(items, Path(args.out)) if not args.dry_run else (len(items), None)

    print(f"source={len(data)} kept={len(items)} dup_stem={dup} dropped={sum(errors.values())}")
    if errors:
        print("drop_reasons=" + json.dumps(dict(errors), ensure_ascii=False))
    print("by_subject=" + json.dumps(
        {k: sum(v[1:]) for k, v in (counts or {}).get("counts", {}).items()}, ensure_ascii=False))
    print(f"wrote={total} items -> {args.out}")
    if args.dry_run:
        print("dry-run：未写文件")


if __name__ == "__main__":
    sys.exit(main())
