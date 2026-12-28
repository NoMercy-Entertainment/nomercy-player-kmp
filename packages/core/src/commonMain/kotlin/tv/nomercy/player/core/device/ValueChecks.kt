// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

// One value of a source against one answer of the host. Null means this value is no problem.

internal const val BITS_PER_KILOBIT: Int = 1000

/** How a refusal names an empty list. */
internal const val NONE: String = "none"

internal fun <Value, Result> HostAnswer<Value>.map(change: (Value) -> Result): HostAnswer<Result> =
	when (this) {
		is HostAnswer.Known -> HostAnswer.Known(change(value), proof)
		is HostAnswer.NotKnown -> this
	}

internal fun <Value> HostAnswer<Value>.orNull(): Value? = (this as? HostAnswer.Known)?.value

internal fun HostAnswer<*>.whenNotKnown(): Verdict? =
	(this as? HostAnswer.NotKnown)?.let { answer -> notKnown(answer.reason, answer.proof) }

internal fun missingFact(): Verdict = notKnown(ReasonCode.SOURCE_VALUE_MISSING)

internal fun refusedValue(
	reason: ReasonCode,
	scope: RefusalScope.Property,
	proof: Proof,
): Verdict = Verdict.Refused(scope, reason, proof)

internal fun <Value> upTo(
	limit: HostAnswer<Value>,
	source: Value,
	reason: ReasonCode,
	property: String,
): Verdict? where Value : Number, Value : Comparable<Value> =
	when (limit) {
		is HostAnswer.NotKnown -> limit.whenNotKnown()
		is HostAnswer.Known ->
			if (source <= limit.value) {
				null
			} else {
				refusedValue(reason, RefusalScope.Property(property, factOf(source), factOf(limit.value)), limit.proof)
			}
	}

internal fun oneOf(
	allowed: HostAnswer<Set<String>>,
	source: String,
	reason: ReasonCode,
	property: String,
): Verdict? =
	when (allowed) {
		is HostAnswer.NotKnown -> allowed.whenNotKnown()
		is HostAnswer.Known ->
			if (source in allowed.value) {
				null
			} else {
				val device: FactValue = factOf(allowed.value.namesOr(NONE))
				refusedValue(reason, RefusalScope.Property(property, factOf(source), device), allowed.proof)
			}
	}

internal fun Collection<String>.namesOr(empty: String): String = if (isEmpty()) empty else joinToString(", ")
