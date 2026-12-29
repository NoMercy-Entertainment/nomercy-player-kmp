#!/usr/bin/env bash
# One library per call, inside tools/libmpv-windows.dockerfile. The versions and
# digests are in the dockerfile; this file holds how each one is configured.
#   libmpv-windows-build.sh <step>
set -euo pipefail

step="${1:?usage: libmpv-windows-build.sh <step>}"

readonly MPV_VERSION=0.42.0
readonly ZLIB_VERSION=1.3.2
readonly STAMP_EPOCH=1700000000
readonly HOST=x86_64-w64-mingw32
readonly PREFIX=/opt/prefix
readonly LICENCES=/opt/licences
readonly JOBS=8

export SOURCE_DATE_EPOCH="$STAMP_EPOCH"
export PKG_CONFIG_LIBDIR="$PREFIX/lib/pkgconfig:$PREFIX/share/pkgconfig"
export CC="$HOST-gcc-posix"
export CXX="$HOST-g++-posix"
export AR="$HOST-gcc-ar-posix"
export RANLIB="$HOST-gcc-ranlib-posix"
export STRIP="$HOST-strip"
export WINDRES="$HOST-windres"
export CFLAGS="-O2 -I$PREFIX/include"
export CXXFLAGS="$CFLAGS"
export CPPFLAGS="-I$PREFIX/include"
export LDFLAGS="-L$PREFIX/lib -static -static-libgcc"

mkdir -p "$PREFIX/lib/pkgconfig" "$PREFIX/include" "$LICENCES" /work

write_cross_file() {
	cat > /work/cross.ini <<EOF
[binaries]
c = '$CC'
cpp = '$CXX'
ar = '$AR'
strip = '$STRIP'
windres = '$WINDRES'
dlltool = '$HOST-dlltool'
pkg-config = 'pkg-config'

[host_machine]
system = 'windows'
cpu_family = 'x86_64'
cpu = 'x86_64'
endian = 'little'

[properties]
pkg_config_libdir = ['$PREFIX/lib/pkgconfig', '$PREFIX/share/pkgconfig']

[built-in options]
c_args = ['-I$PREFIX/include']
cpp_args = ['-I$PREFIX/include']
c_link_args = ['-L$PREFIX/lib', '-static', '-static-libgcc']
cpp_link_args = ['-L$PREFIX/lib', '-static', '-static-libgcc', '-static-libstdc++']
EOF
}

unpack() {
	mkdir -p "/work/$1"
	tar -xf /src/"$1".tar.* -C "/work/$1" --strip-components=1
	cd "/work/$1"
}

keep_licence() {
	local name="$1"
	shift
	local file
	for file in "$@"; do
		cp "$file" "$LICENCES/$name.$(basename "$file")"
	done
}

# Meson reads the toolchain from the cross file; the exported flags would reach
# its build-machine compiler too.
meson_setup() {
	write_cross_file
	env -u CC -u CXX -u AR -u RANLIB -u STRIP -u CFLAGS -u CXXFLAGS -u CPPFLAGS -u LDFLAGS \
		meson setup _build --cross-file /work/cross.ini --prefix "$PREFIX" --libdir lib \
		--buildtype release -Dprefer_static=true "$@"
}

meson_build() {
	meson_setup -Ddefault_library=static "$@"
	ninja -C _build -j "$JOBS"
	ninja -C _build install
}

autotools_build() {
	./configure --host="$HOST" --prefix="$PREFIX" --enable-static --disable-shared "$@"
	make -j "$JOBS"
	make install
}

# mpv is linked by the C driver, so a static C++ library names its runtime here.
needs_stdcxx() {
	local package="$PREFIX/lib/pkgconfig/$1.pc"
	if grep '^Libs\.private:' "$package" > /dev/null; then
		sed -i 's/^Libs\.private:.*/& -lstdc++/' "$package"
		return
	fi
	echo 'Libs.private: -lstdc++' >> "$package"
}

build_zlib() {
	unpack zlib
	make -f win32/Makefile.gcc -j "$JOBS" CC="$CC" AR="$AR" RC="$WINDRES" STRIP="$STRIP" libz.a
	install -m644 libz.a "$PREFIX/lib/"
	install -m644 zlib.h zconf.h "$PREFIX/include/"
	sed -e "s|@prefix@|$PREFIX|; s|@exec_prefix@|$PREFIX|; s|@libdir@|$PREFIX/lib|" \
		-e "s|@sharedlibdir@|$PREFIX/lib|; s|@includedir@|$PREFIX/include|; s|@VERSION@|$ZLIB_VERSION|" \
		zlib.pc.in > "$PREFIX/lib/pkgconfig/zlib.pc"
	keep_licence zlib LICENSE
}

