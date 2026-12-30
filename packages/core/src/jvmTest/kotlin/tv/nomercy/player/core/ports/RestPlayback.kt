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
import tv.nomercy.player.core.natives.libmpv.LibMpv
import tv.nomercy.player.core.natives.libmpv.LibMpvWithLog
import tv.nomercy.player.core.natives.libmpv.MpvHandle
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.test.assertTrue

private const val OPEN_MS = 8_000L
private const val PIXEL_MASK = 255
private const val BLACK = 16
private const val STEP = 16
private const val VIDEO_RANGE = 219

// Each second has a distinct shade. The rendered pixel identifies the frame independently of the seek clock.
internal class RestPlayback(
	options: Map<String, String>,
) : VideoFrameSink {
	val engine = MpvVideoBackend(SilentOutput(loggedLibrary(), options))
	val frames = CopyOnWriteArrayList<Int>()
	val failures = CopyOnWriteArrayList<Any?>()
	val directory = Files.createTempDirectory("playback").toFile()

	@Volatile var ended = false

	init {
		engine.videoFrameSink(this)
		engine.on(CanonicalBackendEvent.ENDED) { ended = true }
		engine.on(CanonicalBackendEvent.ERROR) { failures += it }
	}

	override fun format(
		width: Int,
		height: Int,
	) = Unit

	override fun display(picture: ByteBuffer) {
		val green = picture.get(1).toInt() and PIXEL_MASK
		frames += if (green > 240) LAST_FRAME else ((green * VIDEO_RANGE / PIXEL_MASK + STEP / 2) / STEP) - 1
	}

	fun movie(
		name: String = "film.mp4",
		audioSeconds: Int = 12,
	): File =
		generate(
			name,
			"-f",
			"lavfi",
			"-i",
			"nullsrc=s=96x64:r=10:d=12,geq=lum='$BLACK+$STEP*(1+floor(T))+27*eq(N,119)':cb=128:cr=128",
			"-f",
			"lavfi",
			"-i",
			"sine=duration=$audioSeconds",
			"-c:v",
			"libx264",
			"-crf",
			"0",
			"-threads",
			"1",
			"-g",
			"2",
			"-bf",
			"0",
			"-c:a",
			"aac",
		)

	fun generate(
		name: String,
		vararg arguments: String,
	): File {
		val file = directory.resolve(name)
		val process =
			ProcessBuilder("ffmpeg", "-nostdin", "-loglevel", "error", *arguments, file.absolutePath)
				.redirectError(ProcessBuilder.Redirect.INHERIT)
				.start()
		try {
			check(process.waitFor(15, TimeUnit.SECONDS) && process.exitValue() == 0) { "Could not generate $name" }
		} finally {
			process.destroyForcibly()
		}
		return file
	}

	suspend fun open(
		file: File,
		options: LoadOptions = LoadOptions(),
	) {
		engine.load(file.absolutePath, options)
		expect("first picture") { frames.any { it >= 0 } }
	}

	suspend fun expect(
		description: String,
		ready: () -> Boolean,
	) {
		var observed = false
		awaitUpTo(OPEN_MS) {
			observed = ready()
			observed || failures.isNotEmpty()
		}
		val detail = "$description at ${engine.currentTime()} frames=${frames.distinct()} errors=$failures"
		assertTrue(failures.isEmpty() && observed, detail)
	}

	fun close() {
		engine.release()
		directory.listFiles()?.forEach { Files.delete(it.toPath()) }
		Files.delete(directory.toPath())
	}
}

internal const val LAST_FRAME = 12

private fun loggedLibrary(): LibMpvWithLog {
	val library = LibMpv.load()
	require(library is LibMpvWithLog)
	return library
}

private class SilentOutput(
	private val library: LibMpvWithLog,
	private val options: Map<String, String>,
) : LibMpvWithLog by library {
	override fun mpv_initialize(handle: MpvHandle): Int {
		for ((name, value) in options + ("ao" to "null")) {
			check(library.mpv_set_option_string(handle, name, value) >= 0) { name }
		}
		return library.mpv_initialize(handle)
	}
}

internal fun playback(
	options: Map<String, String> = emptyMap(),
	check: suspend RestPlayback.() -> Unit,
) = runBlocking {
	val session = RestPlayback(options)
	try {
		withTimeout(35_000L) { session.check() }
	} finally {
		session.close()
	}
}
