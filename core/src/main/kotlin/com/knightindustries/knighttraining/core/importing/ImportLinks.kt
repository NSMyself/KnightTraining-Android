package com.knightindustries.knighttraining.core.importing

import com.knightindustries.knighttraining.core.net.YouTube
import java.net.URI

/** Link rules shared by Add Video and Add Study (iOS `VideoImportModel`/`StudyImportModel` statics). */
object ImportLinks {
    /** A link with a host that has a dot in it; a missing scheme is taken as https. `null` otherwise. */
    fun normalizedUrl(text: String): String? {
        val withScheme = if ("://" in text) text else "https://$text"
        val host = runCatching { URI(withScheme).host }.getOrNull() ?: return null
        if ("." !in host || host.startsWith(".") || host.endsWith(".")) return null
        return withScheme
    }

    private val trackingParameters = setOf("fbclid", "gclid", "mc_cid", "mc_eid", "si", "feature", "ref")

    private fun isTrackingParameter(name: String) = name.lowercase().let { it.startsWith("utm_") || it in trackingParameters }

    /**
     * A video's identity for duplicate checks: provider and video ID for YouTube (watch, youtu.be,
     * Shorts, embed and live links, with or without a playlist or tracking parameters, all match),
     * and the link without tracking parameters, fragment, `www.` or a trailing slash for anything
     * else. Never the title.
     */
    fun videoIdentity(url: String): String {
        YouTube.videoId(url)?.let { return youTubeIdentity(it) }
        val uri = YouTube.parse(url) ?: return url
        val host = uri.host?.lowercase().orEmpty().removePrefix("www.")
        var path = uri.rawPath.orEmpty()
        if (path.length > 1 && path.endsWith("/")) path = path.dropLast(1)
        val items = YouTube.queryItems(uri).filterNot { isTrackingParameter(it.first) }
        val query = if (items.isEmpty()) "" else "?" + items.map { "${it.first}=${it.second}" }.sorted().joinToString("&")
        return "link:$host$path$query"
    }

    fun youTubeIdentity(videoId: String) = "youtube:$videoId"

    /**
     * The study ID in `lichess.org/study/{id}` or `lichess.org/study/{id}/{chapterId}`: eight ASCII
     * letters and digits. Any other Lichess page, or any other site, isn't a study.
     */
    fun studyId(url: String): String? {
        val uri = YouTube.parse(url) ?: return null
        val host = uri.host?.lowercase() ?: return null
        if (host != "lichess.org" && !host.endsWith(".lichess.org")) return null
        val segments = uri.path.orEmpty().split("/").filter { it.isNotEmpty() }
        if (segments.size < 2 || segments[0] != "study") return null
        return segments[1].takeIf { id -> id.length == 8 && id.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' } }
    }

    fun studyUrl(studyId: String) = "https://lichess.org/study/$studyId"

    /** The page title without Lichess's own suffix. */
    fun cleanedStudyTitle(title: String): String {
        var cleaned = title.trim()
        for (suffix in listOf(" • lichess.org", " - lichess.org", " | lichess.org")) {
            if (cleaned.endsWith(suffix)) cleaned = cleaned.dropLast(suffix.length)
        }
        return cleaned.trim()
    }
}
