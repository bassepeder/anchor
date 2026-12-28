package app.anchor.ui.places

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import app.anchor.data.Places
import app.anchor.ui.components.ChoiceRow
import app.anchor.ui.components.Muted
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.math.roundToInt

/** Full screen: move the map until the pin in the middle is on the spot. */
@Composable
fun MapPicker(name: String, start: MapCamera, onDismiss: () -> Unit, onPick: (latitude: Double, longitude: Double, radius: Int) -> Unit) {
    var camera by remember { mutableStateOf(start) }
    var radius by remember { mutableIntStateOf(Places.DEFAULT_RADIUS) }

    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        // The dialog is its own window, and would keep white status bar icons on a light background.
        val view = LocalView.current
        val light = MaterialTheme.colorScheme.surface.luminance() > 0.5f
        SideEffect {
            val window = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = light
                isAppearanceLightNavigationBars = light
            }
        }
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Where is $name?", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, maxLines = 1)
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                }
                OsmMap(camera, radius, Modifier.weight(1f).fillMaxWidth()) { change -> camera = change(camera) }
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Muted("Move the map until the pin is on the spot. The circle is where sites can be allowed. Radius in metres:")
                    ChoiceRow(Places.RADIUS_OPTIONS, radius, label = { "$it" }, enabled = { true }) { radius = it }
                    Button(
                        onClick = { onPick(camera.latitude, camera.longitude, radius) },
                        modifier = Modifier.fillMaxWidth(),
                        // From further out the pin covers half a town.
                        enabled = camera.zoom >= PICK_ZOOM,
                    ) { Text(if (camera.zoom >= PICK_ZOOM) "Save place" else "Zoom in to save") }
                }
            }
        }
    }
}

@Composable
private fun OsmMap(camera: MapCamera, radius: Int, modifier: Modifier, move: ((MapCamera) -> MapCamera) -> Unit) {
    val ctx = LocalContext.current
    val links = LocalUriHandler.current
    val tilePx = with(LocalDensity.current) { TILE_SIZE.toPx() }
    val tiles = remember { MapTiles(ctx) }
    val images = remember { mutableStateMapOf<Tile, ImageBitmap>() }
    var failed by remember { mutableStateOf(false) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val placed = camera.tiles(size.width.toFloat(), size.height.toFloat(), tilePx)
    val visible = if (size == IntSize.Zero) emptySet() else placed.map { it.tile }.toSet()

    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { tiles.prune() } }
    LaunchedEffect(visible) {
        // Only what the map stops at, not everything it passes on the way.
        delay(150)
        var wait = 5_000L
        while (true) {
            failed = !load(tiles, visible - images.keys, images)
            if (!failed) break
            delay(wait)
            wait = (wait * 2).coerceAtMost(60_000)
        }
        if (images.size > MAX_IMAGES) (images.keys - visible).take(images.size - MAX_IMAGES).forEach { images.remove(it) }
    }

    Box(modifier.clipToBounds().background(MaterialTheme.colorScheme.surfaceVariant).onSizeChanged { size = it }) {
        val circle = MaterialTheme.colorScheme.primary
        Canvas(
            Modifier
                .fillMaxSize()
                .semantics { contentDescription = "Map" }
                .pointerInput(tilePx) {
                    detectTransformGestures { centroid, pan, zoom, _ ->
                        val x = centroid.x - this.size.width / 2f
                        val y = centroid.y - this.size.height / 2f
                        move { it.pan(pan.x, pan.y, tilePx).zoomBy(zoom, x, y, tilePx) }
                    }
                }
                .pointerInput(tilePx) {
                    detectTapGestures(onDoubleTap = { tap ->
                        val x = tap.x - this.size.width / 2f
                        val y = tap.y - this.size.height / 2f
                        move { it.zoomBy(2f, x, y, tilePx) }
                    })
                },
        ) {
            placed.forEach { drawTile(it, images) }
            val r = camera.pixels(radius, tilePx)
            drawCircle(circle.copy(alpha = 0.2f), r)
            drawCircle(circle, r, style = Stroke(2.dp.toPx()))
        }
        // The tip of the pin is what points at the spot.
        Icon(
            Icons.Filled.Place,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error,
            modifier = Modifier.align(Alignment.Center).offset(y = -PIN_SIZE * PIN_TIP).size(PIN_SIZE),
        )
        Column(Modifier.align(Alignment.TopEnd).padding(8.dp)) {
            listOf("+" to 2f, "−" to 0.5f).forEach { (label, factor) ->
                FilledTonalIconButton(
                    onClick = { move { it.zoomBy(factor, 0f, 0f, tilePx) } },
                    modifier = Modifier.semantics { contentDescription = if (factor > 1) "Zoom in" else "Zoom out" },
                ) { Text(label, style = MaterialTheme.typography.titleLarge) }
            }
        }
        if (failed || images.isEmpty()) {
            val text = if (failed) "Couldn't load the map. Trying again…" else "Loading the map…"
            Surface(Modifier.align(Alignment.TopStart).padding(8.dp), shape = MaterialTheme.shapes.small) {
                Text(text, Modifier.padding(8.dp), style = MaterialTheme.typography.bodySmall)
            }
        }
        Text(
            "© OpenStreetMap contributors",
            Modifier
                .align(Alignment.BottomEnd)
                .clickable { links.openUri("https://www.openstreetmap.org/copyright") }
                .background(Color.White.copy(alpha = 0.8f))
                .padding(horizontal = 6.dp, vertical = 2.dp),
            color = Color(0xFF0B57D0),
            style = MaterialTheme.typography.labelSmall,
        )
    }
}

/** False when some of [wanted] couldn't be loaded. */
private suspend fun load(tiles: MapTiles, wanted: Set<Tile>, images: MutableMap<Tile, ImageBitmap>): Boolean = coroutineScope {
    val io = Dispatchers.IO.limitedParallelism(4)
    wanted.map { tile ->
        async {
            val image = withContext(io) {
                try {
                    val bytes = tiles.load(tile)
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap().also { if (it == null) tiles.forget(tile) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IOException) {
                    null
                }
            }
            if (image != null) images[tile] = image
            image != null
        }
    }.awaitAll().all { it }
}

/** Until a tile is there, the matching part of a coarser one is stretched over its place. */
private fun DrawScope.drawTile(placed: PlacedTile, images: Map<Tile, ImageBitmap>) {
    // Rounded per edge, so neighbours meet without a gap.
    val left = placed.left.roundToInt()
    val top = placed.top.roundToInt()
    val size = IntSize((placed.left + placed.size).roundToInt() - left, (placed.top + placed.size).roundToInt() - top)
    for (up in 0..minOf(placed.tile.z, 5)) {
        val tile = placed.tile
        val image = images[Tile(tile.z - up, tile.x shr up, tile.y shr up)] ?: continue
        val part = image.width shr up
        val mask = (1 shl up) - 1
        drawImage(
            image,
            srcOffset = IntOffset((tile.x and mask) * part, (tile.y and mask) * part),
            srcSize = IntSize(part, part),
            dstOffset = IntOffset(left, top),
            dstSize = size,
        )
        return
    }
}

/** Larger than the image itself, or the street names would be too small to read. */
private val TILE_SIZE = 200.dp
private val PIN_SIZE = 40.dp

/** How far the tip of the icon is below its middle, as a part of its height. */
private const val PIN_TIP = 10f / 24
private const val PICK_ZOOM = 14.0
private const val MAX_IMAGES = 128
