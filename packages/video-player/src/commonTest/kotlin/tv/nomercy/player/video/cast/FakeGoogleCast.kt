// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.cast

import tv.nomercy.player.core.plugins.cast.CastCredentials
import tv.nomercy.player.core.plugins.cast.CastPlaybackState
import tv.nomercy.player.core.plugins.cast.CastReceiverSettings
import tv.nomercy.player.core.plugins.cast.GoogleCastControl
import tv.nomercy.player.core.plugins.cast.GoogleCastEvents
import tv.nomercy.player.core.plugins.cast.GoogleCastFramework
import tv.nomercy.player.core.plugins.cast.GoogleCastLoad
import tv.nomercy.player.video.cast.receiver.GoogleCastTv
import tv.nomercy.player.video.cast.receiver.GoogleCastTvEvents
import tv.nomercy.player.video.cast.receiver.ReceiverCommand
import tv.nomercy.player.video.cast.receiver.ReceiverOutcome
import tv.nomercy.player.video.cast.receiver.ReceiverStateEvent

/** How the fake answers a load. */
enum class LoadAnswer {
	/** The receiver's own answer, at once. */
	NOW,

	/** Held until [FakeGoogleCast.answerHeldLoads]. */
	LATE,
	TWICE,
	ERROR,
	NEVER,
}

/**
 * Google Cast with both ends in one process: [sender] is what a phone's SDK is to
 * the library, [tv] what Cast Connect is. What one side sends the other receives.
 */
class FakeGoogleCast {
	var loadAnswer: LoadAnswer = LoadAnswer.NOW
	var deviceName: String = "Living room"

	/** The SDK's reason for refusing the next commands and messages. */
	var refusal: String? = null
	var senderEvents: GoogleCastEvents? = null
	var tvEvents: GoogleCastTvEvents? = null

	var receiverApplicationId: String? = null
	var androidReceiverCompatible: Boolean = false
	val launchCredentials: MutableList<CastCredentials?> = mutableListOf()
	val loads: MutableList<GoogleCastLoad> = mutableListOf()
	val controls: MutableList<GoogleCastControl> = mutableListOf()
	val senderSent: MutableList<Pair<String, String>> = mutableListOf()
	val tvSent: MutableList<String> = mutableListOf()
	val published: MutableList<ReceiverStateEvent> = mutableListOf()
	val tvOutcomes: MutableList<ReceiverOutcome> = mutableListOf()

	private val heldLoads: MutableList<() -> Unit> = mutableListOf()

	fun answerHeldLoads(newestFirst: Boolean = false) {
		val held: List<() -> Unit> = if (newestFirst) heldLoads.reversed() else heldLoads.toList()
		heldLoads.clear()
		held.forEach { it() }
	}

	/** A session the SDK found running, or one the viewer just picked. */
	fun join(contentId: String? = null) {
		senderEvents?.onSession(deviceName, contentId)
	}

	private fun deliver(
		load: GoogleCastLoad,
		done: (String?) -> Unit,
	) {
		val television: GoogleCastTvEvents = tvEvents ?: return done(null)
		television.onLoad(load) { outcome ->
			tvOutcomes += outcome
			done((outcome as? ReceiverOutcome.Refused)?.reason)
		}
	}

	val sender: GoogleCastFramework =
		object : GoogleCastFramework {
			override fun start(
				receiverApplicationId: String,
				androidReceiverCompatible: Boolean,
				events: GoogleCastEvents,
			) {
				this@FakeGoogleCast.receiverApplicationId = receiverApplicationId
				this@FakeGoogleCast.androidReceiverCompatible = androidReceiverCompatible
				senderEvents = events
			}

			override fun stop() {
				senderEvents = null
			}

			override fun pickDevice(credentials: CastCredentials?) {
				launchCredentials += credentials
			}

			override fun endSession(stopReceiver: Boolean) {
				if (stopReceiver) tvEvents?.onStopped()
				senderEvents?.onSessionEnded(null)
			}

			override fun load(
				load: GoogleCastLoad,
				done: (reason: String?) -> Unit,
			) {
				loads += load
				when (loadAnswer) {
					LoadAnswer.NOW -> deliver(load, done)
					// The television has the load at once; only its answer is late or doubled.
					LoadAnswer.LATE -> deliver(load) { reason -> heldLoads += { done(reason) } }
					LoadAnswer.TWICE -> deliver(load) { reason -> repeat(2) { done(reason) } }
					LoadAnswer.ERROR -> done("load failed")
					LoadAnswer.NEVER -> Unit
				}
			}

			override fun control(
				command: GoogleCastControl,
				done: (reason: String?) -> Unit,
			) {
				controls += command
				if (refusal == null) command.toReceiverCommand()?.let { tvEvents?.onCommand(it) }
				done(refusal)
			}

			override fun send(
				namespace: String,
				json: String,
				done: (reason: String?) -> Unit,
			) {
				senderSent += namespace to json
				if (refusal == null) tvEvents?.onMessage("sender-1", json)
				done(refusal)
			}
		}

	val tv: GoogleCastTv =
		object : GoogleCastTv {
			override fun start(events: GoogleCastTvEvents) {
				tvEvents = events
			}

			override fun stop() {
				tvEvents = null
			}

			override fun publish(state: ReceiverStateEvent) {
				published += state
				senderEvents?.onSettings(
					CastReceiverSettings(
						playbackRate = state.playbackRate,
						tracks = state.tracks,
						activeTrackIds = state.activeTrackIds,
					),
				)
				senderEvents?.onStatus(state.positionMs / 1000.0, state.durationMs / 1000.0, state.castState())
			}

			override fun finished() {
				senderEvents?.onStatus(0.0, null, CastPlaybackState.ENDED)
			}

			override fun send(
				senderId: String?,
				json: String,
			) {
				tvSent += json
				senderEvents?.onMessage(NAMESPACE, json)
			}
		}

	private fun GoogleCastControl.toReceiverCommand(): ReceiverCommand? =
		when (this) {
			is GoogleCastControl.ActiveTracks -> ReceiverCommand.SetActiveTracks(trackIds)
			is GoogleCastControl.PlaybackRate -> ReceiverCommand.SetPlaybackRate(rate)
			GoogleCastControl.Play -> ReceiverCommand.Play
			GoogleCastControl.Pause -> ReceiverCommand.Pause
			GoogleCastControl.Stop -> ReceiverCommand.Stop
			is GoogleCastControl.Seek -> ReceiverCommand.Seek((positionSeconds * 1000).toLong())
			is GoogleCastControl.Volume -> ReceiverCommand.SetVolume(level = level)
			is GoogleCastControl.Muted -> ReceiverCommand.SetVolume(muted = muted)
		}

	private fun ReceiverStateEvent.castState(): CastPlaybackState =
		when (playbackState) {
			"playing" -> CastPlaybackState.PLAYING
			"buffering" -> CastPlaybackState.BUFFERING
			else -> CastPlaybackState.PAUSED
		}

	companion object {
		const val NAMESPACE: String = "urn:x-cast:entertainment.nomercy.player"
	}
}
