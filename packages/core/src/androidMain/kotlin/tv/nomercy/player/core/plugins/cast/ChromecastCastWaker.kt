// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.plugins.cast

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.mediarouter.media.MediaRouteSelector
import androidx.mediarouter.media.MediaRouter
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManager
import com.google.android.gms.cast.framework.SessionManagerListener
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import tv.nomercy.player.core.ports.captureApplicationContext
import kotlin.coroutines.resume

private const val WAKE_TIMEOUT_MS = 45_000L

// How long cast_shell is given to settle after an ended session, before the
// scan that follows it. Shorter and the scan runs against the state being torn
// down, which is the coin-flip this whole sequence exists to remove.
private const val SESSION_SETTLE_MS = 300L

// How long a route scan runs before the wake is called routeless, and how often
// it re-reads the published list while it waits.
private const val ROUTE_SCAN_TIMEOUT_MS = 6_000L
private const val ROUTE_SCAN_POLL_MS = 250L

// How often the session race re-asks whether the selected route is connected.
private const val SESSION_POLL_MS = 150L

private const val LOG_TAG = "nm-cast-waker"

public open class ChromecastCastWaker(
	private val context: Context,
) : CastWaker {
	init {
		captureApplicationContext(context)
	}

	private val warmScan =
		WarmScan<Pair<MediaRouteSelector, MediaRouter.Callback>>(
			scope = CoroutineScope(Dispatchers.Main),
			windowMs = WAKE_TIMEOUT_MS,
			create = {
				CastContext.getSharedInstance(context).mergedSelector?.let { it to object : MediaRouter.Callback() {} }
			},
			add = { (selector, callback) ->
				runCatching {
					MediaRouter
						.getInstance(context)
						.addCallback(selector, callback, MediaRouter.CALLBACK_FLAG_PERFORM_ACTIVE_SCAN)
				}
			},
			remove = { (_, callback) -> runCatching { MediaRouter.getInstance(context).removeCallback(callback) } },
		)

	override suspend fun warmUp() {
		withContext(Dispatchers.Main) { runCatching { warmScan.start() } }
	}

	private val failures = CastFailureListeners()

	override fun observeFailures(listener: (CastException) -> Unit): () -> Unit = failures.observe(listener)

	override suspend fun wake(deviceId: String): WakeOutcome =
		withMulticastLock {
			runCatching { selectAndAwait() }.getOrElse { failure ->
				if (failure is CancellationException) throw failure
				failures.report(CastException(CastErrorCodes.LAUNCH_FAILED, "cast-wake-failed", failure))
				WakeOutcome.NO_ROUTE
			}
		}

	private suspend fun selectAndAwait(): WakeOutcome {
		val castContext = CastContext.getSharedInstance(context)
		val sessionManager: SessionManager = castContext.sessionManager
		val mediaRouter: MediaRouter = MediaRouter.getInstance(context)
		val selector: MediaRouteSelector = castContext.mergedSelector ?: return WakeOutcome.NO_ROUTE

		endStaleSession(sessionManager)

		val targetRoute: MediaRouter.RouteInfo = awaitRoute(mediaRouter, selector) ?: return WakeOutcome.NO_ROUTE

		val started: Boolean? =
			awaitSessionStart(sessionManager, routeId = targetRoute.id) {
				mediaRouter.selectRoute(targetRoute)
			}
		return if (started == true) WakeOutcome.CAST_FALLBACK else WakeOutcome.NO_ROUTE
	}

	private suspend fun endStaleSession(sessionManager: SessionManager) {
		sessionManager.currentCastSession ?: return

		withContext(Dispatchers.Main) {
			runCatching { sessionManager.endCurrentSession(false) }
		}
		delay(SESSION_SETTLE_MS)
	}

	// An active scan, until a selectable Cast route appears or the deadline
	// passes. The callback is what makes MediaRouter publish routes at all, so
	// it comes off in a finally rather than after the loop.
	private suspend fun awaitRoute(
		mediaRouter: MediaRouter,
		selector: MediaRouteSelector,
	): MediaRouter.RouteInfo? =
		withContext(Dispatchers.Main) {
			val callback = object : MediaRouter.Callback() {}
			mediaRouter.addCallback(selector, callback, MediaRouter.CALLBACK_FLAG_PERFORM_ACTIVE_SCAN)
			try {
				var found: MediaRouter.RouteInfo? = null
				val deadline: Long = System.currentTimeMillis() + ROUTE_SCAN_TIMEOUT_MS
				while (System.currentTimeMillis() < deadline && found == null) {
					found =
						mediaRouter.routes.firstOrNull { route ->
							route.matchesSelector(selector) &&
								isSelectableCastRoute(isDefault = route.isDefault, isBluetooth = route.isBluetooth)
						}
					if (found == null) delay(ROUTE_SCAN_POLL_MS)
				}
				found
			} finally {
				mediaRouter.removeCallback(callback)
			}
		}

	private suspend fun <T> withMulticastLock(block: suspend () -> T): T {
		val wifiManager =
			context.applicationContext
				.getSystemService(Context.WIFI_SERVICE) as? WifiManager
		val lock = wifiManager?.createMulticastLock("NoMercyCastWake")
		try {
			runCatching { lock?.acquire() }
			return block()
		} finally {
			runCatching { if (lock?.isHeld == true) lock.release() }
		}
	}

	private suspend fun awaitSessionStart(
		sessionManager: SessionManager,
		routeId: String,
		selectRoute: () -> Unit,
	): Boolean? =
		withTimeoutOrNull(WAKE_TIMEOUT_MS) {
			suspendCancellableCoroutine { cont ->
				val mediaRouter = MediaRouter.getInstance(context)
				// Not inside wake()'s outer runCatching — guarded separately.
				val pollJob =
					CoroutineScope(Dispatchers.Main).launch {
						pollUntilConnected(mediaRouter, sessionManager, routeId, cont)
					}

				val listener =
					object : SessionManagerListener<CastSession> {
						override fun onSessionStarted(
							session: CastSession,
							sessionId: String,
						) {
							sessionManager.removeSessionManagerListener(this, CastSession::class.java)
							pollJob.cancel()
							if (cont.isActive) cont.resume(true)
						}

						override fun onSessionStartFailed(
							session: CastSession,
							error: Int,
						) {
							sessionManager.removeSessionManagerListener(this, CastSession::class.java)
							pollJob.cancel()
							if (cont.isActive) cont.resume(false)
						}

						override fun onSessionEnded(
							session: CastSession,
							error: Int,
						) = Unit

						override fun onSessionEnding(session: CastSession) = Unit

						override fun onSessionResumeFailed(
							session: CastSession,
							error: Int,
						) = Unit

						override fun onSessionResumed(
							session: CastSession,
							wasSuspended: Boolean,
						) = Unit

						override fun onSessionResuming(
							session: CastSession,
							sessionId: String,
						) = Unit

						override fun onSessionStarting(session: CastSession) = Unit

						override fun onSessionSuspended(
							session: CastSession,
							reason: Int,
						) = Unit
					}

				sessionManager.addSessionManagerListener(listener, CastSession::class.java)

				cont.invokeOnCancellation {
					pollJob.cancel()
					Handler(Looper.getMainLooper()).post {
						runCatching { sessionManager.removeSessionManagerListener(listener, CastSession::class.java) }
					}
				}

				selectRoute()
			}
		}

	// The polling half of that race, on its own so the listener above reads as
	// the other half rather than as the tail of a loop.
	private suspend fun CoroutineScope.pollUntilConnected(
		mediaRouter: MediaRouter,
		sessionManager: SessionManager,
		routeId: String,
		cont: CancellableContinuation<Boolean>,
	) {
		while (isActive) {
			val connected: Boolean =
				runCatching {
					mediaRouter.selectedRoute?.id == routeId &&
						sessionManager.currentCastSession?.isConnected == true
				}.getOrElse { error ->
					Log.w(LOG_TAG, "session poll failed: ${error.message}")
					resumeOnce(cont, false)
					return
				}

			if (connected) {
				resumeOnce(cont, true)
				return
			}
			delay(SESSION_POLL_MS)
		}
	}

	private fun resumeOnce(
		cont: CancellableContinuation<Boolean>,
		answer: Boolean,
	) {
		if (cont.isActive) cont.resume(answer)
	}
}
