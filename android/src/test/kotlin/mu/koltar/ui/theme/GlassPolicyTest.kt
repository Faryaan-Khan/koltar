package mu.koltar.ui.theme

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GlassPolicyTest {
    private val blurring = GlassSignals(
        sdkInt = 34,
        windowBlurEnabled = true,
        powerSave = false,
        thermalSevere = false,
        contrastRaised = false,
        solidControls = false,
    )

    @Test fun blursOnAndroid12AndLaterWhenNothingSaysOtherwise() {
        assertEquals(GlassMode.Blur, GlassPolicy.mode(blurring))
        assertEquals(GlassMode.Blur, GlassPolicy.mode(blurring.copy(sdkInt = 31)))
    }

    @Test fun everyFallbackGivesTheSolidTwin() {
        assertEquals(GlassMode.Solid, GlassPolicy.mode(blurring.copy(sdkInt = 30)))
        assertEquals(GlassMode.Solid, GlassPolicy.mode(blurring.copy(windowBlurEnabled = false)))
        assertEquals(GlassMode.Solid, GlassPolicy.mode(blurring.copy(powerSave = true)))
        assertEquals(GlassMode.Solid, GlassPolicy.mode(blurring.copy(thermalSevere = true)))
        assertEquals(GlassMode.Solid, GlassPolicy.mode(blurring.copy(contrastRaised = true)))
        assertEquals(GlassMode.Solid, GlassPolicy.mode(blurring.copy(solidControls = true)))
    }

    @Test fun theMapIsInATextureViewOnlyWhenItCanBeBlurred() {
        assertTrue(GlassPolicy.mapInTextureView(sdkInt = 31, solidControls = false))
        assertFalse(GlassPolicy.mapInTextureView(sdkInt = 30, solidControls = false))
        assertFalse(GlassPolicy.mapInTextureView(sdkInt = 34, solidControls = true))
    }

    @Test fun aRaisedControlStaysRaisedForTwoSeconds() {
        val hold = RaisedHold(holdMs = 2_000)
        assertFalse(hold.update(busy = false, nowMs = 0))
        assertTrue(hold.update(busy = true, nowMs = 1_000))
        assertTrue(hold.update(busy = false, nowMs = 2_500))
        assertTrue(hold.update(busy = false, nowMs = 2_999))
        assertFalse(hold.update(busy = false, nowMs = 3_000))
    }

    @Test fun busyGlassStepsUpOneLevelAndStopsAtThick() {
        assertEquals(GlassLevel.Regular, GlassLevel.Clear.up())
        assertEquals(GlassLevel.Thick, GlassLevel.Regular.up())
        assertEquals(GlassLevel.Thick, GlassLevel.Thick.up())
    }
}
