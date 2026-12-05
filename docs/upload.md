# Uploading recordings from the phone (`gth receive`)

Recordings made by the Android app (docs/android.md) are uploaded over the home LAN to a
receiver on the Mac, `gth receive`, which replays each one on the pinned desktop core before
it counts. A recording that replays with no desync is `verified` and may feed
`gth export-shards`; only then does the phone delete its copy.

**State of this document.** The protocol below is the contract between the app's upload
client (task B5, `android/.../upload/`) and the receiver (task C1,
`python/gtharness/receive.py`). Its names, sizes, patterns and wire types exist as code on
both sides, with shared test vectors. The server, pairing and the verify worker are stubs
marked `TODO(C1)`; the client's requests are stubs marked `TODO(B5)`. Sections C1 still has
to write are marked.

## Security model

The receiver takes files from the network and then runs an emulator on them, so:

- **Who may connect.** It binds the LAN interface's address only, never `0.0.0.0`, and
  refuses any peer that isn't private (RFC 1918), link-local, unique-local or loopback
  (`is_lan_peer`), before looking at anything else.
- **Who is trusted.** Every request carries `Authorization: Bearer <token>`, 32 random
  bytes shared once over USB (below), compared in constant time.
- **Confidentiality.** HTTPS with a self-signed certificate. The phone pins the
  certificate's SHA-256 and trusts nothing else: not the system's authorities, not the host
  name, not what mDNS answers. Recordings hold start states derived from ROMs, which must
  not be shared (docs/roms.md), even on the home LAN.
- **Nothing from the client names a path or a core.** The key, the file names and the
  directory name are checked against fixed patterns, and the game must be one the repo has.
  The uploaded `game.toml` is client data like the rest, and it names files (content,
  parents, BIOS) and a core, so nothing in it is ever used: it is only compared, byte for
  byte, with the checkout's `games/<id>/game.toml`. A replay takes those names from the
  checkout's file and the core from `cores.lock`; a recording whose `game.toml` differs is
  stored but never replayed (`unverifiable`). Every destination is resolved and checked to
  lie under the inbox, and nothing is ever overwritten.
- **Sizes are capped** before a byte is read: a request with a body must give its
  `Content-Length` (chunked bodies are refused), which is checked against the file's cap
  (`MAX_FILE_BYTES`) or the commit's (`MAX_COMMIT_BYTES`), and no more than that is read.
  Decompression is capped when a recording is opened (docs/recording-format.md), and a
  recording of more than `MAX_FRAMES` frames is refused before any replay.

## Pairing

Once, with the phone on USB:

```sh
gth receive pair --adb
```

makes (or reuses) the receiver's certificate and token in `<config dir>/receiver/` and
writes `pairing.json` into the app's files (`adb shell run-as io.github.zoeyyoussef.gth`,
which needs a debug build):

```json
{
  "version": 1,
  "host": "192.168.1.20",
  "port": 47873,
  "token": "<64 hex digits: 32 random bytes>",
  "cert_sha256": "<64 hex digits: SHA-256 of the certificate in DER>",
  "name": "<the Mac's name, shown in the app's Settings>"
}
```

The token is never printed or logged on either side. After pairing, the phone finds the Mac
by mDNS (`_gthrec._tcp`, advertised with `dns-sd -R` on macOS, TXT `v=1`), falling back to
`host` and `port`. A discovered address is only a hint: a host that can't present the
pinned certificate is not the Mac.

## Requests

Base `https://<host>:<port>/v1`. Bodies and responses are JSON (`application/json`) except
a file's bytes. Every request is safe to repeat.

A recording's **key** is the SHA-256 of its `meta.toml` bytes, 64 lowercase hex digits.
`meta.toml` holds the hashes of the other files and is written last
(docs/recording-format.md), so a key names exactly one complete recording.

| Request | Body | Success |
|---|---|---|
| `GET /recordings/{key}` | none | `200` and a status (below). A key never seen is `uploading` with all five files missing |
| `PUT /recordings/{key}/files/{name}` | the file's bytes, with `Content-Length` and `X-Sha256: <hex of the body>` | `200 {"stored": true}`. The same content again changes nothing |
| `POST /recordings/{key}/commit` | `{"dir_name": "<name>.gthrec", "files": {"<name>": "<sha256>", ...all five}}`, with `Content-Length` | `200` and a status. Committing again with the same `dir_name` returns the current status, also after the receiver restarted |

`{name}` is one of `game.toml`, `start.state`, `inputs.bin`, `checks.bin`, `meta.toml`,
uploaded in that order.

### Statuses

```json
{"status": "uploading", "missing_files": ["inputs.bin", "meta.toml"]}
{"status": "stored", "game_config_matches": true}
{"status": "verifying", "game_config_matches": true}
{"status": "verified", "game_config_matches": true}
{"status": "desynced", "frame": 1234, "detail": "frame hash differs", "game_config_matches": true}
{"status": "unverifiable", "reason": "no ROM for gunhed in ~/roms", "game_config_matches": true}
```

