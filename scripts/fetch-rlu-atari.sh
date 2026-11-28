#!/usr/bin/env bash
# Downloads RL Unplugged Atari files (atari_episodes_ordered), the ones `gth import-rlu` reads,
# after printing their sizes, and only when their total is within a budget
# (docs/recording-format.md, "RL Unplugged").
#
#   scripts/fetch-rlu-atari.sh <Game> <run> <dest> <budget_bytes> <file>...
#
# <Game> is the dataset's name (Pong, MsPacman), <run> 1-5, each <file> 0-49: a file's number
# is its DQN-Replay checkpoint's (40-49 are the last 20% of training). The files land in
# <dest>/<Game>/run_<run>-<file:05>-of-00050. Needs gsutil and `gcloud auth login`. Exit
# status: 0 when copied, 1 when the total is over the budget (nothing is copied), 2 on a usage
# error or when gsutil can't size the files.
set -euo pipefail

if [ $# -lt 5 ]; then
  echo "usage: $0 <Game> <run> <dest> <budget_bytes> <file>..." >&2
  exit 2
fi
game=$1 run=$2 dest=$3 budget=$4
shift 4
if ! [[ $budget =~ ^[0-9]+$ && $run =~ ^[0-9]+$ ]]; then
  echo "$0: <run> and <budget_bytes> must be whole numbers" >&2
  exit 2
fi
src="gs://rl_unplugged/atari_episodes_ordered/$game"
files=()
for file in "$@"; do
  if ! [[ $file =~ ^[0-9]+$ ]] || (( 10#$file > 49 )); then
    echo "$0: a <file> is 0-49, not $file" >&2
    exit 2
  fi
  files+=("$src/$(printf 'run_%d-%05d-of-00050' "$run" "$((10#$file))")")
done

if ! sizes=$(gsutil du -c "${files[@]}"); then
  echo "$0: gsutil du failed (a missing file, or not signed in?)" >&2
  exit 2
fi
echo "$sizes"
total=$(awk '$2 == "total" { print $1 }' <<<"$sizes")
if ! [[ $total =~ ^[0-9]+$ ]]; then
  echo "$0: gsutil du gave no total" >&2
  exit 2
fi
if (( total > budget )); then
  echo "$total bytes is over the budget of $budget: not copying" >&2
  exit 1
fi
out="$dest/$game"
mkdir -p "$out"
# One process, threads only: gsutil 5.38 under Python 3.14 hangs in its process pool.
gsutil -o GSUtil:parallel_process_count=1 -m cp "${files[@]}" "$out/"
echo "$total bytes in $out"
