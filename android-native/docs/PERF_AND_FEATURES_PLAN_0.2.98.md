# Concat 安卓端流畅性与低成本功能优化施工方案（基线 0.2.98）

制定日期：2026-12-16
目标设备：Redmi 10X（Android 12，中低端硬件压力基线）与常规安卓主力机
核心策略：全部优先走纯 Kotlin 与复用仓库存量资产/引擎已实现能力，不重编 10 分钟 `.so`，每一波独立编译、单测全过后再合入（唯一在用 0.2.98 文档，旧草稿已归档至 `docs/archive/`）。

---

## 执行进度回写（截至 2026-12-16，主线 18 项 + 两轮审计 P0/P1/P2 修复已全部落盘并装机）

当前总状态：Wave 1（流畅性 7 项）、Wave 2A（低成本高频功能 5 项）、Wave 2B（调色与音频进阶 3 项）、Wave 3（字幕批量高亮、平台快捷档与仅导出音频 M4A、我的模板共 3 项）及两轮独立审计检出的全部 5 项 P0 与核心 P1/P2 问题均已修复完成；第 2.2 节仅剩「自动低清代理预览」（需重编 `.so`）待后续排期。

- 构建与单测验证：`gradlew :app:compileDebugKotlin :app:testDebugUnitTest :app:assembleDebug` 通过（0 警告，9 个测试套件共 74 项单测全过，0 失败，含新增长 BGM 闪避恢复、0 音量保护、平顶鼓点/160 点强度优选、含中文路径英文报错翻译等回归单测）。
- 打包与装机：最新 debug APK 已覆盖安装至 Redmi 10X（`kjey9tbedaqgyl6d`）。
- 尚未验证项：全部新增功能与审计修复在 Redmi 10X 上的实际运行流畅度、TalkBack 全路径读屏与成片导出实测。

### 逐步落盘回写表

