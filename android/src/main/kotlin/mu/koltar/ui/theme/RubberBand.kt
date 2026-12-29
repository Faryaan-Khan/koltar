package mu.koltar.ui.theme

import kotlin.math.abs
import kotlin.math.sign

/** Rubber band past the edge of anything that drags or scrolls (motion.md). */
object RubberBand {
    /**
     * How far content moves when the finger is [overshoot] past the edge of a view [dimension]
     * long along the drag: (1 - 1 / (x * 0.55 / d + 1)) * d, with the sign of the overshoot.
     * It never reaches [dimension], however far the finger goes.
     */
    fun offset(overshoot: Float, dimension: Float, coefficient: Float = DesignMotion.RubberBandCoefficient): Float {
        if (dimension <= 0f || overshoot == 0f) return 0f
        val x = abs(overshoot)
        return (1f - 1f / (x * coefficient / dimension + 1f)) * dimension * sign(overshoot)
    }

    /**
     * Gives back the part of a [delta] that moves an existing [pull] toward zero: the new pull and
     * the delta used. A delta in the same direction as the pull is not used here.
     */
    fun relax(pull: Float, delta: Float): Pair<Float, Float> {
        if (pull == 0f || delta == 0f || sign(pull) == sign(delta)) return pull to 0f
        val newPull = if (abs(delta) >= abs(pull)) 0f else pull + delta
        return newPull to (newPull - pull)
    }
}
