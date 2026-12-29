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
import android.media.Spatializer
import android.media.Spatializer.OnSpatializerStateChangedListener
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowAudioManager
import java.util.concurrent.Executor

/** Announces that spatial sound is turned on; the stock class asks a service that a test does not have. */
@Implements(Spatializer::class, minSdk = 33)
class AnnouncingSpatializer {
	private val listeners = mutableSetOf<OnSpatializerStateChangedListener>()

	val listenerCount: Int get() = listeners.size

	@Implementation
	fun addOnSpatializerStateChangedListener(
		executor: Executor,
		listener: OnSpatializerStateChangedListener,
	) {
		executors += executor
		listeners += listener
	}

	val executors: MutableList<Executor> = mutableListOf()

	@Implementation
	fun removeOnSpatializerStateChangedListener(listener: OnSpatializerStateChangedListener) {
		listeners -= listener
	}

	fun turnOn(platform: Spatializer) = listeners.forEach { it.onSpatializerEnabledChanged(platform, true) }
}

/** Announces a call and another mixer, as Android 14 does; the stock shadow announces neither. */
@Implements(AudioManager::class)
class AnnouncingAudio : ShadowAudioManager() {
	val executors: MutableList<Executor> = mutableListOf()
	private val modeListeners = mutableSetOf<OnModeChangedListener>()
	private val mixerListeners = mutableSetOf<OnPreferredMixerAttributesChangedListener>()

	private val onlySpatializer: Spatializer = Shadow.newInstanceOf(Spatializer::class.java)

	val listenerCount: Int get() = modeListeners.size + mixerListeners.size

	/** The platform makes one per call, and then a test cannot find the listeners again. */
	@Implementation
	fun getSpatializer(): Spatializer = onlySpatializer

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
		executors += executor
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
		executors += executor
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
