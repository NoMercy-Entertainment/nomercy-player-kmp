// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

/** What this device plays: a verdict with its reason for each name. The names are those of an offer. */
public data class PlaybackCapabilities(
	val containers: Map<String, Verdict>,
	/** Per video codec, asked with a small picture. */
	val video: Map<String, Verdict>,
	/** Per range, SDR included: does the screen show it. */
	val ranges: Map<String, Verdict>,
	/** Per sound codec: can it be decoded. */
	val sound: Map<String, Verdict>,
	/** Per sound codec: does it come out of the current output. */
	val output: Map<String, Verdict>,
)

/** The Dolby Vision version most files have. */
private const val COMMON_DOLBY_VISION = "8.1"

internal fun SourceJudge.playbackCapabilities(): PlaybackCapabilities {
	val soundCodecs: List<SoundCodec> = SoundCodec.entries - SoundCodec.OTHER
	val sounds: Map<String, Map<Part, Verdict>> =
		soundCodecs.associate { codec -> codec.id to judge(askedSource(sound = SoundFacts(codec, channels = 2))) }
	return PlaybackCapabilities(
		containers =
			(SourceContainer.entries - SourceContainer.OTHER)
				.associate { container -> container.id to judge(askedSource(container)) }
				.verdictsOf(Part.CONTAINER),
		video =
			(VideoCodec.entries - VideoCodec.OTHER)
				.associate { codec -> codec.id to judge(askedSource(video = SMALL_PICTURE.copy(codec = codec))) }
				.verdictsOf(Part.VIDEO_DECODER),
		ranges =
			VideoRange.entries
				.associate { range -> range.id to judge(askedSource(video = pictureIn(range))) }
				.verdictsOf(Part.SCREEN),
		sound = sounds.verdictsOf(Part.SOUND_DECODER),
		output = sounds.verdictsOf(Part.SOUND_OUTPUT),
	)
}

private fun pictureIn(range: VideoRange): VideoFacts =
	smallHdrPicture(VideoCodec.H265, range, COMMON_DOLBY_VISION.takeIf { range == VideoRange.DOLBY_VISION })

private fun Map<String, Map<Part, Verdict>>.verdictsOf(part: Part): Map<String, Verdict> =
	mapValues { (_, verdicts) -> verdicts.getValue(part) }
