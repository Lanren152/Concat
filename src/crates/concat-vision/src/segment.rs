// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah

//! Finding the subject in a picture.
//!
//! Four models, one interface: a frame in, a probability per pixel out.
//!
//! - **Selfie**: MediaPipe's selfie segmentation, compiled into the binary
//!   (see `models/NOTICE.md`). A person, at 256 × 256, in a few
//!   milliseconds; the answer when nothing has been downloaded.
//! - **Person**: Robust Video Matting, on ResNet50 for machines with at
//!   least 7 GB of memory and on MobileNetV3 below that. A person with a
//!   true alpha edge - hair, motion blur - at the picture's own aspect,
//!   carrying a recurrent state from one frame to the next so an outline
//!   does not flicker. Frames must therefore arrive in order:
//!   [`Segmenter::begin`] starts a run.
//! - **Object**: IS-Net. The one thing the picture is of, whatever it is,
//!   at 1024 × 1024; fast enough to follow footage.
//! - **ObjectQuality**: BiRefNet V2 lite (DIS5K, int8). The same subject at
//!   1024 × 1024, with a finer edge; its output is in logits, so it goes
//!   through a sigmoid. Tens of seconds a frame, so stills only.
//!
//! A source of any shape is resampled to the model's size on the way in
//! and the mask is read as covering the whole source on the way out, which
//! is the convention every other part of this crate keeps.

use std::path::Path;
use std::sync::Mutex;

use concat_core::frame::{BYTES_PER_PIXEL, Frame};

use crate::models::ModelId;
use crate::runtime::{Input, Model, Output};
use crate::{MODEL_ID, MODEL_SIZE, Mask};

/// The compiled-in model.
const SELFIE: &[u8] = include_bytes!("../models/selfie-segmentation.onnx");

/// The person model's long edge: its stage one works at up to 512, and a
/// larger frame would only be shrunk inside it. Running it at 768 is the
/// model beyond that design point on purpose - the edge softness of the
/// masks narrows with the scale it reads at, at 2.25 times the cost.
const PERSON_EDGE: u32 = 768;
/// The object model's fixed input.
const OBJECT_SIZE: u32 = 1024;
/// The object model's answer is stored at half its size: a quarter of the
/// bytes, and still twice the person model's.
const OBJECT_SHRINK: u32 = 2;

/// Which model a segmenter runs.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Kind {
    /// The compiled-in person model.
    Selfie,
    /// The downloaded person matting model.
    Person,
    /// The downloaded object model.
    Object,
    /// The downloaded high-precision object model, for stills.
    ObjectQuality,
}

/// A loaded model, ready to run. `Send + Sync`; the runtime's own threads
/// take a frame across the cores, so one per process is enough.
pub struct Segmenter {
    kind: Kind,
    /// The model this segmenter actually loaded, as a mask store records
    /// it. The two person models share a [`Kind`] but not a name.
    name: &'static str,
    model: Mutex<Model>,
    /// The person model's recurrent state from the frame before, within
    /// one run.
    state: Mutex<Option<Vec<Output>>>,
}

impl Segmenter {
    /// The compiled-in person model. A few tens of milliseconds, once.
    pub fn selfie() -> Result<Segmenter, String> {
        Ok(Segmenter {
            kind: Kind::Selfie,
            name: MODEL_ID,
            model: Mutex::new(Model::from_bytes(SELFIE)?),
            state: Mutex::new(None),
        })
    }

    /// The compiled-in model; see [`Segmenter::selfie`].
    pub fn load() -> Result<Segmenter, String> {
        Segmenter::selfie()
    }

    /// A downloaded person matting model: [`ModelId::Person`] for
    /// MobileNetV3 or [`ModelId::PersonQuality`] for ResNet50. Both share
    /// [`Kind::Person`] and the same input and output tensors; only the
    /// name recorded for the mask store differs.
    pub fn person(file: &Path, id: ModelId) -> Result<Segmenter, String> {
        let name = match id {
            ModelId::Person | ModelId::PersonQuality => id.name(),
            _ => return Err("not a person model".to_owned()),
        };
        Ok(Segmenter {
            kind: Kind::Person,
            name,
            model: Mutex::new(Model::from_file_on_cpu(file)?),
            state: Mutex::new(None),
        })
    }

