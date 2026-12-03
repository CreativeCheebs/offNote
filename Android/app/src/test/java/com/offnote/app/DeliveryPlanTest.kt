package com.offnote.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * A note with no destination must never be marked delivered: it stays
 * pending with "no destination configured" (Qt `retryPending` parity), and
 * is routed again from its stored tags once the config has a destination.
 */
class DeliveryPlanTest {
    private val markdown = Connection(name = "personal", type = "markdown", path = "notes")

    @Test
    fun noTargetsAndNoDefault_isNoDestination() {
        val plan = DeliveryWorker.planTargets("", "", AppConfig())
        assertEquals(TargetPlan.NoDestination, plan)
    }

    @Test
    fun noTargetsAndUnmatchedTag_isNoDestination() {
        val config = AppConfig(
            connections = listOf(markdown),
            routing = RoutingConfig(tags = mapOf("work" to "personal"), default = null),
        )
        assertEquals(TargetPlan.NoDestination, DeliveryWorker.planTargets(" , ", "home", config))
    }

    @Test
    fun noTargets_reroutedFromStoredTagsWithCurrentConfig() {
        val config = AppConfig(
            connections = listOf(markdown),
            routing = RoutingConfig(tags = mapOf("work" to "personal"), default = null),
        )
        assertEquals(TargetPlan.Deliver(listOf("personal"), rerouted = true), DeliveryWorker.planTargets("", "work", config))
        // A default added after the save also picks the note up.
        val withDefault = AppConfig(connections = listOf(markdown), routing = RoutingConfig(default = "personal"))
        assertEquals(TargetPlan.Deliver(listOf("personal"), rerouted = true), DeliveryWorker.planTargets("", "", withDefault))
    }

    @Test
    fun storedTargetsAreKeptAsIs() {
        // Partial-success narrowing: stored targets are never re-routed.
        val plan = DeliveryWorker.planTargets("wiki, personal", "x", AppConfig())
        assertEquals(TargetPlan.Deliver(listOf("wiki", "personal"), rerouted = false), plan)
    }

    @Test
    fun errorTextHasNoNoteContent() {
        assertFalse(DeliveryWorker.NO_DESTINATION_ERROR.contains("%"))
        assertEquals(true, DeliveryWorker.NO_DESTINATION_ERROR.startsWith("no destination configured"))
    }
}
