// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import android.content.BroadcastReceiver
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.database.ContentObserver
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.Display
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.merge
import tv.nomercy.player.core.ports.AudioCapabilitiesSource

/** Every moment at which Android may answer differently. Each collector has its own registrations. */
internal class AndroidDeviceChanges(
	private val context: Context,
	private val newSink: () -> AudioCapabilitiesSource,
) : DeviceChanges {
	private val main = Handler(Looper.getMainLooper())

	override fun changes(): Flow<Unit> =
		listOfNotNull(outputs(), screen(), heat(), powerSaving(), memory(), surround(), calls(), mixer())
			.merge()
			.conflate()

	private fun outputs(): Flow<Unit> =
		callbackFlow {
			val sink: AudioCapabilitiesSource = newSink()
			sink.listen { trySend(Unit) }
			awaitClose { sink.stopListening() }
		}

	private fun screen(): Flow<Unit>? =
		context.getSystemService(DisplayManager::class.java)?.let { displays ->
			callbackFlow {
				val listener =
					object : DisplayManager.DisplayListener {
						override fun onDisplayAdded(displayId: Int) = Unit

						override fun onDisplayRemoved(displayId: Int) = Unit

						override fun onDisplayChanged(displayId: Int) {
							if (displayId == Display.DEFAULT_DISPLAY) trySend(Unit)
						}
					}
				displays.registerDisplayListener(listener, main)
				awaitClose { displays.unregisterDisplayListener(listener) }
			}
		}

	private fun heat(): Flow<Unit>? =
		context.getSystemService(PowerManager::class.java)?.let { power ->
			callbackFlow {
				val listener = PowerManager.OnThermalStatusChangedListener { trySend(Unit) }
				power.addThermalStatusListener(listener)
				awaitClose { power.removeThermalStatusListener(listener) }
			}
		}

	private fun powerSaving(): Flow<Unit> =
		callbackFlow {
			val receiver =
				object : BroadcastReceiver() {
					override fun onReceive(
						context: Context,
						intent: Intent,
					) {
						trySend(Unit)
					}
				}
			context.registerReceiver(receiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
			awaitClose { context.unregisterReceiver(receiver) }
		}

	private fun memory(): Flow<Unit> =
		callbackFlow {
			val callbacks =
				object : ComponentCallbacks2 {
					override fun onTrimMemory(level: Int) {
						trySend(Unit)
					}

					@Deprecated("Android calls it on versions before the memory levels.")
					override fun onLowMemory() {
						trySend(Unit)
					}

					override fun onConfigurationChanged(newConfig: Configuration) = Unit
				}
			context.registerComponentCallbacks(callbacks)
			awaitClose { context.unregisterComponentCallbacks(callbacks) }
		}

	private fun surround(): Flow<Unit> =
		callbackFlow {
			val observer =
				object : ContentObserver(main) {
					override fun onChange(selfChange: Boolean) {
						trySend(Unit)
					}
				}
			context.contentResolver.registerContentObserver(Settings.Global.getUriFor(SURROUND_KEY), false, observer)
			awaitClose { context.contentResolver.unregisterContentObserver(observer) }
		}

	private fun calls(): Flow<Unit>? {
		if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
		return context.getSystemService(AudioManager::class.java)?.let { audio ->
			callbackFlow {
				val listener = AudioManager.OnModeChangedListener { trySend(Unit) }
				audio.addOnModeChangedListener(context.mainExecutor, listener)
				awaitClose { audio.removeOnModeChangedListener(listener) }
			}
		}
	}

	private fun mixer(): Flow<Unit>? {
		if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return null
		return context.getSystemService(AudioManager::class.java)?.let { audio ->
			callbackFlow {
				val listener = AudioManager.OnPreferredMixerAttributesChangedListener { _, _, _ -> trySend(Unit) }
				audio.addOnPreferredMixerAttributesChangedListener(context.mainExecutor, listener)
				awaitClose { audio.removeOnPreferredMixerAttributesChangedListener(listener) }
			}
		}
	}
}
