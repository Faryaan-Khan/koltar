package mu.koltar.shared.search

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import mu.koltar.shared.geo.Geo
import mu.koltar.shared.geo.GeoPoint
import mu.koltar.shared.i18n.AppLanguage
import mu.koltar.shared.i18n.LocalizedText

/**
 * A place from the bundled alias list (`data/aliases.json`): names people use locally that the
 * map data lacks or spells differently, such as a mall known by its short name.
 */
@Serializable
data class LocalPlace(
    val id: String,
    val names: LocalizedText,
    val aliases: List<String> = emptyList(),
    val lat: Double,
    val lng: Double,
    val kind: String? = null,
) {
    val position: GeoPoint get() = GeoPoint(lat, lng)
}

/** Loads the alias list and matches typed text against it. */
object LocalPlaces {
    private val json = Json { ignoreUnknownKeys = true }

    /** Reads the JSON array. Throws [IllegalArgumentException] when the text is not a valid list. */
    fun parse(jsonText: String): List<LocalPlace> {
        val list = try {
            json.decodeFromString(ListSerializer(LocalPlace.serializer()), jsonText)
        } catch (e: kotlinx.serialization.SerializationException) {
            throw IllegalArgumentException("alias list: ${e.message}", e)
        }
        list.forEach { p ->
            require(p.id.isNotBlank()) { "alias list: blank id" }
            require(p.lat in -90.0..90.0 && p.lng in -180.0..180.0) { "alias list: ${p.id} has no valid position" }
        }
        return list
    }

    /**
     * Places whose name or alias matches [text], best first: a whole match, then names starting
     * with the text, then names with a word starting with it. Accents and case are ignored.
     */
    fun match(places: List<LocalPlace>, text: String, near: GeoPoint?): List<LocalPlace> {
        val q = normalise(text)
        if (q.isEmpty()) return emptyList()
        return places
            .map { p -> p to score(p, q) }
            .filter { it.second > 0 }
            .sortedWith(
                compareByDescending<Pair<LocalPlace, Int>> { it.second }
                    .thenBy { (p, _) -> near?.let { Geo.distance(it, p.position) } ?: 0.0 }
                    .thenBy { it.first.id },
            )
            .map { it.first }
    }

    fun toPlace(p: LocalPlace, language: AppLanguage): Place = Place(p.names.get(language), "", p.position)

    private fun score(p: LocalPlace, q: String): Int {
        val candidates = (listOf(p.names.en, p.names.fr) + p.aliases).map(::normalise).filter { it.isNotEmpty() }
        return candidates.maxOfOrNull { c ->
            when {
                c == q -> 3
                c.startsWith(q) -> 2
                c.split(' ').any { it.startsWith(q) } -> 1
                else -> 0
            }
        } ?: 0
    }

    /** Lower case, accents removed, punctuation turned into spaces, spaces collapsed. */
    internal fun normalise(s: String): String {
        val sb = StringBuilder(s.length)
        for (ch in s.lowercase()) {
            val base = ACCENTS[ch] ?: ch.toString()
            for (c in base) sb.append(if (c.isLetterOrDigit()) c else ' ')
        }
        return sb.toString().split(' ').filter { it.isNotEmpty() }.joinToString(" ")
    }

    private val ACCENTS: Map<Char, String> = buildMap {
        "àáâãäå".forEach { put(it, "a") }
        "èéêë".forEach { put(it, "e") }
        "ìíîï".forEach { put(it, "i") }
        "òóôõö".forEach { put(it, "o") }
        "ùúûü".forEach { put(it, "u") }
        "ýÿ".forEach { put(it, "y") }
        put('ç', "c")
        put('ñ', "n")
        put('œ', "oe")
        put('æ', "ae")
        put('’', "")
        put('\'', "")
    }
}
