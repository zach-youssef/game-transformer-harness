"""games/gunbird and games/s1945 (FBNeo's Psikyo driver) on the real core and the user's ROMs:
their recordings replay in a fresh process, and a savestate loaded into another core gives the
frames the live run did and, a few steps on, the live run's whole savestate (docs/performance.md,
"FBNeo and savestates"). Four things FBNeo's
savestates didn't hold make them depend on what the process ran before a load, each added by
a commit on our FBNeo fork (docs/cores.md, "Forks"):

- the sprite lists the driver copies out of sprite RAM at each vblank and draws two frames
  later (double-buffered sprites); without them the first two frames after a load show the
  sprites of whatever the process last ran, and settling can't help, since the settle frames
  buffer later sprite RAM than the saved run drew;
- the YM2610's resampling position and carried samples (Gunbird), and the LFO and envelope
  counters of its FM core; without them the chip's phases and volumes drift from the saved
  run's from the first frame after a load (the sound CPU could see it through the ADPCM flags);
- the YMF278B's render position and carried samples (Strikers 1945), which the scan used to
  zero on a load; without them its slots run ahead of the saved run's.

Settle frames stay at 1: FBNeo's libretro port repeats (dupes) the first frame a process
runs, since retro_get_system_av_info flags its video buffer for reallocation, so a fresh
process that loads a state and draws at once shows a cleared frame. The settle frame absorbs
it (docs/games.md, "Settle frames").

Their sprite-list labels (docs/recording-format.md, "Sprite labels") are checked against the
drawn frames, frame-exactly, and `gth capture`'s scripts (docs/recording-format.md, "Scripted
captures") export with them. Both games' owner planes (docs/recording-format.md, "Sprite
masks") are checked against the frames' colours, the palette and the sprites' boxes, and
Gunbird's against its lists' boxes at both read timings (conftest.py's `SpriteCoverage`).

Their RAM variables (games/<id>/README.md) are checked on a scripted session that scores and
loses every ship, and their searches still narrow to the config's addresses.

Skips without the ROM or the pinned core, as on CI (docs/testing.md); an FBNeo build without
the fork's commits isn't the pinned one, so it skips too."""

import itertools
import tomllib

import numpy as np
import pytest

from gtharness import _native
from gtharness.capture import CREDIT_EVERY, PULSE, SELECT, START, capture, player_name
from gtharness.env import GAMES_DIR, RetroEnv
from gtharness.ramsearch import assert_ram, run_script
from gtharness.record import Record
from gtharness.rewards import score_delta
from gtharness.shards import SPRITE_VISIBLE, Shard, ShardOptions, export_shards

GAMES = ["gunbird", "s1945"]
# The core's own picture size, so frames compare unresized.
OBS = (224, 320)
# The frame the check's resets from the state show is the fifth after the load, past the two
# frames the sprite lists are drawn late; the first frame after the load (ColdLoad.warm_first)
# is where those show.
# Steps with no button held from the state on (conftest.py's STATE_STEP), after which the live run's
# whole savestate is compared with the loaded cores'. The sound chips' state (the YM2610's and
# YMF278B's carried samples, the FM core's counters) doesn't reach the frames or RAM a recording
# checks, so only the savestate shows it.
SETTLED_STEPS = 15


@pytest.mark.parametrize("game_id", GAMES)
def test_recordings_replay_and_states_load_alike_in_a_fresh_process(game_id, replay_and_cold_load):
    load = replay_and_cold_load(game_id, obs=OBS, settle_frames=1, settled_steps=SETTLED_STEPS)
    # Why settling stays on: unsettled, a fresh FBNeo process dupes its first frame, so the
    # frame it shows right after the load is the cleared one, not the game's.
    assert not np.array_equal(load.fresh_first_unsettled, load.warm_first)
    assert not load.fresh_first_unsettled.any()


@pytest.mark.parametrize("game_id", GAMES)
def test_a_recording_of_play_replays_in_a_fresh_process(game_id, play_replays):
    play_replays(game_id)


# The sprite-label check's run: from the reset, random actions at one frame a step, through
# attract mode's static screens (credits, titles), where sprites move over a still background.
SPRITE_FRAMES = 2400


