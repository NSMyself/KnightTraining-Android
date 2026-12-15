package com.knightindustries.knighttraining.core.importing

import com.knightindustries.knighttraining.core.net.BookLookupService
import com.knightindustries.knighttraining.core.net.ResourceLinks
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.Instant

/** What "Find a book" hands back to the Add Book form: everything the pick knew, to prefill it. */
data class BookPick(
    val title: String,
    val author: String?,
    val imageUrl: String?,
    val description: String? = null,
    val publisher: String? = null,
    val publishedDate: Instant? = null,
)

/**
 * Add Book's "Find a book" (iOS `BookSearchSheet`): by ISBN (Google Books, then Open Library) when
 * the query is nothing but a valid ISBN, else Open Library's free-text search, which also gets an
 * unknown ISBN's second chance. Three characters at least, after a 400 ms pause; a newer query
 * cancels an older search. Picking only prefills the form.
 */
class BookSearchModel(
    private val books: BookLookupService,
    private val scope: CoroutineScope,
) {
    data class Result(
        val id: String,
        val title: String,
        val authors: List<String>,
        val coverUrl: String?,
        /** Only an ISBN lookup has these. */
        val description: String? = null,
        val publisher: String? = null,
        val publishedDate: Instant? = null,
    ) {
        /** No ISBN is passed on, as on iOS: only scans set one. */
        fun toPick() = BookPick(title, authors.takeIf { it.isNotEmpty() }?.joinToString(", "), coverUrl, description, publisher, publishedDate)
    }

    data class State(
        val results: List<Result> = emptyList(),
        val isSearching: Boolean = false,
        val hasSearched: Boolean = false,
        /** The last search was an ISBN nothing knew, even as free text. */
        val isbnFoundNothing: Boolean = false,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    var query: String = ""
        private set

    private var searchJob: Job? = null

    fun updateQuery(text: String) {
        val trimmed = text.trim()
        val changed = trimmed != query.trim()
        query = text
        if (!changed) return
        searchJob?.cancel()
        searchJob = scope.launch { search(trimmed) }
    }

    suspend fun waitForSearch() {
        searchJob?.join()
    }

    private suspend fun search(text: String) {
        if (text.length < MINIMUM_QUERY_LENGTH) {
            _state.value = State()
            return
        }
        delay(DEBOUNCE_MILLIS)
        _state.value = _state.value.copy(isSearching = true)
        val isbn = isbn(text)
        var found = isbn?.let { books.lookup(it) }?.let { lookup ->
            lookup.title?.let { listOf(Result(isbn, it, lookup.authors, lookup.imageUrl, lookup.description, lookup.publisher, lookup.publishedDate)) }
        }.orEmpty()
        // A title search, or an ISBN the lookup didn't know: Open Library's free-text search
        // indexes ISBNs too, so the same text gets a second chance before "nothing found".
        if (found.isEmpty()) {
            currentCoroutineContext().ensureActive()
            found = books.searchOpenLibrary(text, limit = SEARCH_LIMIT).map { Result(it.key, it.title, it.authors, it.coverUrl) }
        }
        currentCoroutineContext().ensureActive()
        _state.value = State(results = found, isSearching = false, hasSearched = true, isbnFoundNothing = isbn != null && found.isEmpty())
    }

    companion object {
        /** Shorter queries match too much of Open Library to be worth a request. */
        const val MINIMUM_QUERY_LENGTH = 3

        /** Waits for a pause in typing rather than searching on every keystroke. */
        const val DEBOUNCE_MILLIS = 400L

        const val SEARCH_LIMIT = 20

        /**
         * An ISBN only when the query is nothing but one, so a title with digits in it ("1001 Chess
         * Exercises") still goes to the title search.
         */
        fun isbn(query: String): String? {
            val trimmed = query.trim()
            if (!trimmed.all { it.isDigit() || it == '-' || it == ' ' || it == 'X' || it == 'x' }) return null
            return ResourceLinks.validIsbn(trimmed)
        }
    }
}
