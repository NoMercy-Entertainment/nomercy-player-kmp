// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import tv.nomercy.player.core.ports.ExoTrackMapper
import tv.nomercy.player.core.ports.OfferedVariants

internal data class ExoVariant(
	val format: Format,
	/** One of the `C.FORMAT_` answers of ExoPlayer. */
	val support: Int,
)

/** The pictures of one item as ExoPlayer lists them, each with the sound that plays. */
@OptIn(UnstableApi::class)
internal class ExoVariants(
	private val declaredRange: (Format) -> VideoRange?,
	private val offered: () -> OfferedVariants?,
) {
	var listed: List<ExoVariant> = emptyList()
		private set

	private var isPlaylist: Boolean = false
	private var sound: Format? = null

	/** A playlist names itself as the container of its variants; only a loaded piece names the real one. */
	private var pieceContainer: String? = null

	fun newItem(isPlaylist: Boolean) {
		this.isPlaylist = isPlaylist
		listed = emptyList()
		sound = null
		pieceContainer = null
	}

	fun tracksChanged(tracks: Tracks) {
		listed =
			tracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }.flatMap { group ->
				(0 until group.length)
					.filterNot { index -> ExoTrackMapper.isKeyFrameOnly(group.getTrackFormat(index)) }
					.map{ index -> ExoVariant(group.getTrackFormat(index), group.getTrackSupport(index)) }
			}
		sound = tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.isSelected }?.getTrackFormat(0)
	}

	/** The variant that [format] belongs to. It keeps the id the playlist gave it; a file has one picture. */
	fun indexOf(format: Format?): Int? {
		format?.containerMimeType?.takeIf { it != MimeTypes.APPLICATION_M3U8 }?.let { pieceContainer = it }
		val named: Int = if (format == null) -1 else listed.indexOfFirst { it.format.id == format.id }
		return named.takeIf { it >= 0 } ?: 0.takeIf { listed.size == 1 }
	}

	fun source(
		index: Int,
		format: Format = listed[index].format,
	): SourceVersion? {
		val container: String? = pieceContainer ?: format.containerMimeType
		return format
			.buildUpon()
			.setContainerMimeType(container)
			.build()
			.toSource(index.toString(), isPlaylist, declaredRange(format), sound)
	}

	/** The source one time for every version its sound can be: ExoPlayer has one type for two versions of DTS-HD. */
	fun soundSources(index: Int): List<SourceVersion> {
		val source: SourceVersion = source(index) ?: return emptyList()
		val versions: Set<String> = sound?.soundVersions().orEmpty()
		if (versions.isEmpty()) return listOf(source)
		return versions.map { version -> source.copy(sound = source.sound.map { it.copy(version = version) }) }
	}

	fun judged(
		index: Int,
		judge: SourceJudge,
		format: Format = listed[index].format,
	): JudgedSource? =
		(offeredAt(index) ?: source(index, format))?.let { source -> JudgedSource(source, judge.judge(source)) }

	fun judged(
		id: String,
		judge: SourceJudge,
	): JudgedSource? = listed.indices.firstOrNull { index -> idAt(index) == id }?.let { index -> judged(index, judge) }

	/** Null without an offer, and when several versions are open and nothing names this one. */
	fun offeredAt(index: Int): PlayableSource? = offered()?.sourceOf(listed[index].format.id)

	/** The id of the offer. A variant that nothing names counts as the version that was chosen. */
	fun idAt(index: Int): String =
		offeredAt(index)?.id ?: offered()?.sources?.firstOrNull()?.id ?: index.toString()
}
