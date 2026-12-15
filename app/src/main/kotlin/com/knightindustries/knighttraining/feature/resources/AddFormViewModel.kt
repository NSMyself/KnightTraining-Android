package com.knightindustries.knighttraining.feature.resources

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.knightindustries.knighttraining.AppContainer
import com.knightindustries.knighttraining.core.analytics.AnalyticsEvent
import com.knightindustries.knighttraining.core.importing.BookPick
import com.knightindustries.knighttraining.core.importing.BookSearchModel
import com.knightindustries.knighttraining.core.model.CatalogCourse
import com.knightindustries.knighttraining.core.model.Resource
import com.knightindustries.knighttraining.core.net.BookLookup
import com.knightindustries.knighttraining.core.store.addCatalogCourse
import com.knightindustries.knighttraining.core.store.catalogCourses
import com.knightindustries.knighttraining.core.store.deleteResource
import com.knightindustries.knighttraining.core.store.importedCatalogCourseIds
import com.knightindustries.knighttraining.core.store.saveResource
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.util.UUID

/**
 * Add Book, Add Course and Add Article (iOS `AddResourceSheet`'s forms): typed details, a link
 * whose page fills in what's still empty, Find a book (books) and the catalog (courses). Nothing
 * here ever blocks adding by hand: a failed lookup leaves the fields as they are.
 */
class AddFormViewModel(private val container: AppContainer, val kindCode: String) : ViewModel() {
    var url by mutableStateOf("")
        private set
    var title by mutableStateOf("")
    var author by mutableStateOf("")
    var imageUrl by mutableStateOf<String?>(null)
        private set
    var isFetching by mutableStateOf(false)
        private set
    var isSaving by mutableStateOf(false)
        private set

    private var description: String? = null
    private var publisher: String? = null
    private var publicationDate: Instant? = null
    private var lastFetched: String? = null

    /** What a link fetch wrote into Title/Author, so a changed link can clear it again without touching what the user typed. */
    private var autoFilledTitle: String? = null
    private var autoFilledAuthor: String? = null

    /** A picked photo is a deliberate choice: no fetch or pick that completes afterward replaces it. */
    private var hasManualCover = false

    val canSave: Boolean get() = title.isNotBlank()

    /** A changed or cleared link drops what was filled in for the previous one, except what the user chose or typed. */
    fun updateUrl(value: String) {
        if (value == url) return
        url = value
        description = null
        publisher = null
        publicationDate = null
        lastFetched = null
        if (!hasManualCover) imageUrl = null
        if (autoFilledTitle != null && title == autoFilledTitle) title = ""
        if (autoFilledAuthor != null && author == autoFilledAuthor) author = ""
        autoFilledTitle = null
        autoFilledAuthor = null
    }

    fun paste(text: String) {
        updateUrl(text)
        fetchIfNeeded()
    }

    /** Reads the link's page (and, when it names an ISBN, the book's record) once it's finished: Done, focus loss, or Paste. */
    fun fetchIfNeeded() {
        val link = normalizedUrl(url) ?: return
        if (link == lastFetched) return
        lastFetched = link
        isFetching = true
        viewModelScope.launch {
            val page = container.linkMetadata.fetch(link)
            // The ISBN only feeds this lookup; it's never stored.
            val book: BookLookup? = page?.isbn?.let { container.bookLookup.lookup(it) }
            isFetching = false
            // The link changed while this was in flight: what came back describes another page.
            if (lastFetched != link || (page == null && book == null)) return@launch
            if (title.isBlank()) (book?.title ?: page?.title)?.let { title = it; autoFilledTitle = it }
            if (author.isBlank()) {
                (book?.authors?.joinToString(", ")?.ifEmpty { null } ?: page?.author)?.let { author = it; autoFilledAuthor = it }
            }
            // The book's record is more authoritative than the page wherever both have a value.
            description = book?.description ?: page?.description
            if (!hasManualCover) imageUrl = book?.imageUrl ?: page?.imageUrl
            publisher = book?.publisher ?: page?.publisher
            publicationDate = book?.publishedDate ?: page?.publishedDate
        }
    }

