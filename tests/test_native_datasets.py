"""_native.read_rlu_slice on synthetic RL Unplugged Atari files (the conftest's rlu_file)."""

from __future__ import annotations

from pathlib import Path

import numpy as np
import pytest

from gtharness import _native
from gtharness.errors import ConfigError, HarnessError


def _episode(index: int, steps: int, terminal: bool) -> dict:
    rng = np.random.default_rng(index)
    discounts = np.ones(steps, np.float32)
    if terminal:
        discounts[-1] = 0
    rewards = rng.integers(-1, 2, steps).astype(np.float32)
    return {
        "frames": rng.integers(0, 256, (steps, 84, 84), dtype=np.uint8),
        "actions": rng.integers(0, 6, steps),
        "clipped_rewards": rewards,
        "unclipped_rewards": rewards * 2,
        "discounts": discounts,
        "checkpoint_idx": 3,
        "episode_idx": index,
    }


@pytest.mark.parametrize("gzipped", [True, False])
def test_reads_a_slice_across_episodes(tmp_path: Path, rlu_file, gzipped: bool) -> None:
    episodes = [_episode(0, 4, True), _episode(1, 6, False)]
    path = rlu_file(tmp_path / "run_1-00003-of-00050", episodes, gzipped=gzipped)
    got = _native.read_rlu_slice(path, 1, 5)
    assert [(e["record"], e["first"], e["offset"], e["length"]) for e in got] == [
        (0, 0, 1, 4),
        (1, 4, 0, 6),
    ]
    for piece, source, span in zip(got, episodes, [slice(1, 4), slice(0, 2)], strict=True):
        assert (piece["checkpoint_idx"], piece["episode_idx"]) == (3, source["episode_idx"])
        assert piece["frames"].shape == (span.stop - span.start, 84, 84, 1)
        np.testing.assert_array_equal(piece["frames"][..., 0], source["frames"][span])
        for name in ("actions", "clipped_rewards", "unclipped_rewards", "discounts"):
            np.testing.assert_array_equal(piece[name], source[name][span], err_msg=name)
        assert piece["actions"].dtype == np.int64
        assert piece["discounts"].dtype == np.float32


def test_errors(tmp_path: Path, rlu_file) -> None:
    path = rlu_file(tmp_path / "f", [_episode(0, 4, True)])
    with pytest.raises(ConfigError, match="past the file's 4 steps"):
        _native.read_rlu_slice(path, 2, 3)
    with pytest.raises(ValueError, match="count must be positive"):
        _native.read_rlu_slice(path, 0, 0)
    with pytest.raises(HarnessError, match="cannot read"):
        _native.read_rlu_slice(tmp_path / "missing", 0, 1)
    # A gzip stream cut short (an interrupted download): a format error, not an I/O one.
    data = path.read_bytes()
    path.write_bytes(data[: len(data) // 2])
    with pytest.raises(ConfigError, match="the gzip stream is truncated or corrupt"):
        _native.read_rlu_slice(path, 0, 4)
