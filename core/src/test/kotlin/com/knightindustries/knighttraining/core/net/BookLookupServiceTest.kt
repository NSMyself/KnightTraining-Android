package com.knightindustries.knighttraining.core.net

import com.knightindustries.knighttraining.core.net.StubHttp.Companion.ok
import com.knightindustries.knighttraining.core.net.StubHttp.Companion.status
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.URI
import java.time.Instant

/** Port of iOS `BookLookupServiceTests`, plus the Open Library search and the backoff's expiry. */
class BookLookupServiceTest {
    private fun isOpenLibrary(url: String) = URI(url).host == "openlibrary.org"

    /** Google's key-less quota is shared worldwide and was answering 429 on 2026-10-12. */
    @Test
    fun openLibraryRecordIsUsedWhenGoogleBooksIsOverQuota() = runTest {
        val http = StubHttp { if (isOpenLibrary(it)) ok(OPEN_LIBRARY_RECORD) else status(429) }

        val lookup = BookLookupService(http).lookup("1936277409")!!

        assertEquals("Amateur To Im Proven Ideas And Training Methods", lookup.title)
        assertEquals(listOf("Jonathan Hawkins"), lookup.authors)
        assertEquals("Mongoose Press", lookup.publisher)
        assertNotNull(lookup.publishedDate)
        assertEquals("https://covers.openlibrary.org/b/id/7462759-L.jpg", lookup.imageUrl)
    }

    @Test
    fun openLibraryFillsOnlyWhatGoogleBooksLeftOut() = runTest {
        val google = """{"items":[{"volumeInfo":{"title":"Amateur to IM","authors":["Jonathan Hawkins"]}}]}"""
        val http = StubHttp { ok(if (isOpenLibrary(it)) OPEN_LIBRARY_RECORD else google) }

        val lookup = BookLookupService(http).lookup("1936277409")!!

        assertEquals("Amateur to IM", lookup.title)
        assertEquals(listOf("Jonathan Hawkins"), lookup.authors)
        assertEquals("https://covers.openlibrary.org/b/id/7462759-L.jpg", lookup.imageUrl)
    }

    @Test
    fun aCompleteGoogleBooksAnswerSkipsOpenLibrary() = runTest {
        val google = """{"items":[{"volumeInfo":{"title":"Amateur to IM","authors":["Jonathan Hawkins"],"imageLinks":{"thumbnail":"http://books.google.com/cover.jpg"}}}]}"""
        val http = StubHttp { ok(google) }

        val lookup = BookLookupService(http).lookup("1936277409")!!

        assertEquals("https://books.google.com/cover.jpg", lookup.imageUrl)
        assertFalse(http.requests.any { isOpenLibrary(it.first) })
    }

    /** Once Google says it's over quota, the next lookup from the same service doesn't ask it again. */
    @Test
    fun afterAnOverQuotaAnswerGoogleIsSkipped() = runTest {
        val http = StubHttp { if (isOpenLibrary(it)) ok(OPEN_LIBRARY_RECORD) else status(429) }
        val service = BookLookupService(http)

        service.lookup("1936277409")
        val second = service.lookup("1936277409")

        assertEquals(1, http.requests.count { !isOpenLibrary(it.first) })
        assertEquals("Amateur To Im Proven Ideas And Training Methods", second!!.title)
    }

    /** Ten minutes later, Google is asked again. */
    @Test
    fun googleIsAskedAgainOnceTheBackoffEnds() = runTest {
        var now = Instant.parse("2026-12-15T10:00:00Z")
        val http = StubHttp { if (isOpenLibrary(it)) ok(OPEN_LIBRARY_RECORD) else status(429) }
        val service = BookLookupService(http, now = { now })

        service.lookup("1936277409")
        now = now.plus(BookLookupService.GOOGLE_BACKOFF).minusSeconds(1)
        service.lookup("1936277409")
        now = now.plusSeconds(2)
        service.lookup("1936277409")

        assertEquals(2, http.requests.count { !isOpenLibrary(it.first) })
    }

