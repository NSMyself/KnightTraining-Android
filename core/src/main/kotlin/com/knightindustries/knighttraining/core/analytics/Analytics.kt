package com.knightindustries.knighttraining.core.analytics

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.time.Instant
import java.util.concurrent.TimeUnit

/**
 * The event names, word for word iOS's `AnalyticsService.Event`, so both platforms land in one
 * Fantasma project and read as one product. Names only: no free text, no properties.
 */
object AnalyticsEvent {
    const val SESSION_START = "session_start"
    const val TRAINING_PLAN_CREATED = "training_plan_created"
    const val ACTIVITY_LOGGED = "activity_logged"
    const val WEEKLY_REVIEW_COMPLETED = "weekly_review_completed"
    const val REVIEW_REQUESTED = "review_requested"
    const val RESOURCE_CREATED = "resource_created"
    const val RESOURCE_ADDED_TO_PLAN = "resource_added_to_plan"
    const val CHESSMOOD_AFFILIATE_LINK_TAPPED = "chessmood_affiliate_link_tapped"
    const val PLAN_COURSE_SUGGESTION_SHOWN = "plan_course_suggestion_shown"
    const val PLAN_COURSE_SUGGESTION_TAPPED = "plan_course_suggestion_tapped"
    const val MILESTONE_CREATED = "milestone_created"
    const val MILESTONE_COMPLETED = "milestone_completed"
    /** A Lichess batch of games or puzzles accepted from Home's "we noticed…" banner. */
    const val LICHESS_ACTIVITY_BATCH_TRACKED = "lichess_activity_batch_tracked"
    /** "Share my week" opened: intent, not a completed share. */
    const val WEEK_SHARE_OPENED = "week_share_opened"
    /** "Share my library" opened: intent only. */
    const val LIBRARY_SHARE_OPENED = "library_share_opened"
    /** Home's tiles changed: once per edit that changed them, however many moves. */
    const val HOME_LAYOUT_EDITED = "home_layout_edited"
}

/** What the SDK stamps on every event: Fantasma's install-scoped mobile event contract. */
data class AnalyticsDevice(
    /** "phone", "tablet" or "unknown". */
    val device: String,
    val appVersion: String?,
    val osVersion: String?,
    val locale: String?,
)

/** One queued event, as `POST /v1/events` takes it (`schemas/events/mobile-event.schema.json`). */
@Serializable
internal data class FantasmaEvent(
    val event: String,
    val timestamp: String,
    @SerialName("install_id") val installId: String,
    val platform: String,
    val device: String,
    @SerialName("app_version") val appVersion: String?,
    @SerialName("os_version") val osVersion: String?,
    val locale: String?,
)

@Serializable
internal data class FantasmaBatch(val events: List<FantasmaEvent>)

/** What happened to one upload, classified the way Fantasma's own SDKs do (`UploadClassifier`). */
enum class UploadOutcome {
    /** 202 with `accepted` matching the batch: the events are gone from the queue. */
    SENT,

    /** 401, 422 or 409 `project_pending_deletion`: this key will never work, so stop trying. */
    BLOCKED,

    /** Anything else (5xx, transport, a malformed 202): kept for the next flush. */
    RETRY,
}

/** The one HTTP call, swappable in tests. Returns status and body, or `null` on a transport failure. */
fun interface FantasmaTransport {
    suspend fun post(url: String, writeKey: String, body: String): Pair<Int, String>?
}

class OkHttpFantasmaTransport(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build(),
) : FantasmaTransport {
    override suspend fun post(url: String, writeKey: String, body: String): Pair<Int, String>? = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(url)
            .header("X-Fantasma-Key", writeKey)
            .post(body.toRequestBody("application/json".toMediaType()))
            .build()
        try {
            client.newCall(request).execute().use { it.code to it.body.string() }
        } catch (failure: IOException) {
            null
        }
    }
}

/**
 * Fantasma, the analytics iOS sends to (iOS `AnalyticsService` over `FantasmaSDK`). Fantasma's
 * Android SDK isn't published to Maven, and carries its own Room and kapt, so this is its contract
 * in a page: events wait in a file (one JSON object per line) until a batch of up to [BATCH_SIZE]
 * is accepted, failures stay queued for the next flush, and a key the server refuses for good
 * blocks uploads for the rest of the process. Analytics must never break the app, so nothing here
 * throws: every failure is a log line.
 *
 * The install id is the SDK's own, kept apart from the diagnostics install id like iOS's two, so
 * the analytics vendor can't join its events to a Cerberus report.
 */
