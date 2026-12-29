// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.device.FactValue
import tv.nomercy.player.core.device.Part
import tv.nomercy.player.core.device.Proof
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.device.RefusalScope
import tv.nomercy.player.core.device.Verdict
import tv.nomercy.player.core.errors.CoreErrorCodes
import tv.nomercy.player.core.errors.ErrorScope
import tv.nomercy.player.core.errors.PlayerError
import tv.nomercy.player.core.errors.Severity
import tv.nomercy.player.core.events.ItemFailed
import tv.nomercy.player.core.events.PlayerErrorEvent
import tv.nomercy.player.core.i18n.DefaultTranslator
import tv.nomercy.player.core.i18n.DefaultTranslatorOptions
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals

class ErrorTextTest {
	private val player = ComposedPlayer(backend = FakeMediaBackend())
	private val warning =
		PlayerErrorEvent(
			CoreErrorCodes.CODEC_UNSUPPORTED,
			"Network timeout",
			Severity.WARNING,
			ErrorScope.core(),
			context = mapOf("codec" to "HEVC"),
			reason = ReasonCode.VIDEO_CODEC_MISSING,
		)

	@Test
	fun itemFailureUsesDeviceThenSetupThenSelectedLanguage() =
		runTest {
			val error = PlayerError(CoreErrorCodes.LOAD_FAILED, ErrorScope.core(), context = mapOf("httpStatus" to 404))
			val failure = ItemFailed(TestItem("title"), error)
			val dutch = "Dit bestand staat nu niet op de server."

			assertEquals(dutch, player.errorText(failure, "nl-NL"))
			player.setup(PlayerConfig(language = "en"))
			assertEquals("This file is not on the server now.", player.errorText(failure, "nl"))
			player.language("nl")
			assertEquals(dutch, player.errorText(failure, "en"))
			player.dispose()
		}

	@Test
	fun warningNamesTheCodecEvenWhenTheDeviceLanguageIsUnknown() {
		assertEquals("This device cannot play HEVC video.", player.errorText(warning, "tlh"))
	}

	@Test
	fun aRefusalNamesTheProperty() {
		val event =
			warning.copy(
				reason = ReasonCode.VIDEO_PROPERTY_UNSUPPORTED,
				context = mapOf("property" to "HDR"),
			)
		assertEquals("This device cannot play this video (HDR).", player.errorText(event, "en"))
	}

	@Test
	fun aDefaultTranslatorWithoutAnExplicitLanguageUsesTheDevice() {
		val custom = ComposedPlayer(backend = FakeMediaBackend(), translator = DefaultTranslator())
		assertEquals("Dit apparaat kan geen HEVC-video afspelen.", custom.errorText(warning, "nl-NL"))
	}

	@Test
	fun exhaustedOfferExplainsTheObstacle() {
		val error =
			PlayerError(
				CoreErrorCodes.NOTHING_LEFT,
				ErrorScope.core(),
				context = mapOf("reason" to "nothing_left", "because" to "source_corrupt"),
			)
		assertEquals("This file is damaged.", player.errorText(error, "en"))
	}

	@Test
	fun nativeAndWebVerdictsSupplyTheSameComparison() {
		val reason = ReasonCode.SOUND_CHANNELS_UNSUPPORTED
		val scope = RefusalScope.Property("channels", FactValue.Number(6.0), FactValue.Number(2.0))
		val native = Verdict.Refused(scope, reason, Proof.NotKnown)
		val web = mapOf("reason" to reason.id, "source" to 6, "device" to 2, "property" to "channels")
		for (sound in listOf(mapOf(Part.SOUND_DECODER to native), mapOf("sound_decoder" to web))) {
			val event =
				warning.copy(
					code = CoreErrorCodes.NOTHING_LEFT,
					reason = ReasonCode.NOTHING_LEFT,
					context = mapOf("because" to reason.id, "verdicts" to mapOf("main" to sound)),
				)
			assertEquals("The sound has 6 channels. This device plays up to 2.", player.errorText(event, "en"))
		}
	}

	@Test
	fun pluginDetailsRemainAvailableOnlyForSupport() {
		val error = PlayerError("core:plugin/missing-dep", ErrorScope.core(), message = "Network timeout")
		assertEquals("The player has a problem.", player.errorText(error, "en"))
		assertEquals("core:plugin/missing-dep", error.code)
		assertEquals("Network timeout", error.message)
	}

	@Test
	fun missingValuesUseTheSentenceForThePart() {
		val parts =
			mapOf(
				ReasonCode.VIDEO_CODEC_MISSING to "This device cannot play this video.",
				ReasonCode.SOUND_CODEC_MISSING to "This device cannot play this sound.",
				ReasonCode.SCREEN_HDR_FORMAT_UNSUPPORTED to "This screen cannot show this video.",
				ReasonCode.OUTPUT_PROPERTY_UNSUPPORTED to "Your sound output cannot play this sound.",
				ReasonCode.CONTAINER_UNSUPPORTED to "This device cannot play this format.",
			)
		for ((reason, text) in parts) {
			val event = warning.copy(reason = reason, context = mapOf("codec" to " ", "source" to null))
			assertEquals(text, player.errorText(event, "en"))
		}
	}

	@Test
	fun theViewerImpactOfPreloadOverridesTheDiagnosticReason() {
		val event = warning.copy(code = CoreErrorCodes.PRELOAD_FAILED, reason = ReasonCode.SOURCE_MISSING)
		assertEquals("The player has a problem.", player.errorText(event, "en"))
	}

	@Test
	fun runtimeTranslationsWorkWithoutAnInjectedTranslator() {
		player.translation("en", "core.cast.stopped", "The TV disconnected.")
		val event = warning.copy(code = "cast:session/lost", reason = null)
		assertEquals("The TV disconnected.", player.errorText(event, "en"))
	}

	@Test
	fun suppliedTranslatorKeepsItsOwnLanguageAndWords() {
		val translator = DefaultTranslator(DefaultTranslatorOptions(language = "en"))
		translator.translation("en", "core.reason.video_codec_missing", "Cannot play {codec}.")
		val custom = ComposedPlayer(backend = FakeMediaBackend(), translator = translator)
		assertEquals("Cannot play HEVC.", custom.errorText(warning, "nl"))
	}
}
