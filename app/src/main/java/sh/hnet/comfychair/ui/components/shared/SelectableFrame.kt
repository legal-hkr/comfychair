package sh.hnet.comfychair.ui.components.shared

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import sh.hnet.comfychair.R

/** How a tile stands in a selection: picked, going with a picked one (its job is deleted whole), or neither. */
enum class SelectionState { NONE, SELECTED, WITH_SELECTION }

/**
 * A tile while selecting (as the family's Gallery, the system's pattern): marked, the picture shrinks to 80 % of its cell and its corners round to 20 dp, a mark at the top start; not marked, an empty circle there. No fill or frame of its own: the grid's surface shows around it. A tile going with a selected one (the server deletes whole jobs) shrinks as well, with a link in its mark.
 */
@Composable
fun SelectableFrame(selecting: Boolean, state: SelectionState, corner: Dp, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val motion = MaterialTheme.motionScheme
    val marked = state != SelectionState.NONE
    val inset = animateFloatAsState(if (marked) 0.1f else 0f, motion.defaultSpatialSpec(), label = "inset")
    val round = animateDpAsState(if (marked) 20.dp else corner, motion.defaultSpatialSpec(), label = "corner")
    Box(modifier) {
        // Scaled in its layer, read while drawing: the grid neither measures nor composes anew for it. The corners are
        // drawn before the scale, so they are widened by as much
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                val scale = 1f - 2f * inset.value
                scaleX = scale
                scaleY = scale
                shape = RoundedCornerShape(round.value / scale)
                clip = true
            },
            content = content
        )
        if (selecting) SelectionMark(state, Modifier.align(Alignment.TopStart).padding(6.dp))
    }
}

/** The circle at a tile's start while selecting: empty, `primary` with a check, or `secondary` with a link, ringed in `surface`. */
@Composable
fun SelectionMark(state: SelectionState, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    if (state == SelectionState.NONE) {
        Box(modifier.size(20.dp).background(scheme.surfaceContainer, CircleShape).border(2.dp, scheme.outline, CircleShape))
        return
    }
    val selected = state == SelectionState.SELECTED
    Box(
        modifier.size(24.dp).border(2.dp, scheme.surface, CircleShape).padding(2.dp).background(if (selected) scheme.primary else scheme.secondary, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            ImageVector.vectorResource(if (selected) R.drawable.ic_check else R.drawable.ic_link),
            contentDescription = null,
            tint = if (selected) scheme.onPrimary else scheme.onSecondary,
            modifier = Modifier.size(14.dp)
        )
    }
}

/** A small opaque pill over a tile (as the family's Gallery): `surface-container`, 20 dp high, 10 dp corners. */
@Composable
fun TileMark(modifier: Modifier, content: @Composable () -> Unit) {
    Row(
        modifier
            .padding(4.dp)
            .height(20.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        content()
    }
}
