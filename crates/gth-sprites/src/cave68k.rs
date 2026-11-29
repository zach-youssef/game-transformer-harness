//! Cave's 68000 boards (FBNeo `src/burn/drv/cave/cave_sprite.cpp`): a stub until its decoder lands
//! (docs/sprite-boards/cave68k.md). It will read named areas of our FBNeo fork (the decoded sprite
//! list); until then binding fails.

use gth_core::Core;

/// Fails: the decoder isn't written yet.
pub(crate) fn bind(_core: &mut Core) -> Result<Box<dyn crate::Board>, String> {
    Err(crate::NOT_WRITTEN.into())
}
