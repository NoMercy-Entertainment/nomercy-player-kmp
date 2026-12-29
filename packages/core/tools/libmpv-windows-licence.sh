#!/usr/bin/env bash
# The licence proof of tools/libmpv-windows.dockerfile. The build fails here when
# mpv or ffmpeg say anything but LGPL, a GPL part is linked, or a codec the
# player plays today is gone.
set -euo pipefail

readonly PROOF=/opt/proof
readonly DLL=/opt/payload/libmpv-2.dll
export WINEDEBUG=-all
export WINEPREFIX=/tmp/wine

fail() {
	echo "LICENCE FAIL: $*" >&2
	exit 1
}

run_windows() {
	wine "$@" | tr -d '\r'
}

check_ffmpeg_says_lgpl() {
	local licence
	licence="$(run_windows "$PROOF/ffmpeg.exe" -hide_banner -L)"
	echo "$licence"
	echo "$licence" | grep 'GNU Lesser General Public' > /dev/null || fail "ffmpeg does not say LGPL"
	if echo "$licence" | grep -E 'terms of the GNU General Public|nonfree|unredistributable' > /dev/null; then
		fail "ffmpeg says GPL or nonfree"
	fi
}

check_mpv_says_lgpl() {
	local output features
	output="$(run_windows "$PROOF/mpv.exe" -v --no-config --version)"
	echo "$output"
	features="$(echo "$output" | sed -n 's/^.*List of enabled features: //p')"
	[[ -n "$features" ]] || fail "mpv printed no feature list"
	if echo " $features " | grep ' gpl ' > /dev/null; then
		fail "mpv lists the gpl feature"
	fi
	echo " $features " | grep ' zimg ' > /dev/null || fail "mpv lacks zimg: HDR would be washed out"
	grep -- '-Dgpl=false' "$PROOF/mpv-config.h" > /dev/null || fail "mpv was not configured with -Dgpl=false"
}

check_config_headers() {
	grep -E '^#define HAVE_GPL 0$' "$PROOF/mpv-config.h" > /dev/null || fail "mpv HAVE_GPL is not 0"
	local name
	for name in CONFIG_GPL CONFIG_NONFREE CONFIG_VERSION3; do
		grep -E "^#define $name 0\$" "$PROOF/ffmpeg-config.h" > /dev/null || fail "ffmpeg $name is not 0"
	done
}

# Every DLL the payload loads is part of Windows, and every static library that
# went into it is on the list of libraries whose licence was read.
check_linked_libraries() {
	local system='advapi32|avicap32|avrt|bcrypt|cfgmgr32|comctl32|comdlg32|crypt32|d3d9|d3d11|dnsapi'
	system+='|dwmapi|dwrite|dxgi|gdi32|imm32|iphlpapi|kernel32|msvcrt|ncrypt|ntdll|ole32|oleaut32'
	system+='|opengl32|propsys|psapi|rpcrt4|secur32|setupapi|shcore|shell32|shlwapi|user32|uuid'
	system+='|uxtheme|version|winmm|ws2_32'
	local imports foreign
	imports="$(x86_64-w64-mingw32-objdump -p "$DLL" | sed -n 's/.*DLL Name: //p' | tr '[:upper:]' '[:lower:]')"
	[[ -n "$imports" ]] || fail "no imports read from the DLL"
	echo "imports: ${imports//$'\n'/ }"
	foreign="$(echo "$imports" | grep -v -E "^(api-ms-win-[a-z0-9-]+|$system)\.dll\$" || true)"
	[[ -z "$foreign" ]] || fail "the DLL loads something that is not Windows: $foreign"

	local allowed='libass|libavcodec|libavdevice|libavfilter|libavformat|libavutil|libcharset|libdav1d'
	allowed+='|libfreetype|libfribidi|libharfbuzz[a-z-]*|libiconv|libplacebo|libswresample|libswscale'
	# liblinebreak is the second name libunibreak installs for itself.
	allowed+='|libuchardet|libunibreak|liblinebreak|libxml2|libz|libzimg'
	local library name
	for library in /opt/prefix/lib/*.a; do
		name="$(basename "$library" .a)"
		[[ "$name" =~ ^($allowed)$ || "$name" == *.dll ]] || fail "unlisted static library: $name"
		echo "static: $name"
	done
}

# $1 is the ffmpeg listing flag, the rest are the names it must hold.
require_listed() {
	local flag="$1"
	shift
	local listing name
	listing="$(run_windows "$PROOF/ffmpeg.exe" -hide_banner "$flag")"
	for name in "$@"; do
		echo "$listing" | grep -E "(^|[[:space:],])$name([[:space:],]|\$)" > /dev/null || fail "ffmpeg $flag lacks $name"
	done
	echo "ffmpeg $flag holds: $*"
}

check_codecs() {
	require_listed -decoders h264 hevc libdav1d av1 vp9 aac ac3 eac3 dca truehd flac opus
	require_listed -demuxers hls dash matroska mov mpegts
	require_listed -protocols https tls
	require_listed -hwaccels d3d11va d3d12va dxva2 cuda
}

echo "step 1: ffmpeg licence"
check_ffmpeg_says_lgpl
echo "step 2: mpv licence"
check_mpv_says_lgpl
echo "step 3: config headers"
check_config_headers
echo "step 4: linked libraries"
check_linked_libraries
echo "step 5: codecs"
check_codecs
echo "LICENCE OK: LGPL, no GPL component"
