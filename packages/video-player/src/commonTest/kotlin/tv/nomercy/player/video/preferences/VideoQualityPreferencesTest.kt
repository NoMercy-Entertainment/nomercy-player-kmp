// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.preferences

import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.ports.QualityLevel
import tv.nomercy.player.testing.FakeVideoBackend
import tv.nomercy.player.video.QualityRequest
import tv.nomercy.player.video.VideoEvents
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

internal class VideoQualityPreferencesTest : VideoPreferencesScene() {
	// Auto is a choice, not the absence of one.
	@Test
	fun goingBackToAutoIsRememberedRatherThanReadAsNothingSaved() =
		runTest {
			val rig: Rig = rig()
			rig.backend.levels = listOf(fullHd, hd)
			rig.player.quality(fullHd)
			rig.plugin.awaitWrites()
			rig.player.quality(null)
			rig.plugin.awaitWrites()

			// Straight at the backend, so the next item starting out pinned is not
			// itself recorded as a choice — going through the player would save
			// 1080p again and the restore would be reading back the wrong write.
			rig.backend.quality(fullHd)
			rig.plugin.restore()

			assertNull(rig.player.quality(), "the pin before the Auto came back, so Auto was stored as nothing")
		}

	// The engine applies a pick on its own thread, so its answer is the OLD rung
	// for a moment after the viewer chose. This backend models that gap.
	private class SlowApplyBackend : FakeVideoBackend() {
		private var applied: QualityLevel? = null
		private var pending: QualityLevel? = null
		private var hasPending: Boolean = false

		override fun quality(): QualityLevel? = applied

		override fun quality(level: QualityLevel?) {
			pending = level
			hasPending = true
		}

		fun settle() {
			if (hasPending) applied = pending
			hasPending = false
		}

		fun startOn(level: QualityLevel) {
			applied = level
		}

		fun startNextItem() {
			applied = null
			pending = null
			hasPending = false
		}
	}

	@Test
	fun aPickIsSavedAsAskedNotAsTheEngineStillReportsIt() =
		runTest {
			val backend = SlowApplyBackend()
			val rig: Rig = rig(backend = backend)
			backend.levels = listOf(fullHd, hd)
			backend.startOn(hd)
			rig.player.quality(fullHd)
			rig.plugin.awaitWrites()
			backend.settle()

			// The ladder is announced again after the switch, which asks the plugin to restore.
			rig.plugin.restore()
			backend.settle()

			assertEquals(1080, rig.player.quality()?.height, "the restore put the previous pick back over the new one")
		}

	@Test
	fun aPickCarriesToTheNextItemOfTheQueue() =
		runTest {
			val backend = SlowApplyBackend()
			val rig: Rig = rig(backend = backend)
			backend.levels = listOf(fullHd, hd)
			rig.player.quality(fullHd)
			rig.plugin.awaitWrites()
			backend.settle()

			backend.startNextItem()
			rig.plugin.restore()
			backend.settle()

			assertEquals(1080, rig.player.quality()?.height, "the next item started on its own pick, not the viewer's")
		}

	// No engine pins a rung its ladder does not hold: each falls back to Auto.
	@Test
	fun aPickTheLadderDoesNotHoldKeepsTheSavedPick() =
		runTest {
			val rig: Rig = rig()
			rig.backend.levels = listOf(fullHd, hd)
			rig.player.quality(hd)
			rig.plugin.awaitWrites()

			rig.player.quality(ultraHd)
			rig.plugin.awaitWrites()

			// Straight at the backend, so the refused pick is not what is read back.
			rig.backend.quality(null)
			rig.plugin.restore()

			assertEquals(HD_HEIGHT, rig.player.quality()?.height, "a refused pick replaced the saved one")
		}

	@Test
	fun aRequestNamingARungPastTheLadderKeepsTheSavedPick() =
		runTest {
			val rig: Rig = rig()
			rig.backend.levels = listOf(fullHd, hd)
			rig.player.quality(hd)
			rig.plugin.awaitWrites()

			rig.player.emit(VideoEvents.QualityRequested, QualityRequest(OUT_OF_RANGE_RUNG))
			rig.plugin.awaitWrites()

			rig.backend.quality(null)
			rig.plugin.restore()

			assertEquals(HD_HEIGHT, rig.player.quality()?.height, "a rung past the ladder replaced the saved pick")
		}

	@Test
	fun aPinnedRungComesBackByHeightSoADifferentLadderStillMatches() =
		runTest {
			val rig: Rig = rig()
			rig.backend.levels = listOf(fullHd, hd)
			rig.player.quality(hd)
			rig.plugin.awaitWrites()

			// The same rungs as the device would describe them after a codec change,
			// and in the other order. A saved descriptor matches neither, and index
			// one is now 1080p.
			rig.backend.levels = listOf(hd.copy(bitrate = 3_000_000, codec = "hvc1"), fullHd.copy(bitrate = 9_000_000))
			rig.plugin.restore()

			assertEquals(HD_HEIGHT, rig.player.quality()?.height, "the rung was matched on the whole descriptor")
		}
}

private const val HD_HEIGHT = 720
private val fullHd = QualityLevel(height = 1080, bitrate = 6_000_000, codec = "avc1")
private val hd = QualityLevel(height = HD_HEIGHT, bitrate = 2_500_000, codec = "avc1")
private val ultraHd = QualityLevel(height = 2160, bitrate = 16_000_000, codec = "hvc1")
private const val OUT_OF_RANGE_RUNG = 7
