// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.content.Context
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.os.SystemClock
import android.view.KeyEvent
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// The next and previous buttons of a car, pressed the way a car presses them.
//
// A Bluetooth head unit sends a media key and Android hands it to the platform
// session; Android Auto and the system's own controls call skipToNext and
// skipToPrevious on that same session. Both are driven here through the
// platform MediaController, because that is the side the car is on.
//
// The session holds one item: the player owns the queue. Media3 treats "next"
// with no next item as a seek to ignore, so every test here is also a test
// that the press still reaches the player and is not dropped on the way.
@UnstableApi
class CarButtonsTest {
    private val pressed = mutableListOf<String>()

    private fun context(): Context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun onMainThread(block: () -> Unit) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(block)
    }

    private val actions =
        TransportActions(
            onPlay = { pressed += "play" },
            onPause = { pressed += "pause" },
            onNext = { pressed += "next" },
            onPrevious = { pressed += "previous" },
            onSeekTo = { position -> pressed += "seek:$position" },
        )

    @Test
    fun theCarIsToldBothButtonsWork() {
        val state: PlaybackState? = withBareSession { controller -> awaitState(controller) }

        val offered: Long = state?.actions ?: 0L
        assertTrue(offered and PlaybackState.ACTION_SKIP_TO_NEXT != 0L, "the session does not offer next")
        assertTrue(offered and PlaybackState.ACTION_SKIP_TO_PREVIOUS != 0L, "the session does not offer previous")
    }

    @Test
    fun aNextKeyFromBluetoothReachesThePlayerOnce() {
        val seen: List<String> =
            withBareSession { controller ->
                press(controller, KeyEvent.KEYCODE_MEDIA_NEXT)
                awaitPressed()
            }

        assertEquals(listOf("next"), seen, "a next key did not arrive as one next")
    }

    @Test
    fun aPreviousKeyFromBluetoothReachesThePlayerOnce() {
        val seen: List<String> =
            withBareSession { controller ->
                press(controller, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                awaitPressed()
            }

        assertEquals(listOf("previous"), seen, "a previous key did not arrive as one previous")
    }

    @Test
    fun aPreviousKeyHalfwayThroughTheTrackIsStillPreviousAndNotASeek() {
        // Media3's own previous restarts the item once it is three seconds in.
        // The player decides that, not the session.
        val seen: List<String> =
            withBareSession(positionMs = HALFWAY_MS) { controller ->
                press(controller, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                awaitPressed()
            }

        assertEquals(listOf("previous"), seen, "previous halfway through a track became something else")
    }

    @Test
    fun skipToNextFromAndroidAutoReachesThePlayer() {
        val seen: List<String> =
            withBareSession { controller ->
                controller.transportControls.skipToNext()
                awaitPressed()
            }

        assertEquals(listOf("next"), seen, "skipToNext reached nothing")
    }

    @Test
    fun skipToPreviousFromAndroidAutoReachesThePlayer() {
        val seen: List<String> =
            withBareSession(positionMs = HALFWAY_MS) { controller ->
                controller.transportControls.skipToPrevious()
                awaitPressed()
            }

        assertEquals(listOf("previous"), seen, "skipToPrevious reached nothing")
    }

    @Test
    fun theListACarShowsHasTheRowBeforeThePlayingOneAndTheRowAfter() {
        var active: Long = -1
        val rows: List<String> =
            withBareSession(neighbours = true) { controller ->
                val queue = awaitQueue(controller, size = 3)
                active = controller.playbackState?.activeQueueItemId ?: -1
                queue.map { "${it.queueId}:${it.description.title}" }
            }

        assertEquals(
            listOf("0:Harbour Lights", "1:First Light", "2:Last Ferry"),
            rows,
            "the car's list is not the three rows",
        )
        assertEquals(1L, active, "the car is not told which row is playing")
    }

    @Test
    fun withNothingEitherSideTheListIsThePlayingRowAlone() {
        // Never an empty row: a head unit prints "Not Provided" for one.
        val rows: List<String> =
            withBareSession { controller ->
                awaitQueue(controller, size = 1).map { it.description.title.toString() }
            }

        assertEquals(listOf("First Light"), rows)
    }

    @Test
    fun pickingTheRowAfterThePlayingOneIsNext() {
        val seen: List<String> =
            withBareSession(neighbours = true) { controller ->
                controller.transportControls.skipToQueueItem(awaitQueue(controller, size = 3)[2].queueId)
                awaitPressed()
            }

        assertEquals(listOf("next"), seen, "picking the next row in the car's list did not move on")
    }

    @Test
    fun pickingTheRowBeforeThePlayingOneIsPrevious() {
        val seen: List<String> =
            withBareSession(positionMs = HALFWAY_MS, neighbours = true) { controller ->
                controller.transportControls.skipToQueueItem(awaitQueue(controller, size = 3)[0].queueId)
                awaitPressed()
            }

        assertEquals(listOf("previous"), seen, "picking the previous row in the car's list did not go back")
    }

    @Test
    fun theKeysStillArriveOnceWhenTheListHasThreeRows() {
        val seen: List<String> =
            withBareSession(positionMs = HALFWAY_MS, neighbours = true) { controller ->
                press(controller, KeyEvent.KEYCODE_MEDIA_NEXT)
                val afterNext: List<String> = awaitPressed()
                press(controller, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                Thread.sleep(SETTLE_MS)
                afterNext + awaitPressed().drop(afterNext.size)
            }

        assertEquals(listOf("next", "previous"), seen, "a key with rows either side did not arrive as one press each")
    }

    @Test
    fun theKeysReachThePlayerThroughTheSessionTheAppReallyRuns() {
        // The session a car is bound to in the app: the shared one, with the
        // playback service started and its notification controller attached.
        // Media3 routes a media key differently once that controller is there.
        var transport: SystemTransport? = null
        var controller: MediaController? = null

        onMainThread {
            val built = Media3SystemTransport(context())
            built.setActionHandlers(actions)
            built.setNowPlaying(NowPlaying(title = "First Light", artist = "The Lanterns", durationMs = TRACK_MS))
            built.setPlaybackState(TransportPlaybackState.PLAYING, 0, 1.0)
            transport = built
            controller = MediaController(context(), SharedLibrarySession.obtain(context()).platformToken)
        }
        awaitNotificationController()

        press(controller!!, KeyEvent.KEYCODE_MEDIA_NEXT)
        val afterNext: List<String> = awaitPressed()
        pressed.clear()
        press(controller!!, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
        val afterPrevious: List<String> = awaitPressed()

        onMainThread { transport?.release() }

        assertEquals(listOf("next"), afterNext, "a next key did not reach the player through the running service")
        assertEquals(listOf("previous"), afterPrevious, "a previous key did not reach the player through the service")
    }

    // A session on the bridge alone, read and pressed through the platform
    // controller. [use] waits for what it expects; the session is released
    // before the assertion so a failure leaves nothing behind for the next test.
    private fun <T> withBareSession(
        positionMs: Long = 0L,
        neighbours: Boolean = false,
        use: (MediaController) -> T,
    ): T {
        var session: MediaSession? = null
        var controller: MediaController? = null

        onMainThread {
            val bridge = TransportSimpleBasePlayer(updateWindowMs = 0)
            bridge.setActions(actions)
            bridge.setNowPlaying(NowPlaying(title = "First Light", artist = "The Lanterns", durationMs = TRACK_MS))
            if (neighbours) {
                bridge.setNeighbours(
                    previous = NowPlaying(title = "Harbour Lights", artist = "The Lanterns"),
                    next = NowPlaying(title = "Last Ferry", artist = "The Lanterns"),
                )
            }
            bridge.setPlayback(TransportPlaybackState.PLAYING, positionMs)
            val built =
                MediaSession
                    .Builder(
                        context(),
                        bridge,
                    ).setId("car-buttons-${SystemClock.elapsedRealtime()}")
                    .build()
            session = built
            controller = MediaController(context(), built.platformToken)
        }
        awaitState(controller!!)

        val result: T = use(controller!!)
        onMainThread { session?.release() }
        return result
    }

    // Down and up, as a real key arrives. A press handled on both would skip two tracks.
    private fun press(
        controller: MediaController,
        keyCode: Int,
    ) {
        controller.dispatchMediaButtonEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        controller.dispatchMediaButtonEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
    }

    private fun awaitState(controller: MediaController): PlaybackState? {
        val deadline: Long = SystemClock.elapsedRealtime() + AWAIT_MS
        var state: PlaybackState? = controller.playbackState
        while (state?.state != PlaybackState.STATE_PLAYING && SystemClock.elapsedRealtime() < deadline) {
            Thread.sleep(POLL_MS)
            state = controller.playbackState
        }
        return state
    }

    private fun awaitQueue(
        controller: MediaController,
        size: Int,
    ): List<android.media.session.MediaSession.QueueItem> {
        val deadline: Long = SystemClock.elapsedRealtime() + AWAIT_MS
        var queue: List<android.media.session.MediaSession.QueueItem> = controller.queue.orEmpty()
        while (queue.size != size && SystemClock.elapsedRealtime() < deadline) {
            Thread.sleep(POLL_MS)
            queue = controller.queue.orEmpty()
        }
        return queue
    }

    // Waits for a press, then a beat longer, so a second one that should not
    // have come is counted too.
    private fun awaitPressed(): List<String> {
        val deadline: Long = SystemClock.elapsedRealtime() + AWAIT_MS
        var seen: List<String> = emptyList()
        while (seen.isEmpty() && SystemClock.elapsedRealtime() < deadline) {
            Thread.sleep(POLL_MS)
            onMainThread { seen = pressed.toList() }
        }
        Thread.sleep(SETTLE_MS)
        onMainThread { seen = pressed.toList() }
        return seen
    }

    private fun awaitNotificationController() {
        val deadline: Long = SystemClock.elapsedRealtime() + AWAIT_MS
        var attached = false
        while (!attached && SystemClock.elapsedRealtime() < deadline) {
            Thread.sleep(POLL_MS)
            onMainThread {
                attached = SharedLibrarySession.obtain(context()).mediaNotificationControllerInfo != null
            }
        }
        assertTrue(attached, "the playback service never attached to the session, so this is not the app's own route")
    }

    private companion object {
        const val TRACK_MS = 240_000L
        const val HALFWAY_MS = 120_000L
        const val AWAIT_MS = 5_000L
        const val POLL_MS = 50L
        const val SETTLE_MS = 400L
    }
}
