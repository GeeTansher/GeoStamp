package app.geostamp.editor

import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StampDetailsTest {
    private val sample = StampDetails(
        LocalDateTime.of(2024, 2, 29, 7, 5),
        ZoneId.of("Asia/Kolkata"),
        showCoordinates = true,
        latitude = "0",
        longitude = "0",
    )

    @Test fun coordinatesRespectBothAxesAndIncludeZero() {
        assertTrue(sample.canSave)
        assertEquals("0, 0", sample.stamp().coordinates)
        assertTrue(sample.copy(latitude = "-90", longitude = "180.00").canSave)
        assertTrue(sample.copy(latitude = "90", longitude = "-180").canSave)
        assertFalse(sample.copy(latitude = "90.00000000000000001").canSave)
        assertFalse(sample.copy(longitude = "-180.1").canSave)
        for (invalid in listOf("", "-", "NaN", "1e2", "3.1.4")) {
            assertFalse(sample.copy(longitude = invalid).canSave)
        }
    }

    @Test fun hidingCoordinatesOmitsBothValuesAndUnblocksSave() {
        val hidden = sample.copy(latitude = "-12.34", longitude = "77", showCoordinates = false)
        assertEquals("", hidden.stamp().coordinates)
        assertTrue(hidden.copy(longitude = "-").canSave)
        assertEquals("-12.34, 77", hidden.copy(showCoordinates = true).stamp().coordinates)
    }

    @Test fun chosenDateAndWallTimeSurviveZoneChange() {
        assertEquals("29 Feb 2024, 07:05  Asia/Kolkata (UTC+05:30)", sample.stamp().timestamp)
        val other = sample.copy(zone = ZoneId.of("America/New_York"))
        assertEquals("29 Feb 2024, 07:05  America/New_York (UTC-05:00)", other.stamp().timestamp)
        assertFalse(other.copy(dateTime = LocalDateTime.of(2024, 3, 10, 2, 30)).canSave)
        assertTrue(other.copy(dateTime = LocalDateTime.of(2024, 7, 2, 6, 0)).stamp().timestamp.endsWith("(UTC-04:00)"))
    }
}
