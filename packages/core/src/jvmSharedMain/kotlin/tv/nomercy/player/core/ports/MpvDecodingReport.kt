// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

/** A picture as mpv decodes it, by mpv's own name of the codec. */
internal data class DecodedPicture(
	val codec: String,
	val width: Int,
	val height: Int,
	val bitDepth: Int,
)

/** Is told what really decoded a picture: mpv's `hwdec-current`, "no" for the processor. */
internal interface DecodingWitness {
	fun decoded(
		picture: DecodedPicture,
		path: String,
	)
}

/** Reads from the playing handle what decodes its picture, and tells the witness. */
internal class MpvDecodingReport(
	private val property: (name: String) -> String?,
	private val witness: DecodingWitness?,
) {
	/** The decoding path of the picture that plays, or null while mpv has not decoded one. */
	fun look(): String? {
		val path: String = property("hwdec-current")?.takeIf(String::isNotEmpty) ?: return null
		val picture: DecodedPicture = picture() ?: return null
		witness?.decoded(picture, path)
		return path
	}

	private fun picture(): DecodedPicture? {
		val codec: String? = property("video-format")
		val width: Int? = property("video-params/w")?.toIntOrNull()
		val height: Int? = property("video-params/h")?.toIntOrNull()
		val format: String? = property("video-dec-params/pixelformat")
		if (codec == null || format == null) return null
		if (width == null || height == null) return null
		return DecodedPicture(codec, width, height, bitDepthOf(format))
	}
}

// ffmpeg writes the depth after the p of a planar format (yuv420p10); the chip's own formats are p010 and nv12.
private fun bitDepthOf(format: String): Int {
	val found: MatchResult? = CHIP_DEPTH.find(format) ?: PLANAR_DEPTH.find(format)
	return found?.groupValues?.get(1)?.toInt() ?: EIGHT_BITS
}

private val CHIP_DEPTH = Regex("""^p[024](1[0-6])""")
private val PLANAR_DEPTH = Regex("""p(9|1[0-6])(?:le|be)?$""")
private const val EIGHT_BITS: Int = 8
