# Concat 安卓端全量 UI 与交互重构总纲（0.2.97 基线）

制定日期：2026-12-16
基线版本：0.2.97（`D:/rain/concat/android-native`）
定位：全 App 视觉体系、容器几何、组件规范、图标系统、交互流程、状态同步、性能与无障碍合规的统一改造施工图（唯一在用 UI 重构文档，旧草稿已归档至 `docs/archive/`）。

---

## 执行进度回写（截至 2026-12-16，四阶段与两轮审计修复已全部落盘装机）

当前总状态：Phase 1 至 Phase 4 全部代码项、Wave 1–3 共 18 项功能优化，以及两轮独立静态审计检出的全部 5 项 P0、核心 P1/P2 缺陷均已修复落盘，通过编译与全量单测并已覆盖安装到 Redmi 10X（`kjey9tbedaqgyl6d`）。

- 构建与测试验证：`gradlew :app:compileDebugKotlin :app:testDebugUnitTest :app:assembleDebug` 一次通过（0 警告，9 个测试套件共 74 项单测全过，0 失败）。
- 真机验证状态：已覆盖安装到 Redmi 10X（`kjey9tbedaqgyl6d`），尚未在手机上完成编辑器内全路径交互与 TalkBack 读屏回归。

### 分阶段落盘明细

| 阶段 | 状态 | 已完成内容与对应文件 | 尚待补齐 / 差异说明 |
| --- | --- | --- | --- |
| Phase 1：视觉底座、容器几何与组件收口 | 已完成 | `Theme.kt`（5 级深炭灰表面 L0-L5 + 1dp 顶边微亮高光 + 荧光绿 4 锚点收敛 + 高对比中性选中态）；`MobileIcons.kt`（新增裁剪/画中画/替换 3 枚图标）；`Components.kt`（`ToolPanel` 展开撑满消黑洞 + 吸底 `footer` 槽、`ConcatBottomSheet`、`SegmentedControl`、`SettingSwitchRow`、`DangerButton`）；`EditorScreen.kt`（纯图标播放条 + 键盘态 40dp 精简条 + 0 图标撞车 + 根 `BackHandler` 统一走清理闭包）；全 `ui/` 旧 `Palette.` 引用清零并已删除 `ui/Theme.kt` 中的 `object Palette` | 无 |
| Phase 2：三大高频口播面板与更多工具 | 已完成 | `TalkCut.kt`（`fromClip` 入口默认范围 + 参数折叠摘要条 + 吸底主按钮）；`Captions.kt`（顶层 4 档分段直达 + 吸底转写 + 可搜索垂直字体弹层 `FontPickerDialog` + 行内局部强调同步草稿）；`Speech.kt`（通栏输入 + 吸底主按钮 + 缺 Key 直达设置 + 锁定目标标题）；`EditorScreen.kt`（`MoreToolsSheet` 顶部常用行）；`SheetParts.kt` 统一新主题 | 无 |
| Phase 3：后台任务中心、作用域与状态闭环 | 已完成 | `EditorScreen.kt`（顶栏下统一 `BackgroundTaskBar` 托管 9 类后台任务 + 离屏完成播报 U2）；`Cutout.kt`（批量队列与完成刷新/播报迁入 `CutoutViewModel`，按范围移除且跳过已删片段）；`CutoutBrush.kt`（`ValueSlider` + `SegmentedControl` + 返回键触发全片跟帧）；`MediaPicker.kt`（24MB 缩略图 `LruCache` + `ValueSlider` + 文件名搜索 + 5000 条上限 + `imePadding`）；`Timeline.kt` 与 `AccessibleTimeline.kt`（主轨左扩 U1 方案 B+C 浮标 + 片头裁短/片头取回 + 自定义步长校验）；`Panels.kt`、`ClipLook.kt`、`Catalogue.kt`、`Sheets.kt`、`Voiceover.kt`（撤销/重做滑条快照同步 S-04、作用域静音聚合、关键帧越界保护 F-09、录音中退出二次确认、编辑器直达设置并隔离底层语义与暂停预览） | 无 |
| Phase 4：全局页面统一、错误中文化与无障碍收尾 | 已完成（待真机实测） | `ProjectsScreen.kt`（新增剪口播快捷入口 + 3 等分紧凑卡片 + 复制防重入 S-12 + 重命名安全关闭 + 我的模板）；`SettingsScreen.kt`（新主题统一 + 改名「永久清理闲置文件」F-14）；`ErrorMessages.kt` 全局英文报错翻译器（兼容带裸中文路径的英文报错）并接入 `ConcatApi` 与 `ExportManager`（S-01）；`SpeechLinks.kt` 迁入工程目录 `.concat-speech-links.json`（S-13）；`Stickers.kt` 区分加载失败重试与空态；`Captions.kt` 色板与逐字块补齐 `stateDescription`；`EditorScreen.kt` 单帧归焦与切选保护草稿、`InlineTextEditor` 44dp 完成钮与空输入校验；全应用裸 `Slider` 清零；`ConcatApplication.onTrimMemory` 统一回收四处位图缓存；已同步修订 `UI_CONSTITUTION.md` 第 4.2 节放行独立调色入口 | 仅剩 Redmi 10X 真机与 TalkBack 全路径实测 |

---

## 零、审计覆盖范围与边界声明

### 已完整通读并逐行核对的文件（共 30 份）
1. 规范与既有审计文档（5 份）：`docs/UI_INVENTORY_0.2.95.md`、`docs/UI_CONSTITUTION.md`（v2.0）、`docs/UI_STYLE.md`、`docs/ISSUE_SCAN_0.2.96.md`、`docs/FLOW_AUDIT_0.2.96.md`。
2. 视觉底座与公共组件（4 份）：`ui/theme/Theme.kt`、`ui/Theme.kt`、`ui/components/Components.kt`、`ui/icons/ConcatIcons.kt`。
3. 全局页面（2 份）：`ui/projects/ProjectsScreen.kt`、`ui/settings/SettingsScreen.kt`。
4. 编辑器主骨架与全量界面（19 份）：`EditorScreen.kt`、`Timeline.kt`、`AccessibleTimeline.kt`、`PreviewOverlay.kt`、`Panels.kt`、`Captions.kt`、`TalkCut.kt`、`Speech.kt`、`Cutout.kt`、`CutoutBrush.kt`、`ClipLook.kt`、`Voiceover.kt`、`Stickers.kt`、`PresetsPanel.kt`、`Cover.kt`、`MediaPicker.kt`、`Sheets.kt`、`Catalogue.kt`、`SheetParts.kt`。
5. 真机视觉样本：8 张 0.2.97 运行截图（项目主屏、选中视频主屏、更多工具 19、降噪、剪口播、字幕、文字朗读、画布与项目）。

