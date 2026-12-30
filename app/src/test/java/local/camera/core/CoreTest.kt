package local.camera.core

import java.time.ZoneOffset
import java.util.Locale
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LensTest {
    // Close to what is published about the Nothing Phone (2); the phone itself gives the exact figures
    private val main = Sensor("0", false, 5.6f, 8.19f, 6.14f, 1f, 10f)
    private val front = Sensor("1", true, 3.4f, 5.25f, 3.94f, 1f, 8f)
    private val wide = Sensor("2", false, 2.0f, 5.22f, 3.93f, 1f, 8f)

    @Test
    fun separateCamerasBecomeOneZoom() {
        val side = assertNotNull(Side.of(listOf(main, front, wide), false))
        assertEquals(listOf(0.6f, 1f, 2f), side.stops)
        assertEquals(listOf("2", "0"), side.lenses.map { it.id })
        assertEquals("2", side.lens(0.6f).id)
        assertEquals("2", side.lens(0.99f).id)
        assertEquals("0", side.lens(1f).id)
        assertEquals(10f, side.to)
        assertEquals(1.5f, side.ratio(0.9f, side.lens(0.9f)), 0.01f)
    }

    @Test
    fun theLensInUseStaysAtTheBorder() {
        val side = assertNotNull(Side.of(listOf(main, front, wide), false))
        assertEquals("0", side.lens(0.98f, "0").id)
        assertEquals(1f, side.ratio(0.98f, side.lenses.last()))
        assertEquals("2", side.lens(0.9f, "0").id)
        assertEquals("2", side.lens(0.98f, "2").id)
        assertEquals("0", side.lens(1f, "2").id)
    }

    @Test
    fun aCameraThatChangesLensesItself() {
        val tele = Sensor("5", false, 19f, 9.8f, 7.3f)
        val pixel = Sensor("0", false, 6.9f, 9.8f, 7.3f, 0.5f, 20f, listOf(tele))
        val side = assertNotNull(Side.of(listOf(pixel, Sensor("3", false, 2f, 6f, 4.5f)), false))
        assertEquals(1, side.lenses.size)
        assertEquals(listOf(0.5f, 1f, 2f, 3f), side.stops)
        assertEquals(0.5f, side.ratio(0.5f, side.lens(0.5f)))
    }

    @Test
    fun oneLens() {
        val side = assertNotNull(Side.of(listOf(main, front, wide), true))
        assertEquals(listOf(1f), side.stops)
        assertNull(Side.of(listOf(main), true))
    }

    @Test
    fun theButtonOfAZoom() {
        val side = assertNotNull(Side.of(listOf(main, wide), false))
        assertEquals(listOf(0, 0, 1, 1, 2, 2), listOf(0.6f, 0.9f, 1f, 1.7f, 2f, 9f).map(side::stop))
    }
}

class ExposuresTest {
    private val limits = Limits(100, 6400, 100_000, 30 * Exposures.SECOND)
    private val tenth = Exposures.SECOND / 10

    @Test
    fun times() {
        assertEquals("1/125", Exposures.time(8_000_000, Locale.ROOT))
        assertEquals("1/4000", Exposures.time(250_000, Locale.ROOT))
        assertEquals("1/10", Exposures.time(tenth, Locale.ROOT))
        assertEquals("0.5 s", Exposures.time(Exposures.SECOND / 2, Locale.ROOT))
        assertEquals("30 s", Exposures.time(30 * Exposures.SECOND, Locale.ROOT))
    }

    @Test
    fun steps() {
        assertEquals(listOf(100, 140, 200, 280, 400), Exposures.isos(limits.copy(isoTo = 400)))
        assertEquals(6400, Exposures.isos(limits).last())
        assertEquals(30 * Exposures.SECOND, Exposures.times(limits).last())
        assertEquals(Exposures.SECOND / 8000, Exposures.times(limits).first())
    }

