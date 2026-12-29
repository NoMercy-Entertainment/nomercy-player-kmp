// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.chrome

// Where the web player has words for a failure, these are its words.
private const val SERVER = "The server is having issues. Try again in a moment."
private const val NOT_FOUND = "That content could not be found."
private const val NO_LICENSE = "Could not get a license for this content."
private const val NO_PROTECTION = "Your device does not support the required protection system."
private const val NO_SOURCE = "No playable source is available for this content."
private const val TIMED_OUT = "The connection timed out."
private const val NOTHING_TO_PLAY = "There is nothing to play."
private const val NOT_SET_UP = "The app did not set up the player."
private const val NOT_PLACED = "The player could not be placed on the page."
private const val NO_PLAYLIST = "The playlist could not be loaded."
private const val NO_SOUND_CHOICE = "The sound output cannot be chosen on this device."
private const val CAST_SILENT = "The cast device did not answer in time."
private const val SCROBBLE_REFUSED = "The listening service refused the update."
private const val TEST_FAILED = "A player test failed."

/** The words for each code of the contract. A test fails for a code that is missing here. */
internal val CODE_WORDS: Map<String, String> =
	mapOf(
		"core:auth/unauthenticated" to "Sign in again to refresh your session.",
		"core:auth/forbidden" to "Your account doesn't have access to this content.",
		"core:auth/refresh-failed" to "Could not refresh your session. Please sign in again.",
		"core:auth/request-build-failed" to "The request could not be signed.",
		"core:network/offline" to "No internet connection.",
		"core:network/timeout" to TIMED_OUT,
		"core:network/request-timeout" to TIMED_OUT,
		"core:network/stalled" to "The connection stopped sending data.",
		"core:network/slow-line" to "Your connection is too slow for this video.",
		"core:network/aborted" to "The request was stopped before the server answered.",
		"core:network/invalid-request" to "The request to the server could not be made.",
		"core:network/client-error" to "The server refused the request.",
		"core:network/parse-failed" to "The answer from the server could not be read.",
		"core:network/not-found" to NOT_FOUND,
		"core:network/gone" to NOT_FOUND,
		"core:network/rate-limited" to "Too many requests. Please slow down.",
		"core:network/server-error" to SERVER,
		"core:network/server-error-other" to SERVER,
		"core:network/bad-gateway" to SERVER,
		"core:network/service-unavailable" to SERVER,
		"core:network/gateway-timeout" to SERVER,
		"core:stream/server-error" to SERVER,
		"core:stream/fragment-failed" to "A piece of the video could not be fetched.",
		"core:stream/no-video-track" to "The picture of this video cannot be played.",
		"core:stream/no-factory-match" to "The player cannot play this kind of address.",
		"core:stream/playlist" to "The stream could not be loaded.",
		"core:stream/hls-attach-failed" to "The stream could not be started.",
		"core:media/codec-unsupported" to "This format is not supported on this device.",
		"core:media/hls-unsupported" to "This device cannot play this kind of stream.",
		"core:media/missing-url" to "This item has nothing to play.",
		"core:media/load-failed" to "The video source could not be loaded.",
		"core:media/nothing-left" to NO_SOURCE,
		"core:media/decode-fatal-all" to NO_SOURCE,
		"core:media/decode-skip" to "A damaged part of the video was skipped.",
		"core:media/preload-failed" to "The next item could not be loaded ahead.",
		"core:media/empty-playlist" to NOTHING_TO_PLAY,
		"core:media/no-key" to "This video is encrypted and there is no key for it.",
		"core:media/stalled" to "This video stopped and did not start again.",
		"core:media-tracks/no-active-item" to NOTHING_TO_PLAY,
		"core:state/queue-empty" to NOTHING_TO_PLAY,
		"core:state/platform-context-missing" to NOT_SET_UP,
		"core:state/vite-plugin-not-configured" to NOT_SET_UP,
		"core:resource/playlist-fetch-failed" to NO_PLAYLIST,
		"core:playlist/fetch-error" to NO_PLAYLIST,
		"core:playlist/parse-error" to "The playlist could not be read.",
		"core:drm/unsupported-scheme" to NO_PROTECTION,
		"core:drm/key-request-failed" to "Could not get the key for this content.",
		"core:drm/license-request-failed" to NO_LICENSE,
		"core:drm/license-refused" to NO_LICENSE,
		"core:drm/license-empty" to NO_LICENSE,
		"core:drm/license-url-missing" to "This content is protected and has no license address.",
		"core:drm/output-not-protected" to
			"Your display does not meet the protection requirements for this content.",
		"core:player/disposed" to "The player was closed.",
		"core:player/not-ready" to "The player is not ready yet.",
		"core:player/source-late" to "The video arrived too late to be played.",
		"core:player/backend-missing" to "The player has no engine to play this video with.",
		"core:player/crossfade-unsupported" to "This device cannot play two tracks at once.",
		"core:player/element-missing" to NOT_PLACED,
		"core:player/element-not-div" to NOT_PLACED,
		"core:player/invalid-id-type" to NOT_PLACED,
		"core:player/no-element" to NOT_PLACED,
		"core:player/not-found" to "This player does not exist.",
		"core:lifecycle/already-setup" to "The player was started twice.",
		"core:lifecycle/cleanup-failed" to "The player did not close cleanly.",
		"core:lifecycle/use-plugin-after-dispose" to "A part of the player was used after it was closed.",
		"core:plugin/missing-dep" to "A part of the player needs another part that is not there.",
		"core:plugin/duplicate-id" to "Two parts of the player have the same name.",
		"core:plugin/version-mismatch" to "A part of the player needs another version of a part.",
		"core:plugin/incompatible-core-version" to "A part of the player does not fit this player version.",
		"core:plugin/dispose-failed" to "A part of the player did not close cleanly.",
		"core:plugin/has-dependents" to "A part of the player is still needed by another part.",
		"core:plugin/init-timeout" to "A part of the player did not start in time.",
		"core:plugin/state-uninitialized" to "A part of the player was used before it was ready.",
		"core:policy/airplayUnavailable" to "AirPlay is not available.",
		"core:policy/audioContextUnsupported" to "Advanced audio is not available on this device.",
		"core:policy/audioOutputPickerUnsupported" to NO_SOUND_CHOICE,
		"core:policy/setSinkIdUnsupported" to NO_SOUND_CHOICE,
		"core:policy/canvas2dUnsupported" to "Drawing is not available on this device.",
		"core:policy/captureStreamUnsupported" to "Stream capture is not available on this device.",
		"core:policy/castLoadFailed" to "The cast device refused the video.",
		"core:policy/castLoadTimeout" to CAST_SILENT,
		"core:policy/castStartTimeout" to CAST_SILENT,
		"core:policy/castScriptLoadFailed" to "Casting could not be loaded.",
		"core:policy/castUnavailable" to "Casting is not available.",
		"core:policy/emeUnsupported" to NO_PROTECTION,
		"core:policy/fullscreenUnsupported" to "Full screen is not available.",
		"core:policy/indexedDBUnsupported" to "Storage is not available on this device.",
		"core:policy/pausedWhileHidden" to "Playback paused because the player was hidden.",
		"core:policy/pipUnsupported" to "Picture-in-picture is not available.",
		"core:policy/remotePlaybackUnavailable" to "Playback on another device is not available.",
		"core:policy/transferTargetUnknown" to "The player does not know that device.",
		"core:policy/wakeLockUnsupported" to "The screen cannot be kept awake.",
		"core:test/getplugin-returned-undefined" to TEST_FAILED,
		"core:test/listener-leak" to TEST_FAILED,
		"core:test/player-missing-addplugin" to TEST_FAILED,
		"core:test/vitest-globals-missing" to TEST_FAILED,
		"video:media/hdr-unplayable" to "This screen cannot show this HDR video.",
		"video:subtitles/too-large" to "The subtitle file is too large to read.",
		"video:subtitles/windows-failed" to "The subtitles could not be read.",
		"libass:engine/crashed" to "The subtitle engine stopped working.",
		"libass:engine/out-of-memory" to "There is not enough memory for these subtitles.",
		"canvas:render/renderer-failed" to "The picture overlay could not be drawn.",
		"plugin:canvas/not-mounted" to "The drawing surface is not on the page.",
		"visualization:render/failed" to "The visualizer could not be drawn.",
		"equalizer:band/unknown-frequency" to "The equalizer has no band at this frequency.",
		"plugin:lyrics/fetch-failed" to "The lyrics could not be loaded.",
		"plugin:lyrics/no-parser" to "The lyrics have a format the player cannot read.",
		"plugin:scrobble/now-playing-failed" to SCROBBLE_REFUSED,
		"plugin:scrobble/scrobble-failed" to SCROBBLE_REFUSED,
		"plugin:twitch/clip-unavailable" to "Twitch has no clip for this link.",
		"plugin:twitch/stream-unavailable" to "Twitch has no stream for this link.",
		"plugin:twitch/title-unavailable" to "The title could not be looked up.",
		"cast:discovery/failed" to "Casting cannot start on this device.",
		"cast:receiver/unsupported" to "This app cannot cast.",
		"cast:receiver/launch-failed" to "The cast app did not start.",
		"cast:receiver/launch-timeout" to "The cast app did not start in time.",
		"cast:receiver/no-ack" to "The cast device did not answer.",
		"cast:command/refused" to "The cast device refused the request.",
		"cast:session/lost" to "The connection to the cast device was lost.",
		"cast:message/unreadable" to "A message from the cast device could not be read.",
	)
