# Concat 剪辑（Android）全量 UI 与交互重构方案（基于 0.2.97 源码审计）

日期：2026-12-16
审计基线：`D:/rain/concat/android-native`（0.2.97 工作树，全量通读 `ui/` 全部 23 个源码文件、`docs/UI_CONSTITUTION.md` v2.0、`docs/UI_STYLE.md`、`docs/ISSUE_SCAN_0.2.96.md`、`docs/FLOW_AUDIT_0.2.96.md`、`docs/UI_INVENTORY_0.2.95.md` 与 8 张真机截图）。
文档定位：全应用从顶层设计系统到逐屏交互逻辑的统一改造施工图。本轮仅完成审计与方案定稿，尚未修改业务代码。

---

## 一、七维全景评估总览

对整个应用（3 个全屏页 + 2 个覆盖式全屏页 + 编辑器五段骨架 + 6 处半高弹层 + 29 个停靠面板）从 7 个维度逐项审计，现状评分与核心问题如下：

| 维度 | 现状评分 | 核心症状 | 源码根因（事实） | 改造优先级 |
| --- | --- | --- | --- | --- |
| 1. 视觉体系与层级 | 2.5 / 5 | 表面糊成一片、荧光绿满屏抢焦点、控件风格分裂 | 四类容器共用 `ConcatColors.launchPanel`（`#161619`）；新旧主题双轨（`ui/theme/Theme.kt` 与 `ui/Theme.kt` 的 `Palette`）；多文件混用原生 M3 `Button`/`OutlinedButton` 与硬编码字号色值 | P0 |
| 2. 容器几何与空间布局 | 2.0 / 5 | 长面板展开后下方露纯黑死区、绿线穿透；高频主按钮被截断 | `EditorScreen.kt` 展开态定高 `620.dp`，但 `ToolPanel` 无 `fillMaxHeight()` 且内部 `weight(1f, fill=false)` 顶对齐；`ToolPanel` 缺少固定底栏槽（`footer`） | P0 |
| 3. 图标系统与基础控件 | 2.5 / 5 | 图标大量撞车；开关长成普通标签；存在裸滑块 | `ConcatIcons.kt` 已有 118 枚现成图标，但 `EditorScreen.kt` 把 `Rows` 复用到 5 个不同功能、`Wand` 复用 2 处；`ToggleChip` 视觉与 `ChoiceChip` 完全雷同；`CutoutBrush`/`MediaPicker` 残留裸 `Slider` | P0 |
| 4. 信息架构与易触发度 | 3.0 / 5 | 剪口播/字幕首屏全是参数表单；编辑器无设置入口；字体弹层 72% 高度仅显 1 行 | 字幕识别导入藏在「整轨」二级页且默认落样式页；`Export`/`Import SRT/VTT` 三个通栏按钮挤掉「转写」；`EditorScreen` 无设置跳转，云端缺 Key 成死路（F-02） | P0 |
| 5. 操作逻辑与状态闭环 | 2.5 / 5 | 关面板后后台任务变黑盒；系统返回键绕过清理；范围透传断裂 | 除倒放/导出外 8 类任务无全局进度（U2）；`BackHandler` 直接 `panel=null` 跳过录音/朗读清理（F-01）；「全部」丢 `scope`（F-03）；撤销后 6 个面板滑条留旧值（S-04） | P0 |
| 6. 时间轴与预览直操 | 3.5 / 5 | 播放条像调试工具；主轨左扩手感别扭；双入口选择器分裂 | 播放条「开头/-1秒/+1秒/结尾」纯文字硬排；主轨左把手顺延右移（U1）；画面时间轴「+」调系统选择器而底栏调自建 `MediaPicker`（F-08）；画中画丢 `insertAt`/`original` | P1 |
| 7. 无障碍与触摸热区 | 3.5 / 5 | 读屏架构底子扎实，但多处点击区小于 44dp、部分语义手拼 | `ChoiceChip`/`OptionChip`/`ToggleChip` 仅 32dp，`IconAction` 顶栏与面板按钮多为 36dp（S-15）；色块在 `Captions.kt` 手拼「已选」而非 `stateDescription`；键盘态播放条未按章程缩至 40dp | P1 |

---

## 二、七个维度的逐项代码级诊断与重构标准

### 维度 1：视觉架构与 Design System 收口

#### 现状问题（代码事实）
1. 表面高度无区分：`ToolPanel`（`Components.kt:530`）、`MoreToolsSheet`（`EditorScreen.kt:1164`）、`ListSheet`（`EditorScreen.kt:1209`）、`FontPickerDialog`（`Captions.kt:1330`）、`Toolbar`（`EditorScreen.kt:1244`）全部使用 `ConcatColors.launchPanel`（`#161619`）。`ExportSheet`（`Sheets.kt:115`）与 `CatalogueSheet`（`Catalogue.kt:141`）未指定 `containerColor`，回落到 M3 默认表面色，与前四者色差割裂。
2. 主题与样式双轨：旧桥接对象 `ui/Theme.kt`（`Palette`）仍被 `SettingsScreen.kt`、`TalkCut.kt`、`Speech.kt`、`Captions.kt`、`Catalogue.kt`、`Sheets.kt`、`SheetParts.kt`、`Voiceover.kt` 大量调用；上述文件同时硬编码 `11.sp`/`12.sp`/`13.sp`/`14.sp`/`16.sp` 与 `Color(0xFFFF375F)`/`Color(0xFF2A3A10)` 等裸色值，违背 `UI_STYLE.md` 第六节。
3. 荧光绿过度泛滥：`#CBF53F` 同时承担导出按钮、播放头、时间轴选框、滑条轨道、全部选中芯片描边与文字、底栏高亮、下载进度条，视觉重心分散。

