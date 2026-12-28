// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi

/** Which codec of a playlist plays: the one with the best picture, in the one order that every source has. */
@OptIn(UnstableApi::class)
internal class VariantCodecs(
	private val host: DeviceHost,
	private val declaredRange: (Format) -> VideoRange? = { null },
	private val codecOrder: () -> List<VideoCodec> = { emptyList() },
) {
	/** The sample type of the best one of [variants]. Null when they all have the same one. */
	fun best(
		variants: List<Format>,
		boxHeight: Int,
	): String? {
		if (variants.distinctBy { it.sampleMimeType }.size < 2) return null
		val judge = SourceJudge(host)
		val judged: List<JudgedSource> = variants.indices.mapNotNull { index -> judged(index, variants[index], judge) }
		return SourceOrder(boxHeight, codecOrder())
			.rank(judged)
			.firstOrNull()
			?.let { best -> variants[best.source.id.toInt()].sampleMimeType }
	}

	// They share one container, which has no name before the first piece is read, so it decides nothing here.
	private fun judged(
		index: Int,
		variant: Format,
		judge: SourceJudge,
	): JudgedSource? =
		variant
			.toSource(index.toString(), isPlaylist = true, declaredRange(variant), sound = null)
			?.let { source -> JudgedSource(source, judge.judge(source) - Part.CONTAINER) }
}
