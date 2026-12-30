package mu.koltar.shared.routing

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The road each step of a route is on, as the apps show it. OSRM answers put a road's number
 * in `ref` and leave `name` empty for roads known only by number, such as the M1, and
 * Ferrostar's step keeps only the name. These helpers read the number back from the answer.
 */
object StepRoads {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * The step's name, or its ref when the name is empty. A ref holding several numbers
     * ("M1;A3") is written "M1 / A3". Empty when the step has neither.
     */
    fun display(name: String?, ref: String?): String {
        val n = name?.trim().orEmpty()
        if (n.isNotEmpty()) return n
        return ref.orEmpty().split(';').map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" / ")
    }

    /**
     * For each route of an OSRM answer, in order, the [display] road of every step across its
     * legs, in the order Ferrostar lists them. Empty when [body] is not an OSRM answer.
     */
    fun fromOsrm(body: String): List<List<String>> {
        val root = try {
            json.parseToJsonElement(body) as? JsonObject
        } catch (e: IllegalArgumentException) {
            null
        } ?: return emptyList()
        val routes = root["routes"] as? JsonArray ?: return emptyList()
        return routes.map { route ->
            val legs = (route as? JsonObject)?.get("legs") as? JsonArray ?: JsonArray(emptyList())
            legs.flatMap { leg ->
                val steps = (leg as? JsonObject)?.get("steps") as? JsonArray ?: JsonArray(emptyList())
                steps.map { step ->
                    val s = step as? JsonObject
                    display(s?.text("name"), s?.text("ref"))
                }
            }
        }
    }

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
}
