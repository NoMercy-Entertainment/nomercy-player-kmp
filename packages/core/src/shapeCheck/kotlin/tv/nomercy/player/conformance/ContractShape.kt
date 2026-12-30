// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.conformance

import kotlinx.coroutines.Deferred
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.report.playbackReport
import kotlin.reflect.KClass
import kotlin.reflect.KFunction
import kotlin.reflect.KMutableProperty
import kotlin.reflect.KParameter
import kotlin.reflect.KType
import kotlin.reflect.KVisibility
import kotlin.reflect.full.isSubclassOf
import kotlin.reflect.full.memberFunctions
import kotlin.reflect.full.memberProperties

// The shape of each contracted method: on the player itself, with web's argument counts,
// answering the same sort of thing.
object ContractShape {
	// FLAG is a Boolean: a named state on web must not be answered with one.
	enum class Answer { NOTHING, FLAG, VALUE, PLAYER }

	data class Accepts(
		val arguments: IntRange,
		val answer: Answer,
	)

	// Player methods written as extensions, which class reflection does not list.
	val EXTENSIONS: List<KFunction<*>> = listOf(ComposedPlayer::playbackReport)

	fun differences(
		player: String,
		surface: KClass<*>,
		names: Set<String>,
	): List<String> =
		ContractFixture
			.read()
			.getValue("methods")
			.jsonArray
			.map { it.jsonObject }
			.filter { it.getValue("player").jsonPrimitive.content == player }
			.filter { it.getValue("name").jsonPrimitive.content in names }
			.flatMap { entry ->
				differencesOf(
					surface,
					name = entry.getValue("name").jsonPrimitive.content,
					signature = entry.getValue("signature").jsonPrimitive.content,
					arities = entry.getValue("arities").jsonArray.map { it.jsonPrimitive.int },
				)
			}.filterNot { it in ACCEPTED }
			.sorted()

	// A difference that stays, each with its reason.
	private val ACCEPTED: Set<String> =
		setOf(
			// Native answers whether it happened; web answers nothing, so no web call breaks.
			"refreshAuth: with 0 argument(s) answers FLAG, web answers [NOTHING]",
			"audioOutput: with 1 argument(s) answers FLAG, web answers [NOTHING]",
			"transferTo: with 1 argument(s) answers FLAG, web answers [NOTHING]",
			"crossfadeTo: with 1 argument(s) answers FLAG, web answers [NOTHING]",
			"crossfadeTo: with 2 argument(s) answers FLAG, web answers [NOTHING]",
			// Web picks a browser engine by name; native takes its engine at construction.
			"backend: takes no 1 argument(s)",
		)

	private fun differencesOf(
		surface: KClass<*>,
		name: String,
		signature: String,
		arities: List<Int>,
	): List<String> {
		val members: List<Accepts> = membersNamed(surface, name)
		if (members.isEmpty()) return listOf("$name: not on the player")

		val web: List<Accepts> = WebSignature.overloads(signature)

		return arities.mapNotNull { count ->
			val taking: List<Accepts> = members.filter { count in it.arguments }
			val wanted: Set<Answer> = web.filter { count in it.arguments }.map { it.answer }.toSet()
			when {
				taking.isEmpty() -> "$name: takes no $count argument(s)"
				wanted.isNotEmpty() && taking.none { it.answer in wanted } ->
					"$name: with $count argument(s) answers ${taking.first().answer}, web answers $wanted"
				else -> null
			}
		}
	}

	private fun membersNamed(
		surface: KClass<*>,
		name: String,
	): List<Accepts> {
		val functions: List<Accepts> =
			(surface.memberFunctions + EXTENSIONS)
				.filter { it.name == name && it.visibility == KVisibility.PUBLIC }
				.map { Accepts(argumentsOf(it), answerOf(surface, it.returnType)) }
		val properties: List<Accepts> =
			surface.memberProperties
				.filter { it.name == name && it.visibility == KVisibility.PUBLIC }
				.flatMap { property ->
					val read = Accepts(0..0, answerOf(surface, property.returnType))
					if (property is KMutableProperty<*>) listOf(read, Accepts(1..1, Answer.NOTHING)) else listOf(read)
				}

		return functions + properties
	}

	private fun argumentsOf(function: KFunction<*>): IntRange {
		val values: List<KParameter> = function.parameters.filter { it.kind == KParameter.Kind.VALUE }
		return values.count { !it.isOptional && !it.isVararg }..values.size
	}

	private fun answerOf(
		surface: KClass<*>,
		type: KType,
	): Answer {
		val kind = type.classifier as? KClass<*> ?: return Answer.VALUE
		// A Deferred of nothing is what web's Promise<void> is here.
		val awaitsNothing: Boolean =
			kind == Deferred::class &&
				type.arguments
					.single()
					.type
					?.classifier == Unit::class
		return when {
			kind == Unit::class || awaitsNothing -> Answer.NOTHING
			kind == Boolean::class -> Answer.FLAG
			kind.isSubclassOf(surface) -> Answer.PLAYER
			else -> Answer.VALUE
		}
	}
}
