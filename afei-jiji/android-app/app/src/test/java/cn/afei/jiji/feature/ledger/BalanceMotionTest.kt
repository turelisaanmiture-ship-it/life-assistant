package cn.afei.jiji.feature.ledger

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class BalanceMotionTest {
    @Test fun returningMoneyAlwaysFacesTheDigitsInsteadOfFlyingBackwards() {
        val origin = Offset(160f, 40f)
        for (count in listOf(1, 2, 3, 4, 6)) for (index in 0 until count) for (step in 0 until 100) {
            val (point, rotation) = moneyFlightPoint(origin, index, count, true, step / 100f, 1f)
            val heading = Math.toRadians((rotation - 45f).toDouble())
            val remaining = origin - point
            assertTrue("Returning note must face the balance", cos(heading) * remaining.x + sin(heading) * remaining.y > 0)
            assertTrue(point.x > origin.x); assertTrue(point.y < origin.y)
        }
    }
    @Test fun incomeAndExpenseFollowTheSameCurveInOppositeDirections() {
        val origin = Offset(200f, 40f)
        for (step in 0..20) {
            val out = moneyFlightPoint(origin, 0, 1, false, step / 20f, 2f)
            val incoming = moneyFlightPoint(origin, 0, 1, true, 1f - step / 20f, 2f)
            assertEquals(out.first.x, incoming.first.x, .001f); assertEquals(out.first.y, incoming.first.y, .001f)
        }
    }
    @Test fun balancesKeepExactCentsSignsAndGrouping() {
        assertEquals("0.00", groupedBalance(0))
        assertEquals("100.00", groupedBalance(10000))
        assertEquals("200.01", groupedBalance(20001))
        assertEquals("84,250.00", groupedBalance(8425000))
        assertEquals("-1,000.01", groupedBalance(-100001))
    }
}
