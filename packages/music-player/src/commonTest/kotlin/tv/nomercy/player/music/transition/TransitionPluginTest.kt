// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.music.transition

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.controllers.AuthController
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.player.RepeatState
import tv.nomercy.player.core.ports.CrossfadeCurve
import tv.nomercy.player.core.ports.TransitionBackend
import tv.nomercy.player.music.MusicEvents
import tv.nomercy.player.music.NMMusicPlayer
import tv.nomercy.player.music.SilentBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val FILE_URL = "https://example.test/transitions/a-b.ogg"

private class Fade(
    val ms: Long,
    val at: Double?,
    val gate: CompletableDeferred<Unit> = CompletableDeferred(),
)

// An engine with a settable position, length and audio clock; every fade waits for the test.
private class ClockedBackend :
    SilentBackend(),
    TransitionBackend {
    var position: Double = 0.0
    var length: Double = 62.0
    var clock: Double? = 0.0
    val loads: MutableList<Pair<String, Map<String, String>>> = mutableListOf()
    val primes: MutableList<Long> = mutableListOf()
    val fades: MutableList<Fade> = mutableListOf()
    var disposes: Int = 0
    var failLoad: (String) -> Throwable? = { null }
    var onPrime: () -> Unit = {}

    override fun currentTime(): Double = position

    override fun currentTime(seconds: Double) {
        position = seconds
    }

    override fun duration(): Double = length

    override fun supportsCrossfade(): Boolean = true

    override suspend fun loadSecondary(url: String) = loadSecondary(url, emptyMap())

    override suspend fun loadSecondary(
        url: String,
        headers: Map<String, String>,
    ) {
        loads += url to headers
        failLoad(url)?.let { throw it }
    }

    override suspend fun primeSecondary(seekMs: Long) {
        primes += seekMs
        onPrime()
    }

    override suspend fun crossfade(
        durationMs: Long,
        curve: CrossfadeCurve,
    ) = crossfade(durationMs, curve, null)

    override suspend fun crossfade(
        durationMs: Long,
        curve: CrossfadeCurve,
        atSeconds: Double?,
    ) {
        val fade = Fade(durationMs, atSeconds)
        fades += fade
        fade.gate.await()
    }

    override fun audioClock(): Double? = clock

    // Like the real engines: a dispose wakes a waiting fade, which ends without a promote.
    override fun disposeSecondary() {
        disposes += 1
        fades.forEach { it.gate.complete(Unit) }
    }

    override fun secondaryGain(): Float = 0f

    override fun secondaryGain(value: Float) = Unit
}

private val A = TestItem("a", url = "https://example.test/a.mp3")
private val B = TestItem("b", url = "https://example.test/b.mp3")
private val C = TestItem("c", url = "https://example.test/c.mp3")

private fun request(
    nextItem: TestItem = B,
    outgoingStopMs: Long = 60_000L,
): TransitionRequest =
    TransitionRequest(
        nextItem = nextItem,
        url = FILE_URL,
        durationMs = 2_000L,
        outgoingStopMs = outgoingStopMs,
        incomingResumeMs = 15_000L,
        data = mapOf("mime" to "application/octet-stream"),
    )

private class Harness(
    val player: NMMusicPlayer,
    val backend: ClockedBackend,
    val plugin: TransitionPlugin,
    val events: MutableList<Pair<String, Any>>,
    val itemEvents: MutableList<String>,
) {
    val fades: List<Fade> get() = backend.fades
}

private var counter: Int = 0

private fun TestScope.setup(): Harness {
    counter += 1
    val backend = ClockedBackend()
    val player = NMMusicPlayer(backend, backend, backgroundScope, id = "transition-$counter")
    val plugin = TransitionPlugin(player)
    player.queue(listOf(A, B, C))
    backgroundScope.launch {
        player.addPlugin(plugin)
        player.setup()
        player.playItem("a")
    }
    runCurrent()

    val events: MutableList<Pair<String, Any>> = mutableListOf()
    val itemEvents: MutableList<String> = mutableListOf()
    player.on(TransitionEvents.Started) { events += "started" to it }
    player.on(TransitionEvents.Ended) { events += "ended" to it }
    player.on(TransitionEvents.Canceled) { events += "canceled" to it }
    player.on(CoreEvents.Item) { itemEvents += it.item?.id.toString() }

    backend.position = 50.0
    backend.clock = 100.0
    return Harness(player, backend, plugin, events, itemEvents)
}

