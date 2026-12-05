"""``gth receive``: the Mac's receiver for recordings the phone uploads over the LAN
(docs/upload.md is the protocol's specification; this module and the app's
``upload/Protocol.kt`` implement it, with shared test vectors).

What is here now is the protocol itself, as code both sides are held to: the names, sizes
and patterns (:data:`FILE_NAMES`, :data:`MAX_FILE_BYTES`, :func:`check_key`,
:func:`check_dir_name`), the wire types (:class:`Manifest`, :class:`StatusReport`,
:class:`Pairing`) and who may connect (:func:`is_lan_peer`), all with tests. The server, the
pairing command and the verify worker are stubs marked ``TODO(C1)``, each saying what to
build and the rule it must keep.

Python only orchestrates here: a recording is opened and replayed in Rust
(``_native.Replayer``), one spawned process per recording (one core per process).
"""

from __future__ import annotations

import argparse
import hashlib
import ipaddress
import json
import re
import sys
from dataclasses import dataclass, field
from enum import StrEnum
from pathlib import Path
from typing import Any

PROTOCOL_VERSION = 1
"""In ``pairing.json`` and the mDNS TXT record (``v=1``). Bump on an incompatible change."""

SERVICE_TYPE = "_gthrec._tcp"
"""The mDNS service the receiver advertises and the app's ``NsdManager`` looks for."""

DEFAULT_PORT = 47873

PACKAGE = "io.github.zoeyyoussef.gth"
"""The app's package, for ``adb shell run-as`` when pairing."""

FILE_NAMES = ("game.toml", "start.state", "inputs.bin", "checks.bin", "meta.toml")
"""A recording directory's files (docs/recording-format.md), all required. The phone uploads
them in this order: ``meta.toml`` last, as the recorder writes it last."""

MAX_FILE_BYTES = {
    "game.toml": 256 * 1024,
    "meta.toml": 64 * 1024,
    # A start state is the core's savestate, zstd: FBNeo's are the largest, a few MB.
    "start.state": 64 * 1024 * 1024,
    # 5 minutes at 60 fps is 18,000 frames; a recording is refused above MAX_FRAMES anyway.
    "inputs.bin": 16 * 1024 * 1024,
    "checks.bin": 64 * 1024 * 1024,
}
"""The largest body a PUT of each file may have, checked against ``Content-Length`` before a
byte is written. Compressed sizes; decompression has its own caps in ``Recording::open``."""

MAX_FRAMES = 1_000_000
"""A ``meta.frames`` above this is refused at commit, before any replay (a phone recording
is split every 5 minutes, about 18,000 frames)."""

MAX_DIR_NAME_BYTES = 128

MAX_COMMIT_BYTES = 16 * 1024
"""The largest commit body read (a manifest is under 1 KiB): checked against
``Content-Length`` before the body is read or parsed."""

_KEY = re.compile(r"[0-9a-f]{64}")
_DIR_NAME = re.compile(r"[A-Za-z0-9][A-Za-z0-9._-]*\.gthrec")


class Refused(Exception):
    """A request the receiver refuses for good: a retry would be refused again. ``code`` is
    the machine-readable reason in the response body, ``status`` the HTTP status."""

    def __init__(self, status: int, code: str, message: str) -> None:
        super().__init__(message)
        self.status = status
        self.code = code

    def body(self) -> dict[str, str]:
        """The JSON body of the error response."""
        return {"error": str(self), "code": self.code}


def recording_key(meta_toml: bytes) -> str:
    """A recording's key: the SHA-256 of its ``meta.toml`` bytes, lowercase hex. ``meta.toml``
    holds the hashes of the other files and is written last, so the key names exactly one
    complete recording, and uploading it twice is the same requests twice."""
    return hashlib.sha256(meta_toml).hexdigest()


def check_key(key: str) -> str:
    """``key`` if it is 64 lowercase hex digits, else :class:`Refused`. Checked before the
    key names anything on disk (``.staging/<key>/``)."""
    if not _KEY.fullmatch(key):
        raise Refused(400, "bad-key", "the key isn't 64 lowercase hex digits")
    return key


