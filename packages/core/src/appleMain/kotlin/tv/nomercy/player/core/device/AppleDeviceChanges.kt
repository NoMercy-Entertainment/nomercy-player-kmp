// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import platform.AVFAudio.AVAudioSessionMediaServicesWereResetNotification
import platform.AVFAudio.AVAudioSessionRouteChangeNotification
import platform.AVFAudio.AVAudioSessionSpatialPlaybackCapabilitiesChangedNotification
import platform.AVFoundation.AVPlayerEligibleForHDRPlaybackDidChangeNotification
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSProcessInfoPowerStateDidChangeNotification
import platform.Foundation.NSProcessInfoThermalStateDidChangeNotification
import platform.darwin.NSObjectProtocol

/** The system says one of these when an answer of the host changed. */
private val CHANGE_NOTIFICATIONS: List<String> =
	listOfNotNull(
		AVPlayerEligibleForHDRPlaybackDidChangeNotification,
		AVAudioSessionRouteChangeNotification,
		AVAudioSessionSpatialPlaybackCapabilitiesChangedNotification,
		AVAudioSessionMediaServicesWereResetNotification,
		NSProcessInfoThermalStateDidChangeNotification,
		NSProcessInfoPowerStateDidChangeNotification,
	)

internal fun appleDeviceChanges(): Flow<Unit> =
	callbackFlow {
		val center: NSNotificationCenter = NSNotificationCenter.defaultCenter
		val observers: List<NSObjectProtocol> =
			CHANGE_NOTIFICATIONS.map { name ->
				center.addObserverForName(name, null, null) { trySend(Unit) }
			}
		awaitClose { observers.forEach(center::removeObserver) }
	}.conflate()
