// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.content.Context
import android.content.pm.PackageManager
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AudioCapabilitiesRefreshTest {
	private class FakeSource(
		var encodings: Set<Int>,
	) : AudioCapabilitiesSource {
		val listeners: MutableList<() -> Unit> = mutableListOf()

		override fun supportsEncoding(encoding: Int): Boolean = encoding in encodings

		override fun maxChannelCount(): Int = if (encodings.isEmpty()) 2 else 8

		override fun takesUntouched(format: Format): Boolean =
			MimeTypes.getEncoding(checkNotNull(format.sampleMimeType), format.codecs) in encodings

		override fun listen(onChanged: () -> Unit) {
			listeners += onChanged
		}

		override fun stopListening() {
			listeners.clear()
		}

		fun routeChanged() = listeners.toList().forEach { it() }
	}

	private val context: Context = ApplicationProvider.getApplicationContext()

	@Test
	fun automaticOffloadStaysOffAfterARefusalUntilTheReceiverChanges() {
		val source = FakeSource(setOf(C.ENCODING_AC3))
		val renderers = AudioPassthroughRenderersFactory(context, true, source)
		val decisions = mutableListOf<Boolean>()
		renderers.onCapabilitiesChanged { decisions += renderers.isOffloadWanted }
		assertTrue(renderers.isOffloadWanted)
		assertTrue(renderers.refusePassthrough())
		assertFalse(renderers.refusePassthrough())
		source.routeChanged()
		assertEquals(listOf(false, true), decisions)
	}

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
		source.routeChanged()
		assertEquals(
			AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED,
			selector.parameters.audioOffloadPreferences.audioOffloadMode,
		)

		source.encodings = emptySet()
		source.routeChanged()
		assertEquals(
			AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED,
			selector.parameters.audioOffloadPreferences.audioOffloadMode,
		)
	}

	@Test
	fun theEngineOfMusicNeverHandsDecodingToTheOutput() {
		shadowOf(context.packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
		val source = FakeSource(setOf(C.ENCODING_AC3))
		val selector: LineTrackSelector = trackSelector(DefaultBandwidthMeter.Builder(context).build())
		val engine: ExoEngine =
			buildEngine(context, AuthHeaders(), selector, source, processor = BiquadEqAudioProcessor())

		source.routeChanged()
		shadowOf(Looper.getMainLooper()).idle()

		assertEquals(
			AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED,
			selector.parameters.audioOffloadPreferences.audioOffloadMode,
		)
		engine.player.release()
	}

	// sound/release-route
	@Test
	fun aRouteChangeAfterReleaseLeavesTheOldAudioSelectionAlone() {
		shadowOf(context.packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
		val source = FakeSource(emptySet())
		val selector = trackSelector(DefaultBandwidthMeter.Builder(context).build())
		val engine = buildEngine(context, AuthHeaders(), selector, source)
		try {
			source.encodings = setOf(C.ENCODING_AC3)
			source.routeChanged()
			shadowOf(Looper.getMainLooper()).idle()
			assertEquals(
				AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED,
				selector.parameters.audioOffloadPreferences.audioOffloadMode,
			)
		} finally {
			engine.release()
		}
		val released = selector.parameters.audioOffloadPreferences

		source.encodings = emptySet()
		source.routeChanged()
		shadowOf(Looper.getMainLooper()).idle()

		assertEquals(released, selector.parameters.audioOffloadPreferences)
	}

	@Test
	fun aPhoneNeverClaimsSurround() {
		val renderers = AudioPassthroughRenderersFactory(context, false, FakeSource(setOf(C.ENCODING_AC3)))
		assertFalse(renderers.deviceSupportsSurround)
	}

	@Test
	fun aFactoryThatStopsListeningIsNoLongerCalledAndLeavesTheSharedSourceAlone() {
		val source = FakeSource(emptySet())
		val first = AudioPassthroughRenderersFactory(context, true, source)
		val second = AudioPassthroughRenderersFactory(context, true, source)
		var firstCalls = 0
		var secondCalls = 0
		first.onCapabilitiesChanged { firstCalls++ }
		second.onCapabilitiesChanged { secondCalls++ }

		first.stopListening()
		source.routeChanged()

		assertEquals(0, firstCalls)
		assertEquals(1, secondCalls)
	}
}
