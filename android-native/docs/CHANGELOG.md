# Concat 版本流水

> 2026-12-14 从 `~/.claude/projects/C--Users---/memory/project_concat_android.md` 迁出。这里保留 0.2.69 以后的历史；当前构建、音源、ASR、抠像、时间轴契约留在记忆里。

## 0.2.69 内置素材：纯色 / 彩条 / 电视雪花 / 音效（2026-12-12）
- 用户要「纯黑、纯白、纯绿幕这种素材图 + 电视噪音嘀嘟」，确认组合素材要同时带声音。入口：添加素材 → 内置素材（Panel.Presets，`PresetsPanel.kt`）。
- 架构：`assets/presets/` 五个媒体文件（彩条 82KB、雪花 5.8MB、三条 m4a 共 0.2MB），首次使用解包到 `files/presets/`，`media.import` 按绝对路径引用，各工程只引用不复制；纯色按工程画布尺寸在 Kotlin 里生成 PNG（约 10KB），绿幕 #20C040 与引擎 chroma-key 默认一致。合计 APK 约 +6MB。
- 落轨：画面 `api.import` + `addClipsInSequence(ids, playhead, mainId)`（ripple 插入，后面片段顺延、新片段选中）；声音 `sound.placeFiles`（音频轨播放头、按名称命名）。
- **ffmpeg 坑**：`geq=lum=...` 作用在 `format=gray` 输入上会把色度搞坏，整屏变绿；必须先 `format=yuv420p` 并在 geq 里写 `cb=128:cr=128`。雪花可行参数：320×180 噪声 → 4×4 点阵放大 720p + 扫描线 + 滚动亮带，24fps 6 秒 H.264 CRF28 ≈5.8MB；1080p 逐像素噪声 CRF24 会到 142MB，不可入包。
- **adb 坑**：`adb shell input text '#FF6600'` 在中文输入法下打进的是全角＃（U+FF03），正则不认；已在 `Presets.normalizeHex` 做全角→半角（U+FF01..FF5E 减 0xFEE0），并且 # 可省略。Textarea 弹出键盘后 ToolPanel 会 imePadding 上移，dump 坐标要重取。
- 测试收尾：三份工程文件（project.concat/.prev/.opened.concat）都要 push 回备份，光恢复 project.concat 不够稳。
- 未验：纯白/蓝幕与两条独立音效只核了文件生成；耳听音色；竖屏工程纯色满屏。

## 0.2.70 九项整改：双读、范围、提取音频、变声（2026-12-12）
- 读屏双读根因：合并语义节点同时带 `contentDescription` 和未 `clearAndSetSemantics` 的子 `Text`。新写面板行必须清子文本。检测法：`uiautomator dump` 后用脚本找同时有非空 `content-desc` 与非空 `text` 的节点，正常应为 0。
- `selectAtPlayhead` 旧实现有 `minByOrNull { abs(it.start - at) }` 就近回退，播放头在空档会跳上一段；已改成只选包含播放头的片段，否则播报「播放头这里没有片段」。
- 提取音频走引擎已有的 `detachAudio`（wire 字段 `clipId`，映射到 `DetachAudio{item}`）；新音频片段 `createdId` 自动选中，原视频静音，一步撤销。
- 降噪按范围：图层是 SoundLayer，`toggleDenoise` 只增删与范围重叠的层；面板状态不能通过函数参数读取（Compose 会跳过），改传 `Map<ApplyScope, Boolean/Int>` 才会刷新。
- 变声复用音频滤镜包：`concat.chipmunk/deep/robot/telephone/radio/pitch`，选新预设时先把这些 id 从链里去掉再 `AppliedEffect.fresh`，其他音频效果保留。
- 测试坑：面板关闭图标附近有第三方悬浮放大镜，adb tap 可能落到它上面打开别的应用；批量点击前先截图确认面板已关。

## 0.2.71 去掉「播放头」术语（2026-12-12）
- 用户明确听不懂「播放头」。界面文案一律不用该词：定格说「预览里现在显示的这一帧」，其余位置说明用「播放位置」或「当前位置」。
- 规则：面向用户的文案优先用界面上已有控件名（如「播放位置」滑块），不要引入用户没见过的剪辑术语。
- 0.2.72：该按钮再改名为「选中预览片段」，读屏「选中预览里正在显示的片段」；无片段时播「预览这里没有片段」。

## 0.2.73 提示走 Toast + 撤销标签 + 朗读换配音（2026-12-12）
- 编辑期提示从页内 liveRegion 条改为系统 Toast：`EditorViewModel.say()` 主线程 Handler，新 Toast 先 cancel 旧的，>10 字 LENGTH_LONG。`EditorUi.message/messageStamp/dismissMessage` 已删，别再往页内加提示条。长任务开始/结束（朗读、降噪）都走 Toast，不进通知栏。
- 撤销标签：引擎 `Command::label` 细化 `updateClip`（按 patch 字段给音量/静音/改名/透明度/淡入淡出/文字/效果/遮罩/裁剪/翻转/音轨/变调/转场/动画等）和 `setTrackFlag` 开关两向；`EditorView` 加 `undo_label/redo_label` → `concat-mobile/view.rs` 输出 `undoLabel/redoLabel` → `Model.kt ProjectView` → `EditLabels` 中文映射。撤销播「已撤销：X」，右上「重做」改名「还原」播「已还原：X」。新加命令标签时同步补 `EditLabels`。
- 朗读音频反查：`SpeechLinks.byAudio(project, audioId)` 扫 SharedPreferences；自由文本朗读起键 `audio:<片段id>`；`placeSpeechFree(...)` 放置并记链接；片段声音面板用 `speechForSound(clip)`（链接优先，旧音频按名字 朗读/微软语音/云端语音/微软离线 兜底）显示「文字朗读 / 更换配音」，打开朗读面板 `replaceSound=true`，生成时原位替换、起点不动、结尾随音频伸缩。
- 面板说明新规则：一个面板最多一句提示，≤20 字，只在结果反直觉时保留。

## 0.2.74 口播/字幕/TTS 联动（2026-12-13）
- 字幕行内「朗读/重读」：有链接按原音源音色无界面重读（`SpeechViewModel.rereadOne/speechFile`，支持嵌入式/Edge/MiMo），原位替换；系统语音走朗读面板 `autoStart` 自动开始并在完成后自动关闭。
- 改字态「保存并重读」；「全部字幕整理」新增「重读改过的句子（N）」（`rereadStale`），按链接旧文本与当前文字比对，系统语音跳过，云端计费提示；行内陈旧标记「朗读还是旧文字」。
- 字幕行「剪视频」移入展开时间行，改名「连同画面剪掉这一句」；朗读面板补系统语音说明与 MiMo 字数。
- 只改 Kotlin，Rust 引擎与 .so 未重编；版本号仍要升，About 页引擎版本会比 App 低一档。

## 0.2.75 评审可做项（2026-12-13）
- 计划表在 `android-native/docs/BACKLOG.md` 的「0.2.75 计划」：做/暂缓逐项与理由；暂缓的是人声分离、节拍、画质增强、多音轨、双语/卡拉OK、HDR、素材缩略图、轨道折叠、标记点、语音包按需下载、真机回归。
- `concat-mobile/view.rs` 新增 `blend`（normal/multiply/screen/add/lighten/darken）与 `stabilize` 布尔回显；Kotlin 画面「更多工具」加混合六档与防抖开关。`setClipStabilize` 默认 smoothness 0.5、maxZoom 1.2；导出 stage `stabilize` 由 `ExportManager.stageName` 映射「稳定画面」。
- VTT 在 App 侧转 SRT（`SubtitleText.kt`，4 个单测：header/NOTE/STYLE/cue 设置/BOM/往返）；引擎仍只收发 SRT。
- 画面时间轴选中片段顶部画关键帧菱形（拖拽/惯性省略）；变速面板画静态速度曲线（不做拖拽）。
- RNNoise 六份 `.rnnn` 移到 `android-native/retired-assets/rnnoise`（未跟踪），删启动复制并清理旧副本；0.2.75 APK 261.2MB，包内无 rnnoise。
- 版本 0.2.75 引擎重编 9m26s；`.so` 125,123,936 bytes；`.so` 内版本字符串已是 0.2.75。未真机验证。

