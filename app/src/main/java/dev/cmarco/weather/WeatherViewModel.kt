package dev.cmarco.weather

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.cmarco.weather.data.DeviceLocation
import dev.cmarco.weather.data.Place
import dev.cmarco.weather.data.Weather
import dev.cmarco.weather.data.WeatherApi
import dev.cmarco.weather.data.relabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

data class UiState(
    val place: Place? = null,
    val weather: Weather? = null,
    val loading: Boolean = false,
    val error: String? = null,
    val fahrenheit: Boolean = false,
    val showPlacePicker: Boolean = false,
    val searching: Boolean = false,
    val searchResults: List<Place>? = null,
    /** Places the user has starred, in the order they were added. */
    val starred: List<Place> = emptyList(),
    /** Where the device last said it was, even while another place is on screen. */
    val devicePlace: Place? = null,
) {
    fun isStarred(place: Place) = starred.any { it.samePlace(place) }
}

/** Two places are the same if they are within about a kilometre of each other. */
fun Place.samePlace(other: Place) = Math.abs(lat - other.lat) < 0.01 && Math.abs(lon - other.lon) < 0.01

/**
 * Two places are in the same town if they have the same name and are within [SAME_TOWN_KM] of
 * each other (the distance check keeps apart different towns that share a name).
 */
fun Place.sameTown(other: Place) = name == other.name && distanceKm(other) < SAME_TOWN_KM

private const val SAME_TOWN_KM = 50.0

/** Great-circle distance in kilometres. */
fun Place.distanceKm(other: Place): Double {
    val dLat = Math.toRadians(other.lat - lat)
    val dLon = Math.toRadians(other.lon - lon)
    val a = Math.sin(dLat / 2).let { it * it } +
        Math.cos(Math.toRadians(lat)) * Math.cos(Math.toRadians(other.lat)) * Math.sin(dLon / 2).let { it * it }
    return 2 * 6371.0 * Math.asin(Math.sqrt(a))
}

/**
 * If [device] is in the same town as a starred place but not on the same spot (a search result
 * sits at the town centre; the device is wherever you are in town), moves that starred place to
 * the device's spot, so the town isn't listed twice. Returns null if nothing changes.
 */
fun List<Place>.withStarMovedTo(device: Place): List<Place>? {
    if (any { it.samePlace(device) }) return null
    val i = indexOfFirst { it.sameTown(device) }
    if (i < 0) return null
    return toMutableList().also { it[i] = device.copy(device = false) }
}

class WeatherViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("weather", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(
        UiState(
            place = loadPlace(),
            fahrenheit = prefs.getBoolean(
                "fahrenheit", Locale.getDefault().country in setOf("US", "BS", "BZ", "KY", "PW", "LR")
            ),
            starred = loadStarred(),
            devicePlace = loadDevicePlace(),
        )
    )
    val state = _state.asStateFlow()

    private var loadJob: Job? = null
    private var fetchedAt = 0L

    /** Called when the screen becomes visible. */
    fun onResume() {
        val s = _state.value
        if (s.place == null || s.loading) return
        if (System.currentTimeMillis() - fetchedAt < STALE_MS) return
        if (s.place.device && DeviceLocation.hasPermission(getApplication())) useDeviceLocation() else refresh()
    }

    fun refresh() {
        val place = _state.value.place ?: return
        val fahrenheit = _state.value.fahrenheit
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            try {
                val weather = withContext(Dispatchers.IO) { WeatherApi.fetch(place, fahrenheit) }
                fetchedAt = System.currentTimeMillis()
                _state.update { it.copy(weather = weather, loading = false) }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _state.update { it.copy(loading = false, error = "Couldn't load weather. Check your connection.") }
            }
        }
    }

    fun useDeviceLocation() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            val loc = DeviceLocation.current(getApplication())
            if (loc == null) {
                _state.update {
                    it.copy(
                        loading = false,
                        error = "Couldn't get your location.",
                        showPlacePicker = it.showPlacePicker || it.place == null,
                    )
                }
                if (_state.value.place != null) refresh()
                return@launch
            }
            val name = withContext(Dispatchers.IO) {
                DeviceLocation.placeName(getApplication(), loc.latitude, loc.longitude)
            } ?: "Current location"
            setPlace(Place(name, loc.latitude, loc.longitude, device = true))
        }
    }

    fun setPlace(place: Place) {
        prefs.edit()
            .putString("name", place.name)
            .putFloat("lat", place.lat.toFloat())
            .putFloat("lon", place.lon.toFloat())
            .putBoolean("device", place.device)
            .apply()
        if (place.device) {
            prefs.edit()
                .putString("device_name", place.name)
                .putFloat("device_lat", place.lat.toFloat())
                .putFloat("device_lon", place.lon.toFloat())
                .apply()
            _state.update { it.copy(devicePlace = place) }
            _state.value.starred.withStarMovedTo(place)?.let { saveStarred(it) }
        }
        // Keep the old forecast on screen only if it is for (roughly) the same spot.
        _state.update {
            val moved = it.place == null ||
                Math.abs(it.place.lat - place.lat) > 0.05 || Math.abs(it.place.lon - place.lon) > 0.05
            it.copy(
                place = place,
                weather = if (moved) null else it.weather,
                // The places panel stays open so you can keep flicking between places, except after
                // the very first pick (it opened only because there was no place yet).
                showPlacePicker = it.showPlacePicker && it.place != null,
                searchResults = null,
            )
        }
        refresh()
    }

    fun toggleUnits() {
        val f = !_state.value.fahrenheit
        prefs.edit().putBoolean("fahrenheit", f).apply()
        _state.update { it.copy(fahrenheit = f) }
        refresh()
    }

    fun showPlacePicker(show: Boolean) =
        _state.update { it.copy(showPlacePicker = show, searchResults = null) }

    fun search(query: String) {
        if (query.isBlank()) return
        viewModelScope.launch {
            _state.update { it.copy(searching = true) }
            val results = try {
                withContext(Dispatchers.IO) { WeatherApi.search(query) }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                emptyList()
            }
            _state.update { it.copy(searching = false, searchResults = results) }
        }
    }

    /** Stars [place], or unstars it if it already is. */
    fun toggleStar(place: Place) {
        val current = _state.value.starred
        val next = if (current.any { it.samePlace(place) }) current.filterNot { it.samePlace(place) }
        else sortedByName(current + place.copy(device = false))
        saveStarred(next)
    }

    private fun saveStarred(places: List<Place>) {
        val json = JSONArray()
        places.forEach { json.put(JSONObject().put("name", it.name).put("lat", it.lat).put("lon", it.lon)) }
        prefs.edit().putString("starred", json.toString()).apply()
        _state.update { it.copy(starred = places) }
    }

    private fun sortedByName(places: List<Place>) = places.sortedBy { it.name.lowercase(Locale.getDefault()) }

    private fun loadDevicePlace(): Place? {
        val name = prefs.getString("device_name", null) ?: return loadPlace()?.takeIf { it.device }
        return Place(relabel(name), prefs.getFloat("device_lat", 0f).toDouble(), prefs.getFloat("device_lon", 0f).toDouble(), true)
    }

    private fun loadStarred(): List<Place> = try {
        val json = JSONArray(prefs.getString("starred", null) ?: "[]")
        sortedByName((0 until json.length()).map {
            val o = json.getJSONObject(it)
            Place(relabel(o.getString("name")), o.getDouble("lat"), o.getDouble("lon"))
        })
    } catch (e: org.json.JSONException) {
        emptyList()
    }

    private fun loadPlace(): Place? {
        val name = prefs.getString("name", null) ?: return null
        return Place(
            relabel(name),
            prefs.getFloat("lat", 0f).toDouble(),
            prefs.getFloat("lon", 0f).toDouble(),
            prefs.getBoolean("device", false),
        )
    }

    private companion object {
        const val STALE_MS = 15 * 60 * 1000L
    }
}