def _boxes(shard, frame_index: int, shape: tuple[int, int]) -> np.ndarray:
    """The union of frame index ``frame_index``'s visible sprite boxes."""
    mask = np.zeros(shape, bool)
    for sprite in shard.sprites(frame_index):
        if sprite["flags"] & SPRITE_VISIBLE:
            x, y = max(int(sprite["x"]), 0), max(int(sprite["y"]), 0)
            mask[y : max(int(sprite["y"]) + int(sprite["height"]), 0),
                 x : max(int(sprite["x"]) + int(sprite["width"]), 0)] = True  # fmt: skip
    return mask


@pytest.mark.parametrize("game_id", GAMES)
def test_sprite_labels_are_the_frame_s_own(game_id, rom, core, tmp_path):
    """Each frame's sprite list is the one that frame draws, not its neighbour's: where the
    background stands still, every pixel that changes from frame f - 1 to f lies in a sprite
    box of one of the two frames. Shifting the labels a frame either way leaves the leading or
    trailing edge of each moving sprite uncovered, so the right alignment covers best by a
    clear margin (docs/recording-format.md, "Sprite labels")."""
    content = rom(game_id)
    path = core(game_id)
    data = path.parent.parent
    env = RetroEnv.from_game(
        game_id,
        data,
        frameskip=1,
        obs_size=OBS,
        action_format="flat",
        reward=lambda previous, current: 0.0,
        sticky_prob=0.0,
        max_episode_frames=None,
        noop_max=0,
        later_episodes="reload",
        maxpool=False,
        grayscale=False,
        rom_dir=content.parent,
        core_path=path,
        record=Record(
            directory=tmp_path / "rec",
            recorder="scripted",
            player="random",
            license="CC0-1.0",
            checks_every=60,
        ),
    )
    rng = np.random.default_rng(5)
    try:
        env.reset()
        for _ in range(SPRITE_FRAMES):
            env.step(int(rng.integers(0, env.config.n_actions)))
    finally:
        env.close()
    options = ShardOptions(
        obs_size=OBS,
        crop=None,
        orientation=0,
        frameskip="recorded",
        filter="all",
        chunk_samples=256,
        interpolation="area",
        maxpool=False,
        grayscale=False,
        sprites=True,
        sprite_masks=False,
    )
    (result,) = export_shards(
        env.recordings, tmp_path / "shards", data, options, jobs=1, rom_dir=content.parent,
        core_path=path,
    )  # fmt: skip
    assert result.error is None, result.error
    with Shard(result.shard) as shard:
        # Unrotated and uncropped, the observation is the native screen.
        assert shard.sprite_hw == "psikyo" and shard.sprite_screen == (OBS[1], OBS[0])
        frames = np.concatenate([shard.frames(c) for c in range(shard.frame_chunks)])
        frames = frames.astype(np.int16)
        shown = shard.episode_frame.astype(np.int64) - 1  # the frame index each sample shows
        assert (np.diff(shown) == 1).all()
        cache: dict[int, np.ndarray] = {}

        def boxes(frame_index: int) -> np.ndarray:
            if frame_index not in cache:
                cache[frame_index] = _boxes(shard, frame_index, OBS)
            return cache[frame_index]

        uncovered = {-1: 0, 0: 0, 1: 0}
        used = 0
        for i in range(2, len(frames) - 2):
            f = int(shown[i])
            changed = np.abs(frames[i] - frames[i - 1]).sum(-1) > 0
            near = boxes(f - 2) | boxes(f - 1) | boxes(f) | boxes(f + 1)
            if not changed.any() or (changed & ~near).any():
                continue  # nothing moved, or the background did
            used += 1
            for shift in uncovered:
                covered = boxes(f - 1 + shift) | boxes(f + shift)
                uncovered[shift] += int((changed & ~covered).sum())
    assert used >= 200, f"only {used} frames with a still background"
    # Measured 1.66x (gunbird) and 1.77x (s1945) at the pin; one frame late or early is worse.
    assert uncovered[0] * 1.3 < min(uncovered[-1], uncovered[1]), uncovered


CAPTURE_FRAMES = 2400  # past random-play's first game start (a credit cycle every 480 frames)