def check_file_name(name: str) -> str:
    """``name`` if it is one of a recording's five files, else :class:`Refused`."""
    if name not in FILE_NAMES:
        raise Refused(400, "bad-file-name", f"not a recording file: {name!r}")
    return name


def check_dir_name(name: str) -> str:
    """``name`` if it may name a recording directory, else :class:`Refused`. The client's
    name is kept (rewind clips name their parent by directory name: ``[branch] parent``,
    ``[[rewind]] clip``), so it is checked, never trusted: one path component of plain
    characters ending in ``.gthrec``, no ``..``, at most 128 bytes. The same rule applies to
    the names a recording's ``meta.toml`` gives for its parent and its clips."""
    ok = (
        _DIR_NAME.fullmatch(name) is not None
        and ".." not in name
        and len(name.encode()) <= MAX_DIR_NAME_BYTES
    )
    if not ok:
        raise Refused(422, "bad-dir-name", f"not a recording directory name: {name!r}")
    return name


def is_lan_peer(address: str) -> bool:
    """Whether a peer at ``address`` may talk to the receiver: private (RFC 1918), link-local
    or unique-local (IPv6 ULA) addresses and loopback only. Anything else is refused before
    the token is even looked at, so a receiver that ends up reachable from outside the LAN
    answers nothing useful there."""
    try:
        ip = ipaddress.ip_address(address.split("%", 1)[0])
    except ValueError:
        return False
    if isinstance(ip, ipaddress.IPv6Address) and ip.ipv4_mapped is not None:
        ip = ip.ipv4_mapped
    if ip.is_loopback or ip.is_link_local:
        return True
    if isinstance(ip, ipaddress.IPv4Address):
        return any(
            ip in ipaddress.ip_network(net)
            for net in ("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16")
        )
    return ip in ipaddress.ip_network("fc00::/7")


class Status(StrEnum):
    """Where a recording is (docs/upload.md, "Statuses"). The phone deletes its copy only on
    ``verified``; ``desynced`` and ``unverifiable`` copies stay on both sides."""

    UPLOADING = "uploading"
    STORED = "stored"
    VERIFYING = "verifying"
    VERIFIED = "verified"
    DESYNCED = "desynced"
    UNVERIFIABLE = "unverifiable"


@dataclass(frozen=True)
class StatusReport:
    """The body of ``GET /v1/recordings/{key}`` and of a commit's response."""

    status: Status
    missing_files: tuple[str, ...] = ()
    """``uploading`` only: the files the receiver doesn't have yet, in upload order."""
    frame: int | None = None
    """``desynced`` only: the first frame whose check differs."""
    detail: str | None = None
    """``desynced`` only: what differed there."""
    reason: str | None = None
    """``unverifiable`` only: why it couldn't be replayed (no ROM or core on the Mac)."""
    game_config_matches: bool | None = None
    """From commit on: whether the uploaded ``game.toml`` is byte-identical to the repo's
    ``games/<id>/game.toml`` (a mismatch means the APK's game list is stale)."""

    def to_json(self) -> dict[str, Any]:
        """The wire form: ``status`` plus the fields that apply, nothing set to null."""
        body: dict[str, Any] = {"status": self.status.value}
        if self.status is Status.UPLOADING:
            body["missing_files"] = list(self.missing_files)
        for name in ("frame", "detail", "reason", "game_config_matches"):
            value = getattr(self, name)
            if value is not None:
                body[name] = value
        return body


