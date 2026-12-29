// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.plugins.cast

/**
 * The platform's Google Cast sender SDK, as much of it as [GoogleCastSession] needs.
 *
 * Android implements it over Play Services and an Apple app over the Google Cast
 * iOS SDK. It only passes calls through; every rule about late, double and lost
 * answers lives in the session, where a test can reach it.
 */
public interface GoogleCastFramework {
	/**
	 * Starts discovery and reports through [events]. With [androidReceiverCompatible]
	 * a television that has the app's own native receiver opens that one.
	 */
	public fun start(
		receiverApplicationId: String,
		androidReceiverCompatible: Boolean,
		events: GoogleCastEvents,
	)

	public fun stop()

	/** Opens the device picker. [credentials] ride along with the launch. */
	public fun pickDevice(credentials: CastCredentials?)

	/** [stopReceiver] false leaves the receiver app running. */
	public fun endSession(stopReceiver: Boolean)

	/** [done] gets null for a load that worked, or why it did not. */
	public fun load(
		load: GoogleCastLoad,
		done: (reason: String?) -> Unit,
	)

	/** [done] gets null for a command that worked, or why it did not. */
	public fun control(
		command: GoogleCastControl,
		done: (reason: String?) -> Unit,
	)

	/** [done] gets null for a message that was sent, or why it was not. */
	public fun send(
		namespace: String,
		json: String,
		done: (reason: String?) -> Unit,
	)
}

/** What the sender asks of the running media. */
public sealed interface GoogleCastControl {
	public data object Play : GoogleCastControl

	public data object Pause : GoogleCastControl

	public data object Stop : GoogleCastControl

	public data class Seek(
		val positionSeconds: Double,
	) : GoogleCastControl

	/** 0..1. */
	public data class Volume(
		val level: Double,
	) : GoogleCastControl

	public data class Muted(
		val muted: Boolean,
	) : GoogleCastControl

	/** EDIT_TRACKS_INFO: exactly these tracks play. */
	public data class ActiveTracks(
		val trackIds: List<Long>,
	) : GoogleCastControl

	/** SET_PLAYBACK_RATE. */
	public data class PlaybackRate(
		val rate: Double,
	) : GoogleCastControl
}

/** What the SDK reports about the receiver's own settings. */
public interface GoogleCastSettingsEvents {
	/** The receiver's tracks, speed and volume; told with every status. */
	public fun onSettings(settings: CastReceiverSettings) {}
}

/** What the SDK reports. */
public interface GoogleCastEvents : GoogleCastSettingsEvents {
	public fun onAvailability(available: Boolean)

	/** A session started or was found again. [contentId] is what it already plays. */
	public fun onSession(
		deviceName: String?,
		contentId: String?,
	)

	/** A session is being started; without an answer the sender gives it up. */
	public fun onSessionStarting()

	public fun onSessionFailed(reason: String)

	/** [reason] is null when the session was closed on purpose. */
	public fun onSessionEnded(reason: String?)

	/** The SDK cannot run on this device. */
	public fun onUnsupported(reason: String)

	/** [finished] is the item having played to its end. */
	public fun onStatus(
		positionSeconds: Double,
		durationSeconds: Double?,
		state: CastPlaybackState,
	)

	public fun onMessage(
		namespace: String,
		json: String,
	)

	/** What the receiver plays, told with its status; a title opened on the television shows up here. */
	public fun onMediaChanged(contentId: String) {}
}
