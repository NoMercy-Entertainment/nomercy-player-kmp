// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.events

import kotlin.test.Test
import kotlin.test.assertEquals

private val LIST = List::class.java
private val INT = Int::class.javaPrimitiveType!!
private val ITEM = tv.nomercy.player.core.media.PlaylistItem::class.java

/** What an app compiled against the payloads without `source` calls. */
class QueuePayloadBinaryTest {
	@Test
	fun theConstructorsAndCopiesWithoutSourceAreStillThere() {
		val shapes: Map<Class<*>, List<Class<*>>> =
			mapOf(
				QueueChange::class.java to listOf(LIST),
				QueueAppend::class.java to listOf(LIST, INT),
				QueuePrepend::class.java to listOf(LIST),
				QueueInsert::class.java to listOf(LIST, INT),
				QueueRemove::class.java to listOf(String::class.java, INT, ITEM),
				QueueMove::class.java to listOf(INT, INT),
				QueueClear::class.java to listOf(INT),
			)

		for ((type, old) in shapes) {
			val masked: List<Class<*>> = listOf(type) + old + listOf(INT, Any::class.java)
			assertEquals(old, type.getDeclaredConstructor(*old.toTypedArray()).parameterTypes.toList())
			assertEquals(type, type.getDeclaredMethod("copy", *old.toTypedArray()).returnType)
			assertEquals(type, type.getDeclaredMethod("copy\$default", *masked.toTypedArray()).returnType)
		}
	}
}
