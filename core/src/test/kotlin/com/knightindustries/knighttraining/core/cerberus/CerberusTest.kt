package com.knightindustries.knighttraining.core.cerberus

import com.knightindustries.knighttraining.core.coach.WeeklyTipCoach
import com.knightindustries.knighttraining.core.coach.WeeklyTipSuggestion
import com.knightindustries.knighttraining.core.coach.WeeklyTipVerdict
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.time.Duration.Companion.milliseconds

/** Cerberus reports against iOS's contract: the coach payload's fields, the uploads, and each status's error. */
class CerberusTest {
    private val metadata = CerberusMetadata("install-1", "0.1.0", "1", "16", "Pixel 9", "2026-11-27T10:00:00Z")

    @Test
    fun anApprovedRunCarriesItsVerdictAndTimings() {
        val outcome = WeeklyTipCoach.Outcome.Approved(
            prompt = "context", suggestion = WeeklyTipSuggestion("Play rapid", "playing", 5, "rapid games"),
            verdict = WeeklyTipVerdict(reason = "fine", isChessRelated = true), coachDuration = 1500.milliseconds, verifyDuration = 250.milliseconds,
        )
        val json = Json.parseToJsonElement(CoachTipReport.of(outcome, null, metadata).toJson()).jsonObject
        assertEquals("approved", json["outcome"]!!.jsonPrimitive.content)
        assertEquals("1.5", json["coachDurationSeconds"]!!.jsonPrimitive.content)
        assertEquals("0.25", json["verifyDurationSeconds"]!!.jsonPrimitive.content)
        assertEquals("fine", json["verdict"]!!.jsonObject["reason"]!!.jsonPrimitive.content)
        assertEquals(9, json["verdict"]!!.jsonObject.size)
        // Absent, not null, as Swift's encoder leaves them.
        assertFalse("languageName" in json)
        assertFalse("rejectionReason" in json)
        assertEquals("install-1", json["installId"]!!.jsonPrimitive.content)
    }

    @Test
    fun aBackstopRejectionHasNoVerdictAndAZeroReview() {
        val outcome = WeeklyTipCoach.Outcome.Rejected("context", WeeklyTipSuggestion("Play blitz"), null, "Recommends blitz", 900.milliseconds)
        val json = Json.parseToJsonElement(CoachTipReport.of(outcome, "German", metadata).toJson()).jsonObject
        assertEquals("rejected", json["outcome"]!!.jsonPrimitive.content)
        assertEquals("Recommends blitz", json["rejectionReason"]!!.jsonPrimitive.content)
        assertEquals("0.0", json["verifyDurationSeconds"]!!.jsonPrimitive.content)
        assertEquals("German", json["languageName"]!!.jsonPrimitive.content)
        assertFalse("verdict" in json)
    }

    @Test
    fun aCoachReportIsPostedWithTheBearerKey() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"id":42,"status":"stored"}"""))
            val id = CerberusClient("secret", server.url("/").toString()).sendCoachTip("""{"outcome":"approved"}""")
            assertEquals(42, id)
            val request = server.takeRequest()
            assertEquals("/chess/coach-tips", request.path)
            assertEquals("Bearer secret", request.getHeader("Authorization"))
        }
    }

    @Test
    fun diagnosticsGoAsMultipartWithTheDatabaseAndLogs() = runTest {
        val dir = Files.createTempDirectory("cerberus").toFile()
        try {
            val db = File(dir, "db.sqlite").apply { writeBytes(byteArrayOf(1, 2, 3)) }
            val logs = File(dir, "log.txt").apply { writeText("a log line") }
            MockWebServer().use { server ->
                server.enqueue(MockResponse().setResponseCode(201).setBody("""{"id":7,"status":"received"}"""))
                assertEquals(7, CerberusClient("secret", server.url("/").toString()).sendDiagnostics("note", metadata, db, logs))
                val request = server.takeRequest()
                assertEquals("/chess/diagnostics", request.path)
                val body = request.body.readUtf8()
                listOf("name=\"note\"", "name=\"installId\"", "name=\"deviceName\"", "filename=\"diagnostics.sqlite\"", "filename=\"diagnostics.log\"", "a log line")
                    .forEach { assertTrue(it, it in body) }
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    private suspend fun failure(code: Int, retryAfter: String? = null): CerberusException = MockWebServer().use { server ->
        server.enqueue(MockResponse().setResponseCode(code).setBody("nope").apply { retryAfter?.let { setHeader("Retry-After", it) } })
        try {
            CerberusClient("secret", server.url("/").toString()).sendCoachTip("{}")
            throw AssertionError("expected HTTP $code to fail")
        } catch (expected: CerberusException) {
            expected
        }
    }

    @Test
    fun eachStatusBecomesIossError() = runTest {
        assertEquals("Rejected: nope", failure(400).message)
        assertTrue(failure(401) is CerberusException.Unauthorized)
        assertEquals("Rate limited — try again in 30s.", failure(429, "30").message)
        assertTrue(failure(503) is CerberusException.ServerError)
        assertTrue(failure(418) is CerberusException.UnexpectedResponse)
    }

    @Test
    fun noKeyMeansNothingIsSent() = runTest {
        try {
            CerberusClient(null).sendCoachTip("{}")
            fail("expected a refusal")
        } catch (expected: CerberusException.ApiKeyNotConfigured) {
        }
        assertFalse(CerberusClient("").isConfigured)
    }
}