## 0.2.76 多音轨/标记/折叠/HDR（2026-12-13）
- 计划表在 `android-native/docs/BACKLOG.md` 的「0.2.76 还账计划」；四项代码完成。
- 多音轨：`view.rs` 素材吐 `audioTracks`（index/channels/sampleRate/codec/language/title），片段吐 `audioStream`；`ClipPatch.audioStream` 走 `double` 反序列化，JSON null = 文件第一轨；片段声音面板 >1 轨时列「音轨」。
- 标记：`concat-doc` 新增 `AddMarker{at:TickDur,len:Option<TickLen>,name}` / `RemoveMarker{item,marker:MarkerId}` / `ClearMarkers`；`Marker.at` 是内容时间，`add_marker` 用 `item.offset + at`，`at > item.len` 拒绝；`view.rs` 吐 `markers`，`at` 换成片段内秒数。App 面板在「更多工具 → 画面 → 标记」，时间轴选中片段底部画白刻度。Rust 测试 `markers_added_removed_and_cleared`。
- 折叠：`AccessibleTimeline` 的 `collapsed` map，非主轨标题加「收起/展开」，收起时 LazyColumn 跳过 `strip-` item。
- HDR：`ExportOptions.hdr: Boolean?`，null = 引擎默认（HDR 工程保持 HDR），false = 强制 SDR；H.264 强制 false，面板选项置灰。
- 版本 0.2.76 引擎重编 10m37s；`.so` 125,154,736 bytes；APK 261,239,099 bytes（`D:/rain/concat/Concat剪辑-0.2.76.apk`）。真机只到安装、打开工程、选中片段、更多工具见「标记」；HAPI 伴侣反复抢前台，其余未测，工程文件校验和未变。
- 审计后补：标记行点击跳转（`scrubTo`）；`ProjectView` 解析 `video.colorSpace`（sdr/hlg/pq），只有 HDR 工程显示 HDR 开关，开=true 关=false；轨道收起状态写 `track-names` 偏好（键 `项目路径=collapse:轨道id`）。
- 交互复查（2026-12-13 晚）：标记播放位置在片段外时 Toast「把播放位置停在片段里再加标记。」（`EditorViewModel.addMarker` 判 `0..duration`，1ms 容差，不再静默贴边）；`ChoiceChip` 新增 `speak` 参数，标记删除按钮视觉「删除」、读屏「删除标记 N」；音轨标签统一「音轨 N，标题，声道」，已选音轨再点不发空命令；收起含当前选中片段的轨道会 `onSelect(null)` 并关片段面板；HDR 关掉时显示「关掉会按普通画面导出。」。APK 重打 261,239,703 bytes，已装真机。真机已验标记新增、行跳转（12.3s→0）、逐个删除、读屏名；工程 JSON 仅 id 计数 +1。折叠清选中、多音轨、HDR、越界提示因测试工程单轨/单音轨/SDR/单满长片段未测。

## 0.2.77 左右平衡（2026-12-13）
- 用户问声音能否偏左/偏右/居中，确认做。`Sound.pan` 默认 0，-1 全左到 1 全右；`updateClip.pan` 夹范围；撤销标签 `Balance sound` → 「调整左右平衡」；`view.rs` 片段吐 `pan`。
- 导出：`ExportClip.pan` → `AudioClip.pan`，混音图在用户滤镜、音量、淡入淡出之后插 `aformat=channel_layouts=stereo,pan=stereo|c0=<L>*c0|c1=<R>*c1`。
- **FFmpeg 坑**：`pan` 的增益语法是 `[gain*]channel`，必须写 `1.0*c0`；写成 `c0*1.0` 会报 `Syntax error near "*1.0000"`，整段预览解码失败并弹「有一段音频没能读出来」。源码在 `src/vendor/ffmpeg/src/ffmpeg-8.1/libavfilter/af_pan.c` 的 `sscanf(arg, "%lf%n *%n", ...)`。
- 预览：`ClipSpec.pan` 进实时混音，左右声道各乘增益；解码链保持不带 pan，避免双重偏声；声场图层预混走 `AudioClip.pan`。
- 手机：片段声音面板「音量」下加「左右平衡」5% 步进滑条与「居中」（读屏「回到居中」）；范围沿用当前/本轨/全片；`Batch` 撤销标签在多条同类命令时复用首个标签。
- 验证（2026-12-13）：引擎 12m29s，`.so` 125,159,424；APK 261,244,259（`D:/rain/concat/Concat剪辑-0.2.77.apk`）。真机：面板/5% 步进/居中/本轨 Toast/撤销「调整左右平衡」/重装后 pan 保留；居中后 JSON 无 pan，与备份仅差 mint。真机导出 1080p H.264 109.9 秒，主机 ffmpeg 量左 RMS −18.29 dB、右 −24.14 dB（峰值差 7.3 dB），与偏左 60% 的右增益 0.4 一致。
- 主机测试限制：本机无 FFmpeg 开发库（`libavutil.pc` 缺失），`concat-media`/`concat-host` 的滤镜图测试在 Windows 编译不了；`concat-api` 另因 `ort-sys` 无 `x86_64-pc-windows-gnu` 预编译包。`concat-doc` 全量 308 项通过。
- 设备坑：HAPI 伴侣会反复抢前台，MIUI 还会把 Concat 标成 disabled（`pm list packages -d` 可见），`pm enable app.concat.editor` 后 `am start` 恢复；抓界面/点按要压进单条 `adb shell`，减少被抢窗口。

## 0.2.78 缩略图不抢硬件解码（2026-12-14）
- 用户报 0.2.73（Xiaomi 24031PN0DC，Android 17/API 37）播放卡顿、缩略图经常消失、移动或编辑后点播放没反应。手机日志关键行：`3 readers already decode on MediaCodec; more decode in software`。
- 根因：`concat-media::hardware::MEDIACODEC_READERS = 3`；预览、缩略图、封面同时占席位，第 4 个读取器转软件解码，预览也跟着掉到软件，CPU 打满，播放/缩略图/编辑后刷新一起排队。
- 修法：`concat-host::media` 的 `read_through`、`keyframe_tiles`、`seek_each` 三条缩略图解码路径全部加 `.in_software()`；缩略图只有几十像素高，软件解码够用，3 个硬件席位留给预览与导出。`card_still` 本来就走软件 keyframe。
- 第二个原因：`EditorViewModel` 的焦点监听在 `AUDIOFOCUS_LOSS_TRANSIENT` 也暂停；TalkBack 读 App 自己的 Toast「从 0 秒 播放」抢走瞬时焦点，播放立即停，用户再点又重复。改为只在 `AUDIOFOCUS_LOSS` 永久丢失时暂停。
- 0.2.78 引擎重编 10m15s，`.so` 125,159,016 bytes；APK 262,329,713 bytes（`D:/rain/concat/Concat剪辑-0.2.78.apk`）。测试机 0.2.78 日志不再出现「3 readers already decode...」，预览走 `h264_mediacodec`，播放 0→3.6 秒正常。测试工程视频是黑画面，缩略条内容无法肉眼核对。焦点修复待用户手机 TalkBack 验证。

## 0.2.79 海报/封面也让出硬件解码（2026-12-14）
- 0.2.78 在备用机仍复现「3 readers already decode...」（16:55:29 预览已拿硬件，16:55:45 第 4 个请求）。第 4 个不是缩略图（已软件），是海报/封面：`poster_frame`、`picture_cover` 还用 `still_at` 硬件解首帧。
- 修法：`poster_frame` 与 `picture_cover` 改 `card_still`（软件 keyframe 480px）；`still_at`、`keyframe_still` 全部 `.in_software()`；所有缩略图/海报/封面解码加 `.threaded(2)`，8 核留给预览。硬件席位只留预览/导出。
- 0.2.79 已构建：引擎增量重编 44s（前一次后台构建因工具链环境缺失失败，依赖已编完），`.so` 125,162,456 bytes；APK 261,245,419 bytes（0.2.79 / 16777807，`D:/rain/concat/Concat剪辑-0.2.79.apk`）。用户要求不动设备，等备用机接回自己装包验证。
## 0.2.80 播放瞬间停与诊断（2026-12-14）
- 用户装 0.2.79 后：暂停屏幕阅读器仍会「播一下又停」，拖动预览缩略图仍消失。日志（备用机 0.2.79，17:39:01 起）只到启动 23 秒：`3 readers already decode...` 在 17:39:24.617 仍在（线程 13，合成器建好前）。
- 席位结论：缩略图/海报/封面 0.2.79 已软件，占席位的是预览自己的读者池（`READERS_PER_KEY=3`，一个片段最多 3 个读者），第 4 个（常是播放用）掉软件。
- 「播一下又停」根因：渲染线程 `duration` 被 `Msg::Playing` 覆盖成播放时读到的值；编辑后 `refresh()` 排在 API 锁后，旧时长比片段短，渲染线程一到 `at >= duration` 就 `playback.pause()`。修法：`Msg::Edit` 带 `showing_end()`，`Msg::Playing` 不再带时长。
- 0.2.80 其余：MediaCodec 席位 3→5，每次占/缺席位记文件；`ConcatNative.note` 把 Kotlin 焦点/播放/暂停/结尾/拖动写进可分享日志；缩略图内存 32→64MB（邻近 8→16MB），>1.5s 或失败写日志；播放乐观窗口 3s→800ms。
- 0.2.80 已构建：`.so` 125,215,288 bytes；APK 261,252,087 bytes（0.2.80 / 16777808，`D:/rain/concat/Concat剪辑-0.2.80.apk`）。待验：真机日志里的 `shell:` 行与 `MediaCodec seat` 行。
- 仍待做（用户 2026-12-14 方向）：① `call_with` 无状态快路径（filmstrip/peaks 不拿 Api 锁）；② 缩略条 stale-while-revalidate；③ 降噪按源片段缓存 PCM（`decode_key` 把时间轴位置算进 bus key，`playback.rs:1378`；`set_clips` 已当场 `queue_missing`）；④ AAudio 重建频率限制（supervisor 每秒轮询 `failed`，`playback.rs:1735`）。

