// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.content.Context
import android.media.AudioRouting
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioOutput
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.AudioTrackAudioOutputProvider
import androidx.media3.exoplayer.audio.ForwardingAudioOutput
import androidx.media3.exoplayer.audio.ForwardingAudioOutputProvider

@OptIn(UnstableApi::class)
internal class RoutedAudioTracks(
	context: Context,
) {
	@Volatile
	var track: AudioTrack? = null
		private set

	var changed: () -> Unit = {}

	private val tracks = AudioTrackAudioOutputProvider.Builder(context).build()
	val provider: AudioOutputProvider =
		object : ForwardingAudioOutputProvider(tracks) {
			override fun getAudioOutput(config: AudioOutputProvider.OutputConfig): AudioOutput {
				val output = tracks.getAudioOutput(config)
				val built = output.audioTrack
				val listener = AudioRouting.OnRoutingChangedListener { changed() }
				track = built
				built.addOnRoutingChangedListener(listener, Handler(Looper.getMainLooper()))
				return object : ForwardingAudioOutput(output) {
					override fun release() {
						built.removeOnRoutingChangedListener(listener)
						if (track === built) track = null
						super.release()
					}
				}
			}
		}
}
