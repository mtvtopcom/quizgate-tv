# 官方题库下载

电视端「题库管理 → ↓ 官方题库」从**在线升级同一个根地址**读取清单并下载，
不引入第二个出网点。

## 目录约定

```
https://7789.cn/y/quizgate-tv/
├── version.json              # APK 升级
├── quizgate-x.y.z.apk
└── banks/
    ├── manifest.json         # 官方题库清单
    └── k12-all-20261204.zip  # 题库包
```

## 清单格式

```json
{
  "version": 1,
  "updated": "2026-12-06",
  "banks": [
    {
      "id": "k12-all-20261204",
      "name": "K12 全科题库 2026-12",
      "desc": "小学到初中 · 语文 / 数学 / 英语 · 与内置题库同源",
      "url": "k12-all-20261204.zip",
      "sha256": "2c78621f...7ab7",
      "bytes": 15852018,
      "count": 129796
    }
  ]
}
```

- `id`：小写字母 / 数字 / `_` / `-`，1–40 位，安装后作为题库目录名；
- `url`：相对 `banks/` 的文件名，或与升级源同 host 的 http(s) 地址；
- `sha256`：必填，64 位小写十六进制；下载后校验，不通过不安装；
- `bytes`：下载进度用，可省略；
- `count`：展示用；实际题量以解压后的分片为准。

## 包格式

zip 内只允许两类文件：

```
meta.json
q_chinese_1.json ... q_english_9.json
```

`meta.json`：

```json
{"version":1,"name":"K12 全科题库 2026-12","createdAt":1765000000000,
 "count":129796,"counts":{"chinese":[0,4400,...],"math":[...],"english":[...]}}
```

分片：

```json
{"version":1,"items":[{"topic_id":"...","topic_name":"...","stem":"...",
 "options":["A","B","C","D"],"answer":"B","explanation":"...",
 "difficulty":2,"bloom":"理解","type":"single_choice"}]}
```

## 生成与上传

```bash
python3 tools/build_bank_pack.py
# 产物：dist/banks/manifest.json + dist/banks/k12-all-20261204.zip
```

先传 zip，再传 manifest；manifest 里的 `sha256` / `bytes` 必须与实际 zip 一致。
电视端清单缓存 10 分钟，替换后最多 10 分钟生效。

## 上限

- **家长上传**：单库最多 100,000 题（`BankStore.MAX_BANK`），单次最多 30,000 题；
- **官方题库**：允许超过 10 万（全量包 129,796 题），但不超过 200,000 题
  （`BankStore.MAX_OFFICIAL`），防止配置写错塞满存储。
