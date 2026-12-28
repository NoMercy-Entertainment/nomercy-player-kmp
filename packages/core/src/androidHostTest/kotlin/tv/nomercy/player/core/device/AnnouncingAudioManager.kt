// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioManager.OnModeChangedListener
import android.media.AudioManager.OnPreferredMixerAttributesChangedListener
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAudioManager
import java.util.concurrent.Executor

/** Announces a call and another mixer, as Android 14 does; the stock shadow announces neither. */
@Implements(AudioManager::class)
class AnnouncingAudioManager : ShadowAudioManager() {
	private val modeListeners = mutableSetOf<OnModeChangedListener>()
	private val mixerListeners = mutableSetOf<OnPreferredMixerAttributesChangedListener>()

	val listenerCount: Int get() = modeListeners.size + mixerListeners.size

	@Implementation
	override fun setMode(mode: Int) {
		super.setMode(mode)
		modeListeners.forEach { listener -> listener.onModeChanged(mode) }
	}

	@Implementation
	fun addOnModeChangedListener(
		executor: Executor,
		listener: OnModeChangedListener,
	) {
		modeListeners += listener
	}

	@Implementation
	fun removeOnModeChangedListener(listener: OnModeChangedListener) {
		modeListeners -= listener
	}

	@Implementation
	fun addOnPreferredMixerAttributesChangedListener(
		executor: Executor,
		listener: OnPreferredMixerAttributesChangedListener,
	) {
		mixerListeners += listener
	}

	@Implementation
	fun removeOnPreferredMixerAttributesChangedListener(listener: OnPreferredMixerAttributesChangedListener) {
		mixerListeners -= listener
	}

	fun changeTheMixer(output: AudioDeviceInfo) {
		val music: AudioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()
		mixerListeners.forEach { listener -> listener.onPreferredMixerAttributesChanged(music, output, null) }
	}
}
