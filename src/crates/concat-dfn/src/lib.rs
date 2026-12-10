// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah

//! DeepFilterNet3 over a mix, frame by frame.
//!
//! The model wants 48 kHz sound in frames of 10 ms (480 samples), and its
//! answer lags its input by 30 ms: the STFT's half window and two frames
//! of lookahead. Both are hidden here. Sound goes in through [`push`]
//! interleaved and at any length, comes out of [`take`] in order, and a
//! [`flush`] at the end returns exactly as many samples as went in, so the
//! sound stays in step with the picture whatever the mix's length.

use deep_filter_rt::tract::{DfParams, DfTract, RuntimeParams};

/// What the model was trained on.
pub const RATE: u32 = 48_000;

pub struct Denoiser {
    df: DfTract,
    channels: usize,
    hop: usize,
    /// Frames the answer lags the input by, in hops.
    delay_hops: usize,
    /// Interleaved input not yet a whole hop.
    pending: Vec<f32>,
    /// Interleaved output not yet taken.
    ready: Vec<f32>,
    /// Zero samples padded onto the last short hop, trimmed from the tail.
    tail_pad: usize,
    /// Samples of the model's own lead-in still to drop from what it says.
    skip: usize,
}

impl Denoiser {
    /// `attenuate` caps the cut in dB, 0 to 100: 100 takes the noise all
    /// the way down, lower values keep more of the sound as it was.
    pub fn new(channels: usize, attenuate: f32) -> Result<Denoiser, String> {
        let channels = channels.max(1);
        let params = RuntimeParams::default_with_ch(channels).with_atten_lim(attenuate);
        let df = DfTract::new(DfParams::default(), &params).map_err(|error| error.to_string())?;
        let hop = df.hop_size;
        let delay_hops = df.delay() / hop;
        // The model's answer leads with as much silence as its lookahead,
        // and what it says of the sound arrives that much late: the lead is
        // dropped as it comes, so what is handed out is in step.
        let skip = delay_hops * hop * channels;
        Ok(Denoiser {
            df,
            channels,
            hop,
            delay_hops,
            pending: Vec::new(),
            ready: Vec::new(),
            tail_pad: 0,
            skip,
        })
    }

    /// Interleaved samples at 48 kHz, any length.
    pub fn push(&mut self, interleaved: &[f32]) -> Result<(), String> {
        self.pending.extend_from_slice(interleaved);
        let block = self.hop * self.channels;
        while self.pending.len() >= block {
            let hop: Vec<f32> = self.pending.drain(..block).collect();
            let answer = self.frame(&hop)?;
            self.keep(answer);
        }
        Ok(())
    }

    /// The processed sound waiting: up to `at_most` interleaved samples,
    /// appended to `out`.
    pub fn take(&mut self, out: &mut Vec<f32>, at_most: usize) {
        let count = at_most.min(self.ready.len());
        out.extend(self.ready.drain(..count));
    }

    /// Ends the stream: the last short hop, then the lookahead's worth of
    /// silence, trimmed back so the output is exactly the input's length.
    pub fn flush(&mut self) -> Result<(), String> {
        let block = self.hop * self.channels;
        if !self.pending.is_empty() {
            let mut last = std::mem::take(&mut self.pending);
            self.tail_pad = block - last.len();
            last.resize(block, 0.0);
            let answer = self.frame(&last)?;
            self.keep(answer);
        }
        let silence = vec![0.0f32; self.delay_hops * block];
        self.through(&silence)?;
        // The lead was dropped from the front as it came; only the padded
        // tail is left to take off the end.
        let trim = self.tail_pad;
        let keep = self.ready.len().saturating_sub(trim);
        self.ready.truncate(keep);
        Ok(())
    }

    /// Feeds whole hops and keeps their answers.
    fn through(&mut self, interleaved: &[f32]) -> Result<(), String> {
        let block = self.hop * self.channels;
        let mut at = 0;
        while at + block <= interleaved.len() {
            let answer = self.frame(&interleaved[at..at + block])?;
            self.keep(answer);
            at += block;
        }
        Ok(())
    }

    /// Keeps an answer, less whatever of the model's lead is still to go.
    fn keep(&mut self, mut answer: Vec<f32>) {
        if self.skip > 0 {
            let drop = self.skip.min(answer.len());
            answer.drain(..drop);
            self.skip -= drop;
        }
        self.ready.extend(answer);
    }

    /// One hop through the model: interleaved in, interleaved out.
    fn frame(&mut self, interleaved: &[f32]) -> Result<Vec<f32>, String> {
        let (channels, hop) = (self.channels, self.hop);
        let noisy =
            ndarray::Array2::from_shape_fn((channels, hop), |(c, i)| interleaved[i * channels + c]);
        let mut enhanced = ndarray::Array2::<f32>::zeros((channels, hop));
        self.df
            .process(noisy.view(), enhanced.view_mut())
            .map_err(|error| error.to_string())?;
        let mut out = vec![0.0f32; channels * hop];
        for c in 0..channels {
            for i in 0..hop {
                out[i * channels + c] = enhanced[[c, i]];
            }
        }
        Ok(out)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn silence_in_is_silence_out_of_the_same_length() {
        let mut stage = Denoiser::new(2, 100.0).expect("the model loads");
        let quiet = vec![0.0f32; RATE as usize * 2];
        stage.push(&quiet).expect("runs");
        stage.flush().expect("flushes");
        let mut out = Vec::new();
        stage.take(&mut out, usize::MAX);
        assert_eq!(out.len(), quiet.len());
        assert!(out.iter().all(|sample| sample.abs() < 1e-3), "not silent");
    }

    #[test]
    fn the_delay_is_taken_out() {
        // At no attenuation the model passes the sound through, merely
        // late; the delay is compensated here, so it must come back sample
        // for sample, in step with the picture.
        let sound: Vec<f32> = (0..RATE as usize)
            .map(|i| 0.1 * ((i % 97) as f32 - 48.0) / 48.0)
            .collect();
        let mut stage = Denoiser::new(1, 0.0).expect("the model loads");
        stage.push(&sound).expect("runs");
        stage.flush().expect("flushes");
        let mut out = Vec::new();
        stage.take(&mut out, usize::MAX);
        assert_eq!(out.len(), sound.len());
        let off: f32 = out
            .iter()
            .zip(&sound)
            .map(|(heard, sent)| (heard - sent).abs())
            .sum();
        assert!(off < 1e-2 * sound.len() as f32, "the sound moved: {off}");
    }
}
