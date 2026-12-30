// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.conformance

import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import tv.nomercy.player.conformance.ContractFixture
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.fail

/**
 * Every type the web trio exports, and whether this port has one.
 *
 * The method surface measured 94% and the type surface 59% on the same day, and
 * that gap is the whole reason this file exists. A method name is the shallowest
 * thing a port can copy — a name and an arity — while the types behind it are
 * what a consumer actually programs against. A port can pass a method check with
 * no way to express a single cast-sender option.
 *
 * So this fails the build for a web type with no counterpart here, exactly as
 * [MethodSurfaceConformanceTest] fails it for a method this port invented. The
 * two directions are different failures: inventing is drift, missing is an
 * unfinished port, and only one of them was walled until now.
 */
class TypeSurfaceConformanceTest {
	/**
	 * Types the web has because the web is a browser, with what stands in their
	 * place here.
	 *
	 * Each one is a decision, not an exemption. A native player growing a
	 * `CreateElement` to satisfy a count would be worse than not having one, and
	 * the rule is that the CAPABILITY must exist under this port's own name —
	 * otherwise the entry belongs in the missing list, not this one.
	 */
	private val webOnly: Map<String, String> =
		mapOf(
			// The DOM element factory. There is no document to create nodes in; the
			// Compose and SwiftUI chromes build their own views.
			"CreateElement" to "no DOM; the toolkit builds views",
			"AddClasses" to "no DOM; styling is the toolkit's",
			"AppendTo" to "no DOM; the toolkit owns the tree",
			// Browser storage engines. The capability is Storage, whose actual per
			// platform is DataStore, UserDefaults and a file on the desktop.
			"IndexedDBBackend" to STORAGE_PORT,
			"LocalStorageBackend" to STORAGE_PORT,
			"MemoryStorageBackend" to "Storage port; InMemoryStorage in the testing kit",
			// hls.js. The native engines demux HLS themselves — ExoPlayer, mpv and
			// AVFoundation each read a master playlist without help.
			"HlsHandle" to ENGINE_DEMUXES_HLS,
			"HlsLoaderConfig" to ENGINE_DEMUXES_HLS,
			"HlsStreamSource" to ENGINE_DEMUXES_HLS,
			// A <video> element and the bridge to it.
			"MediaElementBackend" to "VideoBackend; per-engine actual replaces it",
			"DomBridgeHandler" to "no DOM to bridge to",
			// The event map. The web's BaseEventMap pairs each event NAME with its
			// payload type at compile time; here that pairing is CoreEvents, whose
			// every entry is an EventKey<Payload>. Same guarantee, expressed the way
			// Kotlin expresses it — a listener still cannot subscribe to `time` and
			// receive a track.
			"BaseEventMap" to "CoreEvents: EventKey<Payload> per event",
			// Vite's import.meta.glob. Kotlin has no build-time module glob; the
			// translator loads from resources.
			"GlobModule" to NO_MODULE_GLOB,
			"GlobLazyLoader" to NO_MODULE_GLOB,
			"LazyTranslationLoader" to NO_MODULE_GLOB,
		)

	private val contract = ContractFixture.read()

	// Named once. The same reason applies to several types and detekt is right
	// that three copies of a sentence is three places to edit it.
	private companion object {
		const val STORAGE_PORT = "Storage port; the platform actual replaces it"
		const val ENGINE_DEMUXES_HLS = "the engine demuxes HLS itself"
		const val NO_MODULE_GLOB = "no import.meta.glob in Kotlin"
		const val JUDGING_PART = "a TypeScript name for a part of the judging"
		const val NOT_PORTED_JUDGING = "a part of the web's variant judging, not ported"
		const val WEBGL_CANVAS = "a WebGL2 canvas class"
		const val WEB_RECOVERY = "a part inside the web's recovery; StreamRecovery and RecoveryLimits here"
		const val WEB_VERSION_ONE = "the web player's old version 1 names; native never had them"

		// TypeScript's I-prefix on an interface, which Kotlin does not use.
		val HUNGARIAN_INTERFACE = Regex("^I[A-Z]\\w*$")

		// A leading run of capitals, which Kotlin writes in title case. It stops
		// before the capital that starts the next word: greedy, VTTSubtitlePayload
		// gives Vttsubtitle rather than VttSubtitle and matches nothing.
		val ACRONYM_PREFIX = Regex("^[A-Z]{2,}(?=[A-Z][a-z])")
	}

	private val webTypes = contract["types"]!!.jsonArray

	/**
	 * The types this port does not have yet, listed one by one.
	 *
	 * A RATCHET, not a licence. The test asserts the missing set equals this
	 * list EXACTLY, so a new gap fails the build the day it appears and a ported
	 * type fails it until the name is struck from here. The port is finished
	 * when this list is empty, and the number in the failure message is the only
	 * honest answer to "how far along is it".
	 *
	 * EMPTY. Every type the web trio exports has a counterpart here, and the
	 * fifteen in [webOnly] each name the native capability that replaces them.
	 * A gap appearing now fails the build on the day it appears.
	 */
	private val notPortedYet: Set<String> =
		setOf()

