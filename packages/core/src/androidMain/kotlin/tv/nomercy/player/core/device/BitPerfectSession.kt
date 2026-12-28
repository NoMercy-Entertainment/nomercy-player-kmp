// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import android.annotation.TargetApi
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.AudioTrack
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Asks the system for the exact format of the one engine that is heard, and tells what came of it. */
@TargetApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
internal class BitPerfectSession(
	context: Context,
	onFailure: (RuntimeException) -> Unit,
) {
	private val music: AudioAttributes =
		AudioAttributes
			.Builder()
			.setUsage(AudioAttributes.USAGE_MEDIA)
			.setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
			.build()

	private val manager: AudioManager = context.getSystemService(AudioManager::class.java)
	private val planned = AndroidSoundRoute(manager, music, isBluetoothChosen = false)

	/** Null on a version of the platform that always mixes. */
	private val mixer: BitPerfectMixer? =
		if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
			null
		} else {
			BitPerfectMixer(manager, music, onFailure)
		}

	// The main thread and the playback threads of both engines all tell what changed.
	private val lock = Any()
	private val engines: MutableList<EngineSound> = mutableListOf()
	private var heard: EngineSound? = null
	private var isWished: Boolean = true
	private var isFading: Boolean = false
	private var isFocusLost: Boolean = false

	private val states =
		MutableStateFlow(BitPerfectState(isWished, bitPerfectReason(isWished, mixer?.route(null), sound = null)))
	val state: StateFlow<BitPerfectState> = states.asStateFlow()

	private val otherSound =
		object : AudioManager.AudioPlaybackCallback() {
			override fun onPlaybackConfigChanged(configs: List<AudioPlaybackConfiguration>) = changed()
		}

	private val mixerChange =
		mixer?.let { AudioManager.OnPreferredMixerAttributesChangedListener { _, _, _ -> changed() } }

	init {
		mixerChange?.let { listener ->
			manager.addOnPreferredMixerAttributesChangedListener(context.mainExecutor, listener)
			manager.registerAudioPlaybackCallback(otherSound, Handler(Looper.getMainLooper()))
		}
	}

	fun newEngine(isEqualized: () -> Boolean): EngineSound =
		EngineSound(this, isEqualized).also { engine -> synchronized(lock) { engines += engine } }

	fun wish(isWished: Boolean) =
		synchronized(lock) {
			this.isWished = isWished
			changed()
		}

	fun fading(isFading: Boolean) =
		synchronized(lock) {
			this.isFading = isFading
			changed()
		}

	/** Sound of another app may play over this one until the focus is back, so nothing is claimed. */
	fun focusLost(isLost: Boolean) =
		synchronized(lock) {
			isFocusLost = isLost
			changed()
		}

	fun heard(engine: EngineSound) =
		synchronized(lock) {
			heard = engine
			changed()
		}

	/** Playing after a pause asks once more for what another app may have taken. */
	fun playing() =
		synchronized(lock) {
			mixer?.askAgain()
			changed()
		}

	fun dropped(engine: EngineSound) =
		synchronized(lock) {
			engines -= engine
			if (heard === engine) heard = null
			changed()
		}

	fun release() {
		mixerChange?.let { listener ->
			manager.removeOnPreferredMixerAttributesChangedListener(listener)
			manager.unregisterAudioPlaybackCallback(otherSound)
		}
		synchronized(lock) {
			engines.clear()
			heard = null
			changed()
		}
	}

	/** Whether the output can take a format that [matches] without mixing it. */
	fun takes(matches: (PcmFormat) -> Boolean): Boolean =
		synchronized(lock) {
			val route: BitPerfectRoute? = mixer?.route(device())
			route?.taken.orEmpty().any { format -> route.takes(format) && matches(format) }
		}

	/** Judges again. The request goes first, because the answer reads it back. */
	fun changed(): Unit =
		synchronized(lock) {
			val device: AudioDeviceInfo? = device()
			follow(device)
			val route: BitPerfectRoute? = mixer?.route(device)
			engines.forEach { engine -> engine.choosePath { format -> route.takes(format) } }
			val sound: PlayedSound? = heard?.played(sharedChanges())
			states.value = BitPerfectState(isWished, bitPerfectReason(isWished, route, sound))
		}

	private fun follow(device: AudioDeviceInfo?) {
		val held: BitPerfectMixer = mixer ?: return
		val isUsed: Boolean = isWished && !isFocusLost && heard?.isRunning == true
		if (!isUsed || held.isHeldElsewhere(device)) held.giveBack()
		val track: AudioTrack? = heard?.track?.takeIf { isUsed && !isFading }
		if (track != null && device != null) held.keep(device, track.format)
	}

	private fun device(): AudioDeviceInfo? = heard?.track?.routedDevice ?: planned.device()

	private fun BitPerfectRoute?.takes(format: PcmFormat): Boolean =
		isWished && this?.type == SoundOutputType.USB && format in taken

	private fun sharedChanges(): Set<BitPerfectReason> {
		val own: Int = engines.count { engine -> engine.track?.playState == AudioTrack.PLAYSTATE_PLAYING }
		return setOfNotNull(
			BitPerfectReason.CROSSFADE.takeIf { isFading },
			BitPerfectReason.OTHER_SOUND.takeIf { isFocusLost || manager.activePlaybackConfigurations.size > own },
		)
	}
}
