// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.i18n

import kotlinx.coroutines.CancellationException
import tv.nomercy.player.core.ports.LanguageMatcher
import tv.nomercy.player.core.ports.Translations
import tv.nomercy.player.core.ports.Translator

/**
 * The translator the kit ships, so a consumer gets one without writing it.
 *
 * [Translator] is a port, and until this existed the only implementations of it
 * in the whole trio were two test doubles: every consumer either wrote a
 * translator or ran with `translator = null` and saw raw keys in the chrome.
 * The web has shipped a concrete one from the start, and this is that class —
 * an in-memory bundle table read through a BCP-47 fallback chain.
 *
 * A key resolves in this order, which is the web's:
 *
 *   1. the bundles along the fallback chain, best first
 *   2. [DefaultTranslatorOptions.onMissingTranslation]
 *   3. the key itself
 *
 * Never an exception, and never an empty string. A missing translation must
 * leave something readable on screen — a button labelled with its own key is
 * a bug report somebody can act on, and a blank button is not.
 */
public class DefaultTranslator(
	private val options: DefaultTranslatorOptions = DefaultTranslatorOptions(),
	private var matcher: LanguageMatcher = options.languageMatcher,
) : Translator {
	internal fun useMatcher(languageMatcher: LanguageMatcher) {
		matcher = languageMatcher
	}

	private val bundles: MutableMap<String, MutableMap<String, String>> =
		options.translations
			.mapValues { (_, strings) -> strings.toMutableMap() }
			.toMutableMap()

	/**
	 * Tags the loader has already been asked for.
	 *
	 * Marked BEFORE the loader is awaited, so a re-entrant `language()` — which
	 * a chrome does when it rebuilds on a language change — cannot fire the same
	 * fetch twice.
	 */
	private val loaded: MutableSet<String> = mutableSetOf()

	internal var selectedLanguage: String? = options.language
		private set

	// The player that holds this translator logs it.
	internal var onLoadFailed: (tag: String, cause: Throwable) -> Unit = { _, _ -> }

	override fun t(
		key: String,
		vars: Map<String, String>,
	): String = translate(language(), key, vars)

	internal fun translate(
		currentLanguage: String,
		key: String,
		vars: Map<String, String>,
	): String {
		val chain: List<String> =
			matcher.candidatesFor(currentLanguage).toMutableList().apply {
				val fallback: String? = options.fallbackLanguage
				if (fallback != null && fallback !in this) add(fallback)
			}

		val raw: String? = chain.firstNotNullOfOrNull { tag -> bundles[tag]?.get(key) }
		val resolved: String =
			raw
				?: options.onMissingTranslation?.invoke(key, currentLanguage)
				?: key

		return if (vars.isEmpty()) resolved else interpolate(resolved, vars)
	}

	override fun language(): String = selectedLanguage ?: DEFAULT_LANGUAGE

	override suspend fun language(lang: String): Unit = selectLanguage(lang, startup = false)

	internal suspend fun startLanguage(lang: String) = selectLanguage(lang, startup = true)

	private suspend fun selectLanguage(
		lang: String,
		startup: Boolean,
	) {
		selectedLanguage = lang

		// The whole chain, not just the tag asked for: a regional variant
		// (pt-BR) needs its parent (pt) in memory as the natural fallback for
		// the keys the regional file does not override.
		for (tag in matcher.candidatesFor(lang)) {
			// A seeded catalog skips ordinary switches. Startup also needs the app's lazy labels.
			if (!startup && tag in options.translations) continue
			if (loaded.add(tag)) fetchInto(tag)
		}
	}

	private suspend fun fetchInto(tag: String) {
		val bundle: MutableMap<String, String> = bundles.getOrPut(tag) { mutableMapOf() }
		val loader = options.loadTranslations ?: return

		runCatching { loader.load(tag) }
			.onSuccess { bundle.putAll(it.orEmpty()) }
			.onFailure { failure ->
				if (failure is CancellationException) {
					loaded.remove(tag)
					throw failure
				}
				onLoadFailed(tag, failure)
			}
	}

	override fun addTranslations(bundle: Translations) {
		for ((language, strings) in bundle) {
			bundles.getOrPut(language) { mutableMapOf() }.putAll(strings)
		}
		// Deliberately NOT marked in `loaded`: merging a plugin's static bundle
		// at registration must not satisfy the loader's contract, or switching
		// to that language afterwards would skip the fetch that carries the
		// rest of the strings.
	}

	override fun translation(
		lang: String,
		key: String,
	): String? = bundles[lang]?.get(key)

	override fun translation(
		lang: String,
		key: String,
		value: String,
	) {
		if (lang !in bundles) loaded.add(lang)
		bundles.getOrPut(lang) { mutableMapOf() }[key] = value
	}

	override fun removeTranslations(
		prefix: String,
		lang: String?,
	) {
		val languages: List<String> = lang?.let(::listOf) ?: bundles.keys.toList()
		for (language in languages) {
			bundles[language]?.keys?.removeAll { key -> key.startsWith(prefix) }
		}
	}

	override fun dispose() {
		bundles.clear()
		loaded.clear()
	}

	private companion object {
		const val DEFAULT_LANGUAGE = "en"
	}
}

internal val translationVariable: Regex = Regex("""\{(\w+)\}""")

// Keep unknown variables intact so the viewer can fall back to a complete sentence.
internal fun interpolate(
	text: String,
	vars: Map<String, String>,
): String = translationVariable.replace(text) { match -> vars[match.groupValues[1]] ?: match.value }
