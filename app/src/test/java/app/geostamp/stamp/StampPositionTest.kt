package app.geostamp.stamp

import org.junit.Assert.assertEquals
import org.junit.Test

class StampPositionTest {
    @Test fun dragSnapsEachAxisIndependentlyAndCanLeaveCenter() {
        val start = StampPosition()
        assertEquals(StampPosition(0.5f, 0f), start.dragged(47f, -395f, 100f, 400f, 8f))
        assertEquals(StampPosition(0.7f, 0.5f), start.dragged(70f, -202f, 100f, 400f, 8f))
        assertEquals(StampPosition(1f, 0f), start.dragged(500f, -600f, 100f, 400f, 8f))
    }

    @Test fun tinyTravelStillAllowsFreePlacementAndZeroTravelKeepsAnchor() {
        val moved = StampPosition().dragged(2f, -10f, 8f, 0f, 8f)
        assertEquals(StampPosition(0.25f, 1f), moved)
    }
}
