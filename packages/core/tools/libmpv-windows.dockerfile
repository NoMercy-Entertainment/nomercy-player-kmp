# syntax=docker/dockerfile:1.7
# libmpv for Windows x64, built from source, LGPL.
#
# mpv is built with -Dgpl=false and ffmpeg without --enable-gpl, --enable-version3
# and --enable-nonfree. Everything is linked statically into one libmpv-2.dll, so
# the payload imports nothing but Windows itself. The stage "licence" proves both
# statements and fails the build when either stops being true.
#
# Every source is pinned by version AND sha256. The toolchain is pinned by the
# base image digest and a Debian snapshot date.
#
# Build (from packages/core):
#
#   docker build -f tools/libmpv-windows.dockerfile \
#     --target payload --output type=local,dest=build/libmpv-windows .
#
# The result is libmpv-<version>-windows-x64.tar.gz, the file the lock names.

FROM debian:trixie-slim@sha256:faa19aad47c2bab02ff384beff2e98af8a452d6a089015a639b502e123d48979 AS toolchain

ARG SNAPSHOT=20261220T000000Z
ENV DEBIAN_FRONTEND=noninteractive

RUN printf '%s\n' \
        'Types: deb' \
        "URIs: http://snapshot.debian.org/archive/debian/${SNAPSHOT}" \
        'Suites: trixie trixie-updates' \
        'Components: main' \
        'Check-Valid-Until: no' \
        'Signed-By: /usr/share/keyrings/debian-archive-keyring.gpg' \
        '' \
        'Types: deb' \
        "URIs: http://snapshot.debian.org/archive/debian-security/${SNAPSHOT}" \
        'Suites: trixie-security' \
        'Components: main' \
        'Check-Valid-Until: no' \
        'Signed-By: /usr/share/keyrings/debian-archive-keyring.gpg' \
        > /etc/apt/sources.list.d/debian.sources \
    && apt-get -o Acquire::Retries=5 update -qq \
    && apt-get -o Acquire::Retries=5 install -y -qq --no-install-recommends \
        build-essential \
        gcc-mingw-w64-x86-64-posix g++-mingw-w64-x86-64-posix \
        binutils-mingw-w64-x86-64 mingw-w64-tools mingw-w64-x86-64-dev \
        meson ninja-build nasm pkgconf cmake make autoconf automake libtool \
        python3 python3-jinja2 python3-markupsafe \
        xz-utils \
    && rm -rf /var/lib/apt/lists/*

FROM scratch AS sources

ADD --checksum=sha256:bb329a0a2cd0274d05519d61c667c062e06990d72e125ee2dfa8de64f0119d16 \
    https://github.com/madler/zlib/releases/download/v1.3.2/zlib-1.3.2.tar.gz /zlib.tar.gz
ADD --checksum=sha256:88dd96a8c0464eca144fc791ae60cd31cd8ee78321e67397e25fc095c4a19aa6 \
    https://ftp.gnu.org/pub/gnu/libiconv/libiconv-1.19.tar.gz /libiconv.tar.gz
ADD --checksum=sha256:98087fd181d9070724f3fbc65c7377db03038eb92bd882374daff44940138821 \
    https://download.gnome.org/sources/libxml2/2.15/libxml2-2.15.4.tar.xz /libxml2.tar.xz
ADD --checksum=sha256:93cd47eb719c325107f2d3cf087d06299e944c3b48a40b55537302304dea1dd5 \
    https://downloads.sourceforge.net/project/freetype/freetype2/2.15.0/freetype-2.15.0.tar.xz /freetype.tar.xz
ADD --checksum=sha256:1de5e8073d035388b71d0b2d452b1da1f8caeea8a7702997b401fe1b6250727f \
    https://github.com/fribidi/fribidi/releases/download/v1.0.18/fribidi-1.0.18.tar.xz /fribidi.tar.xz
ADD --checksum=sha256:e2ec49090744383cdbe7df808c1cedaafba06a97be8dc4211fe546ba585f12cb \
    https://github.com/harfbuzz/harfbuzz/releases/download/15.2.0/harfbuzz-15.2.0.tar.xz /harfbuzz.tar.xz
ADD --checksum=sha256:cc4de0099cf7ff05005ceabff4afed4c582a736abc38033e70fdac86335ce93f \
    https://github.com/adah1972/libunibreak/releases/download/libunibreak_6_1/libunibreak-6.1.tar.gz /libunibreak.tar.gz
ADD --checksum=sha256:2dca25c0e0c837ddf00b52011b3f82cac1e4ddd3ad018227806b0c2288864acc \
    https://github.com/libass/libass/releases/download/0.17.5/libass-0.17.5.tar.xz /libass.tar.xz
ADD --checksum=sha256:e97a60cfc00a1c147a674b097bb1422abd9fa78a2d9ce3f3fdcc2e78a34ac5f0 \
    https://www.freedesktop.org/software/uchardet/releases/uchardet-0.0.8.tar.xz /uchardet.tar.xz
ADD --checksum=sha256:ca96b1d0ba3f01f55de7231d775892b64994ba061aaeeaaa4f662a390b3abf9e \
    https://downloads.videolan.org/pub/videolan/dav1d/1.5.5/dav1d-1.5.5.tar.xz /dav1d.tar.xz
ADD --checksum=sha256:be89390f13a5c9b2388ce0f44a5e89364a20c1c57ce46d382b1fcc3967057577 \
    https://github.com/sekrit-twc/zimg/archive/refs/tags/release-3.0.6.tar.gz /zimg.tar.gz
ADD --checksum=sha256:d3c12eb324edf05e214608b6a395a51dd95770ed9d45520185d6c3a206811c99 \
    https://github.com/GPUOpen-LibrariesAndSDKs/AMF/releases/download/v1.5.2/AMF-headers-v1.5.2.tar.gz /amf.tar.gz
ADD --checksum=sha256:eab9d02d461035a4baded23d4f2e2834e5b17934820b79cea45baaf0c85383eb \
    https://github.com/FFmpeg/nv-codec-headers/releases/download/n13.0.19.1/nv-codec-headers-13.0.19.1.tar.gz /nvcodec.tar.gz
ADD --checksum=sha256:1a4d394ae63d190a526cd052eb4415c156b5c5e2df37efab41a7de0b8fde2433 \
    https://ffmpeg.org/releases/ffmpeg-9.1.tar.xz /ffmpeg.tar.xz
ADD --checksum=sha256:f9e62d3774a9c4cfd198ec3abaa88294aaade2e31c04d5ab02bcf4abc98b1df5 \
    https://github.com/haasn/libplacebo/archive/refs/tags/v7.387.0.tar.gz /libplacebo.tar.gz
ADD --checksum=sha256:75967a8288ff16044a86d1af462b96d2e75c435937efb75f2bb4102ab0382f29 \
    https://github.com/KhronosGroup/Vulkan-Headers/archive/74d8a6cb930c68ef617b202c3ff3c59d919e086b.tar.gz /vulkan.tar.gz
ADD --checksum=sha256:bcfebbfa2b65a6d88dc97ea18117831072373e38b5785a2afb874ed4df5070dd \
    https://github.com/mpv-player/mpv/archive/refs/tags/v0.42.0.tar.gz /mpv.tar.gz

# One RUN per library, so a failure costs that library and not the ones before.
FROM toolchain AS build
COPY --from=sources / /src/
COPY tools/libmpv-windows-build.sh /build.sh
RUN bash /build.sh zlib
RUN bash /build.sh libiconv
RUN bash /build.sh libxml2
RUN bash /build.sh freetype
RUN bash /build.sh fribidi
RUN bash /build.sh harfbuzz
RUN bash /build.sh libunibreak
RUN bash /build.sh libass
RUN bash /build.sh uchardet
RUN bash /build.sh dav1d
RUN bash /build.sh zimg
RUN bash /build.sh headers
RUN bash /build.sh ffmpeg
RUN bash /build.sh libplacebo
RUN bash /build.sh mpv

# The proof. ffmpeg.exe and mpv.exe run under wine and state their own licence;
# neither is shipped.
FROM build AS licence
RUN apt-get -o Acquire::Retries=5 update -qq \
    && apt-get -o Acquire::Retries=5 install -y -qq --no-install-recommends wine wine64 \
    && rm -rf /var/lib/apt/lists/*
COPY tools/libmpv-windows-licence.sh /licence.sh
RUN bash /licence.sh

FROM licence AS pack
COPY tools/libmpv-windows-build.sh /build.sh
RUN bash /build.sh pack

FROM scratch AS payload
COPY --from=pack /out/ /
