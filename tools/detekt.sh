#!/usr/bin/env bash
# Runs detekt for every package. Each package is its own Gradle build.
set -euo pipefail

for package in core video-player music-player; do
  ./gradlew --no-daemon -p "packages/${package}" detekt --console=plain
done
