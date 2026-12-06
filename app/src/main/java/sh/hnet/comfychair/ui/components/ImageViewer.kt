package sh.hnet.comfychair.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.IntSize

/**
 * Full-screen image with zoom and pan ([zoomable]). The zoom is kept when the bitmap is replaced, e.g. when the
 * full image arrives after its thumbnail.
 *
 * @param onSingleTap Called for a tap that didn't become a double tap (toggles the viewer's UI)
 */
@Composable
fun ImageViewer(
    bitmap: Bitmap,
    modifier: Modifier = Modifier,
    onSingleTap: () -> Unit = {}
) {
    val zoomState = rememberZoomState(IntSize(bitmap.width, bitmap.height), onSingleTap = onSingleTap)
    val imageBitmap = remember(bitmap) { bitmap.asImageBitmap() }

    // No background of its own: the viewer's backdrop is behind it and fades on its own while a swipe or Back closes the
    // viewer, so only the picture moves and shrinks then, not a screen-sized black page around it (as the family's Gallery)
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Image(
            bitmap = imageBitmap,
            contentDescription = null,
            modifier = Modifier
                .fillMaxSize()
                .zoomable(zoomState),
            contentScale = ContentScale.Fit
        )
    }
}
