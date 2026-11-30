#!/usr/bin/env bash
# Tests check-glibc.sh with a stand-in objdump that prints the file's own text (or fails on
# one that says NOTELF), so it runs anywhere. Usage: scripts/test-check-glibc.sh
set -uo pipefail
here=$(cd "$(dirname "$0")" && pwd)
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT

cat > "$tmp/objdump" <<'STUB'
#!/bin/sh
# objdump -T <file>
grep -q NOTELF "$2" && { echo "$2: file format not recognized" >&2; exit 1; }
cat "$2"
STUB
chmod +x "$tmp/objdump"
sym() { echo "0000 g    DF *UND*  0000  ($1)  sym"; }
{ sym GLIBC_2.38; sym GLIBC_2.2.5; sym GLIBCXX_3.4.32; } > "$tmp/ok.so"
{ sym GLIBC_2.43; } > "$tmp/newglibc.so"
{ sym GLIBC_2.2.5; sym GLIBCXX_3.4.34; } > "$tmp/newcxx.so"
{ sym GLIBC_2.2.5; } > "$tmp/nocxx.so"
echo "0000 g    DF *UND*  0000  Base  sym" > "$tmp/noglibc.so"
echo NOTELF > "$tmp/notelf.so"

fails=0
expect() {  # expect <exit code> <description> <command>...
  want=$1 what=$2
  shift 2
  out=$("$@" 2>&1)
  got=$?
  if [ "$got" -eq "$want" ]; then echo "pass: $what"; else
    echo "FAIL: $what: exit $got, wanted $want: $out"
    fails=$((fails + 1))
  fi
}
check() { OBJDUMP="$tmp/objdump" "$here/check-glibc.sh" 2.39 3.4.33 "$@"; }

expect 0 "within both floors" check "$tmp/ok.so" "$tmp/nocxx.so"
expect 1 "glibc above the floor" check "$tmp/newglibc.so"
expect 1 "GLIBCXX above the floor" check "$tmp/newcxx.so"
expect 1 "one bad core among good ones" check "$tmp/ok.so" "$tmp/newglibc.so"
expect 1 "no GLIBC_ symbols" check "$tmp/noglibc.so"
expect 1 "a file that isn't ELF" check "$tmp/notelf.so"
expect 1 "a glob that matched nothing" check "$tmp/none_libretro.*"
expect 2 "objdump missing" env OBJDUMP=/nonexistent "$here/check-glibc.sh" 2.39 3.4.33 "$tmp/ok.so"
expect 2 "no files" check
exit $((fails > 0))
