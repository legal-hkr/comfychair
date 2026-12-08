package sh.hnet.comfychair.ui.components.generation

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import sh.hnet.comfychair.R
import sh.hnet.comfychair.ui.components.AnimatedStrip
import sh.hnet.comfychair.ui.components.CounterPill
import sh.hnet.comfychair.ui.components.MinHeightForStrip
import sh.hnet.comfychair.ui.components.StripThumbnail
import sh.hnet.comfychair.ui.components.ThumbnailStrip
import sh.hnet.comfychair.ui.components.mediaOrigin
import sh.hnet.comfychair.ui.components.shared.TooltipIconButton

/** What can be done with the references of an Editing workflow; indexes count the references from 0. */
class ReferenceActions(
    val onAdd: () -> Unit,
    val onReplace: (index: Int) -> Unit,
    val onRemove: (index: Int) -> Unit,
    val onMove: (index: Int, by: Int) -> Unit
)

/**
 * The source of an Editing workflow with its reference images, as the results of a job are shown: a pager with the
 * source first and the references after it in the order they fill the workflow's slots, a counter, and a strip of
 * numbered thumbnails under it (1 the source, as the model numbers the images) ending with an add button while the
 * workflow takes another reference. The tools follow the page shown: the source's ([sourceTools]) or the reference's
 * (move earlier or later, replace, remove).
 *
 * @param pagerState Page 0 the source, then the references; kept by the screen, which opens the viewer on its page
 * @param showTools False while the source and the result swap
 * @param originKey The pager's place for the viewer's flight (the strip stays where it is)
 * @param onOpen Opens the viewer on the image of the page tapped
 * @param source The source page (the image, or the picker without one)
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SourceWithReferences(
    pagerState: PagerState,
    sourceImage: Bitmap?,
    references: List<Bitmap>,
    // Small copies of the references for the strip
    thumbnails: List<Bitmap>,
    canAdd: Boolean,
    showTools: Boolean,
    actions: ReferenceActions,
    originKey: String,
    onPickSource: () -> Unit,
    onOpen: (Bitmap) -> Unit,
    sourceTools: @Composable BoxScope.() -> Unit,
    source: @Composable BoxScope.() -> Unit
) {
    val scope = rememberCoroutineScope()
    val images = remember(references) { references.map { it.asImageBitmap() } }
    val thumbs = remember(thumbnails) { thumbnails.map { it.asImageBitmap() } }
    val sourceThumb = remember(sourceImage) { sourceImage?.asImageBitmap() }
    val current = pagerState.currentPage
    val openLabel = stringResource(R.string.content_description_open_in_viewer)
    val fadeSpec = MaterialTheme.motionScheme.fastEffectsSpec<Float>()

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val showStrip = showTools && maxHeight >= MinHeightForStrip
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                HorizontalPager(
                    state = pagerState,
                    beyondViewportPageCount = 0,
                    userScrollEnabled = references.isNotEmpty(),
                    modifier = Modifier.fillMaxSize().mediaOrigin(originKey, corner = 28.dp)
                ) { page ->
                    val shown = if (page == 0) sourceImage else references.getOrNull(page - 1)
                    Box(
                        Modifier
                            .fillMaxSize()
                            .clickable(enabled = shown != null, onClickLabel = openLabel) { shown?.let(onOpen) },
                        contentAlignment = Alignment.Center
                    ) {
                        if (page == 0) {
                            source()
                        } else images.getOrNull(page - 1)?.let { image ->
                            Image(
                                bitmap = image,
                                contentDescription = stringResource(R.string.content_description_reference_image_n, page),
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                }
                if (showTools && references.isNotEmpty()) {
                    CounterPill(current, references.size + 1, Modifier.align(Alignment.TopCenter).padding(12.dp))
                }
                if (showTools) {
                    // The source's tools or a reference's, swapped as the page changes halfway through a swipe
                    AnimatedContent(
                        targetState = current.coerceAtMost(references.size),
                        contentKey = { it == 0 },
                        transitionSpec = { fadeIn(fadeSpec) togetherWith fadeOut(fadeSpec) },
                        modifier = Modifier.fillMaxSize(),
                        label = "page tools"
                    ) { page ->
                        Box(Modifier.fillMaxSize()) {
                            if (page == 0) sourceTools()
                            // The reference shown when tapped, not when drawn: a tap may come before the list's change shows
                            else ReferenceToolbar(page - 1, references.size, actions) { pagerState.currentPage - 1 }
                        }
                    }
                }
            }

            AnimatedStrip(visible = showStrip) {
                ThumbnailStrip(current = current, enabled = true) {
                    item(key = "source") {
                        NumberedThumbnail(
                            image = sourceThumb,
                            number = 1,
                            selected = current == 0,
                            description = stringResource(R.string.content_description_source_image),
                            staggerIndex = 0,
                            onClick = { if (sourceThumb == null) onPickSource() else scope.launch { pagerState.animateScrollToPage(0) } }
                        )
                    }
                    // By place: the same image may be added twice
                    itemsIndexed(thumbs, key = { i, _ -> "reference $i" }) { i, image ->
                        NumberedThumbnail(
                            image = image,
                            number = i + 2,
                            selected = current == i + 1,
                            description = stringResource(R.string.content_description_reference_image_n, i + 1),
                            staggerIndex = i + 1,
                            onClick = { scope.launch { pagerState.animateScrollToPage(i + 1) } }
                        )
                    }
                    if (canAdd) {
                        item(key = "add") {
                            StripThumbnail(
                                selected = null,
                                enabled = true,
                                description = stringResource(R.string.content_description_add_reference, references.size + 1),
                                staggerIndex = references.size + 1,
                                onClick = actions.onAdd
                            ) {
                                Box(
                                    Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHighest),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        ImageVector.vectorResource(R.drawable.ic_add),
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A thumbnail of the strip with the image's number in the prompt ("<image2>"); a placeholder without an image. */
@Composable
private fun NumberedThumbnail(
    image: ImageBitmap?,
    number: Int,
    selected: Boolean,
    description: String,
    staggerIndex: Int,
    onClick: () -> Unit
) {
    StripThumbnail(selected, enabled = true, description = description, staggerIndex = staggerIndex, onClick = onClick) {
        if (image != null) {
            Image(image, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Box(
                Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHighest),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    ImageVector.vectorResource(R.drawable.ic_add_photo_alternate),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface,
            shape = RoundedCornerShape(6.dp),
            modifier = Modifier.align(Alignment.BottomStart).padding(3.dp)
        ) {
            Text(
                text = number.toString(),
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        }
    }
}

/** Tools for the reference shown: move it earlier or later among the references, replace it, remove it. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun BoxScope.ReferenceToolbar(index: Int, count: Int, actions: ReferenceActions, shown: () -> Int) {
    HorizontalFloatingToolbar(
        expanded = true,
        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp),
        // As the source toolbar
        colors = FloatingToolbarDefaults.standardFloatingToolbarColors(
            toolbarContainerColor = MaterialTheme.colorScheme.surfaceContainer
        )
    ) {
        TooltipIconButton(
            ImageVector.vectorResource(R.drawable.ic_chevron_left),
            stringResource(R.string.content_description_move_reference_left),
            { actions.onMove(shown(), -1) },
            enabled = index > 0
        )
        TooltipIconButton(
            ImageVector.vectorResource(R.drawable.ic_chevron_right),
            stringResource(R.string.content_description_move_reference_right),
            { actions.onMove(shown(), 1) },
            enabled = index < count - 1
        )
        TooltipIconButton(
            ImageVector.vectorResource(R.drawable.ic_add_photo_alternate),
            stringResource(R.string.content_description_replace_reference),
            { actions.onReplace(shown()) }
        )
        TooltipIconButton(
            ImageVector.vectorResource(R.drawable.ic_hide_image),
            stringResource(R.string.content_description_remove_reference),
            { actions.onRemove(shown()) }
        )
    }
}
