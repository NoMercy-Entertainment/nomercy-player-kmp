// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.assertEquals
import kotlin.test.assertTrue

abstract class RestPlaybackJvmTest {
	@get:Rule
	val folder = TemporaryFolder()

	protected val engine = MpvVideoBackend()
	protected val screen = Screen()

	@AfterTest
	fun release() {
		engine.release()
	}

	protected fun file(name: String): File = folder.root.resolve(name)

	protected fun source(filter: String): List<String> = listOf("-f", "lavfi", "-i", filter)

	protected fun generate(vararg groups: List<String>) {
		val arguments = groups.flatMap { it }
		val process =
			ProcessBuilder(listOf("ffmpeg", "-nostdin", "-loglevel", "error") + arguments)
				.directory(folder.root)
				.redirectError(ProcessBuilder.Redirect.INHERIT)
				.start()
		try {
			assertTrue(process.waitFor(15, TimeUnit.SECONDS), "media generation timed out")
			assertEquals(0, process.exitValue(), arguments.joinToString(" "))
		} finally {
			if (process.isAlive) process.destroyForcibly()
		}
	}

	protected fun play(address: String) {
		engine.mute()
		engine.videoFrameSink(screen)
		load(address)
	}

	protected fun load(address: String) {
		runBlocking {
			withTimeout(10_000) {
				engine.load(address, LoadOptions(autoplay = true))
			}
		}
	}

	protected fun expect(
		message: String,
		budget: Long = 8_000,
		ready: () -> Boolean,
	) {
		var observed = false
		runBlocking { awaitUpTo(budget) { ready().also { observed = it } } }
		assertTrue(observed, "$message at ${engine.currentTime()}s, picture ${screen.frame}, state ${engine.state()}")
	}

	protected data class Frame(
		val width: Int,
		val red: Int,
		val blue: Int,
		val white: Int,
	)

	protected class Screen : VideoFrameSink {
		private var columns = 0

		@Volatile var frame = Frame(0, 0, 0, 0)

		override fun format(
			width: Int,
			height: Int,
		) {
			columns = width
		}

		override fun display(picture: ByteBuffer) {
			val center = picture.limit() / 2 + columns * 2
			var white = 0
			for (index in 0 until picture.limit() step 4) {
				if (picture.channel(index) > 180 && picture.channel(index + 2) > 180) white++
			}
			frame = Frame(columns, picture.channel(center + 2), picture.channel(center), white)
		}

		private fun ByteBuffer.channel(index: Int): Int = get(index).toInt() and 255
	}
}