| 波次 | 编号 | 项目 | 状态 | 实际改动文件与实现要点 | 与原方案细微差异 / 边界 |
| --- | --- | --- | --- | --- | --- |
| Wave 1 | P-01 | 切断高频 position 消除全屏重组 | 已完成并过编译单测 | `EditorViewModel.kt` 停止在播放轮询与 `scrubTo` 高频写 `_ui.position`；`PreviewOverlay.kt`、`EditorScreen.kt`（`Transport`/`KeyframePanel`/`JumpDialog`/`AddSheet`）、`AccessibleTimeline.kt`、`Captions.kt` 改为局部直读或 `derivedStateOf` 订阅 `model.playhead` | 暂停/到头/编辑落盘时仍同步 `_ui.position` |
| Wave 1 | P-02 | 效果/滤镜/转场滑块松手提交 | 已完成并过编译单测 | `Catalogue.kt`（`ParamControl`）与 `Panels.kt`（`LinkStrength`）改为滑动更新局部状态，松手 `onDone` 提交一次引擎命令 | 步进按钮与读屏加减同样触发 `onDone` |
| Wave 1 | P-03 | `clips.bounds` 按需触发 | 已完成并过编译单测 | `EditorViewModel.init` 监听收窄为 `(width, height, 全部 Text/Shape 的 id/kind/name/text)`，无文字与贴纸时置空跳过 JNI | 无 |
| Wave 1 | P-04 | 导入移出编辑锁、统一画中画管线 | 已完成并过编译单测 | `EditorViewModel.import` 将 `copyIn` 与 4K 压缩移出 `edits.withLock`；`importOverlay` 补齐进度框、取消清理、4K 压缩与 `insertAt` 落点，多文件单次顺序落轨 | 引擎压缩需读本地文件路径，仍先拷盘再压 1080p，但不再阻塞编辑锁 |
| Wave 1 | P-05 | 缩略图与波形信号量拆分、合并刷新 | 已完成并过编译单测 | `MediaCache.kt` 拆分为 `stripGate(2)` 与 `peakGate(1)`，40ms 批合并 `version++`，空闲时自动预取左右相邻 6 秒窗口 | 合并间隔采用 40ms |
| Wave 1 | P-06 | 暂停待机轮询降频 | 已完成并过编译单测 | `EditorViewModel.init` 仅播放态查 `audioTrouble`，暂停无混音时轮询间隔放宽至 500ms | 有后台降噪混音时维持 250ms |
| Wave 1 | P-07 | 首页封面降采样与缓存 | 已完成并过编译单测 | `ProjectsScreen.kt` 新增 12MB 内存 `LruCache`（按路径、mtime、大小建键）与最大边 480px `inSampleSize` 解码 | 无 |
| Wave 2A | F-W1 | 效果/滤镜/转场真实缩略图 | 已完成并过编译单测 | 将 `src/crates/concat/cards/` 全部 132 张图压为 160px JPEG（789 KB）写入 `app/src/main/assets/cards/`；`Catalogue.kt` 新增 16MB `PackageCardCache` 与 `rememberPackageCard`，替换 `Catalogue.kt` 与 `Panels.kt` 占位方块 | 音频类无图包保留色块回退 |
| Wave 2A | F-W3 | 实时 GPU 绿幕抠像与去黑底 | 已完成并过编译单测 | `EditorViewModel.kt` 新增 `upsertEffectPackage`；`Cutout.kt` 顶部改三档 `SegmentedControl`（AI 抠像 / 绿幕抠像 / 去黑底），直连 `concat.chroma-key` 与 `concat.remove-black` | 绿幕走引擎 `color=0` 自动识别绿/蓝幕，暂未加手动吸管取色 |
| Wave 2A | F-W4 | 单手快剪删左侧 / 删右侧 | 已完成并过编译单测 | `EditorViewModel.trimToPlayhead` + `EditorScreen.kt` 更多工具「剪辑与素材」新增「删左侧」「删右侧」 | 播放头不在片段内部时 Toast 提醒不静默 |
| Wave 2A | F-W5 | 画面变换一键快捷排版 | 已完成并过编译单测 | `Panels.kt` 的 `TransformPanel` 顶部新增 9 档快捷排版胶囊（铺满、居中画中画、右上/左上/右下角、左/右/上/下半屏） | 仅调缩放与位移，不叠加修改裁剪框 |
| Wave 2A | F-W6 | 中文花字预设库 | 已完成并过编译单测 | `Panels.kt` 新增共享组件 `TextPresetRow` 与 10 套短视频高频花字预设，`TextPanel` 与 `Captions.kt` 样式页共用 | 实际落盘 10 套（原案写 12 套） |
| Wave 2B | F-W2 | 独立调色停靠面板 | 已完成并过编译单测 | `Panels.kt` 新增 `ColorAdjustPanel`（两档分段覆盖 `concat.adjust` 11 项高频滑块 + 重置），`EditorScreen.kt` 新增 `Panel.ColorAdjust` 与「调色」入口，`UI_CONSTITUTION.md` 已同步放行 | `concat.adjust` 共含 13 项标量参数，当前露出 11 项高频滑块（暂未挂出 `whites`/`blacks` 及色轮/曲线），无独立自然饱和度字段 |
| Wave 2B | F-W7 | 人声增强、响度统一与 BGM 自动闪避 | 已完成并过编译单测 | 新增 `media/AudioAssist.kt` + `AudioAssistTest.kt`；`EditorViewModel.kt` 新增 `autoDuckBgm`/`clearDucking`；`Panels.kt` 的 `ClipAudioPanel` 接入 `concat.enhance-voice`、`concat.loudness`（默认 -16 dB）与三档 BGM 自动闪避 | 仅音频片段显示 BGM 自动闪避区块 |
| Wave 2B | F-W8 | 音乐一键自动卡点打标记 | 已完成并过编译单测 | `AudioAssist.detectBeats` + `EditorViewModel.autoBeatMarkers`；`Panels.kt` 的 `MarkersPanel` 更名为「标记与卡点」，支持稀疏/标准/密集三档自动卡点 | 重算时仅替换旧「卡点 N」标记，保留手动标记 |
| Wave 3 | F-W9 | 字幕按关键词/数字/引号批量高亮 | 已完成并过编译单测 | `CaptionText.kt` 新增 `findHighlightSpans`/`parseKeywords` + `CaptionTextTest` 2 项单测；`EditorViewModel.highlightCaptions`/`clearCaptionHighlights`；`Captions.kt` 整理页新增「批量高亮重点」展开区（关键词、数字/百分比、引号/书名号、9 色与加粗、清除高亮） | 严格重叠区间才合并，紧邻匹配保持独立区间 |
| Wave 3 | F-W10 | 平台导出快捷档 + 仅导出音频（M4A） | 已完成并过编译单测 | `ExportManager.kt` 新增 `PLATFORM_EXPORT_SCENES`（抖音/快手、小红书/B站、微信小体积、4K 原画）与 `audioOnly` 管线（`MediaExtractor` + `MediaMuxer` 无损抽离 AAC 封装为 `.m4a` 发布到 `Music/Concat`）；`Sheets.kt` 顶部新增「导出视频 / 仅导出音频」两档切换 | 仅导出音频仍走引擎完整混音，保留配音、降噪、人声增强、响度统一与 BGM 闪避 |
| Wave 3 | F-W11 | 我的模板（保存、套用与删除） | 已完成并过编译单测 | `ConcatApi.kt` 新增 `listTemplates`/`saveTemplate`/`instantiateTemplate`（对齐 `message.rs` `Fill.mediaId` 契约）；`EditorScreen.kt` 画布与项目菜单新增「存为我的模板」；`ProjectsScreen.kt` 顶栏新增「我的模板」入口与 `TemplatesSheet` 弹层 | 当前手机端直接套用无空占位槽位的自建模板；带占位槽位模板给出明确中文提示 |
| 后续候选 | 2.2 节 | 自动低清代理预览 | 未开始 | 尚未动工 | 需核查 `concat-host/src/proxy.rs` 并重编 `.so`，单独排期 |