    @Test
    fun aBracketIsTwoStopsToEachSide() {
        for (seen in listOf(Exposure(100, 8_000_000), Exposure(400, 16_000_000), Exposure(1600, 33_000_000))) {
            val (dark, base, bright) = Exposures.bracket(seen, limits, tenth)
            assertEquals(seen, base)
            assertTrue(abs(Exposures.stops(dark, base) + 2) < 0.1, "$dark $base")
            assertTrue(abs(Exposures.stops(bright, base) - 2) < 0.1, "$bright $base")
            assertTrue(bright.time <= tenth)
        }
        // The dark one of a noisy scene is short, not less sensitive: the pictures should not differ in noise as well
        assertEquals(1600, Exposures.bracket(Exposure(1600, 33_000_000), limits, tenth)[0].iso)
    }

    @Test
    fun aBracketStaysWithinTheCamera() {
        val (dark, _, bright) = Exposures.bracket(Exposure(6400, tenth), limits, tenth)
        assertEquals(Exposure(6400, tenth), bright)
        assertTrue(dark.time in limits.timeFrom..tenth)
        // A sunny day: the shortest time is reached
        assertEquals(limits.timeFrom, Exposures.bracket(Exposure(100, 200_000), limits, tenth)[0].time)
    }

    @Test
    fun nightTakesTimeInsteadOfSensitivity() {
        val dim = Exposures.night(Exposure(3200, 33_333_333), limits, tenth, 15)
        assertEquals(tenth, dim.exposure.time)
        assertEquals(1067, dim.exposure.iso)
        assertEquals(6, dim.frames)
        val day = Exposures.night(Exposure(100, 1_000_000), limits, tenth, 15)
        assertEquals(Exposure(100, 1_000_000), day.exposure)
        assertEquals(4, day.frames)
        val dark = Exposures.night(Exposure(6400, tenth), limits, tenth, 8)
        assertEquals(6400, dark.exposure.iso)
        assertEquals(8, dark.frames)
    }

    @Test
    fun compensation() {
        assertEquals(-18..18, Exposures.compensation(-24, 24, 1 / 6f))
        assertEquals(-6..6, Exposures.compensation(-6, 6, 1 / 3f))
        assertEquals(0..0, Exposures.compensation(0, 0, 0f))
    }
}

class NamesTest {
    @Test
    fun twoInASecond() {
        val at = 1_767_052_800_000
        assertEquals("IMG_20251230_000000", Names.photo(at, ZoneOffset.UTC))
        assertEquals("IMG_20251230_000000_1", Names.photo(at + 400, ZoneOffset.UTC))
        assertEquals("VID_20251230_000001", Names.video(at + 1000, ZoneOffset.UTC))
    }
}

class LevelTest {
    @Test
    fun held() {
        assertEquals(0f, Level.of(0f, 9.8f, 0f, 0).tilt!!, 0.01f)
        assertEquals(90, Level.of(-9.8f, 0f, 0f, 0).quarter)
        assertEquals(270, Level.of(9.8f, 0f, 0f, 0).quarter)
        assertEquals(180, Level.of(0f, -9.8f, 0f, 90).quarter)
        assertEquals(0f, Level.of(-9.8f, 0f, 0f, 0).tilt!!, 0.01f)
    }

    @Test
    fun tilted() {
        val level = Level.of(-1f, 9.7f, 0f, 0)
        assertEquals(5.9f, level.tilt!!, 0.1f)
        assertTrue(!level.straight)
    }

    @Test
    fun keepsItsQuarterNearTheBorder() {
        assertEquals(0, Level.of(-7.2f, 6.7f, 0f, 0).quarter)
        assertEquals(90, Level.of(-7.2f, 6.7f, 0f, 90).quarter)
        assertEquals(90, Level.of(-6.7f, 7.2f, 0f, 90).quarter)
    }

    @Test
    fun flat() = assertEquals(Level(null, 90), Level.of(0.2f, 0.1f, 9.8f, 90))
}
