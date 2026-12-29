// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.Subscription
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.plugin.MediaSessionPlugin
import tv.nomercy.player.core.plugin.fakes.RecordingTransportCommands
import tv.nomercy.player.core.plugins.audio.AudioFocusPlugin
import tv.nomercy.player.core.plugins.audio.audioFocusPlugin
import tv.nomercy.player.core.ports.AudioFocusPort
import tv.nomercy.player.core.ports.FocusChange
import tv.nomercy.player.core.ports.FocusRequestResult
import tv.nomercy.player.core.ports.Platform
import tv.nomercy.player.core.ports.UnconfiguredPlatform
import tv.nomercy.player.core.ports.VisibilityMonitor
import tv.nomercy.player.core.ports.fakes.FakeSystemTransport
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

private class PictureBackend : FakeMediaBackend() {
	val picture: MutableList<Boolean> = mutableListOf()

	override fun pictureShown(isShown: Boolean) {
		picture += isShown
	}
}

private class Headphones : AudioFocusPort {
	var pull: (() -> Unit)? = null

	override fun request(onChange: (FocusChange) -> Unit): FocusRequestResult = FocusRequestResult.GRANTED

	override fun abandon() = Unit

	override fun watchOutputRemoved(onRemoved: () -> Unit): Subscription {
		pull = onRemoved
		return Subscription { pull = null }
	}
}

private class Screen : Platform by UnconfiguredPlatform {
	private val listeners: MutableList<(Boolean) -> Unit> = mutableListOf()

	override val visibility: VisibilityMonitor =
		object : VisibilityMonitor {
			override fun isVisible(): Boolean = true

			override fun subscribe(fn: (Boolean) -> Unit): Subscription {
				listeners += fn
				return Subscription { listeners -= fn }
			}
		}

	fun visible(isVisible: Boolean): Unit = listeners.toList().forEach { it(isVisible) }
}

class SituationsTest {
	private suspend fun TestScope.playing(
		backend: FakeMediaBackend = FakeMediaBackend(),
		platform: Platform = UnconfiguredPlatform,
		config: PlayerConfig = PlayerConfig(),
	): ComposedPlayer {
		val player = ComposedPlayer(backend = backend, platform = platform, scope = backgroundScope)
		player.queue(listOf(TestItem("a")))
		player.setup(config)
		player.play()
		runCurrent()
		return player
	}

	@Test
	fun disposeReleasesTheEngineOnce() =
		runTest {
			val backend = FakeMediaBackend()
			val player = playing(backend)

			player.dispose()
			player.dispose()

			assertEquals(1, backend.releaseCount)
		}

	@Test
	fun theSpeakerIsAskedForUnlessTheAppSaysNo() =
		runTest {
			assertNotNull(playing().getPlugin(AudioFocusPlugin.id))
			assertNull(playing(config = PlayerConfig(audioFocus = false)).getPlugin(AudioFocusPlugin.id))
		}

	@Test
	fun anAppThatAddsFocusItselfGetsOneNotTwo() =
		runTest {
			val later = playing()
			val replacement = audioFocusPlugin(later, backgroundScope)
			later.addPlugin(replacement)

			assertSame(replacement, later.getPlugin(AudioFocusPlugin.id))
			assertEquals(1, later.pluginList().count { it.id == AudioFocusPlugin.id })

			val first = ComposedPlayer(backend = FakeMediaBackend(), scope = backgroundScope)
			val own = audioFocusPlugin(first, backgroundScope)
			first.addPlugin(own)
			first.setup()

			assertSame(own, first.getPlugin(AudioFocusPlugin.id))
		}

	@Test
	fun pulledHeadphonesPause() =
		runTest {
			val headphones = Headphones()
			val player = playing(config = PlayerConfig(audioFocus = false))
			player.addPlugin(audioFocusPlugin(player, backgroundScope, openPort = { headphones }))

			headphones.pull?.invoke()
			runCurrent()

			assertEquals(PlayState.PAUSED, player.playState())
		}

	@Test
	fun aHiddenVideoPlaysOnWithoutItsPicture() =
		runTest {
			val backend = PictureBackend()
			val screen = Screen()
			val player = playing(backend, screen)

			screen.visible(false)
			screen.visible(true)
			runCurrent()

			assertEquals(listOf(false, true), backend.picture)
			assertEquals(0, backend.pauseCount)
			assertEquals(PlayState.PLAYING, player.playState())
		}

	@Test
	fun anAppCanHaveAHiddenVideoPauseInstead() =
		runTest {
			val screen = Screen()
			val player = playing(platform = screen, config = PlayerConfig(pauseWhenHidden = true))
			var hidden = 0
			player.on(CoreEvents.VisibilityHidden) { hidden += 1 }

			screen.visible(false)
			runCurrent()

			assertEquals(PlayState.PAUSED, player.playState())
			assertEquals(1, hidden)
		}

	@Test
	fun aRefusedServiceIsToldAndPlaybackGoesOn() =
		runTest {
			val transport = FakeSystemTransport()
			val player = playing()
			val reported = mutableListOf<Pair<String, Any?>>()
			player.on(CoreEvents.Warning) { reported += it.code to it.context["reason"] }
			player.addPlugin(MediaSessionPlugin(RecordingTransportCommands(), { transport }))

			transport.refuse?.invoke("background-start-not-allowed", IllegalStateException())
			runCurrent()

			assertEquals(PlayState.PLAYING, player.playState())
			assertEquals("background-start-not-allowed", reported.singleOrNull()?.second)
		}
}
