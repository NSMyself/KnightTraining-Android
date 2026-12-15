package com.knightindustries.knighttraining.feature.resources

import android.content.Context
import android.content.pm.PackageManager
import com.knightindustries.knighttraining.BuildConfig
import com.knightindustries.knighttraining.core.net.YouTubeService
import java.security.MessageDigest

/**
 * The YouTube Data API client with the headers an Android-restricted key is checked against:
 * `X-Android-Package` and `X-Android-Cert`, the signing certificate's SHA-1 read at runtime, so
 * debug, upload and Play App Signing builds each send their own (iOS sends
 * `X-Ios-Bundle-Identifier`). With no key in `local.properties` the service is unconfigured and
 * sends nothing.
 */
fun youTubeService(context: Context): YouTubeService {
    val key = BuildConfig.YOUTUBE_API_KEY
    if (key.isEmpty()) return YouTubeService("")
    val headers = buildMap {
        put("X-Android-Package", context.packageName)
        signingCertSha1(context)?.let { put("X-Android-Cert", it) }
    }
    return YouTubeService(key, headers = headers)
}

/** Uppercase hex, no separators: the form Google's key restriction expects. */
private fun signingCertSha1(context: Context): String? = runCatching {
    val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
    val signing = info.signingInfo ?: return null
    // The certificate signing this APK now (after any key rotation), not the oldest in its history.
    val signature = signing.apkContentsSigners.firstOrNull() ?: return null
    MessageDigest.getInstance("SHA-1").digest(signature.toByteArray()).joinToString("") { "%02X".format(it) }
}.getOrNull()
