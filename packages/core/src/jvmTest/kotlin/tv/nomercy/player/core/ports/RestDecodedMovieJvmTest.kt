// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import tv.nomercy.player.core.device.Part
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RestDecodedMovieJvmTest {
	@get:Rule
	val folder = TemporaryFolder()

	private val engine = MpvVideoBackend()
	private val sink = MovieSink()
	private val errors = CopyOnWriteArrayList<EngineFailure>()

	@Volatile private var ended = false

	init {
		engine.videoFrameSink(sink)
		engine.on(BackendEvents.ENDED) { ended = true }
		engine.on(CanonicalBackendEvent.ERROR) { if (it is EngineFailure) errors += it }
	}

	@AfterTest
	fun release() = engine.release()

	private fun encode(
		codec: String,
		format: String = "yuv420p",
		size: String = "96x64",
		filter: String = PATTERN,
	): File {
		val source = "color=black:s=$size:r=10:d=1.5,format=$format,$filter"
		return folder.generate("movie.mp4", "-f", "lavfi", "-i", source, "-c:v", codec, "-threads", "1", "-g", "10")
	}

	private fun play(file: File) =
		runBlocking {
			engine.load(file.absolutePath, LoadOptions(autoplay = true))
			awaitUpTo(TIMEOUT_MS) { ended || errors.isNotEmpty() }
		}

	private fun finished(file: File): List<MovieFrame> {
		play(file)
		assertTrue(errors.isEmpty(), "decoder errors: $errors")
		assertTrue(ended, "playback never ended")
		return sink.frames.toList().also { frames ->
			assertTrue(frames.isNotEmpty(), "no movie pixels reached the view")
		}
	}

	// picture/av1
	@Test
	fun anAv1MovieDrawsTheOpeningAndClosingPictures() {
		val frames = finished(encode("libaom-av1"))
		assertTrue(frames.first().left > BRIGHT && frames.first().right < DARK)
		assertTrue(frames.last().right > BRIGHT, "the closing white panel never appeared")
	}

	// picture/vp9-depth
	@Test
	fun tenBitVideoKeepsItsBlackGrayAndWhiteLevels() {
		val gray = "drawbox=x=32:y=0:w=32:h=64:color=gray:t=fill"
		val white = "drawbox=x=0:y=0:w=32:h=64:color=white:t=fill"
		val frame = finished(encode(VP9, "yuv420p10le", filter = "$gray,$white")).last()
		assertTrue(frame.left > BRIGHT && frame.right < DARK, frame.toString())
		assertTrue(frame.top in 118..138, frame.toString())
	}

	// picture/odd-size
	@Test
	fun oddVideoDimensionsKeepTheBoundaryStraightThroughTheLastRow() {
		val file = encode(VP9, "yuv444p", "97x65", OPENING)
		val frame = finished(file).last()
		assertEquals(VideoSize(97, 65), frame.size)
		assertEquals(listOf(48, 48, 48), frame.litWidths)
	}

	// picture/rotation (movie orientation and quarter-turn dimensions)
	@Test
	fun aQuarterTurnSwapsTheDimensionsAndMovesTheLeftPanelToTheBottom() {
		val original = encode(H264, filter = OPENING)
		val rotated = folder.generate("turned.mp4", "-display_rotation", "90", "-i", original.path, "-c", "copy")
		val frame = finished(rotated).last()
		val whiteAtBottom = frame.top < DARK && frame.bottom > BRIGHT
		assertEquals(VideoSize(64, 96) to true, frame.size to whiteAtBottom, frame.toString())
	}

	// picture/edit-list
	@Test
	fun theFirstVisibleFrameHonorsAnEditBetweenSyncFrames() {
		val lead = "drawbox=x=48:y=0:w=48:h=64:color=white:t=fill:enable='lt(t,0.5)'"
		val original = encode(H264, filter = "$OPENING,$lead")
		val edited = folder.generate("edited.mp4", "-ss", "0.5", "-i", original.path, "-c", "copy", "-use_editlist", "1")
		val first = finished(edited).first()
		assertTrue(first.left > BRIGHT && first.right < DARK, "preroll leaked into the movie: $first")
	}

	// picture/last-frame
	@Test
	fun theFinalPictureKeepsItsDecodedSizeAtEndOfStream() {
		val frames = finished(encode(H264))
		assertEquals(VideoSize(96, 64), frames.last().size)
		assertTrue(frames.last().right > BRIGHT)
		assertEquals(frames.last().size, engine.videoSize())
	}

	// errors/bad-vp9
	@Test
	fun invalidVideoPacketsReachTheAppAsADecoderFailure() {
		val valid = encode(VP9)
		val file = folder.generate("broken.ivf", "-i", valid.path, "-c", "copy")
		// Keep the stream header and every timestamp and packet size intact.
		RandomAccessFile(file, "rw").use { stream ->
			stream.seek(32)
			while (stream.filePointer < stream.length()) {
				val length = Integer.reverseBytes(stream.readInt())
				stream.skipBytes(8)
				stream.write(ByteArray(length))
			}
		}
		play(file)
		assertEquals(Part.VIDEO_DECODER, errors.firstOrNull()?.part, "ended=$ended, errors=$errors")
	}

	private fun replaceMovie(): List<MovieFrame> {
		val original = encode(H264, filter = OPENING)
		val next = folder.generate("next.mp4", "-i", original.path, "-vf", "hflip", "-c:v", H264)
		runBlocking {
			engine.load(original.path, LoadOptions(autoplay = true))
			awaitUpTo(TIMEOUT_MS) { sink.frames.any { it.left > BRIGHT && it.right < DARK } }
		}
		assertTrue(sink.frames.isNotEmpty() && !ended, "first movie must be playing at replacement")
		val start = sink.frames.size
		return finished(next).drop(start)
	}

	// picture/first-frame
	@Test
	fun loadingAnotherTitleHidesTheOldPictureBeforeTheNextOneArrives() {
		val atLoad = mutableListOf<MovieFrame?>()
		engine.on(BackendEvents.LOAD_START) { atLoad += sink.visible }
		val next = replaceMovie()
		assertTrue(next.last().right > BRIGHT)
		assertEquals(listOf<MovieFrame?>(null, null), atLoad)
	}

	// picture/flush
	@Test
	fun queuedPicturesCannotReturnOverTheFollowingMovie() {
		val next = replaceMovie()
		val first = next.indexOfFirst { it.right > BRIGHT && it.left < DARK }
		assertTrue(first >= 0, "the second movie never appeared")
		assertTrue(next.drop(first).all { it.right > BRIGHT && it.left < DARK }, "an old picture returned")
	}

	private companion object {
		const val VP9 = "libvpx-vp9"
		const val H264 = "libx264"
		const val TIMEOUT_MS = 12_000L
		const val OPENING = "drawbox=x=0:y=0:w=48:h=ih:color=white:t=fill"
		const val PATTERN = "$OPENING,drawbox=x=48:y=0:w=48:h=64:color=white:t=fill:enable='gte(t,1)'"
	}
}

