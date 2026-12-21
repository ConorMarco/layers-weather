package dev.cmarco.weather.data

import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale

/*
 * Open-Meteo's geocoder only matches place names: "york sc" finds nothing, and although
 * "york, sc" works, "paris, fr" and "washington, dc" don't. So the app splits off the state or
 * country itself, searches for the name, and filters the results.
 */

/**
 * A search split into the place [name] and the state or country it should be [within], if any.
 * [explicit] is true when the user separated them with a comma, rather than the region being
 * recognised from the last words.
 */
data class PlaceQuery(val name: String, val within: String?, val explicit: Boolean)

/** One geocoder result. */
data class GeoResult(
    val id: Long,
    val name: String,
    val lat: Double,
    val lon: Double,
    val admin1: String?,
    val countryCode: String?,
    val country: String?,
    val featureCode: String?,
) {
    fun toPlace() = Place(placeLabel(name, admin1, countryCode), lat, lon)
}

fun parseGeoResults(json: String): List<GeoResult> {
    val results = JSONObject(json).optJSONArray("results") ?: return emptyList()
    return (0 until results.length()).map { i ->
        val r = results.getJSONObject(i)
        GeoResult(
            id = r.optLong("id"),
            name = r.optString("name"),
            lat = r.getDouble("latitude"),
            lon = r.getDouble("longitude"),
            admin1 = r.optString("admin1").ifBlank { null },
            countryCode = r.optString("country_code").ifBlank { null },
            country = r.optString("country").ifBlank { null },
            featureCode = r.optString("feature_code").ifBlank { null },
        )
    }
}

/**
 * Splits "York, SC", "york sc" or "paris france" into name and region. Without a comma, the last
 * one to three words count as the region only if they name a known state or country.
 */
fun parsePlaceQuery(query: String): PlaceQuery {
    val q = query.trim().replace(Regex("\\s+"), " ")
    val comma = q.lastIndexOf(',')
    if (comma >= 0) {
        val name = q.substring(0, comma).trim().trimEnd(',').trim()
        val within = q.substring(comma + 1).trim()
        if (name.isNotEmpty()) return PlaceQuery(name, within.ifEmpty { null }, explicit = within.isNotEmpty())
    }
    val words = q.split(' ')
    for (n in minOf(3, words.size - 1) downTo 1) {
        val within = words.takeLast(n).joinToString(" ")
        if (Regions.isKnown(within)) return PlaceQuery(words.dropLast(n).joinToString(" "), within, explicit = false)
    }
    return PlaceQuery(q, null, explicit = false)
}

/** The name to search for, plus the spelled-out form if it uses "ft", "mt" or "st". */
fun nameVariants(name: String): List<String> {
    val expanded = name.split(' ').joinToString(" ") { Abbreviations[norm(it)] ?: it }
    return if (norm(expanded) == norm(name)) listOf(name) else listOf(name, expanded)
}

/**
 * Keeps the results [within] the region (all of them if there is none), then orders them: exact
 * name matches first, then towns before airports, parks and the like, otherwise as the geocoder
 * ranked them. Duplicates are dropped.
 */
fun rankResults(results: List<GeoResult>, name: String, within: String?): List<GeoResult> {
    val wanted = spelledOut(name)
    return results
        .distinctBy { if (it.id != 0L) it.id else it.lat to it.lon }
        .filter { within == null || Regions.contains(within, it) }
        .withIndex()
        .sortedWith(
            compareBy(
                { if (spelledOut(it.value.name) == wanted) 0 else 1 },
                { if (it.value.featureCode?.startsWith("PPL") == true) 0 else 1 },
                { it.index },
            )
        )
        .map { it.value }
}

private val Abbreviations = mapOf("ft" to "Fort", "mt" to "Mount", "st" to "Saint")

/** Lower case, without accents or dots, with hyphens as spaces: "Mt. Saint-Louis" -> "mt saint louis". */
internal fun norm(s: String): String =
    Normalizer.normalize(s, Normalizer.Form.NFD)
        .replace(Regex("\\p{M}"), "")
        .lowercase(Locale.ROOT)
        .replace(Regex("[.']"), "")
        .replace(Regex("[-_,]"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()

/** [norm], with "ft", "mt" and "st" spelled out, for comparing names. */
private fun spelledOut(s: String) = norm(s).split(' ').joinToString(" ") { w -> Abbreviations[w]?.lowercase(Locale.ROOT) ?: w }

private object Regions {
    private val countryAliases = mapOf(
        "usa" to "US", "us" to "US", "united states of america" to "US", "america" to "US",
        "uk" to "GB", "britain" to "GB", "great britain" to "GB", "england" to "GB", "scotland" to "GB",
        "wales" to "GB", "northern ireland" to "GB",
    )

    /** Country names (in English and the phone's language) and ISO codes -> ISO code. */
    private val countries: Map<String, String> by lazy {
        val m = HashMap<String, String>()
        for (cc in Locale.getISOCountries()) {
            m[norm(cc)] = cc
            for (lang in listOf(Locale.ENGLISH, Locale.getDefault())) {
                Locale("", cc).getDisplayCountry(lang).takeIf { it.isNotBlank() }?.let { m[norm(it)] = cc }
            }
        }
        m + countryAliases
    }

    /** State and province codes, by country, keyed by normalised full name. */
    private val adminCodes: Map<String, Map<String, String>> by lazy {
        mapOf(
            "US" to UsStates.mapKeys { norm(it.key) },
            "CA" to CaProvinces.mapKeys { norm(it.key) },
            "AU" to AuStates.mapKeys { norm(it.key) },
        )
    }

    private val adminNamesAndCodes: Set<String> by lazy {
        adminCodes.values.flatMap { m -> m.keys + m.values.map(::norm) }.toSet()
    }

    fun isKnown(region: String): Boolean = norm(region).let { it in countries || it in adminNamesAndCodes }

    fun contains(region: String, r: GeoResult): Boolean {
        val q = norm(region)
        if (q.isEmpty()) return true
        val cc = r.countryCode?.uppercase(Locale.ROOT)
        if (cc != null && countries[q] == cc) return true
        if (r.country != null && norm(r.country) == q) return true
        val admin = r.admin1?.let(::norm) ?: return false
        if (admin == q) return true
        if (q.length >= 4 && admin.startsWith(q)) return true // "Ile-de-France Region"
        val code = cc?.let { adminCodes[it] }?.get(admin)
        return code != null && norm(code) == q
    }
}

private val CaProvinces = mapOf(
    "alberta" to "AB", "british columbia" to "BC", "manitoba" to "MB", "new brunswick" to "NB",
    "newfoundland and labrador" to "NL", "nova scotia" to "NS", "ontario" to "ON",
    "prince edward island" to "PE", "quebec" to "QC", "saskatchewan" to "SK",
    "northwest territories" to "NT", "nunavut" to "NU", "yukon" to "YT",
)

private val AuStates = mapOf(
    "new south wales" to "NSW", "victoria" to "VIC", "queensland" to "QLD", "south australia" to "SA",
    "western australia" to "WA", "tasmania" to "TAS", "northern territory" to "NT",
    "australian capital territory" to "ACT",
)
