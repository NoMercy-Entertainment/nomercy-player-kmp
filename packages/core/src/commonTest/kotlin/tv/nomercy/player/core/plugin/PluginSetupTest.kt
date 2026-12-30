// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.plugin

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.controllers.SilentLogger
import tv.nomercy.player.core.errors.ErrorScope
import tv.nomercy.player.core.errors.PlayerError
import tv.nomercy.player.core.errors.Severity
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.PlayerErrorEvent
import tv.nomercy.player.core.i18n.DefaultTranslator
import tv.nomercy.player.core.i18n.DefaultTranslatorOptions
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.player.PlayerPhase
import tv.nomercy.player.core.plugins.canvas.CanvasPlugin
import tv.nomercy.player.core.ports.Logger
import tv.nomercy.player.core.ports.StreamFactory
import tv.nomercy.player.core.ports.StreamFactoryOptions
import tv.nomercy.player.core.ports.StreamKind
import tv.nomercy.player.core.ports.StreamLevel
import tv.nomercy.player.core.ports.StreamSource
import tv.nomercy.player.core.ports.StreamSourceState
import tv.nomercy.player.core.ports.TranslationLoader
import tv.nomercy.player.core.ports.Translator
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

private const val NOTICE_ID = "notice"
private const val NOTICE_KEY = "plugin.notice.open"
private const val LANGUAGE = "nl"
private const val OPEN_LABEL = "Openen"

private open class NoticeProvider(
	private val install: () -> Unit = {},
) : Plugin<Unit>() {
	companion object Manifest : PluginManifest {
		override val id = NOTICE_ID
		override val version = "1.0.0"
		override val translations = mapOf(LANGUAGE to mapOf(NOTICE_KEY to OPEN_LABEL))
	}

	override val manifest: PluginManifest get() = Manifest

	override fun use() = install()

	fun fail(severity: Severity) {
		val cause = IllegalStateException("surface lost")
		report("notice:display/unavailable", cause.message.orEmpty(), severity, cause)
	}
}

private class NoticeReader : Plugin<Unit>() {
	override val manifest =
		object : PluginManifest {
			override val id = "notice-reader"
			override val version = NoticeProvider.version
			override val requires = listOf(Requirement(NoticeProvider.Manifest))
		}
}

private fun TestScope.setupSubject(translator: Translator = DefaultTranslator()) =
	ComposedPlayer(backend = FakeMediaBackend(), translator = translator, scope = backgroundScope)

class PluginSetupTest {
	// sound-queue/plugin-queued-duplicate-id
	@Test
	fun removingABeforeSetupPluginFreesItsIdForTheReplacement() =
		runTest {
			val player = setupSubject()
			val first = NoticeProvider()
			player.addPlugin(first)
			player.removePluginById(first.id)
			assertNull(player.getPlugin(first.id))

			val replacement = NoticeProvider()
			player.addPlugin(replacement)
			player.setup()

			assertSame(replacement, player.plugins().single { it.id == first.id })
			player.dispose()
		}

	// system-setup/inflight-plugin-counts
	@Test
	fun anInstallingProviderSatisfiesDependenciesAndReservesItsId() =
		runTest {
			val player = setupSubject()
			val reader = NoticeReader()
			val provider =
				NoticeProvider {
					player.plugins.register(reader)
					val failure = assertFailsWith<PlayerError> { player.plugins.register(NoticeProvider()) }
					assertEquals(PluginErrorCodes.DUPLICATE_ID, failure.code)
				}

			player.addPlugin(provider)

			assertSame(reader, player.getPlugin(reader.id))
			assertSame(provider, player.plugins().single { it.id == NOTICE_ID })
			player.dispose()
		}

	@Test
	fun aFailedProviderAlsoRemovesTheReaderInstalledDuringUse() =
		runTest {
			val player = setupSubject()
			val reader = NoticeReader()
			val provider =
				NoticeProvider {
					player.plugins.register(reader)
					error("invalid layout")
				}

			val failure = assertFailsWith<IllegalStateException> { player.addPlugin(provider) }
			assertEquals("invalid layout", failure.message)
			assertNull(player.getPlugin(reader.id))
			assertNull(player.getPlugin(provider.id))
			player.dispose()
		}

