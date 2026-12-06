package sh.hnet.comfychair.ui.components.shared

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButtonMenu
import androidx.compose.material3.FloatingActionButtonMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import sh.hnet.comfychair.R

/**
 * Where a screen's main action stands (the family's, Dialer's `MainAction.kt`): centered at the bottom, 16 dp from the edges and risen above a showing snackbar ([LocalSnackbarLift]).
 *
 * @param systemBar False on a page over the app's own navigation bar, which already keeps the page off the system's
 */
@Composable
fun Modifier.mainActionPlace(systemBar: Boolean = true): Modifier {
    val lift by animateDpAsState(LocalSnackbarLift.current, MaterialTheme.motionScheme.defaultSpatialSpec())
    return (if (systemBar) navigationBarsPadding() else this).padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 16.dp + lift.coerceAtLeast(0.dp))
}

/** One choice of a [MainActionMenu]. */
class MainActionItem(val icon: ImageVector, val label: String, val onClick: () -> Unit)

/**
 * A screen's main action that offers a choice, as a pill centered at the bottom with its icon and its words (the family's decision 9 of 1 Dec 2026, Dialer's `MainActionMenu`): M3's extended FAB in its full shape on primaryContainer as the button of M3's FAB menu, its icon turning into Close while open, the choices centered above it. Back or a choice closes it. The caller aligns it (`Alignment.BottomCenter` with [mainActionPlace]) and keeps 88 dp under its list's last row.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MainActionMenu(icon: ImageVector, text: String, items: List<MainActionItem>, modifier: Modifier = Modifier) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    BackHandler(expanded) { expanded = false }
    FloatingActionButtonMenu(
        expanded = expanded,
        horizontalAlignment = Alignment.CenterHorizontally,
        // M3's menu keeps 16 dp of its own under the button (material3 1.5.0) on top of mainActionPlace's 16 dp: moved down by it, the pill stands where a single one would
        modifier = modifier.offset(y = 16.dp),
        button = {
            ExtendedFloatingActionButton(
                onClick = { expanded = !expanded },
                icon = {
                    Crossfade(expanded, animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec()) { open ->
                        Icon(if (open) Icons.Rounded.Close else icon, contentDescription = if (open) stringResource(R.string.content_description_close) else null)
                    }
                },
                text = { Text(text) },
                shape = CircleShape,
                containerColor = MaterialTheme.colorScheme.primaryContainer
            )
        }
    ) {
        items.forEach { item ->
            FloatingActionButtonMenuItem(
                onClick = { expanded = false; item.onClick() },
                icon = { Icon(item.icon, contentDescription = null) },
                text = { Text(item.label) }
            )
        }
    }
}
