// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.plugins.cast

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.plugin.LifecycleRegistry
import tv.nomercy.player.core.plugin.PluginHost
import tv.nomercy.player.core.plugin.fakes.FakePluginHost
import kotlin.test.Test
import kotlin.test.assertEquals

private class FollowingSender(
	session: CastSession,
) : CastSenderPlugin(RecordingTransport(), RecordingVolume(), session) {
	val changes: MutableList<CastRemoteChange> = mutableListOf()
	var attaches: Int = 0

	override fun routesPlayback(): Boolean = true

	override suspend fun attachRemote(remote: CastRemoteSession) {
		attaches += 1
		remote.onChange { changes += it }
	}

	override fun currentMediaInfo(): CastMediaInfo = CastMediaInfo(contentId = "ep-1", contentType = "")
}

class CastSenderBehaviorTest {
	private fun TestScope.eager(): CoroutineScope = CoroutineScope(UnconfinedTestDispatcher(testScheduler))

	private fun TestScope.started(session: CastSession): FollowingSender {
		val sender = FollowingSender(session)
		sender.initialize(FakePluginHost(), CastSenderOptions(), LifecycleRegistry(backgroundScope))
		sender.use()
		return sender
	}

	// cast-behavior 32
	@Test
	fun anEndTheReceiverReportsTwiceAdvancesTheQueueOnce() =
		runTest {
			val session = FakeSession()
			val sender = started(session)
			session.report(CastSenderEvents.Connected("Living room"))
			runCurrent()

			session.report(CastSenderEvents.RemoteState(60.0, CastPlaybackState.ENDED))
			session.report(CastSenderEvents.RemoteState(60.0, CastPlaybackState.ENDED))

			assertEquals(1, sender.changes.count { it == CastRemoteChange.ENDED })
		}

	// cast-behavior 39
	@Test
	fun aSessionThatIsAlreadyRunningIsTakenOverWhenThePluginStarts() =
		runTest {
			val session = FakeSession()
			session.connected = true

			val sender = started(session)
			runCurrent()

			assertEquals(1, sender.attaches)
			assertEquals("Living room", sender.deviceName())
		}

	// cast-behavior 8
	@Test
	fun aSecondTapWhileTheFirstLoadRunsDoesNotLoadAgain() =
		runTest {
			val gate = CompletableDeferred<Unit>()
			val session = FakeSession()
			val slow =
				object : CastSession by session {
					var asked: Int = 0

					override suspend fun load(
						media: CastMediaInfo,
						positionSeconds: Double,
					) {
						asked += 1
						gate.await()
					}
				}
			val sender = started(slow)
			val media = CastMediaInfo(contentId = "ep-1", contentType = "")

			val first = eager().launch { sender.cast(media, 0.0) }
			val second = eager().launch { sender.cast(media, 0.0) }
			gate.complete(Unit)
			first.join()
			second.join()

			assertEquals(1, slow.asked)
		}

	// cast-behavior 38
	@Test
	fun leavingTheReceiverOnKeepsThisPlayerPausedWhereTheReceiverWas() =
		runTest {
			val session = FakeSession()
			val transport = RecordingTransport()
			val sender = CastSenderPlugin(transport, RecordingVolume(), session)
			sender.initialize(FakePluginHost(), CastSenderOptions(), LifecycleRegistry(backgroundScope))
			sender.use()
			session.report(CastSenderEvents.Connected("Living room"))
			session.report(CastSenderEvents.RemoteState(60.0, CastPlaybackState.PLAYING))

			sender.disconnect(stopReceiver = false)
			session.report(CastSenderEvents.Disconnected)

			assertEquals(listOf(false), session.stopRequests)
			assertEquals(listOf("pause", "seek:60000", "pause"), transport.calls)
		}

	@Test
	fun thePlayersCastSettingsReachTheSession() =
		runTest {
			var settings: CastConfig? = null
			val players = FakePluginHost()
			val host =
				object : PluginHost by players {
					override fun options(): PlayerConfig = PlayerConfig(cast = settings)
				}
			val session = FakeSession()
			val sender = CastSenderPlugin(RecordingTransport(), RecordingVolume(), session)
			sender.initialize(host, CastSenderOptions(), LifecycleRegistry(backgroundScope))
			sender.use()

			settings = CastConfig(androidReceiverCompatible = true)
			players.emit(CoreEvents.Ready, Unit)

			assertEquals(settings, session.configured)
		}

	// The web plugin's `chromecastAppId` wins over the player's `cast.receiverApplicationId`.
	@Test
	fun theReceiverAppNamedOnThePluginWinsOverThePlayersSetting() =
		runTest {
			val framework = StartedFramework()
			val players = FakePluginHost()
			var settings: CastConfig? = null
			val host =
				object : PluginHost by players {
					override fun options(): PlayerConfig = PlayerConfig(cast = settings)
				}
			val options = CastSenderOptions(chromecastAppId = "PLUGIN01")
			val session = GoogleCastSession(framework, scope = eager())
			val sender = CastSenderPlugin(RecordingTransport(), RecordingVolume(), session, options)
			sender.initialize(host, options, LifecycleRegistry(backgroundScope))
			sender.use()

			settings = CastConfig(receiverApplicationId = "PLAYER01")
			players.emit(CoreEvents.Ready, Unit)

			assertEquals("PLUGIN01", framework.receiverApplicationIds.last())
		}

	// cast-behavior 14
	@Test
	fun theItemThatWasStoppedLoadsAgainOnTheNextCast() =
		runTest {
			val session = FakeSession()
			val sender = started(session)
			session.connected = true
			session.report(CastSenderEvents.Connected("Living room"))
			val media = CastMediaInfo(contentId = "ep-1", contentType = "")
			sender.cast(media, 0.0)

			sender.stop()
			sender.cast(media, 30.0)

			assertEquals(2, session.loads)
		}
}