private fun TestScope.inBackground(block: suspend () -> Unit) {
    backgroundScope.launch { block() }
    runCurrent()
}

private fun canceled(
    reason: TransitionCancelReason,
    position: Long,
): Pair<String, Any> = "canceled" to TransitionCanceled(reason, position)

private fun assertClose(
    expected: Double,
    actual: Double?,
) {
    assertTrue(actual != null && kotlin.math.abs(expected - actual) < 1e-6, "expected $expected, got $actual")
}

class TransitionPluginTest {
    @Test
    fun playsItemFileNextItemAndTheCursorMovesOnceForTheNextItem() =
        runTest {
            val h = setup()

            h.plugin.prepare(request())
            runCurrent()

            assertEquals(
                FILE_URL,
                h.backend.loads
                    .single()
                    .first,
            )
            assertClose(110.0, h.fades[0].at)
            assertEquals("a", h.player.item()?.id)

            h.fades[0].gate.complete(Unit)
            runCurrent()

            assertEquals("started" to TransitionStarted(2_000L), h.events[0])
            assertEquals(15_000L, h.backend.primes.last())
            assertClose(111.97, h.fades[1].at)
            assertEquals(emptyList(), h.itemEvents)

            h.fades[1].gate.complete(Unit)
            runCurrent()

            assertEquals(listOf("b"), h.itemEvents)
            assertEquals("b", h.player.item()?.id)
            assertEquals("ended" to TransitionEnded(B, 15_000L), h.events.last())
        }

    @Test
    fun theFileIsFetchedWithTheListenersSignIn() =
        runTest {
            val h = setup()
            h.player.auth(
                object : AuthController() {
                    override fun requestHeaders(url: String): Map<String, String> =
                        mapOf("Authorization" to "Bearer placeholder")
                },
            )

            h.plugin.prepare(request())
            runCurrent()

            assertEquals(FILE_URL to mapOf("Authorization" to "Bearer placeholder"), h.backend.loads.single())
        }

    @Test
    fun reportsTheOutgoingPositionFromTheStopThenTheNextItemFromHalfTheFile() =
        runTest {
            val h = setup()

            h.plugin.prepare(request())
            runCurrent()
            h.fades[0].gate.complete(Unit)
            runCurrent()

            h.backend.clock = 110.5
            assertEquals(TransitionPosition(A, 60_500L), h.plugin.position())

            h.backend.clock = 111.2
            assertEquals(TransitionPosition(B, 14_200L), h.plugin.position())
        }

    @Test
    fun holdsTheOutgoingPositionAtItsEnd() =
        runTest {
            val h = setup()

            h.backend.position = 52.0
            h.plugin.prepare(request(outgoingStopMs = 61_800L))
            runCurrent()
            h.fades[0].gate.complete(Unit)
            runCurrent()

            h.backend.clock = 110.7
            assertEquals(TransitionPosition(A, 62_000L), h.plugin.position())
        }

    @Test
    fun emitsPositionWhileTheFileSounds() =
        runTest {
            val h = setup()
            val seen: MutableList<TransitionPosition> = mutableListOf()
            h.player.on(TransitionEvents.Position) { seen += it }

            h.plugin.prepare(request())
            runCurrent()
            h.fades[0].gate.complete(Unit)
            runCurrent()
            h.backend.clock = 110.5

            advanceTimeBy(300)
            runCurrent()

            assertEquals(TransitionPosition(A, 60_500L), seen.first())
        }

    @Test
    fun cancelsWithNotReadyWhenTheFileIsNotReadyByTheStop() =
        runTest {
            val h = setup()
            h.backend.onPrime = { h.backend.clock = 111.0 }

            h.plugin.prepare(request())
            runCurrent()

            assertEquals(listOf(canceled(TransitionCancelReason.NOT_READY, 0L)), h.events)
            assertEquals(0, h.fades.size)
        }

