# Concat 安卓端流畅性与低成本功能扩展方案（0.2.98）

编制日期：2026-12-16
基线版本：0.2.97（`D:/rain/concat/android-native`）
定位：在不重编 Rust 原生库（`.so`）的前提下，通过纯 Kotlin 层架构优化与引擎既有能力激活，全面提升剪辑流畅度并低成本落地高频剪辑功能。

---

## 一、现状边界与前置核查

1. 既有引擎基础（已核实源码）：
   - `concat-mobile/src/api.rs` 已放通 `media_alone` 无锁通道（`media.filmstrip` 与 `media.peaks` 不抢主 API 锁）。
   - `MediaCache.kt` 已实现 6 秒源时间窗口缓存与 `peek()` 拖拽降级。
   - `concat-effects/packages/` 已内置 159 个音视频/转场/调色/抠像效果包（含 `concat.chroma-key`、`concat.luma-key`、`concat.remove-black`、`concat.enhance-voice`、`concat.loudness`、`concat.adjust`、`concat.exposure`、`concat.contrast`、`concat.saturation`、`concat.white-balance`、`concat.sharpen`、`concat.vignette`）。
   - `src/crates/concat/cards/` 存有 130+ 张预渲染效果预览图；`src/crates/concat/text-presets/` 存有 40+ 套花字预设配置。
2. 本轮施工约束：
   - 保持 `.so` 原生库零改动，所有改进在 Android Kotlin 与资源层完成，单次增量编译 10 秒内可验。
   - 严格遵守 `UI_CONSTITUTION.md` v2.0（底栏 0 横滚、44dp 触控热区、TalkBack 等价控件、表面色阶规范）。

---

## 二、第一波：流畅性深度优化（5 项核心改造）

### 2.1 解除播放与拖拽期间的全屏重组（P0）
- 现状根因：
  - `EditorViewModel.kt:412` 播放期间每 200ms 更新 `_ui.value.position`，`scrubTo`（594 行）拖动时每变化 0.1 秒更新 `_ui.value.position`。
  - `EditorScreen.kt` 顶层收集 `val ui by model.ui.collectAsStateWithLifecycle()`，导致播放与拖动时整个编辑器骨架（`TopBar`、`Transport`、`Toolbar`、`toolsFor()` 与当前停靠面板）高频重组。
- 改造方案：
  - 保留 `EditorViewModel.playhead`（`MutableState<Double>`）作为播放头唯一实时数据源，彻底移除 `EditorUi.position` 字段（或不再随播放/拖拽帧更新 `EditorUi`）。
  - `Transport`、`PreviewOverlay`、`AccessibleTimeline` 直接接收 `playhead: State<Double>`，仅在时间码显示或画布重绘阶段读取 `.value`，实现播放与滑动期间编辑器骨架零重组。

### 2.2 效果与转场调参节流与按需计算包围盒（P0）
- 现状根因：
  - `Panels.kt:970`（`LinkStrength`）与 `Catalogue.kt:290`（`LinkCard`）在滑条拖动过程中每像素触发一次更新；当片段为转场时，`setTransitionParams` 直接走 `change("转场参数")`，每次拖动产生一条撤销记录并全量刷新预览。
  - `EditorViewModel.kt:274` 监听 `ui.map { it.view }.distinctUntilChanged()` 重算 `api.bounds(path)`，导致调音量、降噪、滤镜强度时也在反复查询文字与图形包围盒。
- 改造方案：
  - `EditorViewModel` 为 `setTransitionParams` 补充与 `liveChains` 同款的 `Channel.CONFLATED` 合并通道，拖动期间只发最新帧参数，松手后自动落盘保存。
  - `api.bounds(path)` 监听键收窄为仅关注「文字/图形片段列表、画布宽高、选区时间」的签名摘要，音视频调参零触发。

### 2.3 素材缓存并发隔离、批量刷新与智能预取（P1）
- 现状根因：
  - `MediaCache.kt:72` 缩略图（`media.filmstrip`）与音频波形（`media.peaks`）共用同一个 `Semaphore(2)`，长音频计算波形会阻塞画面缩略图加载。
  - 每张条带解码完成立刻执行 `version++`，多张条带连续返回时触发时间轴反复重绘。
- 改造方案：
  - 拆分为独立的 `stripGate = Semaphore(2)` 与 `peakGate = Semaphore(1)`，画面条带与声音波形互不抢占。
  - 引入 50ms 合并刷新的 `bumpVersion()`，把同一帧窗口内到达的多张条带合并为一次重绘。
  - 缩略图加载成功后，若当前未处于拖拽态，自动低优先级预取相邻左右各 1 个 6 秒窗口，连续滑动时做到提前命中缓存。

