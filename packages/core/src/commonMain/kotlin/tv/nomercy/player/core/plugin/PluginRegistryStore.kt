// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.plugin

/** One registered plugin and the registry that cleans up after it. */
public data class PluginRegistryEntry(
	val instance: Plugin<*>,
	val lifecycle: LifecycleRegistry,
)

/** Where the registered plugins are kept, in registration order. */
public interface PluginRegistryStore {
	public fun entries(): List<PluginRegistryEntry>

	public fun add(entry: PluginRegistryEntry)

	public fun remove(id: String)
}

public class MapPluginRegistryStore : PluginRegistryStore {
	private val byId: LinkedHashMap<String, PluginRegistryEntry> = LinkedHashMap()

	override fun entries(): List<PluginRegistryEntry> = byId.values.toList()

	override fun add(entry: PluginRegistryEntry) {
		byId[entry.instance.id] = entry
	}

	override fun remove(id: String) {
		byId.remove(id)
	}
}
