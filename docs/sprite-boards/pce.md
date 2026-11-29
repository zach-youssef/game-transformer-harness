# `pce`: PC Engine

Status: **stub**. `sprite_hw = "pce"` parses, but binding fails with "decoder not written"
(`crates/gth-sprites/src/pce.rs`), so `--sprites yes` fails the export saying so. A game's
`game.toml` sets this `sprite_hw` only once the decoder lands; the decoder's change fills this
doc in (as docs/sprite-boards/psikyo.md: games, core, screen, which list a read gives, fields,
owner plane if any, tests, with the coverage check's scores at both timings).

- **Board**: beetle-pce-fast (`mednafen_pce_fast`).
- **Planned source**: a private memory id of our core fork for the VDC's sprite attribute table (`Core::memory`).
- **Expected read timing**: after the frame (readers.md's expectation for consoles), to be
  measured by the coverage check: the core may run the vblank lines, where games update the
  sprite table, inside `retro_run`, which would leave the next frame's list (before the frame).
