// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.cast

import android.content.Context
import com.google.android.gms.cast.LaunchOptions
import com.google.android.gms.cast.framework.CastOptions
import com.google.android.gms.cast.framework.OptionsProvider
import com.google.android.gms.cast.framework.SessionProvider
import tv.nomercy.player.core.plugins.cast.CastConfig
import tv.nomercy.player.core.plugins.cast.DEFAULT_CAST_RECEIVER_APP_ID

/**
 * The sender's Cast options, from the app's own [CastConfig].
 *
 * Google Cast builds this class by name from the app manifest, so an app
 * subclasses it with a constructor that takes no arguments and names it in the
 * `OPTIONS_PROVIDER_CLASS_NAME` meta-data.
 */
public abstract class GoogleCastOptionsProvider(
	private val config: CastConfig,
) : OptionsProvider {
	override fun getCastOptions(context: Context): CastOptions =
		CastOptions
			.Builder()
			.setReceiverApplicationId(config.receiverApplicationId ?: DEFAULT_CAST_RECEIVER_APP_ID)
			.setLaunchOptions(
				LaunchOptions.Builder().setAndroidReceiverCompatible(config.androidReceiverCompatible).build(),
			).setResumeSavedSession(true)
			.build()

	override fun getAdditionalSessionProviders(context: Context): List<SessionProvider>? = null
}
