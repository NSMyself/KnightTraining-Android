package com.knightindustries.knighttraining.core.net

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

data class YouTubePlaylistItem(
    val videoId: String,
    val title: String,
    val channelTitle: String?,
    val thumbnailUrl: String?,
) {
    val watchUrl: String get() = YouTube.watchUrl(videoId)
}

data class YouTubePlaylistFetch(
    val items: List<YouTubePlaylistItem>,
    /** The playlist has more videos than [YouTubeService.MAX_PAGES] allows: say so, never present the cut list as whole. */
    val isTruncated: Boolean,
    /** Private and deleted videos left out of [items]. */
    val unavailableCount: Int = 0,
)

/** One video's details from `videos.list`: what Add Video previews before saving. */
data class YouTubeVideoDetails(
    val videoId: String,
    val title: String,
    val channelTitle: String?,
    val thumbnailUrl: String?,
    /** Seconds; `null` when unknown (a live stream reports `P0D`). */
    val durationSeconds: Long?,
)

/** A playlist's own title, owner and cover from `playlists.list`, for the import header. */
data class YouTubePlaylistInfo(val title: String, val channelTitle: String?, val thumbnailUrl: String?)

/** Why a playlist fetch failed, split only as far as the UI can act on it (iOS `YouTubePlaylistFetchError`). */
enum class YouTubeFetchError {
    /** 404: private, deleted and mistyped playlists alike. "If it's yours, set it to Unlisted." */
    NOT_FOUND_OR_PRIVATE,

    /** Anything else: no network, quota, a malformed answer, or no API key. */
    LOAD_FAILED,
}

sealed interface YouTubeResult<out T> {
    data class Success<T>(val value: T) : YouTubeResult<T>
    data class Failure(val error: YouTubeFetchError) : YouTubeResult<Nothing>
}

/** What a link's `list` parameter is (iOS `PlaylistDetection`). */
sealed interface PlaylistDetection {
    data class Importable(val id: String) : PlaylistDetection

    /** Watch Later (`WL`): no app can read it. */
    data object WatchLater : PlaylistDetection

    /** Liked videos (`LL…`): private per account. */
    data object LikedVideos : PlaylistDetection

    /** A Mix (`RD…`), generated per viewer: nothing stable to import, but its video adds fine. */
    data object Mix : PlaylistDetection
}

/** YouTube's link shapes, read without the network (iOS `YouTubePlaylistService`'s statics). */
object YouTube {
    fun watchUrl(videoId: String) = "https://www.youtube.com/watch?v=$videoId"

    private fun isYouTubeHost(host: String) = host == "youtube.com" || host.endsWith(".youtube.com")

    /** The playlist reference in any of YouTube's link shapes, or `null` when there's none. */
    fun detectPlaylist(url: String): PlaylistDetection? {
        val uri = parse(url) ?: return null
        val host = uri.host?.lowercase() ?: return null
        if (host != "youtu.be" && !isYouTubeHost(host)) return null
        val list = queryItems(uri).firstOrNull { it.first == "list" }?.second
        if (list.isNullOrEmpty()) return null
        return when {
            list.startsWith("WL") -> PlaylistDetection.WatchLater
            list.startsWith("LL") -> PlaylistDetection.LikedVideos
            list.startsWith("RD") -> PlaylistDetection.Mix
            else -> PlaylistDetection.Importable(list)
        }
    }

    /** The importable playlist ID, or `null` for anything else. */
    fun playlistId(url: String): String? = (detectPlaylist(url) as? PlaylistDetection.Importable)?.id

    /** The video ID of a `watch`, `youtu.be`, `shorts`, `embed` or `live` link. */
    fun videoId(url: String): String? {
        val uri = parse(url) ?: return null
        val host = uri.host?.lowercase() ?: return null
        val segments = uri.path.orEmpty().split("/").filter { it.isNotEmpty() }
        if (host == "youtu.be") return segments.lastOrNull()
        if (!isYouTubeHost(host)) return null
        queryItems(uri).firstOrNull { it.first == "v" }?.second?.takeIf { it.isNotEmpty() }?.let { return it }
        if (segments.size >= 2 && segments[0] in setOf("shorts", "embed", "live")) return segments[1]
        return null
    }

