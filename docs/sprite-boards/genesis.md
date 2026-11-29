# `genesis`: Genesis / Mega Drive

Status: **stub**. `sprite_hw = "genesis"` parses, but binding fails with "decoder not written"
(`crates/gth-sprites/src/genesis.rs`), so `--sprites yes` fails the export saying so. A game's
`game.toml` sets this `sprite_hw` only once the decoder lands; the decoder's change fills this
doc in (as docs/sprite-boards/psikyo.md: games, core, screen, which list a read gives, fields,
owner plane if any, tests, with the coverage check's scores at both timings).

- **Board**: genesis_plus_gx.
- **Planned source**: the VDP's VRAM and registers through memory ids of our core fork (`Core::memory`).
- **Expected read timing**: after the frame (readers.md's expectation for consoles), to be
  measured by the coverage check: the core may run the vblank lines, where games update the
  sprite table, inside `retro_run`, which would leave the next frame's list (before the frame).