    /// The object model, from its downloaded file.
    pub fn object(file: &Path) -> Result<Segmenter, String> {
        Ok(Segmenter {
            kind: Kind::Object,
            name: ModelId::Object.name(),
            model: Mutex::new(Model::from_file_on_cpu(file)?),
            state: Mutex::new(None),
        })
    }

    /// The high-precision object model, from its downloaded file.
    ///
    /// Every segmenter runs on the CPU. The platform's NNAPI driver spends
    /// minutes deciding whether it can take these graphs - and on MediaTek
    /// never decides, wedging the analysis with the app still alive - while
    /// the answer is the same on the cores.
    pub fn quality(file: &Path) -> Result<Segmenter, String> {
        Ok(Segmenter {
            kind: Kind::ObjectQuality,
            name: ModelId::ObjectQuality.name(),
            model: Mutex::new(Model::from_file_on_cpu(file)?),
            state: Mutex::new(None),
        })
    }

    /// Which model this is.
    pub fn kind(&self) -> Kind {
        self.kind
    }

    /// The name a mask store records for this model's masks.
    pub fn name(&self) -> &'static str {
        self.name
    }

    /// The size to decode a source of `width` × `height` to for this
    /// model: its fixed square, or the source's shape at the person model's
    /// working edge.
    pub fn input_size(&self, width: u32, height: u32) -> (u32, u32) {
        match self.kind {
            Kind::Selfie => (MODEL_SIZE, MODEL_SIZE),
            Kind::Object | Kind::ObjectQuality => (OBJECT_SIZE, OBJECT_SIZE),
            Kind::Person => {
                let (width, height) = (width.max(1) as f64, height.max(1) as f64);
                let scale = f64::from(PERSON_EDGE) / width.max(height);
                // Multiples of sixteen, so every stride inside the network
                // divides evenly and nothing is padded off the edge.
                let round = |edge: f64| (((edge * scale) / 16.0).round() as u32 * 16).max(64);
                (round(width), round(height))
            }
        }
    }

    /// Starts a run of frames in source order. The person model forgets
    /// what it carried from the frame before; the others carry nothing.
    pub fn begin(&self) {
        if let Ok(mut state) = self.state.lock() {
            *state = None;
        }
    }

    /// The subject mask of `frame`. A frame of any size: it is resampled
    /// to the model's size first, so the decoder is best asked for
    /// [`Segmenter::input_size`] and the resample is a copy.
    pub fn mask(&self, frame: &Frame) -> Result<Mask, String> {
        if frame.width() == 0 || frame.height() == 0 {
            return Err("cutout: an empty frame".to_owned());
        }
        let (width, height) = self.input_size(frame.width(), frame.height());
        let planes = match self.kind {
            Kind::ObjectQuality => smooth_planes(frame, width, height),
            _ => planes(frame, width, height),
        };
        match self.kind {
            Kind::Selfie => self.selfie_mask(planes, width, height),
            Kind::Object => self.object_mask(planes, width, height),
            Kind::ObjectQuality => self.quality_mask(planes, width, height),
            Kind::Person => self.person_mask(planes, width, height),
        }
    }

    fn run(&self, inputs: Vec<Input<'_>>, outputs: &[&str]) -> Result<Vec<Output>, String> {
        self.model
            .lock()
            .map_err(|_| "cutout model poisoned".to_owned())?
            .run(inputs, outputs)
    }

    fn selfie_mask(&self, planes: Vec<f32>, width: u32, height: u32) -> Result<Mask, String> {
        let size = (width * height) as usize;
        let input = Input {
            name: "pixel_values",
            dims: vec![1, 3, height as usize, width as usize],
            data: planes.into(),
        };
        let outputs = self.run(vec![input], &["alphas"])?;
        probabilities(&outputs[0].data, size, width, height)
    }

    fn object_mask(&self, mut planes: Vec<f32>, width: u32, height: u32) -> Result<Mask, String> {
        // As the model was trained: the picture scaled by its brightest
        // value, then centred on a half.
        let brightest = planes.iter().copied().fold(0.0f32, f32::max).max(1e-6);
        for value in &mut planes {
            *value = *value / brightest - 0.5;
        }
        let size = (width * height) as usize;
        let input = Input {
            name: "input_image",
            dims: vec![1, 3, height as usize, width as usize],
            data: planes.into(),
        };
        let outputs = self.run(vec![input], &["output_image"])?;
        // The model answers in its own range; the span of the answer is
        // the mask, as the reference implementation reads it.
        let data = &outputs[0].data[..size.min(outputs[0].data.len())];
        let low = data.iter().copied().fold(f32::INFINITY, f32::min);
        let high = data.iter().copied().fold(f32::NEG_INFINITY, f32::max);
        let span = (high - low).max(1e-6);
        let bytes: Vec<u8> = data
            .iter()
            .map(|&p| (((p - low) / span).clamp(0.0, 1.0) * 255.0 + 0.5) as u8)
            .collect();
        let mask = Mask::from_bytes(width, height, bytes)
            .ok_or_else(|| "cutout: the model's answer is the wrong size".to_owned())?;
        Ok(mask.shrunk(OBJECT_SHRINK))
    }

    /// BiRefNet V2 lite: the picture normalised as its training recipe
    /// says, then its `input_image` read for `output_image`. The answer is
    /// in logits rather than probabilities, so it goes through a sigmoid
    /// before it becomes the mask.
    fn quality_mask(&self, mut planes: Vec<f32>, width: u32, height: u32) -> Result<Mask, String> {
        const MEAN: [f32; 3] = [0.485, 0.456, 0.406];
        const STD: [f32; 3] = [0.229, 0.224, 0.225];
        let size = (width * height) as usize;
        for (channel, (mean, std)) in MEAN.iter().zip(STD).enumerate() {
            for value in &mut planes[channel * size..(channel + 1) * size] {
                *value = (*value - mean) / std;
            }
        }
        let input = Input {
            name: "input_image",
            dims: vec![1, 3, height as usize, width as usize],
            data: planes.into(),
        };
        let outputs = self.run(vec![input], &["output_image"])?;
        let logits = &outputs[0].data[..size.min(outputs[0].data.len())];
        let scores: Vec<f32> = logits
            .iter()
            .map(|&logit| 1.0 / (1.0 + (-logit).exp()))
            .collect();
        let mask = probabilities(&scores, size, width, height)?;
        Ok(mask.shrunk(OBJECT_SHRINK))
    }

    fn person_mask(&self, planes: Vec<f32>, width: u32, height: u32) -> Result<Mask, String> {
        let size = (width * height) as usize;
        let mut inputs = vec![Input {
            name: "src",
            dims: vec![1, 3, height as usize, width as usize],
            data: planes.into(),
        }];
        let carried = self
            .state
            .lock()
            .map_err(|_| "cutout state poisoned".to_owned())?
            .take();
        const STATES: [&str; 4] = ["r1i", "r2i", "r3i", "r4i"];
        match carried {
            Some(state) if state.len() == 4 => {
                for (name, output) in STATES.iter().zip(state) {
                    inputs.push(Input {
                        name,
                        dims: output.dims,
                        data: output.data.into(),
                    });
                }
            }
            _ => {
                for name in STATES {
                    inputs.push(Input {
                        name,
                        dims: vec![1, 1, 1, 1],
                        data: vec![0.0f32].into(),
                    });
                }
            }
        }
        // The frame is already at the working size; the model's own
        // downsample stays at one.
        inputs.push(Input {
            name: "downsample_ratio",
            dims: vec![1],
            data: vec![1.0f32].into(),
        });
        let mut outputs = self.run(inputs, &["pha", "r1o", "r2o", "r3o", "r4o"])?;
        let alpha = outputs.remove(0);
        if let Ok(mut state) = self.state.lock() {
            *state = Some(outputs);
        }
        probabilities(&alpha.data, size, width, height)
    }
}

