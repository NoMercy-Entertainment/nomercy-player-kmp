# Fonts carried by this module

This module ships no font. The fallback font is inside `tv.nomercy:engine-kmp`; its
licenses are in the [engine's font notice](https://github.com/NoMercy-Entertainment/nomercy-libass/blob/master/engine-kmp/NOTICE-fonts.md).

## DejaVu Sans and DejaVu Serif — tests only

`src/jvmTest/resources/tv/nomercy/player/video/ass/TestFaceSans.ttf` and
`TestFaceSerif.ttf` are DejaVu Sans and DejaVu Serif, unmodified, from the
Debian `fonts-dejavu-core` package, under the Bitstream Vera licence.

They are on the test classpath and in no published artifact. The render gate
needs two faces with visibly different shapes to prove a cue's font request
reaches libass rather than being answered by whatever the host happens to have
installed, and asking the machine for a second font is what made that gate pass
on a developer's laptop and fail in CI.
