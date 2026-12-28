// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import com.sun.jna.Function
import com.sun.jna.Memory
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.COM.COMUtils
import com.sun.jna.platform.win32.COM.Unknown
import com.sun.jna.platform.win32.Guid.GUID
import com.sun.jna.platform.win32.Guid.IID
import com.sun.jna.platform.win32.Ole32
import com.sun.jna.platform.win32.WTypes
import com.sun.jna.ptr.PointerByReference
import tv.nomercy.player.core.ports.WasapiLoopbackCapture

/** Asks Windows: Direct3D for the chip, DXGI for the screen, the audio endpoint for the sound output. */
internal object WindowsSystem : DesktopSystem {
	override fun chip(): Map<VideoCodec, Boolean>? {
		val device: Unknown = createVideoCapableDevice() ?: return null
		return device.useCom {
			device.child(VTBL_QUERY_INTERFACE, IID(IID_VIDEO_DEVICE))?.useCom { video -> chipCodecsOf(profilesOf(video)) }
		}
	}

	override fun screen(): DesktopScreen? {
		val factory = PointerByReference()
		val made: Int =
			Function
				.getFunction("dxgi", "CreateDXGIFactory1")
				.invokeInt(arrayOf(IID(IID_FACTORY), factory))
		if (!COMUtils.SUCCEEDED(made)) return null
		return Unknown(factory.value).useCom { dxgi -> primaryScreen(dxgi) }
	}

	override fun soundOutput(): DesktopSoundOutput? {
		val com = WasapiLoopbackCapture.NativeWasapiCom
		if (!com.initialize()) return null
		return try {
			com.createDeviceEnumerator()?.useCom { enumerator -> defaultOutput(enumerator) }
		} finally {
			com.uninitialize()
		}
	}
}

/** The codecs among [VIDEO_DECODER_PROFILES] and whether the chip lists one of their profiles. */
internal fun chipCodecsOf(profiles: Set<String>): Map<VideoCodec, Boolean> =
	VIDEO_DECODER_PROFILES.mapValues { (_, wanted) -> wanted.any { it in profiles } }

/** A Bluetooth or USB device says so by its bus; a screen with speakers by its form. */
internal fun outputTypeOf(
	bus: String?,
	formFactor: Int?,
): SoundOutputType =
	when {
		bus?.startsWith("BTH") == true -> SoundOutputType.BLUETOOTH
		bus == "USB" -> SoundOutputType.USB
		formFactor == FORM_DISPLAY -> SoundOutputType.HDMI
		formFactor == FORM_SPEAKERS || formFactor == FORM_HEADPHONES -> SoundOutputType.SPEAKER
		else -> SoundOutputType.UNKNOWN
	}

private fun <Result> Unknown.useCom(read: (Unknown) -> Result): Result =
	try {
		read(this)
	} finally {
		Release()
	}

private fun Unknown.call(
	slot: Int,
	vararg arguments: Any?,
): Boolean = COMUtils.SUCCEEDED(WasapiLoopbackCapture.NativeWasapiCom.invoke(this, slot, *arguments))

/** The object a method hands back through its last argument. */
private fun Unknown.child(
	slot: Int,
	vararg arguments: Any?,
): Unknown? {
	val result = PointerByReference()
	return if (call(slot, *arguments, result) && result.value != null) Unknown(result.value) else null
}

private fun createVideoCapableDevice(): Unknown? {
	val device = PointerByReference()
	val made: Int =
		Function
			.getFunction("d3d11", "D3D11CreateDevice")
			.invokeInt(
				arrayOf(
					Pointer.NULL,
					DRIVER_TYPE_HARDWARE,
					Pointer.NULL,
					0,
					Pointer.NULL,
					0,
					D3D11_SDK_VERSION,
					device,
					Pointer.NULL,
					Pointer.NULL,
				),
			)
	return if (COMUtils.SUCCEEDED(made) && device.value != null) Unknown(device.value) else null
}

private fun profilesOf(videoDevice: Unknown): Set<String> {
	val count: Int = WasapiLoopbackCapture.NativeWasapiCom.invoke(videoDevice, VTBL_PROFILE_COUNT)
	return (0 until count)
		.mapNotNull { index ->
			val profile = GUID.ByReference()
			profile.takeIf { videoDevice.call(VTBL_PROFILE, index, it) }?.toGuidString()?.uppercase()
		}.toSet()
}