---

## 一、整体流畅性优化（第一波：Wave 1，纯 Kotlin 立即可落地）

已核查 `EditorViewModel.kt`、`EditorScreen.kt`、`PreviewOverlay.kt`、`Catalogue.kt`、`MediaCache.kt`、`ProjectsScreen.kt` 源码，锁定 7 处明确的性能与卡顿根因：

| 编号 | 卡顿/损耗点 | 代码实锤根因 | 落地改造方案 | 预期收益 |
| --- | --- | --- | --- | --- |
| P-01 | 播放与拖动时间轴时全屏高频重组 | `EditorViewModel` 播放时每 200ms、拖动时每 0.1s 更新 `EditorUi.position`，而 `EditorScreen` 顶层收集整个 `ui`，导致播放与滑动期间 `TopBar`、`Toolbar`、`toolsFor()` 和停靠面板持续无效重组 | 切断高频 `position` 对 `_ui` 的写入（仅在暂停、停止、编辑落盘时同步）；`Transport`、`PreviewOverlay`、`AccessibleTimeline`、`CaptionsSheet`、`KeyframePanel`、`Speech` 改由局部直接订阅 `model.playhead: State<Double>`，`PreviewOverlay` 在 Canvas Draw 阶段直读 `playhead.value` | 播放与拖时间轴时编辑器主骨架 0 重组，Redmi 10X 帧率与跟手度显著提升 |
| P-02 | 滤镜/特效/转场滑块拖动卡顿且撑爆撤销栈 | `Catalogue.kt` 的 `ParamControl` 在 `ValueSlider.onChange` 每帧触发 `send()` → `edit.apply` + `preview.refresh()` | 数值滑块拖动时仅更新局部 `mutableFloatStateOf`，松手 `onDone`（及步进按钮/读屏加减）才提交一次引擎命令 | 调参滑动丝滑无卡顿，一次拖动仅记 1 步撤销 |
| P-03 | 每次任意编辑都触发 `clips.bounds` JNI 重算 | `EditorViewModel.init` 监听整个 `ui.map { it.view }`，哪怕调音量、静音、降噪、剪视频、无文字工程也会调 `api.bounds(path)` | 改为仅监听 `(width, height, 全部 Text/Shape 片段的 id/text/name)`；工程无文字和贴纸时直接置空跳过 JNI | 减少大量无效跨语言通信与锁竞争 |
| P-04 | 画中画导入无进度、绕开压缩、多步撤销；大文件拷贝占住编辑锁 | `importOverlay` 绕开 `Importing` 进度框、忽略 `insertAt` 与 `original`、每个文件连发 3 条独立 `apply`；主 `import` 把耗时的 `copyIn` 与 4K 压缩包在 `edits.withLock` 里阻塞其余编辑 | 1. 主 `import` 将 `copyIn` 与 `compressVideo` 移出 `edits.withLock`，仅入库与落轨时短时持锁；2. 统一 `importOverlay` 走带进度、可取消、支持 `original` 开关和 `insertAt` 的导入管线，落轨用单次 `Commands.batch` 一步撤销 | 导入大文件不冻住界面交互；画中画支持进度/取消/4K 压 1080p 与一步撤销 |
| P-05 | 缩略图与波形互相阻塞 + 频繁整轨重绘 | `MediaCache` 缩略图和音频波形共用 `Semaphore(2)`，长音频算波形堵住缩略条；每个 6 秒窗口落地都立刻 `version++` 触发整轨重绘 | 拆分为独立 `stripGate = Semaphore(2)` 与 `peaksGate = Semaphore(1)`；`version++` 改为 36ms 批合并刷新；新增邻近窗口预取接口 | 音频波形不再拖慢视频缩略图，连续加载不闪烁 |
| P-06 | 暂停待机高频轮询耗电 | `EditorViewModel` 暂停时仍每 250ms 切 IO 线程轮询 `audioTrouble` 与预览状态 | 暂停且无后台降噪混音时轮询间隔放宽至 500ms，跳过非播放态的 `audioTrouble` JNI 查询 | 降低静止编辑时的待机功耗与发热 |
| P-07 | 首页返回重复全尺寸解码封面图 | `ProjectsScreen` 每次 `reload()` 对所有项目 `.concat-thumb.png` 直接全尺寸 `BitmapFactory.decodeFile`，无缓存 | 增加按 `(path, lastModified)` 校验的 `LruCache` 缩略图缓存 + `inSampleSize` 降采样解码（最大边 480px） | 首页秒开、返回首页零重复解码与内存抖动 |

