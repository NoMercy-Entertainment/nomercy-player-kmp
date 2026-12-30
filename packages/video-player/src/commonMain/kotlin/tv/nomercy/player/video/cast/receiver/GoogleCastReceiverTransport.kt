// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.cast.receiver

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import tv.nomercy.player.core.plugins.cast.CAST_ANSWER_MS
import tv.nomercy.player.core.plugins.cast.CastCredentials
import tv.nomercy.player.core.plugins.cast.GoogleCastLoad
import tv.nomercy.player.core.plugins.cast.castCredentialsRequest
import tv.nomercy.player.core.plugins.cast.castErrorMessage
import tv.nomercy.player.core.plugins.cast.parseCastCredentials

/**
 * The app's side of a cast's sign-in: take the data, switch server or user when it
 * has to, and answer whether playing may start.
 */
public fun interface CastSignIn {
	public suspend fun signIn(
		credentials: CastCredentials,
		load: GoogleCastLoad?,
	): Boolean
}

/**
 * Google Cast as a [ReceiverTransport]: a web page or a phone casts to the
 * television through Cast Connect.
 *
 * Google Cast has no owner among its senders, so all of them are one sender here,
 * [SENDER_ID]. A sender that leaves does not end the session: the television plays
 * on and the sender can come back to it.
 */
public class GoogleCastReceiverTransport(
	private val tv: GoogleCastTv,
	private val scope: CoroutineScope,
	private val signIn: CastSignIn? = null,
) : ReceiverTransport {
	private var commandHandler: ((String, ReceiverCommand) -> ReceiverOutcome)? = null
	private var disconnectHandler: ((String) -> Unit)? = null
	private var pendingLoad: Job? = null
	private var acceptedLaunch: ReceiverCommand.Launch? = null
	private var waiting: ((ReceiverOutcome) -> Unit)? = null

	private val events: GoogleCastTvEvents =
		object : GoogleCastTvEvents {
			override fun onLoad(
				load: GoogleCastLoad,
				done: (ReceiverOutcome) -> Unit,
			) {
				// A newer load replaces one that still waits for its sign-in.
				dropPendingLoad()
				waiting = done
				pendingLoad =
					scope.launch {
						val outcome: ReceiverOutcome = play(load)
						waiting = null
						done(outcome)
					}
			}

			override fun onCommand(command: ReceiverCommand): ReceiverOutcome {
				val outcome = run(command)
				if (outcome == ReceiverOutcome.Accepted && command in ITEM_CHANGES) acceptedLaunch = null
				return outcome
			}

			override fun onMessage(
				senderId: String,
				json: String,
			) {
				val credentials: CastCredentials = parseCastCredentials(json) ?: return
				scope.launch { signedIn(credentials, load = null) }
			}

			override fun onStopped() {
				acceptedLaunch = null
				dropPendingLoad()
				disconnectHandler?.invoke(SENDER_ID)
			}
		}

	override fun start(commandHandler: (senderId: String, command: ReceiverCommand) -> ReceiverOutcome) {
		this.commandHandler = commandHandler
		tv.start(events)
	}

	override fun stop() {
		acceptedLaunch = null
		dropPendingLoad()
		commandHandler = null
		tv.stop()
	}

	override fun onDisconnect(handler: (senderId: String) -> Unit) {
		disconnectHandler = handler
	}

	override fun broadcast(event: ReceiverStateEvent) {
		tv.publish(event)
	}

	/** The item played to its end. */
	public fun finished() {
		acceptedLaunch = null
		tv.finished()
	}

	/** Tells every sender that loading or playing failed. */
	public fun reportError(
		reason: String,
		code: Int? = null,
	) {
		tv.send(null, castErrorMessage(reason, code))
	}

	/** Asks the senders for new sign-in data, for when the app's server refuses the one it has. */
	public fun requestCredentials() {
		tv.send(null, castCredentialsRequest())
	}

	// The sender of a load that is given up still gets its answer.
	private fun dropPendingLoad() {
		pendingLoad?.cancel()
		pendingLoad = null
		waiting?.invoke(ReceiverOutcome.Refused(ReceiverRefusal.REPLACED))
		waiting = null
	}

	private suspend fun play(load: GoogleCastLoad): ReceiverOutcome {
		val credentials: CastCredentials? = load.credentials
		if (credentials != null && !signedIn(credentials, load)) return refused(ReceiverRefusal.SIGN_IN_FAILED)

		val launch = load.toLaunch().copy(queue = load.queue.map { it.toLaunch() }, queueIndex = load.queueIndex)
		if (launch == acceptedLaunch) return ReceiverOutcome.Accepted
		val outcome = run(launch)
		if (outcome == ReceiverOutcome.Accepted) acceptedLaunch = launch
		if (outcome is ReceiverOutcome.Refused) reportError(outcome.reason)
		return outcome
	}

	private fun GoogleCastLoad.toLaunch(): ReceiverCommand.Launch {
		val sidecars: LoadSidecars = sidecars()
		return ReceiverCommand.Launch(
			url = contentId,
			autoplay = autoplay,
			positionMs = (positionSeconds * MS_PER_SECOND).toLong(),
			title = title,
			subtitles = sidecars.subtitles,
			subtitle = sidecars.chosen,
		)
	}

	// An app that takes no sign-in data plays what it is given.
	private suspend fun signedIn(
		credentials: CastCredentials,
		load: GoogleCastLoad?,
	): Boolean {
		val handler: CastSignIn = signIn ?: return true
		return withTimeoutOrNull(CAST_ANSWER_MS) { handler.signIn(credentials, load) } ?: false
	}

	private fun refused(reason: String): ReceiverOutcome {
		reportError(reason)
		return ReceiverOutcome.Refused(reason)
	}

	private fun run(command: ReceiverCommand): ReceiverOutcome =
		commandHandler?.invoke(SENDER_ID, command) ?: ReceiverOutcome.Refused(ReceiverRefusal.NOTHING_LOADED)

	public companion object {
		public const val SENDER_ID: String = "google-cast"

		private const val MS_PER_SECOND: Double = 1000.0
		private val ITEM_CHANGES = setOf(ReceiverCommand.Stop, ReceiverCommand.Next, ReceiverCommand.Previous)
	}
}
