package mu.koltar.ui.icons

import android.annotation.SuppressLint
import android.content.Context
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.AltRoute
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AddLocationAlt
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.CarCrash
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Cyclone
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Directions
import androidx.compose.material.icons.rounded.DirectionsBus
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.DoNotDisturbOn
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.ForkLeft
import androidx.compose.material.icons.rounded.ForkRight
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.LocalGasStation
import androidx.compose.material.icons.rounded.LocalHospital
import androidx.compose.material.icons.rounded.LocalParking
import androidx.compose.material.icons.rounded.LocalPharmacy
import androidx.compose.material.icons.rounded.LocalPolice
import androidx.compose.material.icons.rounded.LocationCity
import androidx.compose.material.icons.rounded.LocationOff
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Merge
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Phone
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.Restaurant
import androidx.compose.material.icons.rounded.RoundaboutLeft
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.ShoppingBag
import androidx.compose.material.icons.rounded.ShoppingCart
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SportsScore
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material.icons.rounded.Straight
import androidx.compose.material.icons.rounded.Traffic
import androidx.compose.material.icons.rounded.Train
import androidx.compose.material.icons.rounded.TurnLeft
import androidx.compose.material.icons.rounded.TurnRight
import androidx.compose.material.icons.rounded.TurnSharpLeft
import androidx.compose.material.icons.rounded.TurnSharpRight
import androidx.compose.material.icons.rounded.TurnSlightLeft
import androidx.compose.material.icons.rounded.TurnSlightRight
import androidx.compose.material.icons.rounded.UTurnRight
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.Water
import androidx.compose.material.icons.rounded.Work
import androidx.compose.material.icons.rounded.WrongLocation
import androidx.compose.material.icons.rounded.ZoomOutMap
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import mu.koltar.ui.theme.DesignColors

/**
 * Every glyph the app draws, named by its file in design/icons. When the build has converted
 * design/icons into drawables (android/build.gradle.kts, ConvertDesignIcons), the design glyph is
 * drawn; until then a Material icon of the same meaning stands in. Screens never name a drawable
 * or a Material icon directly.
 */
