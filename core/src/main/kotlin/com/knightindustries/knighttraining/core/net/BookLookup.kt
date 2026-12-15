package com.knightindustries.knighttraining.core.net

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import java.net.URLEncoder
import java.time.Duration
import java.time.Instant

data class BookLookup(
    val title: String? = null,
    val authors: List<String> = emptyList(),
    val publisher: String? = null,
    val publishedDate: Instant? = null,
    val description: String? = null,
    val imageUrl: String? = null,
)

/**
 * Authoritative book details by ISBN (iOS `BookLookupService`): Google Books first (free, no key),
 * with Open Library filling whatever Google leaves out, or everything when Google doesn't answer
 * (its key-less quota is shared worldwide). Google still wins where both answer: Open Library's
 * titles can be oddly cased. The ISBN is only a lookup key, never stored.
 */
class BookLookupService(
    private val http: HttpGet = OkHttpGet(),
    private val sources: Sources = Sources.GOOGLE_THEN_OPEN_LIBRARY,
    private val now: () -> Instant = Instant::now,
) {
    enum class Sources {
        /** Google first, Open Library for whatever it leaves out: the best titles and descriptions. */
        GOOGLE_THEN_OPEN_LIBRARY,

        /** Open Library only: no shared quota, one round trip (iOS's book scanner). */
        OPEN_LIBRARY_ONLY,
    }

    /**
     * After Google answers 429 (over quota) it's skipped for [GOOGLE_BACKOFF] and lookups go
     * straight to Open Library: waiting to be refused added 0.4-0.8 s to every lookup (iOS,
     * 2026-11-13). Per instance, so callers that keep one service benefit.
     */
    @Volatile private var googleSkippedUntil: Instant? = null

    private val isGoogleBackingOff: Boolean get() = googleSkippedUntil?.let { now() < it } == true

    suspend fun lookup(isbn: String): BookLookup? {
        val cleaned = isbn.filter { it.isDigit() || it == 'X' || it == 'x' }
        if (cleaned.isEmpty()) return null
        if (sources == Sources.OPEN_LIBRARY_ONLY) return openLibraryLookup(cleaned)
        val google = if (isGoogleBackingOff) null else googleLookup(cleaned)
        if (google != null && google.title != null && google.authors.isNotEmpty() && google.imageUrl != null) return google
        val openLibrary = openLibraryLookup(cleaned) ?: return google
        return merge(google, openLibrary)
    }

    private suspend fun googleLookup(isbn: String): BookLookup? {
        val response = http.get("https://www.googleapis.com/books/v1/volumes?q=isbn:$isbn", emptyMap()) ?: return null
        if (response.status == 429) googleSkippedUntil = now().plus(GOOGLE_BACKOFF)
        return response.takeIf { it.isSuccess }?.let { parseGoogle(it.body) }
    }

    private suspend fun openLibraryLookup(isbn: String): BookLookup? =
        http.get("https://openlibrary.org/api/books?bibkeys=ISBN:$isbn&jscmd=data&format=json", emptyMap())
            ?.takeIf { it.isSuccess }?.let { parseOpenLibrary(it.body, "ISBN:$isbn") }

    /** A book found by its title or author rather than its ISBN. */
    data class SearchResult(
        /** Open Library's work key (`/works/OL123W`), stable across editions. */
        val key: String,
        val title: String,
        val authors: List<String>,
        val coverUrl: String?,
    )

    /** Open Library's free-text search (`/search.json`, no key); empty on any failure. */
    suspend fun searchOpenLibrary(query: String, limit: Int = 5): List<SearchResult> =
        searchOpenLibrary(openLibrarySearchUrl(listOf("q" to query), limit))

    /** The same search with title and author as separate fields; [author] is optional. */
    suspend fun searchOpenLibrary(title: String, author: String?, limit: Int = 5): List<SearchResult> =
        searchOpenLibrary(openLibrarySearchUrl(listOf("title" to title) + listOfNotNull(author?.takeIf { it.isNotEmpty() }?.let { "author" to it }), limit))

    private suspend fun searchOpenLibrary(url: String): List<SearchResult> {
        val response = http.get(url, emptyMap())?.takeIf { it.isSuccess } ?: return emptyList()
        return parseOpenLibrarySearch(response.body)
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        val GOOGLE_BACKOFF: Duration = Duration.ofMinutes(10)

        fun openLibrarySearchUrl(fields: List<Pair<String, String>>, limit: Int): String =
            "https://openlibrary.org/search.json?" + (fields + listOf("fields" to "key,title,author_name,cover_i", "limit" to "$limit"))
                .joinToString("&") { (name, value) -> "$name=${URLEncoder.encode(value, Charsets.UTF_8).replace("%2C", ",")}" }

        fun parseOpenLibrarySearch(body: String): List<SearchResult> {
            val docs = runCatching { json.parseToJsonElement(body).jsonObject["docs"] as? JsonArray }.getOrNull() ?: return emptyList()
            return docs.filterIsInstance<JsonObject>().mapNotNull { doc ->
                val key = doc.string("key") ?: return@mapNotNull null
                val title = doc.string("title") ?: return@mapNotNull null
                val cover = (doc["cover_i"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()?.let { "https://covers.openlibrary.org/b/id/$it-M.jpg" }
                SearchResult(key, title, (doc["author_name"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty(), cover)
            }
        }

        /** Field by field: Google's value wherever it has one. */
        fun merge(google: BookLookup?, openLibrary: BookLookup): BookLookup = google?.let {
            BookLookup(
                title = it.title ?: openLibrary.title,
                authors = it.authors.ifEmpty { openLibrary.authors },
                publisher = it.publisher ?: openLibrary.publisher,
                publishedDate = it.publishedDate ?: openLibrary.publishedDate,
                description = it.description ?: openLibrary.description,
                imageUrl = it.imageUrl ?: openLibrary.imageUrl,
            )
        } ?: openLibrary

        fun parseGoogle(body: String): BookLookup? {
            val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
            val info = ((root["items"] as? JsonArray)?.firstOrNull() as? JsonObject)?.get("volumeInfo") as? JsonObject ?: return null
            val links = info["imageLinks"] as? JsonObject
            val thumbnail = (links?.string("thumbnail") ?: links?.string("smallThumbnail"))?.replace("http://", "https://")
            return BookLookup(
                title = info.string("title"),
                authors = (info["authors"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty(),
                publisher = info.string("publisher"),
                publishedDate = info.string("publishedDate")?.let(LinkMetadataService::parseFlexibleDate),
                description = info.string("description"),
                imageUrl = thumbnail,
            )
        }

        /** No description: this endpoint rarely has one. */
        fun parseOpenLibrary(body: String, key: String): BookLookup? {
            val record = runCatching { json.parseToJsonElement(body).jsonObject[key] as? JsonObject }.getOrNull() ?: return null
            val cover = record["cover"] as? JsonObject
            return BookLookup(
                title = record.string("title"),
                authors = (record["authors"] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.string("name") }.orEmpty(),
                publisher = ((record["publishers"] as? JsonArray)?.firstOrNull() as? JsonObject)?.string("name"),
                publishedDate = record.string("publish_date")?.let(LinkMetadataService::parseFlexibleDate),
                imageUrl = cover?.string("large") ?: cover?.string("medium"),
            )
        }

        private fun JsonObject.string(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull
    }
}
