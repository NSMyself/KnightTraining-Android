package com.knightindustries.knighttraining.core.coach

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS's note reader on a scripted model: what it's asked, and what it keeps of the answer. */
class FocusNoteInterpreterTest {
    private class Scripted(private val reply: String) : LanguageModel {
        var prompts = mutableListOf<Pair<String, String>>()

        override suspend fun respond(instructions: String, prompt: String): String {
            prompts += instructions to prompt
            return reply
        }
    }

    @Test
    fun theNoteAndTheCoachsFocusAreBothRead() = runTest {
        val model = Scripted("""{"reasoning":"Endgames and tactics.","focusAreas":["endgames","puzzles"]}""")
        assertEquals(listOf("endgames", "puzzles"), FocusNoteInterpreter(model).focusCodes("  I keep losing won endgames ", "calculation"))
        val (instructions, prompt) = model.prompts.single()
        assertTrue(instructions.startsWith("You help a chess player build a weekly training plan."))
        assertTrue(prompt.startsWith("Player's note: I keep losing won endgames\nFocus their coach suggested, which they accepted: calculation"))
        assertTrue("\"focusAreas\"" in prompt)
    }

    @Test
    fun nothingToReadNeverAsksTheModel() = runTest {
        val model = Scripted("{}")
        assertEquals(emptyList<String>(), FocusNoteInterpreter(model).focusCodes("   ", null))
        assertTrue(model.prompts.isEmpty())
    }

    @Test
    fun onlyTheSixAreasSurviveOnceEach() = runTest {
        val model = Scripted("```json\n{\"reasoning\":\"x\",\"focusAreas\":[\"Openings\",\"motivation\",\"openings\",\"coaching\"]}\n```")
        assertEquals(listOf("openings", "coaching"), FocusNoteInterpreter(model).focusCodes("more openings, maybe a coach"))
    }

    @Test
    fun aNoteWithNoAreaReadsAsEmpty() = runTest {
        assertEquals(emptyList<String>(), FocusNoteInterpreter(Scripted("""{"reasoning":"Only schedule.","focusAreas":[]}""")).focusCodes("busy week"))
    }

    @Test
    fun anUnreadableReplyOrAFailureMeansPlanWithoutIt() = runTest {
        assertNull(FocusNoteInterpreter(Scripted("I think endgames")).focusCodes("endgames"))
        val failing = LanguageModel { _, _ -> throw IllegalStateException("model gone") }
        assertNull(FocusNoteInterpreter(failing).focusCodes("endgames"))
    }
}
