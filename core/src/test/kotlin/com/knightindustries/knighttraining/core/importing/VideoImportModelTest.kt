package com.knightindustries.knighttraining.core.importing

import com.knightindustries.knighttraining.core.importing.VideoImportModel.Failure
import com.knightindustries.knighttraining.core.importing.VideoImportModel.Phase
import com.knightindustries.knighttraining.core.importing.VideoImportModel.PrimaryAction
import com.knightindustries.knighttraining.core.model.Resource
import com.knightindustries.knighttraining.core.model.ResourceKind
import com.knightindustries.knighttraining.core.net.HttpResponse
import com.knightindustries.knighttraining.core.net.LinkMetadataService
import com.knightindustries.knighttraining.core.net.PlaylistDetection
import com.knightindustries.knighttraining.core.net.StubHttp
import com.knightindustries.knighttraining.core.net.StubHttp.Companion.ok
import com.knightindustries.knighttraining.core.net.StubHttp.Companion.path
import com.knightindustries.knighttraining.core.net.StubHttp.Companion.status
import com.knightindustries.knighttraining.core.net.YouTubeService
import com.knightindustries.knighttraining.core.store.StoreTest
import com.knightindustries.knighttraining.core.store.resources
import com.knightindustries.knighttraining.core.store.saveResource
import com.knightindustries.knighttraining.core.store.saveResources
import com.knightindustries.knighttraining.core.store.setResourceProgress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Port of iOS `VideoImportModelTests`: which link becomes which screen, and what Add saves. */
class VideoImportModelTest : StoreTest() {
    private val http = StubHttp()
    private val video get() = store.resourceKind(ResourceKind.VIDEO)!!

    private fun CoroutineScope.model(apiKey: String = "test-key") =
        VideoImportModel(store, YouTubeService(apiKey, http), LinkMetadataService(http), this)

    private fun VideoImportModel.videoPreview() = (phase.value as? Phase.Video)?.preview ?: fail("Expected a video, got ${phase.value}") as Nothing

    private fun VideoImportModel.playlistPreview() = (phase.value as? Phase.Playlist)?.preview ?: fail("Expected a playlist, got ${phase.value}") as Nothing

    private suspend fun VideoImportModel.pasteAndWait(link: String) {
        paste(link)
        waitForLoad()
    }

    // MARK: - Routing

    @Test
    fun aLinkWithAVideoAndAPlaylistAsksWhichToAdd() = runTest {
        http.handler = { fail("Nothing is fetched until the user chooses"); null }
        val model = model()

        model.pasteAndWait("https://www.youtube.com/watch?v=vid1&list=PLabc")

        assertEquals(Phase.Choosing("https://www.youtube.com/watch?v=vid1&list=PLabc", "PLabc"), model.phase.value)
    }

    @Test
    fun watchLaterAndLikedListsExplainInsteadOfLoading() = runTest {
        val model = model()

        model.pasteAndWait("https://www.youtube.com/playlist?list=WL")
        assertEquals(Phase.UnreadablePlaylist(PlaylistDetection.WatchLater), model.phase.value)

        model.pasteAndWait("https://www.youtube.com/playlist?list=LLabc")
        assertEquals(Phase.UnreadablePlaylist(PlaylistDetection.LikedVideos), model.phase.value)
    }

    /** A video opened from Watch Later still carries `list=WL`; the video itself adds fine. */
    @Test
    fun aVideoInsideWatchLaterLoadsTheVideo() = runTest {
        http.handler = videosResponse("vid1", "Opposition")
        val model = model()

        model.pasteAndWait("https://www.youtube.com/watch?v=vid1&list=WL")

        assertEquals("Opposition", model.videoPreview().title)
    }

    @Test
    fun aPlaylistWithoutAnApiKeyFails() = runTest {
        val model = model(apiKey = "")

        model.pasteAndWait("https://www.youtube.com/playlist?list=PLabc")

        assertEquals(Phase.Failed(Failure.PLAYLIST_LOAD_FAILED), model.phase.value)
        assertFalse(model.supportsPlaylists)
    }