### 未直接逐行阅读的逻辑/辅助文件（边界声明）
- `EditorViewModel.kt`、`MainTrim.kt`、`MainActivity.kt`、`SpeechLinks.kt`、`SubtitleText.kt`、`CatalogueZh.kt`、`CaptionText.kt`、`EngineFailedScreen.kt`。本文涉及上述文件的行为结论均引用自仓库既有审计文档 `ISSUE_SCAN_0.2.96.md` 与 `FLOW_AUDIT_0.2.96.md`，动代码前须再回读对应函数确认最新行号。
- 本次未执行编译、单测、真机 TalkBack 实听。

---

## 一、全应用多维度诊断总览

对 3 个全屏页、2 个覆盖全屏、5 类编辑器表面、29 个停靠面板进行八个维度的系统扫描，当前核心病灶归纳如下：

| 评估维度 | 当前健康度 | 最突出的结构性病灶 | 涉及核心文件 |
| --- | --- | --- | --- |
| 1. 信息架构与全局导航 | 中 | 编辑器内无设置入口形成死路；系统返回键绕过面板清理闭包；字幕识别入口藏在 3 级路径；主轨添加走两套选择器 | `EditorScreen.kt`、`Captions.kt`、`Speech.kt`、`Voiceover.kt`、`ProjectsScreen.kt` |
| 2. 视觉层级与色彩材质 | 低 | 4 类不同层级容器共用 `#161619` 底色糊成一层；`ConcatColors` 与旧 `Palette` 双轨并存；荧光绿 `#CBF53F` 全屏泛滥导致主按钮失焦 | `ui/theme/Theme.kt`、`ui/Theme.kt`、`Components.kt`、`EditorScreen.kt`、`SettingsScreen.kt` |
| 3. 空间几何与容器布局 | 低 | 展开态外层写死 `620.dp` 而内层未撑满导致底部露黑洞与绿线；`ToolPanel` 无吸底 `footer` 槽致主按钮被截断；72% 字体弹层里塞折叠单行 | `Components.kt`、`EditorScreen.kt`、`TalkCut.kt`、`Captions.kt`、`Catalogue.kt` |
| 4. 组件体系与控件语义 | 低 | 3 套按钮系统混用（自定义 vs Material 3）；4 种胶囊视觉雷同致开关与单选难分；2 处违规裸写 `Slider`；10 余处热区小于 44dp | `Components.kt`、`SheetParts.kt`、`Panels.kt`、`Sheets.kt`、`MediaPicker.kt`、`CutoutBrush.kt` |
| 5. 图标系统与语义映射 | 低 | `ConcatIcons.kt` 自带 118 个现成图标却未映射，`Rows` 被 5 处滥用、`Wand` 撞车、`Frame` 当裁剪、播放条用纯文字代替现成图标 | `EditorScreen.kt`、`ProjectsScreen.kt`、`ConcatIcons.kt` |
| 6. 交互流程与易触发度 | 中低 | 除倒放/导出外 8 类后台任务关面板即失联；作用范围 `ApplyScope` 在 5 处出现前后不一致；高频口播面板参数过多压低主操作 | `EditorScreen.kt`、`Cutout.kt`、`Panels.kt`、`TalkCut.kt`、`Captions.kt`、`Catalogue.kt` |
| 7. 状态同步与性能体验 | 中 | 撤销/重做后 7 个面板本地滑条停在旧值；引擎英文报错直出；静默校验失败多发；`MediaPicker` 缩略图无缓存重复解码 | `Panels.kt`、`ClipLook.kt`、`Catalogue.kt`、`MediaPicker.kt`、`ProjectsScreen.kt` |
| 8. 无障碍与章程合规 | 高（有欠账） | 整体无障碍底座扎实，但存在键盘态播放条未精简、关闭面板未归还触发源焦点、`OptionRow` 展开未移焦、2 处裸滑块等章程欠账 | `EditorScreen.kt`、`Components.kt`、`MediaPicker.kt`、`CutoutBrush.kt`、`Captions.kt` |

---

## 二、维度一：信息架构与全局导航重构

### 2.1 启动首页（`ProjectsScreen.kt`）
现状问题：
1. 顶部 128dp 新建大卡 + 2 个 88dp 快捷入口（「新建并做字幕」「新建并做朗读」）缺少最高频的「新建并剪口播」（代码里 `EditorScreen` 实际已支持 `startTool = "talkcut"`，首页却没放入口）。
2. 复制项目（`duplicate`）无防重入锁与加载态，大工程点击后无反馈；失败兜底为英文 `"The copy did not work."`；重命名失败路径在 `open()` 后未调用 `close()`。
3. 项目卡片操作走原生 Material `DropdownMenu`，样式与编辑器弹层割裂；卡片右上角「更多」按钮仅 36dp。

改造方案：
1. 快捷入口改为 3 等分紧凑卡片行（高 76dp）：「剪口播」「做字幕」「文字朗读」，分别传入 `startTool = "talkcut" / "captions" / "speech"`，一步直达三大高频场景。
2. 新建大卡高度从 128dp 收敛至 104dp，把首屏更多空间留给项目网格，避免首屏只露出半排项目卡。
3. 项目卡片长按/点更多改为统一暗色圆角菜单或精简操作弹层，按钮热区扩至 44dp；复制项目加防重入与进度提示，重命名加 `finally { close() }` 保护，错误文案全中文。

### 2.2 设置页与跨页直达（`SettingsScreen.kt` & `EditorScreen.kt`）
现状问题：
1. 编辑器内完全没有进入设置页的入口（F-02）。文字朗读选小米 MiMo 缺 Key 时只写「去设置里填」，用户被迫保存退出工程回首页再重进，重进后 `session` 加一导致已写文本全丢。
2. 编辑器「画布与项目 → 清理未使用素材」与设置页「存储管理 → 清理未使用素材」完全同名（F-14），前者只删素材库引用（0 空间释放），后者永久删磁盘文件。
3. 设置页全篇使用旧 `Palette.*` 与裸 `11.sp/12.sp/13.sp`，视觉与新版主题脱节。

改造方案：
1. 编辑器内开放设置直达：在「画布与项目」弹层末尾增加「应用设置」入口，同时文字朗读缺 Key 警告行改为带按钮的可点卡片「去设置填写 API Key」。打开设置采用覆盖路由或独立栈，不销毁当前 `EditorViewModel` 会话，返回后朗读文本与时间轴状态零丢失。
2. 拆分两个清理入口命名：编辑器内改名为「移出未用引用」（说明：仅整理本工程素材清单，不删手机文件，附带可点按钮「去存储管理释放空间」）；设置页改名为「永久清理闲置文件」。
3. 设置页全面迁移到 `ConcatColors` 与 `ConcatType`，模型下载卡片增加「取消下载」与失败重试按钮。