#### 改造方案
1. 建立 4 层暗色表面色阶（写入 `ui/theme/Theme.kt`，彻底废弃 `ui/Theme.kt` 的 `Palette`）：

| 层级 | Token 名 | 目标色值 | 边框 / 分隔 | 适用组件 |
| --- | --- | --- | --- | --- |
| L0 画布层 | `canvas` | `#000000` | 无 | 预览黑底、全屏画笔底 |
| L1 页面与轨道底座 | `page` / `chrome` | `#0D0D10` / `#131317` | 顶底栏 `1.dp` `lineSubtle`（`#14FFFFFF`） | 首页底、设置底、顶栏、播放条、时间轴底、底栏 |
| L2 停靠面板层 | `dockSurface` | `#1B1B20`（可选微透方案 `#EB1B1B20` + 顶部 `1.dp` `#26FFFFFF` 高光边） | 顶圆角 `20.dp` + 顶部 `1.dp` 亮边 | 全部 29 个 `ToolPanel` |
| L3 模态弹层与弹窗 | `sheetSurface` / `dialogSurface` | `#222228` / `#282830` | 顶圆角 `22.dp` + 顶部 `1.dp` `#2EFFFFFF` 亮边 | 6 处 `ModalBottomSheet`、所有 `AlertDialog` |
| 控件浮起面 | `control` / `controlHover` | `#2A2A32` / `#353540` | 未选描边 `#1AFFFFFF` | Chip、卡片、GhostButton、输入框底 |

2. 收敛荧光绿（`accent = #CBF53F`）使用边界：
   - 仅保留 3 类高权重信号：主行动按钮（`AccentButton`）、播放头与时间轴选中外框、当前激活的底栏/开关指示。
   - 次级单选激活态（`OptionChip`、`ChoiceChip`、`ScopeChip`、`StepChip`、模式切换）：改为高对比度「亮白柔底 `#F2F2F7` + 深炭黑字 `#111114`」或「亮灰底 `#383842` + 纯白粗字 + `#55FFFFFF` 描边」。视觉立刻分清「选中的参数」与「要触发的主动作」。
3. 彻底清零裸色值与裸字号：
   - `Voiceover.kt` 的录音红、电平三色改读 `ConcatColors.danger / meterLow / meterMid / meterHigh`。
   - `ProjectsScreen.kt` 的新建卡渐变改用主题 Token `accentGlow`。
   - 所有 `fontSize = 11.sp..18.sp` 统一收口到 `ConcatType`（`display / title / heading / body / label / caption / badge / timecode`）。

---

### 维度 2：容器几何与空间布局修复

#### 现状问题（代码事实）
1. 展开态下方黑洞与播放头穿透：`EditorScreen.kt:737-741` 在 `panelExpanded == true` 时给外层 `Box` 设 `Modifier.height(room.coerceAtMost(620.dp))`，但 `ToolPanel`（`Components.kt:527`）未设 `fillMaxHeight()`，主体 `Column` 用 `Modifier.weight(1f, fill = false)` 且默认顶部对齐。内容不足 620dp 时（如文字朗读展开态），面板停在上半截，下半截露出时间轴和绿色播放头竖线。
2. 高频主操作被截断：`ToolPanel` 只有 `header + scope + scrollable body`，没有底部固定操作区。`TalkCut.kt:457` 的「检测停顿」和 `Captions.kt:719` 的「转写」写在 `verticalScroll` 底部，默认高度下被截断。
3. 头部垂直空间浪费：`ToolPanel` 顶部拖动条（10dp）+ 标题行（44dp）+ 作用域行（20–34dp）+ 面板内首行提示语（24–36dp），合计吃掉近 110dp，标准态只剩约 170dp 给正文。
4. 半高弹层口径不统一：`MoreToolsSheet`/`ListSheet`/`ExportSheet`/`FontPickerDialog` 写死 `fillMaxHeight(0.72f)`，其中 `FontPickerDialog` 把 37 款字体塞进 `OptionRow` 折叠成 1 行 +「更多 34」，导致 72% 屏高弹层下方空出 80% 死黑；`CatalogueSheet` 缺右上角 `✓ 完成`、缺作用域行，内部仍写死 `heightIn(max = 440.dp / 480.dp)`。
5. 键盘弹出态与章程不一致：`UI_CONSTITUTION.md` 1.1 规定键盘弹起时播放条缩为 40dp 精简条（时间码 + 后退 1 秒 + 播放/暂停），`EditorScreen.kt:671` 实际仍渲染完整 44dp 7 槽。

#### 改造方案
1. 升级 `ToolPanel` 为四段式容器（`Components.kt`）：
   - 新增参数 `expanded: Boolean`（从 `LocalPanelChrome` 读取）与 `footer: (@Composable () -> Unit)? = null`。
   - 展开态时外层容器施加 `Modifier.fillMaxHeight()`，主体使用 `Modifier.weight(1f)`，`footer` 固定贴底（顶部加 `1.dp` `ConcatColors.line` 分隔线 + `12.dp` 内边距），彻底消灭面板下方黑洞与绿线穿透。
   - 标准态面板底边直接贴齐 `Toolbar`，不留悬空缝隙；最小高度遵循章程 `280.dp`（空间不足时压缩预览区，预览保底 `120.dp`）。
