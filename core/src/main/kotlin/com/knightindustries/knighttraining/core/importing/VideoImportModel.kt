package com.knightindustries.knighttraining.core.importing

import com.knightindustries.knighttraining.core.analytics.AnalyticsEvent
import com.knightindustries.knighttraining.core.model.Resource
import com.knightindustries.knighttraining.core.model.ResourceKind
import com.knightindustries.knighttraining.core.net.LinkMetadataService
import com.knightindustries.knighttraining.core.net.PlaylistDetection
import com.knightindustries.knighttraining.core.net.YouTube
import com.knightindustries.knighttraining.core.net.YouTubeFetchError
import com.knightindustries.knighttraining.core.net.YouTubePlaylistInfo
import com.knightindustries.knighttraining.core.net.YouTubePlaylistItem
import com.knightindustries.knighttraining.core.net.YouTubeResult
import com.knightindustries.knighttraining.core.net.YouTubeService
import com.knightindustries.knighttraining.core.store.TrainingStore
import com.knightindustries.knighttraining.core.store.resources
import com.knightindustries.knighttraining.core.store.saveResources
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
 * Add Video's state (iOS `VideoImportModel`): one link in, then a read-only preview of what it
 * points at (a video, or a playlist's videos to pick from), then save. Nothing is typed by hand;
 * a link nothing can be read from gets an explanation and Retry instead of empty fields.
 *
 * Without a YouTube API key ([YouTubeService.isConfigured] false) single videos still preview from
 * the page's own tags (no duration), and playlist links fail, as on iOS.
 */
class VideoImportModel(
    private val store: TrainingStore,
    private val youTube: YouTubeService,
    private val linkMetadata: LinkMetadataService,
    private val scope: CoroutineScope,
    private val track: (String) -> Unit = {},
) {
    sealed interface Phase {
        /** No link yet: the hero and the "what can I paste" rows. */
        data object Empty : Phase
        data object Loading : Phase
        data class Video(val preview: VideoPreview) : Phase

        /** The link names both a video and a playlist (`watch?v=…&list=…`): ask which. */
        data class Choosing(val videoUrl: String, val playlistId: String) : Phase
        data class Playlist(val preview: PlaylistPreview) : Phase

        /** Watch Later or Liked: YouTube lets no app read them. */
        data class UnreadablePlaylist(val detection: PlaylistDetection) : Phase
        data class Failed(val failure: Failure) : Phase
    }

    enum class Failure {
        /** Not a link at all, once typing has paused. */
        INVALID_LINK,

        /** A video link nothing could be read from. */
        VIDEO_UNAVAILABLE,
        PLAYLIST_NOT_FOUND_OR_PRIVATE,
        PLAYLIST_LOAD_FAILED,
    }

    data class VideoPreview(
        val url: String,
        val title: String,
        val creator: String?,
        val thumbnailUrl: String?,
        val durationSeconds: Long?,
        val description: String?,
        val isYouTube: Boolean,
        /** The library's own copy of this video, when it has one: opened, never re-added. */
        val existingResource: Resource?,
    ) {
        val isAlreadyInLibrary: Boolean get() = existingResource != null
    }

    data class PlaylistPreview(
        val playlistId: String,
        val info: YouTubePlaylistInfo?,
        /** In the playlist's own order, each video once. */
        val items: List<YouTubePlaylistItem>,
        val durations: Map<String, Long>,
        /** Video IDs already in the library: shown in place, never selectable. */
        val alreadyInLibrary: Set<String>,
        val isTruncated: Boolean,
        val unavailableCount: Int,
        /** Videos the playlist lists more than once, shown once. */
        val repeatedCount: Int,
    ) {
        val importableItems: List<YouTubePlaylistItem> get() = items.filter { it.videoId !in alreadyInLibrary }
        val isEntirelyInLibrary: Boolean get() = items.isNotEmpty() && importableItems.isEmpty()
        val totalDurationSeconds: Long? get() = items.mapNotNull { durations[it.videoId] }.takeIf { it.isNotEmpty() }?.sum()
    }

    /** What the pinned button does in the current phase. */
    sealed interface PrimaryAction {
        data object Add : PrimaryAction
        data class ViewInLibrary(val resource: Resource) : PrimaryAction
        data class ImportSelected(val count: Int) : PrimaryAction

        /** A playlist whose every video is already in the library: nothing left to do. */
        data object Done : PrimaryAction
    }

    private val _phase = MutableStateFlow<Phase>(Phase.Empty)
    val phase: StateFlow<Phase> = _phase.asStateFlow()

    private val _selectedVideoIds = MutableStateFlow<Set<String>>(emptySet())
    val selectedVideoIds: StateFlow<Set<String>> = _selectedVideoIds.asStateFlow()

    private val _isSaving = MutableStateFlow(false)
    val isSaving: StateFlow<Boolean> = _isSaving.asStateFlow()

    var linkText: String = ""
        private set

    private var loadJob: Job? = null

    /** Whether the playlist row is worth showing: import needs the API key. */
    val supportsPlaylists: Boolean get() = youTube.isConfigured

    val primaryAction: PrimaryAction
        get() = when (val phase = _phase.value) {
            is Phase.Video -> phase.preview.existingResource?.let { PrimaryAction.ViewInLibrary(it) } ?: PrimaryAction.Add
            is Phase.Playlist -> if (phase.preview.isEntirelyInLibrary) PrimaryAction.Done else PrimaryAction.ImportSelected(_selectedVideoIds.value.size)
            else -> PrimaryAction.Add
        }

    val canSave: Boolean
        get() = !_isSaving.value && when (val phase = _phase.value) {
            is Phase.Video -> !phase.preview.isAlreadyInLibrary
            is Phase.Playlist -> _selectedVideoIds.value.isNotEmpty()
            else -> false
        }

    // MARK: - Loading

    /** Typing: loads once it pauses. */
    fun updateLink(text: String) {
        if (text == linkText) return
        linkText = text
        load(immediately = false)
    }

    /** A paste fills the field and loads straight away. */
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

    /** Waits for the load in flight, if any (tests). */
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
        if (!immediately) delay(TYPING_PAUSE_MILLIS)
        val url = ImportLinks.normalizedUrl(trimmed)
        if (url == null) {
            _phase.value = Phase.Failed(Failure.INVALID_LINK)
            return
        }
        val videoId = YouTube.videoId(url)
        val detection = YouTube.detectPlaylist(url)
        when {
            detection is PlaylistDetection.Importable && youTube.isConfigured ->
                if (videoId != null) _phase.value = Phase.Choosing(url, detection.id) else loadPlaylist(detection.id)
            // A playlist page with no API key to read it with.
            detection is PlaylistDetection.Importable && videoId == null -> _phase.value = Phase.Failed(Failure.PLAYLIST_LOAD_FAILED)
            detection == PlaylistDetection.WatchLater && videoId == null -> _phase.value = Phase.UnreadablePlaylist(detection)
            detection == PlaylistDetection.LikedVideos && videoId == null -> _phase.value = Phase.UnreadablePlaylist(detection)
            // A plain video, a Mix, or a video inside Watch Later/Liked: the video itself adds fine.
            else -> loadVideo(url)
        }
    }

    fun chooseVideo() {
        val choosing = _phase.value as? Phase.Choosing ?: return
        loadJob?.cancel()
        loadJob = scope.launch { loadVideo(choosing.videoUrl) }
    }

    fun choosePlaylist() {
        val choosing = _phase.value as? Phase.Choosing ?: return
        loadJob?.cancel()
        loadJob = scope.launch { loadPlaylist(choosing.playlistId) }
    }

    private suspend fun loadVideo(url: String) {
        _phase.value = Phase.Loading
        val videoId = YouTube.videoId(url)
        // The canonical watch URL, so the same video pasted as youtu.be, Shorts or a watch link
        // with a playlist attached is saved as, and matched against, the same resource.
        val canonical = videoId?.let(YouTube::watchUrl) ?: url
        val details = videoId?.let { youTube.fetchVideoDetails(listOf(it))[it] }
        val preview = if (details != null) {
            VideoPreview(canonical, details.title, details.channelTitle, details.thumbnailUrl, details.durationSeconds, null, videoId != null, null)
        } else {
            // Not YouTube, or the API didn't answer: the page's own tags, without a duration.
            linkMetadata.fetch(url)?.takeIf { !it.title.isNullOrEmpty() }?.let {
                VideoPreview(canonical, it.title!!, it.author, it.imageUrl, null, it.description, videoId != null, null)
            }
        }
        // A failed library read matches nothing: never call a video "already added" on a guess.
        val existing = existingVideosOrNull().orEmpty()
        currentCoroutineContext().ensureActive()
        _phase.value = if (preview == null) {
            Phase.Failed(Failure.VIDEO_UNAVAILABLE)
        } else {
            Phase.Video(preview.copy(existingResource = existing[ImportLinks.videoIdentity(canonical)]))
        }
    }

    private suspend fun loadPlaylist(playlistId: String) {
        _phase.value = Phase.Loading
        val info = youTube.fetchPlaylistInfo(playlistId)
        when (val result = youTube.fetchItems(playlistId)) {
            is YouTubeResult.Failure -> {
                currentCoroutineContext().ensureActive()
                _phase.value = Phase.Failed(
                    if (result.error == YouTubeFetchError.NOT_FOUND_OR_PRIVATE) Failure.PLAYLIST_NOT_FOUND_OR_PRIVATE else Failure.PLAYLIST_LOAD_FAILED,
                )
            }
            is YouTubeResult.Success -> {
                // A playlist can list the same video twice: keep its first place, count the rest.
                val items = result.value.items.distinctBy { it.videoId }
                val durations = youTube.fetchVideoDetails(items.map { it.videoId }).mapNotNull { (id, details) -> details.durationSeconds?.let { id to it } }.toMap()
                val existing = existingVideosOrNull().orEmpty()
                currentCoroutineContext().ensureActive()
                val preview = PlaylistPreview(
                    playlistId = playlistId,
                    info = info,
                    items = items,
                    durations = durations,
                    alreadyInLibrary = items.map { it.videoId }.filter { existing.containsKey(ImportLinks.youTubeIdentity(it)) }.toSet(),
                    isTruncated = result.value.isTruncated,
                    unavailableCount = result.value.unavailableCount,
                    repeatedCount = result.value.items.size - items.size,
                )
                // Everything new starts selected: the common case is "import the playlist".
                _selectedVideoIds.value = preview.importableItems.map { it.videoId }.toSet()
                _phase.value = Phase.Playlist(preview)
            }
        }
    }

    /** Every video in the library, by identity; the oldest copy wins. Throws rather than guessing. */
    private suspend fun existingVideos(): Map<String, Resource> {
        val byIdentity = mutableMapOf<String, Resource>()
        store.resources(ResourceKind.VIDEO).sortedBy { it.createdAt }.forEach { video ->
            val url = video.url ?: return@forEach
            byIdentity.putIfAbsent(ImportLinks.videoIdentity(url), video)
        }
        return byIdentity
    }

    private suspend fun existingVideosOrNull(): Map<String, Resource>? = try {
        existingVideos()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        null
    }

    // MARK: - Selection

    fun toggle(videoId: String) {
        val preview = (_phase.value as? Phase.Playlist)?.preview ?: return
        if (videoId in preview.alreadyInLibrary) return
        _selectedVideoIds.value = _selectedVideoIds.value.let { if (videoId in it) it - videoId else it + videoId }
    }

    /** Select / deselect all applies to new videos only. */
    fun toggleAll() {
        val preview = (_phase.value as? Phase.Playlist)?.preview ?: return
        val importable = preview.importableItems.map { it.videoId }.toSet()
        _selectedVideoIds.value = if (_selectedVideoIds.value == importable) emptySet() else importable
    }

    // MARK: - Saving

    /**
     * Saves what the preview shows; true when something was saved, so the screen can close. The
     * library is read again first and anything now in it is skipped, never touched. If everything
     * was added meanwhile, the preview reloads instead; if the library can't be read, nothing is
     * saved: a duplicate is worse than a retry.
     */
    suspend fun save(): Boolean {
        val kind = store.resourceKind(ResourceKind.VIDEO) ?: return false
        val now = store.now()
        fun resource(title: String, author: String?, url: String, imageUrl: String?, description: String?) = Resource(
            kind = kind, title = title, author = author, url = url, imageUrl = imageUrl, description = description,
            isOwned = true, createdAt = now, updatedAt = now, lastAccessedAt = null,
        )
        val candidates = when (val phase = _phase.value) {
            is Phase.Video -> if (phase.preview.isAlreadyInLibrary) return false else phase.preview.let {
                listOf(resource(it.title, it.creator, it.url, it.thumbnailUrl, it.description))
            }
            // The playlist's order, not the selection's.
            is Phase.Playlist -> phase.preview.items.filter { it.videoId in _selectedVideoIds.value }
                .map { resource(it.title, it.channelTitle, it.watchUrl, it.thumbnailUrl, null) }
            else -> return false
        }
        if (candidates.isEmpty()) return false

        _isSaving.value = true
        try {
            val existing = existingVideosOrNull() ?: return false
            val resources = candidates.filter { candidate -> candidate.url?.let { ImportLinks.videoIdentity(it) !in existing } ?: true }
            if (resources.isEmpty()) {
                // Everything was added elsewhere in the meantime: show that instead of closing.
                retry()
                return false
            }
            store.saveResources(resources)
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

    companion object {
        /** Long enough that typing a link by hand doesn't fetch every prefix of it. */
        const val TYPING_PAUSE_MILLIS = 600L
    }
}
