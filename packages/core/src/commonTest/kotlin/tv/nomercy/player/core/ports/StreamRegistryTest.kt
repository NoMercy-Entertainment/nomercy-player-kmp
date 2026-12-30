// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.testing.FakeMediaBackend
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

// A factory that claims one extension, so what is under test is the registry's
// choice rather than any streaming.
private class ExtensionFactory(
	override val id: String,
	private val extension: String,
) : StreamFactory {
	override fun canPlay(
		url: String,
		contentType: String?,
	): Boolean = url.endsWith(extension)

	override fun create(opts: StreamFactoryOptions): StreamSource =
		throw NotImplementedError("no source is needed to test which factory was chosen")
}

private class SilentSource : StreamSource {
	override val kind: StreamKind = StreamKind.entries.first()

	override suspend fun attach() = Unit

	override fun detach() = Unit

	override fun destroy() = Unit

	override fun state(): StreamSourceState = StreamSourceState.entries.first()

	override fun levels(): List<StreamLevel> = emptyList()

	override fun on(
		event: String,
		fn: (Any?) -> Unit,
	) = Unit

	override fun off(
		event: String,
		fn: (Any?) -> Unit,
	) = Unit
}

private class ClaimingFactory(
	override val id: String,
) : StreamFactory {
	val source: StreamSource = SilentSource()

	override fun canPlay(
		url: String,
		contentType: String?,
	): Boolean = url.endsWith(".m3u8")

	override fun create(opts: StreamFactoryOptions): StreamSource = source
}

class StreamRegistryTest {
	private class SmoothFactory : CapabilityStreamFactory {
		override val id = "smooth"
		val source: StreamSource = SilentSource()
		var request: StreamFactoryOptions? = null

		override fun canPlay(
			url: String,
			contentType: String?,
			capabilities: StreamCapabilities?,
		): Boolean = capabilities?.preferred == StreamPreference.SMOOTH

		override fun create(opts: StreamFactoryOptions): StreamSource {
			request = opts
			return source
		}
	}

	@Test
	fun aFactoryCanDeclineByCapabilityAndReadTheCurrentToken() {
		val registry = registry()
		val fallback = ClaimingFactory("fallback")
		val smooth = SmoothFactory()
		registry.register(fallback)
		registry.register(smooth)
		val plain = StreamFactoryOptions("https://example.com/show.m3u8")
		assertNull(plain.accessToken)
		assertNull(plain.capabilities)
		assertNull(plain.registry)
		assertSame(fallback.source, registry.create(plain))
		var token = "first"
		val hints = StreamCapabilities(preferred = StreamPreference.SMOOTH)
		assertSame(smooth.source, registry.create(plain.copy(capabilities = hints, accessToken = { token })))
		token = "second"
		assertEquals("second", smooth.request?.accessToken?.invoke())
		assertSame(registry, smooth.request?.registry)
		assertSame(hints, smooth.request?.capabilities)
	}

	@Test
	fun aCustomStreamComesFromTheNewestFactoryOfTheAppAndNeverFromABuiltIn() {
		val player = ComposedPlayer(backend = FakeMediaBackend())
		val older = ClaimingFactory("older")
		val newer = ClaimingFactory("newer")
		player.registerStream(older).registerStream(newer)
		player.registerStream(ClaimingFactory("hls")).registerStream(ClaimingFactory("native"))

		assertSame(newer.source, player.resolveCustomStream("https://example.com/a.m3u8"))
		assertNull(player.resolveCustomStream("https://example.com/a.mp4"))
	}

	private fun registry(): StreamRegistry = StreamRegistry()

	@Test
	fun anUnclaimedUrlIsTheOrdinaryCaseNotAFailure() {
		// Most urls are played by the backend directly and never want a factory
		// at all. Treating absence as an error would make every plain mp4 a
		// failure.
		assertNull(registry().resolve("https://server.test/movie.mp4"))
	}

	@Test
	fun aFactoryHandlesWhatItClaims() {
		val subject: StreamRegistry = registry()
		subject.register(ExtensionFactory("hls", ".m3u8"))

		assertEquals("hls", subject.resolve("https://server.test/watch/a.m3u8")?.id)
		assertNull(subject.resolve("https://server.test/watch/a.mpd"))
	}

	@Test
	fun theMostRecentlyRegisteredFactoryWins() {
		val subject: StreamRegistry = registry()
		subject.register(ExtensionFactory("built-in-hls", ".m3u8"))
		subject.register(ExtensionFactory("drm-hls", ".m3u8"))

		assertEquals("drm-hls", subject.resolve("a.m3u8")?.id)
	}

	@Test
	fun aBuiltInSeededAtLowestPriorityLosesToAnythingRegisteredLater() {
		val subject: StreamRegistry = registry()
		subject.register(ExtensionFactory("consumer", ".m3u8"))
		subject.register(ExtensionFactory("built-in", ".m3u8"), atLowestPriority = true)

		assertEquals("consumer", subject.resolve("a.m3u8")?.id)
	}

	@Test
	fun theListReadsInTheOrderResolveWouldPick() {
		// A consumer reading this to decide what to override should see the
		// winner at the top, not have to reverse it in their head.
		val subject: StreamRegistry = registry()
		subject.register(ExtensionFactory("first", ".m3u8"))
		subject.register(ExtensionFactory("second", ".m3u8"))

		assertEquals(listOf("second", "first"), subject.list())
		assertEquals(subject.list().first(), subject.resolve("a.m3u8")?.id)
	}

	@Test
	fun reRegisteringAnIdReplacesItRatherThanStackingUp() {
		val subject: StreamRegistry = registry()
		subject.register(ExtensionFactory("hls", ".m3u8"))
		subject.register(ExtensionFactory("hls", ".m3u8"))

		assertEquals(listOf("hls"), subject.list())
	}

	@Test
	fun unregisteringLetsTheNextFactoryAnswer() {
		val subject: StreamRegistry = registry()
		subject.register(ExtensionFactory("built-in", ".m3u8"))
		subject.register(ExtensionFactory("plugin", ".m3u8"))

		subject.unregister("plugin")

		assertEquals("built-in", subject.resolve("a.m3u8")?.id)
	}

	@Test
	fun registrationChainsSoAHostCanWireSeveralAtOnce() {
		val player = ComposedPlayer(backend = FakeMediaBackend())

		player
			.registerStream(ExtensionFactory("hls", ".m3u8"))
			.registerStream(ExtensionFactory("dash", ".mpd"))

		assertEquals(listOf("dash", "hls"), player.streams())
		assertTrue(player.getStreamFactory("hls") != null)
	}

	@Test
	fun unregisteringThroughThePlayerChainsToo() {
		val player = ComposedPlayer(backend = FakeMediaBackend())
		player.registerStream(ExtensionFactory("hls", ".m3u8"))

		player.unregisterStream("hls").unregisterStream("never-registered")

		assertEquals(emptyList(), player.streams())
	}
}