class Analytics(
    private val queueFile: File,
    private val installId: () -> String,
    private val device: AnalyticsDevice,
    private val serverUrl: String = SERVER_URL,
    private val writeKey: String = WRITE_KEY,
    private val transport: FantasmaTransport = OkHttpFantasmaTransport(),
    private val clock: () -> Instant = Instant::now,
    private val log: (String) -> Unit = {},
) {
    private val lock = Mutex()
    private var blocked = false
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = true }

    /** Queues [event], then tries to send everything queued. */
    suspend fun track(event: String) {
        enqueue(event)
        flush()
    }

    suspend fun enqueue(event: String) = withContext(Dispatchers.IO) {
        val line = json.encodeToString(
            FantasmaEvent.serializer(),
            FantasmaEvent(
                event = event,
                timestamp = clock().toString(),
                installId = installId(),
                platform = "android",
                device = device.device,
                appVersion = device.appVersion?.takeIf { it.isNotBlank() },
                osVersion = device.osVersion?.takeIf { it.isNotBlank() },
                locale = device.locale?.takeIf { it.isNotBlank() },
            ),
        )
        lock.withLock {
            queueFile.parentFile?.mkdirs()
            queueFile.appendText(line + "\n")
            // A queue that can never drain (a blocked key, a long offline stretch) stays bounded.
            val lines = queueFile.readLines()
            if (lines.size > MAX_QUEUED) queueFile.writeText(lines.takeLast(MAX_QUEUED).joinToString("\n", postfix = "\n"))
        }
    }

    /** Sends the queue batch by batch until it's empty or an upload fails. */
    suspend fun flush(): UploadOutcome = withContext(Dispatchers.IO) {
        lock.withLock {
            var outcome = if (blocked) UploadOutcome.BLOCKED else UploadOutcome.SENT
            while (outcome == UploadOutcome.SENT) {
                val lines = if (queueFile.exists()) queueFile.readLines().filter { it.isNotBlank() } else emptyList()
                if (lines.isEmpty()) break
                // A line that no longer decodes is dropped with its batch rather than blocking the queue.
                val batch = lines.take(BATCH_SIZE).mapNotNull { runCatching { json.decodeFromString(FantasmaEvent.serializer(), it) }.getOrNull() }
                outcome = if (batch.isEmpty()) UploadOutcome.SENT else upload(batch)
                if (outcome == UploadOutcome.SENT) {
                    val rest = lines.drop(BATCH_SIZE)
                    queueFile.writeText(if (rest.isEmpty()) "" else rest.joinToString("\n", postfix = "\n"))
                }
            }
            if (outcome == UploadOutcome.BLOCKED) blocked = true
            outcome
        }
    }

    private suspend fun upload(batch: List<FantasmaEvent>): UploadOutcome {
        val body = json.encodeToString(FantasmaBatch.serializer(), FantasmaBatch(batch))
        val (status, response) = transport.post("${serverUrl.trimEnd('/')}/v1/events", writeKey, body) ?: run {
            log("Fantasma upload failed: no connection")
            return UploadOutcome.RETRY
        }
        val outcome = classify(status, response, batch.size)
        if (outcome != UploadOutcome.SENT) log("Fantasma upload: HTTP $status, $outcome")
        return outcome
    }

    companion object {
        /** Hosted on Fantasma's managed service, like iOS's. */
        const val SERVER_URL = "https://api.usefantasma.com"

        /** iOS's ingest key: one project for both platforms, told apart by `platform`. */
        const val WRITE_KEY = "fw_7d6191910de2a99850ad62a4ddd57204d05d18c557f4123e"

        /** The Android SDK's batch; the server takes up to 200. */
        const val BATCH_SIZE = 100

        const val MAX_QUEUED = 1_000

        /** Fantasma's `UploadClassifier`, status for status. */
        fun classify(status: Int, body: String, batchCount: Int): UploadOutcome = when (status) {
            202 -> {
                val accepted = runCatching { Json.parseToJsonElement(body).jsonObject["accepted"]?.jsonPrimitive?.int }.getOrNull()
                if (accepted == batchCount) UploadOutcome.SENT else UploadOutcome.RETRY
            }
            401, 422 -> UploadOutcome.BLOCKED
            409 -> {
                val error = runCatching { Json.parseToJsonElement(body).jsonObject["error"]?.jsonPrimitive?.content }.getOrNull()
                if (error == "project_pending_deletion") UploadOutcome.BLOCKED else UploadOutcome.RETRY
            }
            else -> UploadOutcome.RETRY
        }
    }
}
