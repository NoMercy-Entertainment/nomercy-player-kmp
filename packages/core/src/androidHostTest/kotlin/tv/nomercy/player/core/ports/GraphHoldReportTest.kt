// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import org.junit.Assert.assertEquals
import org.junit.Test

class GraphHoldReportTest {
	private val lines = mutableListOf<String>()
	private val call = StackTraceElement("android.opengl.EGL14", "eglSwapBuffers", null, 0)
	private val threads = mapOf(Thread("Effect:Gl") to arrayOf(call), Thread("main") to arrayOf(call))
	private val report = GraphHoldReport({ threads }) { lines += it }

	@Test
	fun aHoldNamesTheEffectThreadTwiceAndItsLength() {
		listOf(0L, 50L, 210L, 400L).forEach { report.update(true, it) { "state" } }
		report.update(false, 570L) { "state" }
		report.update(false, 600L) { "state" }
		val thread = "hold thread Effect:Gl NEW: EGL14.eglSwapBuffers"
		val expected =
			listOf("hold begins: state", thread, "hold after 210ms: state", thread, "hold ended after 570ms: state")
		assertEquals(expected, lines)
	}
}