@dataclass(frozen=True)
class Manifest:
    """The body of ``POST /v1/recordings/{key}/commit``: the directory's name and the
    SHA-256 of each of its five files."""

    dir_name: str
    files: dict[str, str] = field(default_factory=dict)

    @classmethod
    def parse(cls, body: bytes) -> Manifest:
        """The manifest in ``body``, every field checked; :class:`Refused` otherwise."""
        try:
            data = json.loads(body)
        except ValueError as error:
            raise Refused(400, "bad-manifest", f"the manifest isn't JSON: {error}") from None
        if not isinstance(data, dict) or set(data) != {"dir_name", "files"}:
            raise Refused(400, "bad-manifest", "a manifest is {dir_name, files}")
        dir_name, files = data["dir_name"], data["files"]
        if not isinstance(dir_name, str) or not isinstance(files, dict):
            raise Refused(400, "bad-manifest", "a manifest is {dir_name: string, files: {}}")
        check_dir_name(dir_name)
        if set(files) != set(FILE_NAMES):
            raise Refused(400, "bad-manifest", "a manifest names exactly the five files")
        for name, digest in files.items():
            if not isinstance(digest, str) or not _KEY.fullmatch(digest):
                raise Refused(400, "bad-manifest", f"{name}: not a lowercase hex SHA-256")
        return cls(dir_name, dict(files))


@dataclass(frozen=True)
class Pairing:
    """``pairing.json``, which ``gth receive pair --adb`` writes into the app's files and
    the app reads (``upload/Pairing.kt``)."""

    host: str
    """The Mac's LAN address when paired: the app's fallback when mDNS finds nothing."""
    port: int
    token: str
    """32 random bytes as 64 hex digits (``secrets.token_hex(32)``): the bearer token."""
    cert_sha256: str
    """SHA-256 of the receiver's certificate in DER, 64 hex digits: what the app pins."""
    name: str
    """The Mac's name, shown in the app's Settings."""

    def to_json(self) -> str:
        return json.dumps(
            {
                "version": PROTOCOL_VERSION,
                "host": self.host,
                "port": self.port,
                "token": self.token,
                "cert_sha256": self.cert_sha256,
                "name": self.name,
            },
            indent=2,
        )


