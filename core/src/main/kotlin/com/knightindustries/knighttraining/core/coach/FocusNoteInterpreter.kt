package com.knightindustries.knighttraining.core.coach

import com.knightindustries.knighttraining.core.model.ActivityType
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable

/**
 * Reads the player's free-text note on "Suggest a plan" ("I keep losing won endgames"), plus the
 * coach's focus they last accepted, and names the activity types they point at (iOS
 * `FocusNoteInterpreter`). That's all the model does here: `PlanSuggestionEngine` sizes every
 * block itself, so a suggestion never depends on the model; without it the note isn't offered.
 *
 * The instructions are iOS's word for word; JSON in the prompt stands in for Apple's guided
 * generation, as in [WeeklyTipCoach].
 */
class FocusNoteInterpreter(private val model: LanguageModel, private val log: (String, Throwable) -> Unit = { _, _ -> }) {
    @Serializable
    internal data class Reading(val reasoning: String = "", val focusAreas: List<String> = emptyList())

    /**
     * The focus codes the note and coach focus ask for, the note's first. Empty when neither names
     * a chess area (or there's nothing to read); `null` when the model failed, so the caller plans
     * without the note.
     */
    suspend fun focusCodes(note: String, coachFocus: String? = null): List<String>? {
        val prompt = prompt(note, coachFocus) ?: return emptyList()
        return try {
            val raw = model.respond(INSTRUCTIONS, "$prompt\n\n$SCHEMA")
            val reading = WeeklyTipCoach.parse(raw, Reading.serializer()) ?: throw WeeklyTipCoach.UnreadableResponse(raw)
            // Guided generation can only answer with the six areas; free text can say anything.
            reading.focusAreas.map { it.trim().lowercase() }.filter { it in ActivityType.suggestableFocusCodes }.distinct().take(6)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            log("FocusNoteInterpreter failed", failure)
            null
        }
    }

    companion object {
        /** iOS's lines; `null` when there's nothing to read. */
        fun prompt(note: String, coachFocus: String?): String? {
            val lines = buildList {
                note.trim().takeIf { it.isNotEmpty() }?.let { add("Player's note: $it") }
                coachFocus?.takeIf { it.isNotEmpty() }?.let { add("Focus their coach suggested, which they accepted: $it") }
            }
            return lines.takeIf { it.isNotEmpty() }?.joinToString("\n")
        }

        val INSTRUCTIONS = """
            You help a chess player build a weekly training plan. You get a short note about what they want to work on and/or a focus their coach suggested, possibly in a language other than English. Name every one of these training areas they clearly ask for more of, the player's own note first:
            - puzzles: tactics, calculation, missing tactical shots, blunders from missed tactics
            - playing: playing more games, practical play, time trouble, nerves during games
            - analyzing: reviewing or analyzing their own games
            - openings: opening repertoire, specific openings, opening preparation
            - endgames: endgame technique, converting won positions, specific endings
            - coaching: lessons or time with a chess coach
            If neither names a chess area (for example it only talks about schedule or motivation), return an empty list. Don't guess.
        """.trimIndent()

        /** iOS's `@Guide` descriptions, as the fields of the JSON asked for. */
        private val SCHEMA = """
            Respond with only a JSON object, no other text, with these fields in this order:
            "reasoning" (string): Reasoning in one sentence: which training areas the note asks for, if any.
            "focusAreas" (array of strings, at most 6): The training areas the note clearly asks for, each one of: puzzles, playing, analyzing, openings, endgames, coaching. Empty if none.
        """.trimIndent()
    }
}
