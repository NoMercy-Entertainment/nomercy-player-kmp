// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.music

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.CrossfadeCurve
import tv.nomercy.player.core.ports.TransitionBackend
import kotlin.test.Test
import kotlin.test.assertEquals

/** A fade that stays open, with the loudness of the incoming track under the test's hand. */
private class FadingBackend :
	SilentBackend(),
	TransitionBackend {
	val gate: CompletableDeferred<Unit> = CompletableDeferred()
	var incoming: Float = 0f

	override fun supportsCrossfade(): Boolean = true

	override suspend fun loadSecondary(url: String) = Unit

	override suspend fun primeSecondary(seekMs: Long) = Unit

	override suspend fun crossfade(
		durationMs: Long,
		curve: CrossfadeCurve,
	) = gate.await()

	override fun disposeSecondary() = Unit

	override fun secondaryGain(): Float = incoming

	override fun secondaryGain(value: Float) {
		incoming = value
	}
}

/** A song that buffers is heard, with web's names. */
class MusicBufferingTest {
	private val backend = FadingBackend()
	private val subject = NMMusicPlayer(backend, backend)
	private val told: MutableList<String> = mutableListOf()

	private suspend fun TestScope.playing() {
		subject.setup()
		subject.ready().await()
		subject.queue(listOf(Track("a"), Track("b")))
		subject.play()
		runCurrent()
		subject.on(MusicEvents.Waiting) { told += "waiting" }
		subject.on(MusicEvents.Stalled) { told += "stalled" }
		subject.on(CoreEvents.Playing) { told += "playing" }
	}

	@Test
	fun aSongThatRunsDrySaysSoAndSaysWhenItGoesOn() =
		runTest {
			playing()

			backend.fire(CanonicalBackendEvent.WAITING)
			backend.fire(CanonicalBackendEvent.STALLED)
			backend.fire(CanonicalBackendEvent.PLAYING)

			assertEquals(listOf("waiting", "stalled", "playing"), told)
		}

	@Test
	fun aFadeWhoseNewTrackIsHeardIsNoWait() =
		runTest {
			playing()
			subject.configureCrossfade(3.0)
			val fade = async { subject.crossfadeTo(Track("b")) }
			runCurrent()
			backend.incoming = 0.5f

			backend.fire(CanonicalBackendEvent.WAITING)
			backend.fire(CanonicalBackendEvent.STALLED)

			assertEquals(emptyList(), told)
			backend.gate.complete(Unit)
			fade.await()
		}

	@Test
	fun aTrackThatRunsDryBeforeTheNewOneIsHeardSaysSo() =
		runTest {
			playing()
			subject.configureCrossfade(3.0)
			val fade = async { subject.crossfadeTo(Track("b")) }
			runCurrent()

			backend.fire(CanonicalBackendEvent.WAITING)

			assertEquals(listOf("waiting"), told)
			backend.gate.complete(Unit)
			fade.await()
		}
}
