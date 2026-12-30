// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import tv.nomercy.player.core.device.MeasuredMemory
import tv.nomercy.player.core.device.VideoCodec

/** An engine that can withhold pictures at an exclusive clip end between clock updates. */
public interface PictureBoundary {
	public fun holdPictureAt(seconds: Double?)
}

/** In bits per second. */
public const val DEFAULT_START_BITRATE_LIMIT: Int = 5_000_000

// What a video engine can do that an audio one cannot.
//
// Every selector takes the thing itself, never its position in a list. The
// ladder is filtered by device capability before a viewer sees it, so an index
// means something different to the engine than to the list on screen — which is
// how "switch to 1080p" ends up playing 480p.
// Tracks, a ladder and a dynamic-range decision is what a video engine has to
// answer. Splitting the interface to satisfy a threshold would put half of one
// engine's contract behind a second type every implementor has to find, and the
// dynamic-range members are only meaningful next to the ladder they constrain.
@Suppress("ComplexInterface")
public interface VideoBackend :
	MediaBackend,
	LiveStreamBackend {
	public fun audioTracks(): List<AudioTrack>

	override fun audioTrack(): AudioTrack?

	public fun audioTrack(track: AudioTrack)

	public fun subtitleTracks(): List<SubtitleTrack>

	public fun subtitleTrack(): SubtitleTrack?

	// Null turns captions off, which is a real selection rather than an error.
	public fun subtitleTrack(track: SubtitleTrack?)

	public fun qualityLevels(): List<QualityLevel>

	public fun quality(): QualityLevel?

	// Null is automatic, which is a selection rather than a missing one: it
	// hands the rung choice back to the engine's own adaptation. A descriptor
	// pins one variant, and QualityMatcher is the only thing that turns it into
	// whatever number this engine calls it.
	public fun quality(level: QualityLevel?)

	/**
	 * Whether THIS engine on THIS platform can convert HDR to SDR as it decodes.
	 *
	 * Not a platform constant: the same device answers differently by codec, by
	 * decoder and by API level, which is why it is asked of the engine rather than
	 * looked up from the form factor.
	 *
	 * False by default so an engine that has not answered cannot claim a
	 * conversion it will not perform — [hdrDecision] then falls through to the
	 * consumer's [HdrOnSdrFallback] instead of promising a picture nothing fixes.
	 */
	public val canToneMapHdrToSdr: Boolean get() = false

	/**
	 * What this engine should do when HDR meets an SDR screen and nothing can
	 * convert it.
	 *
	 * A no-op by default, so an engine with no dynamic-range decision to make is
	 * not forced to pretend it has one. The value comes from the consumer through
	 * PlayerConfig.hdrOnSdr, because both answers are defensible and the library
	 * is not the one who has to explain either to a viewer.
	 */
	public fun hdrOnSdrFallback(fallback: HdrOnSdrFallback) {}

	/** The largest variant to start with while the line is not measured. An engine without variants ignores it. */
	public fun startBitrateLimit(bitsPerSecond: Int) {}

	/** The codecs to take first between variants with an equal picture. An engine without variants ignores it. */
	public var videoCodecOrder: List<VideoCodec>
		get() = emptyList()
		set(_) {}

	/** Where an engine that watches its own playback keeps what failed. Another engine ignores it. */
	public fun measuredMemory(memory: MeasuredMemory) {}

	/**
	 * How big the space the picture is drawn in is, in device pixels.
	 *
	 * Told to the engine rather than asked of it, because only the UI layer knows:
	 * an engine that rendered into a buffer has no view to measure and an engine
	 * that rendered into a window is not the one that laid it out. The shipped
	 * surface reports it on every layout pass, so a consumer using the library's
	 * own view has nothing to wire.
	 *
	 * A no-op by default. An engine with no ladder to constrain — a local file, a
	 * stand-in — is not forced to pretend the number means something to it.
	 *
	 * @param widthPx device pixels, not layout units. A pane measured in points on
	 *   a 2x display covers twice as many rungs as its number suggests.
	 */
	public fun surfaceSize(
		widthPx: Int,
		heightPx: Int,
	) {}

	/** The space the picture is drawn in, in pixels of the screen. Null from an engine that does not know it. */
	public val pictureBox: VideoSize? get() = null

	/** The size of the picture on screen. Null while unknown, and from an engine that never tells. */
	public fun videoSize(): VideoSize? = null
}

// An audio engine is a media engine that can also play two things at once,
// which is what makes crossfade possible.
public interface AudioBackend :
	MediaBackend,
	TransitionBackend {
	// The signal path an equaliser and a spectrum plugin drive, when this
	// engine has one.
	//
	// Null by default, and that is an honest answer rather than a gap. The
	// video engines have no DSP graph today — a plugin asking one for an
	// equaliser should be told there is none, not handed a graph that accepts
	// every call and changes nothing. A control that appears to work is worse
	// than one that is absent.
	public fun audioGraph(): AudioDspGraph? = null
}
