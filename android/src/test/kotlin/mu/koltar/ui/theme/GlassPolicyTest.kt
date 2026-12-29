package mu.koltar.ui.theme

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GlassPolicyTest {
    private val canBlur = GlassSignals(
        sdkInt = 34,
        windowBlurEnabled = true,
        powerSave = false,
        thermalSevere = false,
        contrastRaised = false,
        solidControls = false,
    )
    private val blurring = canBlur.copy(blurRequested = true)

    @Test fun androidDrawsGlassWithoutBlurByDefault() {
        assertEquals("noBlur", DesignGlass.AndroidDefault)
        assertEquals(GlassMode.NoBlur, GlassPolicy.Default)
        assertEquals(GlassMode.NoBlur, GlassPolicy.mode(canBlur))
        assertEquals(GlassMode.NoBlur, GlassMode.fromToken("anything else"))
        assertEquals(GlassMode.Blur, GlassMode.fromToken("blur"))
        // Once tokens.json makes blur the default, nothing has to ask for it.
        assertEquals(GlassMode.Blur, GlassPolicy.mode(canBlur, default = GlassMode.Blur))
    }

    @Test fun blursOnAndroid12AndLaterOnlyWhenAskedFor() {
        assertEquals(GlassMode.Blur, GlassPolicy.mode(blurring))
        assertEquals(GlassMode.Blur, GlassPolicy.mode(blurring.copy(sdkInt = 31)))
    }

    @Test fun everyFallbackGivesTheSolidTwinWithOrWithoutBlur() {
        for (signals in listOf(canBlur, blurring)) {
            assertEquals(GlassMode.Solid, GlassPolicy.mode(signals.copy(sdkInt = 30)))
            assertEquals(GlassMode.Solid, GlassPolicy.mode(signals.copy(windowBlurEnabled = false)))
            assertEquals(GlassMode.Solid, GlassPolicy.mode(signals.copy(powerSave = true)))
            assertEquals(GlassMode.Solid, GlassPolicy.mode(signals.copy(thermalSevere = true)))
            assertEquals(GlassMode.Solid, GlassPolicy.mode(signals.copy(contrastRaised = true)))
            assertEquals(GlassMode.Solid, GlassPolicy.mode(signals.copy(solidControls = true)))
        }
    }

    @Test fun theMapIsInATextureViewOnlyWhenItIsBlurred() {
        assertTrue(GlassPolicy.mapInTextureView(sdkInt = 31, solidControls = false, blurRequested = true))
        assertFalse(GlassPolicy.mapInTextureView(sdkInt = 34, solidControls = false, blurRequested = false))
        assertFalse(GlassPolicy.mapInTextureView(sdkInt = 30, solidControls = false, blurRequested = true))
        assertFalse(GlassPolicy.mapInTextureView(sdkInt = 34, solidControls = true, blurRequested = true))
        assertTrue(GlassPolicy.mapInTextureView(sdkInt = 34, solidControls = false, blurRequested = false, default = GlassMode.Blur))
    }

    @Test fun glassWithoutBlurIsDenserThanBlurredGlass() {
        for (level in GlassLevel.entries) {
            for (dark in listOf(false, true)) {
                val blurred = glassTint(level, GlassMode.Blur, dark, pressed = false)
                val plain = glassTint(level, GlassMode.NoBlur, dark, pressed = false)
                assertTrue(plain.alpha > blurred.alpha, "$level dark=$dark")
                assertEquals(solidTwin(dark), glassTint(level, GlassMode.Solid, dark, pressed = true))
                assertTrue(glassTint(level, GlassMode.NoBlur, dark, pressed = true).alpha >= plain.alpha)
            }
        }
        assertEquals(0.56f, glassTint(GlassLevel.Clear, GlassMode.NoBlur, dark = false, pressed = false).alpha, 0.005f)
        assertEquals(0.90f, glassTint(GlassLevel.Regular, GlassMode.NoBlur, dark = true, pressed = false).alpha, 0.005f)
        assertEquals(0.06f, DesignGlass.RegularNoBlur.sheen(dark = false).alpha, 0.005f)
        assertEquals(0.04f, DesignGlass.ThickNoBlur.sheen(dark = true).alpha, 0.005f)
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
