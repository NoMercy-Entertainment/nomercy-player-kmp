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
import com.google.android.gms.cast.MediaQueueItem
import com.google.android.gms.cast.MediaTrack
import tv.nomercy.player.core.plugins.cast.CastCredentials
import tv.nomercy.player.core.plugins.cast.CastStreamType
import tv.nomercy.player.core.plugins.cast.CastTrack
import tv.nomercy.player.core.plugins.cast.CastTrackType
import tv.nomercy.player.core.plugins.cast.GoogleCastLoad

private const val MS_PER_SECOND: Double = 1000.0

// Null when the request names nothing to play.
internal fun MediaLoadRequestData.toLoad(): GoogleCastLoad? {
	val items: List<MediaQueueItem> = queueData?.items.orEmpty()
	val queue: List<GoogleCastLoad> = items.mapNotNull { item -> item.media?.toLoad(item.activeTrackIds) }
	val start: Int = queueData?.startIndex ?: 0
	// A load may carry only its queue: the item it starts at is then the media.
	val playing: GoogleCastLoad = mediaInfo?.toLoad(activeTrackIds) ?: queue.getOrNull(start) ?: return null

	return playing.copy(
		// An unset position is negative.
		positionSeconds = currentTime.coerceAtLeast(0L) / MS_PER_SECOND,
		autoplay = autoplay ?: true,
		credentials = credentials?.let { CastCredentials(it, credentialsType) },
		queue = queue,
		queueIndex = start,
	)
}

private fun MediaInfo.toLoad(activeTracks: LongArray?): GoogleCastLoad =
	GoogleCastLoad(
		contentId = contentUrl ?: contentId,
		contentType = contentType.orEmpty(),
		streamType = if (streamType == MediaInfo.STREAM_TYPE_LIVE) CastStreamType.LIVE else CastStreamType.BUFFERED,
		title = metadata?.getString(MediaMetadata.KEY_TITLE),
		subtitle = metadata?.getString(MediaMetadata.KEY_SUBTITLE),
		images = metadata?.images.orEmpty().map { it.url.toString() },
		customData = customData?.toString(),
		seriesTitle = metadata?.getString(MediaMetadata.KEY_SERIES_TITLE),
		season = metadata.number(MediaMetadata.KEY_SEASON_NUMBER),
		episode = metadata.number(MediaMetadata.KEY_EPISODE_NUMBER),
		tracks = mediaTracks.orEmpty().mapNotNull { it.toTextTrack() },
		activeTrackIds = activeTracks?.toList().orEmpty(),
	)

private fun MediaTrack.toTextTrack(): CastTrack? =
	if (type != MediaTrack.TYPE_TEXT) {
		null
	} else {
		CastTrack(id, CastTrackType.TEXT, language, name, url = contentId, contentType = contentType)
	}

private fun MediaMetadata?.number(key: String): Int? = if (this != null && containsKey(key)) getInt(key) else null
