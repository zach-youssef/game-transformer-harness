//! The PC Engine VDC's sprite attribute table (beetle-pce-fast): a stub until its decoder lands
//! (docs/sprite-boards/pce.md). It will read a private memory id of our core fork, through
//! `Core::memory`; until then binding fails.

use gth_core::Core;

/// Fails: the decoder isn't written yet.
pub(crate) fn bind(_core: &mut Core) -> Result<Box<dyn crate::Board>, String> {
    Err(crate::NOT_WRITTEN.into())
}
