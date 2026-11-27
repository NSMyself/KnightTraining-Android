package com.knightindustries.knighttraining.core.analytics

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.Instant

/** The Fantasma client against its contract: the payload, batching, and what each status does to the queue. */
class AnalyticsTest {
    private lateinit var dir: File
    private val queue get() = File(dir, "events.jsonl")
    private val device = AnalyticsDevice(device = "phone", appVersion = "0.1.0", osVersion = "16", locale = "pt-PT")

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("analytics").toFile()
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun analytics(transport: FantasmaTransport) = Analytics(
        queueFile = queue,
        installId = { "install-1" },
        device = device,
        serverUrl = "https://example.test/",
        writeKey = "key",
        transport = transport,
        clock = { Instant.parse("2026-11-27T10:00:00Z") },
    )

    private fun queued() = if (queue.exists()) queue.readLines().filter { it.isNotBlank() } else emptyList()

    private fun accepting(sent: MutableList<String>) = FantasmaTransport { _, _, body ->
        sent += body
        val count = Json.parseToJsonElement(body).jsonObject["events"]!!.jsonArray.size
        202 to """{"accepted":$count}"""
    }

    @Test
    fun anEventCarriesTheMobileEventContract() = runTest {
        var url = ""
        var key = ""
        val sent = mutableListOf<String>()
        analytics { u, k, body -> url = u; key = k; sent += body; 202 to """{"accepted":1}""" }.track(AnalyticsEvent.ACTIVITY_LOGGED)

        assertEquals("https://example.test/v1/events", url)
        assertEquals("key", key)
        val event = Json.parseToJsonElement(sent.single()).jsonObject["events"]!!.jsonArray.single().jsonObject
        assertEquals(
            mapOf(
                "event" to "activity_logged", "timestamp" to "2026-11-27T10:00:00Z", "install_id" to "install-1",
                "platform" to "android", "device" to "phone", "app_version" to "0.1.0", "os_version" to "16", "locale" to "pt-PT",
            ),
            event.mapValues { it.value.jsonPrimitive.content },
        )
        assertTrue(queued().isEmpty())
    }

    @Test
    fun aFailedUploadKeepsTheEventsForTheNextFlush() = runTest {
        var online = false
        val sent = mutableListOf<String>()
        val client = analytics { u, k, body -> if (online) accepting(sent).post(u, k, body) else null }
        client.track(AnalyticsEvent.SESSION_START)
        client.track(AnalyticsEvent.MILESTONE_CREATED)
        assertEquals(2, queued().size)

        online = true
        assertEquals(UploadOutcome.SENT, client.flush())
        assertEquals(1, sent.size)
        assertEquals(2, Json.parseToJsonElement(sent.single()).jsonObject["events"]!!.jsonArray.size)
        assertTrue(queued().isEmpty())
    }

    @Test
    fun aLongQueueGoesInBatchesOfAHundred() = runTest {
        val sent = mutableListOf<String>()
        val offline = analytics { _, _, _ -> null }
        repeat(250) { offline.enqueue(AnalyticsEvent.ACTIVITY_LOGGED) }

        analytics(accepting(sent)).flush()
        assertEquals(listOf(100, 100, 50), sent.map { Json.parseToJsonElement(it).jsonObject["events"]!!.jsonArray.size })
        assertTrue(queued().isEmpty())
    }

    @Test
    fun aMismatchedAcceptedCountIsRetried() = runTest {
        val client = analytics { _, _, _ -> 202 to """{"accepted":0}""" }
        client.track(AnalyticsEvent.ACTIVITY_LOGGED)
        assertEquals(1, queued().size)
    }

    @Test
    fun aRefusedKeyStopsUploadsForTheProcess() = runTest {
        var calls = 0
        val client = analytics { _, _, _ -> calls++; 401 to "" }
        client.track(AnalyticsEvent.ACTIVITY_LOGGED)
        client.track(AnalyticsEvent.ACTIVITY_LOGGED)
        assertEquals(1, calls)
        assertEquals(2, queued().size)
    }

    @Test
    fun statusesAreClassifiedLikeFantasmasSdk() {
        assertEquals(UploadOutcome.SENT, Analytics.classify(202, """{"accepted":3}""", 3))
        assertEquals(UploadOutcome.RETRY, Analytics.classify(202, "not json", 3))
        assertEquals(UploadOutcome.BLOCKED, Analytics.classify(401, "", 1))
        assertEquals(UploadOutcome.BLOCKED, Analytics.classify(422, "", 1))
        assertEquals(UploadOutcome.BLOCKED, Analytics.classify(409, """{"error":"project_pending_deletion"}""", 1))
        assertEquals(UploadOutcome.RETRY, Analytics.classify(409, """{"error":"something_else"}""", 1))
        assertEquals(UploadOutcome.RETRY, Analytics.classify(500, "", 1))
    }

    @Test
    fun theQueueStaysBounded() = runTest {
        val offline = analytics { _, _, _ -> null }
        repeat(Analytics.MAX_QUEUED + 5) { offline.enqueue(AnalyticsEvent.ACTIVITY_LOGGED) }
        assertEquals(Analytics.MAX_QUEUED, queued().size)
    }

    @Test
    fun theOkHttpTransportSendsTheKeyHeader() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(202).setBody("""{"accepted":1}"""))
            val (status, body) = OkHttpFantasmaTransport().post(server.url("/v1/events").toString(), "secret", """{"events":[]}""")!!
            assertEquals(202, status)
            assertEquals(1, Json.parseToJsonElement(body).jsonObject["accepted"]!!.jsonPrimitive.int)
            val request = server.takeRequest()
            assertEquals("secret", request.getHeader("X-Fantasma-Key"))
            assertTrue(request.getHeader("Content-Type")!!.startsWith("application/json"))
        }
    }
}