### 2.3 系统返回键与面板生命周期收口（治 F-01 / S-09 / F-17）
现状问题：
1. `EditorScreen.kt:302-317` 的根 `BackHandler` 在 `panel != null` 时直接执行 `panel = null`，彻底绕过 `VoiceoverSheet`（`discard()` 停录音）与 `SpeechSheet`（`detach()` 清完成回调与停试听）的关闭闭包。结果是按系统返回键后麦克风继续后台录音，或后台朗读结束后把用户新开的面板误关。
2. `EditorScreen.kt:378-381` 在选中片段从一个切到另一个时不关闭 `CLIP_PANELS`，且 `SpeechSheet` 不在 `CLIP_PANELS` 中，导致切选另一片段后标题与 `replaceSound` 跳变，实际写入目标仍锁死旧片段（F-17），抠像批量队列也在切选时丢失。

改造方案：
1. 建立统一面板退出注册机制：面板宿主通过 `onPanelDismiss` 或 `DisposableEffect` 绑定清理逻辑，确保点右上角「完成」、点「取消」、按系统返回键三条退出路径执行完全一致的清理动作。
2. 录音配音（`VoiceoverSheet`）在 `Recording` 态点返回或关闭时，改为弹轻确认框「正在录音，丢弃还是存入时间轴？」（停止并放入 / 丢弃 / 继续录），防止误触返回直接毁掉长录音（治 S-10）。
3. `SpeechSheet` 打开时锁定目标快照（`targetId`、`targetKind`、`lockedTitle`），不再随编辑器外部选中态跳变；有未保存草稿的延迟确认面板在切选其他片段前自动收口。

---

## 三、维度二：视觉层级、色彩与材质体系重构

### 3.1 现状色阶塌陷盘点
通过 `ui/theme/Theme.kt` 与 `EditorScreen.kt` 核对：
- `Toolbar`、`ToolPanel`、`MoreToolsSheet`、`ListSheet`、`FontPickerDialog` 全部硬编码 `ConcatColors.launchPanel`（`#161619`）。
- `ExportSheet` 与 `CatalogueSheet` 未传 `containerColor`，直接回退到 Material 默认 `surfaceContainerLow`（同样是 `#161619`）。
- `ToolPanel` 顶边无描边，仅靠 36x4dp 灰条区分边界，在深黑时间轴上完全缺乏立体浮起感。

### 3.2 建立 5 级暗色表面深度（Surface Elevation System）
视频剪辑软件需要暗色环境保障画面调色准确，采用「纯净专业暗色 + 顶部微光描边（Rim Highlight）+ 适度半透明玻璃层」建立清晰纵深：

| 表面层级 | Token 建议名 | 色值 / 材质 | 边框与分隔 | 适用容器 |
| --- | --- | --- | --- | --- |
| L0 纯黑画布 | `canvas` | `#000000` | 无 | 预览区黑底、抠像画布底 |
| L1 页面底座 | `page` | `#0C0C0F` | 无 | 编辑器背景、时间轴底、首页底、设置页底 |
| L2 常驻栏 | `chrome` | `#141418` | 顶/底 `1dp` `#14FFFFFF`（8%白） | 顶栏、播放条微底、底部工具栏 |
| L3 停靠面板 | `dockSurface` | `#1B1B21`（可选 96% 不透明） | 顶边 `1dp` 渐变微亮描边（中亮 18%白 → 两侧 6%白） | 全部 29 个 `ToolPanel` |
| L4 半高弹层 | `sheetSurface` | `#222229` | 顶边 `1dp` 20%白高光 + 背景 55% 黑遮罩 | `MoreToolsSheet`、`ListSheet`、`ExportSheet`、`CatalogueSheet`、`FontPickerDialog` |
| L5 模态弹窗 | `dialogSurface` | `#2A2A32` | `1dp` 16%白全框描边 | 全部 `AlertDialog`、导入进度框、卡片菜单 |
| 控件底槽 | `controlWell` / `controlFill` | `#16161B` / `#282830` | 聚焦态 `1.5dp` 亮边 | 输入框、分段控件底槽、未选中芯片与次级按钮 |

### 3.3 收敛荧光绿（`#CBF53F`）使用边界
当前荧光绿同时充当主按钮、播放头、所有单选 Chip 描边/文字、滑条、底栏高亮、列表当前句底色，造成视觉过载。重构后严格限定为三色分工：

1. 荧光绿 `accent`（`#CBF53F`）仅保留 4 处高权重锚点：
   - 页面唯一主行动按钮 CTA（导出视频、检测停顿、转写、开始朗读、开始抠像、开始导出）。
   - 播放头竖线与顶部圆钮。
   - 底部工具栏当前激活图标与文字。
   - 时间轴当前选中片段外框与预览吸附参考线。
2. 次级选中态（单选参数 Chip、分段控件选中项、模型选中态、作用范围选中项）去荧光绿：
   - 改用高对比冷白胶囊底 `Color(0xFFF2F2F5)` 配深色文字 `Color(0xFF111114)`（或深亮灰 `#363640` + `1dp` `#66FFFFFF` 亮边 + 纯白粗字）。
   - 收益：打开剪口播、字幕、文字朗读面板时，满屏不再是一堆绿框抢戏，视线 0.2 秒直接锁定底部唯一的荧光绿主操作按钮。
3. 功能语义色统一：
   - 危险/剪除色 `danger` (`#FF453A`)：删除按钮、剪口播勾选删词底色、录音红点。
   - 警示色 `warn` (`#FFB340`)：过期朗读提示、缺 Key 提醒、非致命错误。
   - 成功/低电平色 `green` (`#30D158`)：录音低电平、完成标识。
   - 清理所有散落硬编码色值（`Voiceover.kt` 的 `0xFFFF375F`/`0xFFFFD60A`/`0xFF30D158`、`ProjectsScreen.kt` 的 `0xFF2A3A10` 等）。

### 3.4 废除双轨主题与字号收口
1. 全面废弃 `ui/Theme.kt` 中的 `Palette` 对象，将 `SettingsScreen.kt`、`TalkCut.kt`、`Speech.kt`、`Captions.kt`、`Sheets.kt`、`Catalogue.kt`、`Voiceover.kt`、`SheetParts.kt` 全部迁移到 `ConcatColors` 与 `ConcatType`。
2. 禁止在界面里临时写 `11.sp`/`12.sp`/`13.sp`/`14.sp`，全部走 `ConcatType`（补齐 `bodySmall = 13.sp`、`sectionTitle = 12.sp SemiBold` 两个缺失档位）。
3. 字体数值类（时间码、时长、百分比、帧率）强制统一 `fontFeatureSettings = "tnum"` 等宽数字，消除播放和滑动时的数字左右抖动。

