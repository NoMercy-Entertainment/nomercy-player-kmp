// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.natives.libmpv

import com.sun.jna.Pointer
import com.sun.jna.ptr.PointerByReference
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantReadWriteLock

// A call into a destroyed handle hangs or ends the process, and any thread may still ask after a release.

/** libmpv for one handle: once [shut], every call answers empty without reaching native code. */
internal class ReleasableLibMpv(
	private val mpv: LibMpv,
) : LibMpv by mpv {
	private val calls = ReentrantReadWriteLock()

	@Volatile var isShut: Boolean = false
		private set

	private val lastAnswers = ConcurrentHashMap<String, String>()

	/** What [name] reads now, or what it last read once [shut]. */
	fun answer(
		handle: MpvHandle,
		name: String,
	): String? {
		val value: String? = property(handle, name)
		if (value != null) {
			lastAnswers[name] = value
		} else if (!isShut) {
			lastAnswers.remove(name)
		}
		return value ?: lastAnswers[name]
	}

	/** Refuses new calls, waits for the ones inside, then runs [destroy] on the real library. */
	fun shut(destroy: LibMpv.() -> Unit) {
		isShut = true
		// A call that never comes back keeps the handle: leaking it beats freeing it under that call.
		if (!calls.writeLock().tryLock(SHUT_WAIT_MS, TimeUnit.MILLISECONDS)) return
		try {
			mpv.destroy()
		} finally {
			calls.writeLock().unlock()
		}
	}

	private inline fun <T> pass(
		ifShut: T,
		call: () -> T,
	): T {
		if (isShut) return ifShut
		calls.readLock().lock()
		try {
			return if (isShut) ifShut else call()
		} finally {
			calls.readLock().unlock()
		}
	}

	override fun mpv_initialize(handle: MpvHandle): Int = pass(GONE) { mpv.mpv_initialize(handle) }

	override fun mpv_terminate_destroy(handle: MpvHandle): Unit = shut { mpv_terminate_destroy(handle) }

	override fun mpv_set_option_string(
		handle: MpvHandle,
		name: String,
		data: String,
	): Int = pass(GONE) { mpv.mpv_set_option_string(handle, name, data) }

	override fun mpv_set_property_string(
		handle: MpvHandle,
		name: String,
		data: String,
	): Int = pass(GONE) { mpv.mpv_set_property_string(handle, name, data) }

	override fun mpv_get_property_string(
		handle: MpvHandle,
		name: String,
	): Pointer? = pass(null) { mpv.mpv_get_property_string(handle, name) }

	override fun mpv_command(
		handle: MpvHandle,
		args: Array<String?>,
	): Int = pass(GONE) { mpv.mpv_command(handle, args) }

	override fun mpv_render_context_create(
		context: PointerByReference,
		handle: MpvHandle,
		params: Pointer,
	): Int = pass(GONE) { mpv.mpv_render_context_create(context, handle, params) }

	override fun mpv_render_context_render(
		context: Pointer,
		params: Pointer,
	): Int = pass(GONE) { mpv.mpv_render_context_render(context, params) }

	override fun mpv_render_context_free(context: Pointer): Unit = pass(Unit) { mpv.mpv_render_context_free(context) }

	override fun mpv_wait_event(
		handle: MpvHandle,
		timeoutSeconds: Double,
	): MpvEvent.ByReference? = pass(null) { mpv.mpv_wait_event(handle, timeoutSeconds) }

	override fun mpv_wakeup(handle: MpvHandle): Unit = pass(Unit) { mpv.mpv_wakeup(handle) }

	private companion object {
		// MPV_ERROR_UNINITIALIZED from client.h.
		const val GONE: Int = -3
		const val SHUT_WAIT_MS: Long = 2_000L
	}
}
