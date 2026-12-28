package app.anchor.ui.places

import android.Manifest
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import app.anchor.data.Place
import app.anchor.data.Places
import app.anchor.data.Rules
import app.anchor.filter.BlockList
import app.anchor.filter.FilterVpnService
import app.anchor.protection.Control
import app.anchor.protection.Policies
import app.anchor.protection.Positions
import app.anchor.ui.components.AnchorCard
import app.anchor.ui.components.ChoiceRow
import app.anchor.ui.components.Confirm
import app.anchor.ui.components.ConfirmDialog
import app.anchor.ui.components.EntryField
import app.anchor.ui.components.EntryRow
import app.anchor.ui.components.Muted
import app.anchor.ui.components.SectionHeader
import app.anchor.ui.components.StatusLine
import app.anchor.ui.components.TabColumn
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun PlacesScreen(version: Int, refresh: () -> Unit) {
    val ctx = LocalContext.current
    // Location, permission and position all change outside the app.
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            tick++
        }
    }
    val places = remember(version) { Places.all(ctx) }
    val canLoosen = remember(version, tick) { Control.canLoosen(ctx) }
    val canLocate = remember(version, tick) { Positions.canLocate(ctx) }
    val locationOn = remember(version, tick) { Positions.isOn(ctx) }
    val here = remember(version, tick) { Places.here }
    var confirm by remember { mutableStateOf<Confirm?>(null) }

    TabColumn {
        item {
            SectionHeader(
                "Places",
                "Allow a blocked site only while you're somewhere, like YouTube at the gym. It's blocked again " +
                    "when you leave or turn location off.",
            )
        }
        item { StatusCard(remember(version, tick) { status(ctx, places, here) }, refresh) }
        items(places, key = { it.id }) { place ->
            PlaceCard(place, place.id in here, canLoosen, refresh) { confirm = it }
        }
        item { AddCard(places, canLocate, locationOn, refresh) }
    }
    ConfirmDialog(confirm) { confirm = null }
}

private enum class Need { NOTHING, LOCATE, WATCH }

private class Status(val ok: Boolean, val text: String, val need: Need = Need.NOTHING)

private fun status(ctx: Context, places: List<Place>, here: Set<String>): Status {
    val at = places.filter { it.id in here }
    return when {
        !Rules.dnsFilter(ctx) -> Status(false, "Places need Anchor's DNS filter, which is off. Turn it on under Rules.")
        !Positions.canLocate(ctx) -> Status(
            false,
            "Anchor needs precise location to know when you're at a place. Your position never leaves the phone.",
            Need.LOCATE,
        )
        !Positions.canWatch(ctx) -> Status(
            false,
            "Choose \"Allow all the time\", or Anchor can't tell when you arrive or leave while it's closed.",
            Need.WATCH,
        )
        !Policies.isEnforcing(ctx) -> Status(false, "Starts working when protection is turned on.")
        !Positions.isOn(ctx) -> Status(
            true,
            "Location is off, so nothing extra is allowed. Turn it on when you arrive and Anchor does the rest.",
        )
        at.isNotEmpty() -> Status(true, "You're at ${at.joinToString(" and ") { it.name }}.")
        places.none { it.sites.isNotEmpty() } -> Status(true, "Location is on. No place has any sites yet.")
        else -> Status(true, "Location is on. You're not at any of your places, or your position isn't precise enough yet.")
    }
}

@Composable
private fun StatusCard(status: Status, refresh: () -> Unit) {
    val ctx = LocalContext.current
    // Android stops showing the prompt after it has been refused, and then only its settings can grant it.
    var refused by remember(status.need) { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        refused = result.values.none { it }
        FilterVpnService.refreshPlaces(ctx)
        refresh()
    }
    AnchorCard("Right now") {
        StatusLine(status.ok, status.text)
        when {
            status.need == Need.NOTHING -> {}
            refused -> OutlinedButton(onClick = {
                val uri = "package:${ctx.packageName}".toUri()
                ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri))
            }) { Text("Open app settings") }
            status.need == Need.LOCATE -> Button(onClick = {
                ask.launch(
                    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                )
            }) { Text("Allow location") }
            else -> Button(onClick = {
                ask.launch(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION))
            }) { Text("Allow all the time") }
        }
    }
}

