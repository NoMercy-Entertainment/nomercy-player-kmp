// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import com.sun.jna.Memory
import com.sun.jna.Pointer
import com.sun.jna.ptr.PointerByReference
import tv.nomercy.player.core.natives.libmpv.LibMpv
import tv.nomercy.player.core.natives.libmpv.MPV_RENDER_API_TYPE_SW
import tv.nomercy.player.core.natives.libmpv.MpvHandle
import tv.nomercy.player.core.natives.libmpv.MpvRenderParamType
import tv.nomercy.player.core.natives.libmpv.MpvRenderParams
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

private const val FRAME_MS = 16L
private const val QUARTER_TURN = 90
private const val HALF_TURN = 180
private const val THREE_QUARTERS = 270
private const val BYTES_PER_PIXEL = 4

internal class MpvSoftwareRenderer(
	private val mpv: LibMpv,
	private val handle: MpvHandle,
	private val property: (String) -> String?,
	private val bus: StringEventBus,
	private val drawn: () -> Unit,
) {
	private val renderer =
		Executors.newSingleThreadScheduledExecutor { runnable ->
			Thread(runnable, "nomercy-mpv-render").apply { isDaemon = true }
		}

	private var context: Pointer? = null
	private val parameters = MpvRenderParams().string(MpvRenderParamType.API_TYPE, MPV_RENDER_API_TYPE_SW)
	private var pixels: Memory? = null
	private var rotated: ByteBuffer? = null
	private var shown: VideoSize? = null
	private var sink: VideoFrameSink? = null
	private var preparing = false

	@Volatile var holdAt: Double? = null

	val attached: Boolean get() = sink != null

	fun attach(target: VideoFrameSink) {
		require(context == null) { "a frame sink is attached once, before playback" }
		val holder = PointerByReference()
		val created = mpv.mpv_render_context_create(holder, handle, parameters.pack())
		require(created >= 0) { "libmpv would not create a software renderer: ${mpv.mpv_error_string(created)}" }
		context = holder.value
		sink = target
		renderer.scheduleAtFixedRate(::render, 0L, FRAME_MS, TimeUnit.MILLISECONDS)
	}

	@Synchronized
	fun clear() {
		preparing = true
		shown = null
		sink?.clear()
	}

	@Synchronized
	fun resume() {
		preparing = false
	}

	fun stop() {
		renderer.shutdown()
		renderer.awaitTermination(1, TimeUnit.SECONDS)
	}

	fun free(library: LibMpv) {
		context?.let(library::mpv_render_context_free)
		context = null
	}

	fun size(): VideoSize? = geometry()?.display

	// The software output leaves the container rotation on the frame. Only apply the unconsumed turn.
	private fun geometry(): Geometry? {
		val width = property("video-params/dw")?.toIntOrNull() ?: return null
		val height = property("video-params/dh")?.toIntOrNull() ?: return null
		val rotation = property("video-out-params/rotate")?.toIntOrNull() ?: 0
		return VideoSize.of(width, height)?.let { Geometry(it, rotation) }
	}

	@Synchronized
	private fun render() {
		if (preparing) return
		val target = sink ?: return
		try {
			geometry()?.let { draw(it, target) }
		} catch (failure: IllegalStateException) {
			bus.emit(BackendEvents.STREAM_ERROR, failure.message)
		} catch (failure: IllegalArgumentException) {
			bus.emit(BackendEvents.STREAM_ERROR, failure.message)
		}
	}

	private fun draw(
		geometry: Geometry,
		target: VideoFrameSink,
	) {
		val size = geometry.display
		if (shown != size) {
			shown = size
			target.format(size.width, size.height)
			bus.emit(CanonicalBackendEvent.VIDEO_SIZE)
		}
		val (width, height) = geometry.stored
		val stride = width.toLong() * BYTES_PER_PIXEL
		val bytes = stride * height
		val buffer = pixels?.takeIf { it.size() == bytes } ?: Memory(bytes).also { pixels = it }
		val params =
			MpvRenderParams()
				.ints(MpvRenderParamType.SW_SIZE, width, height)
				.string(MpvRenderParamType.SW_FORMAT, target.pixelOrder.mpvSwFormat)
				.size(MpvRenderParamType.SW_STRIDE, stride)
				.pointer(MpvRenderParamType.SW_POINTER, buffer)
		val result = mpv.mpv_render_context_render(context ?: return, params.pack())
		if (result < 0) {
			bus.emit(BackendEvents.STREAM_ERROR, mpv.mpv_error_string(result))
			return
		}
		if (pastCut()) return
		val source = buffer.getByteBuffer(0, bytes)
		target.display(if (geometry.rotated) turn(source, geometry) else source)
		drawn()
	}

	// Rendering runs faster than time events. Check the decoded clock, never a pending seek target.
	private fun pastCut(): Boolean {
		val end = holdAt ?: return false
		val position = property("time-pos")?.toDoubleOrNull() ?: return true
		return position >= end
	}

	private fun turn(
		source: ByteBuffer,
		geometry: Geometry,
	): ByteBuffer {
		val bytes = source.capacity()
		val buffer = rotated?.takeIf { it.capacity() == bytes } ?: ByteBuffer.allocateDirect(bytes).also { rotated = it }
		val input = source.order(ByteOrder.nativeOrder()).asIntBuffer()
		// Android before 14 gives a plain Buffer back from `clear`, which has no byte order.
		buffer.clear()
		val output = buffer.order(ByteOrder.nativeOrder()).asIntBuffer()
		val (width, height) = geometry.stored
		for (y in 0 until height) {
			for (x in 0 until width) {
				output.put(geometry.index(x, y), input.get(y * width + x))
			}
		}
		return buffer
	}

	private class Geometry(
		val stored: VideoSize,
		val rotation: Int,
	) {
		private val swap = rotation == QUARTER_TURN || rotation == THREE_QUARTERS
		val rotated = swap || rotation == HALF_TURN
		val display = if (swap) VideoSize(stored.height, stored.width) else stored

		fun index(
			x: Int,
			y: Int,
		): Int =
			when (rotation) {
				QUARTER_TURN -> x * stored.height + stored.height - 1 - y
				THREE_QUARTERS -> (stored.width - 1 - x) * stored.height + y
				else -> (stored.height - 1 - y) * stored.width + stored.width - 1 - x
			}
	}
}
