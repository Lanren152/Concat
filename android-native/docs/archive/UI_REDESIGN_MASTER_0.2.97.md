# Concat 安卓端全量 UI 与交互重构总纲（基线 0.2.97）

编制日期：2026-12-16
基线范围：全量阅读 `D:/rain/concat/android-native/app/src/main/java/app/concat/editor/ui/` 全部 25 个源码文件、`docs/UI_CONSTITUTION.md`（v2.0）、`docs/UI_STYLE.md`、`docs/UI_INVENTORY_0.2.95.md`（0.2.97 口径）、`docs/ISSUE_SCAN_0.2.96.md`、`docs/FLOW_AUDIT_0.2.96.md` 及 8 张真机截图。
文档定位：整个 APP（首页、编辑器、设置、素材选择器、抠像画笔、29 个停靠面板、6 个半高弹层、全部弹窗）的统一重构施工图。与既有扫描文档的关系为向上统筹，保留既有编号（U1/U2、S-01..S-16、F-01..F-17），新增视觉、组件、交互结构问题按维度编号（V/C/L/W/T/A/P）。

---

## 一、八大评估维度全景体检

| 维度 | 核心现状问题 | 关键涉及文件 | 改造优先级 |
| --- | --- | --- | --- |
| 1. 视觉层级与材质 | 四层表面共用 `#161619` 糊成一片；荧光绿 `#CBF53F` 过度扩散抢焦点；多处硬编码色值与裸写 `sp` | `ui/theme/Theme.kt`、`ui/Theme.kt`、`Voiceover.kt`、`ProjectsScreen.kt`、`SettingsScreen.kt` | P0 |
| 2. 设计系统与组件 | 新旧两套主题/按钮/弹层混用；开关与单选胶囊外观同质；图标严重撞车（库里已有 118 个现成图标未启用） | `Components.kt`、`SheetParts.kt`、`ConcatIcons.kt`、`EditorScreen.kt`、`Catalogue.kt` | P0 |
| 3. 容器几何与空间 | 展开态 `ToolPanel` 未撑满 620dp 导致底部露黑洞穿绿线；面板缺固定底栏导致核心 CTA 被截断；6 处半高弹层样式分裂；键盘态播放条未按章程精简 | `Components.kt`、`EditorScreen.kt`、`Sheets.kt`、`Catalogue.kt`、`Captions.kt`、`TalkCut.kt` | P0 |
| 4. 信息架构与触发效率 | 剪口播/字幕/朗读主操作被次级参数和长按钮挤出屏外；有字幕后识别与导入退到 3 级路径；编辑器无法直达设置（F-02）；「更多工具」19 项缺少高频置顶 | `TalkCut.kt`、`Captions.kt`、`Speech.kt`、`EditorScreen.kt`、`ProjectsScreen.kt` | P0 |
| 5. 直接操控与专用页 | 画面时间轴主轨加号走系统选择器（F-08）、静音按钮滚出屏外不可达；素材选择器视频预览拉伸且列表无缩略图；抠像画笔底部文案过厚挤占画布 | `Timeline.kt`、`AccessibleTimeline.kt`、`PreviewOverlay.kt`、`MediaPicker.kt`、`CutoutBrush.kt` | P1 |
| 6. 流程闭环与状态同步 | 除倒放/导出外后台任务无全局进度（U2）；系统返回跳过录音/朗读清理（F-01）；作用域在全部目录/降噪/变换/声音处断裂（F-03..F-06）；撤销后滑条停在旧值（S-04） | `EditorScreen.kt`、`Cutout.kt`、`Panels.kt`、`ClipLook.kt`、`Catalogue.kt`、`Voiceover.kt` | P0 |
| 7. 无障碍与人机工效 | Chip/IconAction/TrackToggle 多处热区仅 32dp–36dp（S-15）；两处裸 Material `Slider` 漏网；面板缺 `TYPE_VIEW_FOCUSED` 与关后焦点归还；局部强调字块与色块读屏不规范 | `Components.kt`、`MediaPicker.kt`、`CutoutBrush.kt`、`Captions.kt`、`AccessibleTimeline.kt` | P1 |
| 8. 性能与渲染流畅度 | 素材选择器缩略图零缓存滚动反复解码（S-11）；项目复制无防重入（S-12）；部分面板状态订阅粒度偏粗 | `MediaPicker.kt`、`ProjectsScreen.kt`、`Timeline.kt`、`EditorScreen.kt` | P2 |

---

## 二、分维度代码级深度诊断与修改方案

### 维度 1：视觉层级与材质体系（编号 V）

#### 1.1 代码实锤问题
- V-01 表面色阶塌陷：`EditorScreen.kt` 中 `Toolbar`、`MoreToolsSheet`、`ListSheet`，`Components.kt` 中 `ToolPanel`，`Captions.kt` 中 `FontPickerDialog`，全部写死 `ConcatColors.launchPanel`（`#161619`）。`ToolPanel` 顶边无高光描边，面板与下方工具栏、上方时间轴几乎融为一体。
- V-02 荧光绿滥用：`Theme.kt` 定义 `accent = #CBF53F`，当前同时承担导出按钮、播放头、底栏激活、滑条填充、全部选中态 Chip 描边与文字、甚至时间轴特效圆点。同屏多处高饱和荧光绿竞争视线，用户分不清哪里是唯一主动作。
- V-03 新旧主题双轨与硬编码：`ui/Theme.kt` 残留老对象 `Palette`，仍被 `SettingsScreen.kt`、`Sheets.kt`、`Catalogue.kt`、`SheetParts.kt`、`TalkCut.kt`、`Speech.kt`、`Captions.kt`、`Voiceover.kt` 大量引用；`Voiceover.kt` 硬编码 `0xFFFF375F` / `0xFFFFD60A` / `0xFF30D158`（`Theme.kt` 已有 `danger` / `meterMid` / `meterLow`）；`ProjectsScreen.kt` 硬编码 `Color(0xFF2A3A10)`；`SettingsScreen.kt`、`Sheets.kt`、`Catalogue.kt`、`TalkCut.kt`、`Speech.kt`、`Captions.kt` 存在大量裸写 `11.sp` / `12.sp` / `13.sp` / `16.sp` / `18.sp`。