---

## 四、维度三：空间几何、容器布局与防截断重构

### 4.1 根治停靠面板 3 大布局硬伤（`Components.kt` + `EditorScreen.kt`）

1. 修复展开态下方露黑洞与绿色播放头穿过
   - 根因：`EditorScreen.kt:737-740` 给外层 `Box` 设了 `Modifier.height(room.coerceAtMost(620.dp))`，而 `ToolPanel` 内部 `Column` 没加 `fillMaxHeight()`，且主体用 `Modifier.weight(1f, fill = false)`，导致展开后内容高度不足 620dp 时下半截直接透出底部时间轴与绿色播放头竖线。
   - 方案：`ToolPanel` 增加 `expanded: Boolean`（直接读 `LocalPanelChrome.current.expanded`）。展开态时 `ToolPanel` 根 `Column` 强制 `fillMaxHeight()`，主体滚动区设 `weight(1f, fill = true)`；外层 `Box` 高度改为 `Modifier.fillMaxHeight()`（在 `BoxWithConstraints` 剩余时间轴区里吃满，不再留 620dp 上限导致的顶部/底部缝隙；超长屏可由内容最大宽度或内边距控制，底边永远 0px 贴合 `Toolbar`）。

2. 给 `ToolPanel` 增加固定操作底栏 `footer` 槽（根治按钮截断）
   - 根因：`TalkCut.kt` 的「检测停顿」「开始转写」与 `Captions.kt` 的「转写」全部写在 `verticalScroll` 内部末尾，在 280–340dp 标准高度下被底部工具栏腰斩或完全挡在屏外。
   - 方案：`ToolPanel` 签名新增 `footer: (@Composable () -> Unit)? = null`。
   - 结构变为四段固定：
     ```text
     [拖动条 36x4dp]
     [紧凑头部行 44dp：←返回(条件) | 标题 | 作用范围胶囊(条件) | 展开(条件) | 取消(延迟提交) | ✓完成]
     [主体滚动区 weight(1f, fill = expanded)]
     [固定底栏 footer（可选，顶边 1dp 分割线 + 12dp 上下留白，永不滚出屏外）]
     ```
   - 所有带核心执行动作的面板（剪口播、字幕、文字朗读、智能抠像、录音配音、导出弹层）主按钮全部移入 `footer`，打开面板第一帧即可直接点击。

3. 压缩面板头部高度，回收 28–36dp 黄金内容空间
   - 现状：拖动条(10dp) + 标题行(44dp) + 独立 `scope` 文本行(24–38dp) + 内部首行说明文字(24dp) = 近 110dp 纯表头。
   - 方案：短作用域（如「全片」「主轨」「第 3 句」「当前片段」）直接以微型胶囊嵌在标题右侧；仅当需要详细时间区间或警告说明（如「当前视频「素材一」 · 00:03–00:12」）时保留单行紧凑副标题（11sp，单行省略，bottom padding 4dp）。

### 4.2 统一 6 处半高弹层（`ModalBottomSheet`）规范
现状：`MoreToolsSheet`、`ListSheet`、`FontPickerDialog` 用 `launchPanel` + 72% 屏高；`ExportSheet` 用默认底色 + 72% 屏高；`CatalogueSheet` 无右上角「完成」钮、无作用域行、内容高度写死 `440.dp/480.dp` 且无 `imePadding()`。

统一封装 `ConcatBottomSheet(title, scope, onDismiss, footer, content)`：
1. 固定 `skipPartiallyExpanded = true`、`containerColor = ConcatColors.sheetSurface`、顶部 `1dp` 微亮高光边。
2. 固定头部：`title`（`heading()` 自动入焦）+ 可选 `scope` + 右上角 44dp 热区 `✓ 完成`（补齐 `CatalogueSheet` 缺失的完成钮与作用域行）。
3. 固定支持 `footer` 吸底主按钮（如 `ExportSheet` 的「开始导出 / 取消 / 分享」固定在底部不随参数滚动）。
4. `CatalogueSheet` 浏览页去掉 `heightIn(max = 440.dp)` 硬截断，改为 `weight(1f)` 吃满 72% 弹层剩余高度并加 `imePadding()`，搜索时键盘不再遮挡网格。
5. `FontPickerDialog` 彻底重做：72% 大弹层里不再放 1 行折叠 6 项的 `OptionRow`，改为顶部搜索框 + 垂直列表（每行直接用该字体名称样式渲染 + 右侧已选对勾），支持快速定位 37+ 款字体。

### 4.3 编辑器主屏五段骨架微调（`EditorScreen.kt`）
1. 播放控制条（`Transport`，44dp）：
   - 画面时间轴模式下，把纯文字「开头 / -1秒 / +1秒 / 结尾」替换为纯图标组（`SkipBack` / `StepBack` / `Play-Pause` / `StepForward` / `SkipForward`），视觉立刻从调试条升级为专业剪辑条；读屏标签保持完整中文（「跳到开头」「后退 1 秒」等），零损失无障碍体验。
   - 右侧全屏按钮改用 `FullScreen` / `FullScreenExit`（替代现行空心方块 `Maximize`）。
   - 补齐章程 1.1 欠账：软键盘弹起（`imeVisible == true`）时播放条自动切为 `40dp` 精简条（时间码 + 后退 1 秒 + 播放/暂停）；超小屏面板剩余高度 `< 220dp` 时自动收起播放条保底面板可用高度。
2. 底部工具栏语境行瘦身：
   - 当前「当前层级：视频片段「素材一」」占一整行灰色底条。改为更克制的 22dp 极细状态眉条（字号 11sp，层级名与片段名区分明暗对比），或选中态时左侧亮色细竖条标识当前处于片段层级，降低视觉割裂。

---

## 五、维度四：组件体系收口与控件语义分离

### 5.1 按钮体系唯一化（清理 3 套混用）
全应用禁止在业务页面直接调用 Material 3 的 `Button`、`OutlinedButton`、`FilterChip`。统一由 `Components.kt` 提供 4 种语义明确的按钮：
1. `AccentButton`：实心荧光绿底 + 深色字，高 42dp，全圆角胶囊。每个面板/弹层最多 1 个。
2. `GhostButton`：浅抬升底 `controlFill` + `1dp` 微亮边 + 白色字，高 40dp，用于次级动作（导入、试听、取消、重新检测）。
3. `DangerButton`：透明/极淡红底 + 危险色文字与描边，用于不可逆或破坏性动作（删除全部字幕、连同画面剪掉）。
4. `CompactTextButton`：用于卡片行内轻量操作（字幕行「时间 / 改 / 朗读 / 删」），视觉紧凑但触控热区 ≥ 44dp。

