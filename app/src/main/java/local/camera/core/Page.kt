package local.camera.core

import org.fairscan.imageprocessing.Point
import org.fairscan.imageprocessing.Quad

/** How a page looks in the end: as photographed, in colour on white, in gray, or only black and white. */
enum class Paint { Photo, Color, Gray, Dots }

/**
 * A page that was scanned: which part of its photo it is, from 0 to 1 as the photo lies there, how far it is turned, and how it looks.
 * [gray]: the paper has no colour. [found]: the corners were found and are not just those of the photo.
 */
data class Page(val id: String, val corners: Quad, val turned: Int, val paint: Paint, val gray: Boolean, val found: Boolean, val lens: Pair<Float, Float>? = null) {
    /** Other for each other look. */
    val look: String get() = Integer.toHexString((corners to turned).hashCode()) + paint.ordinal

    val line: String get() = listOf(id, list(corners).joinToString(" ") { "${it.x} ${it.y}" }, turned, paint, gray, found, lens?.let { "${it.first} ${it.second}" }.orEmpty()).joinToString("\t")

    companion object {
        fun list(corners: Quad) = listOf(corners.topLeft, corners.topRight, corners.bottomRight, corners.bottomLeft)
        fun quad(of: List<Point>) = Quad(of[0], of[1], of[2], of[3])

        fun parse(line: String): Page? = runCatching {
            val part = line.split('\t')
            val corners = quad(part[1].split(' ').map { it.toDouble() }.chunked(2) { (x, y) -> Point(x, y) })
            Page(part[0], corners, part[2].toInt(), Paint.valueOf(part[3]), part[4].toBoolean(), part[5].toBoolean(), part[6].takeIf { it.isNotEmpty() }?.split(' ')?.map { it.toFloat() }?.let { (a, b) -> a to b })
        }.getOrNull()

        /** The corners as they are once the picture is turned by [degrees]. The first stays the first. */
        fun turn(corners: Quad, degrees: Int): Quad = quad(list(corners).map { turn(it, degrees) })

        fun turn(point: Point, degrees: Int): Point = when (Math.floorMod(degrees, 360)) {
            90 -> Point(1 - point.y, point.x)
            180 -> Point(1 - point.x, 1 - point.y)
            270 -> Point(point.y, 1 - point.x)
            else -> point
        }
    }
}
