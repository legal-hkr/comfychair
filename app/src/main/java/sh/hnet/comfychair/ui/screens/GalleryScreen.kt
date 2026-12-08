@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class)

package sh.hnet.comfychair.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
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
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt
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
import sh.hnet.comfychair.util.GridGeometry
import sh.hnet.comfychair.util.GridStep
import sh.hnet.comfychair.util.Morphs
import sh.hnet.comfychair.util.PinchSteps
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

    // Grid state for scroll tracking
    val gridState = rememberLazyGridState()
    // The items as they are when the viewer moves on: the list may change while it's open
    val currentItems by rememberUpdatedState(uiState.items)
    val viewerScope = rememberCoroutineScope()
    // Counted up when the viewer closes: the cache priorities follow the grid again from where the viewer left it
    var viewerClosings by remember { mutableIntStateOf(0) }

    // Function to launch media viewer
    fun launchMediaViewer(clickedIndex: Int) {
        // Set active view to MediaViewer
        MediaCache.setActiveView(ActiveView.MEDIA_VIEWER)

        // Update priorities to protect items around clicked index
        val allKeys = uiState.items.map { it.toCacheKey() }
        MediaCache.updateNavigationPriorities(clickedIndex, allKeys)

        val viewerItems = galleryItemsToViewerItems(uiState.items)
        // Back to the gallery's cache priorities when it closes (deletions there update the gallery already)
        mediaViewer.openGallery(
            viewerItems, clickedIndex,
            onClosed = {
                MediaCache.setActiveView(ActiveView.GALLERY)
                viewerClosings++
            },
            onPage = { shown ->
                // The grid under the viewer follows the item shown, so the flight back lands on its tile, whole (as the
                // family's Gallery)
                val index = currentItems.indexOfFirst { it.promptId == shown.promptId && it.filename == shown.filename }
                val layout = gridState.layoutInfo
                val tile = layout.visibleItemsInfo.firstOrNull { it.index == index }
                val whole = tile != null && tile.offset.y >= 0 &&
                    tile.offset.y + tile.size.height <= layout.viewportEndOffset - layout.afterContentPadding
                if (index >= 0 && !whole) viewerScope.launch { gridState.scrollToItem(index) }
            }
        )
    }

    // Columns and the tiles' size in pixels, set where the grid knows its width: thumbnails are read at that size
    var gridColumns by remember { mutableIntStateOf(1) }
    var tilePx by remember { mutableIntStateOf(0) }
    // The grid's step, changed by a pinch and remembered
    var step by remember { mutableStateOf(AppSettings.getGalleryStep(context)) }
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
    LaunchedEffect(gridState.firstVisibleItemIndex, gridState.layoutInfo.visibleItemsInfo.size, tilePx, viewerClosings) {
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
                    // The step's columns, the tiles' size known before they are composed. Tablets get more columns at
                    // every step, as the family's Gallery
                    val widthFactor = when {
                        maxWidth >= 840.dp -> 2f
                        maxWidth >= 600.dp -> 1.5f
                        else -> 1f
                    }
                    val columnsOf = { s: GridStep -> (s.columns * widthFactor).toInt() }
                    val density = LocalDensity.current
                    val width = constraints.maxWidth
                    val heightPx = constraints.maxHeight.toFloat()
                    val gapPx = with(density) { TILE_GAP.roundToPx() }
                    val columns = columnsOf(step)
                    val cellPx = ((width - gapPx * (columns - 1)) / columns).coerceAtLeast(1)
                    SideEffect {
                        gridColumns = columns
                        tilePx = cellPx
                    }
                    val bottomPadding = if (uiState.isSelectionMode) 96.dp else 12.dp

                    // The pinch between steps (as the family's Gallery): past a threshold the step changes, every tile
                    // visible in either step moving from its place in one to its place in the other in a layer over
                    // the grid, the tile under the fingers staying under them; the grid then takes over where the
                    // layer left it. There is no standard component for it: a gesture over the grid, taking two
                    // fingers before the grid scrolls with them
                    val scope = rememberCoroutineScope()
                    val motion = MaterialTheme.motionScheme
                    var morph by remember { mutableStateOf<GridMorph?>(null) }
                    var settle by remember { mutableStateOf<GridSettle?>(null) }
                    val itemsByKey = remember(uiState.items) { uiState.items.associateBy { it.gridKey() } }
                    val bottomPx = with(density) { bottomPadding.roundToPx() }
                    // Each step's layout, made when a pinch first needs it. Lambdas rather than local functions, here and
                    // below: the gesture takes them through rememberUpdatedState, and a reference to a local function
                    // (::tileAt) was kept by the Compose compiler from the first composition with what it held then, the
                    // grid's items before they had loaded (the pinch found no tile under the fingers, owner's test)
                    val geometries = remember(uiState.items, width, widthFactor, gapPx, bottomPx) { HashMap<GridStep, GridGeometry>() }
                    val items = uiState.items
                    val geometry = { s: GridStep ->
                        geometries.getOrPut(s) { GridGeometry.of(items.map { it.gridKey() }, columnsOf(s), width, gapPx, bottomPx) }
                    }

                    // The new step's thumbnails read while the change runs, so the grid shows them sharp when it takes over
                    val prefetch: suspend (GridMorph) -> Unit = { change ->
                        val to = geometry(change.to)
                        val px = to.cell.toInt()
                        coroutineScope {
                            for (piece in Morphs.pieces(geometry(change.from), to, change.anchor, change.pivot.y, change.fy, heightPx, 1f)) {
                                val item = itemsByKey[piece.key] ?: continue
                                launch { GalleryThumbnails.load(GalleryThumbnails.Source(item.toCacheKey(), item.isVideo, item.subfolder, item.type), px) }
                            }
                        }
                    }

                    // The tile under a point of the grid, or the nearest one, and how far down in it the point is (0–1)
                    val tileAt = { point: Offset ->
                        gridState.layoutInfo.visibleItemsInfo
                            .filter { (it.key as? String) in itemsByKey }
                            .minByOrNull { info ->
                                abs(info.offset.x + info.size.width / 2f - point.x) + abs(info.offset.y + info.size.height / 2f - point.y)
                            }?.let { info ->
                                (info.key as String) to ((point.y - info.offset.y) / info.size.height).coerceIn(0f, 1f)
                            }
                    }

                    // The gesture lives as long as the grid: it reaches what is current, not what the first composition had
                    val stepNow by rememberUpdatedState(step)
                    // The grid's height follows the top bar collapsing and expanding
                    val heightNow by rememberUpdatedState(heightPx)
                    val geometryNow by rememberUpdatedState(geometry)
                    val prefetchNow by rememberUpdatedState(prefetch)
                    val tileAtNow by rememberUpdatedState(tileAt)

                    // After a pinch: the grid at its new step with the anchor tile where the layer left it, then the layer goes.
                    // Requested rather than scrolled: scrolling waits for no finger and can't be refused (a drag holding
                    // the grid's scrolling refused it, and the grid stayed hidden under the layer)
                    LaunchedEffect(settle, columns) {
                        val target = settle ?: return@LaunchedEffect
                        if (step != target.step) return@LaunchedEffect
                        val (index, offset) = geometry(target.step).scrollTo(target.y)
                        gridState.requestScrollToItem(index, offset)
                        withFrameNanos { }
                        morph = null
                        settle = null
                    }
                    // The tile under the fingers gone meanwhile (deleted, refreshed away): the change ends at once, the
                    // grid stays at its step
                    LaunchedEffect(morph, itemsByKey) {
                        val change = morph ?: return@LaunchedEffect
                        if (change.anchor !in itemsByKey && settle == null) morph = null
                    }
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(columns),
                        state = gridState,
                        // Room under the last row for the selection toolbar
                        contentPadding = PaddingValues(bottom = bottomPadding),
                        // Edge to edge with 2 dp between the tiles, as the family's Gallery
                        horizontalArrangement = Arrangement.spacedBy(TILE_GAP),
                        verticalArrangement = Arrangement.spacedBy(TILE_GAP),
                        modifier = Modifier
                            .fillMaxSize()
                            // The top bar sees the grid's scrolling before pull to refresh: at the top, a pull down
                            // first expands the bar, and only then refreshes
                            .nestedScroll(scrollBehavior.nestedScrollConnection)
                            .pointerInput(Unit) {
                                awaitEachGesture {
                                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                    var zoom = 1f
                                    var pinching = false
                                    while (true) {
                                        val event = awaitPointerEvent(PointerEventPass.Initial)
                                        val pressed = event.changes.count { it.pressed }
                                        if (pressed == 0) break
                                        if (pressed >= 2) {
                                            pinching = true
                                            zoom *= event.calculateZoom()
                                            // A change under way (until the grid shows its result) runs through first; the
                                            // zoom goes on counting, so a pinch already past the next threshold starts the
                                            // next change after it
                                            if (morph == null) {
                                                val (target, rest) = PinchSteps.track(stepNow, zoom)
                                                zoom = rest
                                                if (target != null) {
                                                    val centroid = event.calculateCentroid(useCurrent = true)
                                                    tileAtNow(centroid)?.let { (key, fy) ->
                                                        val change = GridMorph(key, fy, centroid, stepNow, target)
                                                        morph = change
                                                        scope.launch {
                                                            // Not canceled when the change ends: the new step's tiles want
                                                            // the same thumbnails, and a download canceled midway is lost
                                                            launch { prefetchNow(change) }
                                                            change.progress.animateTo(1f, motion.defaultSpatialSpec())
                                                            // Ended meanwhile (its tile gone): the grid stays as it is
                                                            if (morph !== change) return@launch
                                                            val geo = geometryNow(target)
                                                            val index = geo.index(change.anchor) ?: run {
                                                                morph = null
                                                                return@launch
                                                            }
                                                            val y = -Morphs.offset(geo, index, change.pivot.y, change.fy, heightNow)
                                                            settle = GridSettle(target, y)
                                                            step = target
                                                            AppSettings.setGalleryStep(context, target)
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                        // Two fingers belong to the pinch, also while one of them lifts first: the grid
                                        // doesn't scroll with them. While the layer shows a change, the grid hidden under
                                        // it takes nothing (a tap there opened another picture than the one seen)
                                        if (pinching || morph != null) event.changes.forEach { it.consume() }
                                    }
                                }
                            }
                            // The layer draws the grid while a change of step is under way
                            .graphicsLayer { alpha = if (morph != null) 0f else 1f }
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
                            items(uiState.items, key = { item -> item.gridKey() }) { item ->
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
                    morph?.let { change -> GridMorphLayer(change, geometry(change.from), geometry(change.to), itemsByKey, heightPx) }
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

/** The grid's key of an item (its tile's, and the pinch's layer's). */
private fun GalleryItem.gridKey() = "${promptId}_$filename"

/**
 * A change of step under way, started by a pinch crossing a threshold ([PinchSteps]): the tile under the fingers and
 * where in it they touched ([fy], 0–1 down the tile), the fingers' place then ([pivot]), and how far from [from] to
 * [to] ([progress], run through by the motion scheme).
 */
private class GridMorph(val anchor: String, val fy: Float, val pivot: Offset, val from: GridStep, val to: GridStep) {
    val progress = Animatable(0f)
}

/** What the grid settles on after a change of step: the step, and the content's place at the top of the screen as the layer left it. */
private data class GridSettle(val step: GridStep, val y: Float)

/**
 * The change of step's layer: every tile visible at either step, between its place at one and at the other
 * ([Morphs.pieces]), with the largest thumbnail already in memory (nothing is read for it), else the empty container.
 */
@Composable
private fun GridMorphLayer(change: GridMorph, from: GridGeometry, to: GridGeometry, items: Map<String, GalleryItem>, viewport: Float) {
    val pieces = Morphs.pieces(from, to, change.anchor, change.pivot.y, change.fy, viewport, change.progress.value)
    val density = LocalDensity.current
    Box(Modifier.fillMaxSize().clipToBounds()) {
        for (piece in pieces) {
            val item = items[piece.key] ?: continue
            key(piece.key) {
                val box = piece.box
                val place = Modifier
                    .offset { IntOffset(box.left.roundToInt(), box.top.roundToInt()) }
                    .size(with(density) { box.width.toDp() }, with(density) { box.height.toDp() })
                    .clip(RoundedCornerShape(TILE_CORNER))
                val thumb = remember(piece.key) { GalleryThumbnails.peekAny(item.toCacheKey()) as? Thumb.Image }
                if (thumb != null) {
                    Image(remember(thumb) { thumb.bitmap.asImageBitmap() }, contentDescription = null, contentScale = ContentScale.Crop, modifier = place)
                } else {
                    Box(place.background(MaterialTheme.colorScheme.surfaceContainer))
                }
            }
        }
    }
}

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
    // Read again once the caches are cleared (a refresh, a disconnect), the picture shown kept meanwhile; until the
    // tile's own size is read, a size in memory stands in
    val generation = MediaCache.generation
    // A tile that couldn't be fetched tries again when the connection is back (only such tiles: a reading under way
    // isn't restarted)
    var retry by remember { mutableIntStateOf(0) }
    val thumb by produceState(
        GalleryThumbnails.peek(cacheKey, px) ?: GalleryThumbnails.peekAny(cacheKey),
        cacheKey.keyString, GalleryThumbnails.sizeFor(px), generation, retry
    ) {
        val connection = MediaCache.reconnections
        val read = GalleryThumbnails.peek(cacheKey, px) ?: GalleryThumbnails.load(source, px)
        value = read
        // Failed after the connection came back while it was being read: once more
        if (read == Thumb.Unavailable && MediaCache.reconnections != connection) retry++
    }
    LaunchedEffect(MediaCache.reconnections) {
        if (thumb == Thumb.Unavailable) retry++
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
