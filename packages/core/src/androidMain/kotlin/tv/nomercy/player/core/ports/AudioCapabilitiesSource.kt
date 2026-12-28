// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioCapabilities
import java.util.concurrent.CopyOnWriteArrayList

// What the audio route can take right now. The route changes while the app runs
// (a receiver wakes, the surround setting changes), so a source answers for the
// moment it is asked and says when the answer may have changed.
internal interface AudioCapabilitiesSource {
	fun supportsEncoding(encoding: Int): Boolean

	fun maxChannelCount(): Int

	// The question the audio sink itself asks before it sends a stream on undecoded.
	fun takesUntouched(format: Format): Boolean

	// Adds a listener. One source serves a backend's engines (the one on screen and
	// the standby), so several listeners share it.
	fun listen(onChanged: () -> Unit)

	// Drops every listener and the platform registration. The owner calls it once, on release.
	fun stopListening()
}

// The platform's answer, cached until the route changes (each ask is a binder call).
@OptIn(UnstableApi::class)
internal class SystemAudioCapabilitiesSource(
	private val context: Context,
) : AudioCapabilitiesSource {
	private val manager: AudioManager? = context.getSystemService(AudioManager::class.java)
	private val attributes: AudioAttributes =
		AudioAttributes
			.Builder()
			.setUsage(C.USAGE_MEDIA)
			.setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
			.build()

	@Volatile
	private var cached: AudioCapabilities? = null

	private var callback: AudioDeviceCallback? = null

	private val listeners: MutableList<() -> Unit> = CopyOnWriteArrayList()

	private fun capabilities(): AudioCapabilities =
		cached ?: AudioCapabilities.getCapabilities(context, attributes, null).also { cached = it }

	override fun supportsEncoding(encoding: Int): Boolean = capabilities().supportsEncoding(encoding)

	override fun maxChannelCount(): Int = capabilities().maxChannelCount

	override fun takesUntouched(format: Format): Boolean =
		capabilities().isPassthroughPlaybackSupported(format, attributes)

	override fun listen(onChanged: () -> Unit) {
		listeners += onChanged
		if (callback != null) return
		val registered: AudioManager = manager ?: return
		val created =
			object : AudioDeviceCallback() {
				override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) = changed()

				override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) = changed()

				private fun changed() {
					cached = null
					listeners.forEach { it() }
				}
			}
		callback = created
		registered.registerAudioDeviceCallback(created, Handler(Looper.getMainLooper()))
	}

	override fun stopListening() {
		listeners.clear()
		callback?.let { manager?.unregisterAudioDeviceCallback(it) }
		callback = null
	}
}
