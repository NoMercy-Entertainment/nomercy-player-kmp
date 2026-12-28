// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals

/** A film in two versions on a TV, after the sound decoder stopped in the first one. */
class StoppedSoundDecoderTest {
	private val file = handshakeResource("cases.json")
	private val device = checkNotNull(file["devices"]).jsonObject.getValue("tv_bedroom").jsonObject
	private val offer: SourceOffer =
		offerFrom(checkNotNull(file["offers"]).jsonObject.getValue("h264_4k60").jsonObject)

	private fun rankedAfter(vararg failures: MeasuredFailure): List<String> =
		SourceChooser(CaseDevice(device, now = emptyList()), failures = failures.toList())
			.choose(offer)
			.ranked
			.map(PlayableSource::id)

	@Test
	fun theVersionThatLostItsSoundIsTriedLast() {
		val best = "v:2160p30"
		val next = "v:1440p60"
		assertEquals(listOf(best, next), rankedAfter())

		val stopped = MeasuredFailure(best, ReasonCode.MEASURED_DECODE_ERROR, atSeconds = 12.0, isSoundDecoder = true)
		assertEquals(listOf(next, best), rankedAfter(stopped))
	}
}
