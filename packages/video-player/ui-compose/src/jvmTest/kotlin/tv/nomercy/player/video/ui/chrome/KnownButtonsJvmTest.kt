// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.chrome

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.video.FullscreenState
import tv.nomercy.player.video.ui.tv.TvChromeStrings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

@OptIn(ExperimentalTestApi::class)
internal class KnownButtonsJvmTest : ChromeControlsScene() {
	// access-and-input/button-enter
	@Test
	fun enterOnPlayStartsTheMovieExactlyOnce() =
		runComposeUiTest {
			val player = mount(playing = false)
			val changes = mutableListOf<PlayState>()
			runOnIdle {
				player.on(CoreEvents.Play) { changes += PlayState.PLAYING }
				player.on(CoreEvents.Pause) { changes += PlayState.PAUSED }
			}
			val play = onNodeWithTag(PLAY_PAUSE_TAG)
			play.requestFocus()
			settle()
			play.assertIsFocused().performKeyInput { pressKey(Key.Enter) }
			settle()
			assertEquals(listOf(PlayState.PLAYING), changes)
			assertEquals(PlayState.PLAYING, player.state().playState)
		}

	// access-and-input/button-space
	@Test
	fun spaceOnFullscreenExpandsThePictureWithoutPausing() =
		runComposeUiTest {
			val player = mount()
			val fullscreen = onNodeWithTag(FULLSCREEN_TAG)
			fullscreen.requestFocus()
			settle()
			fullscreen.assertIsFocused().performKeyInput { pressKey(Key.Spacebar) }
			settle()
			assertEquals(FullscreenState.ON, player.fullscreen())
			assertEquals(PlayState.PLAYING, player.state().playState)
		}

	// access-and-input/last-item
	@Test
	fun advancingToTheLastEpisodeDisablesNext() =
		runComposeUiTest {
			val player = mount()
			val next = onNodeWithTag(NEXT_TAG)
			next.assertIsEnabled().performClick()
			settle()
			assertEquals(items().last().id, player.state().item?.id)
			next.assertIsNotEnabled()
		}

	// access-and-input/disabled
	@Test
	fun disabledNextRejectsKeyboardFocusAndClicks() =
		runComposeUiTest {
			val player = mount()
			val next = onNodeWithTag(NEXT_TAG)
			var advances = 0
			runOnIdle { player.on(CoreEvents.BeforeNext) { advances++ } }
			next.performClick()
			settle()
			assertEquals(1, advances)
			next.assertIsNotEnabled()
			val play = onNodeWithTag(PLAY_PAUSE_TAG)
			play.requestFocus()
			settle()
			play.assertIsFocused()
			play.performKeyInput { pressKey(Key.Tab) }
			settle()
			next.assert(isFocused().not())
			next.assert(SemanticsMatcher.keyNotDefined(SemanticsActions.RequestFocus))
			next.performMouseInput { click() }
			settle()
			next.assert(isFocused().not())
			assertEquals(1, advances)
			assertEquals(items().last().id, player.state().item?.id)
			assertEquals(PlayState.PLAYING, player.state().playState)
		}

	// access-and-input/menu-expanded
	@Test
	fun settingsOffersCollapseOnlyWhileItsMenuIsOpen() =
		runComposeUiTest {
			mount()
			val settings = onNodeWithTag(SETTINGS_TAG)
			val expand = SemanticsMatcher.keyIsDefined(SemanticsActions.Expand)
			val collapse = SemanticsMatcher.keyIsDefined(SemanticsActions.Collapse)
			settings.assert(expand and collapse.not())
			pressSettings()
			settings.assert(collapse and expand.not())
			pressSettings()
			settings.assert(expand and collapse.not())
		}

	private fun ComposeUiTest.muteButton() = onNode(hasAnyAncestor(hasTestTag(VOLUME_TAG)) and hasClickAction())

	// access-and-input/stale-button
	@Test
	fun aVisibleMuteButtonRespectsACommandRevokedAfterItWasDrawn() =
		runComposeUiTest {
			val player = mount()
			val mute = muteButton()
			mute.assertIsEnabled()
			var refused = 0
			runOnIdle {
				player.on(CoreEvents.BeforeMute) { it.preventDefault() }
				player.on(CoreEvents.MutePrevented) { refused++ }
			}
			mute.performClick()
			settle()
			assertEquals(1, refused)
			assertEquals(false, player.state().muted)
		}

	// access-and-input/mute-name
	@Test
	fun theMuteButtonAnnouncesTheActionThatWillHappenNext() =
		runComposeUiTest {
			val strings = TvChromeStrings()
			val player = mount(strings = strings)
			val volume = muteButton()
			val description = SemanticsProperties.ContentDescription
			val audible = volume.fetchSemanticsNode().config[description]
			volume.assertContentDescriptionEquals(strings.mute).performClick()
			settle()
			assertEquals(true, player.state().muted)
			assertNotEquals(audible, volume.fetchSemanticsNode().config[description])
			volume.assertContentDescriptionEquals(strings.unmute).performClick()
			settle()
			assertEquals(false, player.state().muted)
			volume.assertContentDescriptionEquals(strings.mute)
		}
}