#### 1.2 目标修改方案
1. 建立 4 层明确表面深度（统一写入 `ui/theme/Theme.kt` 的 `ConcatColors`）：
   - L0 画布层 `canvas = #000000`：仅用于视频预览底与抠像画布底，保证画面色彩判断零干扰。
   - L1 骨架层 `chrome = #101013`（原 `page`）：顶栏、播放条、时间轴底槽、底部工具栏底色，配 `1dp` 顶/底细线 `line = #14FFFFFF`。
   - L2 停靠面板层 `dockSurface = #1A1A1F`（高阶方案可叠加 `alpha = 0.94f` + 顶部 `1dp` 渐变微亮边 `rimTop = #26FFFFFF`）：用于 `ToolPanel`，视觉上清晰浮于时间轴与工具栏之上。
   - L3 模态弹层层 `sheetSurface = #222228`（顶部 `1dp` 亮边 `rimStrong = #33FFFFFF`）与 `dialogSurface = #26262E`：用于全部 `ModalBottomSheet` 与 `AlertDialog`，拉开模态焦点。
2. 收敛荧光绿 `#CBF53F` 使用权限（全应用铁律）：
   - 仅允许 3 类元素使用 `accent`：每屏唯一主 CTA 实心按钮（导出视频、开始转写、检测停顿、剪掉 N 段、开始生成、开始导出）、时间轴播放头、底栏当前激活图标与当前选中片段外框。
   - 次级选中态（参数 Chip、模式切换、子 Tab、范围选择）统一改用新 Token：`chipSelectedBg = #F2F2F7`（高对比暖白）+ `chipSelectedFg = #121215`（深炭黑），或柔和选中 `chipSoftBg = #2E2E36` + `chipSoftBorder = #80FFFFFF` + `fgHot`。画面噪音立即下降一半以上。
3. 清理 `ui/Theme.kt` 的 `Palette` 与硬编码：
   - 除时间格式化函数保留外，废弃 `Palette` 对象，全部文件迁移到 `ConcatColors` 与 `ConcatType`。
   - 消灭全部裸写色值与裸写 `sp`，补充缺失的字号 Token（如 `ConcatType.sectionTitle` 13sp SemiBold、`ConcatType.micro` 10sp）。

---

### 维度 2：设计系统、基础组件与图标全量收口（编号 C）

#### 2.1 代码实锤问题
- C-01 按钮体系分裂：`TalkCut.kt`、`Speech.kt`、`Captions.kt`、`Sheets.kt`、`SettingsScreen.kt`、`Voiceover.kt`、`CutoutBrush.kt`、`Panels.kt` 直接调用原生 Material3 `Button` / `OutlinedButton` / `TextButton`，圆角、高度、字重、禁用态与 `Components.kt` 的 `AccentButton` / `GhostButton` 完全脱节。
- C-02 开关与单选胶囊视觉同质：`Components.kt` 的 `ToggleChip`（如降噪开关、静音开关、10bit 开关）与 `ChoiceChip` 共享同一套 32dp 暗灰胶囊外观。未开启时用户完全看不出它是开关，以为是未选标签或普通按钮。
- C-03 五套重复 Chip 实现：`ChoiceChip`、`OptionChip`、`ScopeChip`（`Components.kt`）、`PickerTab`（`MediaPicker.kt`）、`StepChip`（`AccessibleTimeline.kt`）各自手写圆角、高度、边框和语义，视觉与读屏口径漂移。
- C-04 图标严重撞车且浪费已有资产：`ConcatIcons.kt` 已内置 118 个矢量图标，但 `EditorScreen.kt` 与 `ProjectsScreen.kt` 大量重复套用同一批图标：
  - `ConcatIcons.Rows` 同时用在 5 个功能：顶栏列表切换、项目底栏「字幕」、首页「新建并做字幕」、字幕句「调这句时间」、转场「转场时长」、画中画「移到画中画 / 放回主轨」。
  - `ConcatIcons.Wand` 同时用在「画面变换」和「出入与循环动画」。
  - `ConcatIcons.Frame`（井号 `#` 造型）用在「画面裁剪」。
  - `ConcatIcons.Volume` 同时用在「片段声音」和「提取音频」。
  - `ConcatIcons.Import` 同时用在「添加素材」和「替换素材」。
  - `ConcatIcons.Maximize`（空心方框）用在播放条「全屏」。
  - `ConcatIcons.Waveform` 同时用在首页「新建并做朗读」和编辑器「降噪」。

