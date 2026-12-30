// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.cast

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.video.cast.receiver.ReceiverCommand
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

@OptIn(ExperimentalCoroutinesApi::class)
class SessionClaimsTest {
	// line-start/connect-transfer-replayed
	@Test
	fun replayingTheSameTransferOnResyncOpensTheEpisodeOnlyOnce() =
		runTest {
			val room = Room(this)
			room.cast.join()
			room.sender.load(episode, 36.0)
			val transfer = room.cast.loads.single()
			val receiver = assertNotNull(room.cast.tvEvents)
			room.cast.join(contentId = episode.contentId)
			receiver.onLoad(transfer) { outcome -> room.cast.tvOutcomes += outcome }
			runCurrent()

			assertEquals(2, room.cast.tvOutcomes.size)
			assertEquals(
				listOf<ReceiverCommand>(ReceiverCommand.Launch(episode.contentId, autoplay = true, positionMs = 36_000)),
				room.playback.commands,
			)
		}
}
