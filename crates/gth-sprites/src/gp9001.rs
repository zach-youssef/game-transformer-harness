//! Toaplan 2's GP9001 VDP (FBNeo `src/burn/drv/toaplan/toa_gp9001.cpp`): a stub until its decoder
//! lands (docs/sprite-boards/gp9001.md). It will read named areas of our FBNeo fork (each chip's
//! sprite buffer and registers); until then binding fails.

use gth_core::Core;

/// Fails: the decoder isn't written yet.
pub(crate) fn bind(_core: &mut Core) -> Result<Box<dyn crate::Board>, String> {
    Err(crate::NOT_WRITTEN.into())
}
