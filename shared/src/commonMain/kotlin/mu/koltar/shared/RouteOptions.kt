package mu.koltar.shared

import kotlin.experimental.ExperimentalObjCName
import kotlin.native.ObjCName
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import mu.koltar.shared.i18n.AppLanguage

/**
 * Valhalla costing models the app offers. [wireId] is Valhalla's own name for the model.
 *
 * Swift sees [AUTO] as `Costing.car`, since `auto` is a C keyword that the Objective-C header
 * would otherwise rename; [RouteOptions.car], [RouteOptions.motorcycle] and [RouteOptions.bus]
 * return the same values.
 */
@OptIn(ExperimentalObjCName::class)
enum class Costing(val wireId: String) {
    @ObjCName("car")
    AUTO("auto"),
    MOTORCYCLE("motorcycle"),
    BUS("bus");

    companion object {
        /** For a saved setting; anything unknown falls back to [AUTO]. */
        fun fromWireId(id: String?): Costing = entries.firstOrNull { it.wireId == id } ?: AUTO
    }
}

/** Valhalla narrative language for the app language. */
val AppLanguage.valhallaLanguage: String
    get() = when (this) {
        AppLanguage.EN -> "en-GB"
        AppLanguage.FR -> "fr-FR"
    }

/**
 * Extra fields for the Valhalla `/route` request that Ferrostar's Valhalla adapter sends. The
 * adapter adds `locations`, `costing`, `format: "osrm"` and the banner and voice instruction
 * flags itself; these options are merged next to them:
 * ```
 * {"costing_options":{"auto":{}},
 *  "directions_options":{"language":"fr-FR","units":"kilometers"},
 *  "alternates":2}
 * ```
 * Closures are not sent: the routing gateway adds every active closure and flooded road to each
 * request itself. The app fetches closures only to draw them on the map.
 */
object RouteOptions {
    const val UNITS = "kilometers"
    const val ALTERNATES = 2

    /** [Costing.AUTO], under a name Swift can use as is. */
    val car: Costing get() = Costing.AUTO

    /** [Costing.MOTORCYCLE]. */
    val motorcycle: Costing get() = Costing.MOTORCYCLE

    /** [Costing.BUS]. */
    val bus: Costing get() = Costing.BUS

    fun valhallaOptionsJson(language: AppLanguage, costing: Costing): String =
        valhallaOptions(language, costing).toString()

    /** The profile name Ferrostar's Valhalla adapter takes: `auto`, `motorcycle` or `bus`. */
    fun costingName(costing: Costing): String = costing.wireId

    internal fun valhallaOptions(language: AppLanguage, costing: Costing): JsonObject =
        buildJsonObject {
            putJsonObject("costing_options") { putJsonObject(costing.wireId) {} }
            putJsonObject("directions_options") {
                put("language", language.valhallaLanguage)
                put("units", UNITS)
            }
            put("alternates", ALTERNATES)
        }
}
