# Gunbird

Psikyo's vertical shooter (arcade, 1994), the World set (`gunbird.zip`). It runs on FBNeo (`fbneo`, the pinned fork: docs/cores.md, "Forks"). `game.toml` here is
the config; this file says where each part that is final comes from, so it can be checked
again (for example after a core bump). The orientation, the reset and the episode end are
stubs until G6: the reset is 16 frames from power-on (past the boot frames, where the RAM
variables hold garbage), which leaves the game in attract mode, and nothing ends an episode.
A policy can't coin or start, so until G6's reset starts a game, rewards from `[ram]` stay 0
and `gth evaluate` scores nothing on this game.

## Buttons

FBNeo's button 1 (RetroPad B) fires and button 2 (A) bombs, so `b` is the shot slot and `a`
the bomb slot. Holding the shot fires once and then nothing: it has to be tapped (3 frames on,
3 off scores; held, a session scores 0).

## Credit and start

Not part of the config yet (G6's reset). From power-on the game takes a coin (RetroPad Select)
from about frame 600; Start then starts a one-player game, and the ship is in play about 100
frames later. The tests and `searches/lives.toml` do this themselves: 600 frames idle, Select
for 8, 30 idle, Start for 8, then 60 idle (the tests) or 100 (the search) before playing.

## RAM variables

For rewards and scoring only: a policy never reads them. All in the 68k work RAM
(`system_ram`, 128 KB), which FBNeo exposes as host-endian 16-bit words: a 68k long reads as
`be` with `swap16`, and the 68k byte at address X is at offset X^1. Found by dumping the RAM
each frame of scripted sessions (credit, start, tapped shot, random moves, and with the lives
byte rewritten through a savestate to keep a ship alive) and comparing with the HUD and the
screen, then confirmed with RAM search (docs/games.md, "RAM search"); `tests/test_psikyo.py`
reruns the searches.

| Variable | Offset | Encoding | Evidence |
|---|---|---|---|
| `score` | 0x2f4 | `be` with `swap16`, 4 bytes (a 68k long) | RAM dumps against the HUD (200, 800, 1400, 7400); confirmed by a search over every view in `tests/test_psikyo.py`, tapping the shot from the start, which narrows to these 4 bytes (and the 2-byte view of the low word) |
| `lives` | 0x328 | `le`, 1 byte | `searches/lives.toml`: no input after the start, against the HUD (3, 2, 1, 0) |
| `stage` | 0xf6f | `le`, 1 byte | RAM dumps over four boss kills in a 72000-frame session with the ship kept alive (1, 2, 3, 4), against the screen |

What the values mean:

- `score` is the HUD's number. Each continue adds 1 to it, so the ones digit counts continues
  (13401, 13402, ...).
- `lives` counts the ships including the one in play (the HUD shows one icon fewer): 3 at the
  start, then 2, 1, and 0 with GAME OVER. It is 0 in attract mode and before a game, so once
  G6's reset starts a game, `lives == 0` can end the episode.
- `stage` counts the stages cleared: 0 in the first, +1 at each boss kill (with the explosion,
  before the screen between stages). Gunbird plays its first stages in a random order, so this
  is a count, not which stage. A new game after GAME OVER keeps the count (only a power-on
  clears it), so it is only meaningful within the first game after a reset. From power-on it
  reads garbage (222) for the first 11 frames.

Follow-up for G6: tests check `stage` only at 0 (before the first clear); its boss-kill
evidence comes from the RAM dumps above, which kept a ship alive by patching the lives byte,
so no test or search script reruns it yet.

Not mapped: bombs and the shot's power level (no reward needs them yet), and credits.
