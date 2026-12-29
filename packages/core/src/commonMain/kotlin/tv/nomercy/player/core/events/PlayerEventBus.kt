// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.events

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized

/** What carries the player's events. [MapEventBus] unless `PlayerConfig.eventBus` gives another. */
public interface PlayerEventBus {
	public fun on(
		name: String,
		fn: (Any?) -> Unit,
	)

	public fun off(
		name: String,
		fn: (Any?) -> Unit,
	)

	public fun emit(
		name: String,
		data: Any?,
	)

	public fun hasListeners(name: String): Boolean

	public fun listenerCount(): Int

	public fun listenersOf(name: String): List<(Any?) -> Unit>
}

public class MapEventBus : PlayerEventBus {
	private val listeners: MutableMap<String, MutableList<(Any?) -> Unit>> = mutableMapOf()
	private val lock: SynchronizedObject = SynchronizedObject()

	override fun on(
		name: String,
		fn: (Any?) -> Unit,
	): Unit =
		synchronized(lock) {
			listeners.getOrPut(name) { mutableListOf() }.add(fn)
		}.let {}

	override fun off(
		name: String,
		fn: (Any?) -> Unit,
	): Unit =
		synchronized(lock) {
			val list = listeners[name]
			list?.removeAll { it === fn }
			if (list?.isEmpty() == true) listeners.remove(name)
		}

	override fun emit(
		name: String,
		data: Any?,
	): Unit = listenersOf(name).forEach { it(data) }

	override fun hasListeners(name: String): Boolean = synchronized(lock) { listeners[name] != null }

	override fun listenerCount(): Int = synchronized(lock) { listeners.values.sumOf { it.size } }

	override fun listenersOf(name: String): List<(Any?) -> Unit> =
		synchronized(lock) { listeners[name]?.toList() ?: emptyList() }
}
