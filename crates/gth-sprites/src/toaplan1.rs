//! Toaplan 1 (FBNeo `src/burn/drv/toaplan/d_toaplan1.cpp`): a stub until its decoder lands
//! (docs/sprite-boards/toaplan1.md). It will read named areas of our FBNeo fork (the drawn sprite
//! buffers); until then binding fails.

use gth_core::Core;

/// Fails: the decoder isn't written yet.
pub(crate) fn bind(_core: &mut Core) -> Result<Box<dyn crate::Board>, String> {
    Err(crate::NOT_WRITTEN.into())
}
