//! RL Unplugged's Atari episodes (Gulcehre et al. 2020), `atari_episodes_ordered/<Game>/
//! run_<N>-<ckpt:05>-of-<shards:05>`: one gzipped TFRecord file per DQN-Replay checkpoint,
//! one `tf.train.Example` per episode, in the order the agent played them
//! (docs/recording-format.md, "RL Unplugged"). [`read_rlu_slice`] reads a contiguous slice of
//! a file's steps and decodes the slice's PNG frames.

use std::io::Cursor;
use std::num::NonZeroU64;
use std::path::Path;

use crate::example::{Feature, Features, parse_example};
use crate::tfrecord::Records;
use crate::{Result, format_error};

/// The per-step features every episode holds, one value per step.
pub const STEP_FEATURES: [&str; 5] = [
    "observations",
    "actions",
    "clipped_rewards",
    "unclipped_rewards",
    "discounts",
];

/// The part of one episode (one record) inside a slice: its step labels and decoded frames
/// for the steps `offset..offset + actions.len()`.
#[derive(Debug, Clone, PartialEq)]
pub struct RluEpisode {
    /// The record's index in the file.
    pub record: u64,
    /// The record's `checkpoint_idx` and `episode_idx`.
    pub checkpoint_idx: i64,
    pub episode_idx: i64,
    /// Steps in the whole episode.
    pub length: usize,
    /// The file's step index (counting every record's steps in order) of the episode's step
    /// 0.
    pub first: u64,
    /// The episode's first step in the slice.
    pub offset: usize,
    /// Per step in the slice: the action index (the game's minimal set), the clipped and
    /// unclipped rewards, and the discount (0 at a terminal step, else 1).
    pub actions: Vec<i64>,
    pub clipped_rewards: Vec<f32>,
    pub unclipped_rewards: Vec<f32>,
    pub discounts: Vec<f32>,
    /// The steps' frames, `uint8[steps, height, width]` row-major: one 8-bit gray PNG each.
    pub frames: Vec<u8>,
    pub height: usize,
    pub width: usize,
}

/// Reads the steps `start..start + count` of the RL Unplugged Atari file `path`, counting
/// every record's steps in file order, as one [`RluEpisode`] per record the slice touches.
/// Every record up to the slice's end is checked (the features, their kinds and lengths, and
/// discounts of 0 or 1 with a 0 only on the last step); only the slice's frames are decoded,
/// and all of them must be 8-bit gray PNGs of one size.
///
/// # Errors
/// [`crate::Error::Format`] if a record or frame doesn't fit the format, or the file ends
/// before the slice does (naming its step count); [`crate::Error::Io`] if reading fails.
pub fn read_rlu_slice(path: &Path, start: u64, count: NonZeroU64) -> Result<Vec<RluEpisode>> {
    let end = start
        .checked_add(count.get())
        .ok_or_else(|| format_error(path, "the slice's end overflows"))?;
    let mut records = Records::open(path)?;
    let mut data = Vec::new();
    let mut episodes = Vec::new();
    let mut size: Option<(usize, usize)> = None;
    let mut position = 0u64;
    while position < end {
        let record = records.index();
        if !records.next_into(&mut data)? {
            return Err(format_error(
                path,
                format!("the slice ends at step {end}, past the file's {position} steps"),
            ));
        }
        let error = |reason: String| format_error(path, format!("record {record}: {reason}"));
        let features = parse_example(&data).map_err(error)?;
        let steps = Steps::of(&features).map_err(error)?;
        let length = steps.actions.len();
        let (lo, hi) = (
            start.max(position) - position,
            end.min(position + length as u64) - position,
        );
        if lo < hi {
            let (lo, hi) = (lo as usize, hi as usize);
            let (frames, height, width) =
                decode_frames(&steps.observations[lo..hi], &mut size).map_err(error)?;
            episodes.push(RluEpisode {
                record,
                checkpoint_idx: scalar(&features, "checkpoint_idx").map_err(error)?,
                episode_idx: scalar(&features, "episode_idx").map_err(error)?,
                length,
                first: position,
                offset: lo,
                actions: steps.actions[lo..hi].to_vec(),
                clipped_rewards: steps.clipped_rewards[lo..hi].to_vec(),
                unclipped_rewards: steps.unclipped_rewards[lo..hi].to_vec(),
                discounts: steps.discounts[lo..hi].to_vec(),
                frames,
                height,
                width,
            });
        }
        position += length as u64;
    }
    Ok(episodes)
}

