// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package tv.nomercy.player.video.backend

import tv.nomercy.player.core.ports.AudioTrack
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.Html5MediaBackend
import tv.nomercy.player.core.ports.QualityLevel
import tv.nomercy.player.core.ports.SubtitleTrack
import tv.nomercy.player.core.ports.TimeRange
import tv.nomercy.player.core.ports.VideoBackend
import tv.nomercy.player.core.ports.VideoSize
import kotlin.js.JsException

@JsFun("(parent, child) => { parent.appendChild(child); }")
private external fun jsAppendChild(
	parent: JsAny,
	child: JsAny,
)

public class Html5VideoBackend internal constructor(
	private val picture: JsVideoElement,
) : Html5MediaBackend(picture, { picture.clearTextTrackCues() }, { picture.requestLoad() }),
	VideoBackend {
	public constructor() : this(jsCreateVideoElement())

	init {
		track("resize", emit = CanonicalBackendEvent.VIDEO_SIZE)
	}

	public fun mountInto(parent: JsAny) {
		jsAppendChild(parent, picture)
	}

	override fun buffered(): Double {
		val ranges: List<TimeRange> = bufferedRanges()
		val position: Double = currentTime()
		val covering: TimeRange? = ranges.firstOrNull { position in it }
		if (covering != null) return covering.end
		val last: TimeRange? = ranges.lastOrNull()
		return when {
			last == null -> position
			position > last.end -> last.end
			else -> position
		}
	}

	override fun audioTracks(): List<AudioTrack> {
		val list: JsAudioTrackList = picture.audioTracks ?: return emptyList()
		return (0 until list.length).map { index ->
			val track: JsAudioTrack = jsAudioTrackAt(list, index)
			AudioTrack(
				id = track.id.toString().ifEmpty { "audio-$index" },
				language = track.language?.toString()?.ifEmpty { null } ?: "und",
				label = track.label?.toString()?.ifEmpty { null } ?: "Track ${index + 1}",
			)
		}
	}

	override fun audioTrack(): AudioTrack? {
		val list: JsAudioTrackList = picture.audioTracks ?: return null
		return (0 until list.length)
			.firstOrNull { index -> jsAudioTrackAt(list, index).enabled }
			?.let { index -> audioTracks().getOrNull(index) }
	}

	override fun audioTrack(track: AudioTrack) {
		val list: JsAudioTrackList = picture.audioTracks ?: return
		val tracks: List<AudioTrack> = audioTracks()
		val wanted: Int = tracks.indexOf(track)
		for (index in 0 until list.length) jsAudioTrackAt(list, index).enabled = index == wanted
	}

	override fun subtitleTracks(): List<SubtitleTrack> =
		subtitleElements().map { (index, track) ->
			SubtitleTrack(
				id = "subtitle-$index",
				language = track.language?.toString()?.ifEmpty { null } ?: "und",
				label = track.label?.toString()?.ifEmpty { null } ?: "Subtitles ${index + 1}",
				forced = false,
			)
		}

	// Indexed by the place in `textTracks`, which also holds tracks that are not
	// subtitles; the place in this list is what subtitleTracks() reports.
	private fun subtitleElements(): List<IndexedValue<JsTextTrack>> {
		val list: JsTextTrackList = picture.textTracks
		return (0 until list.length)
			.map { index -> IndexedValue(index, jsTextTrackAt(list, index)) }
			.filter { (_, track) -> track.kind.toString().let { kind -> kind == "subtitles" || kind == "captions" } }
	}

	override fun subtitleTrack(): SubtitleTrack? {
		val showing: Int = subtitleElements().indexOfFirst { (_, track) -> track.mode.toString() == MODE_SHOWING }
		return if (showing < 0) null else subtitleTracks().getOrNull(showing)
	}

	override fun subtitleTrack(track: SubtitleTrack?) {
		val wanted: Int = if (track == null) -1 else subtitleTracks().indexOf(track)
		subtitleElements().forEachIndexed { position, (_, jsTrack) ->
			jsTrack.mode = (if (position == wanted) MODE_SHOWING else MODE_DISABLED).toJsString()
		}
	}

	override fun qualityLevels(): List<QualityLevel> = emptyList()

	override fun videoSize(): VideoSize? = VideoSize.of(picture.videoWidth, picture.videoHeight)

	override fun quality(): QualityLevel? = null

	// Auto is the only state a source-less engine has, so pinning a specific
	// level is a no-op — the same shape MediaBackend's own bandwidthEstimate()
	// default takes for "cannot say" rather than throwing.
	override fun quality(level: QualityLevel?): Unit = Unit

	override fun surfaceSize(
		widthPx: Int,
		heightPx: Int,
	): Unit = Unit

	private companion object {
		const val MODE_SHOWING: String = "showing"
	}
}

private const val MODE_DISABLED: String = "disabled"

private fun JsVideoElement.clearTextTrackCues() {
	for (index in 0 until textTracks.length) jsTextTrackAt(textTracks, index).mode = MODE_DISABLED.toJsString()
}

// Assigning src already queues the request. Report a refusal only if the element also signals an error.
private fun JsVideoElement.requestLoad(): String? =
	try {
		load()
		null
	} catch (failure: JsException) {
		failure.message
	}
