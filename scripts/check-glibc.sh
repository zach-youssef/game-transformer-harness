#!/usr/bin/env bash
# Fails when a Linux core needs a glibc or libstdc++ newer than the floor (docs/cores.md,
# "Linux builds"), or when it can't tell: a missing file, objdump or failure of objdump, or a
# library with no GLIBC_ symbols (every Linux core links libc, so that means the parse broke).
# Usage: check-glibc.sh <glibc floor, e.g. 2.39> <GLIBCXX floor, e.g. 3.4.33> <core.so>...
#   (OBJDUMP overrides the objdump to use)
set -euo pipefail

glibc_floor=${1:?usage: check-glibc.sh <glibc floor> <GLIBCXX floor> <core.so>...}
cxx_floor=${2:?usage: check-glibc.sh <glibc floor> <GLIBCXX floor> <core.so>...}
shift 2
[ "$#" -gt 0 ] || { echo "check-glibc: no files given" >&2; exit 2; }
objdump=${OBJDUMP:-objdump}
command -v "$objdump" >/dev/null || { echo "check-glibc: no $objdump" >&2; exit 2; }

# The newest `<prefix>x.y` version in the undefined dynamic symbols `syms`; empty if none.
newest() {  # newest <prefix> <syms>
  { printf '%s\n' "$2" | awk '/\*UND\*/' | grep -o "$1[0-9][0-9.]*" || true; } \
    | sed "s/^$1//" | sort -uV | tail -n 1
}
# Succeeds when `need` is at most `floor`.
within() { [ "$(printf '%s\n%s\n' "$1" "$2" | sort -V | tail -n 1)" = "$1" ]; }

status=0
for lib in "$@"; do
  if [ ! -f "$lib" ]; then
    echo "FAIL $lib: no such file" >&2
    status=1
    continue
  fi
  if ! syms=$("$objdump" -T "$lib" 2>&1); then
    echo "FAIL $lib: objdump failed: $syms" >&2
    status=1
    continue
  fi
  # Undefined dynamic symbols carry the version they need, e.g. `(GLIBC_2.38)`.
  glibc=$(newest GLIBC_ "$syms")
  cxx=$(newest GLIBCXX_ "$syms")
  if [ -z "$glibc" ]; then
    echo "FAIL $lib: no GLIBC_ symbols found" >&2
    status=1
  elif ! within "$glibc_floor" "$glibc"; then
    echo "FAIL $lib needs glibc $glibc, newer than the floor $glibc_floor" >&2
    status=1
  elif [ -n "$cxx" ] && ! within "$cxx_floor" "$cxx"; then
    echo "FAIL $lib needs GLIBCXX $cxx, newer than the floor $cxx_floor" >&2
    status=1
  else
    echo "ok   $lib needs glibc $glibc, GLIBCXX ${cxx:-none} (floors $glibc_floor, $cxx_floor)"
  fi
done
exit "$status"
