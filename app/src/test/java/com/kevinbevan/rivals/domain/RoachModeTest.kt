package com.kevinbevan.rivals.domain

import com.kevinbevan.rivals.domain.RoachMode.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoachModeTest {
    private val k = RoachMode.ROACH
    private val j = RoachMode.RIVALS.first()

    private fun racks(vararg w: String) = w.toList()
    private fun j(n: Int) = List(n) { j }
    private fun k(n: Int) = List(n) { k }

    @Test
    fun onlyKevinAgainstHisRivalsGetsIt() {
        assertEquals(k, RoachMode.roachOf(listOf(k, j)))
        assertEquals(k, RoachMode.roachOf(listOf(j, k)))
        assertNull(RoachMode.roachOf(listOf(k, "someone")))
        assertNull(RoachMode.roachOf(listOf(j, "someone")))
        assertNull(RoachMode.roachOf(listOf("guest-a", "guest-b")))
    }

    @Test
    fun fourBehindIsNotEnoughFiveIs() {
        assertEquals(State(false, 0, 4), RoachMode.stateOf(k, j(4)))
        assertEquals(State(true, 1, 5), RoachMode.stateOf(k, j(5)))
        assertEquals(State(true, 1, 6), RoachMode.stateOf(k, j(6)))
    }

    @Test
    fun everyRackClawedBackAddsARoachUntilKevinLeads() {
        assertEquals(State(true, 3, 6), RoachMode.stateOf(k, j(6) + k(2)))
        // Level isn't leading.
        assertEquals(State(true, 7, 6), RoachMode.stateOf(k, j(6) + k(6)))
        assertEquals(State(false, 0, 6), RoachMode.stateOf(k, j(6) + k(7)))
    }

    @Test
    fun itStaysOnInsideFiveAndComesBackIfHeFallsBehindAgain() {
        assertTrue(RoachMode.stateOf(k, j(5) + k(3)).active)
        assertTrue(RoachMode.stateOf(k, j(5) + k(6) + j(6)).active)
    }

    @Test
    fun theTriggerCanBeChanged() {
        assertTrue(RoachMode.stateOf(k, j(3), trigger = 3).active)
        assertFalse(RoachMode.stateOf(k, j(5), trigger = 6).active)
        assertTrue(RoachMode.isRoachComeback(k, k, j(3) + k(4), trigger = 3))
        assertEquals(RoachMode.TRIGGER, RoachMode.triggerOf(null))
        assertEquals(RoachMode.MIN_TRIGGER, RoachMode.triggerOf(0))
        assertEquals(RoachMode.MAX_TRIGGER, RoachMode.triggerOf(99))
    }

    @Test
    fun theRoachesTopOut() {
        assertEquals(RoachMode.MAX_ROACHES, RoachMode.stateOf(k, j(20) + k(19)).roaches)
    }

    @Test
    fun aRoachComebackIsAWinFromFiveDown() {
        assertTrue(RoachMode.isRoachComeback(k, k, j(5) + k(6)))
        assertFalse(RoachMode.isRoachComeback(k, j, j(5) + k(5) + j(1)))
        assertFalse(RoachMode.isRoachComeback(k, k, j(4) + k(5)))
        assertFalse(RoachMode.isRoachComeback(k, k, racks()))
    }
}