build_uchardet() {
	unpack uchardet
	cmake -S . -B _build -G Ninja -DCMAKE_SYSTEM_NAME=Windows \
		-DCMAKE_C_COMPILER="$CC" -DCMAKE_CXX_COMPILER="$CXX" \
		-DCMAKE_AR="/usr/bin/$AR" -DCMAKE_RANLIB="/usr/bin/$RANLIB" \
		-DCMAKE_INSTALL_PREFIX="$PREFIX" -DCMAKE_INSTALL_LIBDIR=lib \
		-DCMAKE_BUILD_TYPE=Release -DBUILD_SHARED_LIBS=OFF -DBUILD_BINARY=OFF \
		-DCMAKE_POLICY_VERSION_MINIMUM=3.5
	ninja -C _build -j "$JOBS"
	ninja -C _build install
	needs_stdcxx uchardet
	keep_licence uchardet COPYING
}

install_headers() {
	unpack amf
	cp -r AMF "$PREFIX/include/AMF"
	head -n 31 AMF/core/Factory.h > "$LICENCES/amf-headers.LICENSE.txt"
	cd /
	unpack nvcodec
	make PREFIX="$PREFIX" install
	head -n 26 include/ffnvcodec/dynlink_loader.h > "$LICENCES/nv-codec-headers.LICENSE.txt"
}

# Autodetect is off so nothing joins by accident. A player runs no encoders and
# no muxers beyond what mpv asks for: screenshots and the passthrough wrapper.
build_ffmpeg() {
	unpack ffmpeg
	./configure --prefix="$PREFIX" --enable-cross-compile --cross-prefix="$HOST-" \
		--target-os=mingw32 --arch=x86_64 \
		--cc="$CC" --cxx="$CXX" --ar="$AR" --ranlib="$RANLIB" \
		--pkg-config=pkg-config --pkg-config-flags=--static \
		--extra-cflags="-I$PREFIX/include" --extra-ldflags="-L$PREFIX/lib -static -static-libgcc" \
		--enable-static --disable-shared --disable-autodetect --disable-doc --disable-debug \
		--disable-ffplay --disable-ffprobe \
		--disable-encoders --enable-encoder=png,mjpeg,pcm_s16le,wrapped_avframe \
		--disable-muxers --enable-muxer=spdif,null \
		--disable-indevs --disable-outdevs --enable-indev=lavfi --enable-w32threads \
		--enable-zlib --enable-iconv --enable-libxml2 --enable-libdav1d --enable-schannel \
		--enable-d3d11va --enable-d3d12va --enable-dxva2 --enable-ffnvcodec --enable-nvdec \
		--enable-cuvid --enable-amf
	make -j "$JOBS"
	make install
	mkdir -p /opt/proof
	cp ffmpeg.exe /opt/proof/
	cp config.h /opt/proof/ffmpeg-config.h
	keep_licence ffmpeg COPYING.LGPLv2.1 LICENSE.md
}