    /** Without a key a single video still previews from the page's own tags, with no duration. */
    @Test
    fun withoutAnApiKeyAVideoPreviewsFromItsPage() = runTest {
        http.handler = { url ->
            if (!url.contains("googleapis")) ok("""<meta property="og:title" content="Opposition"><meta property="og:image" content="https://i.ytimg.com/vi/vid1/hq.jpg">""") else status(404)
        }
        val model = model(apiKey = "")

        model.pasteAndWait("https://youtu.be/vid1?list=PLabc")

        val preview = model.videoPreview()
        assertEquals("Opposition", preview.title)
        assertEquals("https://i.ytimg.com/vi/vid1/hq.jpg", preview.thumbnailUrl)
        assertEquals(null, preview.durationSeconds)
        assertTrue(preview.isYouTube)
        assertEquals("https://www.youtube.com/watch?v=vid1", preview.url)
        assertFalse("No Data API request without a key", http.requests.any { it.first.contains("googleapis") })
    }

    @Test
    fun textThatIsntALinkSaysSo() = runTest {
        val model = model()

        model.pasteAndWait("king and pawn endgames")

        assertEquals(Phase.Failed(Failure.INVALID_LINK), model.phase.value)
    }

    @Test
    fun typingWaitsForAPause() = runTest {
        http.handler = videosResponse("vid1", "Opposition")
        val model = model()

        model.updateLink("https://youtu.be/vi")
        model.updateLink("https://youtu.be/vid1")
        model.waitForLoad()

        assertEquals("Only the last text is loaded", 1, http.requests.size)
        assertEquals("Opposition", model.videoPreview().title)
    }

    @Test
    fun aVideoNothingCanBeReadFromOffersRetry() = runTest {
        http.handler = { url -> if (path(url).endsWith("/videos")) ok("""{"items":[]}""") else status(404) }
        val model = model()

        model.pasteAndWait("https://www.youtube.com/watch?v=gone")

        assertEquals(Phase.Failed(Failure.VIDEO_UNAVAILABLE), model.phase.value)
    }

    // MARK: - Single video

    @Test
    fun aVideoPreviewsReadOnlyAndSavesUnderItsCanonicalLink() = runTest {
        http.handler = videosResponse("vid1", "King and Pawn Endgames", duration = "PT24M38S")
        val model = model()

        // A share link: saved as the watch URL, so the same video pasted any other way matches it.
        model.pasteAndWait("https://youtu.be/vid1")

        val preview = model.videoPreview()
        assertEquals("King and Pawn Endgames", preview.title)
        assertEquals("Chess Academy", preview.creator)
        assertEquals(24L * 60 + 38, preview.durationSeconds)
        assertTrue(model.canSave)

        assertTrue(model.save())

        val videos = store.resources(ResourceKind.VIDEO)
        assertEquals(listOf("King and Pawn Endgames"), videos.map { it.title })
        assertEquals("https://www.youtube.com/watch?v=vid1", videos.single().url)
        assertTrue("Saved as owned, as on iOS", videos.single().isOwned)
    }

    @Test
    fun aVideoAlreadyInTheLibraryCantBeAddedTwice() = runTest {
        http.handler = videosResponse("vid1", "Opposition")
        val model = model()
        model.pasteAndWait("https://www.youtube.com/watch?v=vid1")
        model.save()

        model.pasteAndWait("https://youtu.be/vid1")

        assertTrue(model.videoPreview().isAlreadyInLibrary)
        assertFalse(model.canSave)
    }

    // MARK: - Playlist

    @Test
    fun aPlaylistSelectsEveryNewVideoAndSavesTheSelectionInPlaylistOrder() = runTest {
        http.handler = playlistResponses(listOf("a", "b", "c"))
        val model = model()

        model.pasteAndWait("https://www.youtube.com/playlist?list=PLabc")

        val preview = model.playlistPreview()
        assertEquals("Endgame Fundamentals", preview.info?.title)
        assertEquals(listOf("a", "b", "c"), preview.items.map { it.videoId })
        assertEquals("Three ten-minute videos", 3L * 600, preview.totalDurationSeconds)
        assertEquals(setOf("a", "b", "c"), model.selectedVideoIds.value)

        model.toggle("b")
        assertTrue(model.save())

        assertEquals(setOf("Video a", "Video c"), store.resources(ResourceKind.VIDEO).map { it.title }.toSet())
    }