2. 精简 `ToolPanel` 头部：
   - 保留完整读屏作用域语义（`作用于：……`），视觉上将短作用域（如「当前片段」「本轨」「全片」「项目与画布」）改为标题右侧微型标签或紧凑单行 `11.sp` 次级副标题，把垂直占用从 110dp 压到 68dp 左右，多释放 ~40dp 给核心控件。
3. 统一 6 处 `ModalBottomSheet` 公共外壳（新增 `ConcatSheet` 封装）：
   - 统一 `containerColor = ConcatColors.sheetSurface`、顶部 `1.dp` 亮边、固定头部（标题 `heading()` + 作用域行 + 右上角 44dp `✓ 完成`）、`skipPartiallyExpanded = true`、底部 `navigationBarsPadding()`。
   - `FontPickerDialog` 改用 2 列或单列 `LazyColumn` 直接展示全部字体（配实时搜索框 + 当前已选置顶），废除在 72% 弹层内再用 `OptionRow` 折叠 34 项的反直觉设计。
4. 补齐键盘态 40dp 精简 `Transport`：
   - `imeVisible == true` 时，`Transport` 自动切换为 40dp 精简条（时间码 + 后退 1 秒 + 播放/暂停），小屏剩余 `< 220.dp` 时隐藏。

---

### 维度 3：图标系统与基础控件契约统一

#### 现状问题（代码事实）
1. 图标严重撞车，但现成资产闲置：`ConcatIcons.kt` 已内置 118 枚桌面端矢量图标，但 `EditorScreen.kt` 和 `ProjectsScreen.kt` 长期错配复用：

| 功能位置 | 当前错用图标 | 已有现成图标（`ConcatIcons.kt`） | 改动成本 |
| --- | --- | --- | --- |
| 底栏「字幕」/ 首页「新建并做字幕」 | `ConcatIcons.Rows` | `ConcatIcons.Captions`（已存在，L110） | 0 成本直接替换 |
| 字幕句「调这句时间」/ 转场「转场时长」 | `ConcatIcons.Rows` | `ConcatIcons.Clock`（已存在，L106） | 0 成本直接替换 |
| 「位置与时长」 | `ConcatIcons.Magnet` | `ConcatIcons.TrimFollow` 或 `ConcatIcons.Clock` | 0 成本直接替换 |
| 「画面变换」 | `ConcatIcons.Wand` | `ConcatIcons.Move`（已存在，L57） | 0 成本直接替换 |
| 「出入与循环动画」 | `ConcatIcons.Wand` | `ConcatIcons.Sparkle` / `ConcatIcons.BendSmooth` | 0 成本直接替换 |
| 「变速与曲线」 | `ConcatIcons.SpeedConstant` | `ConcatIcons.SpeedCurve`（已存在，L44） | 0 成本直接替换 |
| 「移到画中画 / 放回主轨」 | `ConcatIcons.Rows` | `ConcatIcons.Slot` 或 `ConcatIcons.Fold` | 0 成本直接替换 |
| 「提取音频」 | `ConcatIcons.Volume`（与片段声音重） | `ConcatIcons.Music`（已存在，L79） | 0 成本直接替换 |
| 「替换素材」 | `ConcatIcons.Import`（与添加素材重） | `ConcatIcons.Reset` 或 `ConcatIcons.Swap`（需补 1 枚） | 极低 |
| 播放条「全屏 / 退出全屏」 | `ConcatIcons.Maximize`（空心方框） | `ConcatIcons.FullScreen` / `ConcatIcons.FullScreenExit`（已存在，L90-91） | 0 成本直接替换 |
| 播放条「开头 / 结尾 / 步进」 | 纯文字 | `ConcatIcons.SkipBack` / `SkipForward` / `StepBack` / `StepForward`（已存在，L111-116） | 0 成本直接替换 |
| 「画面裁剪」 | `ConcatIcons.Frame`（井号 `#` 外观） | 建议新增标准裁切角标 `Crop`（1 枚矢量路径） | 极低 |

2. 控件语义与形态混乱：
   - `ToggleChip`（`Components.kt:464`）做成与 `ChoiceChip` 完全一样的胶囊，降噪开关看起来像一个未选中的普通标签。
   - 业务面板大量混用原生 Material 3 `Button`、`OutlinedButton`、`TextButton`（如 `TalkCut.kt`、`Speech.kt`、`Captions.kt`、`Sheets.kt`、`SettingsScreen.kt`、`CutoutBrush.kt`），与 `Components.kt` 里的 `AccentButton`/`GhostButton`/`ActionRow` 风格割裂。
   - 两处违规使用裸 Material `Slider`：`CutoutBrush.kt:357`（笔刷直径）、`MediaPicker.kt:599`（视频预览进度）。
   - `CropPanel`（`ClipLook.kt:77`）头部操作使用裸词「重置」，违背 `UI_CONSTITUTION.md` 4.2（应为「重置裁剪」）。

