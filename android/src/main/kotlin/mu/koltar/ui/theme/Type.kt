package mu.koltar.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Type scale from the design brief. The brief's family is Atkinson Hyperlegible Next; until its
 * font files are added to res/font, the system sans-serif is used. Figures are tabular so
 * times and distances do not jump as they change.
 */
@Immutable
data class KoltarType(
    val manoeuvreDistance: TextStyle,
    val streetName: TextStyle,
    val sheetTitle: TextStyle,
    val arrivalTime: TextStyle,
    val body: TextStyle,
    val bodyStrong: TextStyle,
    val label: TextStyle,
    val button: TextStyle,
)

private val Family = FontFamily.Default
private const val TABULAR = "tnum"

val DefaultKoltarType = KoltarType(
    manoeuvreDistance = TextStyle(fontFamily = Family, fontSize = 44.sp, lineHeight = 48.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = TABULAR),
    streetName = TextStyle(fontFamily = Family, fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold),
    sheetTitle = TextStyle(fontFamily = Family, fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold),
    arrivalTime = TextStyle(fontFamily = Family, fontSize = 28.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = TABULAR),
    body = TextStyle(fontFamily = Family, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Normal),
    bodyStrong = TextStyle(fontFamily = Family, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = TABULAR),
    label = TextStyle(fontFamily = Family, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = TABULAR),
    button = TextStyle(fontFamily = Family, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold),
)