    private val durationPattern = Regex("""P(?:(\d+)D)?(?:T(?:(\d+)H)?(?:(\d+)M)?(?:(\d+)S)?)?""")

    /** An ISO 8601 duration as the Data API writes it, in seconds; `null` for zero or anything else. */
    fun parseDuration(text: String): Long? {
        val match = durationPattern.matchEntire(text) ?: return null
        fun part(index: Int) = match.groupValues[index].toLongOrNull() ?: 0
        val total = ((part(1) * 24 + part(2)) * 60 + part(3)) * 60 + part(4)
        return total.takeIf { it > 0 }
    }

    internal fun parse(url: String): URI? = runCatching { URI(url.trim()) }.getOrNull()

    /** Decoded query items in order; a bare name has an empty value. */
    internal fun queryItems(uri: URI): List<Pair<String, String>> = uri.rawQuery.orEmpty().split("&").filter { it.isNotEmpty() }.map { item ->
        val name = item.substringBefore("=")
        val value = if ("=" in item) item.substringAfter("=") else ""
        decode(name) to decode(value)
    }

    private fun decode(text: String) = runCatching { URLDecoder.decode(text, Charsets.UTF_8) }.getOrDefault(text)
}

/**
 * The YouTube Data API (iOS `YouTubePlaylistService`): a video's details, a playlist's header and
 * its videos. Every failure returns something the caller can explain; nothing here ever blocks
 * adding a resource.
 *
 * [apiKey] is empty until the maintainer creates one: [isConfigured] is then false and nothing is
 * requested. The key is restricted to Android apps, which Google enforces through [headers]
 * (`X-Android-Package`, `X-Android-Cert`); the app supplies them.
 */
