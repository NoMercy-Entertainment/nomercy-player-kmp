// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import tv.nomercy.player.core.natives.libmpv.LibMpv
import tv.nomercy.player.core.natives.libmpv.MpvEvent
import tv.nomercy.player.core.natives.libmpv.MpvEventId
import tv.nomercy.player.core.natives.libmpv.MpvHandle
import java.lang.reflect.Proxy
import java.util.Collections
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicLong

/** A libmpv that keeps the string properties set on each handle and answers every other call with a zero. */
internal class FakeLibMpv(
	/** What every handle answers before anything is set on it. */
	private val builtIn: Map<String, String> = emptyMap(),
	/** Null: mpv has shut down. Otherwise the next event, or null when none is waiting. */
	private val nextEvent: (() -> MpvEvent.ByReference?)? = null,
) {
	data class PropertySet(
		val handle: MpvHandle,
		val name: String,
		val value: String,
	)

	init {
		// The real library loads JNA before an engine exists. Loaded by the engine's own threads it can take seconds.
		check(Native.POINTER_SIZE > 0) { "JNA did not load" }
	}

	private val nextHandle = AtomicLong(HANDLE_BASE)

	// Copy-on-write: a test reads these while the engine's threads still add to them.
	val properties: MutableList<PropertySet> = CopyOnWriteArrayList()

	/** Every command, as its words. */
	val commands: MutableList<List<String>> = CopyOnWriteArrayList()
	val languagesAtOpen: MutableList<String?> = CopyOnWriteArrayList()

	/** Every call on a handle that was already destroyed. Real mpv hangs or crashes there, so this one hangs. */
	val callsAfterDestroy: MutableList<String> = CopyOnWriteArrayList()

	private val destroyed: MutableSet<MpvHandle> = Collections.synchronizedSet(mutableSetOf())

	val library: LibMpv =
		Proxy.newProxyInstance(
			LibMpv::class.java.classLoader,
			arrayOf(LibMpv::class.java),
		) { _, method, args ->
			val handle: MpvHandle? = args?.firstOrNull() as? MpvHandle
			if (handle != null && handle in destroyed) hang(method.name)
			if (handle != null && method.name == "mpv_terminate_destroy") destroyed += handle
			when (method.name) {
				"mpv_create" -> MpvHandle(Pointer(nextHandle.incrementAndGet()))
				"mpv_wait_event" -> waitEvent()
				"mpv_set_property_string", "mpv_set_option_string" -> {
					properties += PropertySet(args[0] as MpvHandle, args[1] as String, args[2] as String)
					0
				}
				"mpv_command" -> {
					val words = (args[1] as Array<*>).filterNotNull().map(Any::toString)
					if (words.firstOrNull() == "loadfile") {
						languagesAtOpen += properties.lastOrNull { it.handle == handle && it.name == "alang" }?.value
					}
					commands += words
					0
				}
				"mpv_get_property_string" -> {
					val name: String = args[1] as String
					(lastValue(args[0] as MpvHandle, name) ?: builtIn[name])?.let(::nativeString)
				}
				else ->
					when (method.returnType) {
						Int::class.javaPrimitiveType -> 0
						Double::class.javaPrimitiveType -> 0.0
						Boolean::class.javaPrimitiveType -> false
						String::class.java -> ""
						else -> null
					}
			}
		} as LibMpv

	private fun hang(call: String) {
		callsAfterDestroy += call
		CountDownLatch(1).await()
	}

	private fun waitEvent(): MpvEvent.ByReference {
		val none = if (nextEvent == null) MpvEventId.SHUTDOWN else MpvEventId.NONE
		return nextEvent?.invoke() ?: MpvEvent.ByReference().apply { eventId = none }
	}

	fun valuesOf(name: String): List<String> = properties.filter { it.name == name }.map { it.value }

	/** The last value of [name] on each handle, by handle address. */
	fun lastValuePerHandle(name: String): Map<String, String> =
		properties.filter { it.name == name }.associate { it.handle.pointer.toString() to it.value }

	private fun lastValue(
		handle: MpvHandle,
		name: String,
	): String? = lastValuePerHandle(name)[handle.pointer.toString()]

	private fun nativeString(value: String): Pointer = Memory(value.toByteArray().size + 1L).apply { setString(0, value) }

	private companion object {
		const val HANDLE_BASE = 0x1000L
	}
}