enum class KoltarIcon(val file: String, internal val placeholder: () -> ImageVector) {
    Report("report", { Icons.Rounded.Warning }),
    Locate("locate", { Icons.Rounded.MyLocation }),
    Close("close", { Icons.Rounded.Close }),
    Back("back", { Icons.AutoMirrored.Rounded.ArrowBack }),
    Search("search", { Icons.Rounded.Search }),
    Layers("layers", { Icons.Rounded.Layers }),
    Menu("menu", { Icons.Rounded.Menu }),
    Home("home", { Icons.Rounded.Home }),
    Work("work", { Icons.Rounded.Work }),
    Recent("recent", { Icons.Rounded.History }),
    Star("star", { Icons.Rounded.StarOutline }),
    Plus("plus", { Icons.Rounded.Add }),
    VolumeOn("volume-on", { Icons.AutoMirrored.Rounded.VolumeUp }),
    VolumeOff("volume-off", { Icons.AutoMirrored.Rounded.VolumeOff }),
    Settings("settings", { Icons.Rounded.Settings }),
    ChevronRight("chevron-right", { Icons.AutoMirrored.Rounded.KeyboardArrowRight }),
    Check("check", { Icons.Rounded.Check }),
    ListView("list", { Icons.AutoMirrored.Rounded.List }),
    MapView("map", { Icons.Rounded.Map }),
    Overview("overview", { Icons.Rounded.ZoomOutMap }),
    Help("help", { Icons.AutoMirrored.Rounded.HelpOutline }),
    Info("info", { Icons.Rounded.Info }),
    Language("language", { Icons.Rounded.Language }),
    Petrol("petrol", { Icons.Rounded.LocalGasStation }),
    Parking("parking", { Icons.Rounded.LocalParking }),
    Hospital("hospital", { Icons.Rounded.LocalHospital }),
    Pharmacy("pharmacy", { Icons.Rounded.LocalPharmacy }),
    Supermarket("supermarket", { Icons.Rounded.ShoppingCart }),
    Food("food", { Icons.Rounded.Restaurant }),
    PlacePin("place-pin", { Icons.Rounded.Place }),
    Bus("bus", { Icons.Rounded.DirectionsBus }),
    Town("town", { Icons.Rounded.LocationCity }),
    Roundabout("roundabout", { Icons.Rounded.RoundaboutLeft }),
    ShoppingBag("shopping-bag", { Icons.Rounded.ShoppingBag }),
    Share("share", { Icons.Rounded.Share }),
    Phone("phone", { Icons.Rounded.Phone }),
    Copy("copy", { Icons.Rounded.ContentCopy }),
    Trash("trash", { Icons.Rounded.Delete }),
    Pencil("pencil", { Icons.Rounded.Edit }),
    More("more", { Icons.Rounded.MoreHoriz }),
    Calendar("calendar", { Icons.Rounded.CalendarToday }),
    Clock("clock", { Icons.Rounded.Schedule }),
    Flag("flag", { Icons.Rounded.Flag }),
    DriveHere("drive-here", { Icons.Rounded.Directions }),
    NoSignal("no-signal", { Icons.Rounded.CloudOff }),
    LocationOff("location-off", { Icons.Rounded.LocationOff }),
    Lock("lock", { Icons.Rounded.Lock }),
    Gauge("gauge", { Icons.Rounded.Speed }),
    Bell("bell", { Icons.Rounded.Notifications }),
    MapIssue("map-issue", { Icons.Rounded.WrongLocation }),
    AppIssue("app-issue", { Icons.Rounded.BugReport }),
    AddStop("add-stop", { Icons.Rounded.AddLocationAlt }),
    AlternativeRoutes("alternative-routes", { Icons.AutoMirrored.Rounded.AltRoute }),
    Cyclone("cyclone", { Icons.Rounded.Cyclone }),
    LocationPuck("location-puck", { PlaceholderPuck }),
    ReportJam("report-jam", { Icons.Rounded.DirectionsCar }),
    ReportPolice("report-police", { Icons.Rounded.LocalPolice }),
    ReportAccident("report-accident", { Icons.Rounded.CarCrash }),
    ReportHazard("report-hazard", { Icons.Rounded.Warning }),
    ReportFlood("report-flood", { Icons.Rounded.Water }),
    ReportClosed("report-closed", { Icons.Rounded.DoNotDisturbOn }),
    ReportSignal("report-signal", { Icons.Rounded.Traffic }),
    SpeedCamera("speed-camera", { Icons.Rounded.CameraAlt }),
    LevelCrossing("level-crossing", { Icons.Rounded.Train }),
    TurnLeft("turn-left", { Icons.Rounded.TurnLeft }),
    TurnRight("turn-right", { Icons.Rounded.TurnRight }),
    SlightLeft("slight-left", { Icons.Rounded.TurnSlightLeft }),
    SlightRight("slight-right", { Icons.Rounded.TurnSlightRight }),
    SharpLeft("sharp-left", { Icons.Rounded.TurnSharpLeft }),
    SharpRight("sharp-right", { Icons.Rounded.TurnSharpRight }),
    Straight("straight", { Icons.Rounded.Straight }),
    UTurn("uturn", { Icons.Rounded.UTurnRight }),
    KeepLeft("keep-left", { Icons.Rounded.ForkLeft }),
    KeepRight("keep-right", { Icons.Rounded.ForkRight }),
    Merge("merge", { Icons.Rounded.Merge }),
    Arrive("arrive", { Icons.Rounded.SportsScore }),
    RoundaboutExit1("roundabout-exit-1", { Icons.Rounded.RoundaboutLeft }),
    RoundaboutExit2("roundabout-exit-2", { Icons.Rounded.RoundaboutLeft }),
    RoundaboutExit3("roundabout-exit-3", { Icons.Rounded.RoundaboutLeft }),
    RoundaboutExit4("roundabout-exit-4", { Icons.Rounded.RoundaboutLeft }),
    RoundaboutExit5("roundabout-exit-5", { Icons.Rounded.RoundaboutLeft });

    /** The drawable name ConvertDesignIcons gives this file. */
    val drawableName: String
        get() {
            val name = file.replace('-', '_')
            return if (file in MANOEUVRE_FILES || file.startsWith("roundabout-exit-")) "ic_nav_$name" else "ic_$name"
        }

