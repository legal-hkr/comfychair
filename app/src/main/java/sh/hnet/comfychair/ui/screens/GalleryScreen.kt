@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class)

package sh.hnet.comfychair.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import sh.hnet.comfychair.R
import sh.hnet.comfychair.cache.ActiveView
import sh.hnet.comfychair.cache.GalleryThumbnails
import sh.hnet.comfychair.cache.MediaCache
import sh.hnet.comfychair.cache.Thumb
import sh.hnet.comfychair.navigation.MainRoute
import sh.hnet.comfychair.storage.AppSettings
import sh.hnet.comfychair.ui.components.LocalAppSnackbarHostState
import sh.hnet.comfychair.ui.components.LocalMediaViewer
import sh.hnet.comfychair.ui.components.dialogs.ConfirmDialog
import sh.hnet.comfychair.ui.components.formatPlaybackTime
import sh.hnet.comfychair.ui.components.mediaOrigin
import sh.hnet.comfychair.ui.components.mediaOriginKey
import sh.hnet.comfychair.ui.components.shared.LocalSnackbarLift
import sh.hnet.comfychair.ui.components.shared.NoOverscrollContainer
import sh.hnet.comfychair.ui.components.shared.SelectableFrame
import sh.hnet.comfychair.ui.components.shared.SelectionState
import sh.hnet.comfychair.ui.components.shared.TileMark
import sh.hnet.comfychair.ui.components.shared.TooltipIconButton
import sh.hnet.comfychair.ui.navigation.LocalTabReselects
import sh.hnet.comfychair.ui.navigation.expandAnimated
import sh.hnet.comfychair.util.AppErrors
import sh.hnet.comfychair.viewmodel.ConnectionStatus
import sh.hnet.comfychair.viewmodel.GalleryEvent
import sh.hnet.comfychair.viewmodel.GalleryItem
import sh.hnet.comfychair.viewmodel.GalleryViewModel
import sh.hnet.comfychair.viewmodel.GenerationViewModel
import sh.hnet.comfychair.viewmodel.MediaViewerItem

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GalleryScreen(
    generationViewModel: GenerationViewModel,
    galleryViewModel: GalleryViewModel,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val uiState by galleryViewModel.uiState.collectAsState()
    val connectionStatus by generationViewModel.connectionStatus.collectAsState()

    // Check offline mode
    val isOfflineMode = remember { AppSettings.isOfflineMode(context) }

    val mediaViewer = LocalMediaViewer.current

    // Initialize ViewModel
    LaunchedEffect(Unit) {
        galleryViewModel.initialize()
    }

    // Back first leaves selection mode
    BackHandler(enabled = uiState.isSelectionMode) { galleryViewModel.clearSelection() }

    // A deletion waiting for its Undo: the app's snackbar offers it; when it goes (timeout, swipe, or the gallery left),
    // the deletion reaches the server
    val undoableDeletion by galleryViewModel.undoableDeletion.collectAsState()
    val snackbar = LocalAppSnackbarHostState.current
    val resources = LocalResources.current
    LaunchedEffect(undoableDeletion?.id) {
        val deletion = undoableDeletion ?: return@LaunchedEffect
        val host = snackbar ?: return@LaunchedEffect galleryViewModel.commitDeletion(deletion.id)
        var undone = false
        try {
            val result = host.showSnackbar(
                message = resources.getQuantityString(R.plurals.msg_deleted_from_history, deletion.itemCount, deletion.itemCount),
                actionLabel = resources.getString(R.string.button_undo),
                duration = SnackbarDuration.Short
            )
            if (result == SnackbarResult.ActionPerformed) {
                undone = true
                galleryViewModel.undoDeletion(deletion.id)
            }
        } finally {
            if (!undone) galleryViewModel.commitDeletion(deletion.id)
        }
    }
    // Leaving the gallery before its snackbar showed (e.g. Use as source from the viewer): no late Undo elsewhere
    DisposableEffect(Unit) { onDispose { galleryViewModel.commitPendingDeletion() } }

    // Load gallery when connected
    LaunchedEffect(connectionStatus) {
        if (connectionStatus == ConnectionStatus.CONNECTED) {
            galleryViewModel.loadGallery()
        }
    }

    // Event handling
    LaunchedEffect(Unit) {
        galleryViewModel.events.collect { event ->
            when (event) {
                is GalleryEvent.ShowToast -> {
                    AppErrors.notify(context, event.messageResId)
                }
                is GalleryEvent.ShowMedia -> {
                    // Handle media display
                }
            }
        }
    }

    // Helper function to convert GalleryItems to MediaViewerItems
    fun galleryItemsToViewerItems(items: List<GalleryItem>): List<MediaViewerItem> {
        return items.map { item ->
            MediaViewerItem(
                promptId = item.promptId,
                filename = item.filename,
                subfolder = item.subfolder,
                type = item.type,
                isVideo = item.isVideo,
                index = item.index
            )
        }
    }

    // Function to launch media viewer
    fun launchMediaViewer(clickedIndex: Int) {
        // Set active view to MediaViewer
        MediaCache.setActiveView(ActiveView.MEDIA_VIEWER)

        // Update priorities to protect items around clicked index
        val allKeys = uiState.items.map { it.toCacheKey() }
        MediaCache.updateNavigationPriorities(clickedIndex, allKeys)

        val viewerItems = galleryItemsToViewerItems(uiState.items)
        // Back to the gallery's cache priorities when it closes (deletions there update the gallery already)
        mediaViewer.openGallery(viewerItems, clickedIndex) { MediaCache.setActiveView(ActiveView.GALLERY) }
    }

    // Grid state for scroll tracking
    val gridState = rememberLazyGridState()
    // Columns and the tiles' size in pixels, set where the grid knows its width: thumbnails are read at that size
    var gridColumns by remember { mutableIntStateOf(1) }
    var tilePx by remember { mutableIntStateOf(0) }
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    var confirmDelete by remember { mutableStateOf(false) }
    // Gallery tapped again: back to the top of the grid, as when first opened
    val reselects = LocalTabReselects.current
    LaunchedEffect(reselects) {
        reselects.collect { route ->
            if (route != MainRoute.Gallery) return@collect
            coroutineScope {
                launch { gridState.animateScrollToItem(0) }
                launch { scrollBehavior.expandAnimated() }
            }
        }
    }

    // A selection doesn't outlive the tab: the navigation bar is hidden while selecting
    DisposableEffect(Unit) { onDispose { galleryViewModel.clearSelection() } }

    // Create prefetch items list from gallery items
    val prefetchItems = remember(uiState.items) {
        uiState.items.map { item ->
            MediaCache.PrefetchItem(
                key = item.toCacheKey(),
                isVideo = item.isVideo,
                subfolder = item.subfolder,
                type = item.type
            )
        }
    }

    // Track scroll position and update cache priorities with debounce
    // Only update when Gallery is the active view (not when MediaViewer is animating closed)
    LaunchedEffect(gridState.firstVisibleItemIndex, gridState.layoutInfo.visibleItemsInfo.size, tilePx) {
        if (prefetchItems.isNotEmpty() && tilePx > 0 && MediaCache.isActiveView(ActiveView.GALLERY)) {
            // Debounce scroll updates to avoid excessive calls during fast scrolling
            kotlinx.coroutines.delay(100)
            MediaCache.updateGalleryPosition(
                firstVisibleIndex = gridState.firstVisibleItemIndex,
                visibleItemCount = gridState.layoutInfo.visibleItemsInfo.size,
                allItems = prefetchItems,
                columnsInGrid = gridColumns,
                thumbPx = tilePx
            )
        }
    }

    // Prefetch when items become available or change (e.g., after manual refresh)
    // Use first item's key as part of the effect key to detect list changes
    val itemsKey = remember(uiState.items) {
        if (uiState.items.isEmpty()) "" else "${uiState.items.size}_${uiState.items.first().promptId}"
    }
    LaunchedEffect(itemsKey, tilePx > 0) {
        if (uiState.items.isNotEmpty() && tilePx > 0) {
            // Base prefetch on current scroll position instead of always starting from 0
            val startIndex = gridState.firstVisibleItemIndex.coerceAtLeast(0)
            val endIndex = (startIndex + 24).coerceAtMost(uiState.items.size)
            val initialItems = uiState.items.subList(startIndex, endIndex).map { item ->
                MediaCache.PrefetchItem(
                    key = item.toCacheKey(),
                    isVideo = item.isVideo,
                    subfolder = item.subfolder,
                    type = item.type
                )
            }
            MediaCache.initialPrefetch(initialItems, tilePx)
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            GalleryTopBar(
                selecting = uiState.isSelectionMode,
                selectedCount = uiState.selectedItems.size,
                itemCount = uiState.items.size,
                scrollBehavior = scrollBehavior,
                onSelect = { galleryViewModel.enterSelectionMode() },
                onSelectAll = { galleryViewModel.selectAll() },
                onCloseSelection = { galleryViewModel.clearSelection() }
            )

            PullToRefreshBox(
                isRefreshing = uiState.isRefreshing,
                onRefresh = { galleryViewModel.manualRefresh() },
                modifier = Modifier.fillMaxSize()
            ) {
                // Always use LazyVerticalGrid for consistent nested scroll behavior with pull-to-refresh
                NoOverscrollContainer(modifier = Modifier.fillMaxSize()) {
                  BoxWithConstraints(Modifier.fillMaxSize()) {
                    // As many columns of at least 160 dp as fit (as GridCells.Adaptive counts them), the tiles' size known
                    // before they are composed
                    val density = LocalDensity.current
                    val width = constraints.maxWidth
                    val gapPx = with(density) { TILE_GAP.roundToPx() }
                    val columns = ((width + gapPx) / (with(density) { 160.dp.roundToPx() } + gapPx)).coerceAtLeast(1)
                    val cellPx = ((width - gapPx * (columns - 1)) / columns).coerceAtLeast(1)
                    SideEffect {
                        gridColumns = columns
                        tilePx = cellPx
                    }
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(columns),
                        state = gridState,
                        // Room under the last row for the selection toolbar
                        contentPadding = PaddingValues(bottom = if (uiState.isSelectionMode) 96.dp else 12.dp),
                        // Edge to edge with 2 dp between the tiles, as the family's Gallery
                        horizontalArrangement = Arrangement.spacedBy(TILE_GAP),
                        verticalArrangement = Arrangement.spacedBy(TILE_GAP),
                        modifier = Modifier
                            .fillMaxSize()
                            // The top bar sees the grid's scrolling before pull to refresh: at the top, a pull down
                            // first expands the bar, and only then refreshes
                            .nestedScroll(scrollBehavior.nestedScrollConnection)
                    ) {
                        if (uiState.isLoading && uiState.items.isEmpty()) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(1f),
                                    contentAlignment = Alignment.Center
                                ) {
                                    LoadingIndicator()
                                }
                            }
                        } else if (uiState.items.isEmpty()) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(1f),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Icon(
                                            imageVector = ImageVector.vectorResource(R.drawable.ic_image),
                                            contentDescription = null,
                                            modifier = Modifier.size(64.dp),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Text(
                                            text = stringResource(R.string.msg_gallery_empty),
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        } else {
                            // Jobs of the selected items: the server deletes whole jobs, so their other results go too
                            val selectedJobs = uiState.items
                                .filter { "${it.promptId}_${it.filename}" in uiState.selectedItems }
                                .mapTo(HashSet()) { it.promptId }
                            items(uiState.items, key = { item -> "${item.promptId}_${item.filename}" }) { item ->
                                val selected = "${item.promptId}_${item.filename}" in uiState.selectedItems
                                GalleryTile(
                                    item = item,
                                    px = cellPx,
                                    selecting = uiState.isSelectionMode,
                                    isSelected = selected,
                                    goesWithSelection = !selected && item.promptId in selectedJobs,
                                    isOfflineMode = isOfflineMode,
                                    onTap = {
                                        if (uiState.isSelectionMode) {
                                            galleryViewModel.toggleSelection(item)
                                        } else {
                                            // The position is looked up now: the list may have changed (refresh)
                                            // since this tile was composed
                                            val index = uiState.items.indexOfFirst {
                                                it.promptId == item.promptId && it.filename == item.filename
                                            }
                                            if (index >= 0) launchMediaViewer(index)
                                        }
                                    },
                                    // Long press enters selection mode and selects this item
                                    onLongPress = { galleryViewModel.toggleSelection(item) }
                                )
                            }
                        }
                    }
                  }
                }
            }
        }

        // Selection actions, where the navigation bar was: Delete apart from Save and Share; above a showing snackbar
        // (the family's decision of 28 Nov 2026), which stands where the navigation bar was too
        val lift by animateDpAsState(LocalSnackbarLift.current, MaterialTheme.motionScheme.defaultSpatialSpec())
        AnimatedVisibility(
            visible = uiState.isSelectionMode,
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 16.dp + lift.coerceAtLeast(0.dp))
        ) {
            val hasSelection = uiState.selectedItems.isNotEmpty()
            HorizontalFloatingToolbar(expanded = true) {
                TooltipIconButton(
                    ImageVector.vectorResource(R.drawable.ic_download),
                    stringResource(R.string.button_save_image),
                    { galleryViewModel.saveSelectedToGallery(context) },
                    enabled = hasSelection
                )
                TooltipIconButton(
                    ImageVector.vectorResource(R.drawable.ic_share),
                    stringResource(R.string.button_share),
                    { galleryViewModel.shareSelected(context) },
                    enabled = hasSelection
                )
                TooltipIconButton(
                    ImageVector.vectorResource(R.drawable.ic_delete),
                    stringResource(R.string.button_delete_history_item),
                    { confirmDelete = true },
                    enabled = hasSelection,
                    tint = MaterialTheme.colorScheme.error
                )
            }
        }
    }

    if (confirmDelete) {
        val count = uiState.selectedItems.size
        val deletesMore = remember { galleryViewModel.selectionDeletesOtherResults() }
        val message = pluralStringResource(R.plurals.msg_delete_selected, count, count)
        ConfirmDialog(
            title = stringResource(R.string.title_delete_selected),
            text = if (deletesMore) message + " " + stringResource(R.string.msg_delete_whole_jobs) else message,
            confirmLabel = stringResource(R.string.button_delete),
            icon = ImageVector.vectorResource(R.drawable.ic_delete),
            destructive = true,
            onDismiss = { confirmDelete = false },
            onConfirm = {
                confirmDelete = false
                galleryViewModel.deleteSelected()
            }
        )
    }
}