/// The frame as the models read it: three planes of `0..=1`, red then
/// green then blue, at `width` × `height`, nearest-sampled from the frame.
fn planes(frame: &Frame, width: u32, height: u32) -> Vec<f32> {
    let (fw, fh) = (frame.width() as usize, frame.height() as usize);
    let (width, height) = (width as usize, height as usize);
    let pixels = frame.pixels();
    let mut data = vec![0f32; 3 * width * height];
    for c in 0..3 {
        for y in 0..height {
            let sy = (y * fh / height).min(fh - 1);
            for x in 0..width {
                let sx = (x * fw / width).min(fw - 1);
                data[(c * height + y) * width + x] =
                    f32::from(pixels[(sy * fw + sx) * BYTES_PER_PIXEL + c]) / 255.0;
            }
        }
    }
    data
}

/// The same planes, bilinearly resampled: the precision model was trained
/// on a smooth resize, and nearest sampling aliases the edges it exists to
/// find.
fn smooth_planes(frame: &Frame, width: u32, height: u32) -> Vec<f32> {
    let (fw, fh) = (frame.width() as usize, frame.height() as usize);
    let (width, height) = (width as usize, height as usize);
    let pixels = frame.pixels();
    let mut data = vec![0f32; 3 * width * height];
    for c in 0..3 {
        for y in 0..height {
            let fy =
                (((y as f32 + 0.5) * fh as f32 / height as f32) - 0.5).clamp(0.0, (fh - 1) as f32);
            let y0 = fy.floor() as usize;
            let y1 = (y0 + 1).min(fh - 1);
            let ty = fy - y0 as f32;
            for x in 0..width {
                let fx = (((x as f32 + 0.5) * fw as f32 / width as f32) - 0.5)
                    .clamp(0.0, (fw - 1) as f32);
                let x0 = fx.floor() as usize;
                let x1 = (x0 + 1).min(fw - 1);
                let tx = fx - x0 as f32;
                let at = |sx: usize, sy: usize| {
                    f32::from(pixels[(sy * fw + sx) * BYTES_PER_PIXEL + c]) / 255.0
                };
                let top = at(x0, y0) * (1.0 - tx) + at(x1, y0) * tx;
                let bottom = at(x0, y1) * (1.0 - tx) + at(x1, y1) * tx;
                data[(c * height + y) * width + x] = top * (1.0 - ty) + bottom * ty;
            }
        }
    }
    data
}

