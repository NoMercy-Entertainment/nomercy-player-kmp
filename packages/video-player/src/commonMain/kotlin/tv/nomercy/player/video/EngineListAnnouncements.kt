// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video

import tv.nomercy.player.core.events.AudioTrackDescriptor
import tv.nomercy.player.core.media.DynamicRange
import tv.nomercy.player.core.media.QualityDescriptor
import tv.nomercy.player.core.ports.QualityLevel

// The engine's ladder, published as the event a quality menu is built from.
// Silent on an empty ladder: a progressive file has no rungs.
internal fun NMVideoPlayer.announceLevels() {
	val ladder: List<QualityLevel> = qualityLevels()
	if (ladder.isEmpty()) return

	videoBridge.announceLevels(
		ladder.map { level ->
			QualityDescriptor(
				height = level.height,
				width = level.width,
				bitrate = level.bitrate,
				// Two DynamicRange enums, one per layer, with the same strings.
				dynamicRange = DynamicRange.fromToken(level.dynamicRange.wire),
				codec = level.codec,
			)
		},
	)
}

// The engine's audio list, published as the event a track menu is built from.
// Silent on an empty list. The payload's AudioTrack is not the port's.
internal fun NMVideoPlayer.announceAudioTracks() {
	val tracks = audioTracks()
	if (tracks.isEmpty()) return

	emit(
		VideoEvents.AudioTracks,
		AudioTracksChange(
			tracks.map { track ->
				AudioTrackDescriptor(
					id = track.id,
					language = track.language,
					label = track.label,
					channels = track.channels,
					codec = track.codec,
				)
			},
		),
	)
}