#### 改造方案
1. 拆分四类标准交互控件（全量收敛到 `Components.kt`）：
   - 开关行 `ConcatSwitchRow` / 紧凑开关 `ConcatSwitch`：用于降噪总开关、防抖、静音此片段、10 位色深、HDR 输出、原画导入、设置页 3 项开关。视觉必须具备标准滑块轨道 + 圆钮形态，读屏保持 `Role.Switch` + `已开启 / 已关闭`。
   - 分段切换器 `SegmentedControl`：用于 2–3 项高权重模式切换（剪口播「按声音 / 转写」、字幕整轨三 tab、效果「特效 / 滤镜 / 已加」、作用范围「当前 / 本轨 / 全片」、素材选择器「视频 / 图片」与「网格 / 列表」）。视觉为一体化深槽底 + 滑块高亮块，与普通参数芯片拉开层级。
   - 主/次/危险按钮体系：彻底淘汰面板内裸 `Button`/`OutlinedButton`，统一用 `AccentButton`（单主操作）、`GhostButton`（次操作）、`DangerGhostButton`（危险操作）。
   - 补全 `ValueSlider` 覆盖：`CutoutBrush` 笔刷直径改用 `ValueSlider`；`MediaPicker` 视频预览进度改用带语义 `stateDescription` 的进度滑条。

---

### 维度 4：信息架构与高频功能易触发度优化

#### 现状问题（代码事实）
1. 剪口播首屏效率低：打开面板后，说明文字 + 灵敏度 + 最短停顿 + 两边各留占据全部可视高度，主按钮「检测停顿」被裁切；从选中主轨视频进入时，范围仍默认「整个主轨」（F-07），与入口提示「剪这段口播」相反。
2. 字幕面板路径深且重操作被挤出：
   - 空轨态：导入 SRT/VTT + 导出 SRT + 导出 VTT 三个通栏大按钮把「转写」顶出屏幕（且空轨时两个导出按钮根本是禁用态，白占 100dp 高度）。
   - 有字幕态：想重新识别或导入/导出必须点「字幕 → 整轨（默认落样式页）→ 识别与导入」，三步才能到（F-10）；「删除全部字幕」却留在顶层列表头，与整轨操作割裂。
   - Review「放入」直接关闭面板，用户想接着微调刚生成的句子得重开面板（F-10）。
3. 文字朗读排版拥挤：`OutlinedTextField` 与 80dp 宽的「开始」按钮硬挤在同一行，输入长文案时视觉局促；选「小米 MiMo」缺 Key 时提示「去设置里填」，但编辑器里没有设置入口，退出重进还会丢失已填文字（F-02）。
4. 首页快捷入口漏掉王牌功能：`EditorScreen.kt:238` 已支持 `startTool = "talkcut"`，但 `ProjectsScreen.kt:311` 仅放了「新建并做字幕」「新建并做朗读」两张快捷卡，漏了口播最高频的「新建并剪口播」。
5. 「更多工具（19）」寻找成本高：视频片段有 19 个工具分在 4 组，高频项（变速、画面变换、智能抠像、效果与滤镜）每次都要在 4 组 19 格里扫描。

#### 改造方案
1. 剪口播面板重构：
   - 模式切换改为顶部 `SegmentedControl`（「按声音剪停顿 / 转写后剪口播」）。
   - 按声音模式：默认将「灵敏度 / 最短停顿 / 两边各留」折叠为一行可展开的参数摘要条（如 `参数：标准 · ≥0.8s · 留0.3s  [调整]`），打开面板即刻可见摘要 + `ToolPanel` 固定底栏主按钮「检测停顿」。
   - 从选中片段进入时，范围默认选中「当前片段」；从项目底栏进入默认「整个主轨」（解决 F-07）。
2. 字幕面板重构：
   - 空轨态：隐藏无意义的禁用态「导出 SRT / VTT」按钮；把「导入字幕文件」做成头部或底栏左侧的紧凑 `GhostButton`，与右侧主按钮 `AccentButton("开始转写")` 并排放在 Sticky Footer，打开面板无需滚动一步开转。
   - 有字幕态：列表头部右侧改为紧凑的 `[+ 识别/导入]` 与 `[整轨设置]` 两个清晰入口，或将顶层升级为轻量双模式切换，消除 3 步深层跳转；「删除全部字幕」收进「整轨 → 全部字幕整理」底部危险区，防止列表头误触。
   - Review 点「放入」：等待引擎成功回调后，自动切回句子列表（默认不关面板，方便立刻核对/调时间/调样式），同时解决 F-13。
3. 文字朗读面板重构：
   - 上方：音源 `SegmentedControl` + 一行紧凑说明（缺 Key 时在说明旁放「去填写 API Key」直达按钮，弹窗或半高页就地保存测试，无需退出工程，根治 F-02）。
   - 中部：通栏文本输入框 + 音色横向选择条 + 语速滑条。
   - 底部 Sticky Footer：固定全宽主按钮 `AccentButton("生成朗读")`（运行中变「取消」+ 进度条）。
4. 首页快捷区升级：
   - 2 格扩为 3 格并排：「新建并剪口播」「新建并做字幕」「新建并做朗读」，直接接通已写好的 `startTool = "talkcut"`。
5. 「更多工具」体验提速：
   - 在 4 个固定分组最上方增加「常用」一行（最多 4 格，基于本地高频使用统计动态记录，如变速、画面变换、智能抠像、效果与滤镜），首次使用给默认 4 个最高频项。
