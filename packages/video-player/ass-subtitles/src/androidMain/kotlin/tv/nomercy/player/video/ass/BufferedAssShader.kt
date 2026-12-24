// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

import androidx.annotation.OptIn
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram

private const val LOW_RAM_POOL = 2
private const val WORK_AHEAD_POOL = 3

// OverlayEffect has one output texture, so GL cannot compose while the surface holds it. A bounded
// pool lets the same shader work ahead. At 1080p SDR each extra RGBA texture is at most 7.92 MiB.
@OptIn(UnstableApi::class)
internal class BufferedAssShader(
	private val shader: BaseGlShaderProgram,
	lowRam: Boolean,
	private val scheduling: AssGlScheduling = AssGlScheduling(),
) : BaseGlShaderProgram(false, if (lowRam) LOW_RAM_POOL else WORK_AHEAD_POOL) {
	override fun configure(
		inputWidth: Int,
		inputHeight: Int,
	): Size {
		val size = shader.configure(inputWidth, inputHeight)
		scheduling.start()
		return size
	}

	override fun drawFrame(
		inputTexId: Int,
		presentationTimeUs: Long,
	): Unit = shader.drawFrame(inputTexId, presentationTimeUs)

	override fun release() {
		try {
			super.release()
		} finally {
			try {
				shader.release()
			} finally {
				scheduling.stop()
			}
		}
	}
}