    @Test
    fun cancelsWithNotReadyWhenTheEngineCannotPlanAStart() =
        runTest {
            val h = setup()
            h.backend.clock = null

            h.plugin.prepare(request())
            runCurrent()

            assertEquals(listOf(canceled(TransitionCancelReason.NOT_READY, 0L)), h.events)
            assertEquals(0, h.fades.size)
        }

    @Test
    fun cancelsWithLoadFailedOnAnUndecodableFileWithoutReadingTheMime() =
        runTest {
            val h = setup()
            h.backend.failLoad = { IllegalStateException("MEDIA_ERR_SRC_NOT_SUPPORTED") }

            h.plugin.prepare(request())
            runCurrent()

            assertEquals(1, h.backend.loads.size)
            assertEquals(listOf(canceled(TransitionCancelReason.LOAD_FAILED, 0L)), h.events)
        }

    @Test
    fun cancelsOnAForbiddenFileAndLetsTheNormalCrossfadeRun() =
        runTest {
            val h = setup()
            h.backend.failLoad = { url -> if ("transitions" in url) IllegalStateException("403 Forbidden") else null }
            val completed: MutableList<String> = mutableListOf()
            h.player.on(MusicEvents.CrossfadeComplete) { completed += it.item.id }

            h.plugin.prepare(request())
            runCurrent()
            assertEquals(listOf(canceled(TransitionCancelReason.LOAD_FAILED, 0L)), h.events)

            val done = backgroundScope.async { h.player.crossfadeTo(B, 5.0) }
            runCurrent()
            h.fades
                .last()
                .gate
                .complete(Unit)
            runCurrent()

            assertTrue(done.await())
            assertEquals(listOf("b"), completed)
        }

    @Test
    fun blocksTheAutomaticCrossfadeWhileATransitionIsPlanned() =
        runTest {
            val h = setup()

            h.plugin.prepare(request())
            runCurrent()

            val ran = backgroundScope.async { h.player.crossfadeTo(B, 5.0) }
            runCurrent()

            assertEquals(false, ran.await())
            assertEquals(1, h.fades.size)
            assertEquals("a", h.player.item()?.id)
        }

    @Test
    fun turnsASkipDuringTheFileIntoA30msCutToTheNextItemAtTheMatchingPosition() =
        runTest {
            val h = setup()

            h.plugin.prepare(request())
            runCurrent()
            h.fades[0].gate.complete(Unit)
            runCurrent()

            h.backend.clock = 111.5
            inBackground { h.player.next() }

            assertEquals(canceled(TransitionCancelReason.SKIP, 1_500L), h.events.last())
            assertEquals(14_500L, h.backend.primes.last())
            assertEquals(30L, h.fades.last().ms)

            h.fades
                .last()
                .gate
                .complete(Unit)
            runCurrent()

            assertEquals(listOf("b"), h.itemEvents)
            assertEquals("b", h.player.item()?.id)
        }

    @Test
    fun seeksInTheOutgoingItemDuringTheFirstHalfOfTheFile() =
        runTest {
            val h = setup()

            h.plugin.prepare(request())
            runCurrent()
            h.fades[0].gate.complete(Unit)
            runCurrent()

            h.backend.clock = 110.4
            inBackground { h.player.time(30.0) }

            assertEquals(canceled(TransitionCancelReason.SEEK, 400L), h.events.last())
            assertEquals(30_000L, h.backend.primes.last())
            h.fades
                .last()
                .gate
                .complete(Unit)
            runCurrent()
            assertEquals("a", h.player.item()?.id)
        }

    @Test
    fun seeksInTheNextItemDuringTheSecondHalfOfTheFile() =
        runTest {
            val h = setup()

            h.plugin.prepare(request())
            runCurrent()
            h.fades[0].gate.complete(Unit)
            runCurrent()

            h.backend.clock = 111.5
            inBackground { h.player.time(30.0) }

            assertEquals(canceled(TransitionCancelReason.SEEK, 1_500L), h.events.last())
            assertEquals(30_000L, h.backend.primes.last())
            h.fades
                .last()
                .gate
                .complete(Unit)
            runCurrent()
            assertEquals("b", h.player.item()?.id)
        }

