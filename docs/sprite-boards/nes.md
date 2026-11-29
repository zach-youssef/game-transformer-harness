# `nes`: NES

Status: **stub**. `sprite_hw = "nes"` parses, but binding fails with "decoder not written"
(`crates/gth-sprites/src/nes.rs`), so `--sprites yes` fails the export saying so. A game's
`game.toml` sets this `sprite_hw` only once the decoder lands; the decoder's change fills this
doc in (as docs/sprite-boards/psikyo.md: games, core, screen, which list a read gives, fields,
owner plane if any, tests, with the coverage check's scores at both timings).

- **Board**: fceumm.
- **Planned source**: the core's memory-map regions `SPRAM` and `PPUREG` (`Core::read_mapped`); no named areas.
- **Expected read timing**: after the frame (readers.md's expectation for consoles), to be
  measured by the coverage check.
