//! IGS PolyGame Master (FBNeo `src/burn/drv/pgm/`): a stub until its decoder lands
//! (docs/sprite-boards/pgm.md). It will read the driver's named areas (`Sprite Buffer`, `Zoom
//! Regs`); until then binding fails.

use gth_core::Core;

/// Fails: the decoder isn't written yet.
pub(crate) fn bind(_core: &mut Core) -> Result<Box<dyn crate::Board>, String> {
    Err(crate::NOT_WRITTEN.into())
}
