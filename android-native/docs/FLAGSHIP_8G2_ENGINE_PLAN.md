# 骁龙 8 Gen 2（8GB+）旗舰引擎升级与模型选型方案（0.2.99 规划）

> 适用范围：标称 8GB 及以上内存安卓设备（统一门禁：`SherpaModels.isHighRamDevice` / Rust `7_000_000 KB` 门槛，典型设备：骁龙 8 Gen 2）。6GB 及以下中低端机（如 Redmi 10X）保持现有轻量路径，不承受任何额外内存与算力负担。

---

## 一、全链路 AI 模型盘点与 8G2 升级评估

选型硬约束：**① 可商用/兼容 AGPL-3.0 协议（MIT / Apache-2.0 / BSD-3-Clause / GPL-3.0，拒绝 CC-BY-NC）**；**② ONNX Runtime CPU 多线程稳定运行**（规避安卓 NNAPI 驱动卡死与算子回退）；**③ 8G2 实跑耗时与内存峰值可控**。

| 能力域 | 现役模型（体积 / 协议） | 8G2 评估结论 | 推荐替换 / 升级模型 | 收益与取舍 |
| --- | --- | --- | --- | --- |
| **中英 ASR 字幕与剪口播** | `FireRed v2 CTC`（776MB，Apache-2.0）<br>`Parakeet TDT 0.6B v3`（~670MB，CC-BY-4.0） | **已是端侧顶配，锁定不换** | — | 已于 `a137bc9` 落盘，8G2 走 4 线程 + 逐字时间戳 |
| **音乐自动卡点** | `Beat This! small0`（~10MB 内嵌，MIT） | **已是端侧 SOTA，锁定不换** | — | 已于 `5a34581` 落盘，支持小节重拍与 BPM |
| **视频人像抠像** | `RVM ResNet50`（107.5MB，GPL-3.0） | **已是视频人像顶配，锁定不换** | — | 已于 `3238959` 落盘，≥7GB 自动启用 |
| **静态照片高精度抠像** | `BiRefNet V2 lite INT8`（41.7MB，MIT） | **已是 CPU 甜蜜点，锁定不换** | — | 已于 `3238959` 落盘，CPU 单帧 47–73s；再换 Full 版 CPU 耗时过长 |
| **口播人声 / 环境声分离**（`isolate.rs`） | `DeepFilterNet3` ONNX（~2–3MB 内嵌，MIT/Apache-2.0，48kHz） | **保持不换（8G2 最优解）** | — | 48kHz 全频带（GTCRN 仅 16kHz 且弱噪偏软），CPU 远超实时，且人声+背景按样本无损互补，最适合独立调音量 |
| **歌曲人声 / 伴奏分离**（`vocals.rs`） | `Spleeter 2-stems fp16`（双模型 39.4MB，MIT，11kHz 以上留伴奏） | **有明显更强替代，但需拍板语料合规口径** | **可选高精档：`HTDemucs`（Demucs v4）**（fp16 ONNX ~42MB / fp32 ~84MB，MIT） | **画质/音质代差级提升**：44.1kHz 全频带无 11kHz 截断，人声残响与伴奏串音大幅下降，8G2 跑 3 分钟歌曲约 20–40s。<br>**合规注意**：Meta 声明权重为 MIT，但训练语料含 MUSDB18-HQ（科研非商用音轨）；若要求训练语料零争议则保留 Spleeter。UVR-MDX-Net/BS-RoFormer 存在非商用权重或 CPU 过慢问题，不采用 |
| **AI 画质增强 / 超分修复**（`enhance.rs`） | `realesr-general-x4v3.onnx`（4.9MB，BSD-3-Clause，Compact 架构） | **照片档建议升级，视频档保留现役** | **静态照片 8G2 升级：`RealESRGAN_x4plus.onnx`**（~64MB，BSD-3-Clause，23 块 RRDBNet） | **同接口零重构**：输入输出与 `x4v3` 完全一致，照片细节还原与纹理自然度远胜 Compact 版；但单像素计算量约为 `x4v3` 的 15 倍，**只用于静态照片（及 ≤5s 极短片）**，普通视频仍走 `realesr-general-x4v3` |
| **智能抠像画笔**（`brush.rs`） | `SlimSAM-77`（Encoder 23.3MB + Decoder 16.6MB，Apache-2.0） | **强烈建议 8G2 升级（解决现存痛点）** | **`SAM 2.1 Hiera Tiny`**（Apache-2.0，ONNX ~75MB fp16 / ~150MB fp32） | `STATUS.md` 0.2.66 明确记录 SlimSAM-77 对小物体（如吊坠）与复杂边缘选不准。SAM 2.1 Tiny 边缘精度碾压 SlimSAM-77，8G2 内存充裕；需单独适配 SAM 2.1 ONNX 编解码契约（可参考 `vietanhdev/samexporter`） |