#### 2.2 目标修改方案
1. 统一 4 种标准按钮原语（集中在 `Components.kt`，禁止在业务屏裸写 Material3 `Button` / `OutlinedButton`）：
   - `AccentButton`：唯一主 CTA，高 `44dp`（紧凑行 `36dp`），荧光绿底 + 深墨字。
   - `GhostButton`：次级动作，高 `44dp`（紧凑行 `36dp`），`raised` 底 + `1dp` 微亮描边 + 白字。
   - `DangerButton`：危险动作，透明/暗红微底 + `danger` 描边与文字，绝不使用实心荧光绿。
   - `InlineAction`：卡片/行内轻动作，视觉紧凑但保底 `44dp` 垂直热区。
2. 控件语义三分化：
   - 开关控件：新建 `ToggleRow(title, subtitle?, checked, enabled, onToggle)`（带真实 Switch 轨道，对齐 `SettingsScreen` 的 `SettingSwitch`）用于独立总开关（降噪、防抖、静音、10bit、HDR）；紧凑行内必须用胶囊时，给 `ToggleChip` 左侧加微型状态圆点/开关滑轨图标，视觉上与单选 Chip 彻底分开。
   - 单选胶囊：把 `ChoiceChip` / `OptionChip` / `ScopeChip` / `PickerTab` / `StepChip` 收口为统一原语，视觉高 `32dp`、触摸外盒保底 `44dp`（参照现有 `ActionRow` 的做法）。
   - 分段切换器：新增 `SegmentedControl(options, selected, onSelect)`，专门用于面板顶部模式切换（剪口播双模式、字幕整轨三 Tab、效果与滤镜三 Tab、素材选择器 视频/图片 与 网格/列表、抠像画笔 着色/黑底），代替松散的 Chip 排布。
3. 图标零成本全量纠偏映射表（全部直接取自现有 `ConcatIcons.kt`）：

| 功能位置 | 现用图标 | 改为现有 `ConcatIcons` | 收益 |
| --- | --- | --- | --- |
| 底栏「字幕」/ 首页「新建并做字幕」 | `Rows` | `ConcatIcons.Captions` | 专属字幕图标，`Rows` 专留列表时间轴 |
| 首页「新建并做朗读」 | `Waveform` | `ConcatIcons.Mic` | 与编辑器「文字朗读」统一，`Waveform` 专留降噪 |
| 字幕句「调这句时间」/ 转场「转场时长」 | `Rows` | `ConcatIcons.Clock` | 时间语义直觉明确 |
| 片段「画面变换」 | `Wand` | `ConcatIcons.Move` | `Wand` 专留给「出入与循环动画」 |
| 片段「画面裁剪」 | `Frame`（井号） | `ConcatIcons.Fit`（四角裁切框） | 消除井号误解 |
| 片段「变速与曲线」 | `SpeedConstant` | `ConcatIcons.SpeedCurve` | 更符合变速与曲线面板特征 |
| 视频「提取音频」 | `Volume` | `ConcatIcons.Music` | 与「片段声音」彻底区分 |
| 片段「替换素材」 | `Import` | `ConcatIcons.Reset` 或 `Link` | 与「添加素材」区分 |
| 视频/图片「移到画中画 / 放回主轨」 | `Rows` | `ConcatIcons.Fold`（或 `Slot`） | 消除与列表切换撞车 |
| 播放控制条「全屏 / 退出全屏」 | `Maximize` | `ConcatIcons.FullScreen` / `FullScreenExit` | 标准全屏符号，退出态图标切换 |
| 播放控制条 4 个跳转动作 | 纯文字 | `SkipBack` / `StepBack` / `StepForward` / `SkipForward` | 彻底消除调试栏观感 |
| 抠像画笔工具选项 | 纯文字 | 叠加 `ConcatIcons.Brush` / `Eraser` / `Sparkle` | 提升扫视识别速度 |

---

### 维度 3：容器几何、ToolPanel 架构与表面统一（编号 L）

#### 3.1 代码实锤问题
- L-01 展开态黑洞与绿线穿透：`EditorScreen.kt:737-743` 在 `panelExpanded == true` 时给外层 `Box` 设 `Modifier.height(room.coerceAtMost(620.dp))`，但 `Components.kt:525` 的 `ToolPanel` 未加 `fillMaxHeight()` 且内部主体用 `weight(1f, fill = false)`。结果面板高度由内容撑开并顶在 620dp 容器上方，下半截透明区直接漏出底层时间轴和荧光绿播放头竖线（截图 `1000118321.jpg` 实锤）。
- L-02 主操作按钮被截断：`ToolPanel` 无固定底栏槽。`TalkCut.kt:452-456` 的「检测停顿」与 `Captions.kt:721-726` 的「转写」全部塞在滚动区末尾，默认高度下被底部腰斩或挤出屏外（截图 `1000118319.jpg`、`1000118320.jpg` 实锤）。
- L-03 面板头部占比过大：`ToolPanel` 顶部拖动条 + `44dp` 标题行 + 最多 2 行 `scope` 说明 + 内边距，吃掉约 `84dp–96dp` 高度；面板内部第一行常再放一段 `SectionLabel` 重复解释，导致默认 `280dp` 面板的 1/3 高度全在写说明。
- L-04 半高弹层实现分裂：`MoreToolsSheet`、`ListSheet`、`FontPickerDialog` 写了 `containerColor = ConcatColors.launchPanel` 和 `fillMaxHeight(0.72f)`；`ExportSheet`（`Sheets.kt:119`）和 `CatalogueSheet`（`Catalogue.kt:139`）未设 `containerColor`；`CatalogueSheet` 缺右上角 ✓「完成」、缺作用域行、未设 `fillMaxHeight(0.72f)` 且内部混用 `TabRow`。
- L-05 键盘态播放条未按章程收缩：`UI_CONSTITUTION.md` 1.1 规定 `imeVisible == true` 时播放条缩为 `40dp` 精简条（时间码 + 后退 1 秒 + 播放/暂停），超小屏 `< 220dp` 收起为 `0dp`；`EditorScreen.kt:675-685` 实际仍渲染完整 `44dp` 7 槽。
- L-06 底部工具栏总高漂移：`Dimens.toolbar = 72.dp` 再叠加上方语境行约 `20dp`，实占 `92dp`，超出章程 1.1 的 `78dp` 预算，进一步挤压时间轴与停靠面板高度。