    @Test
    fun openLibraryOnlyNeverAsksGoogle() = runTest {
        val http = StubHttp {
            if (isOpenLibrary(it)) ok(OPEN_LIBRARY_RECORD) else ok("""{"items":[{"volumeInfo":{"title":"Amateur to IM","authors":["Jonathan Hawkins"]}}]}""")
        }

        val lookup = BookLookupService(http, BookLookupService.Sources.OPEN_LIBRARY_ONLY).lookup("1936277409")

        assertEquals("Amateur To Im Proven Ideas And Training Methods", lookup!!.title)
        assertFalse(http.requests.any { !isOpenLibrary(it.first) })
    }

    @Test
    fun noResultWhenNeitherSourceKnowsTheBook() = runTest {
        val http = StubHttp { ok(if (isOpenLibrary(it)) "{}" else """{"totalItems":0}""") }

        assertNull(BookLookupService(http).lookup("9780000000002"))
    }

    // MARK: - Search

    @Test
    fun searchAsksForTheFieldsItReadsAndBuildsCoverUrls() = runTest {
        val http = StubHttp {
            ok(
                """{"docs":[
                  {"key":"/works/OL1W","title":"My System","author_name":["Aron Nimzowitsch"],"cover_i":12345},
                  {"key":"/works/OL2W","title":"Chess Praxis"},
                  {"title":"No key"}
                ]}""",
            )
        }

        val results = BookLookupService(http).searchOpenLibrary("my system", limit = 20)

        val url = http.requests.single().first
        assertEquals("https://openlibrary.org/search.json?q=my+system&fields=key,title,author_name,cover_i&limit=20", url)
        assertEquals(
            listOf(
                BookLookupService.SearchResult("/works/OL1W", "My System", listOf("Aron Nimzowitsch"), "https://covers.openlibrary.org/b/id/12345-M.jpg"),
                BookLookupService.SearchResult("/works/OL2W", "Chess Praxis", emptyList(), null),
            ),
            results,
        )
    }

    @Test
    fun fieldSearchSendsTitleAndOptionalAuthor() = runTest {
        val http = StubHttp { ok("""{"docs":[]}""") }
        val service = BookLookupService(http)

        service.searchOpenLibrary(title = "My System", author = "Nimzowitsch")
        service.searchOpenLibrary(title = "My System", author = null)

        assertEquals("https://openlibrary.org/search.json?title=My+System&author=Nimzowitsch&fields=key,title,author_name,cover_i&limit=5", http.requests[0].first)
        assertEquals("https://openlibrary.org/search.json?title=My+System&fields=key,title,author_name,cover_i&limit=5", http.requests[1].first)
    }

    @Test
    fun aFailedSearchIsEmpty() = runTest {
        assertEquals(emptyList<BookLookupService.SearchResult>(), BookLookupService(StubHttp { status(500) }).searchOpenLibrary("my system"))
        assertEquals(emptyList<BookLookupService.SearchResult>(), BookLookupService(StubHttp { null }).searchOpenLibrary("my system"))
    }

    companion object {
        /** Trimmed from the real `/api/books?bibkeys=ISBN:1936277409&jscmd=data&format=json` response. */
        const val OPEN_LIBRARY_RECORD = """{"ISBN:1936277409": {
            "title": "Amateur To Im Proven Ideas And Training Methods",
            "authors": [{"url": "http://openlibrary.org/authors/OL7297153A/Jonathan_Hawkins", "name": "Jonathan Hawkins"}],
            "publishers": [{"name": "Mongoose Press"}],
            "publish_date": "2012",
            "cover": {
                "small": "https://covers.openlibrary.org/b/id/7462759-S.jpg",
                "medium": "https://covers.openlibrary.org/b/id/7462759-M.jpg",
                "large": "https://covers.openlibrary.org/b/id/7462759-L.jpg"
            }
        }}"""
    }
}