6. 编辑器补充设置入口：
   - 在「画布与项目」弹层末尾新增「应用设置」（或顶栏项目名旁加轻量入口），跳转到设置页时保持当前编辑器会话不销毁（`MainActivity` 用叠加态而非关闭 `EditorScreen`），彻底打通 F-02 与 F-14 的存储清理跳转。

---

### 维度 5：操作逻辑、状态同步与交互闭环（根因修复）

整合代码实测与 `ISSUE_SCAN_0.2.96.md`、`FLOW_AUDIT_0.2.96.md`，本维度一次解决 8 类结构性断点：

1. 全局统一后台任务条 `BackgroundTaskBar`（根治 U2 + F-15）：
   - 位置：紧贴 `TopBar` 下方（直接升级现有 `ui.reversing` 横条）。
   - 接入全部 8 类异步任务：倒放、导出（关面板或无通知权限时）、降噪重算、智能抠像（含批量队列，把队列从 `CutoutSheet` 的 `remember` 提升到 `CutoutViewModel`）、画笔智能跟帧、字幕转写、剪口播转写/检测、文字朗读与批量重读、模型下载。
   - 展示内容：单行紧凑胶囊（最多显示当前运行任务 + 若多任务并存标 `+N`），包含任务名、阶段/百分比进度条、点整行回跳对应面板、「取消」按钮；任务完成或失败时统一走 `editor.say()` 播报并按需刷新预览（解决关抠像面板不刷预览的问题）。
2. 系统返回键统一走面板清理钩子（根治 F-01）：
   - `EditorScreen` 维护当前打开面板的 `onPanelBack` / `onPanelClose` 注册表。
   - `VoiceoverSheet` 录音中按系统返回或右上角关闭时，先弹窗确认「放弃当前录音？」或停录并清理，杜绝 `MediaRecorder` 泄漏后台录音。
   - `SpeechSheet` 离开时通过 `DisposableEffect` 统一 `detach()`，避免后台完成后误关用户后开的面板。
3. 作用范围（`ApplyScope`）全链路一致（根治 F-03、F-04、F-05、F-06）：
   - F-03：`CatalogueSheet` 接收并展示 `scope`，应用包时透传；「全部」退出后保留原范围。
   - F-04：降噪面板按精确范围展示图层状态；若当前片段被更宽的全片图层覆盖，显式提示「当前已由全片降噪覆盖，请切到全片调整」，禁止在「当前」范围误删全片图层。
   - F-05：`TransformPanel` 的 `scope` 提升至 `EditorScreen` 状态，或当 `scope != Clip` 时在预览框顶部显示「当前为批量范围，请用滑条统一调整」并锁住单段拖拽，消除双标。
   - F-06：`ClipAudioPanel` 静音开关文案随范围动态切换（「静音此片段 / 静音本轨全部 / 静音全片」），选中态按范围内是否全部静音计算。
4. 面板控件状态由文档驱动派生（根治 S-04）：
   - `SpeedPanel`、`ClipAudioPanel`、`DenoisePanel`、`CropPanel`、`AnimationPanel`、`LinkCard` 的本地草稿状态，在 `remember` key 中加入对应文档字段版本号（如 `clip.speed`, `clip.volume`, `clip.crop?.toString()`, `clip.motion?.toString()`），保证撤销/重做后界面滑条立刻回弹同步。
5. 异步提交等结果再关面板（根治 F-13）：
   - `TalkCut` 剪除与 `Captions` Review 放入改为传入 `onSuccess` 回调，引擎提交成功才清空临时态与切页；失败则保留勾选和修改，原位显示中文报错供重试。
6. 字幕编辑与朗读行为收口（根治 F-11、F-12、F-17、S-02）：
   - 行内「局部强调」传入当前草稿 `draft` 而非旧文本，随「保存」一并提交；`CaptionTextPanel` 补齐「局部强调」与「保存并重读」能力。
   - 字幕行「重读」统一策略：有链接带原配置进后台重读并进 `BackgroundTaskBar` 显示进度与取消（云端计费前给轻提示或进面板确认）；`SpeechSheet` 标题与 `replaceSound` 绑定到打开时的目标 `textClipId`，不随外部误点选其他片段飘移（F-17）。
7. 边界校验与错误文案中文化（根治 S-01、S-03、S-07、S-08、F-09、F-14）：
   - 建立统一 `EngineErrorZh.translate(raw: String)`，拦截所有 `Overlap` 等英文原生报错转为可操作中文提示。
   - 关键帧面板：播放头在片段外时禁用「打点」并提示「请把播放头移到片段范围内」（与定格/标记一致，修 F-09）。
   - 文字空提交、跳转时间非法输入、`BackgroundPanel` 非法色值（补 `Presets.normalizeHex` 并禁用无效按钮）均给出页内 `liveRegion` 提示，杜绝静默无响应。
   - SRT/VTT 导入导出补全成功与失败播报（修 S-03）。
   - 区分两个「清理未使用素材」命名：编辑器内改称「从素材库移除引用」，设置页保留「永久清理未使用文件」（修 F-14）。
8. 放入后的选中态统一规范（修 F-16）：
   - 统一规则：单片段创建/导入/朗读生成 → 自动选中新片段；多文件批量导入 → 选中最后一个新片段（便于立刻调节或删除）。

---

### 维度 6：时间轴、预览直操与覆盖页体验升级

