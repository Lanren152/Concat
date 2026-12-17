# Concat Android 骁龙 8 Gen 2（8GB+）专属引擎升级与模型选型方案

> **适用范围**：下一轮 Rust 引擎重编（`libconcat_mobile.so`）与 Android 侧高阶能力接入  
> **硬件门禁**：所有新增重型 AI 能力统一挂在已落盘的 8GB 内存门禁之后（Kotlin：`SherpaModels.isHighRamDevice(context)`；Rust：`/proc/meminfo` `MemTotal >= 7_000_000 kB`）。低于 8GB 内存设备（如 Redmi 10X 6GB）自动隐藏入口或回退轻量模型，零额外崩溃与内存负担。  
> **前置基线**：`accessibility` 分支 `d81f30e`（已含 0.2.98 重构、FireRed v2 / Parakeet ASR、Beat This! small0、RVM ResNet50、BiRefNet V2 lite INT8、8GB 内存门禁）。

---

## 一、8G2 更强模型专项评估与替换决策

在 8G2（8 核 Kryo CPU、≥8GB RAM，Android 端 ONNX Runtime 统一走 CPU 避开部分芯片 NNAPI 卡死）约束下，从**画质/音质上限、ONNX 现成度、8G2 实跑耗时与内存、以及开源商用协议合规性**四个维度逐项核查：

| 能力域 | 现役 / 原计划模型 | 8G2 更强候选模型 | 体积 / 内存 / 8G2 CPU 预估 | 协议与商用合规 | 最终决策 |
| --- | --- | --- | --- | --- | --- |
| **1. 歌曲人声 / 伴奏分离** | **Spleeter 2-stems fp16**<br>（39 MB，11kHz 截断，MIT） | **HT-Demucs 单文件 fp16 ONNX**<br>（`StemSplitio/htdemucs-onnx` `htdemucs_fp16weights.onnx`） | 166 MB / 峰值 ~1.1 GB / 3 分钟歌约 1.5–2.5 分钟（44.1kHz 全频带，人声 SDR ~8.8 dB，显著优于 Spleeter） | 代码 MIT；**注意：官方权重含 MUSDB18-HQ 训练数据，纯商业发行存在合规争议** | **双档并存（稳妥优先）**：<br>• 默认内置通道接入 **Spleeter 2-stems fp16**（MIT + Deezer 自有曲库，商用 0 风险，39 MB，十秒级出结果）；<br>• 如项目定位个人/开源非商用，可按需在 8G2 开放 **HT-Demucs fp16** 作为「高保真全频带」可选档。 |
| **2. 口播人声 / 环境声分离** | **DeepFilterNet3 ONNX**<br>（48kHz，已内置在 `concat-speech/src/isolate.rs`） | **DPDFNet 48kHz HR**（Apache-2.0，纯 CPU ONNX）/ **MossFormer2 48kHz**（Apache-2.0） | DPDFNet 轻快、去混响略优；MossFormer2 参数大、移动 CPU 偏慢 | 均为 Apache-2.0 / MIT 商用无忧 | **维持 DeepFilterNet3**：引擎 `isolate.rs` 已实现多核分块 + 严格互补（人声+背景=原声），8G2 上远超实时且零额外下载，暂无需为边际增益重写整套 STFT/ERB 管线。 |
| **3. AI 画质增强 / 超分修复** | **Real-ESRGAN `realesr-general-x4v3`**<br>（4.9 MB，SRVGGNetCompact，BSD-3-Clause） | 1. **RealESRGAN_x2plus / x4plus**（RRDBNet，~64 MB，官方 BSD-3-Clause）<br>2. **SPAN**（1.7 MB，NTIRE 轻量模型） | • `general-x4v3`：4.9 MB，视频/短片唯一实用选型；<br>• `x2plus`（RRDBNet）：~64 MB，慢 ~15×，**单张照片 8G2 约 10–30 秒**，细节天花板；<br>• `SPAN`：实测仅口播人脸略优，综合纹理不如 `x4v3` | • `RealESRGAN_x2plus/x4plus`：**BSD-3-Clause（商用无忧）**；<br>• `SPAN`：**CC-BY-NC-SA-4.0（非商用，直接淘汰）** | **动静分治（强烈推荐替换静态图模型）**：<br>• **短视频增强**：继续用 `realesr-general-x4v3.onnx`（4.9 MB）；<br>• **8G2 静态照片 / 封面精修**：新增 **`RealESRGAN_x2plus` ONNX**（~64 MB，BSD-3-Clause），复用现有 256×256 分块与 `[1,3,H,W]` RGB 契约，画质较 `x4v3` 有代差提升。 |
| **4. 智能画笔交互抠图（Phase 2 可选）** | **SlimSAM-77**<br>（40 MB，Apache-2.0；`STATUS.md` 记录对吊坠等小物体精度触顶） | **EdgeTAM ONNX**<br>（Meta 官方蒸馏自 SAM 2，`onnx-community/EdgeTAM-ONNX`） | ~45–80 MB / 手机端比 SAM 2 快 22×，点选精细边缘明显优于 SlimSAM-77 | **Apache-2.0**（代码与权重均开源可商用） | **列入 Phase 2 8G2 升级**：不阻塞本轮核心功能，后续将 `BrushEncoder/BrushDecoder` 在 ≥8GB 机型上升级为 `EdgeTAM`（低配机保留 SlimSAM-77）。 |

