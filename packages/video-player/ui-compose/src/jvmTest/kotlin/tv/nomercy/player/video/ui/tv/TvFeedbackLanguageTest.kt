// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.tv

import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.ItemChange
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.ui.chrome.ChromeMessageChannel
import tv.nomercy.player.video.ui.chrome.ChromeTranslations
import tv.nomercy.player.video.ui.chrome.RecordingVideoBackend
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TvFeedbackLanguageTest {
	@Test
	fun everyLanguageOffersBothLocalizedSkipActions() {
		val english = tvChromeStrings("en")
		val untranslated =
			ChromeTranslations.available.filter { locale ->
				val words = tvChromeStrings(locale)
				val fallback = words.skipIntro == english.skipIntro || words.skipOutro == english.skipOutro
				locale != "en" && fallback
			}
		assertEquals(emptyList(), untranslated)
		assertEquals("Passer le générique", tvChromeStrings("fr-CA").skipOutro)
		assertEquals("略過片頭", tvChromeStrings("zh-TW").skipIntro)
	}

	@Test
	fun firstPictureClearsLoadingBeforeTimeOrPlaybackAdvances() {
		val player = NMVideoPlayer(RecordingVideoBackend())
		val channel = ChromeMessageChannel()
		val words = tvChromeStrings("nl")
		val subscriptions = channel.subscribeToPlayback(player, words)
		try {
			player.emit(CoreEvents.Item, ItemChange(item = null, index = 1))
			assertEquals(words.loading, channel.message?.text)
			player.emit(CoreEvents.FirstFrame, Unit)
			assertNull(channel.message)
			channel.timed(words.language)
			player.emit(CoreEvents.FirstFrame, Unit)
			assertEquals(words.language, channel.message?.text)
		} finally {
			subscriptions.forEach { it.dispose() }
		}
	}
}