@pytest.mark.parametrize("game_id", GAMES)
def test_captures_export_with_sprite_labels(game_id, rom, core, tmp_path):
    """`gth capture`'s scripts (docs/recording-format.md, "Scripted captures") record the game
    from its reset, and the recordings replay without desync into shards with every frame's
    sprite list, losing only the coin and start presses' samples. random-play really plays:
    attract mode ignores input, so two seeds' sprites diverge only once a credit starts a game."""
    content = rom(game_id)
    path = core(game_id)
    data = path.parent.parent
    runs = [("attract", None), ("random-play", 0), ("random-play", 1)]
    recordings = [
        capture(
            game_id,
            data,
            tmp_path / "rec",
            script=script,
            frames=CAPTURE_FRAMES,
            frameskip=1,
            seed=seed,
            license="CC0-1.0",
            checks_every=60,
            rom_dir=content.parent,
            core_path=path,
        )
        for script, seed in runs
    ]
    options = ShardOptions(
        obs_size=(112, 160),
        crop=None,
        orientation=0,
        frameskip=1,
        filter="all",
        chunk_samples=256,
        interpolation="area",
        maxpool=False,
        grayscale=False,
        sprites=True,
        sprite_masks=False,
    )
    results = export_shards(
        recordings, tmp_path / "shards", data, options, jobs=3, rom_dir=content.parent,
        core_path=path,
    )  # fmt: skip
    sprites = []
    for (script, seed), result in zip(runs, results, strict=True):
        assert result.error is None, result.error
        with Shard(result.shard) as shard:
            assert shard.meta["recording"]["player"] == player_name(script, seed)
            assert shard.meta["frames"] == CAPTURE_FRAMES
            assert len(shard.sprite_offsets) == CAPTURE_FRAMES + 1
            # Coin and start presses label no sample (the last observation is no sample either).
            presses = int((~shard.frame_labelled).sum())
            assert shard.meta["samples"] == CAPTURE_FRAMES - 1 - presses
            expected = 0 if script == "attract" else 5 * 2 * PULSE  # five credit cycles
            assert presses == expected
            drawn = np.diff(shard.sprite_offsets.astype(np.int64)) > 0
            assert drawn.mean() > 0.5, "most frames draw sprites"
            records = np.concatenate([shard.sprite_chunk(c) for c in range(shard.sprite_chunks)])
            offsets = shard.sprite_offsets.astype(np.int64)
            sprites.append([records[a:b].tobytes() for a, b in itertools.pairwise(offsets)])

    def differing(a, b):
        return sum(x != y for x, y in zip(a[CREDIT_EVERY:], b[CREDIT_EVERY:], strict=True))

    # The first frames, before a press shows, are the same attract mode in every capture.
    assert sprites[0][: 2 * PULSE] == sprites[1][: 2 * PULSE] == sprites[2][: 2 * PULSE]
    after = CAPTURE_FRAMES - CREDIT_EVERY
    # Measured at the pin, of 1,920 frames: from attract 1,908 (gunbird) and 1,907 (s1945) for
    # both seeds; seed 0 from seed 1, 1,858 and 1,837. Start replaced by a coin gave 154.
    left_attract = [differing(sprites[0], sprites[other]) for other in (1, 2)]
    assert min(left_attract) > after / 2, f"random-play left attract mode: {left_attract}"
    # A coin alone (no game started) still diverges from attract; only play tells two seeds apart.
    seeds = differing(sprites[1], sprites[2])
    assert seeds > after / 2, f"the seeds' inputs reach a game in play: {seeds} of {after} frames"


# The owner plane's check: frames of random play from the reset, of which it recolours ten.
MASK_FRAMES = 2400
MASK_CHECKED = 10


def _calc_col(palette: bytes) -> np.ndarray:
    """``int64[4096]``: the board's 4,096 palette entries as `_rgb555` of what FBNeo draws
    (psikyo_palette.cpp's CalcCol of the ``Palette`` area's host-order xRGB555 words, each
    channel's 5 bits widened to 8 by repeating the top ones)."""
    c = np.frombuffer(palette, "<u2")[:0x1000].astype(np.int64)
    r, g, b = (c & 0x7C00) >> 7, (c & 0x03E0) >> 2, (c & 0x001F) << 3
    return _rgb555(np.stack([r | r >> 5, g | g >> 5, b | b >> 5], -1))


