// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.i18n

import tv.nomercy.player.core.device.FactValue
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.device.RefusalScope
import tv.nomercy.player.core.device.Verdict
import tv.nomercy.player.core.errors.facts
import tv.nomercy.player.core.events.PlayerErrorEvent

internal fun PlayerErrorEvent.variables(reason: ReasonCode): Map<String, String> {
	val verdicts = context["verdicts"] as? Map<*, *>
	val verdict =
		verdicts?.values?.firstNotNullOfOrNull { parts ->
			(parts as? Map<*, *>)?.values?.firstNotNullOfOrNull { comparison(it, reason) }
		} ?: context
	val values = verdict["values"] as? Map<*, *>
	val codec = facts?.source?.codecs

	return buildMap {
		for (name in errorVariables) {
			val value = context[name] ?: verdict[name] ?: values?.get(name) ?: codec?.takeIf { name == "codec" }
			displayValue(value)?.let { put(name, it) }
		}
	}
}

private fun comparison(
	verdict: Any?,
	reason: ReasonCode,
): Map<*, *>? =
	when (verdict) {
		is Verdict.Refused -> verdict.scope.variables().takeIf { verdict.reason == reason }
		is Map<*, *> -> verdict.takeIf { it["reason"] == reason.id }
		else -> null
	}

private fun RefusalScope.variables(): Map<String, Any?> =
	when (this) {
		is RefusalScope.Property -> mapOf("property" to property, "source" to source, "device" to device)
		is RefusalScope.Combination -> values
		RefusalScope.Codec -> emptyMap()
	}

private fun displayValue(value: Any?): String? =
	when (value) {
		is FactValue.Text -> displayValue(value.text)
		is FactValue.Number -> displayValue(value.number)
		is String -> value.trim().takeIf { it.isNotEmpty() }
		is Number -> value.takeIf { it.toDouble().isFinite() }?.toString()?.removeSuffix(".0")
		else -> null
	}