    fun setCover(newUrl: String?) {
        imageUrl = newUrl
        hasManualCover = true
    }

    // MARK: - Find a book

    /** A fresh search each time Find a book opens. */
    var bookSearch by mutableStateOf<BookSearchModel?>(null)
        private set

    fun openBookSearch() {
        bookSearch = BookSearchModel(container.bookLookup, viewModelScope)
    }

    fun closeBookSearch() {
        bookSearch = null
    }

    /** A pick replaces title and author (the user chose this book over what they typed) but never a cover they picked. */
    fun applyBookPick(pick: BookPick) {
        title = pick.title
        author = pick.author.orEmpty()
        if (!hasManualCover) imageUrl = pick.imageUrl
        description = pick.description
        publisher = pick.publisher
        publicationDate = pick.publishedDate
        bookSearch = null
    }

    // MARK: - Save

    fun save(onSaved: () -> Unit) {
        if (!canSave || isSaving) return
        isSaving = true
        viewModelScope.launch {
            val now = Instant.now()
            try {
                container.store.saveResource(
                    Resource(
                        kind = container.store.resourceKind(kindCode)!!,
                        title = title.trim(),
                        author = author.trim().ifEmpty { null },
                        url = normalizedUrl(url),
                        imageUrl = imageUrl,
                        description = description,
                        isOwned = true,
                        publisher = publisher,
                        publicationDate = publicationDate,
                        createdAt = now,
                        updatedAt = now,
                        lastAccessedAt = null,
                    ),
                )
                container.track(AnalyticsEvent.RESOURCE_CREATED)
                onSaved()
            } finally {
                isSaving = false
            }
        }
    }

    // MARK: - Browse courses

    /** The catalog minus what was already in the library when it opened; `null` until first read. */
    var courses by mutableStateOf<List<CatalogCourse>?>(null)
        private set
    var isCatalogSyncing by mutableStateOf(false)
        private set
    var isTogglingCourse by mutableStateOf(false)
        private set

    /** This visit's adds, by course, so a second tap deletes exactly the resource the first created. */
    val addedByCourseId = mutableStateMapOf<UUID, Resource>()

    val catalogProvider: StateFlow<String> = container.preferences.catalogProvider
        .map { it ?: CatalogCourse.CHESSMOOD }
        .stateIn(viewModelScope, SharingStarted.Eagerly, CatalogCourse.CHESSMOOD)

    fun pickProvider(platform: String) {
        viewModelScope.launch { container.preferences.setCatalogProvider(platform) }
    }

    /** What's cached shows at once; a sync then checks for updates ("Checking for updates…"). */
    fun loadCatalog() {
        viewModelScope.launch {
            courses = available()
            isCatalogSyncing = true
            try {
                if (container.catalogSync.syncIfNeeded()) courses = available()
            } finally {
                isCatalogSyncing = false
            }
        }
    }

    private suspend fun available(): List<CatalogCourse> {
        val imported = container.store.importedCatalogCourseIds()
        // This visit's own adds stay listed, marked added, so they can be undone.
        return container.store.catalogCourses().filter { it.id !in imported || it.id in addedByCourseId }
    }

    /** Adds the course, or, when this visit added it, deletes that resource again. */
    fun toggleCourse(course: CatalogCourse) {
        if (isTogglingCourse) return
        isTogglingCourse = true
        viewModelScope.launch {
            try {
                val added = addedByCourseId[course.id]
                if (added != null) {
                    container.store.deleteResource(added.id)
                    addedByCourseId.remove(course.id)
                } else {
                    addedByCourseId[course.id] = container.store.addCatalogCourse(course)
                    container.track(AnalyticsEvent.RESOURCE_CREATED)
                }
            } finally {
                isTogglingCourse = false
            }
        }
    }

    companion object {
        /** A missing scheme is taken as https; empty is no link. */
        fun normalizedUrl(text: String): String? {
            val trimmed = text.trim()
            if (trimmed.isEmpty()) return null
            return if ("://" in trimmed) trimmed else "https://$trimmed"
        }
    }
}