#### 现状问题（代码事实）
1. 播放控制条（`EditorScreen.kt:1049-1087`）：把「开头」「−1 秒」「+1 秒」「结尾」四个纯文字按钮硬塞在播放键左右，画面模式下拥挤且像工程调试栏。
2. 主轨左扩手感与预期冲突（U1）：拖左把手往左拉时，左边缘原地不动、右边缘和后续片段往右顺延，吸附算的是右端，手指底下无吸附反馈；面板「开头+ / 开头−」效果也在右端。
3. 媒体选择器入口分裂与体验短板（F-08、S-11）：画面时间轴主轨末尾「+」走系统 `PickMultipleVisualMedia`，底栏「添加素材」走自建 `MediaPicker`；自建 `MediaPicker` 打开时不暂停预览播放；画中画导入丢弃 `insertAt` 和 `original` 且绕开压缩与进度框（S-06）；缩略图无内存 LRU 缓存，滚回即重新解码。
4. `CutoutBrushDialog` 布局粗糙（`CutoutBrush.kt:238-375`）：底部说明文字长达 3 行挤占画布高度；「复位视图」沉在最底部角落（与文档描述的右上角不符）；「撤销/清除/完成」是裸 `TextButton`。
5. 时间轴视觉精致度可提升：主轨缩略图与非主轨覆盖层色彩区分尚可，但选中态与未选中态的景深、底栏上方「当前层级：……」标签条的视觉割裂感较强。

#### 改造方案
1. 播放控制条分模式视觉重构：
   - 左侧：圆角微底时间码胶囊 `00:00 / 01:31`（保持点击跳转）。
   - 中间：使用现成图标 `SkipBack` + `Play/Pause`（突出居中）+ `SkipForward`；画面模式下将 `−1 秒 / +1 秒` 收为次级图标钮（`StepBack / StepForward`）或放进列表模式显式展开（TalkBack 模式下保留全部 7 槽完整独立焦点，满足无障碍效率）。
   - 右侧：使用 `ConcatIcons.FullScreen` / `FullScreenExit` 替换空心方框 `Maximize`。
2. 统一素材导入链路：
   - 画面时间轴末尾「+」统一接入自建 `MediaPicker`（删除废弃 `pickVisual` / `pickOverlay` 启动器）。
   - 打开 `MediaPicker` 时自动 `model.pause()`，冻结预览与播放头。
   - `importOverlay` 补齐 `insertAt`、`original` 参数，并接入 `Importing` 进度框、大文件 1080p 压缩与取消能力。
   - `MediaPicker` 新增 `LruCache<Uri, Bitmap>`（上限约 80 张缩略图）和顶部文件名/日期快速筛选，消除回滚闪烁。
3. `CutoutBrushDialog` 画布优先重构：
   - 顶栏统一 `IconAction`（撤销、清除）+ `AccentButton("完成", height = 32.dp)`。
   - 放大后的「复位视图」悬浮在画布右上角（半透明深底胶囊），就手不占底部空间。
   - 底部 4 个画笔工具改用带图标的 `SegmentedControl`；3 行冗长说明折叠为 1 行精简提示 + `?` 展开详情，释放 ~60dp 给修图画布。
4. 语境行瘦身：
   - 底栏上方 `当前层级：视频片段「素材一」` 改用 22dp 极轻细条，弱化底色差，与底栏融为一体；选中态高亮片段类型色点（复用 `KindColors`）。
5. 主轨左扩语义（U1）：
   - 列入待拍板决策（见第六节），确定 A/B/C 方案后再统一改动 `MainTrim.kt`、`Timeline.kt`、`ClipTimingPanel` 与单测。

---

### 维度 7：无障碍（TalkBack）与触摸热区底线加固

#### 硬红线（本次改版严禁破坏）
- TalkBack 开启自动默认列表时间轴 `AccessibleTimeline`。
- 停靠面板打开时底层时间轴 `clearAndSetSemantics {}` 零泄漏；标题 `heading()` 自动入焦；关闭后归还触发按钮焦点（当前 `EditorScreen` 仍需补全触发源 key 焦点归还）。
- 单选芯片仅已选报 `已选`，未选静默；总开关 `Role.Switch` 双态播报。
- 所有连续数值走带 `−/+` 步进与长按连发的 `ValueSlider`，且 `CustomAccessibilityAction` 必须调用 `onDone()`。

#### 代码级补漏项
1. 补齐 44dp 最小触摸命中区（修 S-15）：
   - 借鉴 `Components.kt:241` 的 `ActionCell`（视觉 34dp，外层点击热区 44dp）：为 `ChoiceChip`、`OptionChip`、`ScopeChip`、`StepChip` 统一做「视觉 32–34dp、外层最小命中 44dp」包装。
   - `IconAction` 默认 `box = 44.dp`（顶栏撤销/还原/列表切换、全屏、`ToolPanel` 返回/展开/完成、首页卡片右上「更多」全部不低于 44dp，视觉图标维持 20–22dp）。
2. 修复读屏语义小瑕疵：
   - `Captions.kt:1091,1184` 色块去掉手拼 `"，已选"`，改用标准 `if (picked) stateDescription = "已选"`。
   - `OptionRow` 折叠态点击「更多 N」展开后，焦点自动移到新展开的第一项（补齐 `UI_CONSTITUTION.md` P1-5）。
   - `ProjectsScreen.kt` 项目卡片右上角「更多」图标加半透明深黑圆底（`Color.Black.copy(0.45f)`），防止浅色封面下白图标隐身。

---

