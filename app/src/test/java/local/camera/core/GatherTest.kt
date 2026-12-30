package local.camera.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A stream of pictures as a camera sends it: settings apart from pictures, and obeying late. */
class GatherTest {
    private class Picture(val time: Long) : AutoCloseable {
        var closed = false
        override fun close() {
            closed = true
        }
    }

    private class Kept(val time: Long, val exposure: Exposure) : AutoCloseable {
        var closed = false
        override fun close() {
            closed = true
        }
    }

    private val kept = mutableListOf<Kept>()
    private val pictures = mutableListOf<Picture>()
    private val gather = Gather<Picture, Kept> { picture, time, exposure ->
        assertTrue(!picture.closed)
        Kept(time, exposure).also { kept += it }
    }
    private val auto = Exposure(400, 20_000_000)
    private val dark = Exposure(100, 20_000_000)
    private val bright = Exposure(1600, 20_000_000)

    /** Runs [length] pictures, [late] of them after each change; [first] tells whether the settings of a picture come before it. */
    private fun run(start: Exposure, length: Int, late: Int = 3, first: (Int) -> Boolean = { true }, sensor: (Exposure) -> Exposure = { it }) {
        val orders = ArrayDeque(List(late) { auto } + start)
        var last = start
        for (i in 0 until length) {
            val now = sensor(orders.removeFirst())
            val picture = Picture(i.toLong()).also { pictures += it }
            val asked = if (first(i)) listOfNotNull(gather.made(i.toLong(), now), gather.picture(i.toLong(), picture)) else listOfNotNull(gather.picture(i.toLong(), picture), gather.made(i.toLong(), now))
            asked.lastOrNull()?.let { last = it }
            orders += last
        }
    }

    private fun checkAllClosed(used: List<Kept>) {
        assertTrue(pictures.all { it.closed }, "The camera has its pictures back")
        assertTrue(kept.filter { it !in used }.all { it.closed })
        assertTrue(used.none { it.closed })
    }

    @Test
    fun aBracketComesInOrder() {
        gather.begin(listOf(dark, auto, bright))
        run(dark, 20, first = { it % 3 != 0 })
        assertTrue(gather.complete)
        val used = gather.end()
        assertEquals(listOf(dark, auto, bright), used.map { it.exposure })
        assertTrue("3 kept" in gather.told)
        checkAllClosed(used)
    }

    @Test
    fun alikeOnesAreTakenInARow() {
        gather.begin(List(6) { bright })
        run(bright, 20)
        val used = gather.end()
        assertEquals((3L..8L).toList(), used.map { it.time })
        checkAllClosed(used)
    }

    @Test
    fun aSensorThatRoundsIsFine() {
        gather.begin(List(4) { bright })
        run(bright, 12, sensor = { Exposure(it.iso - 20, it.time + 300_000) })
        assertEquals(4, gather.end().size)
    }

    @Test
    fun aCameraThatDoesNotObeyStillGivesAPhoto() {
        gather.begin(listOf(dark, auto, bright))
        run(dark, 20, sensor = { Exposure(800, 10_000_000) })
        assertTrue(!gather.complete)
        val used = gather.end()
        assertEquals(1, used.size)
        checkAllClosed(used)
    }

    @Test
    fun aBracketCutShortIsItsMiddle() {
        gather.begin(listOf(dark, auto, bright))
        run(dark, 9)
        assertEquals(2, gather.count)
        val used = gather.end()
        assertEquals(listOf(auto), used.map { it.exposure })
        checkAllClosed(used)
    }

    @Test
    fun aNightCutShortIsWhatThereIs() {
        gather.begin(List(10) { bright })
        run(bright, 7)
        assertEquals(4, gather.end().size)
    }

    @Test
    fun picturesWithoutSettingsAreNotHeld() {
        gather.begin(List(4) { bright })
        val all = List(8) { Picture(it.toLong()) }
        for (picture in all) assertNull(gather.picture(picture.time, picture))
        assertEquals(3, all.count { !it.closed })
        assertEquals(emptyList(), gather.end())
        assertTrue(all.all { it.closed })
    }

    @Test
    fun withoutASeriesNothingIsKept() {
        run(auto, 5)
        assertTrue(kept.isEmpty())
        checkAllClosed(emptyList())
        assertEquals(0, gather.count)
    }
}
