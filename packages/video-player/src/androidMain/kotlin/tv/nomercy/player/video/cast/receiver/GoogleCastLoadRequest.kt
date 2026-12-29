// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.cast.receiver

import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaTrack
import tv.nomercy.player.core.plugins.cast.CastCredentials
import tv.nomercy.player.core.plugins.cast.CastStreamType
import tv.nomercy.player.core.plugins.cast.CastTrack
import tv.nomercy.player.core.plugins.cast.CastTrackType
import tv.nomercy.player.core.plugins.cast.GoogleCastLoad

private const val MS_PER_SECOND: Double = 1000.0

// Null when the request names nothing to play.
internal fun MediaLoadRequestData.toLoad(): GoogleCastLoad? {
	val info: MediaInfo = mediaInfo ?: return null
	val address: String = info.contentUrl ?: info.contentId

	return GoogleCastLoad(
		contentId = address,
		contentType = info.contentType.orEmpty(),
		streamType = if (info.streamType == MediaInfo.STREAM_TYPE_LIVE) CastStreamType.LIVE else CastStreamType.BUFFERED,
		// An unset position is negative.
		positionSeconds = currentTime.coerceAtLeast(0L) / MS_PER_SECOND,
		autoplay = autoplay ?: true,
		title = info.metadata?.getString(MediaMetadata.KEY_TITLE),
		subtitle = info.metadata?.getString(MediaMetadata.KEY_SUBTITLE),
		images = info.metadata?.images.orEmpty().map { it.url.toString() },
		customData = info.customData?.toString(),
		credentials = credentials?.let { CastCredentials(it, credentialsType) },
		seriesTitle = info.metadata?.getString(MediaMetadata.KEY_SERIES_TITLE),
		season = info.metadata.number(MediaMetadata.KEY_SEASON_NUMBER),
		episode = info.metadata.number(MediaMetadata.KEY_EPISODE_NUMBER),
		tracks = info.mediaTracks.orEmpty().mapNotNull { it.toTextTrack() },
		activeTrackIds = activeTrackIds?.toList().orEmpty(),
	)
}

private fun MediaTrack.toTextTrack(): CastTrack? =
	if (type != MediaTrack.TYPE_TEXT) {
		null
	} else {
		CastTrack(id, CastTrackType.TEXT, language, name, url = contentId, contentType = contentType)
	}

private fun MediaMetadata?.number(key: String): Int? = if (this != null && containsKey(key)) getInt(key) else null
