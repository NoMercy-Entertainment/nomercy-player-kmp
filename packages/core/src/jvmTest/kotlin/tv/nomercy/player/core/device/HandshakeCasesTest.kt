// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals

private const val CONTRACT: Double = 1.0
private const val CASE_COUNT: Int = 43

/** The cases every engine shares: C#, TypeScript and Kotlin give the same answer to the same offer. */
class HandshakeCasesTest {
	private val file: JsonObject = handshakeResource("cases.json")
	private val cases: List<JsonObject> = file.objects("cases")

	@Test
	fun theCasesAreOfTheContractThisEngineSpeaks() {
		val offers: List<JsonObject> = checkNotNull(file["offers"]).jsonObject.values.map { it.jsonObject }
		assertEquals(setOf<Any?>(CONTRACT), offers.map { it["contract"]?.plain() }.toSet())
		val schema: JsonObject = handshakeResource("handshake.schema.json")
		val offer: JsonObject = checkNotNull(schema["\$defs"]?.jsonObject?.get("offer")).jsonObject
		val contract: JsonObject = checkNotNull(offer["properties"]?.jsonObject?.get("contract")).jsonObject
		assertEquals(CONTRACT, contract["const"]?.plain())
	}

	@Test
	fun everyReasonCodeOfTheContractExistsAndNoOther() {
		val definitions: JsonObject = checkNotNull(handshakeResource("handshake.schema.json")["\$defs"]).jsonObject
		val groups: List<String> =
			listOf("codec", "property", "combination", "now", "accept", "unknown", "fault").map { "${it}_code" }
		val contract: Set<String> =
			groups.flatMapTo(mutableSetOf()) { checkNotNull(definitions[it]).jsonObject.texts("enum") }
		assertEquals(contract, ReasonCode.entries.map(ReasonCode::id).toSet())
	}

	@Test
	fun everySharedCaseGivesTheRankingTheChoiceAndTheReasonsOfTheContract() {
		val wrong: List<String> =
			cases.mapNotNull { case ->
				val expected: Map<String, Any?> = expectedOf(case)
				val actual: Map<String, Any?> = actualOf(case)
				if (expected == actual) null else "${case.text("name")}\n  expected $expected\n  actual   $actual"
			}
		println("handshake cases: ${cases.size - wrong.size} of ${cases.size}")
		assertEquals(emptyList(), wrong)
		assertEquals(CASE_COUNT, cases.size)
	}

	private fun offerOf(case: JsonObject): JsonObject? =
		case.text("offer")?.let { name -> checkNotNull(checkNotNull(file["offers"]).jsonObject[name]).jsonObject }

	private fun expectedOf(case: JsonObject): Map<String, Any?> {
		val expect: JsonObject = checkNotNull(case["expect"]).jsonObject
		val named: JsonObject = checkNotNull(expect[CaseField.VERDICTS]).jsonObject
		val offer: SourceOffer? = offerOf(case)?.let(::offerFrom)
		val sources: List<PlayableSource> = offer?.let { it.versions + it.targets }.orEmpty()
		val action: String? = expect.text(CaseField.ACTION)
		val startSeconds: Any = expect[CaseField.START_SECONDS]?.plain() ?: 0.0
		return mapOf(
			CaseField.RANKED to expect[CaseField.RANKED]?.plain(),
			CaseField.ACTION to action,
			CaseField.ID to expect.text(CaseField.ID),
			CaseField.START_SECONDS to startSeconds.takeIf { action in PLAYING_ACTIONS },
			CaseField.CHOICE to expect[CaseField.CHOICE]?.plain(),
			CaseField.VERDICTS to
				sources.associate { source ->
					val stated: Map<*, *> = named[source.id]?.plain() as? Map<*, *> ?: emptyMap<String, Any?>()
					source.id to plainVerdicts(source, "line_kbps" in case) + stated
				},
		)
	}

	private fun plainVerdicts(
		source: PlayableSource,
		isLineMeasured: Boolean,
	): Map<Any?, Any?> {
		val plain: JsonObject = checkNotNull(file["plain"]).jsonObject
		return Part.entries
			.filter { part ->
				when (part) {
					Part.VIDEO_DECODER, Part.SCREEN -> source.video != null
					Part.SOUND_DECODER, Part.SOUND_OUTPUT -> source.sound.isNotEmpty()
					Part.CONTAINER, Part.LINE -> true
				}
			}.associate { part ->
				val name: String = if (part == Part.LINE && isLineMeasured) "line_measured" else part.id
				part.id to checkNotNull(plain[name]).plain()
			}
	}