build_mpv() {
	unpack mpv
	# Meson looks for a static libiconv only in the compiler's own folders, not in -L.
	cp "$PREFIX/lib/libiconv.a" "/usr/$HOST/lib/"
	# mpv 0.42.0 builds its D3D11 video filter with d3d11 off and leaves out the helpers it calls.
	local helpers_when="^if features\['d3d11'\] or features\['egl-angle-win32'\] or .*"
	grep "$helpers_when" meson.build > /dev/null
	sed -i "s/$helpers_when/if win32/" meson.build
	meson_setup -Ddefault_library=shared \
		-Dgpl=false -Dlibmpv=true -Dcplayer=true \
		-Dlua=disabled -Djavascript=disabled -Dlibarchive=disabled -Dlibbluray=disabled \
		-Dlcms2=disabled -Djpeg=disabled -Dzimg=enabled -Drubberband=disabled \
		-Dvapoursynth=disabled -Dlibcurl=disabled -Dsubrandr=disabled -Dwin32-smtc=disabled \
		-Dshaderc=disabled -Dspirv-cross=disabled -Dd3d11=disabled -Dvulkan=disabled \
		-Dmanpage-build=disabled \
		-Dlibavdevice=enabled -Diconv=enabled -Duchardet=enabled -Dzlib=enabled \
		-Dgl=enabled -Dplain-gl=enabled -Dgl-win32=enabled -Dwasapi=enabled \
		-Dd3d-hwaccel=enabled -Dd3d9-hwaccel=enabled -Damf=enabled \
		-Dcuda-hwaccel=enabled -Dcuda-interop=enabled
	ninja -C _build -j "$JOBS"
	mkdir -p /opt/proof /opt/payload/include-mpv
	cp _build/libmpv-2.dll /opt/payload/
	cp _build/mpv.exe /opt/proof/
	cp _build/config.h /opt/proof/mpv-config.h
	cp include/mpv/*.h /opt/payload/include-mpv/
	"$STRIP" --strip-unneeded /opt/payload/libmpv-2.dll /opt/proof/mpv.exe
	keep_licence mpv Copyright LICENSE.LGPL
}

write_notice() {
	cat > /opt/payload/NOTICE-NoMercy.txt <<EOF
libmpv $MPV_VERSION for Windows x64, built by NoMercy Entertainment from
unmodified upstream sources.

This build is under the GNU Lesser General Public License, version 2.1 or later.
mpv is built with -Dgpl=false; FFmpeg is built without --enable-gpl,
--enable-version3 and --enable-nonfree. The texts of every licence are in
licences/. uchardet is taken under the LGPL option of its triple licence.
The GCC runtime is covered by the GCC Runtime Library Exception.

The recipe, with the version and sha256 of every source, is
packages/core/tools/libmpv-windows.dockerfile in
https://github.com/NoMercy-Entertainment/nomercy-player-kmp

libmpv is loaded as a shared library and is not linked into any NoMercy binary,
so it can be replaced: point the payload override at a directory holding your
own build and the player loads yours.
EOF
}

pack_payload() {
	mkdir -p /opt/payload/licences /out
	cp "$LICENCES"/* /opt/payload/licences/
	cp /usr/share/doc/mingw-w64-x86-64-dev/copyright /opt/payload/licences/mingw-w64-runtime.copyright
	cp /usr/share/doc/gcc-mingw-w64-x86-64-posix/copyright /opt/payload/licences/gcc-runtime.copyright
	write_notice
	find /opt/payload -exec touch -h -d "@$STAMP_EPOCH" {} +
	tar --sort=name --owner=0 --group=0 --numeric-owner --mtime="@$STAMP_EPOCH" -C /opt/payload -cf - . \
		| gzip -n -9 > "/out/libmpv-$MPV_VERSION-windows-x64.tar.gz"
}

echo "step $step: start"
case "$step" in
	zlib)
		build_zlib
		;;
	libiconv)
		unpack libiconv
		autotools_build --disable-nls
		keep_licence libiconv COPYING.LIB
		;;
	libxml2)
		unpack libxml2
		autotools_build --without-python --without-zlib --with-iconv="$PREFIX"
		keep_licence libxml2 Copyright
		;;
	freetype)
		unpack freetype
		meson_build -Dharfbuzz=disabled -Dpng=disabled -Dbzip2=disabled -Dbrotli=disabled -Dzlib=system -Dtests=disabled
		keep_licence freetype LICENSE.TXT docs/FTL.TXT
		;;
	fribidi)
		unpack fribidi
		meson_build -Ddocs=false -Dtests=false -Dbin=false
		keep_licence fribidi COPYING
		;;
	harfbuzz)
		unpack harfbuzz
		meson_build -Dfreetype=enabled -Dglib=disabled -Dgobject=disabled -Dcairo=disabled \
			-Dicu=disabled -Dtests=disabled -Ddocs=disabled -Dutilities=disabled
		needs_stdcxx harfbuzz
		keep_licence harfbuzz COPYING
		;;
	libunibreak)
		unpack libunibreak
		autotools_build
		keep_licence libunibreak LICENCE
		;;
	libass)
		unpack libass
		autotools_build --disable-fontconfig --enable-directwrite --enable-libunibreak
		keep_licence libass COPYING
		;;
	uchardet)
		build_uchardet
		;;
	dav1d)
		unpack dav1d
		meson_build -Denable_tools=false -Denable_tests=false
		keep_licence dav1d COPYING
		;;
	zimg)
		# Without zimg an HDR film is washed out on an SDR screen.
		unpack zimg
		./autogen.sh
		autotools_build
		needs_stdcxx zimg
		keep_licence zimg COPYING
		;;
	headers)
		install_headers
		;;
	ffmpeg)
		build_ffmpeg
		;;
	libplacebo)
		# The Vulkan stubs include the headers even with Vulkan off.
		unpack vulkan
		cp -r include/vulkan include/vk_video "$PREFIX/include/"
		keep_licence vulkan-headers LICENSE.md LICENSES/Apache-2.0.txt
		cd /
		unpack libplacebo
		meson_build -Dvulkan=disabled -Dopengl=disabled -Dd3d11=disabled -Dglslang=disabled \
			-Dshaderc=disabled -Dlcms=disabled -Dxxhash=disabled -Dlibdovi=disabled \
			-Dunwind=disabled -Ddemos=false -Dtests=false
		needs_stdcxx libplacebo
		keep_licence libplacebo LICENSE
		;;
	mpv)
		build_mpv
		;;
	pack)
		pack_payload
		;;
	*)
		echo "unknown step: $step" >&2
		exit 1
		;;
esac

# The source tree goes at once, so the image layer stays small.
cd /
rm -rf "/work/$step"
echo "step $step: done"