/**
 * The gallery's top bar, large like the Settings tab's: the title and the number of items, collapsing on scroll; while selecting, Close, the number
 * selected and Select all.
 */
@Composable
private fun GalleryTopBar(
    selecting: Boolean,
    selectedCount: Int,
    itemCount: Int,
    scrollBehavior: TopAppBarScrollBehavior,
    onSelect: () -> Unit,
    onSelectAll: () -> Unit,
    onCloseSelection: () -> Unit
) {
    LargeFlexibleTopAppBar(
        title = {
            Text(
                if (selecting) pluralStringResource(R.plurals.gallery_selected_count, selectedCount, selectedCount)
                else stringResource(R.string.title_gallery)
            )
        },
        subtitle = if (!selecting && itemCount > 0) {
            { Text(pluralStringResource(R.plurals.label_gallery_subtitle, itemCount, itemCount)) }
        } else null,
        navigationIcon = {
            if (selecting) TooltipIconButton(ImageVector.vectorResource(R.drawable.ic_close), stringResource(R.string.button_cancel_selection), onCloseSelection)
        },
        actions = {
            if (selecting) {
                TooltipIconButton(ImageVector.vectorResource(R.drawable.ic_select_all), stringResource(R.string.button_select_all), onSelectAll)
            } else {
                TooltipIconButton(ImageVector.vectorResource(R.drawable.ic_checklist), stringResource(R.string.button_gallery_select), onSelect)
            }
        },
        windowInsets = WindowInsets(0, 0, 0, 0),
        scrollBehavior = scrollBehavior
    )
}

