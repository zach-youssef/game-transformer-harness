//! Readers of offline datasets' own file formats (docs/recording-format.md, "Imported
//! datasets"): TFRecord files ([`tfrecord`]), the `tf.train.Example` records in them
//! ([`example`]), and RL Unplugged's Atari episodes ([`rlu`]), whose frames are decoded here
//! because that is per-frame work. The shards are written by `gth_record::write_dataset`.

pub mod example;
pub mod rlu;
pub mod tfrecord;

use std::path::{Path, PathBuf};

pub use rlu::{RluEpisode, read_rlu_slice};

/// Everything that can go wrong reading a dataset file. Not `#[non_exhaustive]`: `gth-py`
/// maps every variant to a Python exception.
#[derive(Debug, thiserror::Error)]
pub enum Error {
    /// The file couldn't be opened or read.
    #[error("cannot read {path}: {source}")]
    Io {
        path: PathBuf,
        source: std::io::Error,
    },
    /// The file isn't in the format it is read as, is truncated or corrupt, or doesn't hold
    /// what the caller asked for.
    #[error("invalid dataset file {path}: {reason}")]
    Format { path: PathBuf, reason: String },
}

pub type Result<T, E = Error> = std::result::Result<T, E>;

fn format_error(path: &Path, reason: impl Into<String>) -> Error {
    Error::Format {
        path: path.to_owned(),
        reason: reason.into(),
    }
}