### 5.2 控件四分：彻底终结「四胞胎胶囊」
| 交互语义 | 当前错误实现 | 重构标准组件 | 视觉与读屏特征 |
| --- | --- | --- | --- |
| 二元功能开关（降噪、防抖、静音、10位色深、HDR、原画） | `ToggleChip`（32dp 胶囊，像灰色标签） | `SettingSwitchRow`（行内标题 + 可选副标题 + 标准滑块 `Switch`） | 一眼可辨开/关；`Role.Switch` + `已开启/已关闭`；点击整行触发 |
| 2–4 项互斥模式/范围切换（剪口播双模式、作用范围、字幕三 Tab、对齐方式） | `ChoiceChip` / `ScopeChip`（散落胶囊） | `SegmentedControl`（统一底槽 + 滑动/高亮白底选中块） | 紧凑省高度，明确表达「多选一互斥」 |
| 4 项以上并列选项（模型、语言、音色、曲线、变声、模板） | `OptionRow` / `ChoiceChip` | 保留 `OptionRow` + `OptionChip`，但视觉热区扩至 44dp，选中态用亮白边+浅亮底替代荧光绿 | 超过 6 项按实际宽度收进「更多 N」，展开后自动移焦到新增首项 |
| 连续数值参数 | 大部分用 `ValueSlider`，2 处裸 `Slider` | 100% 强制 `ValueSlider`（含 `MediaPicker` 视频进度、`CutoutBrush` 笔刷直径），优化轨道更细更精致（4dp 轨道 + 16dp 实心圆钮 + 轻描边 `−/+` 钮） | 保留点按步进 + 长按 400ms 连发 + `CustomAccessibilityAction` 写引擎 |

### 5.3 触控热区全量补齐（治 S-15）
采用 `ActionRow` 已验证的模式「外层 44dp 命中框 + 内层 32–34dp 视觉胶囊」，一次修齐全部过小热区：
- 顶栏撤销、还原、列表切换（36dp → 44dp）。
- 播放条全屏钮（36dp → 44dp）。
- `ToolPanel` 返回槽、展开钮（36dp → 44dp）、完成钮（40dp → 44dp）、延迟面板「取消」钮（32dp → 44dp）。
- `ChoiceChip` / `OptionChip` / `StepChip` / `TrackToggle` / 首页卡片更多钮（32–36dp → 44dp 热区）。
- `PresetsPanel` 与 `BackgroundPanel` 的 `#RRGGBB` 输入统一改为「自定义颜色」按钮弹单字段确认框 + 全角归一 + 非法校验提示（对齐章程 P1-7 & 治 S-07）。

---

## 六、维度五：图标系统清零撞车

`ConcatIcons.kt` 已内置 118 个矢量图标，绝大部分撞车只需改映射即可零成本解决，仅需补绘 2–3 个缺口图标：

| 入口 / 功能 | 当前所用图标 | 问题 | 重构映射图标 | 是否需新增矢量 |
| --- | --- | --- | --- | --- |
| 顶栏：列表/画面时间轴切换 | `Rows` / `Film` | 与字幕、画中画撞车 | `Dopesheet`（列表态） / `Film`（画面态） | 否（现成） |
| 项目底栏 & 首页 & 字幕句：字幕 | `Rows` | 与列表切换、画中画撞车 | `Captions`（带字幕横线的标准框） | 否（现成） |
| 首页快捷入口：新建并剪口播 | 无入口 | 缺失高频入口 | `Razor` | 否（现成） |
| 首页快捷入口：新建并做朗读 | `Waveform` | 与「降噪」撞车 | `Mic` 或 `Volume`（统一朗读图标） | 否（现成） |
| 片段底栏：位置与时长 | `Magnet`（磁铁） | 磁铁含义为吸附，偏离位置与时长 | `TrimFollow` 或 `Move` | 否（现成） |
| 字幕句底栏：调这句时间 | `Rows` | 严重撞车 | `Clock` | 否（现成） |
| 转场底栏：转场时长 | `Rows` | 严重撞车 | `Clock` | 否（现成） |
| 更多工具：画面变换 | `Wand`（魔棒） | 与「出入与循环动画」完全撞车 | `Move` 或 `Angle` | 否（现成） |
| 更多工具：出入与循环动画 | `Wand`（魔棒） | 同上 | `BendSmooth`（缓动动画曲线）或保留 `Wand` 专属 | 否（现成） |
| 更多工具：画面裁剪 | `Frame`（井号 `#`） | 像网格/标签，不像裁剪 | 新增标准 `Crop`（双折角裁剪框） | 是（+1 矢量） |
| 更多工具：提取音频 | `Volume` | 与底栏「片段声音」撞车 | `Music` | 否（现成） |
| 更多工具：替换素材 | `Import` | 与「添加素材」撞车 | `Reset` 或新增 `Replace`（双向换矢） | 可选（+1 矢量） |
| 更多工具：移到画中画 / 放回主轨 | `Rows` | 5 处滥用之一 | 新增 `Pip`（画中画双框） / `Layers` | 是（+1 矢量） |
| 更多工具：降噪 | `Waveform` | 与朗读易混 | `Waveform` 专属给降噪，朗读改用专属语音图标 | 否（收口分工） |
| 播放条：开头 / -1秒 / +1秒 / 结尾 | 纯文字 | 像调试栏，占空间 | `SkipBack` / `StepBack` / `StepForward` / `SkipForward` | 否（现成） |
| 播放条：全屏 / 退出全屏 | `Maximize`（空心方框） | 切换后图标不变，辨识度低 | `FullScreen` / `FullScreenExit` | 否（现成） |

---

## 七、维度六：核心交互流程与易触发度重构

### 7.1 统一后台任务中心（治 U2 + F-12 + F-15）
将顶栏下方的「倒放进度横条」（`EditorScreen.kt:589-617`）重构为全编辑器统一的 `BackgroundTaskBar`：
1. 纳入统一管理的 9 类异步任务：倒放、降噪后台混音重算、智能抠像（单段及批量队列）、画笔区域跟帧识别、字幕转写、剪口播转写、剪口播停顿检测、文字朗读与批量重读、模型下载、后台导出（当导出面板收起时提供回返入口）。
2. 状态提升：把 `CutoutSheet` 的批量队列 `queue` 与完成刷新 `editor.refreshPreview()` 从 Composable `remember` 移入 `CutoutViewModel`，把 `CutoutBrushDialog` 的区域识别轮询回调移入 ViewModel，彻底消除「关面板即丢队列、不刷新预览、120 秒超时误报成功」三大缺陷。
3. 呈现方式：无任务时占 0dp；有 1 个任务时显示单行紧凑进度条（任务名 + 阶段/百分比 + 点击直达面板 + 「取消」钮）；多任务并行时显示「正在进行 N 项任务 · 当前项 %」可展开列表；任务完成或失败统一触发 `editor.say()`（读屏 + 浮窗提示），完成态不再静默。
4. 导出通知权限被拒（F-15）：`ExportSheet` 的 Running 文案动态改为「未开启通知权限，进度显示在编辑器顶栏」，收起面板后在 `BackgroundTaskBar` 常驻导出进度胶囊，点击重新拉起 `ExportSheet`。

