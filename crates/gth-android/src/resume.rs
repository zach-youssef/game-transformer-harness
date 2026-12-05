//! The resume state (docs/android.md, "Resume"): where the game was when play last
//! stopped, so "Continue" goes on from there. `<states_dir>/<game_id>.resume` is the core's
//! savestate and `<game_id>.resume.toml` says what made it. It is derived from the ROM, so
//! it never leaves the phone and is never uploaded (docs/roms.md).
//!
//! It is not part of any recording: every recording starts from its own savestate, written
//! into it, so a resume state that is lost or refused costs the player their place, never
//! data.

use std::path::{Path, PathBuf};
use std::time::{SystemTime, UNIX_EPOCH};

use gth_core::Core;
use serde::{Deserialize, Serialize};

/// `<game_id>.resume.toml`.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
struct Meta {
    /// The core's `library_version` when it saved: a savestate is only trusted on the
    /// version that made it.
    library_version: String,
    /// SHA-256 of the savestate file, so a write cut short by a kill is seen.
    sha256: String,
    saved_unix: u64,
}

/// One game's resume state files.
#[derive(Debug, Clone)]
pub struct Resume {
    state: PathBuf,
    meta: PathBuf,
}

impl Resume {
    pub fn new(states_dir: &Path, game_id: &str) -> Resume {
        Resume {
            state: states_dir.join(format!("{game_id}.resume")),
            meta: states_dir.join(format!("{game_id}.resume.toml")),
        }
    }

    /// Saves the core's state. Call while no frame is running; a recording may be running
    /// (taking a savestate doesn't change the emulation, as the desktop's practice slot).
    /// The state file is written first and the meta last, each through a temporary file and
    /// a rename, so a kill at any point leaves either the old pair or a pair `load` refuses.
    pub fn save(&self, core: &mut Core) -> Result<(), String> {
        let state = core
            .serialize()
            .map_err(|error| format!("cannot save the resume state: {error}"))?;
        if let Some(dir) = self.state.parent() {
            std::fs::create_dir_all(dir).map_err(|e| format!("{}: {e}", dir.display()))?;
        }
        write_atomically(&self.state, &state)?;
        let meta = Meta {
            library_version: core.system_info().library_version.clone(),
            sha256: sha256(&self.state)?,
            saved_unix: SystemTime::now()
                .duration_since(UNIX_EPOCH)
                .map_or(0, |d| d.as_secs()),
        };
        let text = toml::to_string(&meta).expect("the meta serializes");
        write_atomically(&self.meta, text.as_bytes())
    }

    /// Loads the saved state into `core`, before any recording starts. `Ok(true)`: loaded.
    /// `Ok(false)`: there was none. `Err(reason)`: there was one and it can't be used
    /// (another core version, a damaged file, the core refused it); both files are deleted
    /// and the core is reset to its power-on state, and the caller reports the reason
    /// (`Event::ResumeDiscarded`).
    pub fn load(&self, core: &mut Core) -> Result<bool, String> {
        if !self.state.exists() && !self.meta.exists() {
            return Ok(false);
        }
        let result = self.try_load(core);
        if result.is_err() {
            self.discard();
            core.reset();
        }
        result.map(|()| true)
    }

    fn try_load(&self, core: &mut Core) -> Result<(), String> {
        let read =
            |path: &Path| std::fs::read(path).map_err(|e| format!("{}: {e}", path.display()));
        let meta: Meta = toml::from_str(&String::from_utf8_lossy(&read(&self.meta)?))
            .map_err(|e| format!("{}: {e}", self.meta.display()))?;
        let version = &core.system_info().library_version;
        if &meta.library_version != version {
            return Err(format!(
                "it was saved by core version {}, and this is {version}",
                meta.library_version
            ));
        }
        if sha256(&self.state)? != meta.sha256 {
            return Err(format!("{} is damaged", self.state.display()));
        }
        core.unserialize(&read(&self.state)?)
            .map_err(|error| format!("the core refused it: {error}"))
    }

    /// Whether a resume state is saved (not whether it will load).
    pub fn exists(&self) -> bool {
        self.state.is_file() && self.meta.is_file()
    }

    /// Deletes both files (a refused state, or "Start over" in the app).
    pub fn discard(&self) {
        let _ = std::fs::remove_file(&self.state);
        let _ = std::fs::remove_file(&self.meta);
    }
}

fn sha256(path: &Path) -> Result<String, String> {
    gth_config::sha256_file(path).map_err(|error| format!("{}: {error}", path.display()))
}

fn write_atomically(path: &Path, bytes: &[u8]) -> Result<(), String> {
    let mut tmp = path.as_os_str().to_owned();
    tmp.push(".tmp");
    let tmp = PathBuf::from(tmp);
    std::fs::write(&tmp, bytes)
        .and_then(|()| std::fs::rename(&tmp, path))
        .map_err(|error| format!("{}: {error}", path.display()))
}