## 0.2.81 缩略图按源时间窗口缓存（2026-12-14）
- 用户问为什么剪映缩略图怎么拖都不丢、连点播放都响应；答：剪映按源时间预生成金字塔，键与片段无关；Concat 的 `StripKey` 绑片段源区间，一裁一移一缩放就失效。
- 0.2.81（只改 Kotlin，引擎仍 0.2.80）：`StripKey` 改成「文件 + 6 秒对齐窗口 + 高度」，窗口加载后裁剪/移动/变速/缩放都复用；时间轴按可见格子的源时间取窗口，缺窗口用同文件最近一张条带顶着（边缘重复）；每窗口每秒 2 格（6 秒 12 格，最多 60）；图片仍 0..0 单格；内存 64MB；磁盘键加 v2。
- APK 261,251,755 bytes（0.2.81 / 16777809，`D:/rain/concat/Concat剪辑-0.2.81.apk`）。未真机验证。

## 构建产物发布到 GitHub（2026-12-14）
- 公开仓库 `Lanren152/Concat` 的 Releases 放构建附件（2026-12-17 前为独立仓库 `concat-builds`，现已并入源码仓库）；`scripts/publish-apk.sh <apk>` 上传后默认删本地副本（`--keep` 保留），版本号从文件名取，令牌读 `~/.config/github/pat.txt`。
- 本地仓库 remote 是 `jub0t/Concat`，Lanren152 对它只有读权限（API `push:false`），源码推不上去；2026-12-17 起源码另推到自建仓库 `Lanren152/Concat`，APK 也发在同一仓库的 Releases。
- 已发布 0.2.79/0.2.80/0.2.81，链接形如 `https://github.com/Lanren152/Concat/releases/download/v0.2.81/Concat-0.2.81.apk`（无鉴权 200）。本地副本（仓库根与 `D:/rain/龙虾/_share`）已删。
- `.gitignore` 忽略 `/Concat*.apk`；`.gitattributes` 强制 `*.sh eol=lf`。

## 0.2.82 拖动缩略图与三处引擎优化（2026-12-14）
- 备用机实测 0.2.81：播放正常（连点 8 次逐次响应、14.4 秒无中途停），拖动时缩略条整条变纯色块。根因是 `Timeline.kt` 的 `quick` 模式（0.2.62 为省重绘）：拖拽/惯性期间片段只画纯色块，0.2.81 的窗口缓存没机会显示。
- 修法：`MediaCache.peek()` 只取已缓存条带不发请求；`drawFilmstrip` 加 `peekOnly`；`quick` 分支照常画缩略条。
- 引擎：`concat_api::media_alone`（filmstrip/peaks 不拿 Api 锁）；`supervise_stream` 秒挂退避 1→30 秒、`wake` 可打断；`decode_key` bus 分支改相对位置（毫秒取整），移动带降噪层片段复用混音，不再重跑 DFN3。
- 引擎重编 0.2.82，`.so` 125,218,200；APK 261,253,947（versionCode 16777810），已发 `https://github.com/Lanren152/Concat/releases/download/v0.2.82/Concat-0.2.82.apk`。
- 真机（Redmi 10X）：慢拖/快甩后缩略条立即有图；播放 4.46 秒起播持续；连点 8 次逐次响应；无「3 readers」「no MediaCodec seat」。未测：降噪缓存与音频退避无可复现场景；mix 键单测留给 CI。
- 构建坑：`build-rust.sh` 后台跑完前别 TaskStop，残留 cargo/rustc 占 target 锁会让下一次链接报 `STATUS_DLL_INIT_FAILED`（0xc0000142）；先 taskkill 掉 5 个进程再重跑即可。

## 0.2.84 剪掉静音与文字局部样式（2026-12-14）
- 只改 Kotlin，引擎仍 0.2.83（版本号照常升，About 里引擎版本低一档）。
- **剪掉静音**：`media/Silence.kt` 纯函数（`quiet()`/`plan()`，单测 `SilenceTest` 7 项），`EditorViewModel.findSilence/cutSilence`。读数走 `api.mediaPeaks(path,file,perSecond=20)`（波形 [-1,1]，1000 桶/秒缓存后降采样），阈值振幅 `10^(dB/20)`；−35/−30/−25 三档 × 0.5/0.8/1.2 秒。规则：只读主轨未静音视频片段；整段安静的片段跳过（保画面）；`speedCurve` 片段跳过；朝说话侧留 0.15 秒呼吸、贴片段边不留；跨片段相邻静音合并；`Commands.batch(cutRange)` 倒序，一步撤销，标签「剪掉静音」。入口：字幕面板「全部字幕整理」+ 无字幕时「识别与导入」页底部；有主轨视频选中时多「当前片段」范围。
- **文字局部样式**：`CaptionRunDialog` 改公用（参数由 Clip 换成 content，`title` 可传），`Panels.kt` TextPanel 底部加「局部样式」，写本地 style 随保存落 `text.runs`。
- 验证（Redmi 10X）：77.6 秒口播标准档 8 段 5.6 秒；01:50→01:44 后一步撤销回 01:50；HELLO 五字黄色加粗，工程 `runs` 正确。测试前把工程目录 `cp -r` 到 `/sdcard/concat-backup-0.2.84-1/`，测完 `cp` 三份工程文件还原（shell 对 Android/data 可读可写）；空字幕轨会残留 `t24` 之类空轨，还原文档后消失。
- APK 262,386,484 bytes（versionCode 16777812），已发 `https://github.com/Lanren152/Concat/releases/download/v0.2.84/Concat-0.2.84.apk`。

## 0.2.85 惯性滑动不再停掉刚起的播放（2026-12-14）
- 现象：时间轴滑很远后点播放，第一下播一下就停，第二下仍停，第三下才正常；日志（0.2.84）`play true` → `engine playing` → 4ms 后 `scrub pauses playback` → `play false`。
- 根因：横向拖动的惯性（`Timeline.kt` 的 `animateDecay` fling）在手指抬起后继续 `dragScrub` 一秒以上；用户点播放后，一次惯性 scrub 落到 `scrubTo` 的「播放中滑动即暂停」规则上。
- 修法：`Timeline.onScrub` 改为 `(seconds, live)`，手指 true、惯性 false；`EditorViewModel.scrubTo(seconds, live)` 在 `!live && playing` 时直接返回（不暂停也不 seek）；`Timeline` 收 `playing`，`LaunchedEffect(playing)` 开播即取消 fling 与补发 scrub。单参 `scrubTo` 语义不变。
- 验证（Redmi 10X）：远滑后立刻点播放，日志无 `scrub pauses playback`，连续播放 4.6 秒；播放中手指拖动仍暂停；随后点播放正常。
- APK 261,278,915 bytes（versionCode 16777813），已发 `https://github.com/Lanren152/Concat/releases/download/v0.2.85/Concat-0.2.85.apk`。

## 0.2.86 引擎自停不再让播放按钮说谎（2026-12-14）
- 用户追问第二下仍停、且进度条早已停下，排除惯性。第二机制：渲染线程 `at >= duration` 直接 `playback.pause()`，不经过 Kotlin 的暂停函数；界面 `playing` 不立即变，加上点播放后的 800ms 乐观窗口，按钮一直说「播放中」，下一次点击被当成暂停。
- 修法（只改 Kotlin，引擎仍 0.2.83）：新增 `seenPlay`，引擎确认播放过后 `agreeing` 直接成立，一停就信引擎、按钮当场回「播放」；`playAskedAt` 记播放起点，2.5 秒内、未到结尾（`at < loopAt - 0.2`）的自停 `refresh()+play()` 恢复一次（记 `resuming once`）；再停则播报「播放又停了，位置 X，全长 Y」并记 `engine stopped again`。正常到结尾不触发恢复。
- 验证（Redmi 10X）：普通播放/暂停正常；远滑后播放 3.7 秒无 `scrub pauses playback`；结尾播放从头开始；143.28→148.29 秒自然到结尾只有 `the preview reached the end`，无恢复行。
- APK 261,281,255 bytes（versionCode 16777814），已发 `https://github.com/Lanren152/Concat/releases/download/v0.2.86/Concat-0.2.86.apk`。

## 0.2.83 缩略图提速与换工程席位回收（2026-12-14）

- 烟测发现：1080p60 每 6 秒缩略窗口解码 3.4 秒；换工程后新预览出现 `no MediaCodec seat left ... decodes in software`（旧工程读者池占满 5 席）。
- 修法：`keyframe_tiles`/`seek_each` 加 `.at_a_glance()`（跳去块滤波与非参考帧）；`Api::close` 成功后 `close_idle(ZERO)` 释放空闲读者。
- 引擎重编 0.2.83，`.so` 125,218,616；APK 261,251,819（versionCode 16777811），已发 `https://github.com/Lanren152/Concat/releases/download/v0.2.83/Concat-0.2.83.apk`。
- 真机：清缓存后打开 1080p60 工程，窗口解码不再出现 ≥1.5 秒慢日志；先开 1080p60 再切工程，新预览 `seat 1/5` 拿回硬件席位；播放正常。未测：缩略图块状感、桌面端多工程并用。

