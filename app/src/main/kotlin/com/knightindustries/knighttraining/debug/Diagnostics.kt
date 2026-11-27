package com.knightindustries.knighttraining.debug

import android.content.Context
import android.os.Build
import android.os.Process
import android.util.Log
import com.knightindustries.knighttraining.AppContainer
import com.knightindustries.knighttraining.BuildConfig
import com.knightindustries.knighttraining.core.cerberus.CerberusClient
import com.knightindustries.knighttraining.core.cerberus.CerberusMetadata
import com.knightindustries.knighttraining.core.cerberus.CoachTipReport
import com.knightindustries.knighttraining.core.coach.WeeklyTipCoach
import com.knightindustries.knighttraining.core.store.backupForDiagnostics
import com.knightindustries.knighttraining.data.InstallIdentity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * Reports to Cerberus (iOS `DiagnosticsService` and `WeeklyTipCerberusReporter`), from debug
 * builds only: the release build's key is empty, so a release build can't send even by mistake.
 */
class Diagnostics(private val context: Context, private val container: AppContainer) {
    val cerberus = CerberusClient(BuildConfig.CERBERUS_API_KEY.takeIf { BuildEnvironment.allowsDebugMenu })

    fun metadata(): CerberusMetadata = CerberusMetadata(
        installId = InstallIdentity.current(context),
        appVersion = BuildConfig.VERSION_NAME,
        buildNumber = BuildConfig.VERSION_CODE.toString(),
        osVersion = Build.VERSION.RELEASE,
        deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}",
        sentAt = Instant.now().truncatedTo(ChronoUnit.SECONDS).toString(),
    )

    /**
     * "Send diagnostics": the database, this app's recent log and the tester's note. Returns the
     * id Cerberus gave the upload.
     */
    suspend fun send(note: String): Int = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "diagnostics").apply { mkdirs() }
        val database = File(dir, "diagnostics.sqlite")
        val logs = File(dir, "diagnostics.log")
        try {
            container.store.backupForDiagnostics(database)
            exportLogs(logs)
            cerberus.sendDiagnostics(note, metadata(), database, logs)
        } finally {
            database.delete()
            logs.delete()
        }
    }

    /**
     * Reports one coach run, approved or rejected, as iOS does for every run. Returns the id, or
     * `null` when it didn't go (logged: a report never gets in the way of the coach).
     */
    suspend fun reportCoachRun(outcome: WeeklyTipCoach.Outcome, languageName: String?): Result<Int> =
        runCatching { cerberus.sendCoachTip(CoachTipReport.of(outcome, languageName, metadata()).toJson()) }
            .onFailure { Log.w(TAG, "Cerberus coach report failed: ${it.message}") }

    /**
     * This process's log (iOS exports its own log files). An app may read its own logcat; best
     * effort, like iOS: no log, no part.
     */
    private fun exportLogs(target: File) {
        runCatching {
            val process = ProcessBuilder("logcat", "-d", "-v", "threadtime", "--pid=${Process.myPid()}", "-t", "5000")
                .redirectErrorStream(true)
                .redirectOutput(target)
                .start()
            process.waitFor()
        }.onFailure { target.delete() }
    }

    private companion object {
        const val TAG = "Diagnostics"
    }
}
