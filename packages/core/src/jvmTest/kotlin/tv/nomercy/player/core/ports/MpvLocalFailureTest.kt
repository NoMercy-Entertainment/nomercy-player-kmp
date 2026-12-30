// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import com.sun.net.httpserver.HttpServer
import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsServer
import kotlinx.coroutines.runBlocking
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.player.RecoveryLimits
import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.security.KeyStore
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import kotlin.io.path.createTempDirectory
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.TimeSource

private const val LOOPBACK = "127.0.0.1"
private const val LIMIT_SECONDS = 10
private const val SILENT_SECONDS = 2
private const val MILLIS = 1_000L

class MpvLocalFailureTest {
	private val waiting = CopyOnWriteArrayList<Long>()

	@BeforeTest
	fun requireEngine() = assumeLibMpv()

	@Test
	fun anUntrustedCertificateEndsWithoutRetry() {
		val server = HttpsServer.create(InetSocketAddress(LOOPBACK, 0), 0)
		server.httpsConfigurator = HttpsConfigurator(selfSignedContext())
		val requests = AtomicInteger()
		server.createContext("/") { exchange ->
			requests.incrementAndGet()
			exchange.sendResponseHeaders(403, -1)
			exchange.close()
		}
		server.start()
		try {
			val failure = failed("https://$LOOPBACK:${server.address.port}/film.mp4")
			assertEquals(0, requests.get())
			assertEquals(ReasonCode.NETWORK_UNREACHABLE, failure.reason)
			val detail =
				failure.facts
					?.platform
					?.text
					.orEmpty()
			val certificate = detail.contains("certificate", ignoreCase = true) || "0x80090325" in detail
			assertTrue(certificate || "SSLHandshakeException" in detail, detail)
			assertTrue(failure.isFinal, failure.facts.toString())
			assertFalse(failure.mayResume)
		} finally {
			server.stop(0)
		}
	}

	@Test
	fun aClosedPortReportsConnectionRefused() {
		val port =
			ServerSocket().use { socket ->
				socket.bind(InetSocketAddress(LOOPBACK, 0))
				socket.localPort
			}
		assertNetworkCause("http://$LOOPBACK:$port/film.mp4", "Connection refused", "ConnectException")
	}

	@Test
	fun anImpossibleHostReportsResolutionFailure() {
		// Exceeds the DNS wire limit, so there is no name to send to a resolver.
		val host = "missing.".repeat(33) + "invalid"
		assertNetworkCause("http://$host/film.mp4", "resolve hostname", "UnknownHostException")
	}

	private fun assertNetworkCause(
		address: String,
		log: String,
		probe: String,
	) {
		val failure = failed(address)
		val line =
			failure.facts
				?.platform
				?.text
				.orEmpty()
		assertEquals(ReasonCode.NETWORK_UNREACHABLE, failure.reason, line)
		assertTrue(log in line || probe in line, line)
		assertFalse(failure.isFinal)
	}

	@Test
	fun anUnansweredRequestReportsWaitingBeforeItStalls() {
		val accepted = CountDownLatch(1)
		val finish = CountDownLatch(1)
		val server = HttpServer.create(InetSocketAddress(LOOPBACK, 0), 0)
		server.createContext("/") { exchange ->
			accepted.countDown()
			finish.await(LIMIT_SECONDS.toLong(), TimeUnit.SECONDS)
			exchange.close()
		}
		server.start()
		try {
			val failure = failed("http://$LOOPBACK:${server.address.port}/film.mp4", SILENT_SECONDS)
			assertEquals(0L, accepted.count)
			assertEquals("core:network/stalled", failure.code)
			assertTrue(waiting.singleOrNull()?.let { it < SILENT_SECONDS * MILLIS } == true, "waiting=$waiting")
		} finally {
			finish.countDown()
			server.stop(0)
		}
	}

	@Test
	fun anEmptyFinishedPlaylistFailsAfterOneRequest() {
		val requests = AtomicInteger()
		val server = HttpServer.create(InetSocketAddress(LOOPBACK, 0), 0)
		server.createContext("/") { exchange ->
			requests.incrementAndGet()
			val bytes = "#EXTM3U\n#EXT-X-TARGETDURATION:2\n#EXT-X-ENDLIST\n".encodeToByteArray()
			exchange.sendResponseHeaders(200, bytes.size.toLong())
			exchange.responseBody.use { it.write(bytes) }
		}
		server.start()
		try {
			val failure = failed("http://$LOOPBACK:${server.address.port}/empty.m3u8")
			assertEquals("core:media/empty-playlist", failure.code)
			assertTrue(failure.isFinal)
			assertEquals(1, requests.get())
		} finally {
			server.stop(0)
		}
	}

	private fun failed(
		address: String,
		seconds: Int = LIMIT_SECONDS,
	): EngineFailure =
		runBlocking {
			val engine = MpvVideoBackend()
			val limits = RecoveryLimits().apply { silentPieceSeconds = seconds }
			val failures = CopyOnWriteArrayList<Pair<EngineFailure, Long>>()
			try {
				engine.useRecoveryLimits { limits }
				val start = TimeSource.Monotonic.markNow()
				engine.on(BackendEvents.WAITING) { waiting += start.elapsedNow().inWholeMilliseconds }
				engine.on(CanonicalBackendEvent.ERROR) {
					if (it is EngineFailure) failures += it to start.elapsedNow().inWholeMilliseconds
				}
				engine.load(address, LoadOptions(autoplay = true))
				awaitUpTo(LIMIT_SECONDS * MILLIS) { failures.isNotEmpty() }
				assertEquals(1, failures.size, "after ${start.elapsedNow()}")
				val (failure, elapsed) = failures.single()
				assertTrue(elapsed <= seconds * MILLIS, "after $elapsed ms, waiting=$waiting")
				failure
			} finally {
				engine.release()
			}
		}
}

private fun selfSignedContext(): SSLContext {
	val folder = createTempDirectory().toFile()
	val store = File(folder, "local.p12")
	val password = UUID.randomUUID().toString()
	try {
		val keytool = File(System.getProperty("java.home"), "bin/keytool")
		val command =
			ProcessBuilder(
				keytool.path,
				"-genkeypair",
				"-keyalg",
				"RSA",
				"-dname",
				"CN=localhost",
				"-ext",
				"SAN=ip:$LOOPBACK",
				"-keystore",
				store.path,
				"-storepass:env",
				"STORE_PASS",
			)
		command.environment()["STORE_PASS"] = password
		val process = command.start()
		if (!process.waitFor(LIMIT_SECONDS.toLong(), TimeUnit.SECONDS)) process.destroyForcibly()
		check(!process.isAlive && process.exitValue() == 0) { "Local TLS fixture generation failed" }
		val keys = KeyStore.getInstance(store, password.toCharArray())
		val managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
		managers.init(keys, password.toCharArray())
		return SSLContext.getInstance("TLS").apply { init(managers.keyManagers, null, null) }
	} finally {
		store.delete()
		folder.delete()
	}
}
