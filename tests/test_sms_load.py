"""`genesis_plus_gx` loads Master System (`.sms`) content through the harness (docs/cores.md,
"Master System"). The image is made here, a 32 KiB Z80 program of this repository's own
(MIT, like the rest of the repo) that steps the background colour once a frame, so the test
needs no ROM, downloads nothing and commits nothing (docs/roms.md, "Rules"). Needs the pinned
core in data/cores/ (`gth cores fetch data`) and skips without it or when it isn't the build
cores.lock pins; CI fetches no cores."""

import itertools
from pathlib import Path

import pytest

from gtharness import _native, cores
from gtharness.env import core_library

DATA_DIR = Path(__file__).resolve().parent.parent / "data"
REGION = "genesis_plus_gx_region_detect"
FRAMES = 40


def vdp_register(register: int, value: int) -> list[int]:
    # ld a,value / out ($bf),a / ld a,$80|register / out ($bf),a
    return [0x3E, value, 0xD3, 0xBF, 0x3E, 0x80 | register, 0xD3, 0xBF]


def sms_image() -> bytes:
    """Reset to a mode 4 screen of blank tiles, then once per vertical blank step colour 0 of
    the background palette through the 64 colours: the whole 256x192 picture changes colour
    every frame."""
    code = [0xF3, 0xED, 0x56, 0x31, 0xF0, 0xDF]  # di / im 1 / ld sp,$dff0
    for register, value in [(0, 4), (1, 0x40), (2, 0xFF), (5, 0xFF), (6, 0xFF), (7, 0)]:
        code += vdp_register(register, value)
    code += vdp_register(8, 0) + vdp_register(9, 0) + vdp_register(10, 0xFF)
    code += [0x0E, 0x00]  # ld c,0
    wait = len(code)
    code += [0xDB, 0xBF, 0xB7, 0xF2, wait & 0xFF, wait >> 8]  # in a,($bf) / or a / jp p,wait
    code += [0x0C]  # inc c
    code += [0x3E, 0x00, 0xD3, 0xBF, 0x3E, 0xC0, 0xD3, 0xBF]  # CRAM address 0
    code += [0x79, 0xE6, 0x3F, 0xD3, 0xBE]  # ld a,c / and $3f / out ($be),a
    code += [0xC3, wait & 0xFF, wait >> 8]  # jp wait
    rom = bytearray(0x8000)
    rom[: len(code)] = bytes(code)
    rom[0x7FF0:0x7FF8] = b"TMR SEGA"
    rom[0x7FFF] = 0x4C  # region 4 (SMS export), size 32 KiB
    return bytes(rom)


@pytest.fixture
def core_path() -> Path:
    path = core_library(DATA_DIR, "genesis_plus_gx")
    if not path.is_file():
        pytest.skip(f"no {path.name} in {path.parent} (gth cores fetch, docs/cores.md)")
    lock = _native.CoresLock.load(cores.LOCK)
    if not lock.pins("genesis_plus_gx", cores.TARGET, path):
        pytest.skip(f"{path} isn't the build cores.lock pins (gth cores fetch)")
    return path


def load(core_path: Path, image: Path, options: dict[str, str]) -> _native.Core:
    return _native.Core(
        core_path, image, core_path.parent, options, 0, 192, 256, None, 0, "area", False, False
    )


def colours(core: _native.Core, frames: int) -> list[tuple[int, ...]]:
    """The colour of the picture's centre after each frame."""
    out = []
    for _ in range(frames):
        frame = core.step(1, 0, 0.0)
        assert frame.shape == (192, 256, 3)
        out.append(tuple(int(v) for v in frame[96, 128]))
    return out


@pytest.fixture
def image(tmp_path: Path) -> Path:
    path = tmp_path / "colours.sms"
    path.write_bytes(sms_image())
    return path


def test_the_core_lists_sms_content(core_path: Path) -> None:
    extensions = _native.probe_core(core_path, core_path.parent)["valid_extensions"].split("|")
    assert "sms" in extensions


def test_loads_and_runs_an_sms_image(core_path: Path, image: Path) -> None:
    core = load(core_path, image, {})
    try:
        av = core.av_info()
        assert (av["base_width"], av["base_height"]) == (256, 192)
        assert 59.9 < av["fps"] < 60.0  # NTSC
        seen = colours(core, FRAMES)
        # The program steps one of the 64 colours a frame, so no frame repeats its neighbour.
        assert all(a != b for a, b in itertools.pairwise(seen))
        assert len(set(seen)) >= 30
    finally:
        core.close()


def test_pal_runs_at_50_hz(core_path: Path, image: Path) -> None:
    core = load(core_path, image, {REGION: "pal"})
    try:
        assert 49.6 < core.av_info()["fps"] < 49.8
    finally:
        core.close()


def test_reset_and_savestates_reproduce_the_run(core_path: Path, image: Path) -> None:
    core = load(core_path, image, {})
    try:
        first = colours(core, FRAMES)
        core.reset()
        assert colours(core, FRAMES) == first
        state = core.serialize()
        after = colours(core, FRAMES)
        core.unserialize(state)
        assert colours(core, FRAMES) == after
    finally:
        core.close()
