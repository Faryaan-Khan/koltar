package mu.koltar.ui.theme

import androidx.compose.ui.graphics.toArgb
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DesignTokensTest {
    @Test fun composeSpringsSettleWithTheIosResponse() {
        // motion.md: stiffness = (2 pi / response)^2 with mass 1, so both phones settle together.
        for (spring in listOf(DesignMotion.Snappy, DesignMotion.Standard, DesignMotion.Morph, DesignMotion.Confirm, DesignMotion.Driving)) {
            val expected = (2 * PI / spring.iosResponse).pow(2)
            assertTrue(abs(spring.stiffness - expected) / expected < 0.02, "stiffness ${spring.stiffness} for response ${spring.iosResponse}")
        }
    }

    @Test fun nothingOvershootsWhileDriving() {
        assertEquals(1f, DesignMotion.Driving.dampingRatio)
    }

    @Test fun glassTintsCarryTheirOpacity() {
        assertEquals(0.45f, DesignGlass.Clear.light.alpha, 0.005f)
        assertEquals(0.80f, DesignGlass.Regular.light.alpha, 0.005f)
        assertEquals(0.92f, DesignGlass.Thick.dark.alpha, 0.005f)
        assertEquals(1f, DesignGlass.Solid.light.alpha)
    }

    @Test fun thePaintYellowIsTheDesignTeams() {
        assertEquals(0xFFF2B728.toInt(), DesignColors.PaintYellow.toArgb())
    }
}
