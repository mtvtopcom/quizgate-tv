# 素材来源台账

原则：每一项第三方素材都要能追溯到来源与许可；能不用就不用。

## 题库

内置题库是同一套 27 份 JSON，全部为**本项目自有内容**，不包含第三方题库数据：

| 项 | 范围 | 来源 | 许可 | 录入日期 |
| --- | --- | --- | --- | --- |
| 129,796 题 | 小学 1–6 年级、初中 7–9 年级，语文 / 数学 / 英语 | 本项目自行组织与生成，源文件 `K12全部题库_20261204.json` | CC BY-SA 4.0（见 [LICENSE-CONTENT](../LICENSE-CONTENT)） | 2026-12-06 |

- 生成流程：`tools/build_bank.py` 读源文件，按学科 + 题干去重（忽略空白与标点），
  清理「四个选项都带 A / B / C / D 标签」的整组前缀，按 9 字段 Schema 输出 27 份分片，
  并重写 `counts.json`；
- 源文件 130,591 题，去重后 129,796 题（同题干保留最早出现的一道）；
- `topic_id` 直接使用源文件的知识点编号（如 `primary-g3-s1-math-K018`），
  格式符合 K12 规范；
- 口算题由 `Core.arithmetic()` 运行时生成，不占题库；
- 全部 27 份 JSON 的完整性由 `tools/check_quizbank.py` 校验
  （题量、K12 九字段、answer 字母、difficulty、bloom、topic_id 格式、跨片重复）。

### 题库格式（K12 题库工厂）

- **来源**：[K12 题库工厂](https://github.com/mtvtopcom/k12-question-bank)
  （`mtvtopcom/k12-question-bank`），版本基准 v1.3.5，录入日期 2026-11-23。
- **许可**：MIT License，© 2026 mtvtopcom。按 MIT 协议保留版权声明。
- **采用的**：统一题目 Schema（9 个必填字段）、`topic_id` 命名规则、
  JSON / CSV / Excel-TSV / TXT 四种导出格式定义。完整说明见
  [docs/bank-format.md](bank-format.md)。
- **未采用的**：上游的知识点地图 `knowledge-map/`（63 册 / 1225 个知识点）、
  出题管道 `src/`、macOS 桌面台。本仓库不含其任何数据文件或代码。
- **只对齐格式**：本题库的题目内容、知识点编号与统计均由本项目自己的源文件产生，
  不来自上游，也不受上游内容许可约束。

## 字体

**未打包任何字体**，全部使用系统字体。

理由：题干以汉字为主，拼音声调只在极少数题目里出现；为一个边缘场景引入字体文件 +
许可文件 + 子集化流程，属于第一版的过度设计。若将来需要，计划使用
Noto Sans CJK（SIL OFL 1.1）或 DejaVu 子集（Bitstream Vera 许可），届时在此登记。

## 图标

| 项 | 来源 | 许可 |
| --- | --- | --- |
| `res/drawable/ic_launcher.xml` | 本项目自绘 VectorDrawable | Apache-2.0 |
| `res/drawable/banner.xml` | 本项目自绘 | Apache-2.0 |
| 其余背景/边框（`opt_bg`、`key_bg`、`panel_bg`） | 本项目自绘 shape | Apache-2.0 |

未使用任何第三方图标库。

## 音效

无。v1.0.0 不使用任何音频素材。

## 截图

`docs/img/*.png` 为本项目在自有设备上拍摄的实机截图，内容仅为本应用界面。
未包含影视画面、频道内容或第三方应用界面。

## 依赖

**第三方运行时依赖**（全部 Apache-2.0，不含 GPL）：

| 组件 | 版本 | 用途 | 位置 |
| --- | --- | --- | --- |
| [ZXing core](https://github.com/zxing/zxing) | 3.5.3 | 电视端生成二维码 | `libs/core-3.5.3.jar` |
| [SheetJS Community Edition](https://sheetjs.com/) | 0.20.3 | 手机上传页解析 xlsx / xls / csv | `app/src/main/assets/bank/xlsx.full.min.js` |

两者以未修改的发行文件形式引入，行为与上游一致。

构建期仅需：JDK 17、Android SDK build-tools 35、platform 35。均不含 GPL 组件。

## 参考项目

设计与思路参考了以下开源项目，**未复制任何代码**：

| 项目 | 许可 | 借鉴了什么 |
| --- | --- | --- |
| [PoHW](https://github.com/jagerzhang/PoHW) | MIT | 策略层与 Android 层分离、悬浮窗焦点恢复、诚实的边界声明；**未使用其题库数据** |
| [txhlock](https://github.com/txhtxh11/txhlock) | 无 LICENSE | 仅读思路（悬浮层优先、无障碍真实绑定检测），**不可复用实现** |
| [kidslock](https://github.com/Siumingkm/kidslock) | 无 LICENSE | 仅读产品闭环，**不可复用实现** |
| [GrowQuizLauncher](https://github.com/1zzzzzlll/GrowQuizLauncher) | GPL-3.0 | 仅读思路，**不可复用实现**（GPL 传染） |
| [aerial-tv](https://github.com/pengchujin/aerial-tv) | MIT | 「强停后靠通知监听把进程拉回来」这一条存活思路 |
| [知题 Zhiti](https://github.com/xxInovxx/Zhiti) | Apache-2.0 | 用户题库表格的表头设计：按名称识别、列顺序不限；未复制代码 |
| [K12 题库工厂](https://github.com/mtvtopcom/k12-question-bank) | MIT | 自定义题库的导入格式与题目 Schema（9 字段 / topic_id 规则 / JSON·CSV·TSV·TXT 四格式），见上方「题库格式」 |

> 无 LICENSE 的项目默认「保留所有权利」，本项目只借鉴思路，不复制代码。