#### 3.2 目标修改方案
1. 重构 `ToolPanel` 骨架（`Components.kt`）：
   - 增加参数 `footer: (@Composable () -> Unit)? = null`：固定在滚动主体下方，顶配 `1dp` 分割线 `ConcatColors.line`，内含标准 `12dp` 上下留白，专门承载面板唯一主 CTA（检测停顿、开始转写、剪掉 N 段、开始生成、开始抠像等）。
   - 展开态几何修正：通过 `LocalPanelChrome.current.expanded` 控制，展开态强制 `Modifier.fillMaxHeight()`，主体使用 `Modifier.weight(1f, fill = true)`；标准态限制 `heightIn(min = 280.dp, max = room)` 并 `Alignment.BottomCenter` 紧贴底部工具栏顶边，彻底消除黑洞。
   - 面板头部精简：短作用域（如「当前片段」「本轨」「全片」）收敛为标题右侧小胶囊徽标；长作用域压缩至单行 `maxLines = 1` + `Ellipsis`（完整文本留在 `contentDescription` 供读屏），直接释放 `20dp–28dp` 垂直空间。
   - 面板顶边增加 `1dp` 顶边微亮描边（`RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)`），与下方工具栏边界分明。
2. 抽取全应用唯一的 `ConcatBottomSheet` 容器：
   - 统一封装 `ModalBottomSheet(skipPartiallyExpanded = true, containerColor = ConcatColors.sheetSurface)`、固定头部（标题 + 必填作用域 + 右上角 ✓「完成」）、`fillMaxHeight(0.72f)` 与可选固定 `footer`。
   - 全量替换 `MoreToolsSheet`、`ListSheet`、`ExportSheet`、`CatalogueSheet`、`FontPickerDialog` 共 6 处弹层。
3. 补齐键盘态精简播放条与底栏瘦身：
   - `Transport` 增加 `compact: Boolean` 参数，`imeVisible` 时切 `40dp` 精简条（时间码 + 后退 1 秒 + 播放/暂停），剩余空间不足 `220dp` 时隐藏。
   - `Toolbar` 语境条与工具格整合为总高 `78dp`（顶部 `18dp` 细语境带 + `60dp` 工具格，图标 `22dp` + 间距 `4dp` + 11sp 标签），为时间轴与停靠面板腾出 `14dp` 黄金高度。

---

### 维度 4：信息架构与高频触发路径（编号 W）

#### 4.1 剪口播面板（`TalkCut.kt`）
- 现状问题：
  1. 「按声音剪停顿」三行参数（灵敏度/最短停顿/两边各留）占满屏幕，主按钮「检测停顿」被截断。
  2. 从选中视频片段的「更多 → 剪口播」进入，默认范围仍是「整个主轨」，与入口提示「剪这段口播」冲突（F-07）。
  3. 剪除时先清状态关面板再等异步结果，失败会丢掉全部勾选（F-13）。
- 重构方案：
  1. 顶部模式切换改用 `SegmentedControl`（「按声音剪停顿 / 转写后剪口播」）。
  2. 三行参数默认收进一行可点击摘要胶囊条（如 `标准灵敏度 · 停顿 ≥0.8s · 留边 0.3s  [调整]`），点击展开三行详细参数；主按钮「检测停顿」/「开始转写」固定在 `ToolPanel.footer`，打开面板一眼可点。
  3. Ready 态底部「试听第一处」+「剪掉 N 段」放进 `ToolPanel.footer`，上方 `LazyColumn` 获得最大阅读面积；从片段入口进入时自动将 `whole / soundWhole` 默认设为 `false`（当前片段）。
  4. `cutRanges` 改为回调确认成功后再 `clearAfterCut()` 并 `onDismiss()`，失败留在面板原位提示。

#### 4.2 字幕面板（`Captions.kt`）
- 现状问题：
  1. 空字幕 Setup 页把「导入字幕文件」「导出 SRT」「导出 VTT」三根通栏大按钮堆在「转写」上面，直接把核心按钮「转写」挤出屏外（截图 `1000118320.jpg`）。
  2. 有字幕后想重新转写或导入/导出 SRT，需要 `字幕 → 整轨 → 识别与导入` 三步跳转，且默认先落到样式页（F-10）。
  3. 句子列表未在打开时自动滚动到当前播放头所在句（违背 `UI_CONSTITUTION.md` §5）；每句卡片顶部一行硬塞 `序号 + 时间码 + 时间 + 改 + 重读 + 删` 6 个元素，窄屏拥挤。
  4. 行内「局部强调」读取已保存旧字并立刻写入，与正在编辑的草稿脱节；`CaptionTextPanel` 缺少局部强调和保存并重读（F-11）。
  5. 句子「重读/朗读」按链接类型走 3 套完全不同的界面反馈（F-12）；Review 点「放入」后直接关闭面板，想立刻看句子还要再打开（F-10）。