	// system-setup/late-plugin-added-registers
	@Test
	fun aProviderAddedDuringRegistrationIsUsableWhenReadyFires() =
		runTest {
			val player = setupSubject()
			val provider = NoticeProvider()
			val atReady = mutableListOf<Plugin<*>?>()
			player.on(CoreEvents.PluginsRegistered) { player.plugins.register(provider) }
			player.on(CoreEvents.Ready) { atReady += player.getPlugin(NOTICE_ID) }

			player.setup()

			assertSame(provider, atReady.single())
			player.dispose()
		}

	// system-setup/late-plugin-still-seen
	@Test
	fun controlsOpenedBeforeTheProviderReceiveItsFirstNotice() =
		runTest {
			val player = setupSubject()
			player.setup()
			assertNull(player.getPlugin(NOTICE_ID))
			val notices = mutableListOf<PlayerErrorEvent>()
			player.on(CoreEvents.PluginWarning) { notices += it }
			val provider = NoticeProvider()
			player.addPlugin(provider)
			provider.fail(Severity.WARNING)

			assertSame(provider, player.getPluginById(NOTICE_ID))
			assertEquals(NOTICE_ID, notices.single().scope.id)
			assertEquals("surface lost", notices.single().message)
			player.dispose()
		}

	// system-setup/nothing-settles-after-dispose
	@Test
	fun closingDuringLanguageSetupPreventsLaterInstallsAndReadiness() =
		runTest {
			val gate = CompletableDeferred<Unit>()
			val loader =
				TranslationLoader {
					gate.await()
					emptyMap()
				}
			val translator = translatorWith(loader)
			val player = setupSubject(translator)
			val ready = mutableListOf<PlayerPhase>()
			player.on(CoreEvents.PluginsRegistered) { player.plugins.register(NoticeProvider()) }
			player.on(CoreEvents.Ready) { ready += player.phase() }
			val setup =
				launch(start = CoroutineStart.UNDISPATCHED) {
					try {
						player.setup(PlayerConfig(language = LANGUAGE))
					} catch (failure: PlayerError) {
						assertEquals("core:player/disposed", failure.code)
					}
				}
			assertFalse(setup.isCompleted)

			player.dispose()
			gate.complete(Unit)
			setup.join()

			assertTrue(ready.isEmpty())
			assertNull(player.getPlugin(NOTICE_ID))
			assertEquals(PlayerPhase.DISPOSED, player.phase())
		}

	// system-setup/one-bad-plugin-isolated
	@Test
	fun aFailedInitializerLeavesTheNextPluginFreeToLoad() =
		runTest {
			val player = setupSubject()
			val failed = NoticeProvider { error("invalid layout") }
			val failure = assertFailsWith<IllegalStateException> { player.addPlugin(failed) }
			assertEquals("invalid layout", failure.message)
			assertNull(player.getPlugin(NOTICE_ID))

			val working = NoticeProvider()
			player.addPlugin(working)
			player.setup()
			val warnings = mutableListOf<String>()
			player.on(CoreEvents.Warning) { warnings += it.code }
			working.fail(Severity.WARNING)

			assertEquals(listOf("notice:display/unavailable"), warnings)
			assertEquals(PlayerPhase.READY, player.phase())
			player.dispose()
		}

	// system-setup/plugin-failure-reaches-app
	@Test
	fun eachSeverityDeliversTheProviderAndReasonOnItsOwnChannel() =
		runTest {
			val player = setupSubject()
			val provider = NoticeProvider()
			player.addPlugin(provider)
			player.setup()
			val reports = mutableMapOf<Severity, PlayerErrorEvent>()
			player.on(CoreEvents.Info) { reports[Severity.INFO] = it }
			player.on(CoreEvents.Warning) { reports[Severity.WARNING] = it }
			player.on(CoreEvents.Error) { reports[Severity.ERROR] = it }
			player.on(CoreEvents.Fatal) { reports[Severity.FATAL] = it }

			Severity.entries.forEach(provider::fail)

			assertEquals(Severity.entries.toSet(), reports.keys)
			reports.forEach { (channel, event) ->
				assertEquals(channel, event.severity)
				assertEquals(ErrorScope.plugin(NOTICE_ID), event.scope)
				assertEquals("surface lost", event.message)
			}
			player.dispose()
		}

