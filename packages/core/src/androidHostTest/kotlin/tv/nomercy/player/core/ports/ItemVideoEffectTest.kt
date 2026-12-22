// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import androidx.media3.common.Effect
import tv.nomercy.player.core.media.PlaylistItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ItemVideoEffectTest {
	private class Item(
		override val id: String,
	) : PlaylistItem {
		override val url = "https://example.test/stream"
		override val title: String? = null
	}

	private val styled = Item("styled")
	private val plain = Item("plain")
	private val marker = object : Effect {}
	private var creations = 0
	private val factory =
		object : ItemVideoEffect {
			override fun supports(item: PlaylistItem): Boolean = item === styled

			override fun invoke(): Effect {
				creations++
				return marker
			}
		}

	@Test
	fun emptyAndPlainItemsNeverCreateTheEffect() {
		assertNull(factory.createIfEnabled(factory.enabledFor(null)))
		assertNull(factory.createIfEnabled(factory.enabledFor(plain)))
		assertEquals(0, creations)
	}

	@Test
	fun styledItemCreatesTheEffect() {
		assertSame(marker, factory.createIfEnabled(factory.enabledFor(styled)))
		assertEquals(1, creations)
	}

	@Test
	fun sameUrlAndSharedOptionsKeepTheTwoRendererChoicesSeparate() {
		val options = LoadOptions(startPositionMs = 100L)
		val playing = options.forItem(plain)
		val next = options.forItem(styled)
		assertNull(options.item)
		assertFalse(factory.enabledFor(playing.item))
		assertTrue(factory.enabledFor(next.item))
		assertFalse(factory.enabledFor(options.forItem(plain).item))
		assertEquals(options.startPositionMs, next.startPositionMs)
	}

	@Test
	fun unconditionalFactoriesStillSupportDirectExoPlayerClients() {
		val direct: () -> Effect = { marker }
		assertTrue(direct.enabledFor(null))
		assertTrue(direct.enabledFor(plain))
	}
}