    @Test
    fun aPlaylistLeavesVideosAlreadyInTheLibraryUnselected() = runTest {
        store.saveResource(Resource(kind = video, title = "Video b", url = "https://youtu.be/b", isOwned = true))
        http.handler = playlistResponses(listOf("a", "b"))
        val model = model()

        model.pasteAndWait("https://www.youtube.com/playlist?list=PLabc")

        assertEquals(setOf("b"), model.playlistPreview().alreadyInLibrary)
        assertEquals(setOf("a"), model.selectedVideoIds.value)

        model.toggleAll()
        assertTrue("Deselect All clears the selection", model.selectedVideoIds.value.isEmpty())
        assertFalse(model.canSave)
        model.toggleAll()
        assertEquals("Select All never selects what's already in the library", setOf("a"), model.selectedVideoIds.value)
    }

    @Test
    fun choosingThePlaylistLoadsIt() = runTest {
        http.handler = playlistResponses(listOf("a"))
        val model = model()
        model.pasteAndWait("https://www.youtube.com/watch?v=a&list=PLabc")

        model.choosePlaylist()
        model.waitForLoad()

        model.playlistPreview()
    }

    // MARK: - Duplicate detection

    @Test
    fun theSameYouTubeVideoHasOneIdentityWhateverTheLinkForm() {
        val forms = listOf(
            "https://www.youtube.com/watch?v=vid1",
            "https://youtu.be/vid1?si=tracking",
            "https://m.youtube.com/watch?v=vid1&list=PLabc&index=3",
            "https://www.youtube.com/shorts/vid1",
            "https://www.youtube.com/embed/vid1?start=30",
            "https://www.youtube.com/watch?feature=share&v=vid1",
        )
        assertEquals(setOf("youtube:vid1"), forms.map(ImportLinks::videoIdentity).toSet())
    }

    @Test
    fun otherLinksMatchWithoutTrackingParametersWwwOrATrailingSlash() {
        val same = listOf(
            "https://vimeo.com/123",
            "https://www.vimeo.com/123/",
            "https://vimeo.com/123?utm_source=newsletter&fbclid=abc",
            "https://vimeo.com/123#t=30",
        )
        assertEquals(1, same.map(ImportLinks::videoIdentity).toSet().size)
        assertTrue(ImportLinks.videoIdentity("https://vimeo.com/123") != ImportLinks.videoIdentity("https://vimeo.com/456"))
    }

    @Test
    fun aVideoAlreadyInTheLibraryOffersToOpenThatCopy() = runTest {
        val existing = Resource(kind = video, title = "My notes on opposition", url = "https://youtu.be/vid1", isOwned = true)
        store.saveResource(existing)
        http.handler = videosResponse("vid1", "Opposition")
        val model = model()

        model.pasteAndWait("https://www.youtube.com/shorts/vid1")

        val action = model.primaryAction as? PrimaryAction.ViewInLibrary ?: fail("Expected View in Library, got ${model.primaryAction}") as Nothing
        assertEquals(existing.id, action.resource.id)
        assertFalse(model.canSave)
    }

    @Test
    fun aNewVideoOffersAdd() = runTest {
        http.handler = videosResponse("vid1", "Opposition")
        val model = model()

        model.pasteAndWait("https://www.youtube.com/watch?v=vid1")

        assertEquals(PrimaryAction.Add, model.primaryAction)
    }

    @Test
    fun aPlaylistAlreadyInTheLibraryHasNothingToImport() = runTest {
        store.saveResources(listOf("a", "b").map { Resource(kind = video, title = "Video $it", url = "https://www.youtube.com/watch?v=$it", isOwned = true) })
        http.handler = playlistResponses(listOf("a", "b"))
        val model = model()

        model.pasteAndWait("https://www.youtube.com/playlist?list=PLabc")

        assertTrue(model.playlistPreview().isEntirelyInLibrary)
        assertEquals(PrimaryAction.Done, model.primaryAction)
        assertTrue(model.selectedVideoIds.value.isEmpty())
    }

