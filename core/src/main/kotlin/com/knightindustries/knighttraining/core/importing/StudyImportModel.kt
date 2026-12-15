package com.knightindustries.knighttraining.core.importing

import com.knightindustries.knighttraining.core.analytics.AnalyticsEvent
import com.knightindustries.knighttraining.core.model.Resource
import com.knightindustries.knighttraining.core.model.ResourceKind
import com.knightindustries.knighttraining.core.net.LinkMetadataService
import com.knightindustries.knighttraining.core.store.TrainingStore
import com.knightindustries.knighttraining.core.store.resources
import com.knightindustries.knighttraining.core.store.saveResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Add Study's state (iOS `StudyImportModel`): a Lichess study link in, a read-only preview out,
 * then one tap to add. The user's own studies arrive by themselves (the account sync), so this is
 * mostly for someone else's study, and it asks for nothing but the link.
 */
class StudyImportModel(
    private val store: TrainingStore,
    private val linkMetadata: LinkMetadataService,
    private val scope: CoroutineScope,
    private val track: (String) -> Unit = {},
) {
    sealed interface Phase {
        data object Empty : Phase
        data object Loading : Phase
        data class Preview(val preview: StudyPreview) : Phase
        data class Failed(val failure: Failure) : Phase
    }

    enum class Failure {
        /** Not a link at all. */
        INVALID_LINK,

        /** A link, but not to a Lichess study. */
        NOT_A_STUDY,

        /** A study link whose page couldn't be read (private, deleted, or offline). */
        UNAVAILABLE,
    }

    data class StudyPreview(
        /** The study's own page, whatever chapter the pasted link opened. */
        val url: String,
        val studyId: String,
        val title: String,
        /** Lichess serves the first chapter's position as the page image. */
        val imageUrl: String?,
        val description: String?,
        val existingResource: Resource?,
    ) {
        val isAlreadyInLibrary: Boolean get() = existingResource != null
    }

    sealed interface PrimaryAction {
        data object Add : PrimaryAction
        data class ViewInLibrary(val resource: Resource) : PrimaryAction
    }

    private val _phase = MutableStateFlow<Phase>(Phase.Empty)
    val phase: StateFlow<Phase> = _phase.asStateFlow()

    private val _isSaving = MutableStateFlow(false)
    val isSaving: StateFlow<Boolean> = _isSaving.asStateFlow()

    var linkText: String = ""
        private set

    private var loadJob: Job? = null

    val primaryAction: PrimaryAction
        get() = ((_phase.value as? Phase.Preview)?.preview?.existingResource)?.let { PrimaryAction.ViewInLibrary(it) } ?: PrimaryAction.Add

    val canSave: Boolean
        get() = !_isSaving.value && (_phase.value as? Phase.Preview)?.preview?.isAlreadyInLibrary == false

    fun updateLink(text: String) {
        if (text == linkText) return
        linkText = text
        load(immediately = false)
    }

    fun paste(text: String) {
        linkText = text.trim()
        load(immediately = true)
    }

    fun clear() {
        loadJob?.cancel()
        linkText = ""
        _phase.value = Phase.Empty
    }

    fun retry() = load(immediately = true)

    suspend fun waitForLoad() {
        loadJob?.join()
    }

    private fun load(immediately: Boolean) {
        loadJob?.cancel()
        loadJob = scope.launch { load(linkText, immediately) }
    }

    private suspend fun load(text: String, immediately: Boolean) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) {
            _phase.value = Phase.Empty
            return
        }
        if (!immediately) delay(VideoImportModel.TYPING_PAUSE_MILLIS)
        val url = ImportLinks.normalizedUrl(trimmed)
        if (url == null) {
            _phase.value = Phase.Failed(Failure.INVALID_LINK)
            return
        }
        val studyId = ImportLinks.studyId(url)
        if (studyId == null) {
            _phase.value = Phase.Failed(Failure.NOT_A_STUDY)
            return
        }
        val studyUrl = ImportLinks.studyUrl(studyId)

        _phase.value = Phase.Loading
        val metadata = linkMetadata.fetch(studyUrl)
        val existing = existingStudiesOrNull().orEmpty()
        currentCoroutineContext().ensureActive()
        val title = metadata?.title?.let(ImportLinks::cleanedStudyTitle)
        _phase.value = if (title.isNullOrEmpty()) {
            Phase.Failed(Failure.UNAVAILABLE)
        } else {
            Phase.Preview(StudyPreview(studyUrl, studyId, title, metadata?.imageUrl, metadata?.description, existing[studyId]))
        }
    }

    /** Every study in the library, by study ID; the oldest copy wins. Throws rather than guessing. */
    private suspend fun existingStudies(): Map<String, Resource> {
        val byId = mutableMapOf<String, Resource>()
        store.resources(ResourceKind.LICHESS_STUDY).sortedBy { it.createdAt }.forEach { study ->
            study.url?.let(ImportLinks::studyId)?.let { byId.putIfAbsent(it, study) }
        }
        return byId
    }

    private suspend fun existingStudiesOrNull(): Map<String, Resource>? = try {
        existingStudies()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        null
    }

    /**
     * Adds the previewed study. The library is read again first, so a study that arrived in the
     * meantime (the account sync, say) is shown as already added instead of saved twice.
     */
    suspend fun save(): Boolean {
        val preview = (_phase.value as? Phase.Preview)?.preview?.takeIf { !it.isAlreadyInLibrary } ?: return false
        val kind = store.resourceKind(ResourceKind.LICHESS_STUDY) ?: return false
        _isSaving.value = true
        try {
            val existing = existingStudiesOrNull() ?: return false
            if (preview.studyId in existing) {
                retry()
                return false
            }
            val now = store.now()
            store.saveResource(
                Resource(
                    kind = kind, title = preview.title, url = preview.url, imageUrl = preview.imageUrl, description = preview.description,
                    isOwned = true, createdAt = now, updatedAt = now, lastAccessedAt = null,
                ),
            )
            track(AnalyticsEvent.RESOURCE_CREATED)
            return true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            return false
        } finally {
            _isSaving.value = false
        }
    }
}