### 7.2 作用范围语义全链路收口（治 F-03 / F-04 / F-05 / F-06 / F-07）
1. `EffectsPanel` → `CatalogueSheet`（F-03）：`CatalogueSheet` 接收 `scope: ApplyScope` 参数并在顶部展示，点击卡片调用 `applyPackage(..., scope)`；关闭素材库后不再丢范围状态。转场「更换转场」与「转场参数」统一到同一停靠面板内的「选转场 / 调参数」双分段，不再一个用停靠面板、一个跳半高弹层。
2. `DenoisePanel`（F-04）：严格区分「本段降噪」「本轨降噪」「全片降噪」三层归属；若已开全片降噪而用户停在「当前」范围，明确提示「已被全片降噪覆盖，切至全片可关闭或调整」，禁止用窄范围静默删掉全片图层。
3. `TransformPanel`（F-05）：将当前 `ApplyScope` 提升到 `EditorScreen`，预览直接拖拽松手时携带当前范围；若设计上不希望预览拖拽误改全片，则在非 `Clip` 范围时预览框顶部给轻提示「预览拖拽仅改当前片段，下方滑块作用于全片」。
4. `ClipAudioPanel`（F-06）：静音开关文案随范围动态变化（「静音当前片段」/「静音本轨全部」/「静音全片」），选中态按范围内是否全部静音计算。
5. `TalkCutSheet`（F-07）：新增入参 `fromClip: Boolean`；从选中主轨视频的「更多 → 剪口播」进入时默认选中「当前片段」，从项目底栏进入才默认「整个主轨」。

### 7.3 高频四大核心工作流改版

#### 1. 剪口播面板（`TalkCut.kt`）
- 痛点：默认高度下「检测停顿」被底部截断；3 行参数 chips 挤占过多首屏高度；「剪掉」按钮先清标记关面板，失败时标记全丢（F-13）。
- 改版方案：
  - 顶部改为 `SegmentedControl`：「按声音剪停顿 | 转写后剪口播」。
  - 按声音模式：默认收起 3 行参数为一行可点击「参数摘要条」（如 `灵敏度：标准 · 最短 0.8s · 留 0.3s  [调整 ▾]`），点开才展开三行 chips；主按钮「检测停顿 / 剪掉勾选的 N 段」固定在 `ToolPanel.footer`。
  - 转写 Ready 态：顶部保留「已勾选 N 段，省 X.X 秒」+ 过滤开关胶囊（水词 / 重复 / 停顿）+ 右侧「参数 ▾」折叠按钮（把「最短停顿 / 两边各留」两行收进折叠抽屉，把垂直高度多让出 80dp 给文本词块列表！）；底部 `footer` 固定「试听第一处」+ 实心「剪掉 N 段」。
  - 提交保护：等待 `editor.cutRanges` 引擎返回成功回调后，再执行 `talk.clearAfterCut()` 与 `onDismiss()`；失败则留屏保留全部勾选并显示中文错误。

#### 2. 字幕面板（`Captions.kt`）
- 痛点：空轨时「转写」被 3 个导出大按钮挤出屏外；有字幕后「识别与导入」藏在「整轨」子页非默认 tab（需点 3 次，F-10）；行内「局部强调」读旧文本且立即写盘（F-11）；重读走 3 套界面（F-12）；放入后直接踢出面板（F-13）。
- 改版方案：
  - 顶层结构重构（有字幕时）：取消藏在列表右侧的文字链「整轨」，顶部固定紧凑 4 档分段栏：`句子(N) | 样式 | 整理 | 识别导入`。点一下直达任意功能，深度从 3 步压成 1 步。
  - 空字幕态（Setup 表单）：把「导入 SRT/VTT」「导出 SRT」「导出 VTT」三个占满屏宽的 `OutlinedButton` 收敛成一行 2 个紧凑 `GhostButton`（「导入字幕」「导出字幕 ▾」菜单选 SRT/VTT）；核心主按钮「开始转写」固定在 `ToolPanel.footer`，首屏零滚动直达。
  - Review 核对态：「丢弃 / 放入字幕轨」固定在 `footer`；放入成功后再清草稿，且不强制关闭面板，直接切到「句子(N)」列表让用户立刻继续微调或朗读（想退出点右上角 `✓`）。
  - 行内改字与局部强调统一：点「局部强调」传入当前草稿 `draft`，确认后暂存到草稿，点「保存」或「保存并重读」时一起原子提交；单句面板「改这句文字」补齐「局部强调」入口。
  - 重读路径统一：去掉静默后台重读的黑盒差异，单句重读统一带进度反馈（走 `BackgroundTaskBar` 或展开朗读面板），云端计费音色重读前清晰标明当前音色与字数。

#### 3. 文字朗读面板（`Speech.kt`）
- 痛点：输入框与 80dp 宽的「开始」按钮左右硬挤；说明文字散落在 4 处；标题随外部选中跳变（F-17）；缺 Key 提示无跳转（F-02）。
- 改版方案：
  - 音源改用 4 格 `SegmentedControl`（微软离线 / 微软免费 / 小米 MiMo / 系统语音），仅显示 1 行极简状态副标题（缺 Key 时右侧带「去设置」直达按钮）。
  - 输入框占满全宽（2–4 行，右下角角标显示字数，不再被「开始」按钮挤窄）。
  - 中间为「音色」横向胶囊行（点选即试听并带播放中指示）+ 语速 `ValueSlider`（折叠或紧随其后）。
  - `ToolPanel.footer` 固定全宽主按钮「开始生成（插入当前位置 / 替换当前配音）」，运行中变为进度条 +「取消」。

#### 4. 「更多工具（N）」弹层（`EditorScreen.kt`）
- 痛点：视频片段有 19 项工具，4 组排下来高频项（变速、画面变换、抠像、效果与滤镜）每次都要扫视寻找。
- 改版方案：
  - 保留 4 组语义分组与 4 列网格（严格遵守章程防横滚），在顶部增加动态「常用 / 最近」1 行 4 格（本地记录最近点击的 4 个该类型片段工具，首次默认推荐：变速与曲线、画面变换、智能抠像、效果与滤镜）。
  - 配合维度五的新图标映射，19 个工具图标 0 撞车，一眼定位。

