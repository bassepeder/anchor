package app.anchor.ui.places

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MapCameraTest {
    private val tilePx = 256f
    private val oslo = MapCamera.at(59.9139, 10.7522, zoom = 16.0)

    /** The tile under the middle of the map. */
    private fun middle(camera: MapCamera) = camera.tiles(1f, 1f, tilePx).first().tile

    @Test
    fun `coordinates survive the round trip`() {
        for ((latitude, longitude) in listOf(59.9139 to 10.7522, -33.8688 to 151.2093, 0.0 to 0.0, 80.0 to -179.9)) {
            val camera = MapCamera.at(latitude, longitude, 10.0)
            assertEquals(latitude, camera.latitude, 1e-9)
            assertEquals(longitude, camera.longitude, 1e-9)
        }
    }

    @Test
    fun `finds the same tile as OpenStreetMap`() {
        // From the worked example on wiki.openstreetmap.org/wiki/Slippy_map_tilenames
        assertEquals(Tile(18, 232798, 103246), middle(MapCamera.at(35.6590699, 139.7006793, 18.0)))
        assertEquals(Tile(0, 0, 0), middle(MapCamera(0.5, 0.5, 0.0)))
    }

    @Test
    fun `moving the map moves the spot the other way`() {
        val moved = oslo.pan(100f, 0f, tilePx)
        assertTrue(moved.longitude < oslo.longitude)
        assertEquals(oslo.latitude, moved.latitude, 1e-9)
        val back = moved.pan(-100f, 0f, tilePx)
        assertEquals(oslo.longitude, back.longitude, 1e-9)
    }

    @Test
    fun `it goes around the world sideways but stops at the poles`() {
        val east = MapCamera.at(0.0, 179.9, 3.0).pan(-100f, 0f, tilePx)
        assertTrue(east.longitude < 0)
        assertEquals(0.0, oslo.pan(0f, 1e9f, tilePx).y, 0.0)
        assertTrue(MapCamera.at(0.0, 180.0, 3.0).tiles(1000f, 1000f, tilePx).all { it.tile.x in 0..7 && it.tile.y in 0..7 })
    }

    @Test
    fun `zooming keeps the spot under the fingers in place`() {
        val spot = oslo.pan(-120f, -80f, tilePx) // 120 right of and 80 below the middle
        val zoomed = oslo.zoomBy(2f, 120f, 80f, tilePx)
        val after = zoomed.pan(-120f, -80f, tilePx)
        assertEquals(17.0, zoomed.zoom, 1e-6)
        assertEquals(spot.latitude, after.latitude, 1e-9)
        assertEquals(spot.longitude, after.longitude, 1e-9)
    }

    @Test
    fun `zoom has limits`() {
        assertEquals(MapCamera.MAX_ZOOM, oslo.zoomBy(1000f, 0f, 0f, tilePx).zoom, 0.0)
        assertEquals(MapCamera.MIN_ZOOM, oslo.zoomBy(0.00001f, 0f, 0f, tilePx).zoom, 0.0)
    }

    @Test
    fun `the circle is as large as the radius on the ground`() {
        val east = oslo.pan(-oslo.pixels(500, tilePx), 0f, tilePx)
        val metres = Math.toRadians(east.longitude - oslo.longitude) * 6_378_137 * Math.cos(Math.toRadians(oslo.latitude))
        assertEquals(500.0, metres, 0.5)
    }

    @Test
    fun `tiles cover the whole map and no more`() {
        val tiles = oslo.zoomBy(1.3f, 0f, 0f, tilePx).tiles(1000f, 700f, tilePx)
        assertTrue(tiles.minOf { it.left } <= 0 && tiles.minOf { it.top } <= 0)
        assertTrue(tiles.maxOf { it.left + it.size } >= 1000 && tiles.maxOf { it.top + it.size } >= 700)
        assertTrue(tiles.all { it.left < 1000 && it.top < 700 && it.left + it.size > 0 && it.top + it.size > 0 })
    }
}
