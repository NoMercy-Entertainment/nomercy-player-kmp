// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import tv.nomercy.player.core.controllers.InMemoryStorage
import kotlin.test.Test
import kotlin.test.assertEquals

private const val CASE_COUNT: Int = 13

/** What a device remembers, as every engine must: the `memory_cases` of the shared case file. */
class HandshakeMemoryCasesTest {
	private val file: JsonObject = handshakeResource("cases.json")
	private val cases: List<JsonObject> = file.objects("memory_cases")
	private val film: SourceVersion =
		checkNotNull(file["offers"])
			.jsonObject
			.getValue("hdr_only")
			.let { offer -> offerFrom(offer.jsonObject) }
			.versions
			.single()

	@Test
	fun everySharedMemoryCaseIsRememberedOrNot() =
		runTest {
			val wrong: List<String?> =
				cases.filter { case -> isRemembered(case) != case.flag("remembered") }.map { case -> case.text("name") }

			assertEquals(emptyList(), wrong)
			assertEquals(CASE_COUNT, cases.size)
		}

	private suspend fun isRemembered(case: JsonObject): Boolean {
		val memory = MeasuredMemory("case device", InMemoryStorage())
		val host: DeviceHost = strainedBy(case)
		case.objects("files").forEach { step ->
			val source: SourceVersion = fileNamed(checkNotNull(step.text("file")))
			if (step.flag("played")) {
				memory.played(source, PlaybackProof(picture = true, sound = true))
			} else {
				memory.add(source, failureOf(step, source).on(host))
			}
		}
		return memory.find(fileNamed("next")).isNotEmpty()
	}

	private fun fileNamed(name: String): SourceVersion = film.copy(url = "/$name/master.m3u8", fileId = null)

	private fun failureOf(
		step: JsonObject,
		source: SourceVersion,
	): MeasuredFailure =
		MeasuredFailure(
			sourceId = source.id,
			reason = ReasonCode.entries.single { it.id == step.text("reason") },
			atSeconds = 0.0,
			isFromStart = step.flag("from_start"),
		)

	private fun strainedBy(case: JsonObject): DeviceHost {
		val named: List<String> = case["now"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
		return object : DeviceHost by UnaskedDeviceHost {
			override fun strains(): Set<DeviceStrain> = named.map { DeviceStrain.valueOf(it.uppercase()) }.toSet()
		}
	}

	private fun JsonObject.flag(name: String): Boolean = this[name]?.jsonPrimitive?.boolean == true
}
