"""``gth receive`` (docs/upload.md): the protocol's checks and wire types. The vectors here
are the ones the app's ``ProtocolTest.kt`` uses (docs/upload.md, "Test vectors"), so the phone
and the Mac can't disagree on a key or a name without one of the two tests failing."""

import json

import pytest

from gtharness import receive
from gtharness.cli import main
from gtharness.receive import Manifest, Refused, Status, StatusReport

_ABC_SHA256 = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"

GOOD_DIR_NAMES = [
    "gunhed-20261204T101500Z-4242-0000.gthrec",
    "gunhed-20261204T101500Z-4242-0000-rewind-001.gthrec",
]
BAD_DIR_NAMES = [
    "../x.gthrec",
    "a/b.gthrec",
    "/abs.gthrec",
    ".hidden.gthrec",
    "a..b.gthrec",
    "name.gthrec.tmp",
    "name",
    "",
    "a" * 122 + ".gthrec",  # 129 bytes
    "a\n.gthrec",
    "gunhed.gthrec\n",
]


def test_the_key_is_the_sha256_of_meta_toml():
    assert receive.recording_key(b"abc") == _ABC_SHA256
    assert receive.check_key(_ABC_SHA256) == _ABC_SHA256
    for bad in [_ABC_SHA256.upper(), _ABC_SHA256[:-1], _ABC_SHA256 + "0", "../x", "", "g" * 64]:
        with pytest.raises(Refused) as refused:
            receive.check_key(bad)
        assert (refused.value.status, refused.value.code) == (400, "bad-key")


def test_directory_names_are_one_plain_component():
    for name in GOOD_DIR_NAMES:
        assert receive.check_dir_name(name) == name
    for name in BAD_DIR_NAMES:
        with pytest.raises(Refused) as refused:
            receive.check_dir_name(name)
        assert refused.value.code == "bad-dir-name", name
        assert refused.value.body() == {"error": str(refused.value), "code": "bad-dir-name"}


def test_only_the_five_recording_files_have_names_and_caps():
    assert receive.FILE_NAMES[-1] == "meta.toml", "uploaded last, as it is written last"
    assert set(receive.MAX_FILE_BYTES) == set(receive.FILE_NAMES)
    for name in receive.FILE_NAMES:
        assert receive.check_file_name(name) == name
    for bad in ["meta.toml.tmp", "../meta.toml", "META.TOML", "state", ""]:
        with pytest.raises(Refused):
            receive.check_file_name(bad)


def test_only_lan_peers_may_connect():
    for address in [
        "192.168.1.20",
        "10.0.0.5",
        "172.16.0.1",
        "172.31.255.254",
        "127.0.0.1",
        "169.254.10.10",
        "::1",
        "fe80::1%en0",
        "fd12:3456:789a::1",
        "::ffff:192.168.1.20",
    ]:
        assert receive.is_lan_peer(address), address
    for address in [
        "8.8.8.8",
        "172.32.0.1",
        "192.169.0.1",
        "100.64.0.1",  # carrier-grade NAT: not the home LAN
        "2001:4860:4860::8888",
        "::ffff:8.8.8.8",
        "not-an-address",
        "",
    ]:
        assert not receive.is_lan_peer(address), address


def test_a_manifest_is_checked_field_by_field():
    files = {name: "0" * 64 for name in receive.FILE_NAMES}
    manifest = Manifest.parse(json.dumps({"dir_name": GOOD_DIR_NAMES[0], "files": files}).encode())
    assert manifest == Manifest(GOOD_DIR_NAMES[0], files)

    def refused(body: object) -> str:
        with pytest.raises(Refused) as error:
            Manifest.parse(body if isinstance(body, bytes) else json.dumps(body).encode())
        return error.value.code

    assert refused(b"not json") == "bad-manifest"
    assert refused([]) == "bad-manifest"
    assert refused({"dir_name": GOOD_DIR_NAMES[0]}) == "bad-manifest"
    assert refused({"dir_name": GOOD_DIR_NAMES[0], "files": files, "core": "x"}) == "bad-manifest"
    assert refused({"dir_name": "../x.gthrec", "files": files}) == "bad-dir-name"
    assert refused({"dir_name": 3, "files": files}) == "bad-manifest"
    four = {name: files[name] for name in receive.FILE_NAMES[:4]}
    assert refused({"dir_name": GOOD_DIR_NAMES[0], "files": four}) == "bad-manifest"
    extra = files | {"../../evil": "0" * 64}
    assert refused({"dir_name": GOOD_DIR_NAMES[0], "files": extra}) == "bad-manifest"
    upper = files | {"meta.toml": "A" * 64}
    assert refused({"dir_name": GOOD_DIR_NAMES[0], "files": upper}) == "bad-manifest"


