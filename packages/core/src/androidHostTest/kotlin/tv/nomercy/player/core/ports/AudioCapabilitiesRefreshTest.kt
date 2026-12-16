// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AudioCapabilitiesRefreshTest {
	private class FakeSource(
		var encodings: Set<Int>,
	) : AudioCapabilitiesSource {
		var listener: (() -> Unit)? = null

		override fun supportsEncoding(encoding: Int): Boolean = encoding in encodings

		override fun maxChannelCount(): Int = if (encodings.isEmpty()) 2 else 8

		override fun listen(onChanged: () -> Unit) {
			listener = onChanged
		}

		override fun stopListening() {
			listener = null
		}
	}

	private val context: Context = ApplicationProvider.getApplicationContext()

	@Test
	fun anAvrThatWakesAfterTheBoxIsNoticed() {
		val source = FakeSource(emptySet())
		val renderers = AudioPassthroughRenderersFactory(context, true, source)
		assertFalse(renderers.deviceSupportsSurround)
		assertTrue(renderers.advertisedEncodings.isEmpty())

		source.encodings = setOf(C.ENCODING_AC3, C.ENCODING_E_AC3)

		assertTrue(renderers.deviceSupportsSurround)
		assertContains(renderers.advertisedEncodings, "AC3 (DD)")
		assertContains(renderers.advertisedEncodings, "EAC3 (DD+)")
	}

	@Test
	fun theSelectorFollowsTheCapabilitiesBothWays() {
		val source = FakeSource(emptySet())
		val renderers = AudioPassthroughRenderersFactory(context, true, source)
		val selector = DefaultTrackSelector(context)
		renderers.onCapabilitiesChanged { applyAudioOffload(selector, renderers) }

		source.encodings = setOf(C.ENCODING_AC3)
		source.listener!!.invoke()
		assertEquals(
			AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED,
			selector.parameters.audioOffloadPreferences.audioOffloadMode,
		)

		source.encodings = emptySet()
		source.listener!!.invoke()
		assertEquals(
			AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED,
			selector.parameters.audioOffloadPreferences.audioOffloadMode,
		)
	}

	@Test
	fun aPhoneNeverClaimsSurround() {
		val renderers = AudioPassthroughRenderersFactory(context, false, FakeSource(setOf(C.ENCODING_AC3)))
		assertFalse(renderers.deviceSupportsSurround)
	}

	@Test
	fun releasingStopsListening() {
		val source = FakeSource(emptySet())
		AudioPassthroughRenderersFactory(context, true, source).stopListening()
		assertNull(source.listener)
	}
}