class Receiver:
    """The state behind the three requests: an inbox directory and the checks on everything
    that enters it. It knows nothing of HTTP, so tests call it directly as well as through
    the server.

    Layout under ``inbox`` (docs/upload.md, "Files on the Mac")::

        .staging/<key>/<name>       files of an upload in progress
        keys/<key>.json             written at commit: the key's dir_name, game_id, outcome
        received/<dir_name>/        committed, waiting for or in its verify
        verified/<game_id>/<dir_name>/
        desynced/<dir_name>/
        receipts.jsonl              one line per outcome (a log; ``keys/`` is the truth)

    The rule every method keeps (plan review M3): **no path and no core comes from a client
    field.** ``key`` passes :func:`check_key` before it names ``.staging/<key>`` or
    ``keys/<key>.json``; names pass :func:`check_file_name` and :func:`check_dir_name`;
    ``game_id`` (from the uploaded ``meta.toml``) must be one of ``game_ids``, compared as a
    string. The uploaded ``game.toml`` is client data too, and it names files (content,
    parents, BIOS) and a core: **nothing in it is ever used.** It is only compared, byte
    for byte, with this checkout's ``games/<game_id>/game.toml``; a replay takes the
    content, parent and BIOS names and the core from the checkout's file and ``cores.lock``,
    and a recording whose ``game.toml`` differs is never replayed (``unverifiable``). Every
    destination is resolved and checked to lie under ``inbox`` before a write, and an
    existing destination is never overwritten.

    Requests arrive on several threads (the server is threaded, and the phone repeats a
    request whose answer it lost while the first is still running), so every method that
    reads or changes a key's state does it under one lock, and the key's record is only
    ever replaced whole (a temporary file, fsync, rename): no request sees a half-done
    commit or a half-written record.

    What the receiver knows about a key survives a restart (the Mac sleeps, the process is
    killed): the key's record in ``keys/`` is written before the commit's rename, so a
    committed key is never mistaken for a new one.
    """

    def __init__(self, inbox: Path, data_dir: Path, rom_dir: Path | None, games_dir: Path) -> None:
        self.inbox = inbox
        self.data_dir = data_dir
        self.rom_dir = rom_dir
        self.games_dir = games_dir
        self.game_ids = frozenset(
            path.parent.name for path in games_dir.glob("*/game.toml")
        )  # listed once: a game_id is only ever compared against this set

    def status(self, key: str) -> StatusReport:
        """``GET /v1/recordings/{key}``. A key the receiver has never seen is ``uploading``
        with all five files missing: the phone needs no separate "create"."""
        check_key(key)
        # TODO(C1): look the key up, from disk only (nothing here may depend on memory that
        # a restart loses):
        # - keys/<key>.json exists -> the key is committed. Its record gives dir_name and
        #   game_id; its outcome, if any, gives verified / desynced / unverifiable; with no
        #   outcome it is `verifying` when the worker has it, else `stored`. If the record
        #   exists but .staging/<key> is still there (a crash between the two steps of
        #   commit), finish the rename first. Likewise, if the record has an outcome but
        #   the directory is still in received/ (a crash between the two steps of verify),
        #   finish that move first: `verified` is only ever answered for a recording that
        #   is in verified/, because the phone deletes its copy on it.
        # Under the receiver's lock, like every read of a key's state.
        # - otherwise -> uploading, with what is missing from .staging/<key> (in FILE_NAMES
        #   order; all five for a key never seen).
        # Test: a fresh key, a partial upload, each later status, and each of them again
        # from a new Receiver on the same inbox (a restart); a record saying `verified`
        # whose directory is still in received/ is moved before `verified` is answered.
        raise NotImplementedError("TODO(C1): Receiver.status")

    def put_file(self, key: str, name: str, sha256: str, size: int, body: Any) -> None:
        """``PUT /v1/recordings/{key}/files/{name}``: ``body`` is a readable stream of
        ``size`` bytes (the request's ``Content-Length``) whose SHA-256 must be ``sha256``
        (``X-Sha256``)."""
        check_key(key)
        check_file_name(name)
        if size > MAX_FILE_BYTES[name]:
            raise Refused(413, "too-large", f"{name}: {size} bytes is over the cap")
        # TODO(C1): stream to a temporary file in .staging/<key>/ hashing as it goes (never
        # more than `size` bytes, never the whole body in memory), compare with `sha256`
        # (Refused 400 "bad-hash", nothing kept), then rename into place. The body is
        # streamed outside the receiver's lock (it is slow); the check for a commit or an
        # existing file and the rename into place happen under it, so a PUT can't land in
        # a staging directory a commit is moving. The same content
        # again is a no-op success; different content for a name already staged is Refused
        # 409 "conflict". A key already committed refuses further PUTs (409).
        # Test: each of those, an oversized Content-Length, and a body shorter than it.
        raise NotImplementedError("TODO(C1): Receiver.put_file")

    def commit(self, key: str, manifest: Manifest) -> StatusReport:
        """``POST /v1/recordings/{key}/commit``: checks the staged upload and moves it into
        ``received/``, queued for its verify. Committing again returns the current status."""
        check_key(key)
        # TODO(C1): hold the receiver's lock for the whole of this method, from the record
        # lookup to the rename: the checks take seconds (step 3 opens the recording), the
        # phone retries a commit that timed out, and without the lock the second request
        # finds no record either, then loses the rename and answers a final 4xx for a
        # recording that was committed. Two keys committing one dir_name race the same way
        # past step 5.
        # First, a key that already has keys/<key>.json: the same dir_name returns
        # status(key) (idempotent: the phone may repeat a commit whose answer it lost, also
        # across a receiver restart); another dir_name is Refused 409 "conflict".
        # Otherwise, in this order, refusing (422 unless noted) with nothing moved:
        # 1. every file staged and its SHA-256 equal to the manifest's;
        # 2. recording_key(meta.toml) == key ("key-mismatch");
        # 3. `_native` opens the staged directory as a recording (meta's SHA-1s and counts,
        #    with gth-record's decompression caps: a zstd bomb fails here);
        # 4. meta.frames <= MAX_FRAMES; meta.game_id in self.game_ids; `[branch] parent`
        #    and each `[[rewind]] clip` pass check_dir_name. The staged game.toml is not
        #    read for anything: only compared with games/<game_id>/game.toml, as bytes,
        #    for game_config_matches;
        # 5. the destination received/<dir_name> (and verified/<game_id>/<dir_name>,
        #    desynced/<dir_name>) doesn't exist: a name taken by ANOTHER key is Refused 409
        #    "name-taken" and reported, never overwritten;
        # 6. every destination resolves under self.inbox.
        # Then, durably and in this order: write keys/<key>.json ({dir_name, game_id,
        # game_config_matches}; a temporary file, fsync, rename), rename the staging
        # directory to received/<dir_name> (atomic, same filesystem), queue the verify.
        # A crash between the two leaves a record whose staging directory still exists:
        # status() and requeue() finish the rename.
        # Test (tests/test_receive.py, with gth-testcore recordings): the list in plans'
        # C1 file, one test per refusal; a commit repeated on a new Receiver (a restart)
        # returns the status and is not "name-taken"; a record without its rename is
        # completed; two threads committing one key at once both get `stored` or later and
        # neither a 4xx; two keys committing one dir_name at once: one `stored`, one
        # "name-taken".
        raise NotImplementedError("TODO(C1): Receiver.commit")

    def verify(self, dir_name: str) -> StatusReport:
        """Replays ``received/<dir_name>`` and files it by the outcome."""
        check_dir_name(dir_name)
        # TODO(C1): one spawned process per recording (multiprocessing "spawn": one core
        # per process), running `_native.Replayer` to the end. Everything the replay loads
        # comes from this machine: the game config is games/<game_id>/game.toml of this
        # checkout (so the content, parent and BIOS names looked up under rom_dir and
        # data_dir/system are the checkout's), and the core is the one cores.lock pins for
        # that config's `core`, in data_dir. A recording whose uploaded game.toml isn't
        # byte-identical to the checkout's is not replayed at all: unverifiable ("its
        # game.toml differs from this checkout's: update the app or the checkout").
        # No desync -> verified/<game_id>/<dir_name>; a desync -> desynced/ with its first
        # bad frame and detail; no ROM, no pinned core or a differing game.toml ->
        # unverifiable with the reason, left in received/. The replay runs outside the
        # receiver's lock; then, under it: replace the key's record with the outcome
        # (atomically: status() may be reading it), move the directory, and append the
        # outcome to receipts.jsonl. A crash between the record and the move is finished
        # by status() and requeue(). Rewind clips are recordings like any other and land
        # beside their parent.
        # Test: a recording whose game.toml names a BIOS or parent "../x" is unverifiable
        # and nothing outside rom_dir and data_dir is opened; the three outcomes.
        raise NotImplementedError("TODO(C1): Receiver.verify")

    def requeue(self) -> list[str]:
        """At startup: the ``dir_name`` of every committed recording that still needs its
        verify, oldest first, for the worker's queue."""
        # TODO(C1): every keys/<key>.json with no outcome (finishing a commit's rename
        # where the staging directory is still there), plus the `unverifiable` ones, whose
        # reason may be gone (a ROM added, the checkout updated). Without this a restart
        # between commit and verify would leave a recording `stored` for ever.
        # Also finish, without queueing, every move a crash interrupted: a record whose
        # outcome is `verified` or `desynced` while its directory is still in received/.
        # Otherwise the phone is told `verified` and deletes its copy while export-shards,
        # which reads verified/, never sees the recording.
        # Test: commit, make a new Receiver, requeue() names it; a verified one isn't
        # named; a `verified` record with its directory still in received/ is in
        # verified/<game_id>/ afterwards.
        raise NotImplementedError("TODO(C1): Receiver.requeue")