### 选型拍板结论（8G2 下一轮优先落盘）
1. **必做（零接口风险）**：
   - 口播分离直接用现成 **`DeepFilterNet3`**（`isolate.rs`）；
   - 画质增强按媒体类型分流：**视频用 `realesr-general-x4v3`（4.9MB），静态照片在 8G2 上用 `RealESRGAN_x4plus`（~64MB，同接口直接替换）**。
2. **二选一（等你拍板）**：
   - 歌曲分离默认先接现成 **`Spleeter 2-stems fp16`**（零重构、零语料争议）；若可接受 Meta MIT 声明，二期加切 **`HTDemucs`**。
3. **独立专项（收益极高但需改推理胶水）**：
   - 智能画笔在 ≥7GB 机型升级 **`SAM 2.1 Hiera Tiny`**（替代 `SlimSAM-77`），建议紧接在本轮引擎接口完成后单独立项。

---

## 二、下一轮 8G2 引擎升级 5 项核心工程改造

### 1. 修复安卓默认下载源未生效（1 行代码，立刻止痛）
* **问题根因**：`concat-mobile/src/lib.rs:194`（废弃入口 `Engine::new`）设置了 `SourcePreference::HfMirror`，但正式入口 `concat-mobile/src/api.rs` 的 `EditorApi::new` 漏掉了这一行，导致国内直连下载 `RVM ResNet50` / `BiRefNet` / 后续新模型时先卡 20–40 秒等 GitHub 超时。
* **改动**：
  * `src/crates/concat-mobile/src/api.rs`：在 `EditorApi::new` 中 `concat_media::set_hardware_decode(true);` 下方补充：
    ```rust
    #[cfg(target_os = "android")]
    concat_host::models::set_preference(concat_host::models::SourcePreference::HfMirror, "");
    ```

### 2. 开启全关键帧低清代理预览（`proxy.rs`，拖动跟手度质变）
* **底层现状**：`concat-host/src/proxy.rs` 已实现 `proxy::ensure()`，后台 2 线程写入 960px 全关键帧（intra-only）MP4 至 `project/cache/proxy/`，写完自动 `pool.adopt_proxy()`；拖动跳帧从几百毫秒降至 1–2ms。
* **改动**：
  1. `src/crates/concat-mobile/src/render.rs:400`：将 `FrameSpec.proxy` 由 `false` 改为 **`moving`**（拖动与播放期读全关键帧代理，停手静止帧与导出仍读原片）。
  2. `src/crates/concat-api/src/{message.rs, lib.rs, contract.rs}`：新增 `project.ensureProxies { path }`，遍历当前工程视频素材调用 `concat_host::proxy::ensure`，返回排队数与 `proxy::progress`。
  3. **Android 侧（8GB+ 开关）**：
     - `EditorPrefs` 新增 `autoProxyPreview`（仅 `isHighRamDevice` 可见，默认开启）；
     - `EditorViewModel` 打开工程或导入 4K/高码率视频后，异步调用 `project.ensureProxies(path)`，后台静默转码。

### 3. 开启人声 / 伴奏分离（`isolate.rs` + `vocals.rs`）
* **底层现状**：文档命令 `wire.rs:1827` 已有 `SetClipVoice { clip_id, voice: Option<VoiceMix> }`；渲染与导出已按 `concat_export::voice_stems_dir()` 自动混音 `voice.wav` + `rest.wav`；桌面端编排可直接复用 `concat/src/studio/voice.rs`。
* **改动**：
  1. `src/crates/concat-mobile/Cargo.toml` & `concat-api/Cargo.toml`：开启 `isolate` feature（`concat-speech/isolate`）。
  2. `src/crates/concat-api/src/{message.rs, lib.rs, contract.rs}`：
     - 新增异步任务请求 `voice.isolate { path, clipId, kind }`（`"speech"` / `"vocals"`）与 `voice.cancel { job }`；
     - 新增事件 `voice.progress` / `voice.done` / `voice.failed`。
  3. `src/crates/concat-mobile/src/view.rs`：在 `Clip` 视图回显 `voice: { kind, voice, background }`。
  4. **Android 侧（8GB+ 专属）**：
     - `ClipAudioPanel` 在 `isHighRamDevice` 下新增「人声与背景分离」区块：一键选「口播分离」或「歌曲分离」，任务进度托管至 `BackgroundTaskBar` 支持取消；完成后展示「人声音量」与「背景/伴奏音量」双 `ValueSlider`，松手提交 `Commands.setClipVoice`。

