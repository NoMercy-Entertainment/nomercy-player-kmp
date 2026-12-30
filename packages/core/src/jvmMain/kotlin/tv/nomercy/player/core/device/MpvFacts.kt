// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import tv.nomercy.player.core.natives.libmpv.LibMpv
import tv.nomercy.player.core.natives.libmpv.MpvHandle
import tv.nomercy.player.core.natives.libmpv.property
import tv.nomercy.player.core.ports.engines.MpvVideoEngineProvider
import tv.nomercy.player.core.ports.mpvDecodingOptions

/** One decoder of mpv: the codec by its ffmpeg name, and the driver that decodes it. */
internal data class MpvDecoder(
	val codec: String,
	val driver: String,
)

/** What mpv tells about itself before it plays a file. */
internal data class MpvFacts(
	val version: String,
	val decoders: List<MpvDecoder>,
	val demuxers: Set<String>,
	/** The hwdec option as the player runs it: "no" decodes everything on the processor. */
	val hardwareDecoding: String,
)

/** Asks an mpv handle of its own, so a playing film is never touched. Null: mpv gave no answer. */
internal fun <Value> queryMpv(
	mpv: LibMpv,
	read: LibMpv.(MpvHandle) -> Value,
): Value? {
	val handle: MpvHandle = mpv.mpv_create() ?: return null
	return try {
		for ((name, value) in mpvDecodingOptions) mpv.mpv_set_option_string(handle, name, value)
		if (mpv.mpv_initialize(handle) < 0) null else mpv.read(handle)
	} finally {
		mpv.mpv_terminate_destroy(handle)
	}
}

/** The facts of the libmpv this computer loads. Null: there is none, or it gave no answer. */
internal fun machineMpvFacts(): MpvFacts? = machineMpv()?.let(::readMpvFacts)

internal fun machineMpv(): LibMpv? = if (MpvVideoEngineProvider.isAvailable()) LibMpv.load() else null

internal fun readMpvFacts(mpv: LibMpv): MpvFacts? = queryMpv(mpv, LibMpv::factsOf)

private fun LibMpv.factsOf(handle: MpvHandle): MpvFacts? {
	val version: String? = property(handle, "mpv-version")
	val count: Int? = property(handle, "$DECODER_LIST/count")?.toIntOrNull()
	val demuxers: String? = property(handle, "demuxer-lavf-list")
	val hardwareDecoding: String? = property(handle, "hwdec")
	if (version == null || count == null) return null
	if (demuxers == null || hardwareDecoding == null) return null
	return MpvFacts(
		version = version,
		decoders = (0 until count).mapNotNull { index -> decoderAt(handle, index) },
		demuxers = demuxers.split(',').filterTo(mutableSetOf(), String::isNotBlank),
		hardwareDecoding = hardwareDecoding,
	)
}

private fun LibMpv.decoderAt(
	handle: MpvHandle,
	index: Int,
): MpvDecoder? {
	val codec: String = property(handle, "$DECODER_LIST/$index/codec") ?: return null
	val driver: String = property(handle, "$DECODER_LIST/$index/driver") ?: return null
	return MpvDecoder(codec, driver)
}

private const val DECODER_LIST: String = "decoder-list"
