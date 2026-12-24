// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

import android.app.ActivityManager
import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.OverlayEffect
import tv.nomercy.player.core.ports.VideoFramePreparation
import tv.nomercy.player.core.ports.VideoSampleTimes

private const val MOTION_CACHE_HEADROOM_BYTES = 128L * 1024 * 1024

@OptIn(UnstableApi::class)
internal class AssGlEffect(
	private val overlay: VideoAssOverlay,
) : GlEffect,
	VideoFramePreparation by overlay,
	VideoSampleTimes by overlay.preview {
	private val effect = OverlayEffect(listOf(overlay))

	override fun toGlShaderProgram(
		context: Context,
		useHdr: Boolean,
	): BaseGlShaderProgram {
		val shader = effect.toGlShaderProgram(context, useHdr)
		if (useHdr) return shader
		budgetMemory(context.getSystemService(ActivityManager::class.java))
		return BufferedAssShader(shader, lowRam = !overlay.allowMotionCache)
	}

	private fun budgetMemory(manager: ActivityManager?) {
		val lowRam = manager?.isLowRamDevice != false
		overlay.allowMotionCache = !lowRam && manager != null && hasHeadroom(manager)
		overlay.spareTexture = !lowRam && !overlay.allowMotionCache
	}

	private fun hasHeadroom(manager: ActivityManager): Boolean {
		val info = ActivityManager.MemoryInfo()
		manager.getMemoryInfo(info)
		return !info.lowMemory && info.availMem - info.threshold >= MOTION_CACHE_HEADROOM_BYTES
	}
}
