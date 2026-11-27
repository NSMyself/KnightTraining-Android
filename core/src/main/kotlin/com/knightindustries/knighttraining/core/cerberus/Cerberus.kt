package com.knightindustries.knighttraining.core.cerberus

import com.knightindustries.knighttraining.core.coach.WeeklyTipCoach
import com.knightindustries.knighttraining.core.coach.WeeklyTipVerdict
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.DurationUnit

/**
 * What every report says about where it came from (iOS `DiagnosticsService.metadataFields`), so a
 * diagnostics upload and a coach run from one install line up.
 */
data class CerberusMetadata(
    val installId: String,
    val appVersion: String,
    val buildNumber: String,
    val osVersion: String,
    val deviceModel: String,
    val sentAt: String,
    /**
     * Which app sent it. Cerberus only infers iOS from an iPhone/iPad model, so without this an
     * Android report reads as "unknown platform". Optional on the server; nothing depends on it.
     */
    val platform: String = PLATFORM,
) {
    companion object {
        const val PLATFORM = "android"
    }
}

/** Why a report didn't go, worded like iOS's (shown in the debug menu as is). */
sealed class CerberusException(message: String) : Exception(message) {
    class ApiKeyNotConfigured : CerberusException("No Cerberus API key configured for this build.")
    class PayloadTooLarge(sizeInBytes: Long) :
        CerberusException("Your diagnostics upload (database + logs) is %.1f MiB — too large to send (25 MiB max).".format(sizeInBytes / 1024.0 / 1024.0))
    class BadRequest(detail: String) : CerberusException("Rejected: $detail")
    class Unauthorized : CerberusException("Rejected: the Cerberus API key is missing or wrong.")
    class RateLimited(retryAfterSeconds: Int?) :
        CerberusException(retryAfterSeconds?.let { "Rate limited — try again in ${it}s." } ?: "Rate limited — try again shortly.")
    class ServerError(code: Int) : CerberusException("Cerberus had a problem (HTTP $code) — safe to try again.")
    class UnexpectedResponse(code: Int) : CerberusException("Unexpected response (HTTP $code).")
    class Offline(cause: Throwable) : CerberusException("Couldn't reach Cerberus: ${cause.message ?: cause::class.simpleName}")
}

/**
 * Cerberus, the maintainer's own backend for tester feedback (iOS `DiagnosticsService` and
 * `WeeklyTipCerberusReporter`). Reached from debug builds only: the debug menu's "Send
 * diagnostics", and every weekly coach run. Never analytics: these carry the player's own words,
 * which is why they go to our server and not to Fantasma.
 */
class CerberusClient(
    private val apiKey: String?,
    private val baseUrl: String = BASE_URL,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build(),
) {
    val isConfigured: Boolean get() = !apiKey.isNullOrBlank()

    /**
     * Uploads a database snapshot, the app's recent log and a note (`POST /chess/diagnostics`).
     * Returns the id Cerberus gave it.
     */
    suspend fun sendDiagnostics(note: String, metadata: CerberusMetadata, database: File, logs: File?): Int {
        val key = apiKey?.takeIf { it.isNotBlank() } ?: throw CerberusException.ApiKeyNotConfigured()
        val size = database.length() + (logs?.takeIf { it.exists() }?.length() ?: 0)
        if (size > MAX_UPLOAD_BYTES) throw CerberusException.PayloadTooLarge(size)
        val body = MultipartBody.Builder().setType(MultipartBody.FORM).apply {
            diagnosticsFields(note, metadata).forEach { (name, value) -> addFormDataPart(name, value) }
            addFormDataPart("database", "diagnostics.sqlite", database.asRequestBody("application/octet-stream".toMediaType()))
            // Best effort, as on iOS: no log file, no part.
            logs?.takeIf { it.exists() && it.length() > 0 }?.let { addFormDataPart("logs", "diagnostics.log", it.asRequestBody("text/plain".toMediaType())) }
        }.build()
        return post("/chess/diagnostics", key, body, successCodes = 201..201)
    }

    /** Reports one coach run (`POST /chess/coach-tips`). Returns the id Cerberus gave it. */
    suspend fun sendCoachTip(payloadJson: String): Int {
        val key = apiKey?.takeIf { it.isNotBlank() } ?: throw CerberusException.ApiKeyNotConfigured()
        return post("/chess/coach-tips", key, payloadJson.toRequestBody("application/json".toMediaType()), successCodes = 200..299)
    }

    private suspend fun post(path: String, key: String, body: RequestBody, successCodes: IntRange): Int = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(baseUrl.trimEnd('/') + path).header("Authorization", "Bearer $key").post(body).build()
        val (code, text, retryAfter) = try {
            client.newCall(request).execute().use { Triple(it.code, it.body.string(), it.header("Retry-After")) }
        } catch (failure: java.io.IOException) {
            throw CerberusException.Offline(failure)
        }
        when {
            code in successCodes -> runCatching { Json.parseToJsonElement(text).jsonObject["id"]!!.jsonPrimitive.int }
                .getOrElse { throw CerberusException.UnexpectedResponse(code) }
            code == 400 -> throw CerberusException.BadRequest(text.trim().ifEmpty { "bad request" })
            code == 401 -> throw CerberusException.Unauthorized()
            code == 429 -> throw CerberusException.RateLimited(retryAfter?.toIntOrNull())
            code in 500..599 -> throw CerberusException.ServerError(code)
            else -> throw CerberusException.UnexpectedResponse(code)
        }
    }

    companion object {
        const val BASE_URL = "https://cerberus.nsmyself.com"

        /** The server's own limit, checked first so a big upload isn't sent only to bounce. */
        const val MAX_UPLOAD_BYTES = 25L * 1024 * 1024

        fun diagnosticsFields(note: String, metadata: CerberusMetadata): Map<String, String> = mapOf(
            "note" to note,
            // The same id the coach runs carry, so an upload can be matched to them.
            "installId" to metadata.installId,
            "platform" to metadata.platform,
            "appVersion" to metadata.appVersion,
            "buildNumber" to metadata.buildNumber,
            "osVersion" to metadata.osVersion,
            "deviceModel" to metadata.deviceModel,
            // iOS sends the device's name; Android has none to give without a permission, so the model again.
            "deviceName" to metadata.deviceModel,
            "sentAt" to metadata.sentAt,
        )
    }
}

