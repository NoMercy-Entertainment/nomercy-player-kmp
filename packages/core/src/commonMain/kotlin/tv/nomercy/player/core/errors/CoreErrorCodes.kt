// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.errors

// The failures core raises, string-identical to the web kit.
//
// Declared rather than written at each throw site because these strings are the
// contract: a consumer switches on one, a dashboard groups by one, a support
// ticket quotes one. A literal typed twice is two codes that look like one.
//
// Plugin registration codes are not here; they live with the registry that
// raises them, in PluginErrorCodes.
public object CoreErrorCodes {
	public const val DISPOSED: String = "core:player/disposed"
	public const val NOT_READY: String = "core:player/not-ready"
	public const val ALREADY_SETUP: String = "core:lifecycle/already-setup"
	public const val CLEANUP_FAILED: String = "core:lifecycle/cleanup-failed"

	public const val NETWORK_TIMEOUT: String = "core:network/timeout"
	public const val SERVER_ERROR: String = "core:network/server-error"

	/** The server failed on the media the engine asked for. */
	public const val STREAM_SERVER_ERROR: String = "core:stream/server-error"

	// An app hook on the request threw: the address, then the signing.
	public const val INVALID_REQUEST: String = "core:network/invalid-request"
	public const val REQUEST_BUILD_FAILED: String = "core:auth/request-build-failed"

	/** A source that was asked for came too late for its place. */
	public const val SOURCE_LATE: String = "core:player/source-late"
	public const val FRAGMENT_FAILED: String = "core:stream/fragment-failed"

	/**
	 * The manifest promised video and the engine is playing without any.
	 *
	 * A rendition whose media cannot be fetched does not stop an HLS engine:
	 * the audio group is a separate playlist, so it keeps decoding sound,
	 * reports time and looks entirely healthy while the picture stays black.
	 * Nothing in the stack could tell that apart from ordinary playback, so
	 * the single loudest symptom a viewer has — no picture — arrived with
	 * complete silence everywhere else.
	 */
	public const val NO_VIDEO_TRACK: String = "core:stream/no-video-track"

	// A url a factory was required for and none claimed.
	public const val NO_FACTORY_MATCH: String = "core:stream/no-factory-match"

	/**
	 * The server answered, and answered that this item's media is not there.
	 *
	 * Separate from every other playback failure because it is the one a viewer
	 * can act on: an episode that has not been encoded yet is not a broken
	 * player and not a bad connection, and the next episode is probably fine.
	 * Reported as its own code so a consumer can offer to move on instead of
	 * showing the same dead-end overlay it shows for a decode failure.
	 */
	public const val MEDIA_ABSENT: String = "core:stream/media-absent"

	// The rest of the HTTP ladder, raised by AuthFetch. Named per status where
	// the answer differs — a 410 is never worth retrying and a 429 is worth
	// retrying slowly — and by class where it does not.
	public const val NOT_FOUND: String = "core:network/not-found"
	public const val REQUEST_TIMEOUT: String = "core:network/request-timeout"
	public const val GONE: String = "core:network/gone"
	public const val RATE_LIMITED: String = "core:network/rate-limited"
	public const val CLIENT_ERROR: String = "core:network/client-error"
	public const val BAD_GATEWAY: String = "core:network/bad-gateway"
	public const val SERVICE_UNAVAILABLE: String = "core:network/service-unavailable"
	public const val GATEWAY_TIMEOUT: String = "core:network/gateway-timeout"
	public const val SERVER_ERROR_OTHER: String = "core:network/server-error-other"

	// The request never got an answer, and the answer could not be read.
	public const val OFFLINE: String = "core:network/offline"
	public const val PARSE_FAILED: String = "core:network/parse-failed"

	public const val UNAUTHENTICATED: String = "core:auth/unauthenticated"
	public const val FORBIDDEN: String = "core:auth/forbidden"

	// A 401 that survived a token refresh. Distinct from UNAUTHENTICATED
	// because the answers differ: one is "sign in", the other is "the sign-in
	// you have is broken".
	public const val REFRESH_FAILED: String = "core:auth/refresh-failed"

	public const val CODEC_UNSUPPORTED: String = "core:media/codec-unsupported"