### 7.4 添加素材、导入与选中态统一（治 F-08 / F-09 / F-16 / S-06）
1. 画面时间轴主轨末尾「+」统一改为调用 `addToMain()`（进入自建 `MediaPicker`），删除废弃的 `pickVisual` / `pickOverlay` 系统选择器分叉代码。
2. 打开自建 `MediaPicker` 时自动调用 `model.pause()` 暂停预览；`importOverlay` 补齐 `insertAt` 与 `original` 参数，接入 1080p 压缩、`Importing` 进度框与取消按钮。
3. 统一「生成/放入」选中态规则：新建单个片段（文字、贴纸、内置素材、录音配音、文字朗读、单文件主轨/音频/画中画导入）完成后一律自动选中该新片段；多文件批量导入选中最后一个新片段。
4. `KeyframePanel`（F-09）：播放头在选中片段时间范围外时，顶部明确显示「播放位置不在当前片段内，请移动播放头到片段内再打点」，所有「打点/删这点」按钮禁用，不再静默夹紧到 0%/100% 误删端点关键帧。

### 7.5 主轨向左扩长交互（U1，待拍板项）
现状：主轨裁剪采用顺延模式固定片段起点，拖左把手向左时左边缘不动、右边缘向右推挤后续片段，视觉方向与手指方向相反，且「位置与时长」面板的「开头+」效果落在右端。
提供 3 个备选方向供拍板后再改 `MainTrim.kt` / `Timeline.kt` / `ClipTimingPanel`：
- 方向 A（真左移起点，贴合剪映）：左把手左拖时本段起点向左吃前段或推开间隙，需定义前段联动规则（较重，可能动引擎层）。
- 方向 B（保持起点锁定，对齐预期）：拖左把手时在左边缘上方显示实时浮标「向前取回 +1.2s（整体右延）」，面板「开头−/开头+」改名为「片头裁短 / 片头取回」，消除图文不符（改动最小，风险最低）。
- 方向 C（按源余量条件分流）：仅 `sourceStart > 0` 允许左扩，首段 `sourceStart == 0` 时左把手置灰并给触觉边界提示（推荐先做 B+C 组合，立刻改善手感，后续视需要升级 A）。

---

## 八、维度七：状态同步、错误反馈与性能治理

### 8.1 面板控件派生状态同步（治 S-04）
以下 7 处面板的本地 `remember` 仅以 `clip.id`（或 `lane.id`）为 key，导致撤销/重做后控件停在旧值，下次调节会把旧值覆盖回引擎：
1. `Panels.kt`：`SpeedPanel`（补 `clip.speed`, `clip.keepPitch`）、`ClipAudioPanel`（补 `clip.volume`, `clip.fadeIn`, `clip.fadeOut`）、`DenoisePanel`（补 `strengths[scope]`）、`LinkStrength`（补 `link.params[knob.key]`）。
2. `ClipLook.kt`：`CropPanel`（补 `clip.crop?.toString()`）、`AnimationPanel`（补 `clip.motion?.toString()`）。
3. `Catalogue.kt`：`LinkCard`（补 `link.raw.toString()`）。
4. `Captions.kt`：`CaptionStyleEditor`（补 `captions.toString()`）。

改法：统一将文档快照值纳入 `remember(...)` key，或用 `LaunchedEffect(docValue)` 在非拖动状态下同步本地滑条值。

### 8.2 错误文案全中文化与静默失败清零（治 S-01 / S-02 / S-03 / S-07 / S-08 / S-12 / S-14）
1. 建立统一错误翻译器 `ErrorMessages.zh(raw: String)`：集中拦截引擎英文报错（如 `Overlap` →「片段时间重叠，请先腾出空位」、`NotFound` →「找不到对应片段」、`OutOfMemory` →「内存不足，请关闭其他应用后重试」等），全 App 所有 `EditorViewModel` / `ProjectsViewModel` / `Captions` / `TalkCut` / `Speech` 异常出口统一经过此翻译器。
2. 补齐静默操作反馈：
   - SRT/VTT 导入导出：成功播报「已导入 N 句字幕 / 已导出字幕文件」，IO 失败弹中文错误（不再 `runCatching` 静默吞掉）。
   - 空文字完成（`TextPanel` / `CaptionTextPanel` / `InlineTextEditor`）：为空点「完成」不静默关闭，就地提示「请输入文字内容」。
   - 非法输入（`JumpDialog` / `BackgroundPanel` 色值 / `CustomStep`）：解析失败不关闭对话框，输入框下方红字报错。
   - 贴纸空态（`Stickers.kt`）：区分「加载失败（附重试按钮）」与「暂无贴纸」。
3. 字幕批量整理保护局部强调（S-02）：按标点断句、清理标点、合并两句时按字符偏移重算 `runs`，无法保住时在操作前给出明确提示。

### 8.3 性能与存储一致性（治 S-11 / S-13）
1. `MediaPicker.kt` 缩略图缓存与分页：
   - 增加基于 `android.util.LruCache<String, Bitmap>` 的缩略图缓存（约占可用内存 1/16，上限 ~24MB），滑动回滚零重复解码。
   - 放开 2000 条硬上限或改为分段加载；顶部补齐文件名搜索框，方便快速找素材。
2. `SpeechLinks.kt` 工程随行：将朗读链接从全局 `SharedPreferences` 改为随工程目录存储（`.concat-speech-links.json`），复制工程自动带走链接、删除工程自动销毁，零残留。
3. 保留 `Timeline.kt` 已验证的高性能绘制架构（`playhead.value` 在 Draw 阶段直读 + 拖拽 `quick` 降级模式），不在重构中引入额外 Compose 重组。

---

## 九、维度八：无障碍红线与章程对齐（10 条门禁核查）

重构严格守住 `UI_CONSTITUTION.md` v2.0 全部 10 条底线，并顺手清偿 5 项现存章程欠账：

1. 守住不破的底线：
   - 五段主屏 `traversalIndex`（`0f / 1f / 2f / 3f / 5f`）锁死不变。
   - 底部工具栏全线 0 横滚（项目 6 槽固定、片段 4 核心 + 更多 N、字幕/转场 5 槽）。
   - TalkBack 自动默认列表时间轴，所有手势操作保留 1:1 按钮/滑块等价物。
   - 单选 Option/Segmented 仅已选项报「已选」，未选静默；功能开关强制 `Role.Switch` 双态播报。
   - 面板打开时底层时间轴 `clearAndSetSemantics {}` 防穿透。