### 4. 开启 AI 画质增强 / 超分修复（`enhance.rs`，照片高精 + 短视频快速）
* **底层现状**：`concat-host/src/enhance.rs` 已封装 256×256 分块防 OOM、2K 封顶、防塑料感混合 `strength` 与耗时估算；文档命令 `wire.rs:1866-1872` 已有 `ReplaceClipMedia { enhanced: true }` 与 `SetClipEnhanced`。
* **改动**：
  1. `src/crates/concat-vision/src/models.rs` & `models/manifest.toml`：新增 `ModelId::EnhanceStill`（`realesrgan-x4plus.onnx`，约 64MB，BSD-3-Clause，需在落盘前核实真实 commit 字节数与 64 位 SHA-256 及 HF 镜像）。
  2. `src/crates/concat-host/src/enhance.rs`：`Enhancers` 按 `request.still && is_high_ram` 自动选用 `EnhanceStill`（静态照片高精），视频继续用 `Enhance`（`realesr-general-x4v3`）。
  3. `src/crates/concat-api/src/{message.rs, lib.rs, contract.rs}`：挂载 `enhancers: Arc<Enhancers>`，新增 `clips.enhance { path, clipId, scale, strength }` 与 `clips.enhanceCancel { job }` 及 `enhance.*` 进度事件；按片段实际区间 `span` 截取处理，完成后自动挂载 `ReplaceClipMedia { enhanced: true }`。
  4. `src/crates/concat-mobile/src/view.rs`：在 `Clip` 视图回显 `enhanced: { on, scale }`。
  5. **Android 侧（8GB+ 专属）**：
     - 视频/图片「更多工具 → 画面与构图」新增「画质增强」面板（低于 8GB 隐藏）；提供倍率（自动 2× / 1.5× / 2×）、自然度混合（默认 75%）与原画/增强切换开关；超过 20 秒视频提示耗时较长建议先裁短；进度接入 `BackgroundTaskBar`。

### 5. 移动端裁剪已退役的 `whisper.cpp`（`.so` 瘦身 + 编译提速）
* **改动**：
  1. `src/crates/concat-speech/Cargo.toml`：`whisper-rs` 改为 `optional = true`，增加 `default = ["whisper"]`、`whisper = ["dep:whisper-rs"]`。
  2. `src/crates/concat-speech/src/transcribe.rs`：保留 `read_16k`、`write_wav_16k`、`LANGUAGES` 与 `Transcriber` 公共签名始终编译；用 `#[cfg(feature = "whisper")]` 包裹 `whisper_rs` 导入与实现。
  3. `src/crates/concat-api/Cargo.toml`：`concat-speech` 设 `default-features = false`，默认开启 `whisper`（桌面/CLI 无影响）。
  4. `src/crates/concat-mobile/Cargo.toml`：对 `concat-api` 与 `concat-speech` 设 `default-features = false, features = ["beats", "isolate"]`。

---

## 三、体积、性能与分阶段排期

### 预期指标变化
* **`libconcat_mobile.so` 体积**：**净减约 1–3 MB**（剔除 `whisper.cpp` + `ggml` + `ggml-silero` 省 4–6 MB；新增 `isolate` 内置 DFN3 权重约 +2–3 MB；Spleeter / Real-ESRGAN 均按需下载不占包体）。
* **后续 `cargo ndk` 编译耗时**：预计缩短 **30%–40%**（省去 cmake 编译 `whisper.cpp`/`ggml`）。
* **模型下载体验**：`EditorApi::new` 补上 `HfMirror` 后，大陆直连不再等待 GitHub 超时。

### 推荐执行节奏
1. **Phase A（Rust 引擎一次编完 `.so`）**：完成第 1、5、2、3、4 项的 Rust 代码与 `RealESRGAN_x4plus` SHA-256 核验 → 跑 `python scripts/models.py --check` → 执行 `android-native/build-rust.sh release` 生成新版 `libconcat_mobile.so`。
2. **Phase B（Android Kotlin 接入 UI）**：依次落地代理开关、片段声音「人声/伴奏分离」、更多工具「画质增强」与 `BackgroundTaskBar` 托管（全部受 `SherpaModels.isHighRamDevice` 门禁保护）→ 跑全量单测与 `assembleDebug`。
3. **Phase C（独立后续专项）**：视真机反馈决定是否推进 **智能画笔升级 `SAM 2.1 Hiera Tiny`** 与 **歌曲分离增加 `HTDemucs` 高精档**，以及对外发版前将新增模型补传至 `models-v1` release。
