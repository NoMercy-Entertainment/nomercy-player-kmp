// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.preferences

import tv.nomercy.player.core.controllers.InMemoryStorage
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.AudioTrack
import tv.nomercy.player.core.ports.SubtitleTrack
import tv.nomercy.player.testing.FakeVideoBackend
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.VideoItem

internal abstract class VideoPreferencesScene {
	protected class Rig(
		val player: NMVideoPlayer,
		val backend: FakeVideoBackend,
		val plugin: VideoPreferencesPlugin,
	)

	// The player's recurring timers need their own clock. Wait for writes through the plugin.
	protected suspend fun rig(
		opts: VideoPreferencesOptions = VideoPreferencesOptions(),
		storage: InMemoryStorage = InMemoryStorage(),
		config: PlayerConfig = PlayerConfig(),
		backend: FakeVideoBackend = FakeVideoBackend(),
	): Rig {
		// Isolate each player's saved choices from the platform store.
		val player = NMVideoPlayer(backend = backend, video = backend, storage = storage)
		player.setup(config)
		player.queue(listOf(VideoItem(id = "a", url = "https://media.example.test/a.m3u8", title = "A")))

		val plugin = VideoPreferencesPlugin(player, opts)
		player.addPlugin(plugin)
		return Rig(player, backend, plugin)
	}

	protected val english = SubtitleTrack(id = "s-eng", language = "eng", label = "English")
	protected val dutch = SubtitleTrack(id = "s-nld", language = "nld", label = "Nederlands")
	protected val german = SubtitleTrack(id = "s-deu", language = "deu", label = "Deutsch")
	protected val audioEnglish = AudioTrack(id = "a-eng", language = "eng", label = "English")
	protected val audioDutch = AudioTrack(id = "a-nld", language = "nld", label = "Nederlands")
	protected val audioJapanese = AudioTrack(id = "a-jpn", language = "jpn", label = "日本語")
}
