// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.plugins.audio

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertSame

class LyricsProgressTest {
	// system-setup/visualizer-frame-time
	@Test
	fun theRendererReceivesTheOriginalFrameWithPlaybackTimeInSeconds() {
		val spectrum = SpectrumPlugin(FakeDspGraph())
		val rendered = mutableListOf<VisualizationFrame>()
		val renderer =
			object : VisualizationPlugin(spectrum) {
				override fun render(frame: VisualizationFrame) {
					rendered += frame
				}
			}
		val energy = BandEnergies(0.1, 0.2, 0.3)
		val frame =
			VisualizationFrame(
				frequency = doubleArrayOf(0.25, 0.75),
				waveform = doubleArrayOf(-0.5, 0.5),
				time = 12.375,
				deltaMs = 16.0,
				energy = 0.2,
				bandEnergies = energy,
				sampleRate = 48_000,
				binHz = 11.7,
				peakHz = 440.0,
				peakBandEnergies = energy,
			)
		spectrum.syntheticMode(true)
		renderer.start()
		spectrum.pushFrame(frame)
		renderer.stop()
		val shown = rendered.single()
		assertSame(frame, shown)
		assertEquals(12.375, shown.time)
		assertContentEquals(doubleArrayOf(0.25, 0.75), shown.frequency)
		assertContentEquals(doubleArrayOf(-0.5, 0.5), shown.waveform)
	}
}
