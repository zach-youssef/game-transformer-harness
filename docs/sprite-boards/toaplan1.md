# `toaplan1`: Toaplan 1

Status: **stub**. `sprite_hw = "toaplan1"` parses, but binding fails with "decoder not written"
(`crates/gth-sprites/src/toaplan1.rs`), so `--sprites yes` fails the export saying so. A game's
`game.toml` sets this `sprite_hw` only once the decoder lands; the decoder's change fills this
doc in (as docs/sprite-boards/psikyo.md: games, core, screen, which list a read gives, fields,
owner plane if any, tests, with the coverage check's scores at both timings).

- **Board**: FBNeo's `d_toaplan1.cpp` (Truxton's board and its siblings).
- **Planned source**: named areas for the drawn sprite buffers (`DrvSprBuf`, `DrvSprSizeBuf`), from a commit on our FBNeo fork.
- **Expected read timing**: before the frame: the driver draws the frame from a list it buffered earlier, as Psikyo's does.