## 三、全 App 逐屏改造清单（源码落点映射）

| 模块 / 页面 | 源码文件 | 核心改动清单 |
| --- | --- | --- |
| 主题与 Token | `ui/theme/Theme.kt`<br>`ui/Theme.kt` | 新增 L0–L3 四层表面色阶、高光边 Token、次级选中态 Token；迁移时间格式化工具后删除 `Palette` |
| 公共基础组件 | `ui/components/Components.kt`<br>`ui/editor/SheetParts.kt` | `ToolPanel` 增 `footer` 槽 + 展开态 `fillMaxHeight()` + 紧凑头部；新增 `ConcatSheet`、`SegmentedControl`、`ConcatSwitch`、`DangerGhostButton`；Chip/IconAction 统一 44dp 命中区；淘汰 `SheetParts.kt` 旧 `Palette` 引用 |
| 图标体系 | `ui/icons/ConcatIcons.kt`<br>`ui/editor/EditorScreen.kt` | 启用现有 `Captions`/`Clock`/`Move`/`SpeedCurve`/`Music`/`FullScreen`/`SkipBack` 等图标消除 5 处撞车；仅新增 `Crop` 与 `Swap` 2 枚图标 |
| 项目列表首页 | `ui/projects/ProjectsScreen.kt` | 快捷入口 2 格扩 3 格（加「新建并剪口播」）；项目卡右上「更多」加暗底圆环；补全复制防重入与进度提示；英文报错兜底改中文；修复重命名异常路径漏 `close()`（S-12） |
| 应用设置页 | `ui/settings/SettingsScreen.kt` | 全量切换 `ConcatColors`/`ConcatType`/`IconAction`/`GhostButton`；支持从编辑器叠加打开不销毁当前工程（F-02）；模型下载支持取消与明确失败反馈 |
| 编辑器主骨架 | `ui/editor/EditorScreen.kt`<br>`MainActivity.kt` | 新增 `BackgroundTaskBar` 统一后台任务区；`BackHandler` 走面板清理注册表（F-01）；键盘态播放条缩 40dp；画面时间轴「+」切自建 `MediaPicker`（F-08）；打开 `MediaPicker` 自动暂停；补编辑器设置入口；清理废弃 `pickOverlay` |
| 画面/列表时间轴 | `ui/editor/Timeline.kt`<br>`ui/editor/AccessibleTimeline.kt` | 视 U1 拍板结果调整左扩逻辑与文案；画面时间轴与列表时间轴视觉对齐新色阶；`ClipTimingPanel` 按钮风格收口到公共组件 |
| 预览直操 | `ui/editor/PreviewOverlay.kt` | 联动 `TransformPanel` 的批量 `scope` 状态，非单段模式时给出提示避免双标（F-05） |
| 剪口播面板 | `ui/editor/TalkCut.kt` | 顶部 `SegmentedControl`；按声音模式参数行默认折叠为摘要条 + Sticky Footer 固定主按钮；选中主轨片段进入默认「当前片段」（F-07）；异步剪除等成功回调再清状态关面板（F-13）；转写/检测接入 `BackgroundTaskBar` |
| 字幕面板 | `ui/editor/Captions.kt` | 空轨态藏禁用导出钮、导入与转写放 Sticky Footer；有字幕态顶层补直达「识别/导入」入口、「删除全部字幕」移入整轨整理；Review 放入成功后留在句子列表；`FontPickerDialog` 改为全量可搜列表；行内局部强调绑草稿；色块修 `stateDescription` |
| 文字朗读面板 | `ui/editor/Speech.kt` | 上下结构重排（输入框通栏 + Sticky Footer 主按钮）；缺 Key 就地弹填/直达设置（F-02）；`DisposableEffect` 清理 `detach()`（F-01）；标题绑定目标不漂移（F-17）；批量重读接入 `BackgroundTaskBar` |
| 降噪与声音面板 | `ui/editor/Panels.kt` | 降噪/静音改 `ConcatSwitch`；降噪按精确范围判断并提示全片覆盖（F-04）；静音标签随范围动态变化（F-06）；滑条 key 绑文档值防撤销失步（S-04）；`BackgroundPanel` 补 `normalizeHex` 与非法禁用 |
| 智能抠像与画笔 | `ui/editor/Cutout.kt`<br>`ui/editor/CutoutBrush.kt` | 批量队列提升到 `CutoutViewModel` 并接入 `BackgroundTaskBar`（U2）；完成后台直接刷新预览；画笔页精简底部说明、复位钮浮右上角、笔刷滑条换 `ValueSlider`、修复 120 秒轮询误报成功 |
| 效果与素材库 | `ui/editor/Catalogue.kt`<br>`ui/editor/Panels.kt` | `CatalogueSheet` 切 `ConcatSheet` 外壳、补右上完成与作用域、接收并透传 `ApplyScope`（F-03）；`LinkCard` 跟随文档值同步（S-04） |
| 导出与素材选择 | `ui/editor/Sheets.kt`<br>`ui/editor/MediaPicker.kt` | `ExportSheet` 切 `ConcatSheet` + `ConcatSwitch` + `AccentButton`，无通知权限时给明确说明且接入 `BackgroundTaskBar`（F-15）；`MediaPicker` 加缩略图 LRU 缓存、`PickerTab` 改 `SegmentedControl` + 44dp 热区、预览进度条补无障碍语义 |
| 录音/贴纸/内置/外观 | `ui/editor/Voiceover.kt`<br>`Stickers.kt` / `PresetsPanel.kt`<br>`Cover.kt` / `ClipLook.kt` | 录音退出弹窗防误丢 + 消除裸色（F-01/S-10）；贴纸空态区分无数据与加载失败（S-14）；`CropPanel`「重置」改「重置裁剪」；`CropPanel`/`AnimationPanel` key 绑文档值 |

