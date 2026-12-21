package dev.cmarco.weather.data

import java.util.Locale

/**
 * Short display name for a place: "Boulder, CO" in the US (state postal code), otherwise
 * "Paris, France" (city, then country).
 */
fun placeLabel(city: String, region: String?, countryCode: String?): String {
    val cc = countryCode?.uppercase(Locale.ROOT)?.takeIf { it.isNotBlank() } ?: return city
    if (cc == "US") {
        val state = region?.let { UsStates[it.lowercase(Locale.ROOT)] ?: it.takeIf { r -> r.length == 2 }?.uppercase(Locale.ROOT) }
        return if (state != null) "$city, $state" else city
    }
    val country = Locale("", cc).getDisplayCountry(Locale.getDefault()).takeIf { it.isNotBlank() && it != cc } ?: cc
    return "$city, $country"
}

/**
 * Rewrites a name saved in the old "City, Region, CC" form; anything else (including new
 * "City, ST" names, which look like the old two-part form) is returned unchanged.
 */
fun relabel(name: String): String {
    val parts = name.split(", ")
    if (parts.size != 3 || !Regex("[A-Z]{2}").matches(parts[2])) return name
    return placeLabel(parts[0], parts[1], parts[2])
}

internal val UsStates = mapOf(
    "alabama" to "AL", "alaska" to "AK", "arizona" to "AZ", "arkansas" to "AR", "california" to "CA",
    "colorado" to "CO", "connecticut" to "CT", "delaware" to "DE", "district of columbia" to "DC",
    "washington, d.c." to "DC", "florida" to "FL", "georgia" to "GA", "hawaii" to "HI", "idaho" to "ID",
    "illinois" to "IL", "indiana" to "IN", "iowa" to "IA", "kansas" to "KS", "kentucky" to "KY",
    "louisiana" to "LA", "maine" to "ME", "maryland" to "MD", "massachusetts" to "MA", "michigan" to "MI",
    "minnesota" to "MN", "mississippi" to "MS", "missouri" to "MO", "montana" to "MT", "nebraska" to "NE",
    "nevada" to "NV", "new hampshire" to "NH", "new jersey" to "NJ", "new mexico" to "NM", "new york" to "NY",
    "north carolina" to "NC", "north dakota" to "ND", "ohio" to "OH", "oklahoma" to "OK", "oregon" to "OR",
    "pennsylvania" to "PA", "rhode island" to "RI", "south carolina" to "SC", "south dakota" to "SD",
    "tennessee" to "TN", "texas" to "TX", "utah" to "UT", "vermont" to "VT", "virginia" to "VA",
    "washington" to "WA", "west virginia" to "WV", "wisconsin" to "WI", "wyoming" to "WY",
    "puerto rico" to "PR", "guam" to "GU", "american samoa" to "AS", "u.s. virgin islands" to "VI",
    "united states virgin islands" to "VI", "northern mariana islands" to "MP",
)
