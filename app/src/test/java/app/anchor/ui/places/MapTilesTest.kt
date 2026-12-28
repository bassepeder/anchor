package app.anchor.ui.places

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class MapTilesTest {
    @get:Rule val tmp = TemporaryFolder()

    private val tile = Tile(16, 34725, 19065)
    private val file get() = File(tmp.root, "16-34725-19065.png")
    private val asked = mutableListOf<Pair<String, Long>>()
    private var answer: () -> ByteArray? = { byteArrayOf(1) }
    private val tiles by lazy {
        MapTiles(tmp.root) { url, since ->
            asked += url to since
            answer()
        }
    }

    private fun age(days: Int) = file.setLastModified(System.currentTimeMillis() - days * 86_400_000L)

    @Test
    fun `an image is downloaded once and kept for a week`() {
        assertArrayEquals(byteArrayOf(1), tiles.load(tile))
        age(days = 6)
        assertArrayEquals(byteArrayOf(1), tiles.load(tile))
        assertEquals(listOf("https://tile.openstreetmap.org/16/34725/19065.png" to 0L), asked)
        assertEquals(listOf(file.name), tmp.root.list()!!.toList())
    }

    @Test
    fun `after a week it only asks whether it changed`() {
        tiles.load(tile)
        age(days = 8)
        answer = { null }
        assertArrayEquals(byteArrayOf(1), tiles.load(tile))
        assertTrue(asked.last().second > 0)
        tiles.load(tile)
        assertEquals(2, asked.size)

        age(days = 8)
        answer = { byteArrayOf(2) }
        assertArrayEquals(byteArrayOf(2), tiles.load(tile))
    }

    @Test
    fun `an old image is used when there's no connection`() {
        answer = { throw IOException() }
        assertThrows(IOException::class.java) { tiles.load(tile) }
        answer = { byteArrayOf(1) }
        tiles.load(tile)
        age(days = 30)
        answer = { throw IOException() }
        assertArrayEquals(byteArrayOf(1), tiles.load(tile))
    }

    @Test
    fun `images nobody looks at are cleared out`() {
        tiles.load(tile)
        tiles.prune()
        assertTrue(file.exists())
        age(days = 61)
        tiles.prune()
        assertTrue(!file.exists())
    }
}
