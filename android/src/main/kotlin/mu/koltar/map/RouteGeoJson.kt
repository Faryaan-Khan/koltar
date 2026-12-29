package mu.koltar.map

import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import mu.koltar.model.ClosureZone
import mu.koltar.model.LatLng
import mu.koltar.model.RouteChoice

/** West, south, east, north in degrees. */
data class Bounds(val west: Double, val south: Double, val east: Double, val north: Double)

/** GeoJSON and geometry helpers for drawing routes in the preview. */
object RouteGeoJson {
    const val PROP_INDEX = "idx"
    const val PROP_SELECTED = "selected"
    const val PROP_BEARING = "bearing"
    const val PROP_ID = "id"

    /**
     * One LineString feature per route with `idx` and `selected` properties. The selected route
     * comes last so the map draws it on top of the alternates.
     */
    fun routes(routes: List<RouteChoice>, selected: Int): String = buildJsonObject {
        put("type", "FeatureCollection")
        putJsonArray("features") {
            routes.filter { it.geometry.size >= 2 }
                .sortedBy { if (it.index == selected) 1 else 0 }
                .forEach { route ->
                    add(buildJsonObject {
                        put("type", "Feature")
                        putJsonObject("properties") {
                            put(PROP_INDEX, route.index)
                            put(PROP_SELECTED, route.index == selected)
                        }
                        putJsonObject("geometry") {
                            put("type", "LineString")
                            put("coordinates", buildJsonArray {
                                route.geometry.forEach { p ->
                                    add(buildJsonArray {
                                        add(JsonPrimitive(p.lng))
                                        add(JsonPrimitive(p.lat))
                                    })
                                }
                            })
                        }
                    })
                }
        }
    }.toString()

    /**
     * One Polygon feature per closure, with its `id`. Rings are closed here if the server left
     * them open; a ring with fewer than three distinct corners is skipped.
     */
    fun closures(zones: List<ClosureZone>): String = buildJsonObject {
        put("type", "FeatureCollection")
        putJsonArray("features") {
            zones.forEach { zone ->
                if (zone.ring.distinct().size < 3) return@forEach
                val ring = if (zone.ring.first() == zone.ring.last()) zone.ring else zone.ring + zone.ring.first()
                add(buildJsonObject {
                    put("type", "Feature")
                    putJsonObject("properties") { put(PROP_ID, zone.id) }
                    putJsonObject("geometry") {
                        put("type", "Polygon")
                        put("coordinates", buildJsonArray {
                            add(buildJsonArray {
                                ring.forEach { p ->
                                    add(buildJsonArray {
                                        add(JsonPrimitive(p.lng))
                                        add(JsonPrimitive(p.lat))
                                    })
                                }
                            })
                        })
                    }
                })
            }
        }
    }.toString()

    /** A Point FeatureCollection, for the destination marker. */
    fun point(position: LatLng): String = pointCollection(position, null)

    /** The location puck: a point with the heading in degrees clockwise from north. */
    fun puck(position: LatLng, bearing: Float): String = pointCollection(position, bearing)

    private fun pointCollection(position: LatLng, bearing: Float?): String = buildJsonObject {
        put("type", "FeatureCollection")
        putJsonArray("features") {
            add(buildJsonObject {
                put("type", "Feature")
                putJsonObject("properties") {
                    if (bearing != null) put(PROP_BEARING, bearing)
                }
                putJsonObject("geometry") {
                    put("type", "Point")
                    put("coordinates", buildJsonArray {
                        add(JsonPrimitive(position.lng))
                        add(JsonPrimitive(position.lat))
                    })
                }
            })
        }
    }.toString()

    fun bounds(lines: List<List<LatLng>>): Bounds? {
        val points = lines.flatten()
        if (points.isEmpty()) return null
        var west = points[0].lng
        var east = west
        var south = points[0].lat
        var north = south
        for (p in points) {
            west = min(west, p.lng)
            east = max(east, p.lng)
            south = min(south, p.lat)
            north = max(north, p.lat)
        }
        return Bounds(west, south, east, north)
    }

    /**
     * Where to pin a route's time label. The selected route gets the point halfway along its
     * coordinates; an alternate gets the point of its middle half that lies furthest from the
     * selected route, so the two labels do not sit on top of each other.
     */
    fun labelAnchor(route: RouteChoice, selectedRoute: RouteChoice?): LatLng? {
        val line = route.geometry
        if (line.isEmpty()) return null
        if (selectedRoute == null || selectedRoute.index == route.index || selectedRoute.geometry.isEmpty()) {
            return line[line.size / 2]
        }
        val other = sample(selectedRoute.geometry, 200)
        val from = line.size / 4
        val to = max(from + 1, line.size * 3 / 4)
        var best = line[line.size / 2]
        var bestDistance = -1.0
        for (i in from until min(to, line.size)) {
            val d = other.minOf { approxMetres(line[i], it) }
            if (d > bestDistance) {
                bestDistance = d
                best = line[i]
            }
        }
        return best
    }

    private fun sample(line: List<LatLng>, maxPoints: Int): List<LatLng> {
        if (line.size <= maxPoints) return line
        val step = line.size.toDouble() / maxPoints
        return List(maxPoints) { line[(it * step).toInt()] }
    }

    /** Equirectangular distance; good to a few metres across an island the size of Mauritius. */
    private fun approxMetres(a: LatLng, b: LatLng): Double {
        val metresPerDegree = 111_320.0
        val x = (a.lng - b.lng) * cos(Math.toRadians((a.lat + b.lat) / 2.0)) * metresPerDegree
        val y = (a.lat - b.lat) * metresPerDegree
        return kotlin.math.sqrt(x * x + y * y)
    }
}
