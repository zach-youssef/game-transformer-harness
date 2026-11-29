//! The test core's marker list (docs/libretro.md, "Test core"): a count byte, then up to 9
//! entries of x, y (i16), width, height (u8), little-endian. The core buffers it after each
//! frame and draws it in the next, as Psikyo does, so the full path runs in CI. With
//! `gth_testcore_sprites = "after"` the core exposes instead the list the last frame drew,
//! under another name, which this decoder reads after the frame: the after-frame path runs in
//! CI too.

use gth_core::Core;

use crate::{MaskArea, MaskCodes, ReadTiming, Sprite, area, require_areas};

const SPRITES: &str = "gth_testcore sprites";
/// The same layout: the list the last drawn frame drew (`gth_testcore_sprites = "after"`).
const DRAWN: &str = "gth_testcore drawn sprites";
const MAX: usize = 9;
const ENTRY_SIZE: usize = 6;
const SIZE: usize = 1 + MAX * ENTRY_SIZE;
const OWNER: &str = "gth_testcore owner plane";

struct Testcore {
    /// [`SPRITES`] or [`DRAWN`], whichever the core offers.
    list: &'static str,
    timing: ReadTiming,
}

/// The marker list, through the test core's named-area interface: the buffered list, read
/// before the frame, or else the drawn one, read after it.
pub(crate) fn bind(core: &mut Core) -> Result<Box<dyn crate::Board>, String> {
    require_areas(core)?;
    let (list, timing) = if core.area(SPRITES).is_some() {
        (SPRITES, ReadTiming::BeforeFrame)
    } else if core.area(DRAWN).is_some() {
        (DRAWN, ReadTiming::AfterFrame)
    } else {
        return Err(format!(
            "the core has neither area \"{SPRITES}\" nor \"{DRAWN}\""
        ));
    };
    area(core, list, SIZE)?;
    Ok(Box::new(Testcore { list, timing }))
}

impl crate::Board for Testcore {
    fn read(&self, core: &mut Core, out: &mut Vec<Sprite>) -> Result<(), String> {
        let list = area(core, self.list, SIZE)?;
        let count = usize::from(list[0]);
        if count > MAX {
            return Err(format!("{count} sprites, more than {MAX}"));
        }
        out.extend(
            list[1..]
                .as_chunks::<ENTRY_SIZE>()
                .0
                .iter()
                .take(count)
                .enumerate()
                .map(|(i, entry)| Sprite {
                    x: i16::from_le_bytes([entry[0], entry[1]]),
                    y: i16::from_le_bytes([entry[2], entry[3]]),
                    width: u16::from(entry[4]),
                    height: u16::from(entry[5]),
                    code: i as u32,
                    cols: 1,
                    rows: 1,
                    ..Sprite::default()
                }),
        );
        Ok(())
    }

    fn timing(&self) -> ReadTiming {
        self.timing
    }

    fn screen(&self) -> [u32; 2] {
        [320, 240]
    }

    /// The square and the held buttons' cells stand in for tilemap layers.
    fn mask_area(&self) -> Option<MaskArea> {
        Some(MaskArea {
            name: OWNER,
            codes: MaskCodes {
                backdrop: 0,
                first_sprite: 1,
                layers: vec![("square", 0xFF00), ("buttons", 0xFF01)],
            },
        })
    }
}
