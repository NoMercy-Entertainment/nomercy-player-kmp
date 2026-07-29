// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.chrome

import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// The touch chrome on Android, under a real Compose Android hierarchy.
@RunWith(RobolectricTestRunner::class)
// A wide device, because the bar drops controls that do not fit and
// Robolectric's default is 320dp — narrower than the chrome was ever
// designed for. Declared here rather than forced from inside the
// composition: a requiredWidth big enough to hold the bar puts it
// outside the window, where its nodes exist and cannot be touched.
@Config(sdk = [SDK_UNDER_TEST], qualifiers = "w1280dp-h720dp")
class VideoChromeAndroidTest : VideoChromeGate()

private const val SDK_UNDER_TEST = 34
