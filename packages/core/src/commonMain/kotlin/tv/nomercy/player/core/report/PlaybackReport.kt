// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.report

import tv.nomercy.player.core.controllers.ComposedPlayer

/** The whole story of this playback, for a bug report: ask for it and copy [PlayerReport.asText]. */
public suspend fun ComposedPlayer.playbackReport(): PlayerReport =
	PlayerReport(
		device = deviceHost()?.name,
		capabilities = capabilities(),
		offered =
			context.offers
				?.held
				?.session
				?.verdicts
				.orEmpty(),
		chosen = context.reportLog.chosen(),
		refused = context.reportLog.refused(),
		switched = context.reportLog.switched(),
		lies = context.reportLog.lies(),
		failed = context.reportLog.failed(),
		events = context.reportLog.events(),
		metrics = metrics(),
	)
