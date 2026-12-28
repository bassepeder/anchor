package app.anchor.ui.places

import kotlin.math.PI
import kotlin.math.asinh
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sinh
import kotlin.math.tan

/** One map image. The world is a single tile at zoom 0, and every level splits each tile in four. */
data class Tile(val z: Int, val x: Int, val y: Int)

/** A tile and where its top left corner goes on the screen. */
class PlacedTile(val tile: Tile, val left: Float, val top: Float, val size: Float)

/**
 * The spot in the middle of the map. Uses the projection OpenStreetMap's tiles are drawn in, where the world
 * is a square from 0,0 in the north-west to 1,1. [tilePx] is how large a tile is drawn at a whole zoom level.
 */
data class MapCamera(val x: Double, val y: Double, val zoom: Double) {
    val latitude: Double get() = Math.toDegrees(atan(sinh(PI * (1 - 2 * y))))
    val longitude: Double get() = x * 360 - 180

    private fun worldPx(tilePx: Float) = tilePx * 2.0.pow(zoom)

    fun pan(dx: Float, dy: Float, tilePx: Float): MapCamera {
        val world = worldPx(tilePx)
        return copy(x = (x - dx / world).mod(1.0), y = (y - dy / world).coerceIn(0.0, 1.0))
    }

    /** Zooms while the spot at [focusX], [focusY] pixels from the middle stays where it is. */
    fun zoomBy(factor: Float, focusX: Float, focusY: Float, tilePx: Float): MapCamera {
        val zoomed = copy(zoom = (zoom + log2(factor)).coerceIn(MIN_ZOOM, MAX_ZOOM))
        val shift = 1 / worldPx(tilePx) - 1 / zoomed.worldPx(tilePx)
        return zoomed.copy(x = (x + focusX * shift).mod(1.0), y = (y + focusY * shift).coerceIn(0.0, 1.0))
    }

    /** How many pixels [metres] on the ground are, here in the middle. */
    fun pixels(metres: Int, tilePx: Float): Float =
        (metres / (EQUATOR_M * cos(Math.toRadians(latitude))) * worldPx(tilePx)).toFloat()

    /** The tiles that fill a map of this size, and nothing outside it. */
    fun tiles(width: Float, height: Float, tilePx: Float): List<PlacedTile> {
        val z = zoom.roundToInt()
        val count = 1 shl z
        val size = worldPx(tilePx) / count
        fun first(middle: Double, length: Float) = floor(middle * count - length / 2 / size).toInt()
        fun last(middle: Double, length: Float) = floor(middle * count + length / 2 / size).toInt()
        return (first(y, height).coerceAtLeast(0)..last(y, height).coerceAtMost(count - 1)).flatMap { row ->
            (first(x, width)..last(x, width)).map { column ->
                PlacedTile(
                    Tile(z, column.mod(count), row), // the map continues past the date line
                    left = (width / 2 + (column - x * count) * size).toFloat(),
                    top = (height / 2 + (row - y * count) * size).toFloat(),
                    size = size.toFloat(),
                )
            }
        }
    }

    companion object {
        const val MIN_ZOOM = 3.0
        const val MAX_ZOOM = 19.0
        private const val EQUATOR_M = 40_075_016.7

        fun at(latitude: Double, longitude: Double, zoom: Double) = MapCamera(
            x = (longitude + 180) / 360,
            y = (1 - asinh(tan(Math.toRadians(latitude))) / PI) / 2,
            zoom = zoom,
        )
    }
}
