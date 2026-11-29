# `cave68k`: Cave's 68000 boards

Status: **stub**. `sprite_hw = "cave68k"` parses, but binding fails with "decoder not written"
(`crates/gth-sprites/src/cave68k.rs`), so `--sprites yes` fails the export saying so. A game's
`game.toml` sets this `sprite_hw` only once the decoder lands; the decoder's change fills this
doc in (as docs/sprite-boards/psikyo.md: games, core, screen, which list a read gives, fields,
owner plane if any, tests, with the coverage check's scores at both timings).

- **Board**: FBNeo's `cave_sprite.cpp` (DoDonPachi, ESP Ra.De. and the other 68000 Cave games).
- **Planned source**: named areas for the decoded sprite list (`pSpriteList`, `nLastSprite`), from a commit on our FBNeo fork.
- **Expected read timing**: after the frame: the decoded list is the one the frame just drew.
