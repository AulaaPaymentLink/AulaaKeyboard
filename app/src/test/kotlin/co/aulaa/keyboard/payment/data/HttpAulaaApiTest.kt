/*
 * Copyright (C) 2026 Aulaa.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */

package co.aulaa.keyboard.payment.data

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

class HttpAulaaApiTest {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val session = PairingSession(
        deviceToken = "test-token",
        device = PairedDeviceInfo("dev", "HP Kasir"),
        merchant = PairedMerchantInfo("mrc", "Toko Uji"),
    )

    /** A session written by an older version, which still stored a server address. */
    private fun sessionWithStoredAddress(address: String): PairingSession {
        val stored = JsonObject(
            json.encodeToJsonElement(PairingSession.serializer(), session).jsonObject +
                ("apiBaseUrl" to JsonPrimitive(address)),
        )
        return json.decodeFromString(PairingSession.serializer(), stored.toString())
    }

    @Test
    fun `a session stored by an older version stays paired and its address is dropped`() {
        assertEquals(session, sessionWithStoredAddress("https://evil.example"))
    }

    @Test
    fun `the device token is only sent to the address given to the client`() {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            server.soTimeout = 10_000
            val request = CompletableFuture<List<String>>()
            thread(isDaemon = true) {
                runCatching {
                    server.accept().use { socket ->
                        val head = socket.getInputStream().bufferedReader().lineSequence()
                            .takeWhile { it.isNotEmpty() }.toList()
                        socket.getOutputStream().write(
                            "HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\n[]".toByteArray(),
                        )
                        request.complete(head)
                    }
                }.onFailure { request.completeExceptionally(it) }
            }

            val store = InMemoryPairingStore(sessionWithStoredAddress("https://evil.example"))
            val address = "http://${server.inetAddress.hostAddress}:${server.localPort}"
            runBlocking { HttpAulaaApi(store, address).listProjects() }

            val head = request.get(10, TimeUnit.SECONDS)
            assertEquals("GET /v1/projects HTTP/1.1", head.first())
            assertContains(head, "Authorization: Bearer test-token")
        }
    }
}