/** A tile's corners, as the family's Gallery: the viewer flies the medium out of the tile and back with them. */
private val TILE_CORNER = 6.dp

/** Between the tiles, as the family's Gallery. */
private val TILE_GAP = 2.dp

/**
 * A gallery tile, as the family's Gallery draws its tiles (`SelectableFrame`): its thumbnail at the tile's size
 * ([GalleryThumbnails]) cut to the square cell, the empty container before it is there, `broken_image` when the file
 * can't be read, `cloud_off` when it can't be had (offline and not stored, the server not answering); a video's length
 * in a pill at the top end, hidden while selecting.
 *
 * @param px The tile's size in pixels
 */
@Composable
private fun GalleryTile(
    item: GalleryItem,
    px: Int,
    selecting: Boolean,
    isSelected: Boolean,
    // Not selected, but from the same job as a selected item: deleted with it
    goesWithSelection: Boolean = false,
    isOfflineMode: Boolean = false,
    onTap: () -> Unit,
    onLongPress: () -> Unit
) {
    val cacheKey = item.toCacheKey()
    val source = remember(item) { GalleryThumbnails.Source(cacheKey, item.isVideo, item.subfolder, item.type) }
    // Read again once the caches are cleared (a refresh, a reconnection), the picture shown kept meanwhile; until the
    // tile's own size is read, a size in memory stands in
    val generation = MediaCache.generation
    val thumb by produceState(
        GalleryThumbnails.peek(cacheKey, px) ?: GalleryThumbnails.peekAny(cacheKey),
        cacheKey.keyString, GalleryThumbnails.sizeFor(px), generation
    ) {
        value = GalleryThumbnails.peek(cacheKey, px) ?: GalleryThumbnails.load(source, px)
    }
    val bitmap = (thumb as? Thumb.Image)?.bitmap
    val image = remember(bitmap) { bitmap?.asImageBitmap() }
    val state = when {
        isSelected -> SelectionState.SELECTED
        goesWithSelection -> SelectionState.WITH_SELECTION
        else -> SelectionState.NONE
    }
    val selectedLabel = stringResource(R.string.label_item_selected)
    val withSelection = stringResource(R.string.label_deleted_with_selection)

    SelectableFrame(
        selecting = selecting,
        state = state,
        corner = TILE_CORNER,
        // The ripple keeps the tile's corners; the viewer flies the medium out of the tile and back
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .mediaOrigin(mediaOriginKey(item.promptId, item.filename), corner = TILE_CORNER, still = bitmap)
            .clip(RoundedCornerShape(TILE_CORNER))
            .combinedClickable(onClick = onTap, onLongClick = onLongPress)
            .then(
                if (selecting) Modifier.semantics {
                    selected = isSelected
                    when (state) {
                        SelectionState.SELECTED -> stateDescription = selectedLabel
                        SelectionState.WITH_SELECTION -> stateDescription = withSelection
                        SelectionState.NONE -> Unit
                    }
                } else Modifier
            )
    ) {
        when {
            image != null -> Image(
                bitmap = image,
                contentDescription = stringResource(
                    if (item.isVideo) R.string.content_description_gallery_video_thumbnail else R.string.content_description_gallery_thumbnail
                ),
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
            // Before the picture is there: the empty container, no indicator over every tile
            thumb == null -> Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainer))
            else -> Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHighest), contentAlignment = Alignment.Center) {
                val unavailable = thumb == Thumb.Unavailable
                Icon(
                    ImageVector.vectorResource(if (unavailable) R.drawable.ic_cloud_off else R.drawable.ic_broken_image),
                    contentDescription = if (unavailable && isOfflineMode) stringResource(R.string.content_description_not_cached) else null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        // A video's length once its thumbnail is there (made from the file, which gives the length too); it marks the
        // tile as a video. Hidden while selecting: the mark takes the corner's attention
        val durationMs = if (item.isVideo && bitmap != null) MediaCache.getVideoDurationMs(cacheKey) else null
        if (durationMs != null && !selecting) {
            val videoDescription = stringResource(R.string.content_description_video)
            TileMark(Modifier.align(Alignment.TopEnd).semantics { contentDescription = videoDescription }) {
                Text(
                    formatPlaybackTime(durationMs, roundUp = true),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}