/**
 * The JSON body for one coach run (iOS `WeeklyTipCerberusPayload`): field for field what the
 * server validates. Absent fields are left out, not sent as null, as Swift's encoder does.
 */
@Serializable
data class CoachTipReport(
    val installId: String,
    val appVersion: String,
    val buildNumber: String,
    val osVersion: String,
    val deviceModel: String,
    val sentAt: String,
    /** "android": see [CerberusMetadata.platform]. */
    val platform: String,
    /** "approved" or "rejected". */
    val outcome: String,
    val prompt: String? = null,
    val tip: String? = null,
    val activityTypeCode: String? = null,
    val suggestedTargetValue: Int? = null,
    /** The coach's raw focus, before the reviewer's grounding check could drop it. */
    val focus: String? = null,
    /** The language the tip was asked in, `null` for English. */
    val languageName: String? = null,
    val coachDurationSeconds: Double? = null,
    val verifyDurationSeconds: Double? = null,
    val rejectionReason: String? = null,
    val verdict: WeeklyTipVerdict? = null,
) {
    fun toJson(): String = json.encodeToString(serializer(), this)

    companion object {
        private val json = Json { explicitNulls = false; encodeDefaults = true }

        fun of(outcome: WeeklyTipCoach.Outcome, languageName: String?, metadata: CerberusMetadata): CoachTipReport {
            val (coach, verify) = when (outcome) {
                is WeeklyTipCoach.Outcome.Approved -> outcome.coachDuration to outcome.verifyDuration
                is WeeklyTipCoach.Outcome.Rejected -> outcome.coachDuration to outcome.verifyDuration
            }
            return CoachTipReport(
                installId = metadata.installId,
                appVersion = metadata.appVersion,
                buildNumber = metadata.buildNumber,
                osVersion = metadata.osVersion,
                deviceModel = metadata.deviceModel,
                sentAt = metadata.sentAt,
                platform = metadata.platform,
                outcome = if (outcome is WeeklyTipCoach.Outcome.Approved) "approved" else "rejected",
                prompt = outcome.prompt,
                tip = outcome.suggestion.tip,
                activityTypeCode = outcome.suggestion.activityTypeCode,
                suggestedTargetValue = outcome.suggestion.suggestedTargetValue,
                focus = outcome.suggestion.focus,
                languageName = languageName,
                coachDurationSeconds = coach.seconds(),
                verifyDurationSeconds = verify.seconds(),
                rejectionReason = (outcome as? WeeklyTipCoach.Outcome.Rejected)?.reason,
                verdict = when (outcome) {
                    is WeeklyTipCoach.Outcome.Approved -> outcome.verdict
                    is WeeklyTipCoach.Outcome.Rejected -> outcome.verdict
                },
            )
        }

        private fun Duration.seconds(): Double = toDouble(DurationUnit.SECONDS)
    }
}
