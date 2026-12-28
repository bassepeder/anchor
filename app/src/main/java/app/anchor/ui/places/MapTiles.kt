package app.anchor.ui.places

import android.content.Context
import app.anchor.BuildConfig
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Map images from OpenStreetMap, kept on the phone so the same ones aren't downloaded again.
 * The rules for using them: https://operations.osmfoundation.org/policies/tiles/
 */
class MapTiles(private val dir: File, private val fetch: (url: String, since: Long) -> ByteArray? = ::download) {
    constructor(ctx: Context) : this(File(ctx.cacheDir, "map"))

    @Throws(IOException::class)
    fun load(tile: Tile): ByteArray {
        val file = File(dir, "${tile.z}-${tile.x}-${tile.y}.png")
        val now = System.currentTimeMillis()
        val savedAt = file.lastModified() // 0 when there is no file
        if (savedAt > 0 && now - savedAt in 0 until FRESH_MS) return file.readBytes()
        val image = try {
            fetch("https://tile.openstreetmap.org/${tile.z}/${tile.x}/${tile.y}.png", savedAt)
        } catch (e: IOException) {
            // An old map beats no map.
            if (savedAt > 0) return file.readBytes() else throw e
        }
        if (image == null) {
            file.setLastModified(now)
            return file.readBytes()
        }
        dir.mkdirs()
        val tmp = File.createTempFile("tile", null, dir)
        tmp.writeBytes(image)
        tmp.renameTo(file)
        return image
    }

    fun forget(tile: Tile) {
        File(dir, "${tile.z}-${tile.x}-${tile.y}.png").delete()
    }

    /** Clears out what hasn't been looked at in a long time. */
    fun prune() {
        val limit = System.currentTimeMillis() - KEEP_MS
        dir.listFiles()?.filter { it.lastModified() < limit }?.forEach { it.delete() }
    }

    companion object {
        /** OpenStreetMap asks for at least a week. */
        const val FRESH_MS = 7L * 24 * 60 * 60_000
        const val KEEP_MS = 60L * 24 * 60 * 60_000

        /** Null when the image hasn't changed [since] then. */
        private fun download(url: String, since: Long): ByteArray? {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 10_000
            conn.readTimeout = 15_000
            // OpenStreetMap turns away apps that don't say who they are.
            conn.setRequestProperty("User-Agent", "Anchor/${BuildConfig.VERSION_NAME}")
            if (since > 0) conn.ifModifiedSince = since
            try {
                return when (val code = conn.responseCode) {
                    200 -> conn.inputStream.use { it.readBytes() }
                    304 -> null
                    else -> throw IOException("HTTP $code")
                }
            } finally {
                conn.disconnect()
            }
        }
    }
}
