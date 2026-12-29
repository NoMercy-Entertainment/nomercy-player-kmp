// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

// Generated from the player contract (nomercy-player-conformance, contract/source).
// Do not edit: change the source and run `yarn generate:code`.

package tv.nomercy.player.core.controllers

import tv.nomercy.player.core.plugin.ChromeSlot
import tv.nomercy.player.core.plugin.ContributionBinding
import tv.nomercy.player.core.plugin.Plugin
import tv.nomercy.player.core.ports.CueParser
import tv.nomercy.player.core.ports.StreamFactory

internal interface PluginMountMethods {
	/** Add a plugin and give the player back, so calls chain. */
	suspend fun <O : Any> addPlugin(
		plugin: Plugin<O>,
		opts: O?,
	): ComposedPlayer

	/** Remove a plugin you added. */
	fun removePlugin(plugin: Plugin<*>)

	/** Remove the plugin with this id. */
	fun removePluginById(id: String)
}

internal interface PluginLookupMethods {
	/** The added plugin, or nothing. */
	fun getPlugin(id: String): Plugin<*>?

	/** The plugin with this id, or nothing. */
	fun getPluginById(id: String): Plugin<*>?

	/** Every plugin of the player. */
	fun plugins(): List<Plugin<*>>

	/** Every plugin that is switched on. */
	fun enabledPlugins(): List<Plugin<*>>

	/** What the plugins add to one place of the player chrome. */
	fun contributions(slot: ChromeSlot): List<ContributionBinding>
}

internal interface RegistrationMethods {
	/** Add a way to open a stream. */
	fun registerStream(
		factory: StreamFactory,
		atLowestPriority: Boolean,
	): ComposedPlayer

	/** Remove the way to open a stream with this id. */
	fun unregisterStream(id: String): ComposedPlayer

	/** Add a reader for a subtitle or lyric format. */
	fun registerCueParser(
		parser: CueParser<*>,
		atLowestPriority: Boolean,
	)

	/** Remove the reader with this id. */
	fun unregisterCueParser(id: String)
}

/** What an app adds to the player. */
internal interface PluginMethods :
	PluginMountMethods,
	PluginLookupMethods,
	RegistrationMethods

/** Compiles only while [ComposedPlayer] has every method above. */
internal class PluginMethodsProof(
	private val player: ComposedPlayer,
) : PluginMethods {
	override suspend fun <O : Any> addPlugin(
		plugin: Plugin<O>,
		opts: O?,
	): ComposedPlayer = player.addPlugin(plugin, opts)

	override fun removePlugin(plugin: Plugin<*>): Unit = player.removePlugin(plugin)

	override fun removePluginById(id: String): Unit = player.removePluginById(id)

	override fun getPlugin(id: String): Plugin<*>? = player.getPlugin(id)

	override fun getPluginById(id: String): Plugin<*>? = player.getPluginById(id)

	override fun plugins(): List<Plugin<*>> = player.plugins()

	override fun enabledPlugins(): List<Plugin<*>> = player.enabledPlugins()

	override fun contributions(slot: ChromeSlot): List<ContributionBinding> = player.contributions(slot)

	override fun registerStream(
		factory: StreamFactory,
		atLowestPriority: Boolean,
	): ComposedPlayer = player.registerStream(factory, atLowestPriority)

	override fun unregisterStream(id: String): ComposedPlayer = player.unregisterStream(id)

	override fun registerCueParser(
		parser: CueParser<*>,
		atLowestPriority: Boolean,
	): Unit = player.registerCueParser(parser, atLowestPriority)

	override fun unregisterCueParser(id: String): Unit = player.unregisterCueParser(id)
}