	// system-setup/plugin-ids-and-names-match
	@Test
	fun theDocumentedCanvasNameResolvesToTheSameInstanceAndVersion() =
		runTest {
			val player = setupSubject()
			val canvas = CanvasPlugin<StringBuilder>()
			player.addPlugin(canvas)
			player.setup()

			assertSame(canvas, player.getPlugin("canvas"))
			assertSame(canvas, player.getPluginById(CanvasPlugin.id))
			assertEquals(CanvasPlugin.id, canvas.id)
			assertEquals("2.0.0", canvas.state().version)
			assertEquals(CanvasPlugin.version, canvas.state().version)
			player.dispose()
		}

	// system-setup/ready-rejects-after-failure
	@Test
	fun readinessRejectsWithTheSetupFailureEvenForALateWaiter() =
		runTest {
			val failure = PlayerError("core:setup/language", ErrorScope.core())
			val translator =
				object : Translator by DefaultTranslator() {
					override suspend fun language(lang: String): Unit = throw failure
				}
			val player = setupSubject(translator)
			assertSame(failure, assertFailsWith<PlayerError> { player.setup(PlayerConfig(language = LANGUAGE)) })

			val ready = player.ready()
			assertTrue(ready.isCompleted, "ready stayed pending after setup failed")
			assertSame(failure, assertFailsWith<PlayerError> { ready.await() })
			player.dispose()
		}
}

private fun translatorWith(loader: TranslationLoader) =
	DefaultTranslator(DefaultTranslatorOptions(loadTranslations = loader))

class PluginSetupLanguageTest {
	// system-setup/startup-language-loads
	@Test
	fun startupLoadsTheSelectedLanguageEvenWithStaticStrings() =
		runTest {
			val translator =
				DefaultTranslator(
					DefaultTranslatorOptions(
						language = LANGUAGE,
						translations = NoticeProvider.translations,
						loadTranslations = TranslationLoader { mapOf("close" to "Sluiten") },
					),
				)
			val player = setupSubject(translator)
			player.setup(PlayerConfig(language = LANGUAGE))
			player.ready().await()

			assertEquals(OPEN_LABEL, player.t(NOTICE_KEY))
			assertEquals("Sluiten", player.t("close"))
			player.dispose()
		}

	// system-setup/translations-per-class
	@Test
	fun aDerivedProviderKeepsBaseAndDerivedLabelsAlongsideLazyStrings() =
		runTest {
			val player = setupSubject(translatorWith(TranslationLoader { mapOf("more" to "Meer") }))
			val derived =
				object : NoticeProvider() {
					override val manifest =
						object : PluginManifest by NoticeProvider.Manifest {
							override val translations =
								NoticeProvider.translations.mapValues { (_, labels) ->
									labels + ("plugin.notice.back" to "Terug")
								}
						}
				}
			player.addPlugin(derived)
			player.setup(PlayerConfig(language = LANGUAGE))

			assertEquals(OPEN_LABEL, player.t(derived, "open"))
			assertEquals("Terug", player.t(derived, "back"))
			assertEquals("Meer", player.t("more"))
			player.dispose()
		}

	// system-setup/ready-waits-plugins
	@Test
	fun readinessWaitsForLateLabelsAndLoaderFailuresReachDiagnostics() =
		runTest {
			val labels = CompletableDeferred<Map<String, String>>()
			val failure = IllegalStateException("missing catalog")
			val translator = translatorWith(TranslationLoader { tag -> if (tag == LANGUAGE) labels.await() else throw failure })
			val warnings = mutableListOf<String>()
			val logger =
				object : Logger by SilentLogger {
					override fun warn(
						message: String,
						vararg args: Any?,
					) {
						warnings += message
					}
				}
			val player = ComposedPlayer(FakeMediaBackend(), logger, translator = translator, scope = backgroundScope)
			player.setup()
			val provider =
				object : NoticeProvider() {
					override fun use() {
						launch { player.language(LANGUAGE) }
					}
				}
			player.addPlugin(provider)
			testScheduler.runCurrent()
			val waiting = !player.ready().isCompleted
			labels.complete(mapOf(NOTICE_KEY to OPEN_LABEL))
			testScheduler.runCurrent()
			player.ready().await()

			assertEquals(OPEN_LABEL, player.t(provider, "open"))
			player.language("de")
			assertTrue(warnings.any { it.contains("de translations") && it.contains("IllegalStateException") })
			assertTrue(waiting, "ready completed while the provider still had no labels")
			player.dispose()
		}
}

