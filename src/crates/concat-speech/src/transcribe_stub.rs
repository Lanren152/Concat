// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah

//! Whisper-free stub of [`crate::transcribe`] used on builds that disable
//! the `whisper` feature (e.g. Android mobile, where on-device ASR runs in
//! Kotlin via sherpa-onnx). Keeps `read_16k`, `write_wav_16k`, and the
//! shared public types/methods intact so callers compile without pulling in
//! `whisper-rs` / `whisper.cpp` / `ggml`.

use std::fs::File;
use std::io::{BufWriter, Write};
use std::path::Path;

use concat_core::Halt;
use concat_host::AppDirs;
use concat_media::{AudioDecoder, AudioOptions, SampleFormat};
use serde::{Deserialize, Serialize};

use crate::words::Word;
use crate::{DownloadProgress, JobStage};

const SAMPLE_RATE: u32 = 16_000;

/// Empty language table when whisper.cpp is compiled out.
pub const LANGUAGES: &[(&str, &str)] = &[];

/// Whether model `id` understands English alone.
pub fn english_only(id: &str) -> bool {
    id.ends_with(".en")
}

/// CPU backend probe: unavailable when whisper.cpp is disabled.
pub fn cpu_backend() -> Result<String, String> {
    Err("whisper.cpp is not enabled in this build".to_owned())
}

/// Per-model status, matching `transcribe.rs`.
#[derive(Serialize, Clone, Debug)]
#[serde(rename_all = "camelCase")]
pub struct ModelStatus {
    /// The model id.
    pub id: String,
    /// Display name.
    pub label: String,
    /// Short summary.
    pub blurb: String,
    /// Whether the model only understands English.
    pub english_only: bool,
    /// Approximate download size in bytes.
    pub size_bytes: u64,
    /// Whether the file is on disk.
    pub downloaded: bool,
}

/// Settings panel status, matching `transcribe.rs`.
#[derive(Serialize, Clone, Debug)]
#[serde(rename_all = "camelCase")]
pub struct TranscriberStatus {
    /// Where models are stored.
    pub models_dir: String,
    /// Every model offered (empty when whisper is compiled out).
    pub models: Vec<ModelStatus>,
}

/// One caption segment, matching `transcribe.rs`.
#[derive(Serialize, Deserialize, Clone, Debug, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct Segment {
    /// Seconds from the window's start.
    pub start: f64,
    /// Seconds from the window's start.
    pub end: f64,
    /// What was said.
    pub text: String,
    /// Timed words, when available.
    #[serde(default)]
    pub words: Vec<Word>,
}

/// Transcription request, matching `transcribe.rs`.
#[derive(Serialize, Deserialize, Clone, Debug)]
#[serde(rename_all = "camelCase")]
pub struct TranscribeRequest {
    /// The media file to transcribe.
    pub path: String,
    /// Audio stream index; `None` is the first.
    pub audio_stream: Option<u32>,
    /// Seconds into the file where the window begins.
    pub source_start: f64,
    /// Seconds of source the clip covers.
    pub window: f64,
    /// Model id.
    pub model_id: String,
    /// Spoken language code.
    #[serde(default)]
    pub language: Option<String>,
}

/// Stub transcriber when `whisper` feature is disabled.
#[derive(Default)]
pub struct Transcriber;

impl Transcriber {
    /// Creates an idle stub transcriber.
    pub fn new() -> Self {
        Self
    }

    /// Returns an empty model list.
    pub fn status(dirs: &AppDirs) -> Result<TranscriberStatus, String> {
        let dir = dirs.data.join("whisper-models");
        Ok(TranscriberStatus {
            models_dir: dir.to_string_lossy().into_owned(),
            models: Vec::new(),
        })
    }

    /// Refuses downloads when whisper is compiled out.
    pub fn download_model(
        &self,
        _dirs: &AppDirs,
        _id: &str,
        _progress: impl FnMut(DownloadProgress),
    ) -> Result<(), Halt> {
        Err(Halt::Failed(
            "whisper transcription is disabled in this build".to_owned(),
        ))
    }

