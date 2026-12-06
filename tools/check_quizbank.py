#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""内置题库资产门禁：27 份分片（3 学科 × 1–9 年级）。

题库改坏后真机只会静默出兜底题，很难定位。这里把文件数、题量索引、
K12 字段完整性（9 个必填字段 / answer 字母 / difficulty 1–4 / bloom 枚举 /
topic_id 格式）、题号唯一性和跨文件重复一次性钉死，本地与 CI 共用。

    python3 tools/check_quizbank.py
"""
import json
import re
import sys
from collections import Counter
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import k12_schema as K                    # noqa: E402

ROOT = Path(__file__).resolve().parents[1]
QUIZ_DIR = ROOT / "app/src/main/assets/quiz"
SCHEMA_TAG = "k12-question-bank/v1"
SUBJECTS = {"chinese": "语文", "math": "数学", "english": "英语"}
EXPECTED_TOTAL = 129796

errors = []
all_ids = set()
all_stems = set()


def fail(msg):
    errors.append(msg)


def norm_stem(s):
    return re.sub(r"[\s，。！？；：“”‘’、（）【】《》,.!?;:\"'()\[\]<>·…—\-_/\\|]+", "", str(s or "")).lower()


def main():
    counts_path = QUIZ_DIR / "counts.json"
    try:
        idx = json.loads(counts_path.read_text(encoding="utf-8"))
    except Exception as e:
        print(f"QUIZBANK_FAIL counts.json 缺失或损坏（运行 python3 tools/gen_bank_counts.py）: {e}",
              file=sys.stderr)
        sys.exit(1)
    if idx.get("version") != 1:
        fail(f"counts.json version 应为 1，实际 {idx.get('version')}")

    total = 0
    by_subject = Counter()
    for key, cn in SUBJECTS.items():
        row = (idx.get("counts") or {}).get(key)
        if not isinstance(row, list) or len(row) != 10:
            fail(f"counts.json 的 {key} 必须是长度 10 的数组")
            continue
        for grade in range(1, 10):
            p = QUIZ_DIR / f"{key}_grade_{grade}.json"
            if not p.exists():
                fail(f"缺少题库文件: {p.relative_to(ROOT)}")
                continue
            try:
                doc = json.loads(p.read_text(encoding="utf-8"))
            except Exception as e:
                fail(f"{p.name} 不是合法 JSON: {e}")
                continue
            if (doc.get("version") != 3 or doc.get("schema") != SCHEMA_TAG
                    or doc.get("subject") != cn or doc.get("grade") != grade):
                fail(f"{p.name} 头信息不符（version/schema/subject/grade）")

            items = doc.get("items", [])
            want = row[grade]
            if len(items) != want:
                fail(f"{p.name} 应有 {want} 题，实际 {len(items)}")
            if not items:
                fail(f"{p.name} 是空题库")

            for i, q in enumerate(items):
                where = f"{p.name} 第 {i + 1} 题"
                for e in K.check_item(q, where):
                    fail(e)
                qid = str(q.get("id", ""))
                if not qid or qid in all_ids:
                    fail(f"{where} id 缺失或全局重复: {qid}")
                all_ids.add(qid)
                stem = (key, norm_stem(q.get("stem")))
                if stem in all_stems:
                    fail(f"{where} 题干与本学科前面文件重复: {q.get('stem', '')[:40]}")
                all_stems.add(stem)
                parsed = K.parse_topic_id(q.get("topic_id"))
                if parsed:
                    if parsed["grade"] != grade or parsed["subject"] != key:
                        fail(f"{where} topic_id 与文件年级科目不符: {q.get('topic_id')}")
                else:
                    fail(f"{where} topic_id 格式非法: {q.get('topic_id')}")

            total += len(items)
            by_subject[key] += len(items)

    if total != EXPECTED_TOTAL:
        fail(f"题库总题量应为 {EXPECTED_TOTAL}，实际 {total}")

    if errors:
        for e in errors[:80]:
            print("QUIZBANK_FAIL " + e, file=sys.stderr)
        if len(errors) > 80:
            print(f"... 另有 {len(errors) - 80} 条错误", file=sys.stderr)
        sys.exit(1)
    print(f"QUIZBANK_OK files=27 total={total} "
          + " ".join(f"{k}={by_subject[k]}" for k in SUBJECTS)
          + f" ids={len(all_ids)} schema={SCHEMA_TAG}")


if __name__ == "__main__":
    main()
