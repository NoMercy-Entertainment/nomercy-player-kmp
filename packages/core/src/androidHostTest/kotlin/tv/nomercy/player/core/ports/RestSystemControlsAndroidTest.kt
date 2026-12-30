// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import androidx.media3.common.DeviceInfo
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class RestSystemControlsAndroidTest {
	// system-media/allowed-actions
	@Test
	fun aSessionWithOnlyPlayAndPauseDoesNotOfferSkippingOrStopping() {
		val player = TransportSimpleBasePlayer()
		player.setNowPlaying(NowPlaying("First"))
		player.setActions(TransportActions(onPlay = {}, onPause = {}))
		val controls =
			listOf(
				Player.COMMAND_PLAY_PAUSE,
				Player.COMMAND_STOP,
				Player.COMMAND_SEEK_TO_NEXT,
				Player.COMMAND_SEEK_TO_PREVIOUS,
				Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
				Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
				Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
				Player.COMMAND_SEEK_BACK,
				Player.COMMAND_SEEK_FORWARD,
			)

		assertEquals(listOf(Player.COMMAND_PLAY_PAUSE), controls.filter(player::isCommandAvailable))
	}

	// system-media/local-volume
	@Test
	fun localPlaybackLeavesVolumeAdjustmentToTheDevice() {
		val player = TransportSimpleBasePlayer()
		player.setActions(TransportActions(onVolumeStep = {}, isVolumeRemote = { false }))

		assertEquals(DeviceInfo.PLAYBACK_TYPE_LOCAL, player.deviceInfo.playbackType)
		assertFalse(player.isCommandAvailable(Player.COMMAND_ADJUST_DEVICE_VOLUME_WITH_FLAGS))
		assertFalse(player.isCommandAvailable(Player.COMMAND_SET_DEVICE_VOLUME_WITH_FLAGS))
	}
}