## 0.2.87 播放中拖动不停播 + 起播位置对齐（2026-12-15）
- 用户报「播放中一拖时间轴就停」，确认是 0.2.85 留下的规则「播放中手指拖时间轴就暂停」；同时 0.2.86 实测发现的小毛病「快滑后立刻点播放，起播位置会跳一下」一并修（用户：「一起修复」）。
- **播放中拖动只跳位置、不停播放**：`EditorViewModel.scrubTo` 删掉 `if (playing) { note("scrub pauses playback…"); pause() }`，只更新 playhead / `_ui.position` 并走限流 seek；手指拖动、开头/−1 秒/+1 秒/结尾、跳转框、标记、字幕跳句行为一致。惯性 fling（`live=false`）在播放中仍被忽略，`Timeline` 的 `LaunchedEffect(playing)` 开播仍取消 fling 与补发 scrub。字幕面板跳句 `jump` 改为 `if (!editor.ui.value.playing) editor.togglePlay()`（以前靠 scrubTo 暂停再由 toggle 起播，现在播放中 scrubTo 不停，直接 toggle 会反过来暂停）。
- **起播位置对齐**：`seeks` 由 `Channel<Double>` 改为 `Channel<SeekReq(seconds, epoch)>`；`@Volatile seekEpoch` 在 `setPlaying(true)` 的 transport 锁内自增（点播放之前排队的 seek / 迟到的 `seekTrail` 全部过时被丢弃）；同锁内把引擎 `seek` 到 `playhead.value`（与 `shown.position()` 差 >0.05 秒时，记 `play starts at X, preview was at Y`）再 `play()`；seek 消费协程拿 transport 锁、只应用 `epoch == seekEpoch` 的请求；`change(seekTo)` 同步 `playhead.value`；起播位置由 `maxOf(playhead, ui.position)` 改为 `playhead.value`。
- 验证（Redmi 10X，引擎 0.2.83）：22-34 播放中拖时间轴、22-38 播放中前拖 +2.5 秒 / 后拖 −2.86 秒，均为单一 `play true`→`play false (announce=true)`，无 `scrub pauses playback`；6 轮快滑后立刻点播放（引擎滞后 1.5–5.1 秒），每轮 `play starts at … preview was at …` 对齐，起播后 Δ位置=Δ时间（误差 ≤0.02 秒），无 `resuming once`；结尾起播从头、近结尾自然到结尾、播放中 +1 秒都正常。未测：字幕跳句（工程无字幕轨）、列表滑块。
- APK 261,281,415 bytes（versionName 0.2.87，versionCode 16777815），已发 `https://github.com/Lanren152/Concat/releases/download/v0.2.87/Concat-0.2.87.apk`。

## 0.2.88 主轨吸顶与主轨磁性（2026-12-15）
- 用户报：素材移到画中画后跑到主轨上方；主轨应吸顶、其他轨都在主轨下方；主轨会空出一段不合适。确认方案（用户「对的，按照你的建议来」）：① 画布时间轴主轨固定第一行（轨多滚动时主轨不动），其他轨在主轨下方按引擎 index 升序（越往下越靠前），列表模式同序；② 移到画中画=从主轨抽出（后面主轨片段左移补位），画中画按原时间放好，其他轨不动；放回主轨=插到离它最近的接缝并顺延主轨后面片段；③ 主轨磁性：沿主轨拖动夹在前后邻居之间不留空不重叠，拖到其他轨合拢主轨，画中画拖到主轨=吸附接缝插入顺延；旧工程已有的洞不自动合拢；均一步撤销。
- **引擎 0.2.88**（`concat-doc` / `concat-api`）：`MoveClips { moves, ripple }`、`MoveClipsToNewTrack { moves, bottom, ripple }`（wire 默认 false）。`clips.rs`：`close_up`（被抽走的片段之后同轨左移补位）、`move_clips` ripple（异轨落到主轨：只把主轨起点 ≥ 新起点的片段右移让位，其他轨不动，`ripple(..., linked=false)`；离开主轨：主轨合拢并 `sweep_transitions`）、`move_to_new_lane` ripple（离开主轨同样合拢）。`place.rs` 新增 `Ed::main_lane(sequence)`＝最低有画面的轨、没有则最低轨，和客户端 `mainTrackIndex` 同规则（22-34 这类旧工程有空轨排在有画面的轨下面，不能用 `lanes().first()`）。`concat-doc` 新增 5 个单测（新轨合拢/留洞、落主轨让位且别的轨不动、离主轨合拢、空轨在画面轨下面时主轨判定），全量 `cargo test -p concat-doc` 通过。
- **Kotlin**：`Timeline.kt` 重写 `layoutLanes`（主轨钉在标尺下；其余轨按存储序排在下面；下方区域 `clipRect(restTop…)` 裁切，滚动量 `LaneLayout.scrollLimit`，末行下保留 `DROP_STRIP=44dp` 给拖到最下面新建轨用）；`mainTrackIndex` 旁新增 `mainPictures` / `mainFreeStart`（主轨片段夹在前后邻居之间，无后邻时不许右移留洞）/ `mainInsertStart`（吸附最近接缝）；长按拖动分支：主轨片段沿主轨夹紧、画中画拖到主轨吸附接缝、离开主轨带 ripple；拖到主轨上方夹回第 0 行；只有拖到最后一行下方才建新轨（`LaneTarget.NewTop`，`NewBottom` 删除）。`EditorViewModel.kt`：`move()` 统一算 `ripple` 与吸附，`mainFreeStart` 把人夹住时提示「主轨上的片段必须紧挨着…」；`toOverlay()` 画面离开主轨且主轨无旧音频时 `ripple=true`，提示「后面一段已前移补位」；`toMainTrack()` 用 `mainInsertStart` + `ripple=true`，提示「后面的片段已顺延让位」；`laneAllows` 去掉 NewBottom。`ConcatApi.kt` 三个命令加 `ripple` 参数；`FakeEngineBridge.kt` 同步 ripple 与主轨判定。`AccessibleTimeline.kt` 列表同序（主轨在前，其余升序）；`ClipTimingPanel` 的 上轨/下轨 改成屏幕方向（上轨=index−1，下轨=index+1；旧音频在主轨时从下轨去音频轨，无音频轨则 `NewTop`）。`EditorScreen.kt` 更新三处提示文案。
- **真机（Redmi 10X，引擎 0.2.88 `.so` 125,225,256）**：22-34（先备份 `/sdcard/concat-backup-0.2.88/2234/`）分割成 9.0s + 100.9s 后实测：画布主轨钉顶、其他轨在下；移到画中画 → 新轨 `t181`（栈顶，画布最下行）0–9s，主轨后段 9.0→0，总长 01:49→01:40，降噪层未动；放回主轨 → 插回主轨 0、后段 0→9.0，总长还原，一步撤销回到画中画态；列表模式主轨在上、视图轨在下；位置与时长面板 上轨/下轨 方向与屏幕一致（上轨 t182→t181、下轨回 t182；最前轨下轨禁用）；`input motionevent` 长按拖动：画中画拖到主轨→插 0 后段 9.0 顺延，主轨片段拖到画中画轨→主轨合拢 0，竖滑在钉住的主轨下方滚动，画中画拖到底部条→新建 `t183`（最前），画中画横拖到 1.0s，主轨片段横拖不动不留洞，位置与时长「右移」对主轨无效（JSON 未变）。测完 22-34 三个工程文件已从备份还原（md5 4066631ca82ffd6713ef030024844179）。`gradlew testDebugUnitTest` 通过。
- APK 315,036,896 bytes（versionName 0.2.88，versionCode 16777816；包内带工作区 `assets/ms-voices` 语音包，未压缩 213MB；比 0.2.87 的 261,281,415 大 54MB，大小差异未逐项核对），已发 `https://github.com/Lanren152/Concat/releases/download/v0.2.88/Concat-0.2.88.apk`。未测：普通新工程（主轨本就在最底层）上的拖动；双指缩放时间轴；读屏路径；旧工程原有空洞不自动合拢。
## 0.2.89 大文件导入不再白白压缩（2026-12-15）
- 用户报：导入 14:40、200 多兆的 1080p 视频，一直停在「正在导入／过大，压缩到 1080p／第 1 个，共 1 个／0%」。根因：旧逻辑只看文件 >200MB 就重编码成 1080p，不看分辨率，1080p 源也白压几分钟；导入框的百分比只算已完成的文件数，压缩期间永远是 0%。
- **新规则**（`media/ImportRules.kt`）：字节数 >200MB **且** 画面短边 >1080p 才压缩；1080p 及以下大文件原样直接导入。`videoShownSize()` 用 `MediaMetadataRetriever` 读宽高与 rotation（90/270 交换），`targetSize()` 短边缩到 1080、两边取偶数。新增 `ImportRulesTest` 7 个单测（1080p 大文件不压、4K 大文件压、4K 小文件不压、刚好过线、未知尺寸不压、rotation、目标尺寸）。
- **压缩进度与取消**（`EditorViewModel.compressVideo`）：订阅 `api.events`（`CoroutineStart.UNDISPATCHED` 先订阅再 `exportRun`，`early` 缓冲 job 名回来前的事件），`ApiEvent.Progress` → `Importing.fraction`（节流 1%），导入框显示「压缩中」+ 真实百分比；`EditorScreen.kt` 进度条与百分比读 `fraction`，没有压缩时仍按文件数。取消/异常时 `exportCancel` 并删半成品输出与临时工程目录；新拷贝的素材用 `unplaced` 记账，取消或失败在落轨前删掉，不留在媒体目录；压缩成功删新拷贝的原大文件（复用的共享文件保留），提示「已导入 N 个素材（1 个压缩到 1920×1080，省 X）」；压缩失败退回导入原文件。
- 只改 Kotlin，引擎 `.so` 沿用 0.2.88（`src/Cargo.toml`/`Cargo.lock` 版本号 0.2.89）。真机（Redmi 10X，新建 16:9 测试工程）：262,562,718 bytes / 80 秒 1080p → 直接导入（01:20 落轨，约 2.5 秒，无压缩框）；269,194,170 bytes / 24 秒 4K → 显示「正在压缩到 1080p」进度 0%→39%→完成，产出 18,158,466 bytes 1080p，时长 01:20→01:44，原 4K 拷贝已从媒体目录清掉；压缩到 4% 时取消 → 提示「已取消，没有导入」，媒体目录无残留。测试工程已用 App 内删除；用户工程 22-34 md5 未变（4066631ca82ffd6713ef030024844179）。测试机 `/sdcard/Download/` 暂留 concat-big1080.mp4、concat-big4k.mp4 两个测试视频（待用户确认删除）。
- APK 262,417,413 bytes（versionName 0.2.89，versionCode 16777817），已发 `https://github.com/Lanren152/Concat/releases/download/v0.2.89/Concat-0.2.89.apk`。未测：真机 14 分钟级别超长压缩、压缩中接电话/切后台（仅代码路径）、多文件混合压缩的百分比（按单文件）。