class YouTubeService(
    private val apiKey: String,
    private val http: HttpGet = OkHttpGet(),
    private val headers: Map<String, String> = emptyMap(),
) {
    val isConfigured: Boolean get() = apiKey.isNotEmpty()

    /** Details per ID (`videos.list`, 50 per request). Videos the API doesn't return are absent; failed batches are skipped. */
    suspend fun fetchVideoDetails(ids: List<String>): Map<String, YouTubeVideoDetails> {
        if (!isConfigured || ids.isEmpty()) return emptyMap()
        val details = mutableMapOf<String, YouTubeVideoDetails>()
        ids.chunked(50).forEach { batch ->
            val json = (get("videos", listOf("part" to "snippet,contentDetails", "id" to batch.joinToString(","), "maxResults" to "50")) as? YouTubeResult.Success)?.value
                ?: return@forEach
            (json["items"] as? JsonArray)?.filterIsInstance<JsonObject>()?.forEach { raw ->
                val id = raw.string("id") ?: return@forEach
                val snippet = raw["snippet"] as? JsonObject ?: return@forEach
                val title = snippet.string("title") ?: return@forEach
                details[id] = YouTubeVideoDetails(
                    videoId = id,
                    title = title,
                    channelTitle = snippet.string("channelTitle"),
                    thumbnailUrl = thumbnail(snippet, listOf("high", "medium", "default")),
                    durationSeconds = (raw["contentDetails"] as? JsonObject)?.string("duration")?.let(YouTube::parseDuration),
                )
            }
        }
        return details
    }

    /** The playlist's title, owner and cover (`playlists.list`); `null` on any failure. */
    suspend fun fetchPlaylistInfo(playlistId: String): YouTubePlaylistInfo? {
        if (!isConfigured) return null
        val json = (get("playlists", listOf("part" to "snippet", "id" to playlistId)) as? YouTubeResult.Success)?.value ?: return null
        val snippet = ((json["items"] as? JsonArray)?.firstOrNull() as? JsonObject)?.get("snippet") as? JsonObject ?: return null
        val title = snippet.string("title") ?: return null
        return YouTubePlaylistInfo(title, snippet.string("channelTitle"), thumbnail(snippet, listOf("medium", "high", "default")))
    }

    /**
     * The playlist's videos, up to [MAX_PAGES] pages of 50. A failed later page fails the whole
     * fetch: a silently truncated playlist is worse than an error.
     */
    suspend fun fetchItems(playlistId: String): YouTubeResult<YouTubePlaylistFetch> {
        if (!isConfigured) return YouTubeResult.Failure(YouTubeFetchError.LOAD_FAILED)
        val items = mutableListOf<YouTubePlaylistItem>()
        var unavailable = 0
        var pageToken: String? = null
        repeat(MAX_PAGES) {
            val query = listOf("part" to "snippet,status", "maxResults" to "50", "playlistId" to playlistId) +
                listOfNotNull(pageToken?.let { "pageToken" to it })
            val json = when (val page = get("playlistItems", query)) {
                is YouTubeResult.Failure -> return page
                is YouTubeResult.Success -> page.value
            }
            val raw = (json["items"] as? JsonArray)?.filterIsInstance<JsonObject>() ?: return YouTubeResult.Failure(YouTubeFetchError.LOAD_FAILED)
            val parsed = raw.mapNotNull(::parseItem)
            items += parsed
            unavailable += raw.size - parsed.size
            pageToken = json.string("nextPageToken")
            if (pageToken == null) return YouTubeResult.Success(YouTubePlaylistFetch(items, isTruncated = false, unavailableCount = unavailable))
        }
        return YouTubeResult.Success(YouTubePlaylistFetch(items, isTruncated = true, unavailableCount = unavailable))
    }

    private suspend fun get(endpoint: String, query: List<Pair<String, String>>): YouTubeResult<JsonObject> {
        val queryString = (query + ("key" to apiKey)).joinToString("&") { (name, value) -> "$name=${encode(value)}" }
        val response = http.get("https://www.googleapis.com/youtube/v3/$endpoint?$queryString", headers)
            ?: return YouTubeResult.Failure(YouTubeFetchError.LOAD_FAILED)
        if (!response.isSuccess) {
            return YouTubeResult.Failure(if (response.status == 404) YouTubeFetchError.NOT_FOUND_OR_PRIVATE else YouTubeFetchError.LOAD_FAILED)
        }
        val json = runCatching { Json.parseToJsonElement(response.body) as? JsonObject }.getOrNull()
            ?: return YouTubeResult.Failure(YouTubeFetchError.LOAD_FAILED)
        return YouTubeResult.Success(json)
    }

    companion object {
        /** 50 items a page; 8 pages bound a pathological playlist at 400 videos. */
        const val MAX_PAGES = 8

        /** Commas stay readable (`id=a,b`); everything else that needs it is escaped. */
        private fun encode(value: String) = URLEncoder.encode(value, Charsets.UTF_8).replace("%2C", ",")

        /** Private (title withheld) and deleted videos aren't importable; unlisted ones are. */
        private fun parseItem(raw: JsonObject): YouTubePlaylistItem? {
            val snippet = raw["snippet"] as? JsonObject ?: return null
            val title = snippet.string("title") ?: return null
            val videoId = (snippet["resourceId"] as? JsonObject)?.string("videoId") ?: return null
            val privacy = (raw["status"] as? JsonObject)?.string("privacyStatus")
            if (privacy == "private" || privacy == "privacyStatusUnspecified") return null
            return YouTubePlaylistItem(videoId, title, snippet.string("videoOwnerChannelTitle"), thumbnail(snippet, listOf("medium", "default")))
        }

        private fun thumbnail(snippet: JsonObject, sizes: List<String>): String? {
            val thumbnails = snippet["thumbnails"] as? JsonObject ?: return null
            return sizes.firstNotNullOfOrNull { (thumbnails[it] as? JsonObject)?.string("url") }
        }

        private fun JsonObject.string(key: String) = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
    }
}