	private fun actualOf(case: JsonObject): Map<String, Any?> {
		val offer: SourceOffer =
			offerOf(case)?.let(::offerFrom)
				?: return resultOf("server_decides", OfferAnswer(emptyList(), emptyMap(), SourceDecision.NothingLeft))
		val startSeconds: Double = case[CaseField.START_SECONDS]?.jsonPrimitive?.double ?: 0.0
		val answer: OfferAnswer = chooserFor(case).choose(offer, startSeconds)
		val action: String =
			when (answer.decision) {
				is SourceDecision.Play -> "direct"
				is SourceDecision.Request -> "transcode"
				SourceDecision.NothingLeft -> "error"
			}
		return resultOf(action, answer)
	}

	private fun chooserFor(case: JsonObject): SourceChooser {
		val device: JsonObject = checkNotNull(checkNotNull(file["devices"]).jsonObject[case.text("device")]).jsonObject
		return SourceChooser(
			host = CaseDevice(device, case.objects(CaseField.NOW)),
			wishes =
				PlaybackWishes(
					soundLanguage = case.text("sound_language"),
					isBitPerfect = case["bit_perfect"]?.jsonPrimitive?.boolean ?: false,
					lineBitrate = case.number("line_kbps")?.times(BITS_PER_KILOBIT),
				),
			failures =
				case.objects("measured").map { failure ->
					MeasuredFailure(
						sourceId = checkNotNull(failure.text(CaseField.ID)),
						reason = ReasonCode.entries.single { it.id == failure.text(CaseField.REASON) },
						atSeconds = checkNotNull(failure["at_seconds"]).jsonPrimitive.double,
					)
				},
		)
	}

	private fun resultOf(
		action: String,
		answer: OfferAnswer,
	): Map<String, Any?> {
		val request: SourceRequest? = (answer.decision as? SourceDecision.Request)?.request
		val play: SourceDecision.Play? = answer.decision as? SourceDecision.Play
		return mapOf(
			CaseField.RANKED to answer.ranked.map(PlayableSource::id),
			CaseField.ACTION to action,
			CaseField.ID to (request?.target?.id ?: play?.version?.id),
			CaseField.START_SECONDS to (request?.startSeconds ?: play?.startSeconds),
			CaseField.CHOICE to request?.let(::choiceOf),
			CaseField.VERDICTS to
				answer.verdicts.mapValues { (_, parts) ->
					parts.entries.associate { (part, verdict) -> part.id to plainOf(verdict) }
				},
		)
	}

	private fun choiceOf(request: SourceRequest): Map<String, Any?> =
		mapOf(
			"offer_id" to request.offerId,
			"target_id" to request.target.id,
			"because" to
				request.because?.let { because ->
					mapOf(
						"part" to because.part.id,
						CaseField.REASON to because.reason.id,
						CaseField.PROPERTY to because.property,
					).filterValues { it != null }
				},
		)

	private fun plainOf(verdict: Verdict): Map<String, Any?> =
		when (verdict) {
			is Verdict.Accepted -> mapOf("answer" to verdict.answer.id, CaseField.REASON to verdict.reason.id)
			is Verdict.Refused ->
				mapOf("answer" to "no", CaseField.REASON to verdict.reason.id) + plainOf(verdict.scope)
		}

	private fun plainOf(scope: RefusalScope): Map<String, Any?> =
		when (scope) {
			RefusalScope.Codec -> mapOf(CaseField.SCOPE to "codec")
			is RefusalScope.Combination ->
				mapOf(
					CaseField.SCOPE to "combination",
					"values" to scope.values.mapValues { (_, value) -> plainOf(value) },
				)
			is RefusalScope.Property ->
				mapOf(
					CaseField.SCOPE to "property",
					CaseField.PROPERTY to scope.property,
					"source" to plainOf(scope.source),
					"device" to plainOf(scope.device),
				) + if (scope.isTemporary) mapOf("lasts" to "now") else emptyMap()
		}

	private fun plainOf(value: FactValue?): Any? =
		when (value) {
			null -> null
			is FactValue.Text -> value.text
			is FactValue.Number -> value.number
			is FactValue.Flag -> value.isSet
		}

	private companion object {
		val PLAYING_ACTIONS: Set<String?> = setOf("direct", "transcode")
	}
}