- 重构方案：
  1. Setup 页重构：把「位置」「大小」两个低频初始项并入一行紧凑选择（或收进折叠「初始样式」）；把导入/导出三根通栏按钮收敛为一行 2 枚紧凑 `GhostButton`（「导入 SRT/VTT」「导出字幕」，点导出弹出 SRT/VTT 二选一）；「开始转写」固定进 `ToolPanel.footer`。
  2. 有字幕顶层头栏优化：左侧保留句子计数，右侧放两枚紧凑入口「识别/导入」（直达识别与导入）与「样式与整理」（进整轨子页，内含样式/整理），把「删除全部字幕」收进「样式与整理」末尾的危险区，避免顶层误触且把识别导入降回 2 步。
  3. 句子列表升级：打开时 `LaunchedEffect` 自动 `scrollToItem(current)`；每句卡片改为上下两层清晰结构（上行：序号 + 时间码 + 状态标；中行：句子正文；底行或展开态：4 个规范间距操作钮，避免挤压时间码）；Review 点「放入」成功后自动切回句子列表而非关掉整个面板。
  4. 统一改字与重读：行内「局部强调」改用当前 `draft` 草稿，随「保存」一并提交；`CaptionTextPanel` 补齐「局部强调」与「保存并重读」；句子重读统一走可观测进度通道（见维度 6 全局任务栏）。

#### 4.3 文字朗读面板（`Speech.kt`）
- 现状问题：
  1. 输入框与「开始」按钮左右硬挤（按钮 `width(80.dp)`），视觉别扭且竖屏输入行变窄（截图 `1000118321.jpg`）。
  2. 选「小米 MiMo」未填 Key 时只写「去设置里填」，编辑器内无设置入口形成死胡同（F-02）。
  3. 面板不在 `CLIP_PANELS`，切换选中片段时标题和 `replaceSound` 跟着漂移，实际目标仍指向原片段（F-17）。
- 重构方案：
  1. 输入框改为全宽 2–4 行圆角输入盒，右下角显示字数统计；「开始生成 / 取消」移入 `ToolPanel.footer` 全宽主按钮。
  2. 音源切换用 `SegmentedControl`，将原本占一行的长说明压成 1 行短副标；缺 MiMo Key 时右侧直接提供「去设置」直达按钮（不关闭工程会话）。
  3. 打开朗读面板时将目标 `textClipId`、标题、模式快照锁定，不随外部选中漂移。

#### 4.4 编辑器常驻骨架与「更多工具」（`EditorScreen.kt`）
- 播放控制条：
  - 将 `开头 / −1 秒 / 播放 / +1 秒 / 结尾` 纯文字按钮改为图标组 `SkipBack / StepBack / PlayPause / StepForward / SkipForward`（保留完整中文 `contentDescription`），左时间码胶囊增加浅底徽标，右全屏切 `FullScreen / FullScreenExit`。
- 底部工具栏与「更多工具（N）」：
  - 保留 0.2.96 收口的固定槽位结构（项目 6 槽、片段 4 核心 + 更多 N，零横滚，严守无障碍红线）。
  - 「更多工具（N）」4 列网格顶部新增「最近常用」1 行（最多 4 格，本地 `SharedPreferences` 记录高频工具，不破坏下方 4 组固定坐标），把变速、画面变换、智能抠像、防抖等高频工具点按成本降到一眼直达。
  - 「画布与项目」弹层补充「应用设置」入口（第 6 行），解决编辑器内无法进设置的断点（F-02）；将「清理未使用素材」改名为「移出素材库记录」，与设置页的「永久清理未使用文件」彻底区分（F-14）。

#### 4.5 首页与设置页（`ProjectsScreen.kt`、`SettingsScreen.kt`）
- 首页 `ProjectsScreen.kt`：
  - 快捷入口行评估扩为 3 等分紧凑卡：「剪口播」「做字幕」「做朗读」（匹配当前口播核心定位，图标分别为 `Razor`、`Captions`、`Mic`），或保持 2 卡但修复图标。
  - 项目卡片右上角「更多」按钮加 `Color.Black.copy(alpha = 0.45f)` 圆形底托并放大热区至 `44dp`，防止浅色封面下白色三点消失；卡片封面加 `1dp` 极细边框。
  - 复制工程加防重入锁与加载提示，失败兜底英文 `The copy did not work.` 改为中文，修复重命名异常分支漏 `close()`（S-12）。
- 设置页 `SettingsScreen.kt`：
  - 全面迁移到 `ConcatColors` / `ConcatType` / `GhostButton` / `AccentButton`，为全部 `AlertDialog` 补齐 `containerColor = ConcatColors.dialogSurface`。
  - 路由解耦：允许从编辑器以覆盖页形式打开设置页，返回直接回到原编辑器会话（不触发 `session++`、不丢草稿，彻底解决 F-02）。
  - 模型下载行增加「取消下载」按钮，且 `ModelStore` 下载失败在面板内也能触发就地提示（U2）。

---

### 维度 5：直接操控与专用页体验（编号 T）