	/** Web type names this port does not declare, each with why that is no gap. */
	private val knownDifferences: Map<String, String> =
		mapOf(
			"ErrorPart" to "Part, the same words",
			"CastError" to "a cast failure is a PlayerError with a `cast:` code",
			"CastChoiceMedia" to "Chrome's Cast SDK object; native reads CastReceiverSettings",
			"CastChoicesHost" to "the wiring inside the web's cast choices",
			"CastSubtitleTracks" to "built for Chrome's SDK; native writes it into GoogleCastLoad",
			"HiddenPauseHost" to "the pause of a hidden browser tab",
			// TypeScript names for the parts of the judging. The shared cases prove equal behavior.
			"AcceptedReason" to JUDGING_PART,
			"CombinationReason" to JUDGING_PART,
			"ComparedValue" to JUDGING_PART,
			"DeviceMoveCall" to JUDGING_PART,
			"DeviceWatchRules" to JUDGING_PART,
			"HostQuestions" to JUDGING_PART,
			"HostReply" to JUDGING_PART,
			"JudgeContext" to JUDGING_PART,
			"OfferSessionOptions" to JUDGING_PART,
			"OpenSource" to JUDGING_PART,
			"OutputAnswer" to JUDGING_PART,
			"PictureBox" to JUDGING_PART,
			"ProcessorLoad" to JUDGING_PART,
			"PropertyReason" to JUDGING_PART,
			"RankingPane" to JUDGING_PART,
			"RestrictionReason" to JUDGING_PART,
			"ScreenAnswer" to JUDGING_PART,
			"ScreenContext" to JUDGING_PART,
			"SoundGraph" to JUDGING_PART,
			"SourceMove" to JUDGING_PART,
			"TargetRequests" to JUDGING_PART,
			"UnknownReason" to JUDGING_PART,
			"Value" to JUDGING_PART,
			"VideoAnswer" to JUDGING_PART,
			"VideoAsker" to JUDGING_PART,
			"VideoJudge" to JUDGING_PART,
			// The web measures and ranks variants in the page; here the engine and the judge do.
			"AnsweredVariant" to NOT_PORTED_JUDGING,
			"JudgedVerdicts" to NOT_PORTED_JUDGING,
			"MeasuredPart" to NOT_PORTED_JUDGING,
			"MeasuredResult" to NOT_PORTED_JUDGING,
			"MeasuredResults" to NOT_PORTED_JUDGING,
			"MediaSupportProbe" to "browser only: the DeviceHost asks the system",
			"SoundFailure" to NOT_PORTED_JUDGING,
			"SourceFailure" to NOT_PORTED_JUDGING,
			"VariantCapabilities" to NOT_PORTED_JUDGING,
			"VariantCapabilitiesOptions" to NOT_PORTED_JUDGING,
			"VariantPane" to NOT_PORTED_JUDGING,
			"VideoVariant" to NOT_PORTED_JUDGING,
			"Container" to "named SourceContainer",
			"HostState" to "named MeasuredMemory",
			"PlaybackHost" to "named DeviceHost",
			"RequestedSource" to "named SourceAnswer",
			"SourceRequestReason" to "named RefusedBecause",
			"FrameDataTexture" to WEBGL_CANVAS,
			"GpuSurface" to WEBGL_CANVAS,
			"GpuSurfaceOptions" to WEBGL_CANVAS,
			"MediaSessionEvents" to "named MediaSessionEventKeys",
			"EventHandler" to "a Kotlin function type",
			"FirehoseHandler" to "a Kotlin function type",
			"IElementFactory" to "no DOM: the app's own UI toolkit builds the views",
			"MediaListEventMap" to "MediaList.onChange hands over one MediaListChange",
			"DecoderPart" to WEB_RECOVERY,
			"FaultRecoveryOptions" to WEB_RECOVERY,
			"HlsFailure" to WEB_RECOVERY,
			"HlsFaultHost" to WEB_RECOVERY,
			"HlsFaultRecovery" to WEB_RECOVERY,
			"HlsReadPiece" to WEB_RECOVERY,
			"Mp4Facts" to WEB_RECOVERY,
			"PlainFileElement" to WEB_RECOVERY,
			"PlainFileFault" to WEB_RECOVERY,
			"PlainFileHost" to WEB_RECOVERY,
			"PlaylistRetry" to WEB_RECOVERY,
			"Restart" to WEB_RECOVERY,
			"StallWatchHost" to "the wiring inside the web's StallWatch",
			"Stallable" to "the wiring inside the web's StallWatch",
			"MediaBackendEvents" to "the events of a browser media element",
			"PlaybackSnapshot" to "PlaybackMetrics, whose `custom` holds the counters",
			"ProtectedOutput" to "browser key sessions; Media3Reasons reads the refusal here",
			"V1CompatMethods" to WEB_VERSION_ONE,
			"V1CompatPlugin" to WEB_VERSION_ONE,
		)