	// An item with nothing to play, a player with nothing to play it on, and an
	// engine that refused what it was handed. Three codes because a consumer
	// answers each differently: fix the item, wire a backend, try another
	// rendition.
	public const val MISSING_URL: String = "core:media/missing-url"
	public const val BACKEND_MISSING: String = "core:player/backend-missing"
	public const val LOAD_FAILED: String = "core:media/load-failed"

	/** Every source of the offer was refused or failed; the context says why. */
	public const val NOTHING_LEFT: String = "core:media/nothing-left"

	/** A warning: a damaged place was jumped past. */
	public const val DECODE_SKIP: String = "core:media/decode-skip"

	/** A warning: the next item could not be fetched ahead. */
	public const val PRELOAD_FAILED: String = "core:media/preload-failed"

	// A dual-playback request against an engine that holds one track.
	public const val CROSSFADE_UNSUPPORTED: String = "core:player/crossfade-unsupported"

	// A port that needs the Android application context was asked before one was captured.
	public const val PLATFORM_CONTEXT_MISSING: String = "core:state/platform-context-missing"

	// A playlist that could not be fetched at all, as opposed to one the server
	// answered with a status.
	public const val PLAYLIST_FETCH_FAILED: String = "core:resource/playlist-fetch-failed"

	// A track operation with nothing loaded to attach it to.
	public const val NO_ACTIVE_ITEM: String = "core:media-tracks/no-active-item"
	public const val QUEUE_EMPTY: String = "core:state/queue-empty"

	// HDR content, an SDR screen, nothing able to convert, and a consumer who
	// chose not to show it wrong. Named in the video namespace rather than core's
	// because the web raises it from the video package, and one failure must not
	// wear two names across two platforms.
	//
	// Deliberately absent from [all], and it must stay absent. That set is measured
	// against the contract codes in core's own namespace, and this one is video's,
	// so vendoring a contract that carries it does not make it declarable here.
	// It travels as an error's detail instead.
	public const val HDR_UNPLAYABLE: String = "video:media/hdr-unplayable"

	// A playlist that did not arrive, and one that arrived unreadable. Two
	// codes because they need different answers: the first is worth retrying
	// and the second never will be.
	public const val PLAYLIST_FETCH_ERROR: String = "core:playlist/fetch-error"
	public const val PLAYLIST_PARSE_ERROR: String = "core:playlist/parse-error"

	// No source of the item plays on this device.
	public const val DECODE_FATAL_ALL: String = "core:media/decode-fatal-all"

	// What the conformance gate measures against the contract, and what a
	// consumer can ask to know whether a code came from core or from a plugin.
	public val all: Set<String> =
		setOf(
			DECODE_FATAL_ALL,
			DISPOSED,
			NOT_READY,
			ALREADY_SETUP,
			CLEANUP_FAILED,
			NETWORK_TIMEOUT,
			SERVER_ERROR,
			NOT_FOUND,
			REQUEST_TIMEOUT,
			GONE,
			RATE_LIMITED,
			CLIENT_ERROR,
			BAD_GATEWAY,
			SERVICE_UNAVAILABLE,
			GATEWAY_TIMEOUT,
			SERVER_ERROR_OTHER,
			OFFLINE,
			PARSE_FAILED,
			FRAGMENT_FAILED,
			NO_VIDEO_TRACK,
			NO_FACTORY_MATCH,
			UNAUTHENTICATED,
			FORBIDDEN,
			REFRESH_FAILED,
			CODEC_UNSUPPORTED,
			MISSING_URL,
			BACKEND_MISSING,
			LOAD_FAILED,
			NOTHING_LEFT,
			DECODE_SKIP,
			PRELOAD_FAILED,
			CROSSFADE_UNSUPPORTED,
			PLATFORM_CONTEXT_MISSING,
			PLAYLIST_FETCH_FAILED,
			NO_ACTIVE_ITEM,
			QUEUE_EMPTY,
			PLAYLIST_FETCH_ERROR,
			PLAYLIST_PARSE_ERROR,
			MEDIA_ABSENT,
			STREAM_SERVER_ERROR,
			INVALID_REQUEST,
			REQUEST_BUILD_FAILED,
			SOURCE_LATE,
		)
}