    /// No whisper model sources when compiled out.
    pub fn model_sources(_id: &str) -> Option<(String, Vec<String>)> {
        None
    }

    /// No-op cancel.
    pub fn cancel_download(&self) {}

    /// Refuses deletion when whisper is compiled out.
    pub fn delete_model(&self, _dirs: &AppDirs, _id: &str) -> Result<(), String> {
        Err("whisper transcription is disabled in this build".to_owned())
    }

    /// No model is loaded.
    pub fn loaded_model(&self) -> Option<String> {
        None
    }

    /// Refuses transcription when whisper is compiled out.
    pub fn transcribe(
        &self,
        _dirs: &AppDirs,
        _request: &TranscribeRequest,
        _progress: impl FnMut(JobStage) + Send + 'static,
    ) -> Result<Vec<Segment>, Halt> {
        Err(Halt::Failed(
            "whisper transcription is disabled in this build".to_owned(),
        ))
    }

    /// No-op cancel.
    pub fn cancel(&self) {}

    /// Never busy.
    pub fn is_busy(&self) -> bool {
        false
    }
}

/// `path`'s sound from `start` for `window` seconds (to its end with
/// none), from audio stream `stream` (`None`, the first), as 16 kHz mono
/// floats: what every recogniser hears.
pub fn read_16k(
    path: &str,
    start: f64,
    window: Option<f64>,
    stream: Option<u32>,
) -> Result<Vec<f32>, String> {
    let mut decoder = AudioDecoder::open(
        path,
        &AudioOptions {
            start: Some(start),
            duration: window,
            filters: Vec::new(),
            rate: SAMPLE_RATE,
            channels: 1,
            format: SampleFormat::F32,
            stream: stream.map(|index| index as usize),
            stretch: None,
        },
    )
    .map_err(|error| error.to_string())?;
    decoder.collect_f32().map_err(|error| error.to_string())
}

/// Writes 16 kHz mono floats to `path` as a PCM16 WAV: the shape every
/// phone-side recogniser reads.
pub fn write_wav_16k(path: &Path, samples: &[f32]) -> Result<(), String> {
    if let Some(parent) = path.parent() {
        std::fs::create_dir_all(parent)
            .map_err(|error| format!("could not make {}: {error}", parent.display()))?;
    }
    let data_len = u32::try_from(samples.len().saturating_mul(2))
        .map_err(|_| "the sound is too long for a WAV file".to_owned())?;
    let mut out = BufWriter::new(
        File::create(path)
            .map_err(|error| format!("could not write {}: {error}", path.display()))?,
    );
    let put = |out: &mut BufWriter<File>, bytes: &[u8]| {
        out.write_all(bytes)
            .map_err(|error| format!("could not write {}: {error}", path.display()))
    };
    put(&mut out, b"RIFF")?;
    put(&mut out, &(36 + data_len).to_le_bytes())?;
    put(&mut out, b"WAVEfmt ")?;
    put(&mut out, &16u32.to_le_bytes())?;
    put(&mut out, &1u16.to_le_bytes())?;
    put(&mut out, &1u16.to_le_bytes())?;
    put(&mut out, &SAMPLE_RATE.to_le_bytes())?;
    put(&mut out, &(SAMPLE_RATE * 2).to_le_bytes())?;
    put(&mut out, &2u16.to_le_bytes())?;
    put(&mut out, &16u16.to_le_bytes())?;
    put(&mut out, b"data")?;
    put(&mut out, &data_len.to_le_bytes())?;
    for &sample in samples {
        let value = (sample.clamp(-1.0, 1.0) * 32767.0).round() as i16;
        put(&mut out, &value.to_le_bytes())?;
    }
    out.flush()
        .map_err(|error| format!("could not write {}: {error}", path.display()))
}
