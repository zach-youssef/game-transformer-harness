//! The NES PPU's sprite table (fceumm): a stub until its decoder lands (docs/sprite-boards/nes.md).
//! It will read the core's memory map (`SPRAM`, `PPUREG`), through `Core::read_mapped`; until then
//! binding fails.

use gth_core::Core;

/// Fails: the decoder isn't written yet.
pub(crate) fn bind(_core: &mut Core) -> Result<Box<dyn crate::Board>, String> {
    Err(crate::NOT_WRITTEN.into())
}