---

## 四、分阶段实施路线图（可控、可回滚、每阶段可真机验收）

| 阶段 | 目标与改动范围 | 核心文件 | 预期肉眼可见收益 | 验收重点 |
| --- | --- | --- | --- | --- |
| Phase 1：地基与容器翻新 | 4 层表面色阶、收敛荧光绿、`ToolPanel` 四段化（修复展开黑洞 + Sticky Footer）、新增 `ConcatSheet`/`SegmentedControl`/`ConcatSwitch`、44dp 命中区、图标去撞车 | `Theme.kt`、`Components.kt`、`ConcatIcons.kt`、`EditorScreen.kt`（骨架与图标映射） | 界面立刻告别黑成一团；面板不再露黑洞与绿线；按钮与开关语义彻底清晰；19 格图标不再撞车 | 小米 14 + Redmi 10X 真机核对展开态、键盘态、所有图标、TalkBack 命中区 |
| Phase 2：高频 4 大核心面板重塑 | 重做剪口播、字幕（含 `FontPickerDialog`）、文字朗读、更多工具（加「常用」行）；首页加「新建并剪口播」；打通编辑器内设置入口 | `TalkCut.kt`、`Captions.kt`、`Speech.kt`、`EditorScreen.kt`、`ProjectsScreen.kt`、`MainActivity.kt` | 口播剪辑主流程点击步数下降、打开面板首屏直接可点主按钮、不再因缺 Key 被迫退工程 | 跑通「导入→剪口播→转写字幕→改字→朗读」完整口播闭环 |
| Phase 3：后台任务区与状态闭环 | 上线 `BackgroundTaskBar`；修复 F-01 返回键清理、F-03~F-06 范围一致性、F-09/F-11/F-13/F-17、S-01 英文报错中文化、S-04 撤销同步、U1 主轨左扩 | `EditorScreen.kt`、`EditorViewModel.kt`、`Cutout.kt`、`Panels.kt`、`Catalogue.kt`、`MainTrim.kt`、`Timeline.kt` | 关任何工作面板都能看到进度与取消；撤销/重做滑条零错位；无英文原始异常弹窗 | 全量单测通过 + 后台切换/撤销/异常路径实测 |
| Phase 4：全应用边角与一致性清零 | 翻新 `SettingsScreen`、`ExportSheet`、`MediaPicker`（加缩略图缓存与画中画统一）、`CutoutBrushDialog`、`Voiceover`、清理废弃 `Palette` | `SettingsScreen.kt`、`Sheets.kt`、`MediaPicker.kt`、`CutoutBrush.kt`、`Voiceover.kt`、`ClipLook.kt` | 全 App 从首页到设置页、从选择器到画笔页 100% 视觉语言统一 | 过一遍 `UI_CONSTITUTION.md` 第八节 10 条审核门禁 + Redmi 10X 流畅度检查 |

---

## 五、进入 Phase 1 编码前待拍板的 4 个决策点

以下 4 项涉及产品取舍，建议先确认再动代码：

1. **视觉材质基调（性能 vs 质感权衡）**
   - 选项 A（推荐）：高质感纯色暗黑层级（L0 `#000000` → L1 `#131317` → L2 `#1B1B20` + 顶边 1dp 微亮高光 → L3 `#222228`），在小米 14 与 Redmi 10X 上零额外 GPU 模糊开销，且不干扰视频预览调色。
   - 选项 B：在停靠面板与半高弹层启用 Android 12+ 微透玻璃效果（低版本/Redmi 10X 自动降级为选项 A 的高不透明暗底 + 1dp 亮边）。
2. **主轨向左扩长的交互规则（U1）**
   - 选项 A：真正移动左边缘（需重新定义与前段的关系及引擎调用）。
   - 选项 B：保留现有起点固定+右端顺延机制，但将左把手文案/面板按钮明确改名为「片头回拉（右端顺延）」并修正吸附手感。
   - 选项 C：仅在 `sourceStart > 0` 时允许左拉，首段 `sourceStart == 0` 时左把手视觉置灰并提示「已到素材开头」。
3. **播放控制条在画面模式下的形态**
   - 选项 A（推荐）：画面模式改为纯图标紧凑组（`开头 | −1s | 播放 | +1s | 结尾` 或 `开头 | 播放 | 结尾`），列表/TalkBack 模式保留全部 7 槽完整独立按钮。
   - 选项 B：画面模式与列表模式均改为纯图标 5 槽（`开头 | −1s | 播放 | +1s | 结尾`），既省空间又统一。
4. **有字幕后，字幕面板的顶层结构**
   - 选项 A（推荐）：保留顶层「句子列表」，但把列表头拆成「`识别/导入`」「`整轨样式与整理`」两个直达入口，消除 3 步深层跳转，同时把「删除全部字幕」收进整理页防误触。
   - 选项 B：顶层直接放轻量 `SegmentedControl`（`句子 | 样式 | 识别与整理`），彻底取消「整轨」二级子页与返回槽。