#### 5.1 画面时间轴（`Timeline.kt`）与主轨左扩（U1）
- T-01 统一主轨添加入口：`EditorScreen.kt:717` 将 `onAddMedia = ::addMedia` 改为 `addToMain`（走自建 `MediaPicker`），删除废弃的 `pickVisual` / `pickOverlay` 启动器（F-08）。
- T-02 主轨静音与封面可达性：当时间轴向右滚动、`x(0.0)` 移出屏幕左侧后，在主轨最左侧绘制一个轻量吸边静音切换钮（约 `32dp` 半透圆底），不用拉回 0 秒就能开关原声；同时把 `onMuteTrack` 与列表时间轴统一为 `model::setTrackMuted`。
- T-03 片段视觉细节：画中画与音频片段补齐静音/变速小徽标；音频片段名称加微暗底条提升波形上的文字可读性。
- T-04 主轨向左扩长规则（U1，待拍板）：
  - 代码现状：主轨左拉把手固定 `clip.start`、右端向右顺延，吸附算的是右端，手指底下的左端无反馈；且「位置与时长」面板的「开头+」名实不符。
  - 需在以下方案中拍板后同步改 `MainTrim.kt`、`Timeline.kt`、`ClipTimingPanel`：
    - 方案 A：真移动左边缘（重定与前段的挤推/联动规则）。
    - 方案 B：保留起点固定顺延，但左把手/面板改文案与视觉指示为「前拓素材（右端顺延）」，对齐用户预期。
    - 方案 C：仅 `sourceStart > 0` 允许左扩并移动起点，首段余量为 0 时左把手置灰提示。

#### 5.2 列表时间轴与位置时长面板（`AccessibleTimeline.kt`）
- T-05 `TrackToggle` 高度由 `36dp` 升至 `44dp`（与其注释一致）；`StepChip` 读屏补主语 `"步长 ${option} 秒"`。
- T-06 `ClipTimingPanel` 的「上轨/下轨」与「换前一个/换后一个」图标去重，裁剪按钮统一图标与文字直觉。

#### 5.3 素材选择器（`MediaPicker.kt`）
- T-07 修复视频全屏预览拉伸：`VideoPreview` 的 `TextureView` 读取 `media.videoWidth / videoHeight` 后按真实宽高比居中适配，禁止直接 `fillMaxSize()` 硬拉变形。
- T-08 预览进度条替换：将裸 Material `Slider`（`MediaPicker.kt:612`）替换为 `ValueSlider`。
- T-09 列表模式补缩略图：每行左侧加 `48dp×48dp` 圆角缩略图；顶部增加轻量文件名搜索栏；打开 `MediaPicker` 时调用 `model.pause()` 防止底下继续出声（F-08）。
- T-10 画中画导入补齐进度与参数：`importOverlay` 接收并采用 `insertAt` 与 `original`，复用主导入的压缩与进度框（F-08、S-06）。

#### 5.4 抠像画笔修正（`CutoutBrush.kt`）
- T-11 顶栏与按钮标准化：顶栏改为标准「← 返回 + 画笔修正 + 撤销/清除 + ✓ 完成」；笔刷直径裸 `Slider`（`CutoutBrush.kt:349`）换为 `ValueSlider`。
- T-12 释放画布面积：将底部两排 Chip + 3 行长说明压缩为：画布右上角浮动「着色/黑底」+「复位视图」小胶囊；底部仅保留 1 行 4 格图标+短名工具栏（`智能选 / 精确选 / 智能擦 / 精确擦`）+ 条件显示的笔刷 `ValueSlider`；3 行教程收纳进顶栏「?」提示弹窗，画布可视面积提升约 25%。
- T-13 修复生命周期断点：将 `startSeedRead` 与 `readCutoutRegions` 回调迁移到 `CutoutViewModel`，关闭对话框不取消任务也不丢回调；轮询超 120s 明确报超时失败而非误报「已框出区域」（U2）。

#### 5.5 录音配音（`Voiceover.kt`）
- T-14 接入 `ConcatColors` 与标准按钮；录音中增加「暂停/继续」与停录后「试听再放入」环节，录音中点击关闭或返回时弹二次确认防止整段录音静默丢失（S-10）。

---

### 维度 6：流程闭环、后台任务与状态架构（编号 F / U / S）

#### 6.1 统一后台任务栏（解决 U2 + F-12 + F-15）
- 现状：仅「倒放」在顶栏下有常驻进度条（`EditorScreen.kt:589-617`）；降噪、抠像、画笔跟踪、字幕转写、剪口播、文字朗读、模型下载、无通知权限的导出在关面板后全部变成黑盒。
- 改法：
  1. 在 `EditorViewModel` 汇总一个轻量的 `activeTasks: StateFlow<List<BackgroundTask>>`（包含任务 id、名称、阶段文案、进度 `Float?`、是否可取消、点击直达目标面板）。
  2. 编辑器顶栏下方原倒放横条位置升级为统一的 `BackgroundTaskStrip`：单任务直接显示横条（名称 + 进度条 + 百分比 + 取消 + 点击回面板），多任务显示当前主任务 +「共 N 项」可展开小条；任务完成或失败统一经 `say()` 同时触发读屏播报与可选浮窗，并在抠像完成时由 ViewModel 直接触发 `refreshPreview()`（不再依赖面板内的 `LaunchedEffect`）。
  3. 抠像批量队列（`Cutout.kt:252` 的 `queue`）提升至 `CutoutViewModel`，关面板、切片段不丢队列。