def _rgb555(pixels: np.ndarray) -> np.ndarray:
    """Each ``[..., 3]`` 8-bit pixel's top 5 bits per channel, packed: the same for a CalcCol
    colour and for that colour after the core's 16-bit output (RGB565 or 0RGB1555) and the
    frame pipeline's widening back to 8 bits, so it compares them exactly."""
    q = pixels.astype(np.int64) >> 3
    return q[..., 0] << 10 | q[..., 1] << 5 | q[..., 2]


@pytest.mark.parametrize("game_id", GAMES)
def test_owner_planes_recolour_the_frames(game_id, rom, core, tmp_path):
    """The owner plane (docs/recording-format.md, "Sprite masks") says who drew each pixel
    last: wherever it names sprite i, the frame's colour is one of the 16 palette entries of
    sprite i's palette (palette * 16 + the tile's pixel, CalcCol of the ``Palette`` area as
    the frame drew it), and wherever it names a tilemap layer, one of that layer's 1,024
    entries (0x800 and 0xC00 on). Ten frames are checked, five of them with the most pixels
    where a layer drew over a listed sprite's box (tilemap over sprite). Another sprite's
    palette, the control, matches far less, so the check tells palettes apart; that every
    sprite-coded pixel of every sample lies in its list entry's box tells apart neighbouring
    entries, which often share a palette. The shard's
    planes are the live core's (`RetroEnv.area`), read with its palettes after the reset and
    each step; frames drawn during a palette change are skipped, as their colours predate
    the change."""
    content = rom(game_id)
    path = core(game_id)
    data = path.parent.parent
    env = RetroEnv.from_game(
        game_id,
        data,
        frameskip=1,
        obs_size=OBS,
        action_format="flat",
        reward=lambda previous, current: 0.0,
        sticky_prob=0.0,
        max_episode_frames=None,
        noop_max=0,
        later_episodes="reload",
        maxpool=False,
        grayscale=False,
        rom_dir=content.parent,
        core_path=path,
        record=Record(
            directory=tmp_path / "rec",
            recorder="scripted",
            player="random",
            license="CC0-1.0",
            checks_every=60,
        ),
    )
    rng = np.random.default_rng(7)
    palettes, planes = [], []

    def read_areas() -> None:
        palette, plane = env.area("Palette"), env.area("Psikyo owner plane")
        assert palette is not None and plane is not None
        palettes.append(palette)
        planes.append(plane)

    try:
        env.reset()
        read_areas()  # the reset's observation is the first sample's
        for _ in range(MASK_FRAMES):
            env.step(int(rng.integers(0, env.config.n_actions)))
            read_areas()
    finally:
        env.close()
    options = ShardOptions(
        obs_size=OBS,
        crop=None,
        orientation=0,
        frameskip="recorded",
        filter="all",
        chunk_samples=256,
        interpolation="area",
        maxpool=False,
        grayscale=False,
        sprites=True,
        sprite_masks=True,
    )
    (result,) = export_shards(
        env.recordings, tmp_path / "shards", data, options, jobs=1, rom_dir=content.parent,
        core_path=path,
    )  # fmt: skip
    assert result.error is None, result.error
    with Shard(result.shard) as shard:
        codes = shard.sprite_mask_codes
        first, layers = int(codes["first_sprite"]), codes["layers"]
        masks = np.concatenate([shard.sprite_masks(c) for c in range(shard.frame_chunks)])
        frames = np.concatenate([shard.frames(c) for c in range(shard.frame_chunks)])
        assert masks.shape == (len(shard), OBS[0], OBS[1])
        # Sample 0 shows the reset's frame and sample i the one after step i - 1: each
        # sample's plane is the live run's at that point (the last observation is no sample).
        assert len(shard) == len(planes) - 1
        for i in range(len(shard)):
            assert masks[i].tobytes() == planes[i], f"sample {i}'s plane"

        # Every pixel coded as sprite k lies in list entry k's decoded box. Neighbouring
        # entries often share a palette (a bullet stream, one enemy's parts) but not a place,
        # so this catches an index off by one or a list from the other buffer half, which the
        # palette check below would let through.
        in_box = 0
        for i in range(len(shard)):
            sprites = shard.sample_sprites(i)
            ys, xs = np.nonzero((masks[i] >= first) & (masks[i] < first + len(sprites)))
            k = masks[i][ys, xs].astype(np.int64) - first
            x, y = sprites["x"].astype(np.int64)[k], sprites["y"].astype(np.int64)[k]
            w, h = sprites["width"].astype(np.int64)[k], sprites["height"].astype(np.int64)[k]
            outside = (xs < x) | (xs >= x + w) | (ys < y) | (ys >= y + h)
            assert not outside.any(), (
                f"sample {i}: {int(outside.sum())} sprite pixels outside their sprite's box, "
                f"first at {(int(xs[outside][0]), int(ys[outside][0]))} for entry "
                f"{int(k[outside][0])}"
            )
            in_box += len(k)
        assert in_box > 1_000_000, in_box  # 34,034,790 / 62,827,962 at the pin

        # Tilemap over sprite: where layer n drew last over the box of a listed sprite the
        # driver draws before it (priority <= n + 1, psikyo_tile.cpp's PsikyoTileRender).
        over = np.zeros(len(shard), np.int64)
        for i in range(len(shard)):
            lowest = np.full(OBS, 4, np.int64)  # the lowest priority of a box over each pixel
            for sprite in shard.sample_sprites(i):
                if sprite["flags"] & SPRITE_VISIBLE:
                    x, y = max(int(sprite["x"]), 0), max(int(sprite["y"]), 0)
                    box = lowest[y : max(int(sprite["y"]) + int(sprite["height"]), 0),
                                 x : max(int(sprite["x"]) + int(sprite["width"]), 0)]  # fmt: skip
                    np.minimum(box, int(sprite["priority"]), out=box)
            for n in range(2):
                over[i] += int(((masks[i] == layers[f"tilemap{n}"]) & (lowest <= n + 1)).sum())
        # A frame drawn while the game rewrote its palette (a fade) used the colours from
        # before the step's writes, so only frames whose step left the palette unchanged are
        # checked: the colours read after the step are the frame's own.
        steady = np.array([i > 0 and palettes[i] == palettes[i - 1] for i in range(len(shard))])
        over[~steady] = -1
        busiest = np.argsort(-over, kind="stable")[: MASK_CHECKED // 2]
        rest = np.setdiff1d(np.nonzero(steady)[0], busiest)
        rest = rest[np.linspace(0, len(rest) - 1, 4 * MASK_CHECKED).astype(int)]
        checked = np.concatenate([busiest, rng.choice(rest, MASK_CHECKED // 2, replace=False)])
        assert over[busiest].min() > 0, "no frame draws a layer over a sprite"

        counts = {"sprite": [0, 0], "control": [0, 0], "layer": [0, 0], "backdrop": [0, 0]}
        for i in checked:
            colours = _calc_col(palettes[i])
            plane, frame = masks[i], frames[i]
            sprites = shard.sample_sprites(i)
            drawn = (plane >= first) & (plane < first + len(sprites))
            index = plane[drawn].astype(np.int64) - first
            block = sprites["palette"].astype(np.int64)[index][:, None] * 16 + np.arange(16)
            other = (block + 16) % 0x200  # the next palette, for the control
            pixels = _rgb555(frame[drawn])
            for name, entries in (("sprite", block), ("control", other)):
                ok = (colours[entries] == pixels[:, None]).any(-1)
                counts[name][0] += int(ok.sum())
                counts[name][1] += len(ok)
            for n, base in enumerate((0x800, 0xC00)):
                at = plane == layers[f"tilemap{n}"]
                ok = np.isin(_rgb555(frame[at]), colours[base : base + 0x400])
                counts["layer"][0] += int(ok.sum())
                counts["layer"][1] += len(ok)
            # The backdrop is the clear colour, entry 0x800 or 0x80F.
            backdrop = _rgb555(frame[plane == int(codes["backdrop"])])
            counts["backdrop"][0] += int(np.isin(backdrop, colours[[0x800, 0x80F]]).sum())
            counts["backdrop"][1] += len(backdrop)
    # Measured at the pin, Gunbird / Strikers 1945: 48,597 / 133,938 sprite pixels, all
    # matching, 15% / 45% for the control (neighbouring palettes share colours); 527,156 /
    # 443,822 layer and 141,047 / 139,040 backdrop pixels, all matching; 42,906-43,744 /
    # 8,692-8,798 layer pixels over sprite boxes in the five busiest frames; 2,078 / 1,679 of
    # 2,400 frames with a steady palette.
    sprite, control, layer, backdrop = (ok / max(total, 1) for ok, total in counts.values())
    assert counts["sprite"][1] > 10_000 and counts["layer"][1] > 10_000, counts
    assert sprite == 1.0, counts
    assert layer == 1.0 and backdrop == 1.0, counts
    assert control < {"gunbird": 0.3, "s1945": 0.6}[game_id], counts


COVERAGE_FRAMES = 2400


def test_the_coverage_check_tells_gunbird_s_read_timing(rom, core, tmp_path, sprite_coverage):
    """The sprite boards' coverage check (conftest.py's `SpriteCoverage`, docs/recording-
    format.md, "Sprite labels") on a random-play capture's owner planes: every pixel a sprite
    drew lies in the boxes of the sample's own list (Psikyo is read before the frame), and the
    list an after-frame read would give (shift +1) covers less, as does the one a
    frame earlier."""
    content = rom("gunbird")
    path = core("gunbird")
    data = path.parent.parent
    recording = capture(
        "gunbird",
        data,
        tmp_path / "rec",
        script="random-play",
        frames=COVERAGE_FRAMES,
        frameskip=1,
        seed=0,
        license="CC0-1.0",
        checks_every=60,
        rom_dir=content.parent,
        core_path=path,
    )
    options = ShardOptions(
        obs_size=OBS,
        crop=None,
        orientation=0,
        frameskip=1,
        filter="all",
        chunk_samples=256,
        interpolation="area",
        maxpool=False,
        grayscale=False,
        sprites=True,
        sprite_masks=True,
    )
    (result,) = export_shards(
        [recording], tmp_path / "shards", data, options, jobs=1, rom_dir=content.parent,
        core_path=path,
    )  # fmt: skip
    assert result.error is None, result.error
    with Shard(result.shard) as shard:
        codes = shard.sprite_mask_codes
        pixels = np.concatenate(
            [
                sprite_coverage.from_plane(shard.sprite_masks(c), codes)
                for c in range(shard.frame_chunks)
            ]
        )
        score = sprite_coverage.score(shard, pixels)
    # Measured at the pin: 1.0 at shift 0, 0.9836 at -1 and 0.9843 at +1. Psikyo's sprites
    # move a pixel or two a frame and overlap, so a neighbour's boxes cover most of a frame's
    # sprite pixels: the right timing is the one that covers them all.
    assert score[0] == 1.0, score
    assert max(score[-1], score[1]) < 0.995, score


# RAM variables (games/<id>/game.toml's [ram], games/<id>/README.md): a scripted session from
# the reset coins and starts a game, taps the shot until every ship is lost, and pins where
# the score rises and the lives fall, while a RAM search over every view, filtered with the
# same values, narrows to the config's score alone.
RAM_FRAMESKIP = 3
SHOT = 1  # flat action: no direction, the shot slot (game.toml: b)
NOOP = 0
# From the reset (attract mode): wait until the game takes a coin, coin, start, and wait
# until the ship is in play (frames).
CREDIT = [(0, 600), (SELECT, PULSE), (0, 30), (START, PULSE), (0, 60)]
# Per game, measured at the pin with the shot tapped (held, it fires once, so scores
# nothing): the score at some steps after the start, the (step, lives) of each death, and
# the step and score at GAME OVER.
RAM_PINS = {
    "gunbird": {
        "scores": {100: 200, 200: 600, 300: 1000, 400: 1600, 500: 2200, 600: 2400},
        "deaths": [(199, 2), (530, 1), (672, 0)],
    },
    "s1945": {
        # At step 239 the HUD's copy (0x22cc) still shows 3000: a step behind.
        "scores": {140: 500, 180: 2000, 210: 2500, 239: 4000, 300: 5000, 400: 6500, 450: 7000},
        "deaths": [(322, 2), (409, 1), (481, 0)],
    },
}


@pytest.mark.parametrize("game_id", GAMES)
def test_the_reset_ends_past_the_boot_garbage(game_id, rom, core):
    """For the first 11 frames from power-on the [ram] bytes hold garbage (Gunbird's score reads
    3183328701), which score_delta would pay as a reward on the first steps; the stub reset
    runs 16 frames, so from it on the variables read 0 and attract mode pays nothing."""
    rom(game_id)
    core_path = core(game_id)
    env = RetroEnv.from_game(
        game_id,
        core_path.parent.parent,
        frameskip=1,
        obs_size=(16, 16),
        action_format="flat",
        reward=score_delta,
        sticky_prob=0.0,
        max_episode_frames=None,
        noop_max=0,
        later_episodes="reload",
        maxpool=False,
        grayscale=False,
        core_path=core_path,
    )
    try:
        _, info = env.reset()
        assert info["ram"] == {"score": 0, "lives": 0, "stage": 0}
        for _ in range(30):
            _, reward, _, _, info = env.step(SHOT)
            assert reward == 0.0
        assert info["ram"] == {"score": 0, "lives": 0, "stage": 0}
    finally:
        env.close()


@pytest.mark.parametrize("game_id", GAMES)
def test_ram_score_rises_and_lives_fall_on_each_death(game_id, rom, core):
    rom(game_id)
    core_path = core(game_id)
    env = RetroEnv.from_game(
        game_id,
        core_path.parent.parent,
        frameskip=RAM_FRAMESKIP,
        obs_size=(16, 16),  # nothing looks at the observations
        action_format="flat",
        reward=score_delta,
        sticky_prob=0.0,
        max_episode_frames=None,
        noop_max=0,
        later_episodes="reload",
        maxpool=False,
        grayscale=False,
        core_path=core_path,
    )
    pins = RAM_PINS[game_id]
    try:
        env.reset()
        # A developer tool's inputs, as gtharness.capture's: coin and start are no action.
        env._core.run_inputs(CREDIT)
        _, _, _, _, info = env.step(NOOP)
        assert info["ram"] == {"score": 0, "lives": 3, "stage": 0}
        search = _native.RamSearch(env._core, "system_ram", _native.ram_search_views())

        scores, deaths, total = {}, [], 0.0
        for step in itertools.count(1):
            lives = info["ram"]["lives"]
            _, reward, terminated, _, info = env.step(SHOT if step % 2 else NOOP)
            total += reward
            assert not terminated, "terminate stays 0 until G6"
            if step in pins["scores"]:
                scores[step] = info["ram"]["score"]
                left = search.filter(env._core, "equals", pins["scores"][step])
            if info["ram"]["lives"] != lives:
                deaths.append((step, info["ram"]["lives"]))
            if info["ram"]["lives"] == 0:
                break
            assert step < 2000, "no GAME OVER"
        assert scores == pins["scores"]
        assert deaths == pins["deaths"]
        assert_ram(info["ram"], "stage", 0)
        assert total == info["ram"]["score"] == max(pins["scores"].values())
        # The score's view and the 2-byte view of its low word (the score is below 65536).
        assert left == 2
        found = search.candidates(left)
    finally:
        env.close()
    variable = tomllib.loads((GAMES_DIR / game_id / "game.toml").read_text())["ram"]["score"]
    # Both lie in the score's bytes, and the config's view is one of them.
    start, end = variable["offset"], variable["offset"] + variable["size"]
    assert all(start <= c["offset"] < end for c in found), found
    assert "be4-swap16" in {c["view"] for c in found if c["offset"] == start}, found


@pytest.mark.parametrize("game_id", GAMES)
def test_lives_search_script_finds_the_configs_address(game_id, rom, core):
    """games/<id>/searches/lives.toml narrows to the config's lives byte (and its BCD view):
    the evidence for the address, rerun so a core bump that moves it is caught."""
    rom(game_id)
    core_path = core(game_id)
    env = RetroEnv.from_game(
        game_id,
        core_path.parent.parent,
        frameskip=1,
        obs_size=(16, 16),
        action_format="flat",
        reward=score_delta,
        sticky_prob=0.0,
        max_episode_frames=None,
        noop_max=0,
        later_episodes="reload",
        maxpool=False,
        grayscale=False,
        core_path=core_path,
    )
    try:
        env.reset()
        search, _ = run_script(env, GAMES_DIR / game_id / "searches" / "lives.toml")
        found = search.candidates(10)
    finally:
        env.close()
    variable = tomllib.loads((GAMES_DIR / game_id / "game.toml").read_text())["ram"]["lives"]
    assert {(c["memory"], c["offset"]) for c in found} == {(variable["memory"], variable["offset"])}
    assert (variable["size"], variable["encoding"]) in {(c["size"], c["encoding"]) for c in found}