    @Test
    fun aMixedPlaylistCountsOnlyNewVideosAndKeepsEveryRowInOrder() = runTest {
        store.saveResource(Resource(kind = video, title = "Video b", url = "https://youtu.be/b", isOwned = true))
        http.handler = playlistResponses(listOf("a", "b", "c"))
        val model = model()

        model.pasteAndWait("https://www.youtube.com/playlist?list=PLabc")

        assertEquals("Existing videos stay in their place", listOf("a", "b", "c"), model.playlistPreview().items.map { it.videoId })
        assertEquals(PrimaryAction.ImportSelected(2), model.primaryAction)

        model.toggle("b")
        assertEquals("A video in the library can't be selected", setOf("a", "c"), model.selectedVideoIds.value)
    }

    @Test
    fun aVideoListedTwiceInAPlaylistShowsOnceAndIsCounted() = runTest {
        http.handler = playlistResponses(listOf("a", "b", "a"))
        val model = model()

        model.pasteAndWait("https://www.youtube.com/playlist?list=PLabc")

        val preview = model.playlistPreview()
        assertEquals(listOf("a", "b"), preview.items.map { it.videoId })
        assertEquals(1, preview.repeatedCount)
    }

    /** Added from elsewhere while the preview was open: saving skips it and leaves the existing copy alone. */
    @Test
    fun savingRechecksTheLibraryAndNeverTouchesTheExistingCopy() = runTest {
        http.handler = videosResponse("vid1", "Opposition")
        val model = model()
        model.pasteAndWait("https://www.youtube.com/watch?v=vid1")
        assertEquals(PrimaryAction.Add, model.primaryAction)

        val addedMeanwhile = Resource(kind = video, title = "Opposition (mine)", url = "https://youtu.be/vid1", isOwned = true, notes = "Watch twice")
        store.saveResource(addedMeanwhile)
        store.setResourceProgress(addedMeanwhile.id, 40)

        val saved = model.save()
        model.waitForLoad()

        assertFalse(saved)
        val videos = store.resources(ResourceKind.VIDEO)
        assertEquals(1, videos.size)
        assertEquals("Opposition (mine)", videos.single().title)
        assertEquals(40, videos.single().progressPercentage)
        assertEquals("Watch twice", videos.single().notes)
        assertEquals(addedMeanwhile.id, model.videoPreview().existingResource?.id)
    }

    @Test
    fun reimportingAPlaylistCreatesNoDuplicates() = runTest {
        http.handler = playlistResponses(listOf("a", "b"))
        val first = model()
        first.pasteAndWait("https://www.youtube.com/playlist?list=PLabc")
        first.save()

        val second = model()
        second.pasteAndWait("https://www.youtube.com/playlist?list=PLabc")
        val saved = second.save()

        assertFalse(saved)
        assertEquals(2, store.resources(ResourceKind.VIDEO).size)
    }

    // MARK: - Plumbing

    private fun videoJson(id: String, title: String, duration: String) =
        """{"id":"$id","snippet":{"title":"$title","channelTitle":"Chess Academy","thumbnails":{"high":{"url":"https://i.ytimg.com/vi/$id/hqdefault.jpg"}}},"contentDetails":{"duration":"$duration"}}"""

    private fun videosResponse(id: String, title: String, duration: String = "PT10M"): (String) -> HttpResponse = { url ->
        if (path(url).endsWith("/videos")) ok("""{"items":[${videoJson(id, title, duration)}]}""") else status(404)
    }

    private fun playlistResponses(videoIds: List<String>): (String) -> HttpResponse = { url ->
        val path = path(url)
        when {
            path.endsWith("/playlistItems") -> ok(
                """{"items":[${videoIds.joinToString(",") { id ->
                    """{"snippet":{"title":"Video $id","videoOwnerChannelTitle":"Chess Academy","resourceId":{"videoId":"$id"}},"status":{"privacyStatus":"public"}}"""
                }}]}""",
            )
            path.endsWith("/playlists") -> ok("""{"items":[{"snippet":{"title":"Endgame Fundamentals","channelTitle":"Chess Academy"}}]}""")
            path.endsWith("/videos") -> ok("""{"items":[${videoIds.distinct().joinToString(",") { videoJson(it, "Video $it", "PT10M") }}]}""")
            else -> status(404)
        }
    }
}