def pair(config_dir: Path, port: int, adb: bool) -> Pairing:
    """``gth receive pair``: makes (or reuses) the receiver's certificate and token in
    ``<config_dir>/receiver/`` and returns the pairing; with ``adb``, also writes it into
    the app."""
    # TODO(C1): a self-signed certificate (the `cryptography` package: add it to
    # pyproject.toml and uv.lock, a release at least two weeks old) and
    # secrets.token_hex(32), both created once with 0600 permissions and reused after.
    # `host` is the LAN interface's address (the one `serve` binds). With `adb`:
    # `adb shell run-as PACKAGE sh -c 'cat > files/pairing.json'` fed Pairing.to_json()
    # on stdin (a debuggable build), then read it back and compare. Never print the token.
    # Test: pairing twice gives the same token and fingerprint; the files' permissions.
    raise NotImplementedError("TODO(C1): gth receive pair")


def serve(receiver: Receiver, config_dir: Path, bind: str | None, port: int) -> int:
    """``gth receive serve``: the HTTPS server, until interrupted."""
    # TODO(C1): ThreadingHTTPServer wrapped with ssl (the paired certificate), bound to the
    # LAN interface's address (never 0.0.0.0; `--bind 127.0.0.1` for tests). Per request,
    # in this order: is_lan_peer(client address) else 403; `Authorization: Bearer` compared
    # with hmac.compare_digest else 401; the body's size, before a byte of it is read: a
    # PUT or POST without `Content-Length` (chunked included) is 411 "length-required",
    # a commit over MAX_COMMIT_BYTES or a PUT over its file's cap is 413 "too-large", and
    # never more than `Content-Length` bytes are read; route to Receiver (docs/upload.md,
    # "Requests"); Refused -> its status and body(); anything else -> 500 without details.
    # Advertise SERVICE_TYPE with `dns-sd -R` on macOS (a child process, stopped on exit;
    # other OSes: none, say so in docs/upload.md). One verify worker thread drains the
    # queue, filled from Receiver.requeue() at startup and by each commit. Request threads
    # and the worker share the Receiver: its own lock serialises them (see the class
    # docs), so nothing here adds locking of its own.
    # Test over loopback with the generated certificate: a full upload that verifies, a
    # wrong token, a chunked PUT (411), an oversized commit (413, json.loads never runs),
    # a peer check (unit-test is_lan_peer; the server test uses loopback).
    raise NotImplementedError("TODO(C1): gth receive serve")


