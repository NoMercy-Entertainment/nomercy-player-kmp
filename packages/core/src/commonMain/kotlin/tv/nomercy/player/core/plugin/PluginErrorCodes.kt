// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

// Generated from the player contract (nomercy-player-conformance, contract/source).
// Do not edit: change the source and run `yarn generate:code`.

package tv.nomercy.player.core.plugin

/** Why adding or removing a plugin failed. The same strings as the web player. */
public object PluginErrorCodes {
	/** A plugin it needs is not added. */
	public const val MISSING_DEP: String = "core:plugin/missing-dep"

	/** Another plugin has the same id. */
	public const val DUPLICATE_ID: String = "core:plugin/duplicate-id"

	/** A plugin it needs has the wrong version. */
	public const val VERSION_MISMATCH: String = "core:plugin/version-mismatch"

	/** The plugin does not fit this player version. */
	public const val INCOMPATIBLE_CORE_VERSION: String = "core:plugin/incompatible-core-version"

	/** The plugin threw while it was removed. */
	public const val DISPOSE_FAILED: String = "core:plugin/dispose-failed"

	/** Another plugin still needs this one. */
	public const val HAS_DEPENDENTS: String = "core:plugin/has-dependents"

	/** The plugin did not start in time. */
	public const val INIT_TIMEOUT: String = "core:plugin/init-timeout"

	/** The plugin state was read before it was set. */
	public const val STATE_UNINITIALIZED: String = "core:plugin/state-uninitialized"

	/** A plugin was used after it was removed. */
	public const val USE_AFTER_DISPOSE: String = "core:lifecycle/use-plugin-after-dispose"

	/** Every code of this object. */
	public val all: Set<String> =
		setOf(
			MISSING_DEP,
			DUPLICATE_ID,
			VERSION_MISMATCH,
			INCOMPATIBLE_CORE_VERSION,
			DISPOSE_FAILED,
			HAS_DEPENDENTS,
			INIT_TIMEOUT,
			STATE_UNINITIALIZED,
			USE_AFTER_DISPOSE,
		)
}