## 0.2.90 剪口播独立成工具并支持手工勾选，三个编辑与播报开关（2026-12-15）
- 用户拍板 0.2.89 方案并补充：「剪口播除了自动之外，手工一定要能干预，说了好几遍的句子可以只保留自己想要的」。本轮做完方案里的三块：剪口播独立工具 + 手工勾选、移动后继续播放开关、播报/浮窗开关。
- **工具栏拆出「剪口播」**：底部 6 格平分（添加素材 / 剪口播 / 字幕 / 文字朗读 / 降噪 / 画布与项目，`TOOLBAR_CELLS = 6`，`ToolButton` 横向 padding 6→2dp；带返回键时 5 格或 4 格）；选中主轨视频时「更多工具」也有入口；`Panel.TalkCut` + 新文件 `ui/editor/TalkCut.kt`（`TalkCutViewModel` / `TalkCutSheet`），`startTool = "talkcut"` 可直达。字幕面板不再管剪停顿/水词：移除 `SilenceDialog`、`cutSilence` / `cutFillerCaptions` / `cutCaptionGaps` 及整理页的 剪掉静音 / 剪掉空档 / 删水词 行（整理页只剩 按标点断句 / 清理标点 / 批量替换）；字幕句子列表表头新增红字「删除全部字幕」→ 确认框「删掉字幕轨上的 N 句字幕？画面和声音不动，删完可以一步撤销。」，`deleteAllCaptions()` 只删字幕轨片段，一步撤销。
- **剪口播 · 按声音剪停顿**（不看字幕、不走 ASR）：灵敏度 保守 −35dB / 标准 −30 / 激进 −25；最短停顿 0.5 / 0.8 / 1.2 秒（默认 0.8）；两边各留 0.15 / 0.3 / 0.5 秒（默认 0.3，旧版固定 0.15）；有选中片段时可选 范围 整个主轨 / 当前片段。「检测停顿」→ 逐段列表（第 N 段 · 时间 起 · 时长，带勾选框，读屏「已勾选剪掉，点按保留 / 保留，点按剪掉」），默认全选，可单段点按取消，全选 / 全不选，底部「剪掉勾选的 N 段」；改任一参数清空检测结果，需重新检测。走 `editor.findSilence(onlyClip, decibels, minPause, keep)` → `Silence.plan`。剪切走 `editor.cutRanges(label, spans, done)`：`Commands.batch(cutRange…)` 所有轨一起前移，一步撤销。
- **剪口播 · 转写后剪口播**：手机端 ASR（SenseVoice / Qwen3，`SherpaAsr`）只生成工作文稿，不建字幕轨；`CaptionSegment` 新增 `words: List<CaptionWord>`（Sherpa token 起始时间 → 词区间，`SherpaAsr.split/wrap` 按词计时间），映射 `clip.start + t / speed`；带变速曲线的片段跳过并提示。纯逻辑在新文件 `media/TalkCut.kt` + 10 个单测（`TalkCutTest`），UI 状态/交互在 `ui/editor/TalkCut.kt`：
  - 停顿：相邻词间隙 ≥ 最短停顿 且剪后 ≥ 0.05 秒，两端各留「两边各留」；改 最短停顿 / 两边各留 即重算停顿并全选新停顿（词上的勾选保留）。
  - 水词：单字（嗯 呃 额 啊 哎 唉 哦 噢 喔 呀 诶 欸 唔 咦 嘿 哈）只在句首 / 标点后 / 停顿后或紧邻已标水词时标；短语（那个 这个 就是说 然后呢 那什么 对不对）要求前后都安静。
  - 重复：相邻词序列 n-gram 重复（n≤4、跨度≤3 秒）标前一份、保留后一份；单字重复只对虚词开头字或明显慢读生效（避免「看看」「慢慢」误伤）；相邻 ≤0.02 秒 的区间合并。
  - 文稿逐句卡片：每句有「整句」开关（点按 全标 / 全不选，说了几遍的句子可只勾不想要的那几遍）；每个词是独立可点块（已勾选红底 + 删除线），每个停顿是独立胶囊（已勾选强调色）；顶部分类 chip 水词 N / 重复 N / 停顿 N 可整类开或关，「全不选」；摘要实时「已勾选 N 段，将剪掉 X 秒。」；`试听第一处` 跳到第一段起播；`剪掉 N 段` 一次批量 `cutRange`（一步撤销），随后 `clearAfterCut()` 清空文稿回到开始（时间轴已变）。
- **设置 → 编辑与播报**（新文件 `EditorPrefs.kt`，SharedPreferences `editor-prefs`，默认全开；读屏 `Role.Switch`，带状态描述）：①「移动素材后继续播放」：关掉后，正在播放时拖动 / 移动、移到画中画、放回主轨、换前换后都会暂停（`change(label, seekTo, pauseAfter)` 里 `pauseAfter = true` 的调用点：`move` / `swapWithNeighbor` / `toOverlay` / `toMainTrack`）；②「操作播报（屏幕朗读）」：`say()` 除 Toast 外向 `ViewModel.announcements`（`MutableSharedFlow`，extraBufferCapacity 32，`tryEmit`）发一份，`EditorScreen` 收集后调 `View.announceForAccessibility`，屏幕上不出现浮窗；③「屏幕浮窗提示」：`say()` 的 Toast，关掉后只走读屏播报。播放/暂停/自然结束的播报改为带区间：「从 X 播放到 Y」（Y 为编辑结尾）、「已暂停，从 X 到 Y」（开始时与暂停点相同则只说「已暂停，X」）、「已到结尾，从 X 到 Y」（`playStartedAt` 记起播位置；媒体音量为零时仍带「手机媒体音量是零，按音量键调大」）。
- 只改 Kotlin（引擎 `.so` 沿用 0.2.88；`src/Cargo.toml` / `Cargo.lock` 版本号 0.2.90）。`gradlew testDebugUnitTest` 全过（TalkCutTest 10、ImportRulesTest 7、SilenceTest 7、CaptionTextTest 7、SubtitleTextTest 4、EdgeDrmTest 1，共 36 项）。
- 真机（Redmi 10X，新建 16:9 工程，导入相册 1920×1080 口播 1:49.9）：设置页三开关显示正确，`editor-prefs.xml` 写入 `toast_hints` / `announce_actions` / `continue_play_after_move`；浮窗提示关时剪口播后无 Toast。按声音剪停顿：默认档检测出 7 段共 4.0 秒（00:14.09 起 0.4 / 00:28.16 起 0.3 / 00:38.05 起 0.8 …）；点掉第 2 段 → 已勾选 6 段 3.7 秒；全不选 → 0 段按钮置灰；重新全选 → 剪掉 7 段，全长 01:49.9→01:45.7，一步撤销回 01:49.9。转写后剪口播：SenseVoice 转出 47 句；自动标出 重复 4（「一个」「非常」各 2 字）与 停顿 8（「停顿 0.9 秒」「1.4 秒」「1.2 秒」「1.1 秒」「1.3 秒」等胶囊），已勾选 10 段 4.2 秒；点词「想」→ 11 段 4.3 秒；整句 47 → 12 段 7.4 秒（整句按钮变强调色、整句字块变红），再点取消回 11 段 4.3 秒；停顿类关 → 3 段 0.6 秒；重复类关 → 1 段 0.1 秒；全不选 → 「还没有勾选要剪的地方：点词、点停顿、或点整句切换。」按钮置灰；重复类开 → 2 段 0.5 秒；最短停顿改 0.5 → 17 段 5.1 秒；两边各留改 0.5 → 6 段 1.4 秒；恢复 0.8 / 0.3 → 10 段 4.2 秒；试听第一处跳到 00:16 起播；剪掉 10 段 → 01:49.9→01:45.7，一步撤销回 01:49.9。字幕面板：整理页只剩 按标点断句 / 清理标点 / 批量替换；转写 47 行放入字幕轨 → 删除全部字幕确认框 → 字幕轨 47→0 句、全长仍 1:49.9 → 一步撤销回 47 句。移动素材后继续播放：关 → 播放中（00:54）「更多工具 → 移到画中画」立即暂停（走带变播放键）；开 → 同样操作继续播放（暂停键、01:42 仍在走）。面板收起时列表只露 1–2 行，点右上展开箭头看全。测试工程已用 App 内菜单删除；用户工程未打开未改动。
- APK 261,371,415 bytes（versionName 0.2.90，versionCode 16777818），已发 `https://github.com/Lanren152/Concat/releases/download/v0.2.90/Concat-0.2.90.apk`。未测：真 TalkBack 耳听区间播报与浮窗关闭后的读屏效果（只核了代码路径与开关）；时间轴手指拖动释放触发 `move` 的暂停（用 移到画中画 验证了同一条 `pauseAfter` 路径）；水词自动标记（该视频没检出，只在单测覆盖）；Qwen3 模型；带变速曲线片段的跳过提示。