private fun TemporaryFolder.generate(
	name: String,
	vararg options: String,
): File {
	val output = File(root, name)
	val process =
		ProcessBuilder("ffmpeg", "-nostdin", "-v", "error", *options, output.path)
			.redirectError(ProcessBuilder.Redirect.INHERIT)
			.start()
	try {
		check(process.waitFor(20, TimeUnit.SECONDS)) { "Timed out generating $name" }
		check(process.exitValue() == 0) { "Could not generate $name" }
	} finally {
		if (process.isAlive) process.destroyForcibly()
	}
	return output
}

private const val DARK = 25
private const val BRIGHT = 225

private data class MovieFrame(
	val size: VideoSize,
	val left: Int,
	val right: Int,
	val top: Int,
	val bottom: Int,
	val litWidths: List<Int>,
)

private class MovieSink : VideoFrameSink {
	val frames = CopyOnWriteArrayList<MovieFrame>()

	@Volatile var visible: MovieFrame? = null
		private set

	private var size = VideoSize(0, 0)

	override fun clear() {
		visible = null
	}

	override fun format(
		width: Int,
		height: Int,
	) {
		size = VideoSize(width, height)
	}

	override fun display(picture: ByteBuffer) {
		val (width, height) = size

		fun green(
			x: Int,
			y: Int,
		): Int = picture.get((y * width + x) * 4 + 1).toInt() and 0xff

		val rows = listOf(0, height / 2, height - 1)
		val lit = rows.map { y -> (0 until width).count { x -> green(x, y) > BRIGHT } }
		// The renderer also presents black while it waits for the decoder.
		if (lit.all { it == 0 }) {
			visible = null
			return
		}
		val frame =
			MovieFrame(
				size,
				green(width / 4, height / 2),
				green(width * 3 / 4, height / 2),
				green(width / 2, height / 4),
				green(width / 2, height * 3 / 4),
				lit,
			)
		visible = frame
		frames += frame
	}
}
