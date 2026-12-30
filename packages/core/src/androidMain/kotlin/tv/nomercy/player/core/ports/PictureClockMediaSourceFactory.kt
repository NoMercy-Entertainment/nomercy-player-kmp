// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.FileTypes
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Timeline
import androidx.media3.common.util.TimestampAdjuster
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.hls.HlsExtractorFactory
import androidx.media3.exoplayer.hls.HlsMediaChunkExtractor
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.hls.playlist.DefaultHlsPlaylistParserFactory
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParserFactory
import androidx.media3.exoplayer.source.ForwardingTimeline
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.WrappingMediaSource
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.ParsingLoadable
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.text.SubtitleParser
import java.io.InterruptedIOException

private const val CLOCK_CHECK_MS = 10L
private const val NANOS_PER_MS = 1_000_000L

/**
 * [other] for everything but HLS. In HLS the picture sets the clock that both renditions share.
 *
 * Media3 lets whichever of picture and sound delivers its first sample set that clock, from the start
 * time its own playlist gives that segment. Old encodes carry a sound playlist with lengths that are too
 * long, so a resume where the sound won moved the picture seconds off the timeline and it never played.
 */
@OptIn(UnstableApi::class)
internal class PictureClockMediaSourceFactory(
	private val data: DataSource.Factory,
	private val other: MediaSource.Factory,
	private val errors: LoadErrorHandlingPolicy,
) : MediaSource.Factory by other {
	override fun createMediaSource(mediaItem: MediaItem): MediaSource {
		val local: MediaItem.LocalConfiguration = mediaItem.localConfiguration ?: return other.createMediaSource(mediaItem)
		if (!isHls(local.uri, local.mimeType)) return other.createMediaSource(mediaItem)
		val renditions = Renditions()
		val source =
			HlsMediaSource
				.Factory(ResolvingDataSource.Factory(data, renditions))
				.setExtractorFactory(PictureClockExtractorFactory(renditions))
				.setPlaylistParserFactory(RenditionReader(renditions))
				.setLoadErrorHandlingPolicy(errors)
				.createMediaSource(mediaItem)
		return LiveWindowSource(source)
	}

	private fun isHls(
		uri: Uri,
		mimeType: String?,
	): Boolean = Util.inferContentTypeForUriAndMimeType(uri, mimeType) == C.CONTENT_TYPE_HLS
}

@OptIn(UnstableApi::class)
private class LiveWindowSource(
	source: MediaSource,
) : WrappingMediaSource(source) {
	override fun onChildSourceInfoRefreshed(timeline: Timeline) {
		refreshSourceInfo(
			object : ForwardingTimeline(timeline) {
				override fun getWindow(
					windowIndex: Int,
					window: Timeline.Window,
					defaultPositionProjectionUs: Long,
				): Timeline.Window {
					super.getWindow(windowIndex, window, defaultPositionProjectionUs)
					val live = window.liveConfiguration ?: return window
					val duration = window.durationMs
					val exceedsWindow = live.maxOffsetMs == C.TIME_UNSET || live.maxOffsetMs > duration
					if (duration > 0 && exceedsWindow) {
						window.liveConfiguration = live.buildUpon().setMaxOffsetMs(duration).build()
					}
					return window
				}
			},
		)
	}
}

@OptIn(UnstableApi::class)
private class Renditions : ResolvingDataSource.Resolver {
	@Volatile
	var sound: Set<String> = emptySet()

	private val unopened = mutableSetOf<Uri>()
	private var reports = emptyMap<Uri, HlsMediaPlaylist.RenditionReport>()

	@Synchronized
	fun start(master: HlsMultivariantPlaylist) {
		unopened.clear()
		master.variants.mapTo(unopened) { it.url }
		reports = emptyMap()
	}

	@Synchronized
	fun update(playlist: HlsMediaPlaylist) {
		if (!playlist.serverControl.canBlockReload) return
		reports = playlist.renditionReports.filterKeys { it in unopened }
	}

	// Media3 uses reports for a primary change only after it has a snapshot of the destination.
	@Synchronized
	override fun resolveDataSpec(dataSpec: DataSpec): DataSpec {
		if (!unopened.remove(dataSpec.uri)) return dataSpec
		val report = reports[dataSpec.uri] ?: return dataSpec
		val uri = dataSpec.uri.buildUpon().appendQueryParameter("_HLS_msn", report.lastMediaSequence.toString())
		if (report.lastPartIndex != C.INDEX_UNSET) uri.appendQueryParameter("_HLS_part", report.lastPartIndex.toString())
		return dataSpec.withUri(uri.build())
	}
}