private fun primaryScreen(factory: Unknown): DesktopScreen? {
	for (index in 0 until MOST_ADAPTERS) {
		val adapter: Unknown = factory.child(VTBL_ENUM_ADAPTERS, index) ?: break
		val found: DesktopScreen? = adapter.useCom { primaryOutput(it) }
		if (found != null) return found
	}
	return null
}

private fun primaryOutput(adapter: Unknown): DesktopScreen? {
	for (index in 0 until MOST_OUTPUTS) {
		val output: Unknown = adapter.child(VTBL_ENUM_OUTPUTS, index) ?: break
		val found: DesktopScreen? =
			output.useCom { it.child(VTBL_QUERY_INTERFACE, IID(IID_OUTPUT6))?.useCom(::primaryDescription) }
		if (found != null) return found
	}
	return null
}

// DXGI_OUTPUT_DESC1: the name, the desktop rectangle, then the color space. The primary screen starts at 0,0.
private fun primaryDescription(output: Unknown): DesktopScreen? {
	val description = Memory(OUTPUT_DESC_BYTES)
	if (!output.call(VTBL_GET_DESC1, description)) return null
	val left: Int = description.getInt(DESC_LEFT)
	val top: Int = description.getInt(DESC_TOP)
	if (left != 0 || top != 0) return null
	val name: String = description.getWideString(0)
	return DesktopScreen(
		name = name,
		width = description.getInt(DESC_RIGHT),
		height = description.getInt(DESC_BOTTOM),
		refreshHz = refreshRateOf(name),
		isHdr = description.getInt(DESC_COLOR_SPACE) == COLOR_SPACE_HDR10,
	)
}

/** 0 when the system names no rate. */
private fun refreshRateOf(device: String): Int {
	val mode = Memory(DEVMODE_BYTES)
	mode.clear()
	mode.setShort(DEVMODE_SIZE_AT, DEVMODE_BYTES.toInt().toShort())
	val isRead: Int =
		Function
			.getFunction("user32", "EnumDisplaySettingsW", Function.ALT_CONVENTION)
			.invokeInt(arrayOf(WString(device), CURRENT_SETTINGS, mode))
	return if (isRead == 0) 0 else mode.getInt(DEVMODE_FREQUENCY_AT)
}

private fun defaultOutput(enumerator: Unknown): DesktopSoundOutput? {
	val device: Unknown = enumerator.child(VTBL_DEFAULT_ENDPOINT, RENDER, CONSOLE) ?: return null
	return device.useCom {
		val store: Unknown? = device.child(VTBL_OPEN_PROPERTY_STORE, STGM_READ)
		val names: Triple<String?, String?, Int?> =
			store?.useCom {
				Triple(
					it.property(DEVICE_PROPERTIES, FRIENDLY_NAME) as? String,
					it.property(DEVICE_PROPERTIES, ENUMERATOR_NAME) as? String,
					it.property(ENDPOINT_PROPERTIES, FORM_FACTOR) as? Int,
				)
			} ?: Triple(null, null, null)
		mixFormatOf(device)?.let { (channels, rate) ->
			DesktopSoundOutput(names.first, outputTypeOf(names.second, names.third), channels, rate)
		}
	}
}

private fun mixFormatOf(device: Unknown): Pair<Int, Int>? {
	val client: Unknown =
		device.child(VTBL_ACTIVATE, IID(IID_AUDIO_CLIENT), WTypes.CLSCTX_ALL, Pointer.NULL) ?: return null
	return client.useCom {
		val format = PointerByReference()
		val isAnswered: Boolean = client.call(VTBL_GET_MIX_FORMAT, format)
		format.value?.takeIf { isAnswered }?.let { found ->
			val read = found.getShort(FORMAT_CHANNELS_AT).toInt() to found.getInt(FORMAT_RATE_AT)
			Ole32.INSTANCE.CoTaskMemFree(found)
			read
		}
	}
}

/** A string or a number of the device, or null. */
private fun Unknown.property(
	set: String,
	id: Int,
): Any? {
	val key = Memory(PROPERTY_KEY_BYTES)
	val guid = GUID.ByReference(GUID.fromString(set))
	guid.write()
	key.write(0, guid.pointer.getByteArray(0, GUID_BYTES), 0, GUID_BYTES)
	key.setInt(GUID_BYTES.toLong(), id)
	val value = Memory(PROPERTY_VALUE_BYTES)
	value.clear()
	if (!call(VTBL_GET_VALUE, key, value)) return null
	val read: Any? =
		when (value.getShort(0).toInt()) {
			VT_UI4 -> value.getInt(PROPERTY_DATA_AT)
			VT_LPWSTR -> value.getPointer(PROPERTY_DATA_AT).getWideString(0)
			else -> null
		}
	Function.getFunction("ole32", "PropVariantClear").invokeInt(arrayOf(value))
	return read
}

