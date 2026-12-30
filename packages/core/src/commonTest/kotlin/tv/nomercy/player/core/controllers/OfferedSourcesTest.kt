// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.device.DeviceHost
import tv.nomercy.player.core.device.HostAnswer
import tv.nomercy.player.core.device.Proof
import tv.nomercy.player.core.device.RequestableSource
import tv.nomercy.player.core.device.SourceAction
import tv.nomercy.player.core.device.SourceAnswer
import tv.nomercy.player.core.device.SourceChosen
import tv.nomercy.player.core.device.SourceContainer
import tv.nomercy.player.core.device.SourceEvents
import tv.nomercy.player.core.device.SourceKind
import tv.nomercy.player.core.device.SourceOffer
import tv.nomercy.player.core.device.SourceRequester
import tv.nomercy.player.core.device.SourceVersion
import tv.nomercy.player.core.device.UnaskedDeviceHost
import tv.nomercy.player.core.device.VideoCodec
import tv.nomercy.player.core.device.VideoFacts
import tv.nomercy.player.core.errors.CoreErrorCodes
import tv.nomercy.player.core.errors.PlayerError
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.LoadOptions
import tv.nomercy.player.core.ports.VideoSize
import tv.nomercy.player.testing.FakeVideoBackend
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

private const val LIVE_URL = "https://example.com/live.m3u8"

internal data class OfferedItem(
	override val id: String,
	override val offer: SourceOffer?,
	override val url: String = "",
	override val title: String? = null,
) : PlaylistItem

/** Writes down what the player asks of the engine, in order. */
internal class ListeningEngine(
	private val steps: MutableList<String>,
) : FakeVideoBackend() {
	val loads: MutableList<Pair<String, LoadOptions>> = mutableListOf()
	override var deviceHost: DeviceHost? = null
	override var pictureBox: VideoSize? = null
	override var videoCodecOrder: List<VideoCodec> = emptyList()
	var heldUntil: Double? = null

	override fun buffered(): Double = heldUntil ?: super.buffered()

	override suspend fun load(
		url: String,
		opts: LoadOptions,
	) {
		steps += "load"
		loads += url to opts
		super.load(url, opts)
	}

	override fun stop() {
		steps += "stop"
	}
}

/** A player with an offer on its item, on a device that answers nothing. */
class OfferedSourcesTest {
	private val steps: MutableList<String> = mutableListOf()
	private val engine = ListeningEngine(steps)
	private val chosen: MutableList<SourceChosen> = mutableListOf()

	private val large = version("v:0", height = 2160)
	private val small = version("v:1", height = 1080)
	private val target =
		RequestableSource("t:0", SourceContainer.HLS_FMP4, SourceAction.ENCODE, SourceAction.COPY, video = picture(1080))
	private val files = OfferedItem("files", SourceOffer("offer-1", listOf(large, small), emptyList()))
	private val made = OfferedItem("made", SourceOffer("offer-2", emptyList(), listOf(target)))
	private val plain = OfferedItem("plain", offer = null, url = "https://example.com/plain.mp4")

	private var answer: suspend () -> SourceAnswer = { ready() }

	private fun ready() =
		SourceAnswer.Ready(LIVE_URL, seek = { seconds -> steps += "seek $seconds" }, release = { steps += "release" })

	private fun picture(height: Int) = VideoFacts(VideoCodec.H264, height * 16 / 9, height)

	private fun version(
		id: String,
		height: Int,
	) = SourceVersion(id, "https://example.com/$height.mp4", SourceContainer.MP4, video = picture(height))

	private suspend fun TestScope.player(videoCodecOrder: List<VideoCodec> = emptyList()): ComposedPlayer {
		val player = ComposedPlayer(backend = engine, video = engine, scope = backgroundScope, storage = InMemoryStorage())
		player.on(SourceEvents.Chosen) { chosen += it }
		val requester =
			SourceRequester { request ->
				steps += "ask ${request.startSeconds}"
				answer()
			}
		player.setup(PlayerConfig(sourceRequester = requester, videoCodecOrder = videoCodecOrder))
		return player
	}

	@Test
	fun theChosenVersionLoadsAndIsNamed() =
		runTest {
			player().load(files, LoadOptions(startPositionMs = 90_000))

			val (url, opts) = engine.loads.single()
			assertEquals(large.url to listOf<Any>(large), url to opts.sources)
			assertEquals(90_000, opts.startPositionMs)
			assertEquals(listOf(Triple("v:0", SourceKind.VERSION, 90.0)), chosen.map { Triple(it.id, it.kind, it.atSeconds) })
		}

