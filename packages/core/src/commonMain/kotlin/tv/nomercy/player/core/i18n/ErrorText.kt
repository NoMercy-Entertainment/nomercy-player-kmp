// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.i18n

import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.device.reasonOfStatus
import tv.nomercy.player.core.device.reasonTextKey
import tv.nomercy.player.core.errors.ErrorScope
import tv.nomercy.player.core.errors.Severity
import tv.nomercy.player.core.events.PlayerErrorEvent
import tv.nomercy.player.core.ports.Translator

internal expect fun deviceLanguageTag(): String

/** For a host that only retained the support code. Prefer the player's event overload. */
public fun errorText(
	code: String?,
	language: String = deviceLanguageTag(),
): String {
	val event = PlayerErrorEvent(code.orEmpty(), "", Severity.ERROR, ErrorScope.core())
	return DefaultTranslator().viewerText(event, language)
}

internal fun Translator.viewerText(
	event: PlayerErrorEvent,
	deviceLanguage: String?,
): String {
	val selected = if (this is DefaultTranslator) selectedLanguage else language()
	val language = selected?.takeIf { it.isNotBlank() } ?: deviceLanguage ?: deviceLanguageTag()
	val words = ErrorSentences(this, language)
	val reason = event.obstacle()
	val key =
		if (reason == null) {
			errorKey(event.code)
		} else {
			val sentence = words.read(reasonTextKey(reason), event.variables(reason))
			if (sentence != null) return sentence
			partKeys[reason.id.substringBefore('_')] ?: FALLBACK_KEY
		}

	return key?.let { words.read(it) } ?: words.problem()
}

private fun errorKey(code: String): String? =
	when (code) {
		"core:policy/audioOutputGone" -> "core.policy.audioOutputGone"
		"core:policy/audioOutputFormatUnsupported" -> "core.policy.audioOutputFormatUnsupported"
		else -> errorKeys[code]
	}

private fun PlayerErrorEvent.obstacle(): ReasonCode? {
	if (code in viewerCodeOverrides) return null
	val status = context["httpStatus"] as? Int
	val cause = reason ?: knownReason(context["reason"]) ?: status?.let(::reasonOfStatus)
	if (cause != ReasonCode.NOTHING_LEFT) return cause
	return knownReason(context["because"])?.takeUnless { it == ReasonCode.NOTHING_LEFT }
}

private fun knownReason(value: Any?): ReasonCode? =
	value as? ReasonCode ?: ReasonCode.entries.firstOrNull { it.id == value }

private class ErrorSentences(
	private val translator: Translator,
	private val language: String,
) {
	private val sentences: List<String> by lazy {
		val tags = Bcp47FallbackChain.candidatesFor(language.replace('_', '-').lowercase())
		val bundle = tags.firstNotNullOfOrNull { errorTranslations[it] } ?: errorTranslations.getValue("en")
		bundle()
	}

	fun problem(): String = read(PLAYER_PROBLEM_KEY) ?: builtIn(PLAYER_PROBLEM_KEY)

	fun read(
		key: String,
		values: Map<String, String> = emptyMap(),
	): String? {
		val supplied =
			if (translator is DefaultTranslator) {
				translator.translate(language, key, values)
			} else {
				translator.t(key, values)
			}
		val template = if (supplied == key) builtIn(key) else supplied
		val text = interpolate(template, values)
		return text.trim().takeUnless { it.isEmpty() || translationVariable.containsMatchIn(it) }
	}

	private fun builtIn(key: String): String =
		sentences.getOrNull(errorTextKeys.indexOf(key)) ?: sentences[errorTextKeys.indexOf(PLAYER_PROBLEM_KEY)]
}
