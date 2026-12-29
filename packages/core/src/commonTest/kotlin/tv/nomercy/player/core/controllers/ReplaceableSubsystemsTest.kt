// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.cues.Cue
import tv.nomercy.player.core.events.MapEventBus
import tv.nomercy.player.core.events.PlayerEventBus
import tv.nomercy.player.core.media.MediaList
import tv.nomercy.player.core.media.PlayerMediaList
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.plugin.LifecycleRegistry
import tv.nomercy.player.core.plugin.MapPluginRegistryStore
import tv.nomercy.player.core.plugin.Plugin
import tv.nomercy.player.core.plugin.PluginManifest
import tv.nomercy.player.core.plugin.PluginRegistryEntry
import tv.nomercy.player.core.plugin.PluginRegistryStore
import tv.nomercy.player.core.ports.FetchOptions
import tv.nomercy.player.core.ports.CueParser
import tv.nomercy.player.core.ports.CueParserRegistry
import tv.nomercy.player.core.ports.PlayerStreamRegistry
import tv.nomercy.player.core.ports.RetryConfig
import tv.nomercy.player.core.ports.StreamFactory
import tv.nomercy.player.core.ports.StreamFactoryOptions
import tv.nomercy.player.core.ports.StreamRegistry
import tv.nomercy.player.core.ports.StreamSource
import tv.nomercy.player.testing.FakeFetcher
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ReplaceableSubsystemsTest {
	private class CountingBus(
		private val inner: PlayerEventBus = MapEventBus(),
	) : PlayerEventBus by inner {
		val emitted: MutableList<String> = mutableListOf()

		override fun emit(
			name: String,
			data: Any?,
		) {
			emitted += name
			inner.emit(name, data)
		}
	}

	private class MarkedList(
		inner: MediaList<PlaylistItem> = MediaList(),
	) : PlayerMediaList<PlaylistItem> by inner

	private class OwnStreams(
		inner: StreamRegistry = StreamRegistry(),
	) : PlayerStreamRegistry by inner

	private class CountingStore(
		private val inner: MapPluginRegistryStore = MapPluginRegistryStore(),
	) : PluginRegistryStore by inner

	private class Counted : Plugin<Unit>() {
		companion object Manifest : PluginManifest {
			override val id: String = "counted"
			override val version: String = "1.0.0"
		}

		override val manifest: PluginManifest = Manifest
	}

	private object Parser : CueParser<String> {
		override val id: String = "own-parser"

		override fun canParse(
			url: String,
			contentType: String?,
		): Boolean = false

		override fun parse(
			raw: String,
			baseUrl: String?,
		): List<Cue<String>> = emptyList()
	}

	private object Factory : StreamFactory {
		override val id: String = "own-stream"

		override fun canPlay(
			url: String,
			contentType: String?,
		): Boolean = false

		override fun create(opts: StreamFactoryOptions): StreamSource = error("never picked")
	}

	private fun failingFetcher(): FakeFetcher {
		val fetcher = FakeFetcher()
		repeat(10) { fetcher.respondWith(status = 500, body = "") }
		return fetcher
	}

	private fun TestScope.player(fetcher: FakeFetcher = FakeFetcher()): ComposedPlayer =
		ComposedPlayer(backend = FakeMediaBackend(), scope = backgroundScope, fetcher = fetcher)

	@Test
	fun aGivenEventBusCarriesEventsAndKeepsEarlierListeners() =
		runTest {
			val bus = CountingBus()
			val player = player()
			var heard = 0
			player.context.emitter.on("own") { heard += 1 }

			player.setup(PlayerConfig(eventBus = { bus }))
			player.context.emitter.emit("own", null)

			assertEquals(1, heard)
			assertTrue("own" in bus.emitted)
			assertTrue(bus.hasListeners("own"))
		}

	@Test
	fun aGivenMediaListHoldsTheQueueAndWhatWasQueuedBefore() =
		runTest {
			val player = player()
			player.queue(listOf(TestItem(id = "a", url = "https://films.test/a.mp4")))
			val made: MutableList<MarkedList> = mutableListOf()

			player.setup(PlayerConfig(mediaList = { MarkedList().also(made::add) }))

			assertEquals(2, made.size)
			assertSame<PlayerMediaList<PlaylistItem>>(made[0], player.context.queue)
			assertEquals(listOf("a"), made[0].get().map { it.id })
		}

	@Test
	fun aGivenCueParserRegistryTakesOverTheParsers() =
		runTest {
			val own = CueParserRegistry()
			val player = player()
			player.registerCueParser(Parser)

			player.setup(PlayerConfig(cueParserRegistry = { own }))

			assertSame(own, player.cueParsers)
			assertSame(Parser, own.findById("own-parser"))
		}

	@Test
	fun aGivenStreamRegistryTakesOverTheFactories() =
		runTest {
			val own = OwnStreams()
			val player = player()
			player.registerStream(Factory)

			player.setup(PlayerConfig(streamRegistry = { own }))

			assertSame<PlayerStreamRegistry>(own, player.streamFactories)
			assertSame(Factory, own.findById("own-stream"))
		}

	@Test
	fun aGivenLifecycleRegistryIsMadeForEachPlugin() =
		runTest {
			var made = 0
			val player = player()
			player.setup(
				PlayerConfig(
					audioFocus = false,
					lifecycleRegistry = { scope ->
						made += 1
						LifecycleRegistry(scope)
					},
				),
			)

			player.addPlugin(Counted())

			assertEquals(1, made)
		}

	@Test
	fun aGivenPluginRegistryKeepsThePluginsAddedBefore() =
		runTest {
			val store = CountingStore()
			val plugin = Counted()
			val player = player()
			player.addPlugin(plugin)

			player.setup(PlayerConfig(audioFocus = false, pluginRegistry = { store }))

			val entries: List<PluginRegistryEntry> = store.entries()
			assertEquals(1, entries.size)
			assertSame(plugin, store.entries().single().instance)
			assertEquals(listOf("counted"), player.plugins().map { it.id })
		}

	@Test
	fun aGivenRetryPolicyDecidesHowOftenARequestIsTried() =
		runTest {
			val fetcher = failingFetcher()
			val player = player(fetcher)
			player.setup(PlayerConfig(retryPolicy = mapOf("5xx" to RetryConfig(attempts = 4, baseMs = 0))))

			assertFailsWith<Throwable> { player.fetch("https://films.test/list.json", FetchOptions()) }

			assertEquals(5, fetcher.calls.size)
		}

	@Test
	fun withoutGivenPartsTheBuiltInOnesStay() =
		runTest {
			val fetcher = failingFetcher()
			val player = player(fetcher)
			val queue = player.context.queue
			val parsers = player.cueParsers
			val streams = player.streamFactories

			player.setup()
			assertFailsWith<Throwable> { player.fetch("https://films.test/list.json", FetchOptions()) }

			assertSame(queue, player.context.queue)
			assertSame(parsers, player.cueParsers)
			assertSame(streams, player.streamFactories)
			assertEquals(3, fetcher.calls.size)
		}
}
