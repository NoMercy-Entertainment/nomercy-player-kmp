// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.plugins.cast

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.plugin.LifecycleRegistry
import tv.nomercy.player.core.plugin.fakes.FakePluginHost
import tv.nomercy.player.core.plugins.session.MediaSessionEventKeys
import tv.nomercy.player.core.plugins.session.MediaSessionMetadata
import tv.nomercy.player.core.ports.PlayerJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The messages the library cast receiver reads and sends, and the customData the
 * load carries, with the web's names and JSON shapes (web cast-sender tests).
 */
class CastReceiverMessagesTest {
    private val receiverNamespace = "urn:x-cast:entertainment.nomercy.player"

    private class DefaultMediaSender(
        session: CastSession,
        opts: CastSenderOptions,
    ) : CastSenderPlugin(RecordingTransport(), RecordingVolume(), session, opts) {
        suspend fun castCurrent() = cast(checkNotNull(currentMediaInfo()), positionSeconds = 0.0)
    }

    private class OwnMediaSender(
        session: CastSession,
        opts: CastSenderOptions,
    ) : CastSenderPlugin(RecordingTransport(), RecordingVolume(), session, opts) {
        override fun currentMediaInfo(): CastMediaInfo = CastMediaInfo(contentId = "mix.mp3", contentType = "")
    }

    private val nextTrack = MediaSessionMetadata(title = "Next Title", artist = "Next Artist", album = "Mix")

    private fun TestScope.eager(): CoroutineScope = CoroutineScope(UnconfinedTestDispatcher(testScheduler))

    private fun parse(json: String) = PlayerJson.instance.parseToJsonElement(json)

    private fun TestScope.connectedSender(
        session: FakeSession,
        opts: CastSenderOptions = CastSenderOptions(),
        host: FakePluginHost = FakePluginHost(),
    ): CastSenderPlugin =
        CastSenderPlugin(RecordingTransport(), RecordingVolume(), session, opts).also {
            it.initialize(host, opts, LifecycleRegistry(eager()))
            it.use()
            session.report(CastSenderEvents.Connected("Living room"))
        }

    private fun failures(host: FakePluginHost): List<CastSenderEvents.Failed> =
        host.emitted.filter { it.first == "plugin:cast-sender:cast:error" }.map { it.second as CastSenderEvents.Failed }

    @Test
    fun screenSendsTheScreenMessageOnTheReceiverNamespace() =
        runTest {
            val session = FakeSession()
            val sender = connectedSender(session)

            sender.screen(true)
            sender.screen(false)

            assertEquals(listOf(receiverNamespace, receiverNamespace), session.messages.map { it.first })
            assertEquals(parse("""{"type":"screen","on":true}"""), parse(session.messages[0].second))
            assertEquals(parse("""{"type":"screen","on":false}"""), parse(session.messages[1].second))
        }

    @Test
    fun theScreenOptionAsksTheReceiverRightAfterTheSessionStarts() =
        runTest {
            val session = FakeSession()
            connectedSender(session, CastSenderOptions(screen = true))

            assertEquals(parse("""{"type":"screen","on":true}"""), parse(session.messages.single().second))
        }

    @Test
    fun noScreenOptionSendsNothingOnConnect() =
        runTest {
            val session = FakeSession()
            connectedSender(session)

            assertTrue(session.messages.isEmpty())
        }

    @Test
    fun aCustomNamespaceIsUsedForEveryMessage() =
        runTest {
            val session = FakeSession()
            val sender =
                connectedSender(session, CastSenderOptions(customReceiverNamespace = "urn:x-cast:example.test"))

            sender.screen(true)

            assertEquals("urn:x-cast:example.test", session.messages.single().first)
        }

    @Test
    fun feedAndPushLiveSendTheWebShapes() =
        runTest {
            val session = FakeSession()
            val sender = connectedSender(session)
            val entries =
                listOf(
                    CastFeedEntry(at = 0.0, title = "One", range = CastFeedRange(start = 0.0, end = 90.0)),
                    CastFeedEntry(
                        at = 90.0,
                        title = "Two",
                        artist = "A",
                        album = "B",
                        cover = "https://example.test/c.jpg",
                        backdrop = "https://example.test/b.jpg",
                        themeColor = "#112233",
                        next = CastFeedNext(title = "Three", cover = "https://example.test/n.jpg"),
                    ),
                )

            sender.feed(entries)
            sender.pushLive(CastFeedEntry(title = "On air"))

            assertEquals(
                parse(
                    """{"type":"feed","entries":[
                {"at":0.0,"title":"One","range":{"start":0.0,"end":90.0}},
                {"at":90.0,"title":"Two","artist":"A","album":"B","cover":"https://example.test/c.jpg",
                 "backdrop":"https://example.test/b.jpg","themeColor":"#112233",
                 "next":{"title":"Three","cover":"https://example.test/n.jpg"}}]}""",
                ),
                parse(session.messages[0].second),
            )
            assertEquals(parse("""{"type":"live","entry":{"title":"On air"}}"""), parse(session.messages[1].second))
        }

