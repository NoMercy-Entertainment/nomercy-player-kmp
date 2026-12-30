// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.controllers.InMemoryStorage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopAudioRoutingTest {
	private val id = "wasapi/virtual"
	private val values =
		mapOf(
			"audio-device-list/count" to "2",
			"audio-device-list/0/name" to "auto",
			"audio-device-list/1/name" to id,
			"audio-device-list/1/description" to "Virtual cable",
		)

	@Test
	fun beforePlaybackTheSystemCanListDevicesButCannotSwitchAnEngine() =
		runTest {
			val library = FakeLibMpv(values)
			val router = DesktopOutputProbe { library.library }
			assertEquals(listOf("auto", id), router.outputs().map { it.id })
			assertNull(router.current())
			assertEquals(AudioOutputResult.NO_ENGINE, router.choose(id))
			assertEquals(emptyList(), library.valuesOf("audio-device"))
			assertEquals(emptyList(), library.callsAfterDestroy)
		}

	@Test
	fun anIdleEngineDoesNotClaimThatItsPreferenceIsPlaying() =
		runTest {
			val properties = values.toMutableMap()
			val router = DesktopAudioRouter(properties::get) { name, value -> properties.put(name, value) == null }
			assertTrue(router.select(id))
			assertTrue(router.outputs().last().isChosen)
			assertNull(router.current())
			properties["current-ao"] = "wasapi"
			assertEquals(id, router.current()?.id)
		}

	@Test
	fun aRejectedStandbyRestoresThePreviousRoute() =
		runTest {
			val sent = mutableListOf<String>()
			val first = DesktopAudioRouter(values::get) { _, value -> sent.add(value) }
			val other = DesktopAudioRouter(values::get) { _, _ -> false }
			val router = PairedAudioRouter({ first }, { other })
			assertEquals(AudioOutputResult.NOT_ALLOWED, router.choose(id))
			assertEquals(listOf(id, "auto"), sent)
		}

	@Test
	fun thePlayerRoutesTheNextItemRepeatFadeAndReplacement() =
		runTest {
			val library = FakeLibMpv(values + ("current-ao" to "wasapi"))
			val backend = MpvAudioBackend { MpvVideoBackend(library.library, witness = null) }
			val player =
				ComposedPlayer(
					backend = backend,
					platform = defaultPlatform(),
					scope = backgroundScope,
					storage = InMemoryStorage(),
				)
			try {
				assertTrue(player.audioOutput(id))
				assertEquals(
					id,
					player
						.platform()
						.audioOutput
						?.current()
						?.id,
				)
				backend.load("first.mp3", LoadOptions())
				backend.load("first.mp3", LoadOptions())
				backend.loadSecondary("second.mp3")
				assertEquals(listOf(id, id), library.lastValuePerHandle("audio-device").values.toList())
				backend.crossfade(0, CrossfadeCurve.LINEAR)
				assertEquals(id, player.audioOutput()?.id)
				backend.disposeSecondary()
				backend.loadSecondary("third.mp3")
				assertEquals(List(3) { id }, library.lastValuePerHandle("audio-device").values.toList())
			} finally {
				player.dispose()
				backend.release()
			}
		}

	@Test
	fun aVirtualOutputReachesBothEnginesAndTheirReplacements() =
		runTest {
			val sent = mutableListOf<String>()

			fun engine() = DesktopAudioRouter(values::get) { name, value -> sent.add("$name=$value") }
			val first = engine()
			var other: AudioOutputRouter? = null
			val router = PairedAudioRouter({ first }, { other })
			assertEquals("Virtual cable", router.outputs().last().name)
			assertTrue(router.select(id))
			other = engine()
			router.prepareSecondary()
			assertEquals(List(2) { "audio-device=$id" }, sent)
			assertTrue(router.select("auto"))
			assertEquals(List(2) { "audio-device=auto" }, sent.takeLast(2))
		}
}
