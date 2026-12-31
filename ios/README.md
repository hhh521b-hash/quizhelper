# 题库助手 iOS 版（v1.0.1，核心逻辑基线 = 安卓 v1.60）

与 Android 版同一套匹配/判定规则（由 `Matcher.java` / `Decision.java` 1:1 移植），
但按 iOS 的限制重新设计了入口：**轻点背面 → 截屏 → 本机 OCR → 题库匹配 → 答案卡盖在当前页**。
不联网、不写相册、不留历史。

## 一、安装（TrollStore 永久免签，免费）

适用条件：**iOS 16.0 ～ 16.6.1**（iPhone 14 出厂为 iOS 16.0；若从未升级即在范围内）。

> 先确认：设置 → 通用 → 关于本机 → iOS 版本。**确认前不要升级系统。**

1. 在一台 Windows 电脑上装 [Sideloadly](https://sideloadly.io/)（按提示装好 iTunes/iCloud 驱动）。
2. 下载 [TrollInstallerX.ipa](https://github.com/opa334/TrollInstallerX/releases)（官方 Releases 的成品包）。
3. Sideloadly 连手机，拖入 TrollInstallerX.ipa，填一个**备用 Apple ID**，点 Start。
4. 手机：设置 → 通用 → VPN与设备管理 → 信任该开发者；
   设置 → 隐私与安全性 → 开发者模式 → 打开并重启。
5. 打开 TrollInstallerX → Install → 等进度走完（16.0～16.5.1 为直接安装模式）。
6. 桌面出现 **TrollStore** 后，TrollInstallerX 即可删除。
7. 把本工程的 `QuizHelper-unsigned.ipa`（GitHub Actions 产物）传到手机（AirDrop/网盘/微信文件均可），
   点「用 TrollStore 打开」→ Install。**之后永久可用，无需电脑、不掉签。**

如果系统版本高于 16.6.1：TrollStore 不可用，只能退回免费 Apple ID 自签（每 7 天重签，需要电脑）。

## 二、构建（本机没有 Mac，用 GitHub Actions 云端编译）

1. 把本仓库推到自己的 GitHub 仓库（私有即可）。
2. 仓库 → Actions → `ios-build` → Run workflow（push 到 `ios/**` 也会自动触发）。
3. 跑完后在该次运行页面下载 artifact **QuizHelper-ipa**，解压得到 `QuizHelper-unsigned.ipa`。

流水线做的事：XcodeGen 生成工程 → 模拟器跑单元测试（MatcherTests / DecisionTests）→
Release 编译 iphoneos（不签名）→ 打包 Payload 为 ipa → 上传 artifact。

本地无法编译（Windows 无 Xcode），Swift 代码的正确性由流水线里的单测与编译把关。

## 三、首次使用

1. 打开「题库助手」→ 导入题库（txt / csv / tsv / json，格式与 Android 版一致：TSV、`题干|答案`、
   `Q:`/`A:` 两行、`题干 答案：X`、CSV（首行表头自动跳过）、JSON 数组 `{q,a,type}`）。
2. 右上角显示版本 `v1.0.1`，状态行显示题库条数。
3. 建快捷指令（只需一次）：
   - 打开「快捷指令」→ 新建 → 命名为 **查题**；
   - 动作 1：**截屏**（Take Screenshot，图只在内存，不进相册）
   - 动作 2：**查题：屏幕截图**（本 App 提供的动作，把上一步的截图传进去）
   - 动作 3：**显示结果**（Show Result，弹出后点「完成」消失，不留通知历史）
4. 绑定：设置 → 辅助功能 → 触控 → 轻点背面 → 轻点三下 → 选「查题」。
   （若列表里没有，先在快捷指令 App 的设置里关掉「运行前询问」。）
5. 在考试页面敲三下背面 → 顶部弹出答案卡：

```
【答案】ACD
【来源】题库 100%（次高 84%）
【题干】下列关于行政复议的说法，正确的是（ ）。
```

未确认命中时不会替你拍板：

```
【未确认命中】题库有近似题，分差不足（最高 66%）
【最高候选】A（66%）
  候选1：A  66%
  候选2：B  61%
【题干】……
```

## 四、无痕基线（已写进实现）

- 图片只在内存：入口是快捷指令的「截屏」动作（不写入相册）或 App 内文本；
  代码中没有任何 `UIImageWriteToSavedPhotosAlbum` / `PHPhotoLibrary` 调用。
- 不联网：本机 Vision OCR + 本地题库匹配，没有任何网络请求。
- 不留历史：没有历史记录列表；`bank.json` 只存题库本身。
- 结果用「显示结果」弹窗，不用「显示通知」——通知会留在通知中心/锁屏。
- App 切到后台时用系统材质盖住内容，避免切换器缩略图拍到答案。
- 物理按键截屏仍会进相册（系统行为，任何 App 拦不住）；请用背面轻点触发。

## 五、与原 Android 版的差异（已知）

- 没有悬浮窗、没有自动轮询：每换一题需要再敲一次背面（一次手势）。
- 没有 AI 兜底（v1.0 先保证“题库命中才出答案”，未命中给候选让你核对）。
- 暂不支持 xlsx 导入（先用 CSV/TSV/JSON）。
- 分享扩展（截图 → 分享 → 题库助手）与相机入口留到 v1.1。

<!-- 构建触发: 20261231-2131 -->