    @Test
    fun cancelsOnPauseDuringTheFileAndLeavesTheListenerPausedOnTheItemTheyHear() =
        runTest {
            val h = setup()

            h.plugin.prepare(request())
            runCurrent()
            h.fades[0].gate.complete(Unit)
            runCurrent()

            h.backend.clock = 111.5
            val pausesBefore: Int = h.backend.pauseCount
            inBackground { h.player.pause() }
            h.fades
                .last()
                .gate
                .complete(Unit)
            runCurrent()

            assertEquals(canceled(TransitionCancelReason.PAUSE, 1_500L), h.events.last())
            assertEquals("b", h.player.item()?.id)
            assertTrue(h.backend.pauseCount > pausesBefore)
        }

    @Test
    fun cancelsWhenTheQueueChangesSoTheNextItemIsNoLongerNextItem() =
        runTest {
            val h = setup()

            h.plugin.prepare(request())
            runCurrent()
            h.player.queueRemove("b")
            runCurrent()

            assertEquals(listOf(canceled(TransitionCancelReason.QUEUE_CHANGED, 0L)), h.events)
            assertTrue(h.backend.disposes > 0)
        }

    @Test
    fun cancelsAtOnceWhenNextItemIsNotTheFollowingQueueItem() =
        runTest {
            val h = setup()

            h.plugin.prepare(request(nextItem = C))
            runCurrent()

            assertEquals(listOf(canceled(TransitionCancelReason.QUEUE_CHANGED, 0L)), h.events)
            assertEquals(0, h.backend.loads.size)
        }

    @Test
    fun playsAStretchInsideOneItemWhenNextItemIsThePlayingItemWhateverTheQueue() =
        runTest {
            val h = setup()

            h.player.queueRemove("b")
            h.plugin.prepare(request(nextItem = A))
            runCurrent()
            h.fades[0].gate.complete(Unit)
            runCurrent()
            h.fades[1].gate.complete(Unit)
            runCurrent()

            assertEquals("ended" to TransitionEnded(A, 15_000L), h.events.last())
            assertEquals("a", h.player.item()?.id)
            assertEquals(listOf("a"), h.itemEvents)
        }

    @Test
    fun cancelsWithRepeatOne() =
        runTest {
            val h = setup()

            inBackground { h.player.repeatState(RepeatState.ONE) }
            h.plugin.prepare(request())
            runCurrent()

            assertEquals(listOf(canceled(TransitionCancelReason.REPEAT_ONE, 0L)), h.events)
            assertEquals(0, h.backend.loads.size)
        }

    @Test
    fun aNewerPrepareForTheSameOutgoingItemReplacesTheOlder() =
        runTest {
            val h = setup()

            h.plugin.prepare(request())
            runCurrent()
            h.plugin.prepare(request(outgoingStopMs = 58_000L))
            runCurrent()

            assertEquals(listOf(canceled(TransitionCancelReason.REPLACED, 0L)), h.events)
            assertClose(108.0, h.fades.last().at)
            assertEquals(2, h.backend.loads.size)
        }

    @Test
    fun rePlansASeekInsideTheWindowAndCancelsASeekBackPastIt() =
        runTest {
            val h = setup()

            h.plugin.prepare(request())
            runCurrent()

            inBackground { h.player.time(55.0) }
            assertEquals(emptyList(), h.events)
            assertClose(105.0, h.fades.last().at)

            inBackground { h.player.time(40.0) }
            assertEquals(listOf(canceled(TransitionCancelReason.SEEK, 0L)), h.events)
        }

    @Test
    fun withoutAPreparePlaybackIsExactlyAsToday() =
        runTest {
            val h = setup()
            val completed: MutableList<String> = mutableListOf()
            h.player.on(MusicEvents.CrossfadeComplete) { completed += it.item.id }

            val done = backgroundScope.async { h.player.crossfadeTo(B, 5.0) }
            runCurrent()
            h.fades[0].gate.complete(Unit)
            runCurrent()

            assertTrue(done.await())
            assertEquals(listOf("b"), completed)
            assertEquals(emptyList(), h.events)
        }
}