## 0.2.91 主轨剪接点可回拉：拖过邻段改为滚动裁剪（2026-12-15）
- 用户反馈：一段视频拆成两段后两段都能再缩短，但「拉住第二段的头部往左拖」或「拉住第一段的尾部往右拖」拉不长，期望总时长不变时拖的那段变长、邻段让出。根因：主轨 0.2.88 起紧密排列，旧 `trimRange` 和引擎 `trim(ripple=false)` 都不许过邻段边界，紧贴的两段可动空间为 0。
- 做法（只改 Kotlin，不改引擎）：新文件 `ui/editor/MainTrim.kt`——`MainTrim.plan(view, clip, edge)` 算出手柄可动区间 `[low, high]`、到邻段的空隙 `gap` 和让位的邻段 `partner`；`TrimPlan.steps` 把一次拖动拆成 1~2 步：拖过空隙且继续拉长时，先剪邻段让出 `extra` 秒（头往左拉：前段 `end -extra`；尾往右拉：后段 `start +extra`），再剪本段（`start -d` / `end +d`），总时长不变。只对主轨、视频/音频、恒定正向速度（`speedCurve` 为空）的片段回拉；素材源余量按引擎口径：头部 `spare = sourceStart / speed`，尾部 `spare = (mediaLength - sourceStart)/speed - duration`；邻段最短留 1/60 秒；带空隙先填空隙再动剪接点；往内缩（变短）永远不回拉；变速曲线、倒放、图片、其他轨不回拉。
- `EditorViewModel.trim`：在 `change("裁剪")` 里按当前视图现算 plan，单步 `Commands.trimClip`，两步 `Commands.batch`（一步撤销）。
- `Timeline.kt`：手柄拖动范围改用 `MainTrim.plan`；拖动预览 `DragPreview` 多带 `partnerId/partnerStart/partnerDuration`，拖过剪接点时邻段预览同步缩短/让位；`drawLane` 把被带着缩短的邻段一起预览（头部被裁时同步前移 `sourceStart`）。
- 单测：新 `MainTrimTest` 12 项（前段尾右拉、后段头左拉、变短不回拉、空隙先填、素材余量、邻段 1/60 地板、文件尾部无余量不回拉、其他轨不回拉、变速曲线不回拉、2 倍速余量减半、阈值内不动、尾部无余量不滚）。`gradlew testDebugUnitTest` 共 48 项全过。
- 真机（Redmi 10X，新建 16:9 工程，导入 1:20 测试视频，在 40 秒处分割）：
  - 后段头左拉（选中后段、播放头在 40，画布手柄左拖）→ 素材一 [0, 38] 38 秒、素材二 [38, 1:20] 42 秒，总长 1:20 不变；一步撤销回 40/40。
  - 前段尾右拉（选中前段、手柄右拖）→ 素材一 [0, 41.5] 41.5 秒、素材二 [41.5, 80] 38.5 秒；一步撤销回 40/40。
  - 先缩短后段头 1 秒留 1 秒空隙，再把后段头左拉 2 秒 → 先填 1 秒空隙再滚动 1 秒：素材一 39 秒、素材二 41 秒；一步撤销还原。
  - 位置与时长面板的「片段开头延长 0.5 秒」连点 3 次（当时空隙 1 秒）→ 素材一 39.5 秒、素材二 40.5 秒（先填 1 秒空隙再滚 0.5 秒）。
  - 退出工程重开，回拉结果已保存（39.5 / 40.5）。
  - 测试工程已用 App 内菜单删除；用户工程未打开未改动。
- APK 261,376,555 bytes（versionName 0.2.91，versionCode 16777819），已发 `https://github.com/Lanren152/Concat/releases/download/v0.2.91/Concat-0.2.91.apk`。未测：拖到素材源边界/邻段 1/60 秒地板时的实机手感（单测覆盖）；变速曲线/倒放片段在真机不回拉；其他轨不回拉；真 TalkBack 下拖动预览朗读。

## 0.2.92 剪段端点落在片段接缝 1/60 秒内不再报 Overlap（2026-12-15）
- 用户反馈（截图）：编辑中弹出英文提示 `That edit would leave the project broken: c116: Overlap { with: c184 }.`。根因：`cutRange`（剪口播的两种模式、字幕「连同视频剪掉」都走它，`EditorViewModel.cutRanges` / `cutCaption`）把剪段转成整条批处理时，若 `from`/`to` 落在任一轨某片段起点或终点 ±1/60 秒以内，引擎 `cut_range` 里的 `split_one(id, at, MIN_LEN.dur())` 因 `MIN_LEN` 余量拒绝切开，原片段仍跨着边界；随后 `to` 之后的片段整体左移 `span`，与未切开的片段重叠，提交校验报 Overlap 并把整次剪段撤销。剪口播面板点「剪掉 N 段」后立即关闭并清掉勾选，所以失败只表现为回到主界面弹一条英文提示。与 0.2.91 的回拉无关（4000 组随机 trim 批量验证无 Overlap）。
- 修复（引擎 `src/crates/concat-doc/src/commands/clips.rs` `cut_range`）：切分改用零余量 `TickDur::ZERO`，任何严格在片段内部的刻度都能切开；切点离片段边缘不足 `MIN_LEN` 的边角小片同时丢掉（`from` 左侧产生的头片、`to` 右侧产生的尾片），不留碎屑也不产生重叠；其余取走中间、左移后续的逻辑不变。只改引擎，Kotlin 无改动（`src/Cargo.toml` / `Cargo.lock` 版本号 0.2.92）；引擎用 `./build-rust.sh release aarch64-linux-android` 重建（10 分钟），`libconcat_mobile.so` 125,224,472 bytes（原 0.2.88 的 125,225,256）。
- 测试：`concat-doc` 新增 `a_cut_a_hair_inside_a_clip_edge_splits_cleanly`（切点距接缝 5ms 的起点侧与终点侧各一例，断言切后片段区间），`cargo test -p concat-doc` 全过（lib 84、commands 71、model_rules 24 等）。`gradlew testDebugUnitTest` 48 项全过。
- 真机（Redmi 10X，新工程导入 1:20 测试视频，在 40 秒处分割；推入 48 字节 SRT `00:00:40,005 --> 00:00:41,500` 并在字幕面板导入，得到起点 40.005 秒的字幕一句；点该句「连同视频剪掉」）：0.2.92 剪掉成功、无报错，全长 1:20→1:18.5，素材一 [0, 40] 40 秒、素材二 [40, 1:18.5] 38.5 秒（40.005 起点与 40 接缝间 5ms 边角随剪段去掉）。随后画布手柄右拉回拉正常（素材一 40→40.9 秒、素材二 38.5→37.6 秒，总长 1:18.5 不变）。测试工程已用 App 内菜单删除；测试机 `/sdcard/Download/boundary.srt`（48 字节）未清；用户工程未动。
- APK 261,378,527 bytes（versionName 0.2.92，versionCode 16777820），已发 `https://github.com/Lanren152/Concat/releases/download/v0.2.92/Concat-0.2.92.apk`。未测：用户那些工程里下一次剪口播（复现得靠与接缝只差几毫秒的随机剪点，真机用 5ms SRT 构造验证）。