@OptIn(UnstableApi::class)
private class RenditionReader(
	private val renditions: Renditions,
) : HlsPlaylistParserFactory {
	private val playlists = DefaultHlsPlaylistParserFactory()

	override fun createPlaylistParser(): ParsingLoadable.Parser<HlsPlaylist> = noting(playlists.createPlaylistParser())

	override fun createPlaylistParser(
		multivariantPlaylist: HlsMultivariantPlaylist,
		previousMediaPlaylist: HlsMediaPlaylist?,
	): ParsingLoadable.Parser<HlsPlaylist> =
		noting(playlists.createPlaylistParser(multivariantPlaylist, previousMediaPlaylist))

	private fun noting(parser: ParsingLoadable.Parser<HlsPlaylist>): ParsingLoadable.Parser<HlsPlaylist> =
		ParsingLoadable.Parser { uri, stream -> parser.parse(uri, stream).also(::note) }

	private fun note(playlist: HlsPlaylist) {
		if (playlist is HlsMediaPlaylist) renditions.update(playlist)
		if (playlist is HlsMultivariantPlaylist) renditions.start(playlist)
		if (playlist !is HlsMultivariantPlaylist || playlist.variants.none { hasPicture(it.format) }) return
		renditions.sound =
			playlist.audios
				.filter { it.url != null }
				.mapNotNull { it.format.id }
				.toSet()
	}

	private fun hasPicture(format: Format): Boolean =
		format.height > 0 ||
			Util.getCodecsOfType(format.codecs, C.TRACK_TYPE_VIDEO) != null ||
			MimeTypes.isVideo(format.sampleMimeType)
}

@OptIn(UnstableApi::class)
private class PictureClockExtractorFactory(
	private val renditions: Renditions,
) : HlsExtractorFactory {
	private var media: HlsExtractorFactory = HlsExtractorFactory.DEFAULT

	override fun createExtractor(
		uri: Uri,
		format: Format,
		muxedCaptionFormats: List<Format>?,
		timestampAdjuster: TimestampAdjuster,
		responseHeaders: Map<String, List<String>>,
		sniffingExtractorInput: ExtractorInput,
		playerId: PlayerId,
	): HlsMediaChunkExtractor {
		val extractor: HlsMediaChunkExtractor =
			media.createExtractor(
				extractorHint(uri, responseHeaders),
				format,
				muxedCaptionFormats,
				timestampAdjuster,
				responseHeaders,
				sniffingExtractorInput,
				playerId,
			)
		return if (format.id in renditions.sound) AfterPictureClock(extractor, timestampAdjuster) else extractor
	}

	// Media3 recognizes ADTS by suffix but not audio/aac. Only the probe sees the hint.
	private fun extractorHint(
		uri: Uri,
		headers: Map<String, List<String>>,
	): Uri {
		if (FileTypes.inferFileTypeFromUri(uri) != FileTypes.UNKNOWN) return uri
		val type = headers.entries.firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }
		val header = type?.value?.firstOrNull()
		val mime = header?.substringBefore(';')?.trim()
		return if (mime.equals("audio/aac", ignoreCase = true)) Uri.withAppendedPath(uri, "part.aac") else uri
	}

	override fun setSubtitleParserFactory(subtitleParserFactory: SubtitleParser.Factory): HlsExtractorFactory {
		media = media.setSubtitleParserFactory(subtitleParserFactory)
		return this
	}

	override fun experimentalParseSubtitlesDuringExtraction(parseSubtitlesDuringExtraction: Boolean): HlsExtractorFactory {
		media = media.experimentalParseSubtitlesDuringExtraction(parseSubtitlesDuringExtraction)
		return this
	}

	override fun getOutputTextFormat(sourceFormat: Format): Format = media.getOutputTextFormat(sourceFormat)
}

/**
 * Holds a sound segment until the picture has set the clock. It gives up after [PICTURE_CLOCK_WAIT_MS],
 * so a stream whose picture is switched off still starts.
 */
@OptIn(UnstableApi::class)
private class AfterPictureClock(
	private val sound: HlsMediaChunkExtractor,
	private val clock: TimestampAdjuster,
) : HlsMediaChunkExtractor by sound {
	private var waited = false

	override fun read(extractorInput: ExtractorInput): Boolean {
		if (!waited) {
			waitForPicture()
			waited = true
		}
		return sound.read(extractorInput)
	}

	override fun recreate(): HlsMediaChunkExtractor = AfterPictureClock(sound.recreate(), clock)

	private fun waitForPicture() {
		val until: Long = System.nanoTime() + PICTURE_CLOCK_WAIT_MS * NANOS_PER_MS
		try {
			while (clock.timestampOffsetUs == C.TIME_UNSET && System.nanoTime() < until) Thread.sleep(CLOCK_CHECK_MS)
		} catch (interrupted: InterruptedException) {
			// The loader cancels a load by interrupting its thread.
			Thread.currentThread().interrupt()
			throw InterruptedIOException().apply { initCause(interrupted) }
		}
	}
}
