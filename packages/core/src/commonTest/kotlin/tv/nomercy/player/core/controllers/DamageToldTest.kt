// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.device.Part
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.PlayerErrorEvent
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.Damage
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals

/** A damaged picture that plays on is told, and nothing stops or loads again. */
class DamageToldTest {
	@Test
	fun damageIsAWarningWithItsReasonAndPartAndPlaybackGoesOn() =
		runTest {
			val backend = FakeMediaBackend()
			val errors: MutableList<PlayerErrorEvent> = mutableListOf()
			val warnings: MutableList<PlayerErrorEvent> = mutableListOf()
			val player = ComposedPlayer(backend = backend, scope = backgroundScope)
			player.on(CoreEvents.Error) { errors += it }
			player.on(CoreEvents.Warning) { warnings += it }
			player.queue(listOf(TestItem("a")))
			player.setup()
			player.play()
			runCurrent()
			val loads: Int = backend.loadedOptions.size

			backend.fire(CanonicalBackendEvent.SOURCE_DAMAGED, Damage(2.0))
			runCurrent()

			val told: PlayerErrorEvent = warnings.single()
			assertEquals("core:media/decode-skip", told.code)
			assertEquals(ReasonCode.MEASURED_DECODE_ERROR, told.reason)
			assertEquals("video_decoder", told.context["part"])
			assertEquals(emptyList(), errors)
			assertEquals(loads, backend.loadedOptions.size)
		}

	@Test
	fun damagedSoundAndASkippedPieceAreToldAsWarnings() =
		runTest {
			val backend = FakeMediaBackend()
			val warnings: MutableList<PlayerErrorEvent> = mutableListOf()
			val player = ComposedPlayer(backend = backend, scope = backgroundScope)
			player.on(CoreEvents.Warning) { warnings += it }
			player.queue(listOf(TestItem("a")))
			player.setup()
			player.play()
			runCurrent()

			backend.fire(CanonicalBackendEvent.SOURCE_DAMAGED, Damage(2.0, Part.SOUND_DECODER))
			backend.fire(CanonicalBackendEvent.SOURCE_PIECE_LOST, Unit)
			runCurrent()

			assertEquals("one piece is gone, playback goes on", warnings.last().message)
			assertEquals(listOf("core:stream/media-absent"), listOf(warnings.last().code))
			assertEquals(listOf("core:media/decode-skip", "core:stream/media-absent"), warnings.map { it.code })
			assertEquals("sound_decoder", warnings.first().context["part"])
			assertEquals(ReasonCode.SOURCE_MISSING, warnings.last().reason)
		}
}
