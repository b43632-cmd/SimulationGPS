package com.example.mocklocation

import java.util.Locale
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

data class Coordinates(val latitude: Double, val longitude: Double) {
    val isValid: Boolean
        get() = latitude.isFinite() && longitude.isFinite() &&
            latitude in -90.0..90.0 && longitude in -180.0..180.0

    companion object {
        fun parse(latitude: String, longitude: String): Coordinates? {
            val lat = latitude.trim().toDoubleOrNull() ?: return null
            val lng = longitude.trim().toDoubleOrNull() ?: return null
            return Coordinates(lat, lng).takeIf { it.isValid }
        }
    }
}

data class SavedLocation(val id: String, val name: String, val coordinates: Coordinates)

enum class LocationProblem { EMPTY_NAME, INVALID_COORDINATES, DUPLICATE_NAME, DUPLICATE_COORDINATES, NOT_FOUND }
class LocationValidationException(val problem: LocationProblem) : IllegalArgumentException(problem.name)

/** Immutable edits let the UI keep the previous list if persistence fails. */
class LocationCatalog(val locations: List<SavedLocation> = emptyList()) {
    fun save(id: String?, name: String, coordinates: Coordinates): LocationCatalog {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) throw LocationValidationException(LocationProblem.EMPTY_NAME)
        if (!coordinates.isValid) throw LocationValidationException(LocationProblem.INVALID_COORDINATES)
        if (id != null && locations.none { it.id == id }) {
            throw LocationValidationException(LocationProblem.NOT_FOUND)
        }
        val others = locations.filterNot { it.id == id }
        if (others.any { normalize(it.name) == normalize(cleanName) }) {
            throw LocationValidationException(LocationProblem.DUPLICATE_NAME)
        }
        if (others.any { sameCoordinates(it.coordinates, coordinates) }) {
            throw LocationValidationException(LocationProblem.DUPLICATE_COORDINATES)
        }
        val location = SavedLocation(id ?: UUID.randomUUID().toString(), cleanName, coordinates)
        return LocationCatalog(if (id == null) locations + location else locations.map {
            if (it.id == id) location else it
        })
    }

    fun delete(id: String) = LocationCatalog(locations.filterNot { it.id == id })

    /** Only collapse identical name + coordinates; preserve conflicting legacy entries. */
    fun withoutExactDuplicates(): LocationCatalog {
        val retained = mutableListOf<SavedLocation>()
        locations.forEach { candidate ->
            if (retained.none { normalize(it.name) == normalize(candidate.name) &&
                    sameCoordinates(it.coordinates, candidate.coordinates) }) retained.add(candidate)
        }
        return LocationCatalog(retained)
    }

    companion object {
        private fun normalize(name: String) = name.trim().lowercase(Locale.ROOT)
        private fun sameCoordinates(a: Coordinates, b: Coordinates) =
            a.latitude == b.latitude && a.longitude == b.longitude
    }
}

/** Reads the old name/lat/lng format without discarding or silently deduplicating records. */
object LocationCodec {
    fun decode(json: String): LocationCatalog {
        val array = JSONArray(json)
        val ids = mutableSetOf<String>()
        return LocationCatalog((0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            val name = item.getString("name")
            val coordinates = Coordinates(item.getDouble("lat"), item.getDouble("lng"))
            val fallbackId = UUID.nameUUIDFromBytes("$index:$name:$coordinates".toByteArray(Charsets.UTF_8)).toString()
            val storedId = item.optString("id").takeIf { it.isNotBlank() } ?: fallbackId
            val id = if (ids.add(storedId)) storedId else fallbackId.also { ids.add(it) }
            SavedLocation(id, name, coordinates)
        })
    }

    fun encode(catalog: LocationCatalog): String = JSONArray().apply {
        catalog.locations.forEach {
            put(JSONObject().put("id", it.id).put("name", it.name)
                .put("lat", it.coordinates.latitude).put("lng", it.coordinates.longitude))
        }
    }.toString()
}
