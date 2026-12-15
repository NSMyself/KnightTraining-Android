package com.knightindustries.knighttraining.core.importing

import com.knightindustries.knighttraining.core.importing.StudyImportModel.Failure
import com.knightindustries.knighttraining.core.importing.StudyImportModel.Phase
import com.knightindustries.knighttraining.core.importing.StudyImportModel.PrimaryAction
import com.knightindustries.knighttraining.core.model.Resource
import com.knightindustries.knighttraining.core.model.ResourceKind
import com.knightindustries.knighttraining.core.net.HttpResponse
import com.knightindustries.knighttraining.core.net.LinkMetadataService
import com.knightindustries.knighttraining.core.net.StubHttp
import com.knightindustries.knighttraining.core.net.StubHttp.Companion.ok
import com.knightindustries.knighttraining.core.net.StubHttp.Companion.path
import com.knightindustries.knighttraining.core.net.StubHttp.Companion.status
import com.knightindustries.knighttraining.core.store.StoreTest
import com.knightindustries.knighttraining.core.store.resources
import com.knightindustries.knighttraining.core.store.saveResource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Port of iOS `StudyImportModelTests`: which links are studies, the preview, and never adding twice. */
class StudyImportModelTest : StoreTest() {
    private val http = StubHttp()
    private val studyKind get() = store.resourceKind(ResourceKind.LICHESS_STUDY)!!

    private fun CoroutineScope.model() = StudyImportModel(store, LinkMetadataService(http), this)

    private suspend fun StudyImportModel.pasteAndWait(link: String) {
        paste(link)
        waitForLoad()
    }

    private fun StudyImportModel.preview() = (phase.value as? Phase.Preview)?.preview ?: fail("Expected a preview, got ${phase.value}") as Nothing

    // MARK: - Parsing

    @Test
    fun studyIdComesFromTheStudyOrAnyOfItsChapters() {
        listOf(
            "https://lichess.org/study/AbCd1234",
            "https://lichess.org/study/AbCd1234/XyZw9876",
            "https://lichess.org/study/AbCd1234/XyZw9876#12",
            "https://www.lichess.org/study/AbCd1234",
        ).forEach { assertEquals(it, "AbCd1234", ImportLinks.studyId(it)) }
    }

    @Test
    fun otherPagesAreNotStudies() {
        listOf(
            "https://lichess.org/AbCd1234",
            "https://lichess.org/study",
            "https://lichess.org/study/by/someone",
            "https://lichess.org.evil.com/study/AbCd1234",
            "https://www.chess.com/study/AbCd1234",
        ).forEach { assertNull(it, ImportLinks.studyId(it)) }
    }

    @Test
    fun lichessSuffixIsTrimmedFromTheTitle() {
        assertEquals("Najdorf Repertoire", ImportLinks.cleanedStudyTitle("Najdorf Repertoire • lichess.org"))
        assertEquals("Najdorf Repertoire", ImportLinks.cleanedStudyTitle("Najdorf Repertoire"))
    }

    // MARK: - Loading

    @Test
    fun aStudyLinkPreviewsTheStudyAndSavesItsOwnPage() = runTest {
        http.handler = studyPage("Najdorf Repertoire • lichess.org")
        val model = model()

        model.pasteAndWait("lichess.org/study/AbCd1234/XyZw9876")

        val preview = model.preview()
        assertEquals("Najdorf Repertoire", preview.title)
        assertEquals("The study, not the chapter", "https://lichess.org/study/AbCd1234", preview.url)
        assertEquals("https://lichess1.org/export/fen.gif?fen=x", preview.imageUrl)
        assertEquals(PrimaryAction.Add, model.primaryAction)

        assertTrue(model.save())

        val studies = store.resources(ResourceKind.LICHESS_STUDY)
        assertEquals(listOf("Najdorf Repertoire"), studies.map { it.title })
        assertEquals("https://lichess.org/study/AbCd1234", studies.single().url)
        assertTrue(studies.single().isOwned)
    }

    @Test
    fun aLinkToAnotherSiteSaysItIsntAStudy() = runTest {
        val model = model()

        model.pasteAndWait("https://www.youtube.com/watch?v=abc")

        assertEquals(Phase.Failed(Failure.NOT_A_STUDY), model.phase.value)
        assertFalse(model.canSave)
    }

    @Test
    fun textThatIsntALinkSaysSo() = runTest {
        val model = model()

        model.pasteAndWait("najdorf")

        assertEquals(Phase.Failed(Failure.INVALID_LINK), model.phase.value)
    }

    @Test
    fun aStudyThatCantBeReadOffersRetry() = runTest {
        http.handler = { status(404) }
        val model = model()

        model.pasteAndWait("https://lichess.org/study/AbCd1234")

        assertEquals(Phase.Failed(Failure.UNAVAILABLE), model.phase.value)
    }

    // MARK: - Duplicates

    @Test
    fun aStudyAlreadyInTheLibraryOffersToOpenIt() = runTest {
        // As the account sync stores it: the study page, chapter-less.
        val existing = Resource(kind = studyKind, title = "Najdorf", url = "https://lichess.org/study/AbCd1234", isOwned = true, isAutoImported = true)
        store.saveResource(existing)
        http.handler = studyPage("Najdorf Repertoire")
        val model = model()

        model.pasteAndWait("https://lichess.org/study/AbCd1234/XyZw9876")

        val action = model.primaryAction as? PrimaryAction.ViewInLibrary ?: fail("Expected View in Library, got ${model.primaryAction}") as Nothing
        assertEquals(existing.id, action.resource.id)
        assertFalse(model.canSave)
    }

    @Test
    fun savingSkipsAStudyThatArrivedInTheMeantime() = runTest {
        http.handler = studyPage("Najdorf Repertoire")
        val model = model()
        model.pasteAndWait("https://lichess.org/study/AbCd1234")

        store.saveResource(Resource(kind = studyKind, title = "Najdorf", url = "https://lichess.org/study/AbCd1234", isOwned = true))
        val saved = model.save()
        model.waitForLoad()

        assertFalse(saved)
        assertEquals(1, store.resources(ResourceKind.LICHESS_STUDY).size)
        assertTrue(model.preview().isAlreadyInLibrary)
    }

    private fun studyPage(title: String): (String) -> HttpResponse = { url ->
        if (!path(url).startsWith("/study/")) {
            status(404)
        } else {
            ok("""<html><head><meta property="og:title" content="$title"><meta property="og:image" content="https://lichess1.org/export/fen.gif?fen=x"></head><body></body></html>""")
        }
    }
}