def add_parser(commands: argparse._SubParsersAction[argparse.ArgumentParser]) -> None:
    """Adds ``gth receive`` to the ``gth`` command line."""
    parser = commands.add_parser(
        "receive",
        help="receive recordings from the phone over the LAN and verify them",
        description="The Mac's receiver for the Android app's uploads (docs/upload.md). "
        "Exit status: 0 on success, 2 on a usage or config error.",
    )
    actions = parser.add_subparsers(dest="action", required=True)
    pairing = actions.add_parser(
        "pair", help="make the receiver's certificate and token, and pair the phone"
    )
    pairing.add_argument("--port", type=int, default=DEFAULT_PORT)
    pairing.add_argument(
        "--adb", action="store_true", help="write the pairing into the app over adb"
    )
    serving = actions.add_parser("serve", help="run the receiver")
    serving.add_argument("--inbox", type=Path, required=True, help="where recordings land")
    serving.add_argument(
        "--data-dir", type=Path, required=True, help="data directory with the pinned cores"
    )
    serving.add_argument(
        "--rom-dir", type=Path, help="default: GTH_ROM_DIR or rom_dir in the user config"
    )
    serving.add_argument("--port", type=int, default=DEFAULT_PORT)
    serving.add_argument("--bind", help="address to bind (default: the LAN interface's)")


def main(args: argparse.Namespace) -> int:
    """Runs ``gth receive``."""
    # TODO(C1): call pair() and serve() (the config directory is the user config file's,
    # `_native.user_config_path()`), mapping ConfigError and OSError to exit status 2.
    print(f"gth receive {args.action}: not implemented yet (docs/upload.md)", file=sys.stderr)
    return 2