### 选型红线总结
1. **坚决淘汰非商用权重**：`SPAN`（CC-BY-NC-SA-4.0）、`GFPGAN` / `CodeFormer`（S-Lab 非商用）均不引入，延续上一轮用 MIT `BiRefNet V2 lite` 替换 `RMBG-2.0` 的合规标准。
2. **8G2 真正立竿见影的模型替换**：本轮核心增加 **`RealESRGAN_x2plus`（静态照片精修）**；音乐分离先上 0 风险且 0 额外架构成本的 **Spleeter fp16**，并预留 `HT-Demucs fp16` 扩展位。

---

## 二、本轮 5 项引擎升级详细施工方案

### 升级 1：修复安卓正式入口默认下载源（1 行代码，立刻生效）
* **现状问题**：`concat-mobile/src/lib.rs:194`（废弃的 `Engine::new`）设置了 `HfMirror`，但正式入口 `concat-mobile/src/api.rs` 的 `EditorApi::new` 遗漏了该设置，导致国内直连下载 `RVM ResNet50`、`BiRefNet`、Spleeter、Real-ESRGAN 时先等待 GitHub 超时 20–40 秒。
* **改动文件**：`src/crates/concat-mobile/src/api.rs`
  * 在 `EditorApi::new` 的 `concat_media::set_hardware_decode(true);` 之后增加：
    ```rust
    #[cfg(target_os = "android")]
    concat_host::models::set_preference(
        concat_host::models::SourcePreference::HfMirror,
        "",
    );
    ```

---

### 升级 2：移动端裁剪已退役的 `whisper.cpp`（`.so` 瘦身 + 编译提速 30–40%）
* **现状问题**：安卓端已在 0.2.42 彻底退役 Whisper 并改用 `sherpa-onnx`，但 `concat-speech` 将 `whisper-rs` 设为强制依赖，导致每次 `cargo ndk` 都要用 `cmake` 编译 C++ `whisper.cpp` / `ggml` 并把 4–6 MB 死代码与内置 `ggml-silero` 编进 `libconcat_mobile.so`。
* **注意依赖**：`concat-api/src/lib.rs:1565` 的 `captions.audio` 仍调用 `concat_speech::{read_16k, write_wav_16k}`，必须保留这两个纯音频函数始终可用。
* **改动文件**：
  1. `src/crates/concat-speech/Cargo.toml`：`whisper-rs` 改为 `optional = true`；新增 `default = ["whisper"]` 与 `whisper = ["dep:whisper-rs"]`（桌面与 CLI 默认不变）。
  2. `src/crates/concat-speech/src/transcribe.rs`：保留 `read_16k`、`write_wav_16k`、`LANGUAGES` 及 `Transcriber` 公共 API；用 `#[cfg(feature = "whisper")]` 包裹 `whisper_rs` 导入与实现，未开启时 `status()` 返回空列表、`transcribe()` 返回 `Halt::Failed("whisper disabled")`。
  3. `src/crates/concat-api/Cargo.toml`：`concat-speech` 设 `default-features = false`，新增 `default = ["whisper"]`、`whisper = ["concat-speech/whisper"]`。
  4. `src/crates/concat-mobile/Cargo.toml`：`concat-api` 与 `concat-speech` 设 `default-features = false, features = ["beats", "isolate"]`。

---