private const val STREAM_URL = "https://example.com/live.custom"

private class PlaybackSource(
	val url: String,
) : StreamSource {
	override val kind = StreamKind.HLS
	private var attached = false
	var destroyed = false
		private set

	override suspend fun attach() {
		check(!destroyed)
		attached = true
	}

	override fun detach() {
		attached = false
	}

	override fun destroy() {
		detach()
		destroyed = true
	}

	override fun state() = if (attached) StreamSourceState.READY else StreamSourceState.IDLE

	override fun levels(): List<StreamLevel> = emptyList()

	override fun on(
		event: String,
		fn: (Any?) -> Unit,
	) = Unit

	override fun off(
		event: String,
		fn: (Any?) -> Unit,
	) = Unit
}

private class PlaybackFactory : StreamFactory {
	override val id = "custom-stream"
	val sources = mutableListOf<PlaybackSource>()

	override fun canPlay(
		url: String,
		contentType: String?,
	) = url.endsWith(".custom")

	override fun create(opts: StreamFactoryOptions) = PlaybackSource(opts.url).also { sources += it }
}

class PluginSetupStreamTest {
	private val factory = PlaybackFactory()

	private suspend fun TestScope.loadCustomStream(): ComposedPlayer {
		val player = setupSubject()
		player.registerStream(factory)
		player.setup()
		player.load(TestItem("stream", url = STREAM_URL))
		return player
	}

	// picture/registered-factory-used
	@Test
	fun loadingAMatchingUrlAttachesTheSourceFromTheRegisteredFactory() =
		runTest {
			val player = loadCustomStream()

			assertEquals(listOf(STREAM_URL), factory.sources.map { it.url })
			assertEquals(StreamSourceState.READY, factory.sources.single().state())
			player.dispose()
		}

	@Test
	fun anUnclaimedRelativeTrackReachesTheEngineUnderTheMediaBase() =
		runTest {
			val backend = FakeMediaBackend()
			val player = ComposedPlayer(backend, scope = backgroundScope)
			player.registerStream(factory)
			player.setup(PlayerConfig(baseUrl = "https://example.com/audio"))
			player.load(TestItem("track", url = "/second.mp3"))
			assertEquals(listOf("https://example.com/audio/second.mp3"), backend.loadedUrls)
			assertTrue(factory.sources.isEmpty())
			player.dispose()
		}

	@Test
	fun aClaimedStreamBypassesTheBackendAndIsReleasedOnStop() =
		runTest {
			val backend = FakeMediaBackend()
			val player = ComposedPlayer(backend, scope = backgroundScope)
			player.registerStream(factory)
			player.setup()
			player.load(TestItem("stream", url = STREAM_URL))
			assertTrue(backend.loadedUrls.isEmpty())
			val source = factory.sources.single()
			player.stop()
			assertTrue(source.destroyed)
			player.dispose()
		}

	// picture/custom-source-destroyed
	@Test
	fun replacingTheStreamAndClosingThePlayerDestroyBothSources() =
		runTest {
			val player = loadCustomStream()
			assertEquals(1, factory.sources.size, "no custom source was attached before replacement")
			val first = factory.sources.single()
			assertFalse(first.destroyed)
			player.load(TestItem("next", url = "https://example.com/next.custom"))

			assertTrue(first.destroyed)
			assertEquals(2, factory.sources.size)
			val second = factory.sources.last()
			assertEquals(StreamSourceState.READY, second.state())
			player.dispose()

			assertTrue(second.destroyed)
			assertEquals(StreamSourceState.IDLE, second.state())
		}
}
