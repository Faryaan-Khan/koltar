package mu.koltar.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import mu.koltar.R

/**
 * Inter 4, bundled at build time from its official release (see android/build.gradle.kts,
 * ExtractInterFont). Four static weights cover every style in the type scale.
 */
val Inter = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
    Font(R.font.inter_bold, FontWeight.Bold),
)

private const val TABULAR = "tnum"

/** Text styles from [DesignType]. Figures that change (times, distances, speeds) are tabular. */
@Immutable
data class KoltarType(
    val manoeuvreDistance: TextStyle,
    val instruction: TextStyle,
    val etaFigure: TextStyle,
    val speedFigure: TextStyle,
    val sheetTitle: TextStyle,
    /** Page titles of settings and onboarding: the eta-figure size, 28 on a 36 line. */
    val pageTitle: TextStyle,
    val headline: TextStyle,
    val body: TextStyle,
    val secondary: TextStyle,
    val label: TextStyle,
    val caption: TextStyle,
    val roadShield: TextStyle,
    val button: TextStyle,
    val drivingButton: TextStyle,
)

/**
 * A [TextStyle] for [token]. Styles with a maxScale (the driving texts) stop growing at that
 * font scale so the panel stays readable at arm's length; every other style follows the
 * phone's text size freely and wraps. French words hyphenate where Android has a dictionary.
 */
fun TypeToken.toTextStyle(fontScale: Float, languageTag: String, tabular: Boolean = false): TextStyle {
    val cap = maxScale
    val factor = if (cap != null && fontScale > cap) cap / fontScale else 1f
    return TextStyle(
        fontFamily = Inter,
        fontSize = (sizeSp * factor).sp,
        lineHeight = (lineHeightSp * factor).sp,
        fontWeight = FontWeight(weight),
        letterSpacing = trackingEm.em,
        fontFeatureSettings = if (tabular) TABULAR else null,
        localeList = LocaleList(languageTag),
        hyphens = Hyphens.Auto,
        lineBreak = LineBreak.Paragraph,
    )
}

fun koltarType(fontScale: Float, languageTag: String): KoltarType {
    fun TypeToken.style(tabular: Boolean = false) = toTextStyle(fontScale, languageTag, tabular)
    return KoltarType(
        manoeuvreDistance = DesignType.ManoeuvreDistance.style(tabular = true),
        instruction = DesignType.Instruction.style(),
        etaFigure = DesignType.EtaFigure.style(tabular = true),
        speedFigure = DesignType.SpeedFigure.style(tabular = true),
        sheetTitle = DesignType.SheetTitle.style(),
        pageTitle = DesignType.EtaFigure.style().copy(lineHeight = 36.sp),
        headline = DesignType.Headline.style(tabular = true),
        body = DesignType.Body.style(),
        secondary = DesignType.Secondary.style(tabular = true),
        label = DesignType.Label.style(tabular = true),
        caption = DesignType.Caption.style(tabular = true),
        roadShield = DesignType.RoadShield.style(),
        button = DesignType.Button.style(),
        drivingButton = DesignType.DrivingButton.style(),
    )
}
