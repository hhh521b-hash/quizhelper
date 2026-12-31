# 题库助手（Android 悬浮窗自动识别出答案）

通过系统投屏权限抓取屏幕题目区域 → 云端视觉模型（OpenAI 兼容）抄录文字 → 本地题库匹配 → 悬浮窗显示答案；支持题号顺序识别与自动跟随。

## 快速开始

### 构建 APK（本机工具链）

```bash
# 在 Windows + Git Bash 下，复用 wordsprout 工作区的 JDK17 与 Android SDK 34
bash build.sh
```

产物：`题库助手-1.61-行内选项与多选兜底.apk`（debug 签名，仅自用）。

v1.61 修复（审查报告剩余两处）：
- OCR 把选项抄在同一行时也剥干净：新增 `Matcher.inlineOptionStart / stripInlineOptions`（≥2 个选项标记、首个前须为空白/标点、字母递增，避免「维生素A、D」误伤），`Matcher.stem` 与 `OverlayService.stemOf` 逐行调用，不再带着 `A、…B、…` 去比对（此前行内选项题仅 0.66/0.79 靠阈值硬过）。
- 多选对多选加分改为温和倾斜 `s + (1-s)*0.08`：原来的 `×1.15+0.05` 会把 0.78 的相似多选抬到 0.95，与真命中 1.0 分差 <0.06，每题都掉进 ambiguous 交给 AI 二次确认。
- `typeOf` 支持行内选项推断为选择题。
- AI 兜底补多选规则：新增纯函数 `PromptRules`（可单测），`answerRule(TYPE_MULTI)` 要求第一行给全部正确字母（如 ABD）、禁止只给一个；`ocrHint(TYPE_MULTI)` 要求选项逐行照抄；通用规则也覆盖多选。`OverlayService`/`MainActivity` 调用 `ai.answer` 时在未锁定时传入推断题型，而非空串。

v1.60 修复（实机 diag 显示多选题永不命中的两个根因）：
- 题库条目题型以答案为准：答案是 `ABCD` 这类多字母时，表格里的「选择题/单选题」标签不再覆盖为多选（此前被误判 choice，OCR 推断为多选时按异题型惩罚到 0.2 倍，直接跌出候选）。
- 题库题干剥离内联选项：「题干（ ）。 A、甲 B、乙…」在入库与加载时剥掉选项，nq 与 OCR 截出的纯题干对齐，`containsMatch` 能正常给满分（此前长度差过大被拒，Dice 只有 0.6 左右）。
- 未锁定题型时单选/多选不再互相惩罚（只在用户锁定题型时严格区分；判断题与选择题仍互斥）。
- `ocr` 诊断事件追加 `stem=` 题干摘要，便于下次直接定位。

v1.59 修复（对照 v1.58 代码审查）：
- 自动识别失败后仍续调轮询（`fail()` 末尾 `scheduleTick`），不再「按钮显示自动但已停摆」。
- 静止无题屏最多重试 1 次后记住 `__notext__`，画面真变才再识别，不再每 3 秒调云端 OCR。
- 手动识别与自动识别共用 `commitSeq`，未确认命中一律不推进题号。
- AI 未确认同题/作答失败时不再把题库候选当答案大字显示，改为「⚠ 未确认」+ 候选放小字。
- `Matcher.findBest` / `findTop3` 共用同一打分方法 `scoreItem`，`qOpts` 提到循环外。
- `QnoTest` 改为断言式（16 条）并直接编译主源码；`ReplayTool` 增加 `commit` 事件校验；诊断分数日志精度 4 位小数。

构建流程会依次执行：`aapt2 compile/link` → `javac` → **单元测试（失败即中止）** → `d8` → `zipalign` → `apksigner`。

### 单元测试

随构建自动执行（TestMatcher 65 条 + QnoTest 16 条 + DecisionTest 29 条，失败即中止），也可单独跑：

```bash
java -cp "_build/test-classes;_build/classes" TestMatcher     # 题库匹配
java -cp "_build/test-classes;_build/classes" com.study.quizhelper.QnoTest  # 题号提取
java -cp "_build/test-classes;_build/classes" DecisionTest    # 判定规则 + 反面用例
```

### 安装后使用

1. 主界面填 API Key（Base URL/模型可点预设自动填入）→ 保存 → 测试连通 → `模型检测` 选可用模型。
2. 导入题库（`.xlsx` / `.txt` / `.csv` / `.json`，第一列题目、第二列答案）。
3. 授予悬浮窗权限与屏幕共享权限 → 打开悬浮窗。
4. 悬浮窗操作：
   - `自动：开`：画面变化并稳定后自动识别；同一屏结果出来后会停下来等换题（不再每 3 秒空转）。
   - `题号:N`：设置起始题号；题号只在「确认命中」时推进，跨多题/读不到不自动跳。
   - `框选`：划定自动识别区域（记住为默认）。
   - `识别框内`：立即识别当前屏幕。
   - `答错`：拉黑当前题库条目并重新检索（AI 推测答案只做记录）。
   - 长按标题栏：打开/关闭调试条（OCR 耗时、题号读数、匹配分、决策路径）。