def test_the_commit_cap_leaves_room_for_the_largest_manifest():
    longest = {
        "dir_name": "a" * (receive.MAX_DIR_NAME_BYTES - 7) + ".gthrec",
        "files": dict.fromkeys(receive.FILE_NAMES, "f" * 64),
    }
    body = json.dumps(longest).encode()
    assert Manifest.parse(body).dir_name == longest["dir_name"]
    assert len(body) * 4 < receive.MAX_COMMIT_BYTES


def test_a_status_carries_only_the_fields_that_apply():
    uploading = StatusReport(Status.UPLOADING, missing_files=("inputs.bin", "meta.toml"))
    assert uploading.to_json() == {
        "status": "uploading",
        "missing_files": ["inputs.bin", "meta.toml"],
    }
    assert StatusReport(Status.UPLOADING).to_json() == {"status": "uploading", "missing_files": []}
    assert StatusReport(Status.VERIFIED, game_config_matches=True).to_json() == {
        "status": "verified",
        "game_config_matches": True,
    }
    desynced = StatusReport(Status.DESYNCED, frame=1234, detail="frame hash differs")
    assert desynced.to_json() == {
        "status": "desynced",
        "frame": 1234,
        "detail": "frame hash differs",
    }
    assert {status.value for status in Status} == {
        "uploading",
        "stored",
        "verifying",
        "verified",
        "desynced",
        "unverifiable",
    }


def test_the_pairing_file_has_the_fields_the_app_reads():
    pairing = receive.Pairing("192.168.1.20", receive.DEFAULT_PORT, "a" * 64, "b" * 64, "mac")
    assert json.loads(pairing.to_json()) == {
        "version": 1,
        "host": "192.168.1.20",
        "port": 47873,
        "token": "a" * 64,
        "cert_sha256": "b" * 64,
        "name": "mac",
    }


def test_the_receiver_checks_client_fields_before_anything_else(tmp_path):
    games = tmp_path / "games"
    (games / "testcore").mkdir(parents=True)
    (games / "testcore" / "game.toml").write_text("")
    (games / "not-a-game").mkdir()
    receiver = receive.Receiver(tmp_path / "inbox", tmp_path / "data", None, games)
    assert receiver.game_ids == {"testcore"}
    with pytest.raises(Refused):
        receiver.status("../x")
    with pytest.raises(Refused):
        receiver.put_file("../x", "meta.toml", "0" * 64, 1, None)
    with pytest.raises(Refused):
        receiver.put_file(_ABC_SHA256, "../meta.toml", "0" * 64, 1, None)
    with pytest.raises(Refused) as too_large:
        receiver.put_file(_ABC_SHA256, "meta.toml", "0" * 64, 64 * 1024 + 1, None)
    assert (too_large.value.status, too_large.value.code) == (413, "too-large")
    with pytest.raises(Refused):
        receiver.verify("../x.gthrec")
    assert not (tmp_path / "inbox").exists(), "a refused request writes nothing"


def test_the_command_exists_and_says_it_is_not_implemented(capsys: pytest.CaptureFixture[str]):
    assert main(["receive", "pair"]) == 2
    assert "not implemented yet" in capsys.readouterr().err
    assert main(["receive", "serve", "--inbox", "i", "--data-dir", "d"]) == 2
