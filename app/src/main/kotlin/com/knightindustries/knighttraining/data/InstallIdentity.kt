package com.knightindustries.knighttraining.data

import android.content.Context
import java.io.File
import java.util.UUID

/**
 * Anonymous ids for this install (iOS `InstallIdentity`): a random UUID minted on the device,
 * derived from nothing identifying.
 *
 * Kept in `noBackupFilesDir`, so they die with the install the way iOS's `UserDefaults` copy does:
 * Auto Backup would otherwise restore one install's id onto a new phone, and a tester reinstalling
 * to escape a bad state would inherit the old reports.
 *
 * Two of them, like iOS: [current] for our own reports (diagnostics, the coach's runs), and
 * [analytics] for Fantasma, whose SDK keeps its own, so the vendor can't join its events to them.
 */
object InstallIdentity {
    @Volatile private var cached: String? = null
    @Volatile private var cachedAnalytics: String? = null

    fun current(context: Context): String = cached ?: synchronized(this) { cached ?: read(context, "install-id").also { cached = it } }

    fun analytics(context: Context): String =
        cachedAnalytics ?: synchronized(this) { cachedAnalytics ?: read(context, "analytics-install-id").also { cachedAnalytics = it } }

    /** The leading block: enough to match a report to a tester, short enough to read aloud. */
    fun short(context: Context): String = current(context).take(8)

    private fun read(context: Context, name: String): String {
        val file = File(context.noBackupFilesDir, name)
        file.takeIf { it.exists() }?.readText()?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        return UUID.randomUUID().toString().also { file.writeText(it) }
    }
}