    @Test
    fun nothingIsSentToTheReceiverWithoutASession() =
        runTest {
            val session = FakeSession()
            val opts = CastSenderOptions()
            val sender = CastSenderPlugin(RecordingTransport(), RecordingVolume(), session, opts)
            sender.initialize(FakePluginHost(), opts, LifecycleRegistry(eager()))
            sender.use()

            sender.screen(true)
            sender.feed(listOf(CastFeedEntry(title = "One")))
            sender.pushLive(CastFeedEntry(title = "On air"))

            assertTrue(session.messages.isEmpty())
        }

    @Test
    fun aRefusedReceiverMessageGoesToTheCastErrorEvent() =
        runTest {
            val refusing =
                object : CastSession by FakeSession() {
                    override suspend fun sendMessage(
                        namespace: String,
                        json: String,
                    ) = error("receiver gone")

                    override fun isConnected(): Boolean = true
                }
            val host = FakePluginHost()
            val sender = CastSenderPlugin(RecordingTransport(), RecordingVolume(), refusing, CastSenderOptions())
            sender.initialize(host, CastSenderOptions(), LifecycleRegistry(eager()))
            sender.use()

            sender.screen(true)

            assertEquals("receiver gone", failures(host).single().error.message)
        }

    @Test
    fun theLoadCarriesBackdropThemeColorAndBrandInCustomData() =
        runTest {
            val session = FakeSession()
            val host =
                FakePluginHost().apply {
                    currentItem =
                        object : PlaylistItem {
                            override val id = "ep-1"
                            override val url = "https://example.test/ep-1.mp4"
                            override val title: String? = null
                            override val backdrop: String? = "https://example.test/back.jpg"
                            override val themeColor: String? = "#3366aa"
                        }
                }
            val brand = CastBrand(name = "Example FM", logoUrl = "https://example.test/logo.png", accent = "#cc5500")
            val opts = CastSenderOptions(brand = brand)
            val sender = DefaultMediaSender(session, opts)
            sender.initialize(host, opts, LifecycleRegistry(eager()))
            sender.use()
            session.report(CastSenderEvents.Connected("Living room"))

            sender.castCurrent()

            assertEquals(
                mapOf(
                    "backdrop" to "https://example.test/back.jpg",
                    "themeColor" to "#3366aa",
                    "brand" to
                        mapOf(
                            "name" to "Example FM",
                            "logoUrl" to "https://example.test/logo.png",
                            "accent" to "#cc5500",
                        ),
                ),
                session.loaded?.extras?.get("customData"),
            )
        }

    @Test
    fun theLoadSendsNoCustomDataWhenThereIsNothingToSend() =
        runTest {
            val session = FakeSession()
            val sender = connectedSender(session)

            sender.cast(CastMediaInfo(contentId = "ep-1", contentType = ""), positionSeconds = 0.0)

            assertFalse(checkNotNull(session.loaded).extras.containsKey("customData"))
        }

    private suspend fun TestScope.castingOwnMedia(
        session: FakeSession,
        host: FakePluginHost,
        opts: CastSenderOptions,
    ) {
        val sender = OwnMediaSender(session, opts)
        sender.initialize(host, opts, LifecycleRegistry(eager()))
        sender.use()
        session.report(CastSenderEvents.Connected("Living room"))
        sender.cast(CastMediaInfo(contentId = "mix.mp3", contentType = ""), positionSeconds = 0.0)
    }

    @Test
    fun theFollowUpCarriesBackdropThemeColorAndBrandInTheMetadataCustomData() =
        runTest {
            val session = FakeSession()
            val host = FakePluginHost()
            castingOwnMedia(session, host, CastSenderOptions(brand = CastBrand(name = "Example FM")))

            host.bus.emit(
                MediaSessionEventKeys.MetadataOnPlayer,
                nextTrack.copy(backdrop = "https://example.test/back2.jpg", themeColor = "#aa3366"),
            )

            assertEquals(
                mapOf(
                    "backdrop" to "https://example.test/back2.jpg",
                    "themeColor" to "#aa3366",
                    "brand" to mapOf("name" to "Example FM"),
                ),
                session.nowPlayingUpdates
                    .single()
                    .second.extras["customData"],
            )
        }

    @Test
    fun theFollowUpSendsNoCustomDataWhenThereIsNothingToSend() =
        runTest {
            val session = FakeSession()
            val host = FakePluginHost()
            castingOwnMedia(session, host, CastSenderOptions())

            host.bus.emit(MediaSessionEventKeys.MetadataOnPlayer, nextTrack)

            assertFalse(
                session.nowPlayingUpdates
                    .single()
                    .second.extras
                    .containsKey("customData"),
            )
        }

    @Test
    fun aReceiverErrorMessageBecomesCastErrorWithItsReason() =
        runTest {
            val session = FakeSession()
            val host = FakePluginHost()
            connectedSender(session, host = host)

            session.receive(receiverNamespace, """{"type":"error","reason":"MEDIA_SRC_NOT_SUPPORTED","code":311}""")
            session.receive(receiverNamespace, """{"type":"error","reason":"LOAD_FAILED"}""")
            session.receive(receiverNamespace, "not json")
            session.receive(receiverNamespace, """{"type":"screen"}""")
            session.receive("urn:x-cast:other", """{"type":"error","reason":"IGNORED"}""")

            val failed = failures(host)
            assertEquals(listOf("MEDIA_SRC_NOT_SUPPORTED", "LOAD_FAILED"), failed.map { it.reason })
            assertEquals("MEDIA_SRC_NOT_SUPPORTED", failed[0].error.message)
        }
}