#### 6.2 系统返回键统一出口（解决 F-01）
- 在 `EditorScreen.kt` 登记当前面板的 `activePanelClose: () -> Unit`（或将清理迁入 `DisposableEffect` 随 `panel` 变化自动解绑），根 `BackHandler` 关闭面板时一律走同一套清理逻辑，杜绝按返回键录音不停、后台朗读完成误关其他面板的隐患。

#### 6.3 作用域语义全量收口（解决 F-03、F-04、F-05、F-06、F-09）
- `CatalogueSheet` 接收并展示当前 `ApplyScope`，点击应用时透传范围；从停靠面板点「全部」不再丢失范围（F-03）。
- 降噪面板 `DenoisePanel` 按精确范围读写图层，被全片降噪覆盖时在当前片段态明确提示「已由全片降噪覆盖」，禁止窄范围误删全片图层（F-04）。
- 画面变换 `TransformPanel` 的 `scope` 状态提升到 `EditorScreen`，预览区拖拽提交时一并带上当前 `scope`（或非当前范围时锁定预览拖拽并提示）（F-05）。
- 片段声音 `ClipAudioPanel` 静音开关文案与状态随 `scope` 动态切换（「静音此片段 / 静音本轨全部片段 / 静音全片所有声音」）（F-06）。
- 属性关键帧 `KeyframePanel` 在播放头处于片段外时禁用打点按钮并提示「请把播放位置移到片段内再打点」（F-09）。

#### 6.4 撤销状态同步与错误中文化（解决 S-01、S-03、S-04、S-07、S-08、F-16）
- 面板状态派生：将 `SpeedPanel`、`ClipAudioPanel`、`DenoisePanel`、`CropPanel`、`AnimationPanel`、`LinkCard` 的 `remember(clip.id)` 键扩展为随文档实际字段值更新（例如 `remember(clip.id, clip.volume)` 等），确保撤销/重做后控件立刻反映真实数值（S-04）。
- 错误文案集中映射：在 `api/` 层增加 `friendlyError(Throwable)` 统一将引擎英文异常（`Overlap`、IO、解码、网络超时等）映射为中文人话（S-01）。
- 静默失败补齐：字幕 SRT/VTT 导入导出补成功/失败提示（S-03）；跳转时间、画布背景色值（接入 `Presets.normalizeHex`）、文字空内容提交全部给出就地校验错误，禁止静默关框（S-07、S-08）。
- 放入选中态统一规则：单文件主轨导入、朗读音频生成与内置素材/贴纸保持一致，自动选中新片段（批量导入选中最后一段），方便用户立刻微调（F-16）。

---

### 维度 7：无障碍与人机工效门禁（编号 A）

1. 44dp 触摸热区全量补齐（S-15）：
   - `ChoiceChip` / `OptionChip` / `ScopeChip` / `ToggleChip` / `StepChip` 外盒统一 `heightIn(min = 44.dp)`（视觉胶囊保持 `32dp` 居中，零增加视觉臃肿）。
   - 顶栏撤销/还原/列表切换、播放条全屏、项目卡「更多」、`ToolPanel` 返回/展开/完成/取消、列表时间轴 `TrackToggle` 热区统一 ≥ `40dp–44dp`。
2. 焦点闭环补齐（对应 `UI_CONSTITUTION.md` P0-3）：
   - `ToolPanel` 打开时除 Compose `FocusRequester` 外，通过 `LocalView.current.sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_FOCUSED)` 确保 TalkBack 可靠落焦到面板标题。
   - `EditorScreen` 记录触发面板/弹层的控件 key，关闭面板/弹层时将焦点归还触发按钮。
3. 读屏细节纠偏：
   - `Captions.kt` 色块（`CaptionStyleEditor` 与 `CaptionRunDialog`）改用标准 `stateDescription = "已选"`，停止手动拼接字符串；`CaptionRunDialog` 逐字格补 `contentDescription = "第 ${index + 1} 个字，$ch"` 与 `stateDescription`。
   - 消灭仅存的 2 处裸 Material `Slider`（`MediaPicker.kt:612`、`CutoutBrush.kt:349`），全应用 100% 走 `ValueSlider`。
   - 列表时间轴与 `UI_CONSTITUTION.md` 第八节 10 条门禁在每个 Phase 结束时逐条核验。

---

### 维度 8：性能与渲染流畅度（编号 P）

1. `MediaPicker.kt` 缩略图缓存（S-11）：引入应用级或 ViewModel 级 `LruCache<String, Bitmap>`（按可用内存 1/8 封顶，约 24–32MB），配合 `rememberThumb` 先命中内存再落盘解码，消除列表/网格往返滚动掉帧。
2. 面板与时间轴重组隔离：`EditorScreen.kt` 将 `ui.position` 仅传递给需要帧级刷新的组件（`Transport`、`PreviewOverlay`、`KeyframePanel`），避免播放时每秒多次触发 `Toolbar` 和无关停靠面板的无效重组。
3. `TalkCut.kt` 与 `Captions.kt` 长列表稳定 Key：核查全部 `LazyColumn` 使用稳定业务 id 作 key，避免编辑或勾选单条时整表闪烁。

---

## 三、分阶段施工路线图与验收门禁

### Phase 0：决策拍板（改代码前一次性定调）
需确认 4 项关键决策（见文末第四节），锁定后同步更新 `UI_CONSTITUTION.md` 与 `UI_STYLE.md`，防止规范与代码再次漂移。

