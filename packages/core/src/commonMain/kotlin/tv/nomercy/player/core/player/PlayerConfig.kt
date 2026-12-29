// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.player

import kotlinx.coroutines.CoroutineScope
import tv.nomercy.player.core.device.SourceRequester
import tv.nomercy.player.core.device.VideoCodec
import tv.nomercy.player.core.events.PlayerEventBus
import tv.nomercy.player.core.media.PlayerMediaList
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.plugin.LifecycleRegistry
import tv.nomercy.player.core.plugin.PluginRegistryStore
import tv.nomercy.player.core.plugins.cast.CastConfig
import tv.nomercy.player.core.ports.CueParserRegistry
import tv.nomercy.player.core.ports.DEFAULT_START_BITRATE_LIMIT
import tv.nomercy.player.core.ports.HdrOnSdrFallback
import tv.nomercy.player.core.ports.LiveSyncOptions
import tv.nomercy.player.core.ports.PlayerStreamRegistry
import tv.nomercy.player.core.ports.RetryPolicy

// What to do about the screen blanking during playback.
public enum class WakeLockPolicy(
	override val token: String,
) : TokenEnum {
	AUTO("auto"),
	ALWAYS("always"),
	NEVER("never"),
	;

	public companion object {
		public fun fromToken(token: String): WakeLockPolicy = entries.byToken(token, "WakeLockPolicy")
	}
}

// What to do when the network drops mid-playback. The default keeps playing
// what is already buffered: pausing on a two-second dropout is worse than the
// dropout.
public enum class OfflinePolicy(
	override val token: String,
) : TokenEnum {
	PAUSE("pause"),
	CONTINUE_BUFFERED("continue-buffered"),
	IGNORE("ignore"),
	;

	public companion object {
		public fun fromToken(token: String): OfflinePolicy = entries.byToken(token, "OfflinePolicy")
	}
}

// The tunable half of the player's configuration — values a host sets and the
// player reads. Mirrors the tunable subset of the web BasePlayerConfig, default
// for default.
//
// The swappable ports (storage, platform, media backend, translator, realtime
// channel, strategies) are added to this same class by the adapter-ports plan.
// Keeping them out until then means every field here is a plain value, so a
// config can be built, compared and serialised without constructing anything.
public data class PlayerConfig(
	val baseUrl: String? = null,
	val baseImageUrl: String? = null,
	val language: String? = null,
	// Which subtitle and audio track to select when the engine's lists arrive.
	//
	// BCP-47 tags, matched exactly first and by prefix second, so "en" finds
	// "en-US" and "en-GB" finds "en". Null leaves the engine's own pick alone,
	// which is what a host that has no opinion wants — and is why these are not
	// defaulted to the UI language: a viewer watching a foreign-language film
	// with a Dutch interface has not thereby asked for Dutch audio.
	val defaultSubtitleLanguage: String? = null,
	val defaultAudioLanguage: String? = null,
	val defaultVolume: Int = 100,
	val metricsIntervalMs: Long = 10_000,
	val progressIntervalMs: Long = 5_000,
	val inactivityMs: Long = 4_000,
	val beforeEventTimeoutMs: Long = 10_000,
	val pluginInitTimeoutMs: Long = 30_000,
	val itemEndingSoonThreshold: Double = 10.0,
	val preloadLeadSeconds: Double = 10.0,
	val crossfadeLeadSeconds: Double = 3.0,
	val crossfadeTailSeconds: Double = 3.0,
	val crossfadeEnabled: Boolean = false,
	val pauseWhenHidden: Boolean = false,
	val controls: Boolean = false,
	val wakeLock: WakeLockPolicy = WakeLockPolicy.AUTO,
	val onOffline: OfflinePolicy = OfflinePolicy.CONTINUE_BUFFERED,
	// What to do when HDR content meets an SDR screen and the engine cannot
	// convert it. Play by default: a washed-out picture is a picture, and a
	// library that refused by default would turn a colour problem into a black
	// screen for consumers who never thought about dynamic range at all.
	val hdrOnSdr: HdrOnSdrFallback = HdrOnSdrFallback.Play,
	/** In bits per second. Before the line is measured, playback starts with a variant this small. */
	val startBitrateLimit: Int = DEFAULT_START_BITRATE_LIMIT,
	/** How a live stream stays near the live edge. Applies to live only. */
	val liveSync: LiveSyncOptions = LiveSyncOptions(),
	/**
	 * Which mutations announce themselves before they happen.
	 *
	 * Default is everything except [HOT_MUTATIONS], which is the reference's
	 * default and the reason the hot list exists: a position write fires per
	 * tick and guarding it would put a dispatch on the engine's own clock rate.
	 * A consumer that wants those too names them, or asks for
	 * [MutationGuards.All].
	 */
	val mutationGuards: MutationGuards = MutationGuards.Default,
	/** Asks the server for a source it can make now. Null: only the versions of an offer play. */
	val sourceRequester: SourceRequester? = null,
	/** The codecs to take first between equal pictures. The others follow: AV1, H.265, VP9, H.264. */
	val videoCodecOrder: List<VideoCodec> = emptyList(),
	/** After a change of the screen, the sound output or the heat: the least time between two such moves. */
	val deviceMoveIntervalMs: Long = 30_000,
	// The parts setup() puts in place of the built-in ones. Null keeps the built-in one.
	val eventBus: (() -> PlayerEventBus)? = null,
	/** Called once for the queue and once for the backlog. */
	val mediaList: (() -> PlayerMediaList<PlaylistItem>)? = null,
	val cueParserRegistry: (() -> CueParserRegistry)? = null,
	val streamRegistry: (() -> PlayerStreamRegistry)? = null,
	/** One per plugin, on the scope the player runs on. */
	val lifecycleRegistry: ((CoroutineScope) -> LifecycleRegistry)? = null,
	val pluginRegistry: (() -> PluginRegistryStore)? = null,
	/** For every request without its own retry. A 4xx is never retried. */
	val retryPolicy: RetryPolicy? = null,
	/** Cast settings, the web's `cast`: the receiver app and the app's sign-in data. */
	val cast: CastConfig? = null,
) {
	/** How long the player keeps at a fault before it ends with its reason. A copy() does not carry it. */
	public var recoveryLimits: RecoveryLimits = RecoveryLimits()
}

/** Web's `recoveryLimits`, with its names and defaults. Holds only the limits this player keeps. */
public class RecoveryLimits {
	/** A sign-in that ran out halfway is renewed for this long. */
	public var signInSeconds: Int = 40

	/** How far a damaged plain file is jumped past. Each next damage nearby jumps one step further. */
	public var damagedSkipSeconds: Int = 1

	/** So many jumps in one stretch, then the item ends with its reason. */
	public var damagedSkipsInARow: Int = 5

	/** So many pieces that are not there, one after the other, end the item. */
	public var missingPiecesInARow: Int = 3

	/** A source that is being made now is waited for this long, and a line that brings nothing. */
	public var noLineSeconds: Int = 140

	/** One request without an answer: the item ends after this long. */
	public var silentPieceSeconds: Int = 45

	/** A line that holds playback up this long and still brings bytes is told as too slow. */
	public var slowLineSeconds: Int = 5
}
