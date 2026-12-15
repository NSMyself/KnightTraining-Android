package com.knightindustries.knighttraining.core.store

import androidx.room.execSQL
import androidx.room.useWriterConnection
import com.knightindustries.knighttraining.core.model.Activity
import com.knightindustries.knighttraining.core.model.ActivityType
import com.knightindustries.knighttraining.core.persistence.Presets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/** Ports of iOS `DatabaseTests` for the Strategy and Visualization categories (2026-12-15). */
class ActivityCategoriesTest : StoreTest() {
    private val strategyId = UUID.fromString("00000000-0000-0000-0000-000000000009")
    private val visualizationId = UUID.fromString("00000000-0000-0000-0000-00000000000A")

    @Test
    fun nineActivityTypesAreSeeded() = test {
        val types = db.lookupDao().allActivityTypes()
        assertEquals(9, types.size)
        assertEquals("strategy", types.single { it.id == strategyId }.code)
        assertEquals("visualization", types.single { it.id == visualizationId }.code)
    }

    /** iOS `testAnExistingInstallGainsStrategyOnItsNextLaunch`: no migration, just the seeding. */
    @Test
    fun anExistingInstallGainsTheNewCategoriesOnItsNextLaunch() = test {
        db.useWriterConnection { connection ->
            connection.execSQL("DELETE FROM activity_type WHERE id IN ('$strategyId', '$visualizationId')")
        }
        assertEquals(7, db.lookupDao().allActivityTypes().size)
        store.saveActivity(
            Activity(activityType = type("endgames"), startedAt = now.minusSeconds(3600), endedAt = now.minusSeconds(3000), duration = 600),
        )

        db.lookupDao().seedPresetsIfNeeded()
        db.lookupDao().seedPresetsIfNeeded()

        val types = db.lookupDao().allActivityTypes()
        assertEquals(9, types.size)
        assertTrue(types.any { it.id == strategyId && it.code == "strategy" })
        assertTrue(types.any { it.id == visualizationId && it.code == "visualization" })
        assertEquals("endgames", store.mostTrainedActivityType()?.code)
    }

    @Test
    fun theNewCategoriesArePickableAndTimedOnly() {
        assertEquals(Presets.activityTypes.map { it.code } - ActivityType.GENERAL, ActivityType.pickableCodes)
        for (code in listOf(ActivityType.STRATEGY, ActivityType.VISUALIZATION)) {
            assertEquals(listOf(com.knightindustries.knighttraining.core.model.TargetType.DURATION), ActivityType.targetTypes(code))
        }
    }

    /** iOS keeps them out of Suggest a plan and the focus note until a coach sizes them (AGENTS.md §6). */
    @Test
    fun suggestionsNeverOfferTheNewCategories() {
        assertFalse(ActivityType.STRATEGY in ActivityType.suggestableFocusCodes)
        assertFalse(ActivityType.VISUALIZATION in ActivityType.suggestableFocusCodes)
        assertEquals(6, ActivityType.suggestableFocusCodes.size)
    }
}