| Status | Means | The phone |
|---|---|---|
| `uploading` | Not all files are there | PUTs `missing_files`, then commits |
| `stored` | Committed, waiting for its verify | asks again later |
| `verifying` | Being replayed | asks again later |
| `verified` | Replayed with no desync | **deletes its copy** |
| `desynced` | The replay differed at `frame` | keeps its copy; shows the detail |
| `unverifiable` | Couldn't be replayed here (`reason`) | keeps its copy; shows the reason |

`game_config_matches` (from commit on) says whether the uploaded `game.toml` is identical to
the repo's `games/<id>/game.toml`. `false` means the app's bundled game list and the Mac's
checkout differ: the recording is stored and reported `unverifiable` until they agree
(security model above). `unverifiable` recordings are tried again each time the receiver
starts, so a status can still change from it. A status the client doesn't know is not
final: it asks again later.

**Requests for one recording may overlap** (the phone repeats a request whose answer it
lost while the first is still being handled). The receiver handles commits one at a time
and replaces a key's record whole, so a repeated commit answers the status of the first
and never a refusal, and of two recordings claiming one `dir_name` exactly one is stored.

**A committed key stays known.** The receiver writes the key's record to disk before it
moves the files, so after a restart (the Mac slept, the process was killed) a `GET` for a
committed key still answers `stored` or later, never `uploading`, and recordings that were
waiting for their verify are queued again. `verified` is answered only once the recording
is in `verified/`: a move that a crash interrupted is finished first.

### Refusals

A refused request answers `{"error": "<for a person>", "code": "<slug>"}`. `4xx` is final (a
retry would be refused again; the app shows it), `5xx` and a failed connection are retried.

| Status | `code` | When |
|---|---|---|
| 400 | `bad-key` | the key isn't 64 lowercase hex digits |
| 400 | `bad-file-name` | not one of the five names |
| 400 | `bad-hash` | the body's SHA-256 isn't `X-Sha256` |
| 400 | `bad-manifest` | the commit body isn't `{dir_name, files}` with exactly the five files and hex hashes |
| 401 | `unauthorized` | a missing or wrong token |
| 403 | `forbidden-peer` | the peer isn't on the LAN |
| 409 | `conflict` | different content for a file already uploaded under this key, a PUT after commit, or a commit of a committed key under another `dir_name` |
| 409 | `name-taken` | a recording with another key already has this `dir_name` |
| 411 | `length-required` | a PUT or commit without `Content-Length` (chunked bodies included) |
| 413 | `too-large` | `Content-Length` over the file's cap, or over the commit's |
| 422 | `bad-dir-name` | `dir_name` (or a parent or clip name inside `meta.toml`) fails the pattern |
| 422 | `key-mismatch` | the key isn't the SHA-256 of the uploaded `meta.toml` |
| 422 | `bad-recording` | a file's hash differs from the manifest, the recording doesn't open, has too many frames or names an unknown game |

**`dir_name`** is kept as the phone names it, because rewind clips name their parent by
directory name (`[branch] parent`, `[[rewind]] clip`). It must match
`[A-Za-z0-9][A-Za-z0-9._-]*\.gthrec` in full, contain no `..` and be at most 128 bytes.

### Caps

| File | Largest PUT |
|---|---|
| `meta.toml` | 64 KiB |
| `game.toml` | 256 KiB |
| `inputs.bin` | 16 MiB |
| `start.state`, `checks.bin` | 64 MiB |
| the commit body | 16 KiB |

A recording of more than 1,000,000 frames is refused (a phone recording is split every 5
minutes, about 18,000 frames).

### Test vectors

Both sides test the same ones (`tests/test_receive.py`, `ProtocolTest.kt`):

- the key of the bytes `abc` is
  `ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad`; its uppercase form is
  not a key;
- acceptable names: `gunhed-20261204T101500Z-4242-0000.gthrec`,
  `gunhed-20261204T101500Z-4242-0000-rewind-001.gthrec`;
- refused names: `../x.gthrec`, `a/b.gthrec`, `/abs.gthrec`, `.hidden.gthrec`,
  `a..b.gthrec`, `name.gthrec.tmp`, `name`, the empty string, and 122 `a`s followed by
  `.gthrec` (129 bytes).

## Files on the Mac

*C1 fills in the details.* Under `--inbox`:

```
.staging/<key>/<name>            an upload in progress
keys/<key>.json                  written at commit, before the files move: dir_name, game_id, then the outcome
received/<dir_name>/             committed, waiting for or in its verify (and unverifiable ones)
verified/<game_id>/<dir_name>/   replayed with no desync: what export-shards reads
desynced/<dir_name>/             kept for the investigation, with its first bad frame in the receipt
receipts.jsonl                   one line per outcome (a log; keys/ is what the receiver reads)
```

## Running the receiver

*C1 writes this section:* `gth receive serve --inbox DIR --data-dir D [--rom-dir R] [--port
P] [--bind ADDR]`, the macOS firewall prompt on the first listen, an optional LaunchAgent,
what other OSes lack (no mDNS advert), and what to do with a `desynced` recording.

## Client

*B5 writes this section* (the worker's steps are listed in `UploadWorker.kt`): the queue,
the constraints (unmetered network, exponential backoff), discovery, and what Home and
Settings show.