### Phase 1：视觉底座 + 容器架构 + 图标收口（最高投入产出比）
- 改动文件：`ui/theme/Theme.kt`、`ui/Theme.kt`、`ui/components/Components.kt`、`ui/editor/SheetParts.kt`、`EditorScreen.kt`（容器/顶底栏/播放条/图标映射）。
- 交付结果：
  1. 4 层表面色阶落地，荧光绿收敛至 3 类核心元素。
  2. `ToolPanel` 支持固定 `footer`、展开态 `fillMaxHeight()` 彻底消除黑洞、头部瘦身、44dp 热区与焦点闭环补齐。
  3. `ConcatBottomSheet` 统一 6 处弹层（`MoreTools` / `List` / `Export` / `Catalogue` / `FontPicker`）。
  4. 12 处图标撞车全部替换为 `ConcatIcons` 现成图标；播放条图标化 + 键盘态 40dp 精简条。
- 门禁：Kotlin 编译通过 + 现有单测全过 + 真机截图验证无黑洞、无按钮截断、表面层级分明。

### Phase 2：全局任务栏 + 核心流程止血
- 改动文件：`EditorScreen.kt`、`EditorViewModel.kt`、`Cutout.kt`、`CutoutBrush.kt`、`Panels.kt`、`ClipLook.kt`、`Catalogue.kt`、`Voiceover.kt`、`MainActivity.kt`。
- 交付结果：
  1. 顶栏下统一 `BackgroundTaskStrip` 上线，抠像队列提升至 ViewModel（U2、F-15）。
  2. 系统返回键统一走面板清理（F-01）；编辑器内可直达设置不销毁会话（F-02）。
  3. 作用域在目录/降噪/变换/声音/关键帧处全部对齐（F-03..F-06、F-09）；撤销状态同步（S-04）；引擎异常中文映射（S-01）。
- 门禁：补齐相关单测 + 真机验证退面板任务进度、返回键停录音、撤销同步。

### Phase 3：高频口播三巨头 + 更多工具重构
- 改动文件：`TalkCut.kt`、`Captions.kt`、`Speech.kt`、`EditorScreen.kt`（MoreTools 最近常用）。
- 交付结果：
  1. 剪口播参数折叠摘要 + Footer 主按钮 + 片段入口默认「当前片段」+ 异步成功再关面板。
  2. 字幕 Setup 按钮瘦身 + Footer 主按钮 + 顶层直达识别/导入 + 列表自动定位当前句 + 改字与局部强调对齐。
  3. 文字朗读通栏输入 + Footer 主按钮 + 缺 Key 直达 + 目标锁定。
  4. 「更多工具」顶部新增「最近常用」4 格。
- 门禁：走通完整口播工作流（导入 → 剪口播 → 降噪 → 识别字幕 → 改字/样式 → 朗读 → 导出），每步核心操作 ≤ 2 步直达且无截断。

### Phase 4：全量外围页与专项打磨
- 改动文件：`ProjectsScreen.kt`、`SettingsScreen.kt`、`MediaPicker.kt`、`Timeline.kt`、`AccessibleTimeline.kt`、`CutoutBrush.kt`、`Voiceover.kt`、`MainTrim.kt`（按 U1 决策）。
- 交付结果：
  1. 首页卡片与快捷入口升级、设置页全面迁移新视觉体系。
  2. `MediaPicker` 缩略图 `LruCache`、修复视频拉伸、列表缩略图、搜索栏、画中画导入统一进度与压缩。
  3. `Timeline.kt` 主轨加号统一 `MediaPicker`、吸边静音、U1 主轨左扩落地。
  4. `CutoutBrush` 画布面积释放 + `ValueSlider` 替换；`Voiceover` 暂停试听与防误丢确认。
- 门禁：`UI_CONSTITUTION.md` 第八节 10 条审核清单全绿 + 真机（小米 14 + 备用机）与 TalkBack 全链路回归验收。

---

## 四、改代码前需要拍板的 4 个关键决策

1. 视觉材质方向
   - 选项 A：深黑高对比专业工具风（纯黑画布 + 4 档冷静深灰 + 1dp 细亮边 + 荧光绿收敛），最省 GPU、兼容所有安卓机型与备用机零掉帧。
   - 选项 B：微透玻璃层次风（在 L2 停靠面板与 L3 半高弹层引入半透明深色玻璃 + 顶部高光渐变边，高版本安卓开轻微背景模糊，低版本/备用机自动降级为纯色高透层）。
2. 次级选中态配色
   - 推荐：高对比「暖白底 `#F2F2F7` + 深炭字 `#121215`」（干净利落，彻底把荧光绿让给唯一 CTA 与播放头）。
   - 备选：保留暗底 + 亮灰/柔和绿描边（变化温和但层次对比弱于推荐项）。
3. 主轨向左扩长规则（U1）
   - 选项 A：真移动左边缘（需重定前段联动与引擎命令）。
   - 选项 B：保留当前起点固定顺延，改视觉提示与面板文案为「前拓素材（右端顺延）」。
   - 选项 C：仅 `sourceStart > 0` 允许左拉移动起点，首段余量为 0 时左把手置灰。
4. 首页快捷入口布局
   - 选项 A：扩为 3 个并排紧凑卡「新建并剪口播」「新建并做字幕」「新建并做朗读」（贴合高频口播链路）。
   - 选项 B：保持 2 个卡片「新建并做字幕」「新建并做朗读」，仅修正图标与质感。
