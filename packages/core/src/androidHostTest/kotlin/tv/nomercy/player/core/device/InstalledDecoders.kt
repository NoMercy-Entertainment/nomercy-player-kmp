// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import android.media.MediaCodecInfo.CodecCapabilities
import android.media.MediaCodecInfo.CodecProfileLevel
import android.media.MediaFormat
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import org.robolectric.shadows.MediaCodecInfoBuilder
import org.robolectric.shadows.ShadowMediaCodecList

/** The decoders of the device under test. */
@OptIn(UnstableApi::class)
internal object InstalledDecoders {
	/** The platform reads its list of decoders once, so a test starts and ends with this. */
	fun forget() {
		ShadowMediaCodecList.reset()
		MediaCodecUtil.clearDecoderInfoCache()
	}

	/** [largest] is the largest picture; the level limits size and speed together. */
	fun video(
		mime: String,
		profile: Int,
		level: Int,
		isChip: Boolean = true,
		largest: Pair<Int, Int> = 1920 to 1088,
	) = install(MediaFormat.createVideoFormat(mime, largest.first, largest.second), profile, level, isChip)

	fun sound(
		mime: String,
		profile: Int = 0,
	) = install(MediaFormat.createAudioFormat(mime, 48_000, 2), profile, level = 0, isChip = true)

	private fun install(
		format: MediaFormat,
		profile: Int,
		level: Int,
		isChip: Boolean,
	) {
		val listed = CodecProfileLevel()
		listed.profile = profile
		listed.level = level
		val capabilities =
			MediaCodecInfoBuilder.CodecCapabilitiesBuilder
				.newBuilder()
				.setMediaFormat(format)
				.setProfileLevels(arrayOf(listed))
		if (format.containsKey(MediaFormat.KEY_WIDTH)) {
			capabilities.setColorFormats(intArrayOf(CodecCapabilities.COLOR_FormatYUV420Flexible))
		}
		ShadowMediaCodecList.addCodec(
			MediaCodecInfoBuilder
				.newBuilder()
				.setName("c2.test.${format.getString(MediaFormat.KEY_MIME)}.$profile")
				.setIsHardwareAccelerated(isChip)
				.setIsSoftwareOnly(!isChip)
				.setCapabilities(capabilities.build())
				.build(),
		)
	}
}
