#!/usr/bin/env bash
# Vendor the conformance kit and the pinned contract into this repo's tests.
#
# The kit is one logic source in core-kmp; every repo gets a copy because CI
# checks out one repository at a time and a test that reached across the
# monorepo would pass here and fail there.
#
# contract.lock is the sha256 of the vendored contract. The drift alarm compares
# it against what the web trio has published: a copy that silently falls behind
# is a native port measuring itself with last month's ruler.
#
#   tools/sync-conformance.sh core <contract-repo> # core, and the player scenarios
#   tools/sync-conformance.sh <package>            # video or music, from core
#
# The player scenarios come from the contract repo (nomercy-player-conformance)
# and only core holds them: the video and music tests build from core's copy.
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
here="$root/packages/${1:?usage: sync-conformance.sh <core|video-player|music-player>}"
core="$root/packages/core"

if [ ! -d "$core/conformance-kit" ]; then
  echo "no conformance-kit in $core — that is the single source and it is missing" >&2
  exit 1
fi

kit_dst="$here/src/jvmTest/kotlin/tv/nomercy/player/conformance"

# Emptied first, not merged into. A kit file that gets renamed would otherwise
# leave its old copy behind for good, and two files declaring the same class is
# a redeclaration error nobody can trace back to a rename.
rm -rf "$kit_dst"
mkdir -p "$kit_dst" "$here/contract" "$here/scenarios"

cp "$core"/conformance-kit/*.kt "$kit_dst/"

# Only when syncing from elsewhere. Copying core's fixtures over its own is a
# no-op at best and, if the paths ever diverge, a file copied onto itself.
if [ "$core" != "$here" ]; then
  cp "$core/contract/contract.json" "$here/contract/contract.json"
  cp "$core/scenarios/scenarios.json" "$here/scenarios/scenarios.json"
fi

# The Swift tests read their own copy out of the package's test resources,
# because SPM resolves resources relative to the test bundle and cannot reach
# up into the repo. That made them a THIRD copy with nothing syncing it: they
# sat at 2.0.1 while these two moved to 2.0.2, and the only job that noticed
# was the Apple one — the slowest in the matrix, so the last to say so.
for swift_resources in "$here"/apple/*/Tests/*/conformance/Resources; do
  [ -d "$swift_resources" ] || continue
  cp "$here/contract/contract.json" "$swift_resources/contract.json"
  # Only a test bundle that runs the scenarios carries them.
  if [ -f "$swift_resources/scenarios.json" ]; then
    cp "$here/scenarios/scenarios.json" "$swift_resources/scenarios.json"
  fi
done

sha256sum "$here/contract/contract.json" | awk '{print $1}' > "$here/contract.lock"

# The scenarios too. The contract says what the surface is and the scenarios say
# how it behaves, and a repo measuring behaviour with an edited copy is the
# quieter of the two failures: the shape gate still passes and the ordering it
# asserts is whatever somebody typed.
sha256sum "$here/scenarios/scenarios.json" | awk '{print $1}' > "$here/scenarios.lock"

# The player scenarios, copied byte for byte and locked. The lock has the same
# shape as the one of the web repo: how many scenarios each player runs, and the
# hash of each file with the line endings of a checkout left out.
if [ "$core" = "$here" ] && [ -n "${2:-}" ]; then
  source_dir="$2/player-scenarios"
  target="$core/scenarios/player"
  rm -rf "$target"
  mkdir -p "$target"
  cp "$source_dir"/*.json "$target/"

  players_of() {
    cat "$target"/*.json | tr -d ' \r\n\t' | grep -o '"players":\[[^]]*\]' | grep -c "\"$1\""
  }

  {
    printf '{\n  "players": {\n    "video": %s,\n    "music": %s\n  },\n  "files": {\n' \
      "$(players_of video)" "$(players_of music)"
    separator=''
    while IFS= read -r name; do
      hash="$(tr -d '\r' < "$target/$name" | sha256sum | awk '{print $1}')"
      printf '%s    "%s": "%s"' "$separator" "$name" "$hash"
      separator=$',\n'
    done < <(cd "$target" && LC_ALL=C ls -- *.json)
    printf '\n  }\n}\n'
  } > "$core/scenarios/player.lock.json"
fi

echo "vendored $(ls "$kit_dst" | wc -l | tr -d ' ') kit file(s)"
echo "locked contract $(cut -c1-16 < "$here/contract.lock") scenarios $(cut -c1-16 < "$here/scenarios.lock")"