    private companion object {
        val MANOEUVRE_FILES = setOf(
            "turn-left", "turn-right", "slight-left", "slight-right", "sharp-left", "sharp-right",
            "straight", "uturn", "keep-left", "keep-right", "merge", "arrive",
        )
    }
}

/** The report badges and map pins, which keep their own colours. */
enum class KoltarBadge(val file: String, val fill: Color, val glyphColor: Color, val glyph: KoltarIcon) {
    Jam("badge-jam", DesignColors.TrafficSlow, DesignColors.Koltar900, KoltarIcon.ReportJam),
    Police("badge-police", DesignColors.ReportPolice, DesignColors.White, KoltarIcon.ReportPolice),
    Accident("badge-accident", DesignColors.Flamboyant, DesignColors.White, KoltarIcon.ReportAccident),
    Hazard("badge-hazard", DesignColors.PaintYellow, DesignColors.Koltar900, KoltarIcon.ReportHazard),
    Flood("badge-flood", DesignColors.Lagoon, DesignColors.White, KoltarIcon.ReportFlood),
    Closed("badge-closed", DesignColors.Koltar900, DesignColors.White, KoltarIcon.ReportClosed),
    Signal("badge-signal", DesignColors.ReportSignal, DesignColors.White, KoltarIcon.ReportSignal),
    Cyclone("badge-cyclone", DesignColors.Koltar900, DesignColors.PaintYellow, KoltarIcon.Cyclone),
    ;

    val drawableName: String get() = "ic_" + file.replace('-', '_')
}

object KoltarIcons {
    /** The id of a drawable converted from design/icons, or 0 when the build has none yet. */
    @SuppressLint("DiscouragedApi")
    fun designDrawable(context: Context, name: String): Int =
        context.resources.getIdentifier(name, "drawable", context.packageName)

    @Composable
    fun painter(icon: KoltarIcon): Painter {
        val context = LocalContext.current
        val id = remember(icon) { designDrawable(context, icon.drawableName) }
        return if (id != 0) painterResource(id) else rememberVectorPainter(icon.placeholder())
    }

    /** The design badge drawable, or 0 to draw the placeholder disc. */
    @Composable
    fun badgeDrawable(badge: KoltarBadge): Int {
        val context = LocalContext.current
        return remember(badge) { designDrawable(context, badge.drawableName) }
    }
}

/** A glyph tinted with [tint], 24 dp unless [size] says otherwise. */
@Composable
fun KoltarGlyph(
    icon: KoltarIcon,
    contentDescription: String?,
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
) {
    Icon(
        painter = KoltarIcons.painter(icon),
        contentDescription = contentDescription,
        tint = tint,
        modifier = modifier.size(size),
    )
}

/** Stand-in puck: a koltar-900 disc with a white edge and a paint-yellow heading arrow. */
private val PlaceholderPuck: ImageVector by lazy {
    ImageVector.Builder(defaultWidth = 44.dp, defaultHeight = 44.dp, viewportWidth = 44f, viewportHeight = 44f).apply {
        path(fill = SolidColor(Color.White)) {
            moveTo(22f, 6f)
            arcTo(16f, 16f, 0f, isMoreThanHalf = true, isPositiveArc = true, x1 = 22f, y1 = 38f)
            arcTo(16f, 16f, 0f, isMoreThanHalf = true, isPositiveArc = true, x1 = 22f, y1 = 6f)
            close()
        }
        path(fill = SolidColor(DesignColors.Koltar900)) {
            moveTo(22f, 9f)
            arcTo(13f, 13f, 0f, isMoreThanHalf = true, isPositiveArc = true, x1 = 22f, y1 = 35f)
            arcTo(13f, 13f, 0f, isMoreThanHalf = true, isPositiveArc = true, x1 = 22f, y1 = 9f)
            close()
        }
        path(fill = SolidColor(DesignColors.PaintYellow)) {
            moveTo(22f, 13f)
            lineTo(29f, 29f)
            lineTo(22f, 25f)
            lineTo(15f, 29f)
            close()
        }
    }.build()
}
