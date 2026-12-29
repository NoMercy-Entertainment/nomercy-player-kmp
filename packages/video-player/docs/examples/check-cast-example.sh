#!/usr/bin/env bash
# Type-checks GoogleCastIos.swift against the built framework and the stand-ins in
# GoogleCastStub.swift. No target compiles the example, so only this sees it break.
# Needs a Mac with Xcode. Run it from anywhere in the checkout.
set -euo pipefail

examples="$(cd "$(dirname "$0")" && pwd)"
cd "$examples/../../../.."

./gradlew -q --console=plain :video-player:linkDebugFrameworkIosSimulatorArm64

found=$(find packages/video-player/build/bin/iosSimulatorArm64 -maxdepth 2 -name NoMercyVideoPlayer.framework | head -1)
test -n "$found" || { echo "check-cast-example: the framework was not built" >&2; exit 1; }

sdk=$(xcrun --sdk iphonesimulator --show-sdk-path)
target=arm64-apple-ios16.0-simulator
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT

xcrun swiftc -emit-module -parse-as-library -module-name GoogleCast -sdk "$sdk" -target "$target" \
	-emit-module-path "$out/GoogleCast.swiftmodule" "$examples/GoogleCastStub.swift"
xcrun swiftc -typecheck -sdk "$sdk" -target "$target" -I "$out" -F "$(dirname "$found")" \
	"$examples/GoogleCastIos.swift"

echo "check-cast-example: GoogleCastIos.swift compiles"
