package mu.koltar.ui.onboarding

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import mu.koltar.R
import mu.koltar.permission.LocationStep
import mu.koltar.ui.components.PrimaryButton
import mu.koltar.ui.components.SecondaryButton
import mu.koltar.ui.theme.Koltar

/**
 * Explains why Koltar needs the location before the system dialog appears. When the system
 * will no longer ask, the main button opens the app's settings instead. The buttons sit at the
 * bottom, within reach of a thumb.
 */
@Composable
fun LocationPermissionScreen(
    step: LocationStep,
    onAllow: () -> Unit,
    onNotNow: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val colors = Koltar.colors
    val type = Koltar.type
    val appName = stringResource(R.string.app_name)
    Column(
        Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 16.dp),
    ) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        ) {
            Box(Modifier.size(72.dp).clip(CircleShape).background(colors.disc), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_locate), contentDescription = null, tint = colors.onSurface, modifier = Modifier.size(36.dp))
            }
            Text(
                stringResource(R.string.permission_location_title),
                style = type.sheetTitle,
                color = colors.onSurface,
                modifier = Modifier.semantics { heading() },
            )
            Text(stringResource(R.string.permission_location_body, appName), style = type.body, color = colors.onSurface)
            if (step == LocationStep.OPEN_SETTINGS) {
                Text(stringResource(R.string.permission_location_denied), style = type.body, color = colors.onSurfaceSecondary)
            }
        }
        Spacer(Modifier.size(16.dp))
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (step == LocationStep.OPEN_SETTINGS) {
                PrimaryButton(stringResource(R.string.permission_open_settings), onClick = onOpenSettings, modifier = Modifier.fillMaxWidth())
            } else {
                PrimaryButton(stringResource(R.string.permission_allow), onClick = onAllow, modifier = Modifier.fillMaxWidth())
            }
            SecondaryButton(stringResource(R.string.permission_not_now), onClick = onNotNow, modifier = Modifier.fillMaxWidth())
        }
    }
}
