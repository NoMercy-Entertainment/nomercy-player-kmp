// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

// Generated from the player contract (nomercy-player-conformance, contract/source).
// Do not edit: change the source and run `yarn generate:code`.

package tv.nomercy.player.core.errors

/** The failures of the player itself. The same strings as the web player. */
public object CoreErrorCodes {
	/** The player was disposed and then used. */
	public const val DISPOSED: String = "core:player/disposed"

	/** The player was used before `setup()`. */
	public const val NOT_READY: String = "core:player/not-ready"

	/** `setup()` ran twice. */
	public const val ALREADY_SETUP: String = "core:lifecycle/already-setup"

	/** A step of the cleanup threw. */
	public const val CLEANUP_FAILED: String = "core:lifecycle/cleanup-failed"

	/** A request got no answer in time. */
	public const val NETWORK_TIMEOUT: String = "core:network/timeout"

	/** The server answered that it failed. */
	public const val SERVER_ERROR: String = "core:network/server-error"

	/** The server failed on the media the engine asked for. */
	public const val STREAM_SERVER_ERROR: String = "core:stream/server-error"

	/** An app hook threw while it made the address of a request. */
	public const val INVALID_REQUEST: String = "core:network/invalid-request"

	/** An app hook threw while it signed a request. */
	public const val REQUEST_BUILD_FAILED: String = "core:auth/request-build-failed"

	/** A source that was asked for came too late for its place. */
	public const val SOURCE_LATE: String = "core:player/source-late"

	/** A piece of the stream could not be fetched. */
	public const val FRAGMENT_FAILED: String = "core:stream/fragment-failed"

	/** The manifest promised a picture and the engine plays none. */
	public const val NO_VIDEO_TRACK: String = "core:stream/no-video-track"

	/** No stream factory takes this address. */
	public const val NO_FACTORY_MATCH: String = "core:stream/no-factory-match"

	/** The server says the media of this item is not there. */
	public const val MEDIA_ABSENT: String = "core:stream/media-absent"

	/** The server answered 404. */
	public const val NOT_FOUND: String = "core:network/not-found"

	/** The server answered 408. */
	public const val REQUEST_TIMEOUT: String = "core:network/request-timeout"

	/** The server answered 410. Asking again never helps. */
	public const val GONE: String = "core:network/gone"

	/** The server answered 429. */
	public const val RATE_LIMITED: String = "core:network/rate-limited"

	/** The server answered with another 4xx status. */
	public const val CLIENT_ERROR: String = "core:network/client-error"

	/** The server answered 502. */
	public const val BAD_GATEWAY: String = "core:network/bad-gateway"

	/** The server answered 503. */
	public const val SERVICE_UNAVAILABLE: String = "core:network/service-unavailable"

	/** The server answered 504. */
	public const val GATEWAY_TIMEOUT: String = "core:network/gateway-timeout"

	/** The server answered with another 5xx status. */
	public const val SERVER_ERROR_OTHER: String = "core:network/server-error-other"

	/** The request got no answer at all. */
	public const val OFFLINE: String = "core:network/offline"

	/** The answer could not be read. */
	public const val PARSE_FAILED: String = "core:network/parse-failed"

	/** The viewer is not signed in. */
	public const val UNAUTHENTICATED: String = "core:auth/unauthenticated"

	/** The viewer may not see this. */
	public const val FORBIDDEN: String = "core:auth/forbidden"

	/** The sign-in stayed refused after a renewal. */
	public const val REFRESH_FAILED: String = "core:auth/refresh-failed"

	/** No rendition has a codec that plays here. */
	public const val CODEC_UNSUPPORTED: String = "core:media/codec-unsupported"

	/** The item has nothing to play. */
	public const val MISSING_URL: String = "core:media/missing-url"

	/** The player has no engine to play with. */
	public const val BACKEND_MISSING: String = "core:player/backend-missing"

	/** The engine refused what it was given. */
	public const val LOAD_FAILED: String = "core:media/load-failed"

	/** Every source of the offer was refused or failed. */
	public const val NOTHING_LEFT: String = "core:media/nothing-left"

	/** A warning: the player jumped past a damaged place. */
	public const val DECODE_SKIP: String = "core:media/decode-skip"

	/** A warning: the next item could not be fetched ahead. */
	public const val PRELOAD_FAILED: String = "core:media/preload-failed"

	/** Two tracks at once were asked of an engine that holds one. */
	public const val CROSSFADE_UNSUPPORTED: String = "core:player/crossfade-unsupported"

	/** Android: the application context was needed before it was given. */
	public const val PLATFORM_CONTEXT_MISSING: String = "core:state/platform-context-missing"

	/** A playlist could not be fetched at all. */
	public const val PLAYLIST_FETCH_FAILED: String = "core:resource/playlist-fetch-failed"

	/** A track was changed with nothing loaded. */
	public const val NO_ACTIVE_ITEM: String = "core:media-tracks/no-active-item"

	/** The queue has no item for this step. */
	public const val QUEUE_EMPTY: String = "core:state/queue-empty"

	/** HDR content, an SDR screen and no way to convert it. */
	public const val HDR_UNPLAYABLE: String = "video:media/hdr-unplayable"

	/** A playlist did not arrive. Asking again can help. */
	public const val PLAYLIST_FETCH_ERROR: String = "core:playlist/fetch-error"

	/** A playlist arrived and cannot be read. */
	public const val PLAYLIST_PARSE_ERROR: String = "core:playlist/parse-error"

	/** No source of the item plays on this device. */
	public const val DECODE_FATAL_ALL: String = "core:media/decode-fatal-all"

	/** Every code of this object. */
	public val all: Set<String> =
		setOf(
			DISPOSED,
			NOT_READY,
			ALREADY_SETUP,
			CLEANUP_FAILED,
			NETWORK_TIMEOUT,
			SERVER_ERROR,
			STREAM_SERVER_ERROR,
			INVALID_REQUEST,
			REQUEST_BUILD_FAILED,
			SOURCE_LATE,
			FRAGMENT_FAILED,
			NO_VIDEO_TRACK,
			NO_FACTORY_MATCH,
			MEDIA_ABSENT,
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
			DECODE_FATAL_ALL,
		)
}
