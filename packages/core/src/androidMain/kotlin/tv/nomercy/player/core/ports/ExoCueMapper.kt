// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.graphics.Typeface
import android.text.Layout
import android.text.Spanned
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import androidx.annotation.OptIn
import androidx.media3.common.text.Cue
import androidx.media3.common.text.RubySpan
import androidx.media3.common.util.UnstableApi
import tv.nomercy.player.core.events.ALIGN_CENTER
import tv.nomercy.player.core.events.ALIGN_END
import tv.nomercy.player.core.events.ALIGN_START
import tv.nomercy.player.core.events.FULL_SIZE
import tv.nomercy.player.core.events.SubtitleCue

// Media3's cues, turned into the library's.
//
// Pure, like [ExoTrackMapper] beside it and for the same reason: everything that
// can be wrong here is wrong silently. A line read as a fraction when it was a
// row count puts a caption at the top of the frame; an alignment left at its
// default puts a right-anchored sign in the middle of the picture. A function
// that can be handed a fabricated Cue is the only way to see either before a
// television does.
public object ExoCueMapper {
	// Media3 reports positions as fractions of the viewport, 0 to 1. The
	// library's cue is in the percentages WebVTT itself is written in, which is
	// also what the layout and both chromes already work in.
	public fun cuesOf(cues: List<Cue>): List<SubtitleCue> = inScreenOrder(cues).mapNotNull(::cueOf)

	// The mapped cue keeps no row number, so row-numbered cues are put top to bottom here.
	private fun inScreenOrder(cues: List<Cue>): List<Cue> =
		if (cues.all { it.lineType == Cue.LINE_TYPE_NUMBER }) cues.sortedBy { it.line } else cues

	// Null for a cue with no text. Media3 also carries bitmap cues — DVB and
	// PGS subtitles are images, not strings — and a text renderer has nothing to
	// draw for one. Dropping it is honest; an empty string would paint an empty
	// box over the picture at whatever position the image would have had.
	public fun cueOf(cue: Cue): SubtitleCue? {
		val text: CharSequence = cue.text ?: return null
		val plain: String = text.toString()
		if (plain.isEmpty()) return null

		return SubtitleCue(
			text = if (text is Spanned) text.markup() else plain,
			plainText = plain,
			line = linePercentOf(cue),
			align = alignOf(cue.textAlignment),
			size = percentOf(cue.size) ?: FULL_SIZE,
			position = percentOf(cue.position),
		)
	}

	@OptIn(UnstableApi::class)
	private fun Spanned.markup(): String =
		buildString {
			var start = 0
			var reading: RubySpan? = null
			while (start < this@markup.length) {
				val end = nextSpanTransition(start, this@markup.length, Any::class.java)
				val ruby = getSpans(start, end, RubySpan::class.java).firstOrNull()
				if (reading !== ruby) {
					reading?.let { appendReading(it.rubyText) }
					if (ruby != null) append("<ruby>")
					reading = ruby
				}
				append(styledRun(start, end))
				start = end
			}
			reading?.let { appendReading(it.rubyText) }
		}

	private fun StringBuilder.appendReading(text: String) {
		append("<rt>").append(text.escaped()).append("</rt></ruby>")
	}

	private fun Spanned.styledRun(
		start: Int,
		end: Int,
	): String {
		val styles = getSpans(start, end, StyleSpan::class.java).fold(0) { flags, span -> flags or span.style }
		var words = subSequence(start, end).toString().escaped()
		if (getSpans(start, end, UnderlineSpan::class.java).isNotEmpty()) words = "<u>$words</u>"
		if (styles and Typeface.ITALIC != 0) words = "<i>$words</i>"
		if (styles and Typeface.BOLD != 0) words = "<b>$words</b>"
		return words
	}

	private fun String.escaped(): String = replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

	private fun linePercentOf(cue: Cue): Double? =
		if (cue.lineType == Cue.LINE_TYPE_FRACTION) percentOf(cue.line) else null

	// Cue.DIMEN_UNSET is Float.MIN_VALUE, not zero, so an unset dimension read
	// straight through would be a real position near the left edge.
	private fun percentOf(dimension: Float): Double? =
		if (dimension == Cue.DIMEN_UNSET) null else (dimension * FULL_SIZE).toDouble()

	// Media3 speaks the platform's paragraph alignment rather than WebVTT's.
	// NORMAL and OPPOSITE are relative to the writing direction, which is what
	// `start` and `end` mean, so the two vocabularies line up exactly once the
	// names are matched.
	private fun alignOf(alignment: Layout.Alignment?): String =
		when (alignment) {
			Layout.Alignment.ALIGN_NORMAL -> ALIGN_START
			Layout.Alignment.ALIGN_OPPOSITE -> ALIGN_END
			else -> ALIGN_CENTER
		}
}