---

## 二、低成本高价值功能扩展（第二波：Wave 2，借鉴剪映/必剪/VN）

原则：优先激活引擎与仓库里已经写完、Android 端仅缺 UI 入口的能力，做到「极低研发成本、极高日常使用频率」。

### 2.1 第一批落地（纯 Kotlin + 现成资产，0 引擎改动）

| 编号 | 功能名称 | 复用引擎/仓库现成底座 | 交互设计与入口 | 预估成本 |
| --- | --- | --- | --- | --- |
| F-W1 | 效果 / 滤镜 / 转场真实预览缩略图 | 仓库 `src/crates/concat/cards/` 已预渲染 130+ 张真实效果图（单张约 20KB） | 用脚本压缩为 128px JPEG 打入 `assets/cards/`（增包约 1.2MB），替换 `Panels.kt` 与 `Catalogue.kt` 的纯色两字方块，附带内存 `LruCache` | 极低 |
| F-W2 | 独立「调色」停靠面板 | 引擎已内置 `concat.adjust`、`concat.exposure`、`concat.contrast`、`concat.saturation`、`concat.vibrance`、`concat.white-balance`、`concat.sharpen`、`concat.vignette` | 视频/图片「更多工具 → 画面与构图」新增「调色」面板，将曝光、对比度、饱和度、自然饱和度、色温、锐化、暗角集中为一页滑块，支持「当前/本轨/全片」作用范围 | 低 |
| F-W3 | 绿幕抠像 + 一键去黑底（实时 GPU） | 引擎已内置 `concat.chroma-key`、`concat.luma-key`、`concat.remove-black` | 在「智能抠像」面板顶部用 `SegmentedControl` 分成 3 档：`AI 抠像 | 绿幕抠像 | 去黑底`。绿幕提供抠图色/容差/平滑/去溢色滑块，去黑底一键开关，实时预览零等待 | 低 |
| F-W4 | 单手快剪「剪掉左边 / 剪掉右边」 | 引擎已有 `trimClip` + `ConcatIcons.DeleteLeft` / `DeleteRight` 现成图标 | 选中视频/音频/文字片段时，在「更多工具 → 剪辑与素材」提供「删左侧」「删右侧」，一步把播放头左/右半截切掉（主轨顺延合拢），省去分割+选中+删除三连点 | 极低 |
| F-W5 | 画面一键排版（画中画 / 分屏预设） | 引擎已有 `setClipTransform` + `crop` patch | 在 `TransformPanel` 顶部增加快捷排版胶囊：铺满 / 居中画中画 / 右上角 / 左半屏 / 右半屏 / 上半屏 / 下半屏，一键到位 | 极低 |
| F-W6 | 增强花字预设库（中文字幕/标题一键套用） | 仓库 `src/crates/concat/text-presets/` 与引擎 `TextStyle` 全部字段 | 整理 12 套高频中文短视频花字预设（综艺黄字黑边、新闻底板条、极简白字投影、红底醒目标题、荧光绿强调等）放在 `TextPanel` 与 `Captions` 样式页顶部横向预览卡 | 极低 |
| F-W7 | 一键「人声增强 / 响度统一」+ BGM 自动闪避 | 引擎已有 `concat.enhance-voice`、`concat.loudness`、`media.peaks`、`Commands.setClipKey(..., "volume", ...)` | 1. 片段声音/降噪面板加「人声增强」「响度统一」两个 `SettingSwitchRow`；2. 选中音频轨音乐时提供「自动闪避人声」按钮，纯 Kotlin 根据主轨 `media.peaks` 自动识别说话段并批量打音量关键帧（人声段压至 25%，空隙回升至 100%），一步撤销 | 中低 |
| F-W8 | 音乐一键「自动卡点打标记」 | 引擎已有 `media.peaks`（每秒 20 桶）+ `Commands.addMarker` + 时间轴标记刻度绘制 | 在 `MarkersPanel`（音频片段）新增「自动卡点」按钮，检测音频能量突升峰值并批量写入标记点，提供灵敏度三档，一步撤销 | 低 |