/// An episode's per-step features, checked against each other.
struct Steps<'a, 'f> {
    observations: &'f [&'a [u8]],
    actions: &'f [i64],
    clipped_rewards: &'f [f32],
    unclipped_rewards: &'f [f32],
    discounts: &'f [f32],
}

impl<'a, 'f> Steps<'a, 'f> {
    fn of(features: &'f Features<'a>) -> Result<Self, String> {
        let get = |name: &str| {
            features
                .get(name)
                .ok_or_else(|| format!("no {name:?} feature"))
        };
        let floats = |name: &str| match get(name)? {
            Feature::Float(values) => Ok(values.as_slice()),
            other => Err(format!("{name:?} is {}, not float", other.kind())),
        };
        let Feature::Bytes(observations) = get("observations")? else {
            return Err("\"observations\" isn't bytes".to_owned());
        };
        let Feature::Int64(actions) = get("actions")? else {
            return Err("\"actions\" isn't int64".to_owned());
        };
        let steps = Self {
            observations,
            actions,
            clipped_rewards: floats("clipped_rewards")?,
            unclipped_rewards: floats("unclipped_rewards")?,
            discounts: floats("discounts")?,
        };
        let lengths = [
            steps.observations.len(),
            steps.actions.len(),
            steps.clipped_rewards.len(),
            steps.unclipped_rewards.len(),
            steps.discounts.len(),
        ];
        if lengths[0] == 0 || lengths.iter().any(|&n| n != lengths[0]) {
            return Err(format!(
                "the per-step features {STEP_FEATURES:?} have {lengths:?} values, not one \
                 length of at least 1"
            ));
        }
        let last = lengths[0] - 1;
        for (i, &discount) in steps.discounts.iter().enumerate() {
            if discount != 1.0 && !(discount == 0.0 && i == last) {
                return Err(format!(
                    "step {i}'s discount is {discount}: discounts are 1, or 0 on the last step"
                ));
            }
        }
        Ok(steps)
    }
}

fn scalar(features: &Features<'_>, name: &str) -> Result<i64, String> {
    match features.get(name) {
        Some(Feature::Int64(values)) if values.len() == 1 => Ok(values[0]),
        Some(other) => Err(format!("{name:?} isn't one int64 ({})", other.kind())),
        None => Err(format!("no {name:?} feature")),
    }
}

/// Decodes 8-bit gray PNGs, all of the size in `size` (set by the first one when `None`).
fn decode_frames(
    pngs: &[&[u8]],
    size: &mut Option<(usize, usize)>,
) -> Result<(Vec<u8>, usize, usize), String> {
    let mut frames = Vec::new();
    for (i, png) in pngs.iter().enumerate() {
        let mut decoder = png::Decoder::new(Cursor::new(*png));
        decoder.set_transformations(png::Transformations::IDENTITY);
        let mut reader = decoder
            .read_info()
            .map_err(|e| format!("frame {i} isn't a PNG: {e}"))?;
        let info = reader.info();
        let (width, height) = (info.width as usize, info.height as usize);
        if info.color_type != png::ColorType::Grayscale || info.bit_depth != png::BitDepth::Eight {
            return Err(format!(
                "frame {i} is {:?} at {:?}, not 8-bit grayscale",
                info.color_type, info.bit_depth
            ));
        }
        let (h, w) = *size.get_or_insert((height, width));
        if (height, width) != (h, w) {
            return Err(format!(
                "frame {i} is {height}x{width}, not {h}x{w} like the first"
            ));
        }
        let at = frames.len();
        frames.resize(at + h * w, 0);
        reader
            .next_frame(&mut frames[at..])
            .map_err(|e| format!("frame {i} doesn't decode: {e}"))?;
    }
    let (h, w) = size.unwrap_or((0, 0));
    Ok((frames, h, w))
}
