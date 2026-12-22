// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

@androidx.annotation.OptIn(UnstableApi::class)
class FrameEffectRendererTest {
	@Test
	fun onlyClearSdrFitsTheFrameEffect() {
		val hd =
			Format
				.Builder()
				.setSampleMimeType(MimeTypes.VIDEO_H264)
				.setWidth(1920)
				.setHeight(1080)
				.build()
		assertTrue(canProcessFrame(hd))
		assertFalse(canProcessFrame(hd.buildUpon().setCryptoType(C.CRYPTO_TYPE_FRAMEWORK).build()))
		assertFalse(
			canProcessFrame(
				hd
					.buildUpon()
					.setWidth(3840)
					.setHeight(2160)
					.build(),
			),
		)
		assertFalse(canProcessFrame(hd.buildUpon().setHeight(Format.NO_VALUE).build()))
		assertFalse(canProcessFrame(hd.buildUpon().setSampleMimeType(MimeTypes.VIDEO_DOLBY_VISION).build()))
		for (transfer in listOf(C.COLOR_TRANSFER_HLG, C.COLOR_TRANSFER_ST2084)) {
			val hdr = ColorInfo.Builder().setColorTransfer(transfer).build()
			assertFalse(canProcessFrame(hd.buildUpon().setColorInfo(hdr).build()))
		}
	}

	private fun decoder(name: String): MediaCodecInfo =
		MediaCodecInfo.newInstance(
			name,
			MimeTypes.VIDEO_H264,
			MimeTypes.VIDEO_H264,
			null,
			false,
			true,
			false,
			false,
			false,
		)

	@Test
	fun preferSupportedPlatformAvcForGoldfishAndPreserveFallbacks() {
		val format =
			Format
				.Builder()
				.setSampleMimeType(MimeTypes.VIDEO_H264)
				.setWidth(1920)
				.setHeight(1080)
				.build()
		val goldfish = decoder("c2.goldfish.h264.decoder")
		val other = decoder("vendor.decoder")
		val avc = decoder("c2.android.avc.decoder")
		val codecs = listOf(goldfish, other, avc)
		assertEquals(listOf(avc, goldfish, other), frameEffectDecoders(codecs, format, false) { it === avc })
		assertEquals(listOf(goldfish, other, avc), codecs)
		assertSame(codecs, frameEffectDecoders(codecs, format, false) { false })
	}

	@Test
	fun leaveProtectedUnsupportedAndPhysicalDecoderChoicesUntouched() {
		val hd =
			Format
				.Builder()
				.setSampleMimeType(MimeTypes.VIDEO_H264)
				.setWidth(1280)
				.setHeight(720)
				.build()
		val goldfish = decoder("c2.goldfish.h264.decoder")
		val avc = decoder("c2.android.avc.decoder")
		val other = decoder("vendor.decoder")
		val codecs = listOf(goldfish, avc)

		fun unchanged(
			options: List<MediaCodecInfo>,
			format: Format = hd,
			secure: Boolean = false,
		) {
			assertSame(options, frameEffectDecoders(options, format, secure) { error("Unexpected codec probe") })
		}
		unchanged(emptyList())
		unchanged(listOf(goldfish, other))
		unchanged(listOf(other, goldfish, avc))
		unchanged(listOf(avc, goldfish))
		unchanged(codecs, secure = true)
		unchanged(codecs, hd.buildUpon().setCryptoType(C.CRYPTO_TYPE_FRAMEWORK).build())
		unchanged(codecs, hd.buildUpon().setSampleMimeType(MimeTypes.VIDEO_H265).build())
		unchanged(codecs, hd.buildUpon().setWidth(3840).build())
	}

	@Test
	fun waitForTheNextProcessedFrameOnlyAfterASeek() {
		val buffer = SeekPreroll()
		buffer.reset(joining = false)
		assertTrue(buffer.ready(true, 0))
		buffer.frameAvailable()
		buffer.reset(joining = false)
		buffer.frameAvailable()
		assertFalse(buffer.ready(false, 10))
		assertFalse(buffer.ready(true, 500))
		buffer.frameAvailable()
		assertFalse(buffer.ready(false, 501))
		assertTrue(buffer.ready(true, 502))
		assertTrue(buffer.ready(true, 503))
	}

	@Test
	fun repeatedSeeksDiscardBothTheOldPictureAndTheOldTimeout() {
		val buffer = SeekPreroll()
		buffer.reset(joining = false)
		buffer.reset(joining = false)
		buffer.frameAvailable()
		assertFalse(buffer.ready(true, 100))
		buffer.reset(joining = false)
		buffer.frameAvailable()
		assertFalse(buffer.ready(true, 201))
		assertFalse(buffer.ready(true, 200 + SeekPreroll.MAX_WAIT_MS))
		assertTrue(buffer.ready(true, 201 + SeekPreroll.MAX_WAIT_MS))
		assertTrue(buffer.ready(true, 1000))
		assertFalse(buffer.ready(false, 1001))
	}

	@Test
	fun onlyTheFirstProcessedFrameCanOverlapASubmittedSuccessor() {
		val preroll = SeekPreroll()
		preroll.reset(false)
		preroll.reset(false)
		assertFalse(preroll.hasFirstFrame)
		preroll.frameAvailable()
		assertTrue(preroll.hasFirstFrame)
		assertFalse(preroll.ready(true, 10))
		preroll.reset(false)
		assertFalse(preroll.hasFirstFrame)
		preroll.frameAvailable()
		preroll.frameAvailable()
		assertFalse(preroll.hasFirstFrame)
		assertTrue(preroll.ready(true, 11))
	}

	@Test
	fun joiningAndAlreadyBufferedStreamsDoNotWait() {
		val buffer = SeekPreroll()
		buffer.reset(joining = false)
		buffer.reset(joining = true)
		assertTrue(buffer.ready(true, 0))
		buffer.reset(joining = false)
		repeat(3) { buffer.frameAvailable() }
		assertTrue(buffer.ready(true, 1))
	}
}
