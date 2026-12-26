// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StandbySwapTest {
	@Test
	fun theSeekThatWasPrerolledSwaps() {
		assertTrue(StandbySwap.matches(prerolledMs = 142_058L, requestedMs = 142_058L))
	}

	@Test
	fun aSeekRoundedDifferentlyStillSwaps() {
		assertTrue(StandbySwap.matches(prerolledMs = 142_058L, requestedMs = 142_057L))
	}

	@Test
	fun aSeekSomewhereElseDecodesInstead() {
		assertFalse(StandbySwap.matches(prerolledMs = 142_058L, requestedMs = 150_000L))
	}

	@Test
	fun nothingPrerolledNeverSwaps() {
		assertFalse(StandbySwap.matches(prerolledMs = null, requestedMs = 142_058L))
	}

	@Test
	fun theNextEpisodeLoadedWhereItWasPrerolledSwaps() {
		assertTrue(StandbySwap.matchesSource(EPISODE_TWO, 90_120L, EPISODE_TWO, 90_100L))
	}

	@Test
	fun anotherEpisodeAtTheSameSecondLoadsFresh() {
		assertFalse(StandbySwap.matchesSource(EPISODE_TWO, 90_120L, EPISODE_THREE, 90_120L))
	}

	@Test
	fun aSeekToTheEndWithTheNextEpisodeReadyEndsAtOnce() {
		assertTrue(StandbySwap.endsIntoNextSource(EPISODE_TWO, EPISODE_ONE, 1_506_000L, 1_506_088L))
	}

	@Test
	fun aSeekShortOfTheEndStillSeeks() {
		assertFalse(StandbySwap.endsIntoNextSource(EPISODE_TWO, EPISODE_ONE, 1_506_000L, 1_404_820L))
	}

	@Test
	fun aSeekToTheEndWithNothingPrerolledStillSeeks() {
		assertFalse(StandbySwap.endsIntoNextSource(null, EPISODE_ONE, 1_506_000L, 1_506_088L))
	}

	@Test
	fun aStandbyForThisEpisodeDoesNotEndIt() {
		assertFalse(StandbySwap.endsIntoNextSource(EPISODE_ONE, EPISODE_ONE, 1_506_000L, 1_506_088L))
	}

	@Test
	fun aNextEpisodeSwapPlaysAtOnceWhenTheOldOneWasPlaying() {
		assertTrue(StandbySwap.playsOnLoadSwap(previousPlayWhenReady = true, startsFresh = true))
	}

	@Test
	fun aNextEpisodeSwapStaysPausedWhenTheOldOneWasPaused() {
		assertFalse(StandbySwap.playsOnLoadSwap(previousPlayWhenReady = false, startsFresh = true))
	}

	@Test
	fun aLoadThatIsNotAFreshStartDoesNotPlayOnItsOwn() {
		assertFalse(StandbySwap.playsOnLoadSwap(previousPlayWhenReady = true, startsFresh = false))
	}

	@Test
	fun theOldEngineStopsOnlyAfterTheNewOnePlaysAndShows() {
		val events: MutableList<String> = mutableListOf()
		StandbySwap.handOver(
			startNew = { events += "new plays" },
			showNew = { events += "new shown" },
			stopOld = { events += "old stops" },
		)
		assertEquals(listOf("new plays", "new shown", "old stops"), events)
	}

	@Test
	fun aStandbyForNoSourceNeverSwaps() {
		assertFalse(StandbySwap.matchesSource(null, 0L, null, 0L))
	}

	@Test
	fun theNextEpisodeWaitsUntilThePlayingOneHasItsBuffer() {
		assertFalse(StandbySwap.canPrepareBeside(ready = false, loading = false))
		assertFalse(StandbySwap.canPrepareBeside(ready = true, loading = true))
		assertTrue(StandbySwap.canPrepareBeside(ready = true, loading = false))
	}

	@Test
	fun aStallWithMediaBufferedMeansTheDeviceCannotHoldTwoEngines() {
		assertTrue(starves())
	}

	@Test
	fun aSeekASlowNetworkAndAnIdleStandbyDoNotBlameTheSecondEngine() {
		assertFalse(starves(sought = true))
		assertFalse(starves(bufferedMs = 200L))
		assertFalse(starves(preparing = false))
		assertFalse(starves(stalled = false))
	}

	@Test
	fun onlyASecondStallTurnsTheSecondEngineOff() {
		assertTrue(StandbySwap.holdsTwoEngines(stalls = 0))
		assertTrue(StandbySwap.holdsTwoEngines(stalls = 1))
		assertFalse(StandbySwap.holdsTwoEngines(stalls = 2))
	}

	@Test
	fun aPictureIsOnlyMissedWithMediaInTheBuffer() {
		assertFalse(StandbySwap.hasMediaToShow(bufferedMs = 0L))
		assertTrue(StandbySwap.hasMediaToShow(bufferedMs = 6_000L))
	}

	private fun starves(
		preparing: Boolean = true,
		stalled: Boolean = true,
		sought: Boolean = false,
		bufferedMs: Long = 20_000L,
	): Boolean = StandbySwap.starvesPlayback(preparing, stalled, sought, bufferedMs)
}

private const val EPISODE_ONE = "https://media.example.test/show/S01E01/S01E01.m3u8"
private const val EPISODE_TWO = "https://media.example.test/show/S01E02/S01E02.m3u8"
private const val EPISODE_THREE = "https://media.example.test/show/S01E03/S01E03.m3u8"