### 2.4 画中画导入管线统一与大文件压缩对齐（P1）
- 现状根因：
  - `EditorViewModel.kt:2624` 的 `importOverlay(uris)` 绕开了 `ImportRules.needsCompress` / `compressVideo`、`Importing` 进度框与取消按钮，且逐个文件发三条独立编辑命令。
- 改造方案：
  - `importOverlay` 接收 `original: Boolean` 与 `insertAt: Double?`，接入大文件 1080p 压缩、进度弹窗与取消能力，并用 `Commands.batch` 一次性创建轨道与片段（一次撤销完成整批画中画导入）。

### 2.5 首页封面降采样解码与内存缓存（P2）
- 现状根因：
  - `ProjectsScreen.kt:142` 每次进入首页对所有项目 `.concat-thumb.png` 执行全尺寸 `BitmapFactory.decodeFile`，项目增多时主线程与 IO 压力大。
- 改造方案：
  - 使用 `inJustDecodeBounds` 计算目标尺寸（360px 宽）按 `inSampleSize` 降采样解码，并接入按修改时间校验的 `LruCache`，二次返回首页秒开。

---

## 三、第二波：低成本高感知功能扩展（6 项实用能力）

### 3.1 独立「调色」停靠面板（复用既有 6 大调色包）
- 依据：`concat-effects` 已内置 `concat.exposure`（曝光）、`concat.contrast`（对比度）、`concat.saturation`（饱和度）、`concat.white-balance`（色温/色调）、`concat.sharpen`（锐化）、`concat.vignette`（暗角）。
- 做法：在视频与图片工具中新增独立「调色」面板，内置上述 6 项常用参数滑条与「重置调色」按钮，配合 `ScopePicker` 支持单段或全片一键统一调色，无需用户在 159 个效果里翻找。

### 3.2 绿幕抠像与一键去黑底（扩展「智能抠像」面板）
- 依据：引擎已内置 `concat.chroma-key`（色度抠像）、`concat.luma-key`（亮度抠像）与 `concat.remove-black`（去黑底）。
- 做法：在「智能抠像」面板顶部增加模式切换（`AI 智能抠像 | 绿幕抠像 | 一键去黑底`）。绿幕抠像支持绿幕/蓝幕快捷选色、容差与边缘平滑滑条；一键去黑底直接挂载 `concat.remove-black`，让叠加光斑、粒子与黑底转场素材零门槛可用。

### 3.3 单手快剪：「剪掉左边」与「剪掉右边」
- 依据：`ConcatIcons.kt` 已内置 `DeleteLeft` 与 `DeleteRight` 图标，底层直接调用现有 `Commands.trimClip`（主轨自动顺延、非主轨原地裁短），一步撤销。
- 做法：在选中片段的「更多工具 → 剪辑与素材」及「位置与时长」面板中加入「剪掉左边」「剪掉右边」，播放头在片段内部时一键裁去前半段或后半段，省去「分割 → 选中 → 删除」三步操作。

### 3.4 画面变换快捷排版（画中画分屏预设）
- 依据：底层直接调用现有 `Commands.setClipTransform` 与 `crop` 补丁，一步撤销。
- 做法：在「画面变换」面板增加快捷排版行：`居中画中画`、`左半屏`、`右半屏`、`上半屏`、`下半屏`，做双画面对比或口播小窗时一键对齐。

### 3.5 降噪面板接入「人声增强」与「响度统一」
- 依据：引擎已内置 `concat.enhance-voice`（人声增强）与 `concat.loudness`（响度统一）。
- 做法：在「降噪」面板内增加「人声增强」与「响度统一」开关行（`SettingSwitchRow`），按所选作用域（当前 / 本轨 / 全片）给音频与视频片段挂载对应音频处理包，口播干声质感明显提升。

### 3.6 音乐自动卡点打标记（基于现有 `media.peaks`）
- 依据：引擎已有 `media.peaks`（每秒 20 桶响度轮廓）与 `Commands.addMarker`。
- 做法：新增纯函数节奏峰值检测器 `BeatMarks.kt`，在选中音频片段的「标记」面板增加「自动卡点打标（轻度 / 标准 / 密集）」，一键在重拍位置生成白色标记刻度，剪卡点视频时顺着刻度分割即可。

---

## 四、分波执行与验收计划

1. 执行第一波（2.1 至 2.5）：修改 `EditorViewModel.kt`、`EditorScreen.kt`、`MediaCache.kt`、`Panels.kt`、`Catalogue.kt`、`ProjectsScreen.kt`，跑通编译与全量单测，在 Redmi 10X 实测播放与拖动流畅度。
2. 执行第二波（3.1 至 3.6）：落地调色面板、绿幕与去黑底、剪掉左右、快捷分屏、人声增强/响度统一、音频自动卡点打标，补齐单测并编译装机验收。
