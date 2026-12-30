// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals

class RestPictureChangesJvmTest : RestPlaybackJvmTest() {
	// quality/manual-picture
	@Test
	fun choosingAnotherQualityChangesThePixelsAsPlaybackAdvances() {
		master()
		expect("no initial rendition") { engine.qualityLevels().size == 2 && screen.frame.matchesRung() }
		val first = screen.frame
		val choice = engine.qualityLevels().single { it.width != first.width }
		engine.quality(choice)
		expect("still showing $first after selecting ${choice.width}") {
			val frame = screen.frame
			frame.width == choice.width && frame.matchesRung()
		}
		val changed = engine.currentTime()
		expect("clock stopped after choosing ${choice.width}") { engine.currentTime() > changed + 0.3 }
		assertEquals(choice.width, screen.frame.width)
	}

	private fun Frame.matchesRung(): Boolean = (width == 160 && blue > 180) || (width == 320 && red > 180)

	// quality/switch-resolution
	@Test
	fun aResolutionChangeKeepsPlayingWithoutBuffering() {
		val stalls = CopyOnWriteArrayList<Double>()
		engine.on(BackendEvents.WAITING) { stalls += engine.currentTime() }
		transition("libx264")
		assertEquals(emptyList(), stalls.filter { it in 0.5..3.5 })
	}

	// quality/codec-transition
	@Test
	fun aSupportedCodecChangeKeepsBothPicturesIntact() {
		transition("mpeg2video")
	}

	private fun transition(codec: String) {
		segment("blue", "160x90", "libx264")
		segment("red", "320x180", codec)
		val header = "#EXTM3U\n#EXT-X-TARGETDURATION:2\n#EXTINF:2,\nblue.ts\n"
		file("change.m3u8").writeText(header + "#EXT-X-DISCONTINUITY\n#EXTINF:2,\nred.ts\n#EXT-X-ENDLIST\n")
		play(file("red.ts").absolutePath)
		expect("second clip is not supported on its own") { screen.frame.red > 180 }
		load(file("change.m3u8").absolutePath)
		expect("bad first picture") { screen.frame.width == 160 && screen.frame.blue > 180 }
		expect("bad picture after $codec transition") { screen.frame.width == 320 && screen.frame.red > 180 }
		val changed = engine.currentTime()
		expect("clock stopped after the picture changed") { engine.currentTime() > changed + 0.4 }
	}

	private fun segment(
		color: String,
		size: String,
		codec: String,
	) {
		generate(
			source("color=$color:s=$size:r=25:d=2"),
			listOf("-c:v", codec, "-g", "25", "-bf", "0", "-f", "mpegts", "$color.ts"),
		)
	}

	private fun master() {
		val list = StringBuilder("#EXTM3U\n")
		for ((color, width) in listOf("blue" to 160, "red" to 320)) {
			val size = "${width}x${width * 9 / 16}"
			generate(
				source("color=$color:s=$size:r=10:d=8"),
				listOf("-c:v", "libx264", "-g", "10", "-hls_time", "1", "-hls_list_size", "0", "$color.m3u8"),
			)
			list.appendLine("#EXT-X-STREAM-INF:BANDWIDTH=${width * 1000},RESOLUTION=$size")
			list.appendLine("$color.m3u8")
		}
		file("master.m3u8").writeText(list.toString())
		play(file("master.m3u8").absolutePath)
	}

	// live/clock-wrap
	@Test
	fun thePictureAndSoundStayTogetherAcrossTheTransportClockWrap() {
		// 33 bits at 90 kHz wrap at 95443.718 seconds.
		generate(
			source("color=blue:s=160x90:r=10:d=2"),
			source("color=red:s=160x90:r=10:d=2"),
			source("anullsrc=r=48000:cl=mono:d=4"),
			listOf("-filter_complex", "[0:v][1:v]concat=n=2:v=1:a=0", "-map", "2:a"),
			listOf("-c:v", "libx264", "-bf", "0", "-c:a", "aac", "-muxdelay", "0"),
			listOf("-output_ts_offset", "95442", "-f", "mpegts", "wrap.ts"),
		)
		play(file("wrap.ts").absolutePath)
		expect("before wrap") { screen.frame.blue > 180 && engine.currentTime() in 0.1..1.5 }
		expect("after wrap") { screen.frame.red > 180 && engine.currentTime() in 2.2..3.5 }
		val drift = checkNotNull(engine.property("avsync")?.toDoubleOrNull())
		assertEquals(0.0, drift, 0.1)
	}
}
