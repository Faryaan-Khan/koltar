package mu.koltar.ui.theme

/**
 * How glass is drawn: blurring the map behind it, as tinted glass without blur, or as its solid
 * twin. All three share shape, edge and shadow, so nothing moves when the mode changes.
 */
enum class GlassMode {
    Blur,
    NoBlur,
    Solid,
    ;

    companion object {
        /** The mode a tokens.json `glass.android.default` value names; anything unknown draws without blur. */
        fun fromToken(value: String): GlassMode = if (value == "blur") Blur else NoBlur
    }
}

/** What the phone says about blur right now (materials.md, Fallback: solid). */
data class GlassSignals(
    val sdkInt: Int,
    /** WindowManager.isCrossWindowBlurEnabled: off in battery saver, with "Allow window-level blurs" off, or on GPUs that cannot blur. */
    val windowBlurEnabled: Boolean,
    val powerSave: Boolean,
    /** Thermal status SEVERE or worse. */
    val thermalSevere: Boolean,
    /** Android 14 contrast level above 0. */
    val contrastRaised: Boolean,
    /** The in-app setting Map display > Solid controls. */
    val solidControls: Boolean,
    /**
     * Blur asked for by the in-app blur setting or the build's debug flag. Until Haze over the
     * MapLibre TextureView has been measured on phones, glass blurs only when this is on.
     */
    val blurRequested: Boolean = false,
)

object GlassPolicy {
    /** Backdrop blur needs Android 12 (API 31). */
    const val MIN_BLUR_SDK = 31

    /** tokens.json `glass.android.default`: tinted glass without blur for now. */
    val Default: GlassMode = GlassMode.fromToken(DesignGlass.AndroidDefault)

    /**
     * The solid twin whenever materials.md's fallback triggers hold; otherwise blur when it was
     * asked for (or is the default), else glass without blur.
     */
    fun mode(s: GlassSignals, default: GlassMode = Default): GlassMode = when {
        s.sdkInt < MIN_BLUR_SDK -> GlassMode.Solid
        s.solidControls || s.contrastRaised || s.powerSave || s.thermalSevere || !s.windowBlurEnabled -> GlassMode.Solid
        s.blurRequested || default == GlassMode.Blur -> GlassMode.Blur
        else -> GlassMode.NoBlur
    }

    /**
     * Whether the map should be drawn in a TextureView so Haze can blur it. Decided once per map,
     * because switching recreates the map view: only when blur may be used, on phones that can
     * blur and when the driver has not asked for solid controls. Battery saver and heat switch
     * the glass to solid without recreating the map. Without blur the map stays in the cheaper
     * SurfaceView.
     */
    fun mapInTextureView(sdkInt: Int, solidControls: Boolean, blurRequested: Boolean, default: GlassMode = Default): Boolean =
        sdkInt >= MIN_BLUR_SDK && !solidControls && (blurRequested || default == GlassMode.Blur)
}

/**
 * Keeps a control raised for at least [holdMs] after the busy map under it has gone, so the glass
 * does not flicker while the map pans (materials.md, legibility rule).
 */
class RaisedHold(private val holdMs: Long = 2_000) {
    private var lastBusyAt: Long? = null

    fun update(busy: Boolean, nowMs: Long): Boolean {
        if (busy) lastBusyAt = nowMs
        val last = lastBusyAt ?: return false
        return busy || nowMs - last < holdMs
    }
}