## 判定规则（`Decision.java`，纯函数）

| 条件 | 动作 | 是否推进题号 |
|---|---|---|
| 最高分 ≥ 阈值，且与次高分差 ≥ 0.06，且题型不冲突 | `direct` 直接采用题库答案 | 是（仅 found==期望 或 期望+1） |
| 最高分 ≥ 阈值但分差不足（歧义）/ 题型冲突 | `ai_compare` 交 AI 确认同题 | 确认 YES 后才推进 |
| `gate ≤ 分数 < 阈值`（gate = max(0.34, 阈值-0.20)） | `ai_compare` | 同上 |
| 分数 < gate，或题库无答案 | `ai_answer` AI 推测 | **否** |
| 答案为空白 | `reject`（走 AI 作答前置质量检查） | 否 |

题号推进（`Decision.nextExpected`）：仅 `confirmed=true` 且 `found == 期望` 或 `found == 期望+1` 才推进；跨多题、旧题号、未读到一律不推进（v1.38 保守基线）。识别失败时不再回退题号（旧逻辑会把题号往回带）。

## 诊断日志与离线回放

- 运行期诊断日志：`filesDir/diag.txt`，逐行 `时间\t事件\t明细`。事件含 `boot` / `ocr` / `decide` / `ai_compare` / `ai_answer` / `wrong_bank` / `ocr_err` 等。
- 主界面 `导出诊断日志（供离线回放）`：把 `diag.txt` 分享出来（微信/邮件等）。
- 电脑端回放（拿真实日志验证规则改动，不用上机）：

```bash
java -cp "_build/test-classes;_build/classes" ReplayTool diag.txt
```

输出 `回放记录数 / 不一致 / 跳过` 与当前规则的 action 分布；不一致会打印 `DIFF` 并以退出码 1 结束。

## 项目结构

```
app/src/main/
├── AndroidManifest.xml
├── java/com/study/quizhelper/
│   ├── OverlayService.java   悬浮窗、自动识别循环、状态机、UI 绑定
│   ├── MainActivity.java     配置/题库导入/模型检测/诊断导出
│   ├── Decision.java         判定纯函数（可单测、可回放）
│   ├── Diag.java             诊断日志（无 Android 依赖）
│   ├── Matcher.java          归一化、题型识别、LCS 匹配
│   ├── QuestionBank.java     SQLite 题库 + 内存缓存
│   ├── QuestionNo.java       题号提取
│   ├── AiClient.java         OCR / 作答 / 比较 / 标准化 HTTP 调用
│   ├── ScreenCapture.java    MediaProjection 截屏、区域裁剪、面板涂白
│   ├── QuestionParser.java / XlsxParser.java / ColumnLayout.java  题库解析
│   ├── Prefs.java            配置与答错拉黑记录
│   ├── SelectionOverlay.java 框选层
│   ├── AnswerFormat.java     答案展示格式化
│   └── SimpleFileProvider.java 拍照/诊断文件共享
└── res/layout/overlay_panel.xml, activity_main.xml
_test/                        单测 + ReplayTool（构建时编译运行）
build.sh                      一键构建 + 测试 + 签名
```

## 已知限制 / 未覆盖

- 无本地 OCR（低端机/无 GMS 适配考虑），每次识别仍需一次云端 VLM 调用；网络差时首字延迟较高。
- 题库匹配为全量内存 LCS，题库上万条时匹配耗时上升（后续可加倒排索引）。
- 自动识别依赖「画面变化 + 稳定 350ms」触发；缓慢滑动/动画页面可能触发偏晚。
- `catch (Throwable ignored)` 多用于界面降级与诊断日志入盘失败，不影响主流程但会降低排障信息量。
- 仅适配 Android 8.0+（minSdk 26），MediaProjection 需用户每次授予。
- 抓帧时 `grabBitmap()` 仍为整帧 ARGB 位图（350ms 一次），低端机可能有 GC 抖动；`Diag` 每条日志仍同步 close 写盘；`panel.getLocationOnScreen` 仍在工作线程调用（仅 try-catch 兜底）。
- `usesCleartextTraffic=true` 且 API Key 明文存 SharedPreferences：Base URL 用 http 时会把题目截图发往明文端点，敏感环境请改用 https。
