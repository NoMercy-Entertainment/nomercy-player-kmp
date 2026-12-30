// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

private val RANGES_WITH_EXTRA_DATA: Set<VideoRange?> = setOf(VideoRange.HDR10_PLUS, VideoRange.DOLBY_VISION)

/** Without one of these there is no picture. */
internal val PICTURE_PARTS: List<Part> = listOf(Part.CONTAINER, Part.VIDEO_DECODER, Part.SCREEN)

/** What the screen does with the extra data of HDR10+ and Dolby Vision. The best one first. */
internal enum class ExtraHdrUse { USED, NONE, SKIPPED }

internal data class JudgedSource(
	val source: PlayableSource,
	val verdicts: Map<Part, Verdict>,
) {
	val extraHdrUse: ExtraHdrUse =
		when (verdicts[Part.SCREEN]?.reason) {
			ReasonCode.SCREEN_SHOWS_BASE_RANGE -> ExtraHdrUse.SKIPPED
			ReasonCode.SCREEN_SHOWS_RANGE ->
				if (source.video?.range in RANGES_WITH_EXTRA_DATA) ExtraHdrUse.USED else ExtraHdrUse.NONE
			else -> ExtraHdrUse.NONE
		}

	fun isRefused(part: Part): Boolean = verdicts[part] is Verdict.Refused

	/** Nobody hears it: the output refuses the sound, or its decoder stopped before. */
	val isSilent: Boolean = isRefused(Part.SOUND_OUTPUT) || verdicts.hasStoppedSoundDecoder()
	val directSound: Boolean = verdicts[Part.SOUND_OUTPUT]?.reason == ReasonCode.OUTPUT_PASSTHROUGH

	/** Held back by heat, power saving or low memory only: still tried, but late. */
	val isTooHeavyNow: Boolean = DeviceStrain.entries.any { it.reason == verdicts[Part.VIDEO_DECODER]?.reason }

	fun isAnswer(
		part: Part,
		answer: AcceptedAnswer,
	): Boolean = verdicts[part]?.isAnswer(answer) == true
}

/** A decoder that only says no may not be needed; one that stopped was. */
internal fun Map<Part, Verdict>.hasStoppedSoundDecoder(): Boolean =
	get(Part.SOUND_DECODER)?.reason == ReasonCode.MEASURED_DECODE_ERROR

/** Lower plays first. The same groups in every player that reads an offer. */
private enum class OrderGroup {
	VERSION_PLAYS_WELL,
	VERSION_NOT_KNOWN,
	TARGET_PLAYS_WELL,
	VERSION_PLAYS_ROUGH,
	OTHER_TARGET,
	TOO_HEAVY_NOW,
	VERSION_NOT_HEARD,
}

/** The order in which sources are tried, for a picture drawn [boxHeight] pixels high. */
internal class SourceOrder(
	private val boxHeight: Int,
	/** The codecs the app wants first; the others follow in the default order. */
	codecOrder: List<VideoCodec> = emptyList(),
) {
	private val codecs: List<VideoCodec> = codecOrder + VideoCodec.entries

	// As it is before HDR turned into SDR, HDR before SDR, then the picture itself.
	private val byPicture: Comparator<JudgedSource> =
		compareBy<JudgedSource> { it.verdicts[Part.SCREEN]?.reason == ReasonCode.SCREEN_RANGE_MAPPED }
			.thenBy { it.source.video?.range == VideoRange.SDR }
			.thenBy { heightMisfit(it.source.video?.height ?: 0) }
			.thenByDescending { it.source.video?.frameRate ?: 0.0 }
			.thenBy { it.extraHdrUse }
			.thenBy { (it.source as? RequestableSource)?.videoAction == SourceAction.ENCODE }
			.thenBy { it.verdicts[Part.VIDEO_DECODER]?.reason == ReasonCode.NO_DECODER_CHIP }
			.thenBy { codecs.indexOf(it.source.video?.codec) }
			.thenByDescending { it.source.bitrate ?: 0 }
			.thenByDescending { it.directSound }

	fun rank(judged: List<JudgedSource>): List<JudgedSource> {
		val groups: Map<OrderGroup, List<JudgedSource>> =
			judged.filter { canBeTried(it) }.groupBy { groupOf(it) }
		return OrderGroup.entries.flatMap { group ->
			val order: Comparator<JudgedSource> =
				if (group == OrderGroup.TOO_HEAVY_NOW) compareBy { it.source.bitrate ?: 0 } else byPicture
			groups[group].orEmpty().sortedWith(order)
		}
	}

	fun bestPicture(judged: List<JudgedSource>): JudgedSource? = judged.minWithOrNull(byPicture)

	/** Tall enough comes first, the smallest of those best; then the tallest that is too small. */
	private fun heightMisfit(height: Int): Int = if (height >= boxHeight) height - boxHeight else Int.MAX_VALUE - height

	companion object {
		private val JUDGED_PARTS: List<Part> = PICTURE_PARTS + Part.SOUND_OUTPUT

		/** A new direct audio route can improve the sound even within the same picture group. */
		fun beats(
			best: JudgedSource,
			from: JudgedSource,
		): Boolean {
			if (!canBeTried(from)) return true
			val order = groupOf(best).compareTo(groupOf(from))
			return order < 0 || (order == 0 && best.directSound && !from.directSound)
		}

		fun canBeTried(judged: JudgedSource): Boolean {
			val hasPicture: Boolean =
				PICTURE_PARTS.none { part ->
					judged.isRefused(part) && !(part == Part.VIDEO_DECODER && judged.isTooHeavyNow)
				}
			val isSilentTarget: Boolean = judged.source is RequestableSource && judged.isSilent
			return hasPicture && !isSilentTarget
		}

		private fun groupOf(judged: JudgedSource): OrderGroup {
			val target: RequestableSource? = judged.source as? RequestableSource
			val hasStuttered: Boolean =
				judged.verdicts[Part.VIDEO_DECODER]?.reason == ReasonCode.MEASURED_DROPPED_FRAMES
			val isOpen: Boolean = !hasStuttered && JUDGED_PARTS.any { judged.isAnswer(it, AcceptedAnswer.NOT_KNOWN) }
			val isRough: Boolean = judged.isAnswer(Part.VIDEO_DECODER, AcceptedAnswer.PLAYS)
			return when {
				judged.isSilent -> OrderGroup.VERSION_NOT_HEARD
				judged.isRefused(Part.LINE) || judged.isTooHeavyNow -> OrderGroup.TOO_HEAVY_NOW
				target?.isSlow == true -> OrderGroup.OTHER_TARGET
				target != null -> if (isOpen || isRough) OrderGroup.OTHER_TARGET else OrderGroup.TARGET_PLAYS_WELL
				isOpen -> OrderGroup.VERSION_NOT_KNOWN
				isRough -> OrderGroup.VERSION_PLAYS_ROUGH
				else -> OrderGroup.VERSION_PLAYS_WELL
			}
		}
	}
}
