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
mkdir -p "$kit_dst" "$here/contract"

cp "$core"/conformance-kit/*.kt "$kit_dst/"

# Only when syncing from elsewhere. Copying core's fixtures over its own is a
# no-op at best and, if the paths ever diverge, a file copied onto itself.
if [ "$core" != "$here" ]; then
  cp "$core/contract/contract.json" "$here/contract/contract.json"
fi

# SPM resolves resources inside the test bundle only, so the Swift tests hold a copy.
for swift_resources in "$here"/apple/*/Tests/*/conformance/Resources; do
  [ -d "$swift_resources" ] || continue
  cp "$here/contract/contract.json" "$swift_resources/contract.json"
done

sha256sum "$here/contract/contract.json" | awk '{print $1}' > "$here/contract.lock"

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

# The sign-in cases web and native share. Core alone has them: the cleaner lives there.
if [ -f "$here/scenarios/redaction-cases.json" ]; then
  sha256sum "$here/scenarios/redaction-cases.json" | awk '{print $1}' > "$here/redaction-cases.lock"
fi

# Where the token may go, the cases web and native share. Core alone has them.
if [ -f "$here/contract/media-origins.json" ]; then
  sha256sum "$here/contract/media-origins.json" | awk '{print $1}' > "$here/media-origins.lock"
fi

echo "vendored $(ls "$kit_dst" | wc -l | tr -d ' ') kit file(s)"
echo "locked contract $(cut -c1-16 < "$here/contract.lock")"
