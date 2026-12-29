// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.cast.receiver

import tv.nomercy.player.core.plugins.cast.GoogleCastLoad

/** The television side of Google Cast (Cast Connect on Android TV), as much of it as the transport needs. */
public interface GoogleCastTv {
	public fun start(events: GoogleCastTvEvents)

	public fun stop()

	/** What every sender sees: state, position and duration. */
	public fun publish(state: ReceiverStateEvent)

	/** The item played to its end; senders move their queue on this. */
	public fun finished()

	/** A message on the app's cast namespace. A null [senderId] reaches every sender. */
	public fun send(
		senderId: String?,
		json: String,
	)
}

/** What Google Cast asks of the television. */
public interface GoogleCastTvEvents {
	/** A sender asks to play. [done] gets the answer, which may follow after the app has signed in. */
	public fun onLoad(
		load: GoogleCastLoad,
		done: (ReceiverOutcome) -> Unit,
	)

	public fun onCommand(command: ReceiverCommand): ReceiverOutcome

	public fun onMessage(
		senderId: String,
		json: String,
	)

	/** The cast application was stopped. */
	public fun onStopped()
}