// DXVA profile GUIDs (dxva.h): a codec is on the chip when one of its profiles is listed.
internal val VIDEO_DECODER_PROFILES: Map<VideoCodec, Set<String>> =
	mapOf(
		VideoCodec.H264 to
			setOf(
				"{1B81BE67-A0C7-11D3-B984-00C04F2E73C5}",
				"{1B81BE68-A0C7-11D3-B984-00C04F2E73C5}",
			),
		VideoCodec.H265 to
			setOf(
				"{5B11D51B-2F4C-4452-BCC3-09F2A1160CC0}",
				"{107AF0E0-EF1A-4D19-ABA8-67A163073D13}",
			),
		VideoCodec.VP9 to
			setOf(
				"{463707F8-A1D0-4585-876D-83AA6D60B89E}",
				"{A4C749EF-6ECF-48AA-8448-50A7A1165FF7}",
			),
		VideoCodec.AV1 to setOf("{B8BE4CCB-CF53-46BA-8D59-D6B8A6DA5D2A}"),
		VideoCodec.VP8 to setOf("{90B899EA-3A62-4705-88B3-8DF04B2744E7}"),
		VideoCodec.MPEG2 to setOf("{EE27417F-5E28-4E65-BEEA-1D26B508ADC9}"),
		VideoCodec.VC1 to setOf("{1B81BEA3-A0C7-11D3-B984-00C04F2E73C5}"),
	)

private const val DRIVER_TYPE_HARDWARE = 1
private const val D3D11_SDK_VERSION = 7
private const val IID_VIDEO_DEVICE = "{10EC4D5B-975A-4689-B9E4-D0AAC30FE333}"
private const val IID_FACTORY = "{770AAE78-F26F-4DBA-A829-253C83D1B387}"
private const val IID_OUTPUT6 = "{068346E8-AAEC-4B84-ADD7-137F513F77A1}"
private const val IID_AUDIO_CLIENT = "{1CB9AD4C-DBFA-4C32-B178-C2F568A703B2}"

// Vtable slots, counted from QueryInterface at 0.
private const val VTBL_QUERY_INTERFACE = 0
private const val VTBL_PROFILE_COUNT = 11
private const val VTBL_PROFILE = 12
private const val VTBL_ENUM_ADAPTERS = 7
private const val VTBL_ENUM_OUTPUTS = 7
private const val VTBL_GET_DESC1 = 27
private const val VTBL_DEFAULT_ENDPOINT = 4
private const val VTBL_ACTIVATE = 3
private const val VTBL_OPEN_PROPERTY_STORE = 4
private const val VTBL_GET_VALUE = 5
private const val VTBL_GET_MIX_FORMAT = 8

private const val MOST_ADAPTERS = 8
private const val MOST_OUTPUTS = 8
private const val OUTPUT_DESC_BYTES = 256L
private const val DESC_LEFT = 64L
private const val DESC_TOP = 68L
private const val DESC_RIGHT = 72L
private const val DESC_BOTTOM = 76L
private const val DESC_COLOR_SPACE = 100L
private const val COLOR_SPACE_HDR10 = 12

private const val DEVMODE_BYTES = 220L
private const val DEVMODE_SIZE_AT = 68L
private const val DEVMODE_FREQUENCY_AT = 184L
private const val CURRENT_SETTINGS = -1

private const val RENDER = 0
private const val CONSOLE = 0
private const val STGM_READ = 0
private const val DEVICE_PROPERTIES = "{A45C254E-DF1C-4EFD-8020-67D146A850E0}"
private const val ENDPOINT_PROPERTIES = "{1DA5D803-D492-4EDD-8C23-E0C0FFEE7F0E}"
private const val FRIENDLY_NAME = 14
private const val ENUMERATOR_NAME = 24
private const val FORM_FACTOR = 0
private const val FORM_SPEAKERS = 1
private const val FORM_HEADPHONES = 3
private const val FORM_DISPLAY = 9
private const val GUID_BYTES = 16
private const val PROPERTY_KEY_BYTES = 20L
private const val PROPERTY_VALUE_BYTES = 24L
private const val PROPERTY_DATA_AT = 8L
private const val VT_UI4 = 19
private const val VT_LPWSTR = 31
private const val FORMAT_CHANNELS_AT = 2L
private const val FORMAT_RATE_AT = 4L