### 2.2 后续候选（需轻量验证引擎 `concat-mobile` 通道后推进）

1. 我的模板（`template.list` / `template.save` / `template.instantiate`）：复用 `concat-api` 现成模板协议，把固定口播片头、字体、调色保存为模板。
2. 字幕关键词/数字批量高亮：在字幕整理页输入关键词或一键勾选「数字/引号」，批量写入 `runs`。
3. 导出新增「仅导出音频（M4A）」与常用平台快捷档位（抖音 1080p60 / 微信小体积）。
4. 自动低清代理预览：核查桌面端 `concat-host/src/proxy.rs` 在 Android 端开启的可行性（需重编 `.so`，单独排期）。

---

## 三、分波执行与验证门禁

1. Wave 1（流畅性 7 项 P-01 至 P-07）：一次性改造完成 → `gradlew :app:compileDebugKotlin :app:testDebugUnitTest` 全过 → 增量打 debug APK。
2. Wave 2A（高频实用功能 F-W1、F-W3、F-W4、F-W5、F-W6）：压缩 130+ 张卡片图进 `assets/cards/`，落地绿幕/去黑底、剪掉左右、画面一键排版、花字预设 → 编译单测全过。
3. Wave 2B（调色与音频进阶 F-W2、F-W7、F-W8）：落地独立调色面板、人声增强/响度统一、BGM 自动闪避与自动卡点标记 → 全量编译单测 + Redmi 10X 真机打包验证。
