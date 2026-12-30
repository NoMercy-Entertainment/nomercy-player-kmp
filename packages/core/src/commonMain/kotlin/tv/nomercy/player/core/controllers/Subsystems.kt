// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import tv.nomercy.player.core.media.PlayerMediaList
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.plugin.PluginRegistryStore
import tv.nomercy.player.core.ports.CueParserRegistry
import tv.nomercy.player.core.ports.PlayerStreamRegistry

// The parts an app replaces at setup. Each takes over what the built-in one
// already held, so calls made before setup are not lost; a part left out stays.
internal fun ComposedPlayer.adoptSubsystems(config: PlayerConfig) {
	config.eventBus?.let { context.emitter.useBus(it()) }
	config.mediaList?.let { adoptMediaLists(it) }
	config.shuffleStrategy?.let { context.queue.setShuffleStrategy(it) }
	config.urlResolver?.let { urlResolver(it) }
	config.cueParserRegistry?.let { adoptCueParsers(it()) }
	config.streamRegistry?.let { adoptStreams(it()) }
	config.lifecycleRegistry?.let { plugins.lifecycles = it }
	config.pluginRegistry?.let { adoptPlugins(it()) }
}

private fun ComposedPlayer.adoptMediaLists(make: () -> PlayerMediaList<PlaylistItem>) {
	context.queue = make().takingOver(context.queue)
	context.backlog = make().takingOver(context.backlog)
	context.queueWired = false
	queue.wireQueue()
}

private fun PlayerMediaList<PlaylistItem>.takingOver(
	old: PlayerMediaList<PlaylistItem>,
): PlayerMediaList<PlaylistItem> {
	set(old.get())
	old.current()?.let { setCurrent(it) }
	return this
}

// Below the given registry's own entries, so what the app put there still wins.
private fun ComposedPlayer.adoptCueParsers(next: CueParserRegistry) {
	val added: List<String> = cueParsers.list().asReversed().filter { next.findById(it) == null }
	added.mapNotNull(cueParsers::findById).forEach { next.register(it, atLowestPriority = true) }
	cueParsers = next
}

private fun ComposedPlayer.adoptStreams(next: PlayerStreamRegistry) {
	val added: List<String> = streamFactories.list().filter { next.findById(it) == null }
	added.mapNotNull(streamFactories::findById).forEach { next.register(it, atLowestPriority = true) }
	streamFactories = next
}

private fun ComposedPlayer.adoptPlugins(next: PluginRegistryStore) {
	plugins.store.entries().forEach(next::add)
	plugins.store = next
}
