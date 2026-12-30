// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals

class RestEmbeddedTracksJvmTest : RestPlaybackJvmTest() {
	// tracks/duplicate-audio
	@Test
	fun anAudioPlaylistListedAsItsOwnAlternateFeedsOneTrack() {
		generate(
			source("anullsrc=r=48000:cl=mono:d=5"),
			listOf("-c:a", "aac", "-hls_time", "1", "-hls_list_size", "0", "sound.m3u8"),
		)
		file("audio.m3u8").writeText(
			"""
			#EXTM3U
			#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="sound",NAME="Main",DEFAULT=YES,AUTOSELECT=YES,URI="sound.m3u8"
			#EXT-X-STREAM-INF:BANDWIDTH=96000,CODECS="mp4a.40.2",AUDIO="sound"
			sound.m3u8
			""".trimIndent(),
		)
		val ends = AtomicInteger()
		engine.on(CanonicalBackendEvent.ENDED) { ends.incrementAndGet() }
		play(file("audio.m3u8").absolutePath)
		expect("no decoded audio") { sampleRate() == "48000" && engine.currentTime() > 0.3 }
		assertEquals(listOf(checkNotNull(engine.audioTrack()).id), selectedAudio())
		assertEquals(5.0, engine.duration(), 0.1)
		expect("audio did not finish in one pass", budget = 7_000) { ends.get() == 1 }
	}

	// subtitles/styled-layers
	@Test
	fun aHigherLayerCoversTheLowerOneEvenWhenListedFirst() {
		val shape = "{\\an7\\pos(0,0)\\p1}m 0 0 l 160 0 160 90 0 90"
		file("layers.ass").writeText(
			"""
			[Script Info]
			ScriptType: v4.00+
			PlayResX: 160
			PlayResY: 90
			[Events]
			Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
			Dialogue: 2,0:00:01.00,0:00:02.00,Default,,0,0,0,,{\1c&H0000FF&}$shape
			Dialogue: 1,0:00:00.00,0:00:03.00,Default,,0,0,0,,{\1c&HFF0000&}$shape
			""".trimIndent(),
		)
		generate(
			source("color=black:s=160x90:r=15:d=4"),
			listOf("-i", "layers.ass", "-c:v", "libx264", "-c:s", "ass", "-disposition:s:0", "default", "layers.mkv"),
		)
		play(file("layers.mkv").absolutePath)
		expect("lower layer missing") { engine.currentTime() < 1.0 && screen.frame.blue > 180 }
		expect("higher layer behind lower layer") { engine.currentTime() in 1.0..2.0 && screen.frame.red > 180 }
		expect("lower layer did not return") { engine.currentTime() in 2.0..3.0 && screen.frame.blue > 180 }
	}

	// tracks/audio-change
	@Test
	fun choosingAnotherLanguageChangesTheDecodedSoundWhileTimeAdvances() {
		openFilm()
		val before = engine.currentTime()
		engine.audioTrack(engine.audioTracks().single { it.language == "fra" })
		expect("French audio did not advance") {
			engine.audioTrack()?.language == "fra" && sampleRate() == "48000" && engine.currentTime() > before + 0.4
		}
	}

	// tracks/audio-exclusive
	@Test
	fun onlyTheRequestedLanguageFeedsTheAudioOutputAfterEachSwitch() {
		openFilm()
		for (language in listOf("fra", "eng")) {
			val choice = engine.audioTracks().single { it.language == language }
			engine.audioTrack(choice)
			val rate = if (language == "fra") "48000" else "44100"
			expect("expected only $language") { selectedAudio() == listOf(choice.id) && sampleRate() == rate }
		}
	}

	private fun sampleRate(): String? = engine.property("audio-params/samplerate")

	private fun selectedAudio(): List<String> {
		val count = checkNotNull(engine.property("track-list/count")).toInt()
		return (0 until count).mapNotNull { index ->
			val path = "track-list/$index"
			if (engine.property("$path/type") == "audio" && engine.flag("$path/selected")) engine.property("$path/id") else null
		}
	}

	// subtitles/muxed
	@Test
	fun captionsLightThePictureOnlyDuringTheirIntervalWithSoundPlaying() {
		openFilm()
		assertEquals(0, screen.frame.white)
		expect("caption did not reach the picture") { engine.currentTime() in 1.0..2.9 && screen.frame.white > 5 }
		assertEquals("44100", sampleRate())
		expect("caption stayed on the picture") { engine.currentTime() > 3.1 && screen.frame.white == 0 }
	}

	// subtitles/embedded-subrip
	@Test
	fun matroskaDialogueEndsAtTheLastCharacter() {
		openFilm()
		expect("subtitle was never displayed") { screen.frame.white > 5 }
		assertEquals("Look up", engine.property("sub-text"))
	}

	private fun openFilm() {
		file("line.srt").writeText("1\n00:00:01,000 --> 00:00:03,000\nLook up\n\n")
		generate(
			source("color=black:s=320x180:r=15:d=5"),
			source("anullsrc=r=44100:cl=mono:d=5"),
			source("anullsrc=r=48000:cl=mono:d=5"),
			listOf("-i", "line.srt", "-map", "0", "-map", "1", "-map", "2", "-map", "3"),
			listOf("-metadata:s:a:0", "language=eng", "-metadata:s:a:1", "language=fra"),
			listOf("-c:v", "libx264", "-c:a", "pcm_s16le", "-c:s", "srt"),
			listOf("-disposition:s:0", "default", "film.mkv"),
		)
		play(file("film.mkv").absolutePath)
		expect("initial English sound and picture") {
			sampleRate() == "44100" && engine.currentTime() > 0.1 && screen.frame.width == 320
		}
		engine.subtitleTrack(engine.subtitleTracks().single())
	}
}