2. 本次必须清偿的 5 项章程欠账：
   - 欠账 1：键盘弹起时播放条缩为 40dp 精简条（章程 1.1）。
   - 欠账 2：面板打开发送 `TYPE_VIEW_FOCUSED` 到标题，记录触发源 key，关闭面板/弹层/确认框后将焦点归还触发按钮（章程 1.2 & 2）。
   - 欠账 3：`MediaPicker` 视频预览进度条与 `CutoutBrush` 笔刷直径滑块替换掉裸 Material `Slider`，补齐 `ValueSlider` 步进与格式化 `stateDescription`（章程 3.3）。
   - 欠账 4：`OptionRow` 点「更多 N」展开后，焦点自动落到新展开的第 1 个选项（章程 P1-5）。
   - 欠账 5：`Captions.kt` 色板改用 `stateDescription = "已选"`（不再硬拼在 `contentDescription`），`CaptionRunDialog` 逐字块补齐「第 X 个字：[字]，已选/未选」语义。

---

## 十、分阶段落地路线与验收门禁

为控制单次改动风险、每阶段都能独立编译并上真机验收，分为 4 个阶段推进：

### Phase 1：视觉底座、容器几何与组件收口（改动面最广、体验提升最立竿见影）
- 改动文件：`ui/theme/Theme.kt`、`ui/Theme.kt`（标记废弃并逐步清理）、`ui/components/Components.kt`、`ui/icons/ConcatIcons.kt`（补 2 个图标）、`EditorScreen.kt`（骨架 + 播放条 + 图标映射 + 返回键清理注册）。
- 核心产出：
  - 5 级暗色表面深度 + 顶边微亮描边 + 荧光绿收敛。
  - `ToolPanel` 展开态 `fillMaxHeight()` 消除黑洞绿线 + 新增吸底 `footer` 槽 + 紧凑头部。
  - 统一 `ConcatBottomSheet`、`SegmentedControl`、`SettingSwitchRow`、44dp 热区全达标。
  - 播放控制条图标化 + 键盘态 40dp 精简条 + 图标 0 撞车。
  - 根 `BackHandler` 统一走面板清理闭包（治 F-01）。
- 验收标准：展开任意长面板底部无黑洞无绿线；打开剪口播/字幕/朗读主按钮完整可见不截断；全部点击热区 ≥ 44dp；无新增编译警告。

### Phase 2：三大高频口播面板与「更多工具」改版
- 改动文件：`TalkCut.kt`、`Captions.kt`、`Speech.kt`、`EditorScreen.kt`（MoreToolsSheet 常用行）、`SheetParts.kt`。
- 核心产出：
  - 剪口播参数折叠摘要 + 吸底主按钮 + 成功后再清状态（F-13）+ 选中进入默认当前片段（F-07）。
  - 字幕顶层 4 档分段直达（F-10）+ 空态导入导出收紧 + 字体弹层列表搜索化 + 局部强调走草稿（F-11）+ 放入留在句子列表。
  - 文字朗读通栏输入 + 吸底主按钮 + 锁定目标标题（F-17）+ 缺 Key 直达设置（F-02）。
  - 更多工具顶部新增「常用 / 最近」1 行 4 格。
- 验收标准：从主屏进字幕→识别/导入从 3 步降至 1 步；剪口播打开第一屏无需滚动即可点「检测停顿」；字体弹层可直接滚动搜索 37+ 字体。

### Phase 3：后台任务中心、作用范围收口与全链路一致化
- 改动文件：`EditorScreen.kt`、`Cutout.kt`、`CutoutBrush.kt`、`Panels.kt`、`ClipLook.kt`、`Catalogue.kt`、`Sheets.kt`、`Voiceover.kt`、`MediaPicker.kt`、`EditorViewModel.kt`。
- 核心产出：
  - `BackgroundTaskBar` 统一接管 9 类异步任务进度与取消（U2 + F-12 + F-15），抠像队列与画笔回调迁出 Composable。
  - 作用范围全收口（F-03 / F-04 / F-05 / F-06）、关键帧越界保护（F-09）。
  - 统一 `MediaPicker` 入口 + 暂停预览 + `importOverlay` 补压缩进度 + 缩略图 LruCache（F-08 + S-06 + S-11）。
  - 统一生成/导入后选中规则（F-16）、录音退出确认（S-10）、面板状态派生同步（S-04）。
- 验收标准：开启降噪或抠像后关闭面板，顶栏仍可见实时进度与取消，完成后自动播报并刷新预览；撤销/重做后所有面板滑条数值与引擎完全一致。

### Phase 4：全局页面统一、错误中文化与无障碍验收
- 改动文件：`ProjectsScreen.kt`、`SettingsScreen.kt`、`PresetsPanel.kt`、`Stickers.kt`、`AccessibleTimeline.kt`、`SpeechLinks.kt`、`ErrorMessages.kt`（新建）。
- 核心产出：
  - 首页新增「剪口播」快捷入口 + 卡片视觉统一 + 复制防重入（S-12）。
  - 设置页视觉统一 + 编辑器内直达设置（F-02）+ 区分两处清理命名（F-14）。
  - 全局中文错误映射（S-01）+ 静默校验补齐（S-03 / S-07 / S-08 / S-14）。
  - 无障碍焦点归还、裸 `Slider` 清零、`OptionRow` 展开移焦，完成 TalkBack 与真机全路径回归。

---

## 十一、已定稿决策（最优体验基线）

2026-12-16 确认按最优体验方案执行，以下 3 项决策正式定稿并作为后续代码改造口径：

1. 表面材质方向：采用方案 A（5 级深炭灰 + 顶部 1dp 微亮高光描边 + 模态半透遮罩）。
   - 理由：剪辑预览区对色彩还原要求高，实时背景模糊会干扰画面判断并在 Redmi 10X 等中低端机引入 GPU 掉帧开销；5 级纯净深炭灰配顶部渐变微亮描边即可做出清晰的高级纵深感，同时保证全机型 60fps 流畅度。
2. 主轨向左扩长规则（U1）：优先落地方向 B+C（保持当前无损顺延基线，补全左拖语义浮标与「片头裁短 / 片头取回」文案对齐，首段无余量时明确边界反馈），不冒险改动底层 Rust 引擎命令集与既有 56 项单测；后续若确有必要再评估方向 A。
3. 主题强调色：保留 `#CBF53F` 荧光青绿作为品牌锚点，严格收敛到 4 处高权重元素（主操作 CTA、播放头、底栏当前激活态、时间轴/预览选中框与吸附线）；次级单选芯片与分段控件选中态统一改用高对比冷白胶囊 `#F2F2F5` + 深色字 `#111114`，彻底消除荧光绿泛滥带来的视觉疲劳。
