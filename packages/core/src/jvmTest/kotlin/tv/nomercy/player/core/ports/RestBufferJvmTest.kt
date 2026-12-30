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
import kotlin.test.assertTrue

private const val OLD_PIECE = "film0.ts"
private const val LATE_PIECE = "film9.ts"
private const val CACHE_BYTES = "demuxer-max-bytes"
private const val SMALL_CACHE = "32KiB"
private val bounded =
	mapOf(CACHE_BYTES to SMALL_CACHE, "demuxer-max-back-bytes" to "0", "demuxer-donate-buffer" to "no")

class RestBufferJvmTest {
	// line/forward-limit
	@Test
	fun aLiveBufferSettlesNearTheRequestedLead() =
		playback {
			segments()
			val playlist = directory.resolve("film.m3u8")
			val broadcast = playlist.readText().replace("#EXT-X-ENDLIST", "")
			playlist.writeText(broadcast.replace("#EXTM3U", "#EXTM3U\n#EXT-X-START:TIME-OFFSET=0,PRECISE=YES"))
			val target = 3.0
			engine.setLiveSync(LiveSyncOptions(forwardBuffer = target))
			RestStream(directory).use { stream ->
				startStream(stream)
				assertTrue(engine.isLive())
				val leads =
					(2..5).map { second ->
						expect("live second $second") { second in frames }
						engine.buffered() - engine.currentTime()
					}
				assertTrue(leads.all { it in target - 1.0..target + 1.5 }, leads.toString())
			}
		}

	// line/back-limit
	@Test
	fun oldMediaMustBeFetchedAgainPastTheRetentionLimit() =
		playback(bounded) {
			segments()
			RestStream(directory).use { stream ->
				startStream(stream)
				engine.playbackRate(2.0)
				expect("past retention") { 7 in frames }
				engine.pause()
				val before = stream.requests.count { it == OLD_PIECE }
				assertTrue(before > 0)
				engine.currentTime(0.2)
				expect("old picture") { frames.last() == 0 }
				assertTrue(stream.requests.count { it == OLD_PIECE } > before, stream.requests.toString())
			}
		}

	// line/buffer-full, line/quota
	@Test
	fun aFullCacheFreesSpaceAndContinuesLoading() =
		playback(bounded) {
			segments()
			RestStream(directory).use { stream ->
				startStream(stream, playing = false)
				expect("full forward cache") { engine.flag("demuxer-cache-idle") }
				assertTrue(LATE_PIECE !in stream.requests, stream.requests.toString())
				engine.playbackRate(2.0)
				engine.play()
				expect("loading past capacity") { 10 in frames }
				assertTrue(LATE_PIECE in stream.requests && 9 in frames, stream.requests.toString())
			}
		}

	// line/eviction-clock
	@Test
	fun evictingOldMediaNeverRewindsTheClock() =
		playback(bounded) {
			val times = CopyOnWriteArrayList<Double>()
			engine.on(CanonicalBackendEvent.TIME_UPDATE) { if (it is Double) times += it }
			segments()
			RestStream(directory).use { stream ->
				startStream(stream)
				engine.playbackRate(2.0)
				expect("several cache turnovers") { 10 in frames }
				val samples = times.toList()
				assertTrue(samples.first() < 1 && samples.last() > 9, samples.toString())
				assertTrue(samples.zipWithNext().all { (before, after) -> after >= before }, samples.toString())
			}
		}
}
