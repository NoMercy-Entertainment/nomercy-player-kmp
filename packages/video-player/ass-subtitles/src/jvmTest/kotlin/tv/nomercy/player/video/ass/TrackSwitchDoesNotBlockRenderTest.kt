// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

import com.sun.jna.Pointer
import java.lang.reflect.Proxy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A subtitle switch holds the native lock for real time; a frame that lands
 * meanwhile must be turned away at once, not queued behind it (2dbcf75a).
 *
 * The slow part of a switch is made slow by the stand-in library: ass_read_memory
 * (the parse inside loadTrack), ass_add_font and ass_clear_fonts each block until
 * the test lets go. Render is then called from another thread and must return
 * "unchanged, nothing drawn" within a bound that a blocked render cannot meet.
 */
class TrackSwitchDoesNotBlockRenderTest {
	// SWITCH-01: a render during the parse of a new track.
	@Test
	fun switch01ARenderDuringTheTrackParseIsTurnedAwayAtOnce() = assertTurnedAway("ass_read_memory") { it.loadTrack(SCRIPT) }

	// SWITCH-02: a render during a font add.
	@Test
	fun switch02ARenderDuringAFontAddIsTurnedAwayAtOnce() = assertTurnedAway("ass_add_font") { it.addFont("f", ByteArray(1)) }

	// SWITCH-03: a render during the font clear that starts every switch.
	@Test
	fun switch03ARenderDuringTheFontClearIsTurnedAwayAtOnce() = assertTurnedAway("ass_clear_fonts") { it.clearFonts() }

	private fun assertTurnedAway(
		slowCall: String,
		switchWork: (NativeAssRenderer) -> Unit,
	) {
		val entered = CountDownLatch(1)
		val letGo = CountDownLatch(1)
		val armed = AtomicBoolean(false)
		val renderer =
			NativeAssRenderer(slowLib(slowCall, entered, letGo, armed), Pointer(LIBRARY), glyphMax = 1, bitmapCacheMegabytes = 1)
		renderer.frameSize(1920, 1080)
		// A track in place first, so render has something to draw and reaches the lock.
		renderer.loadTrack(SCRIPT)
		renderer.render(0L)
		val before: Long = renderer.droppedRenders()
		armed.set(true)

		val pool = Executors.newFixedThreadPool(2)
		try {
			val switching = pool.submit { switchWork(renderer) }
			assertTrue(entered.await(WAIT_SECONDS, TimeUnit.SECONDS), "the switch never reached $slowCall")

			val frame = pool.submit<Any?> { renderer.render(1L) }
			val answered: Any? =
				try {
					frame.get(ANSWER_SECONDS, TimeUnit.SECONDS)
				} catch (blocked: java.util.concurrent.TimeoutException) {
					null.also { letGo.countDown() }
					throw AssertionError("render() waited for the switch inside $slowCall instead of answering at once", blocked)
				}

			val answer = assertNotNull(answered, "render answered null instead of an unchanged frame")
			assertFalse((answer as tv.nomercy.player.video.subtitles.AssFrame).changed, "a turned-away frame claimed a change")
			assertEquals(before + 1, renderer.droppedRenders(), "the turned-away frame was not counted")
			letGo.countDown()
			switching.get(WAIT_SECONDS, TimeUnit.SECONDS)
		} finally {
			letGo.countDown()
			pool.shutdownNow()
		}
	}

	private fun slowLib(
		slowCall: String,
		entered: CountDownLatch,
		letGo: CountDownLatch,
		armed: AtomicBoolean,
	): LibAss =
		Proxy.newProxyInstance(LibAss::class.java.classLoader, arrayOf(LibAss::class.java)) { _, method, _ ->
			if (method.name == slowCall && armed.get()) {
				entered.countDown()
				letGo.await(WAIT_SECONDS, TimeUnit.SECONDS)
			}
			when (method.name) {
				"ass_renderer_init" -> Pointer(RENDERER)
				"ass_read_memory" -> Pointer(TRACK)
				"ass_render_frame" -> null
				else ->
					when (method.returnType) {
						Int::class.javaPrimitiveType -> 0
						Long::class.javaPrimitiveType -> 0L
						Double::class.javaPrimitiveType -> 0.0
						else -> null
					}
			}
		} as LibAss

	private companion object {
		const val LIBRARY = 1L
		const val RENDERER = 2L
		const val TRACK = 3L
		const val WAIT_SECONDS = 10L
		const val ANSWER_SECONDS = 2L
		const val SCRIPT = "[Script Info]\nPlayResX: 1920\n[Events]\nDialogue: 0,0:00:00.00,0:00:05.00,Default,,0,0,0,,line"
	}
}
