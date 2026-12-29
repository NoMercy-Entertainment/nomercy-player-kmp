// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.cast

import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManagerListener

// The SDK's ten callbacks as the three the library acts on. A suspended session
// is left alone: the SDK connects it again by itself.
internal class CastSessionListener(
	private val joined: (CastSession) -> Unit,
	private val failed: (code: Int) -> Unit,
	private val ended: () -> Unit,
) : SessionManagerListener<CastSession> {
	override fun onSessionStarted(
		session: CastSession,
		sessionId: String,
	) = joined(session)

	override fun onSessionResumed(
		session: CastSession,
		wasSuspended: Boolean,
	) = joined(session)

	override fun onSessionStartFailed(
		session: CastSession,
		error: Int,
	) = failed(error)

	override fun onSessionResumeFailed(
		session: CastSession,
		error: Int,
	) = ended()

	override fun onSessionEnded(
		session: CastSession,
		error: Int,
	) = ended()

	override fun onSessionStarting(session: CastSession) = Unit

	override fun onSessionEnding(session: CastSession) = Unit

	override fun onSessionResuming(
		session: CastSession,
		sessionId: String,
	) = Unit

	override fun onSessionSuspended(
		session: CastSession,
		reason: Int,
	) = Unit
}