/// A model's `0..=1` answer as a mask.
fn probabilities(data: &[f32], size: usize, width: u32, height: u32) -> Result<Mask, String> {
    let bytes: Vec<u8> = data
        .iter()
        .take(size)
        .map(|&p| (p.clamp(0.0, 1.0) * 255.0 + 0.5) as u8)
        .collect();
    Mask::from_bytes(width, height, bytes)
        .ok_or_else(|| "cutout: the model's answer is the wrong size".to_owned())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_model_loads_and_answers_a_mask_of_its_size() {
        let segmenter = Segmenter::selfie().expect("loads");
        // A flat grey picture is nobody: the mask should lean background.
        let mut frame = Frame::black(64, 48);
        for pixel in frame.pixels_mut().chunks_exact_mut(4) {
            pixel[..3].copy_from_slice(&[128, 128, 128]);
        }
        let mask = segmenter.mask(&frame).expect("runs");
        assert_eq!((mask.width(), mask.height()), (MODEL_SIZE, MODEL_SIZE));
        let mean = mask.bytes().iter().map(|&v| u32::from(v)).sum::<u32>() / (256 * 256);
        assert!(mean < 128, "a blank picture read as mostly person: {mean}");
    }

    #[test]
    fn the_person_model_works_at_the_pictures_shape() {
        let segmenter = Segmenter {
            kind: Kind::Person,
            name: ModelId::Person.name(),
            model: Mutex::new(Model::from_bytes(SELFIE).expect("loads")),
            state: Mutex::new(None),
        };
        assert_eq!(segmenter.input_size(1920, 1080), (768, 432));
        assert_eq!(segmenter.input_size(1080, 1920), (432, 768));
        assert_eq!(segmenter.input_size(1000, 1000), (768, 768));
    }
}
