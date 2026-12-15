package com.knightindustries.knighttraining.core.importing

import com.knightindustries.knighttraining.core.net.BookLookupService
import com.knightindustries.knighttraining.core.net.BookLookupServiceTest
import com.knightindustries.knighttraining.core.net.StubHttp
import com.knightindustries.knighttraining.core.net.StubHttp.Companion.ok
import com.knightindustries.knighttraining.core.net.StubHttp.Companion.status
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI

/** Find a book (iOS `BookSearchSheet.search`): minimum length, debounce, ISBN first, free-text fallback. */
class BookSearchModelTest {
    private val searchPage = """{"docs":[{"key":"/works/OL1W","title":"My System","author_name":["Aron Nimzowitsch","Someone Else"],"cover_i":7}]}"""

    @Test
    fun onlyATextThatIsNothingButAValidIsbnIsAnIsbn() {
        assertEquals("9789056919764", BookSearchModel.isbn("978-90-5691-976-4"))
        assertEquals("1936277409", BookSearchModel.isbn(" 1936277409 "))
        assertNull("A wrong check digit", BookSearchModel.isbn("978-90-5691-976-5"))
        assertNull("A title with digits", BookSearchModel.isbn("1001 Chess Exercises"))
    }

    @Test
    fun shortQueriesSearchNothing() = runTest {
        val http = StubHttp { ok(searchPage) }
        val model = BookSearchModel(BookLookupService(http), this)

        model.updateQuery("my")
        model.waitForSearch()

        assertTrue(http.requests.isEmpty())
        assertFalse(model.state.value.hasSearched)
    }

    @Test
    fun typingWaitsForAPauseAndOnlyTheLastQueryIsSearched() = runTest {
        val http = StubHttp { ok(searchPage) }
        val model = BookSearchModel(BookLookupService(http), this)

        model.updateQuery("my s")
        advanceTimeBy(BookSearchModel.DEBOUNCE_MILLIS - 100)
        model.updateQuery("my sys")
        advanceTimeBy(BookSearchModel.DEBOUNCE_MILLIS - 1)
        runCurrent()
        assertTrue("Nothing yet: still within the pause", http.requests.isEmpty())
        model.waitForSearch()

        assertEquals(1, http.requests.size)
        assertTrue(http.requests.single().first.contains("q=my+sys&"))
        val result = model.state.value.results.single()
        assertEquals("My System", result.title)
        assertEquals("Aron Nimzowitsch, Someone Else", result.toPick().author)
        assertEquals("https://covers.openlibrary.org/b/id/7-M.jpg", result.toPick().imageUrl)
    }

    @Test
    fun anIsbnIsLookedUpFirstWithItsDetails() = runTest {
        val http = StubHttp { url -> if (URI(url).host == "openlibrary.org") ok(BookLookupServiceTest.OPEN_LIBRARY_RECORD) else status(429) }
        val model = BookSearchModel(BookLookupService(http), this)

        model.updateQuery("1936277409")
        model.waitForSearch()

        val result = model.state.value.results.single()
        assertEquals("1936277409", result.id)
        assertEquals("Mongoose Press", result.publisher)
        assertFalse(http.requests.any { it.first.contains("search.json") })
    }

    @Test
    fun anIsbnNothingKnowsTriesTheFreeTextSearchThenSaysSo() = runTest {
        val http = StubHttp { url ->
            when {
                url.contains("search.json") -> ok("""{"docs":[]}""")
                URI(url).host == "openlibrary.org" -> ok("{}")
                else -> ok("""{"totalItems":0}""")
            }
        }
        val model = BookSearchModel(BookLookupService(http), this)

        model.updateQuery("9780000000002")
        model.waitForSearch()

        assertTrue(http.requests.any { it.first.contains("search.json?q=9780000000002") })
        assertTrue(model.state.value.isbnFoundNothing)
        assertTrue(model.state.value.hasSearched)
    }

    @Test
    fun aTitleWithNoResultsIsNotAnIsbnMiss() = runTest {
        val model = BookSearchModel(BookLookupService(StubHttp { ok("""{"docs":[]}""") }), this)

        model.updateQuery("zzzzzz")
        model.waitForSearch()

        assertTrue(model.state.value.hasSearched)
        assertFalse(model.state.value.isbnFoundNothing)
    }
}
