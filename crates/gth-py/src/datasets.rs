//! `_native.read_rlu_slice`: an RL Unplugged Atari file's steps (`gth_datasets`), which
//! `gtharness.importers.rl_unplugged` writes as shards.

use std::num::NonZeroU64;
use std::path::PathBuf;

use numpy::IntoPyArray;
use pyo3::exceptions::PyValueError;
use pyo3::prelude::*;
use pyo3::types::PyDict;

use crate::errors;
use crate::frame::into_frames_array;

/// Reads the steps `start..start + count` of the RL Unplugged Atari file `path`
/// (`gth_datasets::read_rlu_slice`, GIL released): one dict per episode the slice touches,
/// with the record's `record`, `checkpoint_idx`, `episode_idx`, `length`, `first` and
/// `offset`, and per step in the slice `actions` (int64), `clipped_rewards`,
/// `unclipped_rewards` and `discounts` (float32) and `frames` (`uint8[steps, height, width,
/// 1]`). Raises `ConfigError` if the file doesn't fit the format or ends before the slice.
#[pyfunction]
fn read_rlu_slice<'py>(
    py: Python<'py>,
    path: PathBuf,
    start: u64,
    count: u64,
) -> errors::Result<Vec<Bound<'py, PyDict>>> {
    let count =
        NonZeroU64::new(count).ok_or_else(|| PyValueError::new_err("count must be positive"))?;
    let episodes = py.detach(|| gth_datasets::read_rlu_slice(&path, start, count))?;
    let mut dicts = Vec::with_capacity(episodes.len());
    for episode in episodes {
        let dict = PyDict::new(py);
        dict.set_item("record", episode.record)?;
        dict.set_item("checkpoint_idx", episode.checkpoint_idx)?;
        dict.set_item("episode_idx", episode.episode_idx)?;
        dict.set_item("length", episode.length)?;
        dict.set_item("first", episode.first)?;
        dict.set_item("offset", episode.offset)?;
        let steps = episode.actions.len();
        dict.set_item("actions", episode.actions.into_pyarray(py))?;
        dict.set_item("clipped_rewards", episode.clipped_rewards.into_pyarray(py))?;
        dict.set_item(
            "unclipped_rewards",
            episode.unclipped_rewards.into_pyarray(py),
        )?;
        dict.set_item("discounts", episode.discounts.into_pyarray(py))?;
        dict.set_item(
            "frames",
            into_frames_array(py, episode.frames, steps, episode.height, episode.width, 1),
        )?;
        dicts.push(dict);
    }
    Ok(dicts)
}

pub fn register(module: &Bound<'_, PyModule>) -> PyResult<()> {
    module.add_function(wrap_pyfunction!(read_rlu_slice, module)?)?;
    Ok(())
}
