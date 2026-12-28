package app.anchor.data

import android.content.Context
import android.location.Location
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

class Place(
    val id: String,
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val radius: Int,
    val sites: Set<String> = emptySet(),
) {
    fun contains(position: Location): Boolean {
        val result = FloatArray(1)
        Location.distanceBetween(latitude, longitude, position.latitude, position.longitude, result)
        return result[0] <= radius
    }

    fun with(radius: Int = this.radius, sites: Set<String> = this.sites) =
        Place(id, name, latitude, longitude, radius, sites)
}

/** Spots where some blocked sites are allowed, for as long as the phone knows it's there. */
object Places {
    val RADIUS_OPTIONS = listOf(100, 150, 250, 500)
    const val DEFAULT_RADIUS = 150

    /**
     * Ids of the places the phone is in right now, set by PlaceWatcher. Kept in memory only, so after
     * a restart everything is blocked until a new position proves otherwise.
     */
    @Volatile var here: Set<String> = emptySet()

    fun all(ctx: Context): List<Place> {
        val json = JSONArray(Store.string(ctx, Store.PLACES) ?: return emptyList())
        return List(json.length()) { i ->
            val o = json.getJSONObject(i)
            val sites = o.getJSONArray("sites")
            Place(
                id = o.getString("id"),
                name = o.getString("name"),
                latitude = o.getDouble("latitude"),
                longitude = o.getDouble("longitude"),
                radius = o.getInt("radius"),
                sites = List(sites.length()) { sites.getString(it) }.toSet(),
            )
        }
    }

    fun get(ctx: Context, id: String): Place? = all(ctx).firstOrNull { it.id == id }

    fun sitesAllowedNow(ctx: Context): Set<String> {
        val here = here
        if (here.isEmpty()) return emptySet()
        return all(ctx).filter { it.id in here }.flatMap { it.sites }.toSet()
    }

    fun add(ctx: Context, name: String, latitude: Double, longitude: Double, radius: Int): Place {
        val place = Place(UUID.randomUUID().toString(), name, latitude, longitude, radius)
        save(ctx, all(ctx) + place)
        return place
    }

    fun update(ctx: Context, place: Place) = save(ctx, all(ctx).map { if (it.id == place.id) place else it })

    fun remove(ctx: Context, id: String) = save(ctx, all(ctx).filter { it.id != id })

    private fun save(ctx: Context, places: List<Place>) {
        val json = JSONArray()
        for (p in places) {
            json.put(
                JSONObject()
                    .put("id", p.id)
                    .put("name", p.name)
                    .put("latitude", p.latitude)
                    .put("longitude", p.longitude)
                    .put("radius", p.radius)
                    .put("sites", JSONArray(p.sites))
            )
        }
        Store.edit(ctx) { putString(Store.PLACES, json.toString()) }
    }
}