@Composable
private fun PlaceCard(
    place: Place,
    here: Boolean,
    canLoosen: Boolean,
    refresh: () -> Unit,
    confirm: (Confirm) -> Unit,
) {
    val ctx = LocalContext.current
    // Without sites a place changes nothing, so it can be edited freely.
    val free = canLoosen || place.sites.isEmpty()

    fun stricter(title: String, label: String, action: () -> Unit) {
        val apply = {
            action()
            refresh()
        }
        if (free) apply() else confirm(Confirm(title, "Undoing this will need an unlock.", label, action = apply))
    }

    AnchorCard(place.name) {
        if (here) StatusLine(true, "You're here")
        Muted("Radius in metres")
        ChoiceRow(
            options = Places.RADIUS_OPTIONS,
            selected = place.radius,
            label = { "$it" },
            enabled = { it < place.radius || free },
        ) { radius ->
            val apply = { Control.setPlaceRadius(ctx, place.id, radius) }
            if (radius < place.radius) {
                stricter("Shrink ${place.name} to $radius metres?", "Shrink") { apply() }
            } else {
                apply()
                refresh()
            }
        }
        place.sites.sorted().forEach { site ->
            EntryRow(site, "Remove", enabled = true) {
                stricter("Stop allowing $site at ${place.name}?", "Remove") { Control.unallowSiteAt(ctx, place.id, site) }
            }
            if (!remember(site) { BlockList.isBlockedElsewhere(ctx, site) }) {
                Muted("$site isn't blocked, so it already works everywhere. Block it under Sites first.")
            }
        }
        EntryField("youtube.com", "Allow", enabled = canLoosen) { site ->
            Control.allowSiteAt(ctx, place.id, site)
            refresh()
        }
        if (!canLoosen) Muted("Allowing a site here needs an unlock. Removing one is instant.")
        TextButton(onClick = {
            stricter("Remove ${place.name}?", "Remove") { Control.removePlace(ctx, place.id) }
        }) { Text("Remove place") }
    }
}

@Composable
private fun AddCard(places: List<Place>, canLocate: Boolean, locationOn: Boolean, refresh: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var locating by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }

    fun add(latitude: Double, longitude: Double, radius: Int) {
        Control.addPlace(ctx, name.trim(), latitude, longitude, radius)
        name = ""
        refresh()
    }

    if (choosing) {
        val start = places.lastOrNull()?.let { MapCamera.at(it.latitude, it.longitude, zoom = 15.0) } ?: NORTHERN_EUROPE
        MapPicker(name.trim(), start, onDismiss = { choosing = false }) { latitude, longitude, radius ->
            choosing = false
            add(latitude, longitude, radius)
        }
    }

    AnchorCard("Add a place") {
        Muted("Name it, then find it on the map or save the spot you're standing on. Adding a place never needs an unlock.")
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            modifier = Modifier.fillMaxWidth(),
            enabled = !locating,
            singleLine = true,
            placeholder = { Text("Gym") },
        )
        Button(enabled = name.isNotBlank() && !locating, onClick = { choosing = true }) { Text("Choose on map") }
        OutlinedButton(
            enabled = name.isNotBlank() && canLocate && locationOn && !locating,
            onClick = {
                locating = true
                failed = false
                scope.launch {
                    val position = Positions.current(ctx)
                    locating = false
                    if (position == null) {
                        failed = true
                    } else {
                        add(position.latitude, position.longitude, Places.DEFAULT_RADIUS)
                    }
                }
            },
        ) { Text(if (locating) "Finding your position…" else "Save this spot") }
        when {
            !canLocate -> Muted("Saving the spot you're at needs location. Allow it above first.")
            !locationOn -> Muted("Turn on location to save the spot you're at.")
            failed -> Muted("Couldn't get a precise position. Try again closer to a window.")
        }
    }
}

/** Where the map starts when there is no place yet. It doesn't use the phone's position, since loading that area would give it away. */
private val NORTHERN_EUROPE = MapCamera.at(latitude = 60.0, longitude = 12.0, zoom = 4.0)