### 升级 3：开启全关键帧低清代理预览（`proxy.rs`，4K60 拖动毫秒级跟手）
* **底层现状**：`concat-host/src/proxy.rs` 已完整实现后台 2 线程生成 960px 全关键帧（intra-only）MP4 代理并自动 `adopt_proxy()` 到读取池；拖动与播放读代理，静止停帧与导出读原片。
* **改动文件**：
  1. **Rust 渲染层**（`src/crates/concat-mobile/src/render.rs:400`）：将 `FrameSpec.proxy` 由 `false` 改为 `moving`（拖动/播放期间读代理，停手立刻出原片细节）。
  2. **Rust API 层**（`src/crates/concat-api/src/{message.rs, lib.rs, contract.rs}`）：新增请求 `project.ensureProxies { path }`，遍历当前打开工程的 `MediaKind::Video` 素材调用 `concat_host::proxy::ensure(...)`，返回已排队数量。
  3. **Android 侧（8GB+ 开关）**：
     * `EditorPrefs.kt` + `SettingsScreen.kt`：在「编辑与播报」下新增「高码率视频自动代理预览」（仅 `SherpaModels.isHighRamDevice(context)` 显示，默认开启）。
     * `EditorViewModel.kt`：打开工程或导入视频后，若开关开启则异步调用 `api.ensureProxies(path)`，完全后台静默运行。

---

### 升级 4：开启人声 / 背景音分离（`isolate.rs` + `vocals.rs`）
* **底层现状**：
  * 文档命令已存在：`SetClipVoice { clip_id, voice: Option<VoiceMix> }`（`kind: "speech" | "vocals"`, `voice`, `background`）。
  * `concat-export` 已自动按 `voice_stems_dir(project, media_path, stream, &kind)` 读取 `voice.wav` 和 `rest.wav` 并在预览与导出时按增益混音。
  * 桌面端任务编排直接参考 `src/crates/concat/src/studio/voice.rs`。
* **改动文件**：
  1. **Cargo 特性**：`concat-api/Cargo.toml` 新增 `isolate = ["concat-speech/isolate"]`，`concat-mobile/Cargo.toml` 启用 `isolate`。
  2. **Rust API 层**（`src/crates/concat-api/src/{message.rs, lib.rs, contract.rs}`）：
     * 新增 `voice.isolate { path, clipId, kind }`（`"speech"` 口播人声/环境声分离，`"vocals"` 歌曲人声/伴奏分离）与 `voice.cancel { job }`；
     * 推送事件 `voice.progress { job, fetching, fraction }`、`voice.done { job, clipId }`、`voice.failed { job, code, message }`；
     * `vocals` 模式复用 `concat_host::cutout::fetch_model` 自动下载 39 MB Spleeter fp16（走升级 1 的 `HfMirror` 秒下）。
  3. **Rust 视图回显**（`src/crates/concat-mobile/src/view.rs`）：在 `Clip` 输出 `voice: { kind, voice, background }`。
  4. **Android 侧（8GB+ 专属）**：
     * `ClipAudioPanel` 增加「人声与背景分离」区块（低于 8GB 隐藏）：提供「口播分离（人声/环境声）」与「歌曲分离（人声/伴奏）」两档，进度与取消接入顶栏 `BackgroundTaskBar`；
     * 分离完成后展示「人声音量（0–200%）」与「背景/伴奏音量（0–200%）」双 `ValueSlider`（松手提交 `Commands.setClipVoice`），支持一键静音人声留纯伴奏或压低环境音。

---

### 升级 5：开启 AI 画质增强 / 超分修复（`enhance.rs` + 8G2 照片精修 `RealESRGAN_x2plus`）
* **底层现状**：
  * `concat-host/src/enhance.rs` 已封装 256×256 分块防 OOM、2K 输出封顶、自然度混合 `strength`（默认 75%）、以及只处理片段可见区间 `span`（不浪费时间算整条原片）。
  * 文档命令已存在：`ReplaceClipMedia { ..., enhanced: true }` 与 `SetClipEnhanced { clip_id, on }`。