	@Test
	fun theEngineDeviceRejectsAnUnsupportedContainerBeforeAnythingLoads() =
		runTest {
			val unsupported = large.copy(container = SourceContainer.MKV, url = "https://example.com/2160.mkv")
			val item = OfferedItem("formats", SourceOffer("offer-formats", listOf(unsupported, small), emptyList()))
			engine.deviceHost =
				object : DeviceHost by UnaskedDeviceHost {
					override fun containers(): HostAnswer<List<SourceContainer>> =
						HostAnswer.Known(listOf(SourceContainer.MP4), Proof.Asked("container", "mp4"))
				}

			player().load(item)

			assertEquals(listOf(small.url), engine.loads.map { it.first })
			assertEquals(listOf(small.id), chosen.map { it.id })
		}

	@Test
	fun theEngineGetsTheCodecOrderOfTheAppForItsPlaylists() =
		runTest {
			player(videoCodecOrder = listOf(VideoCodec.H264))

			assertEquals(listOf(VideoCodec.H264), engine.videoCodecOrder)
		}

	@Test
	fun aSmallPictureBoxTakesNoTallerVersion() =
		runTest {
			engine.pictureBox = VideoSize(width = 1080, height = 2400)
			player().load(files)

			assertEquals(small.url, engine.loads.single().first)
		}

	@Test
	fun anItemWithoutAnOfferPlaysItsUrlAsBefore() =
		runTest {
			player().load(plain)

			assertEquals(plain.url to emptyList<Any>(), engine.loads.single().let { (url, opts) -> url to opts.sources })
			assertEquals(emptyList(), chosen)
		}

	@Test
	fun aTargetIsMadeSoughtAndReleasedAfterTheEngineLetGo() =
		runTest {
			val player = player()
			player.load(made, LoadOptions(startPositionMs = 30_000))
			player.transport.seek(200.0)
			player.load(plain)

			assertEquals(listOf("ask 30.0", "load", "seek 200.0", "stop", "release", "load"), steps)
			assertEquals(LIVE_URL, engine.loads.first().first)
		}

	@Test
	fun stopAndDisposeReleaseTheTargetOneTime() =
		runTest {
			val player = player()
			player.load(made)
			player.transport.stop()
			assertEquals(1, steps.count { it == "release" })

			player.load(made)
			player.dispose()
			assertEquals(2, steps.count { it == "release" })
		}

	@Test
	fun aNewerItemWaitsForNoServerAndALateAnswerIsReleased() =
		runTest {
			val late = CompletableDeferred<SourceAnswer>()
			answer = { late.await() }
			val player = player()
			val first = async { player.load(made) }
			runCurrent()
			player.load(plain)
			first.await()

			assertEquals(listOf(plain.url), engine.loads.map { it.first })
			assertEquals(0L, testScheduler.currentTime)
		}

	@Test
	fun aReloadAfterALostConnectionAsksTheServerNothing() =
		runTest {
			val player = player()
			player.load(made)
			engine.tick(42.0)
			engine.fire(CanonicalBackendEvent.ERROR, "ERROR_CODE_IO_NETWORK_CONNECTION_FAILED")
			testScheduler.advanceTimeBy(2_000)
			runCurrent()

			val starts = engine.loads.map { (url, opts) -> url to opts.startPositionMs }
			assertEquals(listOf(LIVE_URL to 0L, LIVE_URL to 42_000L), starts)
			assertEquals(listOf("ask 0.0", "load", "load"), steps)
		}

	@Test
	fun anOfferThatNothingPlaysFailsTheItemWithItsReason() =
		runTest {
			val failed: MutableList<PlayerError> = mutableListOf()
			val player = player()
			player.on(CoreEvents.ItemFailed) { failed += it.error }

			assertFailsWith<PlayerError> { player.load(OfferedItem("none", SourceOffer("offer-3", emptyList(), emptyList()))) }
			assertEquals(listOf("core:media/nothing-left"), failed.map { it.code })
			assertEquals("nothing_left", failed.single().context["reason"])
		}

	@Test
	fun anAppThatFailsToReleaseStillPlaysTheNextItem() =
		runTest {
			answer = { ready().copy(release = { error("the server is gone") }) }
			val codes: MutableList<String> = mutableListOf()
			val player = player()
			player.on(CoreEvents.Error) { codes += it.code }
			player.load(made)
			player.load(plain)

			assertEquals(plain.url, engine.loads.last().first)
			assertEquals(listOf(CoreErrorCodes.CLEANUP_FAILED), codes)
		}
}
