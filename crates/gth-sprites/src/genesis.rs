//! The Genesis VDP's sprite attribute table (genesis_plus_gx): a stub until its decoder lands
//! (docs/sprite-boards/genesis.md). It will read the VDP's VRAM and registers through
//! `Core::memory`, on our core fork; until then binding fails.

use gth_core::Core;

/// Fails: the decoder isn't written yet.
pub(crate) fn bind(_core: &mut Core) -> Result<Box<dyn crate::Board>, String> {
    Err(crate::NOT_WRITTEN.into())
}
