// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.plugins.cast

import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.plugin.LifecycleRegistry
import tv.nomercy.player.core.plugin.fakes.FakePluginHost
import tv.nomercy.player.core.plugin.fakes.RecordingLogger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class CastSenderLogTest {
	@Test
	fun aRefusedCommandIsLoggedOnceAndWithoutTheToken() =
		runTest {
			val receiver = FakeSession()
			val refusing: CastSession =
				object : CastSession by receiver {
					override suspend fun play() = error("refused https://media.example.test/a.mp4?token=made-up")
				}
			val lines: MutableList<String> = mutableListOf()
			val options = CastSenderOptions()
			val sender = CastSenderPlugin(RecordingTransport(), RecordingVolume(), refusing, options)
			sender.initialize(
				FakePluginHost(rootLogger = RecordingLogger("[t]", lines)),
				options,
				LifecycleRegistry(backgroundScope),
			)
			sender.use()
			receiver.report(CastSenderEvents.Connected("Living room"))

			sender.play()

			val told: List<String> = lines.filter { "cast command failed" in it }
			assertEquals(1, told.size, "$lines")
			assertFalse("made-up" in told.single(), told.single())
		}
}