* **改动文件**：
  1. **新增 8G2 照片精修模型**（`src/crates/concat-vision/src/{models.rs, enhance.rs}` + `models/manifest.toml`）：
     * 在 `ModelId` 新增 `EnhanceStill`（`realesrgan-x2plus.onnx`，~64 MB，BSD-3-Clause，核验真实字节数、SHA-256 与 HuggingFace 固定 commit 镜像）；
     * `Enhancers` 在 `still == true` 且 Android `>= 7GB RAM` 时选用 `ModelId::EnhanceStill`（RRDBNet 2× 精修），视频片段与低配机保持 `ModelId::Enhance`（`realesr-general-x4v3.onnx`，4.9 MB）。
  2. **Rust API 层**（`src/crates/concat-api/src/{message.rs, lib.rs, contract.rs}`）：
     * `Api` 挂载 `enhancers: Arc<concat_host::Enhancers>`；
     * 新增 `clips.enhance { path, clipId, scale, strength }` 与 `clips.enhanceCancel { job }`，完成后自动调用 `ReplaceClipMedia { enhanced: true }` 挂载增强副本；
     * 推送事件 `enhance.progress`、`enhance.done`、`enhance.failed`。
  3. **Rust 视图回显**（`src/crates/concat-mobile/src/view.rs`）：在 `Clip` 输出 `enhanced: { on, scale }`。
  4. **Android 侧（8GB+ 专属）**：
     * 仅 `isHighRamDevice(context)` 在视频/图片「更多工具 → 画面与构图」展示「画质增强」面板；
     * 提供放大倍数（自动 2× / 1.5× / 2×）、自然度滑块（默认 75%）及原画/增强一键切换；超过 20 秒的视频提示「长片段增强耗时较长，建议先裁短」；任务托管至 `BackgroundTaskBar`。

---

## 三、体积、性能与构建预期

| 指标 | 变化预估 | 说明 |
| --- | --- | --- |
| **`libconcat_mobile.so` 体积** | **净减约 1–3 MB** | 裁剪 `whisper.cpp` + `ggml` + `ggml-silero`（省 4–6 MB），新增 `isolate` 内置 DFN3 权重（+2–3 MB）；Spleeter (39 MB)、Real-ESRGAN x4v3 (4.9 MB) 与 x2plus (~64 MB) 均为按需下载 |
| **APK 总体积** | **净减约 1–3 MB** | 无新增内置大资产 |
| **`cargo ndk` 交叉编译耗时** | **缩短约 30%–40%** | 彻底跳过 cmake 编译 C++ `whisper.cpp` 与 `ggml` |
| **8G2 实跑体验** | 4K60 拖动 1–2ms 跟手；口播/歌曲双轨人声分离；模糊照片 RRDBNet 精修与短视频超分；国内直连秒下模型 | 全部重型能力由 8GB 门禁隔离，Redmi 10X 行为与稳定性零退化 |

---

## 四、分步执行与真机验收清单

### 执行顺序
1. **阶段 A（Rust 引擎与一次 `.so` 重编）**：落地升级 1（`HfMirror`）→ 升级 2（裁 `whisper.cpp`）→ 升级 3/4/5（代理、人声分离、画质增强 + `RealESRGAN_x2plus` 哈希核验与 `scripts/models.py --check`）→ 运行 `android-native/build-rust.sh release` 重编 `libconcat_mobile.so` 与 UniFFI 绑定。
2. **阶段 B（Android 侧 UI 与单测）**：接通 `ConcatApi`、`FakeEngineBridge`、设置页代理开关、`ClipAudioPanel` 人声分离、`Color/More` 画质增强面板与 `BackgroundTaskBar`，补齐单测并运行 `gradlew :app:compileDebugKotlin :app:testDebugUnitTest :app:assembleDebug`。
3. **对外发版前收尾**：将 `rvm-resnet50.onnx`、`birefnet-v2-lite-int8.onnx` 与 `realesrgan-x2plus.onnx` 同步上传至 `models-v1` release。

### 双机验收清单
* **骁龙 8 Gen 2（≥8GB）**：
  1. 首次下载抠像/分离/增强模型直接命中 `hf-mirror.com`，不再卡 20–40 秒超时；
  2. 导入 4K60 素材后后台生成代理，快速来回拖动时间轴无卡顿、停手即显原片锐度；
  3. 片段声音页实测「口播分离」与「歌曲分离」，分别拉低背景音/拉低人声，试听与导出一致，中途取消无残留；
  4. 模糊照片走 `RealESRGAN_x2plus` 精修、5–10 秒短片走 `realesr-general-x4v3` 增强，原画/增强开关即时切换；
  5. `logcat` 无 OOM 或崩溃。
* **Redmi 10X（6GB）**：
  1. 设置页不显示自动代理开关；片段声音页不显示人声分离入口；更多工具不显示画质增强入口；
  2. 原有字幕（SenseVoice）、抠像（MobileNetV3 / IS-Net）、降噪与播放剪辑完全正常。
