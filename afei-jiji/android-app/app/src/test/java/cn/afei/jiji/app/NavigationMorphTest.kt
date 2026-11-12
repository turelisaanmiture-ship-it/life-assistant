package cn.afei.jiji.app

import org.junit.Assert.*
import org.junit.Test

class NavigationMorphTest {
    @Test fun rightwardTransferFillsTrailingEdgeAndOpensLeftEdgeBeforeLifting() {
        val source = listOf(restingNavigationPit(2))
        val next = transferNavigationPits(source, 3, 1, .25f)
        assertEquals(2, next.size)
        assertEquals(0f, navigationDepthAt(216f, next), .001f)
        assertTrue(navigationDepthAt(286f, next) > 0)
        assertTrue(navigationDepthAt(320f, next) > 0)
        assertEquals(0f, navigationDepthAt(370f, next), .001f)
        val end = transferNavigationPits(source, 3, 1, 1f)
        assertEquals(listOf(restingNavigationPit(3)), end)
        assertEquals(22.1f, navigationDepthAt(350f, end), .001f)
    }

    @Test fun reverseAndRapidRetargetStartFromTheCurrentContour() {
        val middle = transferNavigationPits(listOf(restingNavigationPit(3)), 2, -1, .4f)
        assertEquals(0f, navigationDepthAt(388f, middle), .001f)
        val retarget = transferNavigationPits(middle, 4, 1, 0f)
        for (x in 0..500) assertEquals(navigationDepthAt(x.toFloat(), middle), navigationDepthAt(x.toFloat(), retarget), .001f)
        val done = transferNavigationPits(middle, 4, 1, 1f)
        assertEquals(listOf(restingNavigationPit(4)), done)
    }

    @Test fun everySlotHasTheSameRoundedRecessDepthIncludingTheEnds() {
        for (slot in 0..4) {
            val center = 50f + slot * 100
            val pit = listOf(restingNavigationPit(slot))
            assertEquals(22.1f, navigationDepthAt(center, pit), .001f)
            assertTrue(navigationDepthAt(center - 8, pit) > 21f)
            assertEquals(navigationDepthAt(center - 12, pit), navigationDepthAt(center + 12, pit), .001f)
        }
    }
}