## 0.2.93 剪口播转写列表读屏：整句一个焦点，词和停顿只念自己（2026-12-15）
- 用户反馈：剪口播转写后每个字都是一个焦点（这点接受），但每个字还重复念同一段提示（「保留，点按剪掉 / 已勾选剪掉，点按保留」，再叠加复选框状态）；要求去掉重复提示，每一段（整句）做成第一层焦点，段内每个字是第二层焦点。
- 改 `ui/editor/TalkCut.kt`：句首整行（序号 + 时间 + 「整句」胶囊）合并为一个 `toggleable` 焦点，`contentDescription = "第 N 句，mm:ss，整句：<整句文字>"`（时间用 `shortTimecode`，文字走新 `TalkCut.lineText(words, first, last)`：中文词直接拼接，相邻英文/数字之间补空格）；`WordPiece` 只念词本身（`word.text.trim()`，标点仍不占焦点）；`PauseChip` 念「停顿 X 秒」；三处状态改 `stateDescription`（「保留」/「已勾选剪掉」），去掉「点按剪掉 / 点按保留」与词上的「第 N 句」前缀。按声音剪停顿模式的 `CutRow` 同样去掉重复提示并改 `stateDescription`。
- 读屏顺序：第 1 句整句 → 该句各词、停顿逐个 → 第 2 句整句 → …。`media/TalkCut.kt` 新增 `lineText`，`TalkCutTest` 新增 2 个单测（中文拼接、英文补空格）。
- 只改 Kotlin，Rust 引擎与 `.so` 未重编（沿用 0.2.92，125,224,472 bytes）。`gradlew testDebugUnitTest` 50 项全过；真机 Redmi 10X（临时工程 + 3 句 TTS 测试视频 `talkcut-a11y.mp4`，SenseVoice 转写出 2 句 10 个单字 + 2 处停顿）：`uiautomator` 核对整句节点「第 1 句，00:00，整句：你好这室内置语音测试」、词节点只念单字（「你」「好」…）、停顿节点「停顿 1.6 秒」，顺序为整句→词→停顿→下一句；点词与点整句行 `checked` 正确翻转、汇总行变「已勾选 3 段，将剪掉 4.1 秒。」；点「剪掉 2 段」后 9.3 秒→7.2 秒分三段；按声音模式 `CutRow` 文案「第 1 段停顿，00:02.07 起，长 1.0 秒」。**未耳听核对 `stateDescription` 的实际发音**（`uiautomator` 不导出该属性），节点 `content-desc` 与 `checked` 已核对。测试工程已删（首页回 6 个）；`/sdcard/Download/talkcut-a11y.mp4` 留在测试机（guard 拦截删除命令）。
- APK 261,379,251 bytes（versionName 0.2.93，versionCode 16777821），尚未发 GitHub Release。

## 0.2.94 剪口播出结果自动展开看板，整句读屏去掉时间和「整句」（2026-12-15）
- 用户反馈（真机截图 + 读屏）：① 转写完成后剪口播面板还停在折叠高度，结果列表被挤没，要手动点展开，应自动展开；② 整句朗读「第 1 句，00:01，整句：呢不仅仅是一天的结束还是第二天最好的投资」太啰嗦，改成「第 1 句：呢不仅仅是一天的结束还是第二天最好的投资」（状态「保留 / 已勾选剪掉」不变）。
- 自动展开：`TalkCutSheet` 新增 `onExpand` 参数，`hasResults = (mode==0 && 检测到停顿) || (mode==1 && step==Ready)`，`LaunchedEffect(hasResults)` 为真时回调；`EditorScreen` 传 `onExpand = { panelExpanded = true }`，面板切到 620dp 展开高度（转写完成、重新打开有结果的面板、按声音剪停顿检测出停顿都会展开）。
- 读屏：整句 `contentDescription` 改为 `"第 N 句：$sentence"`，去掉 `shortTimecode` 时间和「整句」二字（`shortTimecode` 导入已删）；视觉上的序号与时间码不变。
- 只改 Kotlin（`ui/editor/TalkCut.kt`、`EditorScreen.kt`），引擎与 `.so` 未重编。`gradlew testDebugUnitTest` 50 项全过；真机 Redmi 10X（临时工程 + `talkcut-a11y.mp4`）：转写完成后自动变展开高度（顶栏按钮变「还原面板高度」、预览收起、三句列表可见），节点文案「第 1 句：你好这室内置语音测试」；按声音剪停顿模式先折叠再点「检测停顿」，出结果后同样自动展开，行文案「第 1 段停顿，00:02.07 起，长 1.0 秒」「第 2 段停顿，00:05.26 起，长 1.1 秒」。测试工程已删（首页回 6 个）。
- APK 261,380,167 bytes（versionName 0.2.94，versionCode 16777822），尚未发 GitHub Release。

## 0.2.95 主轨裁剪改为顺延：拖长哪段只加长哪段，后面的整体后移（2026-12-15）
- 用户反馈：分割后想把第一段往后延长或第二段往前延长，仍然做不到，并且会覆盖到另一段（第一段往后延长盖到第二条、第二条往前延长盖到第一条）。0.2.91 的滚动裁剪（邻段让位、总时长不变）被否定。确认规则：**顺延**——主轨上拖长任意一段（左端往左或右端往右），该段用自己原片多出的画面变长 δ，原位于它旧结尾及之后的所有片段整体右移 δ（其他轨的字幕/画外音跟随联动），前面的片段内容不变、无需空位；第二段的左边界仍紧贴第一段结尾的接缝，往前延长 = 素材起点往左退 δ、整段变长、右端和后面一起顺延。缩短反过来：该段变短，后面的整体往前贴紧。上限只看原片余量（头 `sourceStart / speed`，尾 `(mediaLength - sourceStart) / speed - duration`，图片不限）。两段取自同一原片时多出的画面会与另一段重复，这是保住另一段不动的必然结果。
- 实现：只改 Kotlin，引擎未重编（沿用 0.2.92 的 `.so`，其 `trimClip` 的 `ripple=true` 早已实现起点不动、后面平移与联动轨，且有 Rust 单测 `a_tail_trim_with_ripple_closes_up`、`a_head_trim_with_ripple_keeps_the_start`）。`ui/editor/MainTrim.kt`：`TrimPlan` 去掉 `gap`/`partner`，新增 `ripple: Boolean`；`MainTrim.plan` 主轨 `ripple=true` 只按源余量与 1/60 秒下限给 `low`/`high`（不再夹邻段、不再分两步 roll），非主轨保持原样止于邻段；去掉恒定速度/曲线/图片的回拉限制。`ui/editor/EditorViewModel.kt` 的 `trim` 改成单条 `Commands.trimClip(clipId, edge, delta, ripple = plan.ripple)`，一步撤销。`ui/editor/Timeline.kt`：`DragPreview` 的 partner 字段换成 `sourceStart` + `shiftFrom`/`shiftBy`；主轨拖动预览片段变长/变短、头拖时预览源起点跟着移动，并同步平移旧结尾之后的片段；主轨手柄吸附改为对移动的右端（尾=end+delta，头=end−delta）；`trimPreview` 相应改写。面板按钮（开头−/开头+/结尾−/结尾+）走同一 `trim()`，自动获得顺延。
- 验证：`gradlew testDebugUnitTest` 50 项全过（`MainTrimTest` 12 项重写为顺延语义：首段尾右延、次段头左延、主轨缩短、头源余量、尾源余量、源起点不可再前、文件尾不可再后、非主轨止于邻段、变速曲线仍顺延、2x 源余量、图片双向不限、阈值内不动）。模拟器 hapi-a36（`-Pabis=x86_64` 编译，APK 无原生库，debug 回退内存引擎 `FakeEngineBridge`，顶部明示「内存引擎：未包含原生库」）：新建 16:9 工程导入 `imp.mp4`（9 秒）并在 4 秒处分割，`位置与时长` 面板步长 0.5 秒 + `adb input swipe` 拖画布手柄，结果：① 素材一「结尾+」一次→素材一 0–4.5（4.5 秒）、素材二 4.5–9.5（5 秒不变）、全长 9.5 秒；② 选素材二「开头+」一次→素材一 0–4.5 不动、素材二 4.5–10（5.5 秒）、全长 10 秒；③ 拖素材二左手柄往左 0.5 秒→素材一 0–4.5 不动、素材二 4.5–10.5（6 秒）、全长 10.5 秒；④ 拖素材一右手柄往右 0.5 秒→素材一 0–4.5（4.5 秒）、素材二 4.5–10.5（6 秒不变）、全长 10.5 秒；⑤（顺带）拖素材一头部往右 0.5 秒→素材一 0–4（4 秒）、素材二 4–10（6 秒不变，整体左移贴紧）、全长 10 秒。列表时间轴读到的区间与「作用于」行一致。模拟器测完已 `emu kill`，未动用户手机；测试工程建在模拟器内。真机未测。
- 只改 Kotlin（`ui/editor/MainTrim.kt`、`ui/editor/EditorViewModel.kt`、`ui/editor/Timeline.kt`、`ui/editor/MainTrimTest.kt`）与版本号（`src/Cargo.toml` / `src/Cargo.lock` 0.2.95，Rust 未重编）。APK 261,379,767 bytes（versionName 0.2.95，versionCode 16777823），尚未发 GitHub Release。

