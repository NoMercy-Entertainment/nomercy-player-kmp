// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video

import tv.nomercy.player.core.events.EventKey

/** Every event of the video map. The name of a key is web's name; the payload type rides on the key. */
@Suppress("TooManyFunctions", "LargeClass")
public object VideoEvents {
	/** The way the picture fills its space changed. */
	public val AspectRatio: EventKey<AspectRatioChange> = EventKey("aspectRatio")

	/** The list of audio tracks is known or changed. */
	public val AudioTracks: EventKey<AudioTracksChange> = EventKey("audioTracks")

	/**
	 * Navigation intent emitted by the DesktopUiPlugin back button.
	 * The player itself has no navigation stack — consumers wire a listener
	 * and handle routing (e.g. router.back(), close the player modal).
	 * The back button in the UI is only visible when at least one listener
	 * is registered (checked via `player.hasListeners('back')` at ready time).
	 */
	public val Back: EventKey<Unit> = EventKey("back")

	/** Enough data is there to start playback. */
	public val CanPlay: EventKey<Unit> = EventKey("canplay")

	/**
	 * Cast intent emitted by the DesktopUiPlugin top-bar cast button. The player
	 * has no opinion on how a device gets picked or how playback gets handed
	 * off; it only surfaces the click. Consumers wire a listener and open their
	 * own device picker — never route it through `CastSenderPlugin` /
	 * `session.loadMedia()`. Opt-in via `DesktopUiButtonOptions.cast` (default
	 * off) — unlike back/close, visibility does NOT depend on listener presence.
	 */
	public val Cast: EventKey<Unit> = EventKey("cast")

	/**
	 * Close intent emitted by the DesktopUiPlugin close button.
	 * The player itself has no window/modal concept — consumers wire a listener
	 * and handle dismissal (e.g. hide the player overlay).
	 * The close button is only visible when at least one listener is registered
	 * (checked via `player.hasListeners('close')` at ready time).
	 */
	public val Close: EventKey<Unit> = EventKey("close")

	/**
	 * OSD toast request — plugins emit this instead of rendering text themselves.
	 * The active UI plugin (DesktopUiPlugin, TvKeyHandlerPlugin) subscribes and renders.
	 * `ms` is the display duration in milliseconds; omit for the UI's default.
	 */
	public val DisplayMessage: EventKey<tv.nomercy.player.video.DisplayMessage> = EventKey("display-message")

	/** Full screen was turned on or off. */
	public val Fullscreen: EventKey<ViewModeChange> = EventKey("fullscreen")

	/**
	 * Track-list availability signals forwarded from the HTML5 backend.
	 * Fires after HLS manifest parse — the list may not be populated at
	 * `mediaReady` time, so overlay plugins subscribe here for button
	 * visibility rather than polling the getter at startup.
	 */
	public val Levels: EventKey<LevelsChange> = EventKey("levels")

	/** The source turned live or stopped being live. `player.live()` holds the same value. */
	public val Live: EventKey<LiveChange> = EventKey("live")

	/** Picture-in-picture was turned on or off. */
	public val Pip: EventKey<ViewModeChange> = EventKey("pip")

	/** `replaceSidecarTracks()` changed the preview images; `undefined` when there are none. */
	public val Previews: EventKey<PreviewsChange> = EventKey("previews")

	/** The viewer asked for a quality level. */
	public val QualityRequested: EventKey<QualityRequest> = EventKey("quality:requested")

	/** Dismiss the active toast before its duration elapses (v1 surface). */
	public val RemoveMessage: EventKey<Unit> = EventKey("remove-message")

	/**
	 * Fired when the active segment window's endSec is reached — regardless of
	 * the onEnd mode applied. Generic for intros, chapter loops, etc.
	 */
	public val SegmentBoundary: EventKey<tv.nomercy.player.video.SegmentBoundary> = EventKey("segmentBoundary")

	/** The engine stopped getting data. */
	public val Stalled: EventKey<Unit> = EventKey("stalled")

	/** A step to smaller subtitles was asked for. */
	public val SubtitleSizeDown: EventKey<Unit> = EventKey("subtitle-size-down")

	/**
	 * Subtitle-size step request emitted by KeyHandlerPlugin's `+`/`-` bindings.
	 * The active UI plugin (or an overlay renderer) subscribes and steps
	 * `subtitleStyle().fontSize` — the key handler doesn't own the step size.
	 */
	public val SubtitleSizeUp: EventKey<Unit> = EventKey("subtitle-size-up")

	/** Theater view was turned on or off. */
	public val Theater: EventKey<ViewModeChange> = EventKey("theater")

	/**
	 * Fired whenever the displayed video content rectangle changes — driven by
	 * mediaReady, duration, fullscreen, and ResizeObserver on container + videoElement.
	 * Overlay plugins subscribe here instead of maintaining their own observers.
	 */
	public val VideoRect: EventKey<VideoRectChange> = EventKey("videoRect")

	/**
	 * Buffering / network-readiness signals forwarded from the HTML5 backend.
	 * Overlay plugins use these to show / hide the spinner without polling.
	 */
	public val Waiting: EventKey<Unit> = EventKey("waiting")

	/** Every key of this object. */
	public val all: List<EventKey<*>> =
		listOf(
			AspectRatio,
			AudioTracks,
			Back,
			CanPlay,
			Cast,
			Close,
			DisplayMessage,
			Fullscreen,
			Levels,
			Live,
			Pip,
			Previews,
			QualityRequested,
			RemoveMessage,
			SegmentBoundary,
			Stalled,
			SubtitleSizeDown,
			SubtitleSizeUp,
			Theater,
			VideoRect,
			Waiting,
		)
}
