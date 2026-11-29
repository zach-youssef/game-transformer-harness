# `testcore`: the test core's marker list

Status: decoder written (`crates/gth-sprites/src/testcore.rs`). It runs the whole sprite path
(binding, reads, owner planes, shards) in CI.

- **Games**: `gth_testcore` with the core option `gth_testcore_sprites = "on"`; the core and
  its marker list are in docs/libretro.md, "Test core".
- **Core**: `gth_testcore`, whose named-area interface offers `gth_testcore sprites` (a count
  byte, then 9 entries of x, y (i16) and width, height (u8), little-endian) and `gth_testcore
  owner plane`. Binding needs the interface and the list's area.
- **Screen**: 320 x 240.

## Which list a read gives

The core buffers the list after each frame (and on load, reset and `unserialize`) and draws it
in the next, as Psikyo does, so a read between frames gives the list the next frame draws.

## Fields

`code` is the marker's index, `cols` and `rows` are 1, and the other fields are 0.

## Owner plane

`gth_testcore owner plane`: 0 for the background, 1 + its index for a marker, `square` 0xFF00
and `buttons` 0xFF01 (a held button's cell) standing in for tilemap layers.