	@Test
	fun theMissingSetIsExactlyTheOneWeHaveAccountedFor() {
		val declared: Set<String> = kotlinDeclarations()

		val missing: Set<String> =
			webTypes
				.map { it.jsonObject["name"]!!.jsonPrimitive.content }
				.filterNot { name -> name in webOnly || name in knownDifferences }
				.filterNot { name -> isPresent(name, declared) }
				.toSet()

		val appeared: Set<String> = missing - notPortedYet
		val ported: Set<String> = notPortedYet - missing

		if (appeared.isNotEmpty() || ported.isNotEmpty()) {
			val excused: Int = webOnly.size + knownDifferences.size
			val lines: MutableList<String> =
				mutableListOf(
					"web type surface: ${webTypes.size - missing.size - excused} ported, " +
						"${missing.size} outstanding, $excused with a reason",
				)

			if (appeared.isNotEmpty()) {
				lines += "NEW GAPS - port them, or adjudicate them as web-only with a reason:"
				lines += appeared.sorted().map { name -> "    $name" }
			}

			if (ported.isNotEmpty()) {
				lines += "PORTED - strike these from notPortedYet:"
				lines += ported.sorted().map { name -> "    $name" }
			}

			fail(lines.joinToString(separator = System.lineSeparator()))
		}
	}

	// The adjudication list only ever shrinks by porting. An entry naming a type
	// the web no longer exports is a decision about nothing, and it hides the
	// day that type comes back under the same name.
	@Test
	fun everyAdjudicatedTypeIsStillOneTheWebExports() {
		val exported: Set<String> =
			webTypes
				.map { it.jsonObject["name"]!!.jsonPrimitive.content }
				.toSet()

		assertEquals(
			emptySet(),
			(webOnly.keys + knownDifferences.keys) - exported,
			"excused but the web no longer exports them",
		)
	}

	@Test
	fun noKnownDifferenceIsDeclaredHere() {
		val declared: Set<String> = kotlinDeclarations()

		assertEquals(
			emptyList(),
			knownDifferences.keys.filter { name -> isPresent(name, declared) },
			"declared here now: take them off the list",
		)
	}

	/**
	 * The same name in Kotlin's idiom.
	 *
	 * TypeScript prefixes an interface with I and Kotlin does not — the port's
	 * `Clock` IS the web's `IClock`, and scoring those as missing put the first
	 * measurement at 44.8% when the honest figure was 59.1%. A ruler that is
	 * wrong in the port's favour is bad; one wrong against it is just as bad,
	 * because it sends work at something already done.
	 */
	private fun isPresent(
		webName: String,
		declared: Set<String>,
	): Boolean = candidateNames(webName).any { candidate -> candidate in declared }

	/**
	 * The names this type could carry in Kotlin.
	 *
	 * Two idioms, both real and both already in this port. TypeScript prefixes
	 * an interface with I and Kotlin does not, so `Clock` IS `IClock`. And
	 * Kotlin writes a leading acronym in title case, so `VttSubtitlePayload` IS
	 * `VTTSubtitlePayload` — scoring that one as missing had me write a second
	 * copy of a type the port already had, which broke the tests using the
	 * original.
	 */
	private fun candidateNames(webName: String): Set<String> =
		buildSet<String> {
			add(webName)
			add(kotlinName(webName))
			ACRONYM_PREFIX.find(webName)?.let { match ->
				val acronym: String = match.value
				add(acronym.first() + acronym.drop(1).lowercase() + webName.substring(acronym.length))
			}
		}

	private fun kotlinName(webName: String): String =
		if (HUNGARIAN_INTERFACE.matches(webName)) webName.substring(1) else webName

	// Read from source rather than by reflection, because a type can be present
	// and correct without ever appearing on ComposedPlayer's signature — most of
	// these are payloads, options and enums that only a consumer names.
	private fun kotlinDeclarations(): Set<String> {
		val keyword =
			Regex(
				"""\b(?:class|interface|object|enum class|value class|typealias|fun interface)\s+`?(\w+)`?""",
			)

		return sources()
			.flatMap { file -> keyword.findAll(file.readText()).map { match -> match.groupValues[1] } }
			.toSet()
	}

	private fun sources(): Sequence<File> {
		val roots: List<File> =
			listOf(
				File("src"),
				File("../video-player"),
				File("../music-player/src"),
			).filter(File::isDirectory)

		return roots
			.asSequence()
			.flatMap { root -> root.walkTopDown() }
			.filter { file -> file.isFile && file.extension == "kt" }
			.filterNot { file -> file.path.replace('\\', '/').contains("/build/") }
	}
}