## 0.2.96 界面收口：片段槽位统一、字幕面板二级子页、展开语义与字体半高弹层（2026-12-15）
- 背景：曹大人转来 `docs/UI_INVENTORY_0.2.95.md`（只读盘点，未提交）后拍板按建议收口界面口径。七条漂移里 5 条按代码认账写进 `UI_CONSTITUTION.md` v2.0 与 `UI_STYLE.md`（项目底栏 6 槽、展开名单 9 个、延迟提交名单补 定格画面/转场时长、收口钮统一「完成」、`整轨字幕` 统一叫 `字幕`）；字体选择在章程里属半高弹层而代码是 AlertDialog，改为半高弹层；真正要改的代码是片段槽位（仅文字）、字幕面板子页化、展开钮 `stateDescription`。
- 片段核心四槽（`ui/editor/EditorScreen.kt` `toolsFor`）：核对 0.2.95 代码，视频/图片/音频/贴纸已是跨类型固定语义（视频四槽＝分割片段/位置与时长/片段声音/删除片段，画面裁剪在更多；盘点文档视频那格写反了）；只有普通文字把「分割片段」挤在槽 2 导致「删除片段」进更多。现文字四槽＝改字与样式/位置与时长/朗读这段/删除片段，「分割片段」移入更多（剪辑与素材）。
- 展开钮状态（`ui/components/Components.kt`）：`IconAction` 新增可选 `state`；`ToolPanel` 展开/还原钮 contentDescription 仍「展开面板 / 还原面板高度」，补 `stateDescription`「标准高度 / 已展开」。
- 二级子页返回槽（`Components.kt` `ToolPanel(onBack=)`）：标题左侧新增 `IconAction(ChevronLeft, "返回上一级")`，仅子页传入。
- 字幕面板拆二级子页（`ui/editor/Captions.kt`）：顶层默认显示句子列表，头行新增「整轨」入口（读屏「整轨：全部字幕的样式、整理与识别导入」）；进入后标题变「整轨」带返回槽，内部三枚 tab「识别与导入 / 全部字幕样式 / 全部字幕整理」（每次进入默认样式页），系统返回键先退子页回句子列表再关面板；空字幕轨仍直接显示识别设置；转写 Hearing / Review 进度与核对时隐藏子页头（返回即关面板，任务继续）。`CaptionList` 新增 `onWholeTrack`。
- 字体选择 `FontPickerDialog` 由 AlertDialog 改为 `ModalBottomSheet` 半高 72%（标题「字体」+ 右上「完成」，内容保持 正在读取… / 共 N 款 + OptionRow）；调用方 `Captions.kt`、`Panels.kt` 不变。
- 文档：`UI_CONSTITUTION.md` 升 v2.0（项目层 6 槽、1.3 槽位表与固定语义、展开名单、延迟确认、返回槽、命名表、效率预算与剪映对照数字、第 9 节 0.2.96 修订记录）；`UI_STYLE.md` 同步 6 格、槽位语义、「字幕 → 整轨」路径、延迟提交名单；`ACCESSIBILITY.md` 补第 27 条。只改 Kotlin，引擎与 `.so` 未重编。
- 验证：`gradlew testDebugUnitTest` 50 项全过；真机小米 14 测试机（无线 adb `192.168.31.84:41791`，1080×2400 override，Android 17；本轮 Redmi 10X 未连接）：安装 0.2.96 后新建临时工程导入 `talkcut-a11y.mp4`——选中视频片段底栏为 取消选中/分割片段/位置与时长/片段声音/删除片段/更多 19；新建文字片段（输入 hello）底栏为 取消选中/改字与样式/位置与时长/朗读这段/删除片段/更多 6，更多里有「分割片段」；文字面板点「字体：默认」打开半高弹层（标题「字体」、完成、「共 37 款，超出 6 款收进「更多」。」+「更多 34」），点完成关闭；用字幕面板转写 3 句放入后重开：顶层只显示句子列表与「整轨」入口、无内部 tab；点整轨后标题「整轨」+「返回上一级」+ 三 tab，样式（模板/字体）、整理（按标点断句/清理标点/批量替换）、识别与导入（识别哪一段的声音/语音模型/位置/大小）三页内容与切换正常，点返回槽与系统返回键都回到句子列表；展开面板→顶部变「还原面板高度」且自动重排。`stateDescription` 不体现在 `uiautomator` 导出里，未耳听。临时工程已删，设备首页回到原有 1 个工程；`/sdcard/Download/talkcut-a11y.mp4` 留在该测试机。
- APK 261,385,607 bytes（versionName 0.2.96，versionCode 16777824），尚未发 GitHub Release。

## 0.2.97 剪口播并缝：删词/停顿之间的无信息空隙一起剪掉；时间轴接缝转场按钮窄片段不显示（2026-12-15）
- 用户反馈（截图 + 追问）：用剪口播转写后去水词/重复词，主轨中间留下一串零点几秒的小片段，试听后大多没有信息增量。根因：`TalkCut.spans` 按每个勾选项自己的识别起止单独剪（词 `word.start..word.end`，停顿 `前词.end+keep .. 后词.start−keep`，`keep` 默认 0.3），剪区间只在相距 ≤0.02 秒时合并；两刀之间 0.02 秒以上的静音、气口声和 0.3 秒保留边距各自留下成一个片段，引擎只丢不足 1/60 秒的残片。时间轴每两个紧贴画面片段的接缝都画 22dp 白色转场按钮，窄片段被按钮重叠盖住，点中心会打开转场面板；`buttonAt` 还不检查 `selected`，按钮隐藏后命中区仍在。
- 实现（只改 Kotlin，引擎沿用 0.2.92 的 `.so`）：`media/TalkCut.kt` 的 `spans` 改为并缝 + 外扩——新增私有 `CutPiece(from,to,padLeft,padRight)` 记录每条剪区间；相邻两段剪区间之间若没有任何未勾选的实词（标点、零时长词不算），并成一段连空隙一起剪，空隙里有保留词不并；词边界朝静音外扩 `WORD_PAD = 0.06` 秒，用相邻保留词的起止钳住、不越过保留词；停顿边界 `padLeft/padRight = false`，保留用户选的 `keep` 边距，紧挨另一刀时被并缝吃掉。面板“已勾选 N 段，将剪掉 X 秒”、试听第一处与实际 `cutRanges` 共用这份 spans。
- `ui/editor/Timeline.kt`：新增 `CUT_ROOM = 44.dp` 与共享判定 `cutButtonX(pictures, i, selected, x, minWidth)`：接缝两侧画面片段紧贴、均未被选中、且各自在屏宽上 ≥44dp 才返回接缝中心；`drawMainExtras` 画按钮与 `buttonAt` 命中都只认它（`buttonAt` 新增 `selected` 参数）。窄片段上不再画按钮、也不吃点击；选中相邻片段后接缝处不再有隐藏命中区。
- 验证：`gradlew :app:testDebugUnitTest` 56 项全过（`TalkCutTest` 12→18 项：更新“相接词与停顿并缝”用例，新增水词聚簇并缝+外扩、保留词隔断+外扩止步、停顿与近旁词并缝且保留外侧边距、两侧都有保留词的停顿边距不变、外扩止于下一保留词、标点不阻断并缝）。备用机 Redmi 10X（USB `kjey9tbedaqgyl6d`，0.2.97）：临时工程导入 `talkcut-a11y.mp4`（9.3 秒）→ 剪口播 → 转写后剪口播（SenseVoice）→ 勾选第 1 句末字“试”和第 2 句首字“你”，两处停顿保持默认勾选 → 摘要“已勾选 2 段，将剪掉 3.2 秒”（旧算法按各自区间为 4 段，中间 0.3 秒空隙会留下成片段）→ 剪掉后全长 6.1 秒，列表时间轴主轨为 3 段（1.7 / 2.1 / 2.3 秒），没有零点几秒碎片；画面时间轴该接缝显示一个白色转场按钮（两侧 1.7/2.1 秒都够宽），其余在屏外。临时工程已删，首页回到 6 个工程。窄片段隐藏按钮只在编译与静态层核对，未在真机造窄片段点按。
- 说明：无线连接的手机（192.168.31.84:41791）在收到“用备用机”指示前误装过 0.2.97 并启动过一次，之后未再操作；真机验证全在 USB 备用机 Redmi 10X 上做。APK 261,388,891 bytes（versionName 0.2.97，versionCode 16777825），尚未发 GitHub Release。

## 0.2.98 重构、性能、新功能与模型升级收口 / GitHub 发布（2026-12-16–17）
- 汇总与分项验证见 `STATUS.md` 的「0.2.98 重构、性能、新功能与模型升级收口」：0.2.97/0.2.98 UI 重构与性能优化、Wave 2–3 功能、FireRed v2 / Parakeet ASR、Beat This! 节拍检测、RVM ResNet50 与 BiRefNet V2 lite 抠像、静默分档、代理预览 / 人声分离 / AI 画质增强、无障碍触摸浏览、首页直达与画布自适应、纯 GPU 美颜、声音作用域/目录去重/缓存与模型清理/取消导入/片段状态播报闭环。
- 版本号已从 0.2.97 升到 0.2.98（`src/Cargo.toml` / `src/Cargo.lock`），重编 `libconcat_mobile.so`（143,187,072 bytes）与 Debug APK：277,661,499 bytes（versionName 0.2.98，versionCode 16777826）。`gradlew :app:compileDebugKotlin :app:testDebugUnitTest :app:assembleDebug` 通过，单测 82 项全过。
- 已发 GitHub Release：`https://github.com/Lanren152/Concat/releases/download/v0.2.98/Concat-0.2.98.apk`（资产 `Concat-0.2.98.apk`，约 264.8 MB，SHA-256 `c821e6a4aa2e1544f50e59e2d2ca925a058a5ba66fba6b3ab628ebe9b5b9e035`）；发布说明涵盖 0.2.93–0.2.98。源码与全部 15 个 Releases（v0.2.79–v0.2.92、v0.2.98）已统一在 `Lanren152/Concat`，原独立发布仓库已并入，旧附件地址统一改为 `https://github.com/Lanren152/Concat/releases/download/...`。
