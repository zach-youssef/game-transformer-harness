# `pgm`: IGS PolyGame Master

Status: **stub**. `sprite_hw = "pgm"` parses, but binding fails with "decoder not written"
(`crates/gth-sprites/src/pgm.rs`), so `--sprites yes` fails the export saying so. A game's
`game.toml` sets this `sprite_hw` only once the decoder lands; the decoder's change fills this
doc in (as docs/sprite-boards/psikyo.md: games, core, screen, which list a read gives, fields,
owner plane if any, tests, with the coverage check's scores at both timings).

- **Board**: FBNeo's `pgm` driver (Ketsui, DoDonPachi Dai-Ou-Jou).
- **Planned source**: the driver's named areas `Sprite Buffer` and `Zoom Regs`.
- **Expected read timing**: after the frame.
