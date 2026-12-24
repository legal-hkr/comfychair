package sh.hnet.comfychair.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import sh.hnet.comfychair.R
import sh.hnet.comfychair.model.PromptPreset
import sh.hnet.comfychair.model.PromptTemplates
import sh.hnet.comfychair.ui.components.dialogs.ConfirmDialog
import sh.hnet.comfychair.ui.components.dialogs.FullScreenDialogBars
import sh.hnet.comfychair.ui.components.settings.groupShapes
import sh.hnet.comfychair.ui.components.shared.LocalSnackbarLift
import sh.hnet.comfychair.ui.components.shared.NoOverscrollContainer
import sh.hnet.comfychair.ui.components.shared.SearchCountLine
import sh.hnet.comfychair.ui.components.shared.SearchEmptyState
import sh.hnet.comfychair.ui.components.shared.SearchField
import sh.hnet.comfychair.ui.components.shared.SearchFilter
import sh.hnet.comfychair.ui.components.shared.SearchFilterChips
import sh.hnet.comfychair.ui.components.shared.highlighted
import sh.hnet.comfychair.ui.components.shared.mainActionPlace

/**
 * The prompt library, full screen: search, a Favorites chip and tag chips, then the templates and the prompts as
 * segmented rows, each kind with its count (GH #64). Tapping a template applies it around the prompt being filled
 * (nothing when it's applied already: the editor's chips show which are) and closes; tapping a prompt uses it — into
 * the field the library was opened for — and closes; opened for the positive prompt, a prompt's menu also offers Use
 * in negative prompt; holding either
 * opens Edit, Duplicate and Delete (confirmed). New prompt, the page's main action, writes one from scratch. Empty, it
 * offers to save the screen's current prompt.
 *
 * @param onSaveCurrent Saves the screen's current prompt; null when it's empty
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PromptLibraryDialog(
    presets: List<PromptPreset>,
    availableTags: Set<String>,
    searchQuery: String,
    selectedTags: Set<String>,
    filterFavoritesOnly: Boolean,
    onSearchQueryChange: (String) -> Unit,
    onTagToggle: (String) -> Unit,
    onToggleFavoritesFilter: () -> Unit,
    onPresetSelected: (String) -> Unit,
    /** Loads a prompt into the negative prompt field from the row's menu; null when the library fills the negative one
     * already, where tapping a prompt does. */
    onPresetSelectedNegative: ((String) -> Unit)?,
    onTemplateApplied: (String) -> Unit,
    onNewPrompt: () -> Unit,
    messages: Flow<Int>,
    onToggleFavorite: (String) -> Unit,
    onEditPreset: (String) -> Unit,
    onDuplicatePreset: (String) -> Unit,
    onDeletePreset: (String) -> Unit,
    onDismiss: () -> Unit,
    onClearFilters: () -> Unit,
    totalCount: Int,
    tagCounts: Map<String, Int>,
    onSaveCurrent: (() -> Unit)? = null
) {
    var presetToDelete by remember { mutableStateOf<PromptPreset?>(null) }
    val filtersOn = selectedTags.isNotEmpty() || filterFavoritesOnly
    val filtering = searchQuery.isNotBlank() || filtersOn
    // The field's text, handed to the view model as typed
    val search = rememberTextFieldState(searchQuery)
    val currentOnQuery by rememberUpdatedState(onSearchQueryChange)
    LaunchedEffect(search) { snapshotFlow { search.text.toString() }.collect { currentOnQuery(it) } }
    // Favorites first, then the tags, most used first
    val resources = LocalResources.current
    val favoritesLabel = stringResource(R.string.prompt_library_filter_favorites)
    val filters = buildList {
        // The chip shows its star only while the filter is off (a check when on): outlined, as a favorite not set
        add(SearchFilter("favorites", favoritesLabel, filterFavoritesOnly, onToggleFavoritesFilter) {
            Icon(ImageVector.vectorResource(R.drawable.ic_star_outlined), contentDescription = null, modifier = Modifier.size(FilterChipDefaults.IconSize))
        })
        availableTags.sortedWith(compareByDescending<String> { tagCounts[it] ?: 0 }.thenBy { it.lowercase() }).forEach { tag ->
            add(SearchFilter("tag_$tag", tag, tag in selectedTags, { onTagToggle(tag) }))
        }
    }

    // The page's messages (saved, deleted), over everything else of the app's while it's open
    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(messages) {
        messages.collect { res ->
            launch { snackbarHostState.showSnackbar(resources.getString(res), duration = SnackbarDuration.Short) }
        }
    }
    val density = LocalDensity.current
    var snackbarHeight by remember { mutableStateOf(0.dp) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        FullScreenDialogBars()
        Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                Column(Modifier.fillMaxSize()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(start = 4.dp, end = 16.dp, top = 8.dp, bottom = 8.dp)
                    ) {
                        IconButton(onClick = onDismiss) {
                            Icon(ImageVector.vectorResource(R.drawable.ic_close), contentDescription = stringResource(R.string.content_description_close))
                        }
                        Text(
                            stringResource(R.string.title_prompt_library),
                            style = MaterialTheme.typography.titleLarge,
                            modifier = Modifier.padding(start = 8.dp)
                        )
                    }

                    SearchField(
                        state = search,
                        placeholder = pluralStringResource(R.plurals.prompts_search_hint, totalCount, totalCount),
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                    SearchFilterChips(
                        filters = filters,
                        moreLabel = { resources.getString(R.string.prompts_more_tags, it) },
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp)
                    )
                    val templates = presets.filter { PromptTemplates.isTemplate(it.prompt) }
                    val prompts = presets.filterNot { PromptTemplates.isTemplate(it.prompt) }
                    // With templates, each kind has its count over its rows instead
                    if (filtering && templates.isEmpty()) {
                        SearchCountLine(
                            stringResource(R.string.prompts_count, presets.size),
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp)
                        )
                    }

                    if (presets.isEmpty() && filtering) {
                        SearchEmptyState(
                            title = if (searchQuery.isNotBlank()) stringResource(R.string.prompts_none_title, searchQuery.trim())
                                else stringResource(R.string.msg_prompt_library_no_match),
                            body = if (filtersOn) stringResource(R.string.prompts_none_body) else null,
                            liftLabel = if (filtersOn) stringResource(R.string.prompts_search_all) else null,
                            liftIcon = ImageVector.vectorResource(R.drawable.ic_filter_alt_off),
                            onLift = onClearFilters
                        )
                    } else if (presets.isEmpty()) {
                        LibraryEmptyState(filtering = false, onSaveCurrent = onSaveCurrent, modifier = Modifier.weight(1f))
                    } else {
                        NoOverscrollContainer(modifier = Modifier.weight(1f)) {
                            LazyColumn(
                                // The room under the filters scrolls with the rows, so they pass right under them; under the last
                                // row, room for the New prompt pill (88 dp and more)
                                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                if (templates.isNotEmpty()) {
                                    item(key = "templates_count") {
                                        SearchCountLine(stringResource(R.string.label_templates_count, templates.size), modifier = Modifier.padding(bottom = 6.dp))
                                    }
                                    itemsIndexed(templates, key = { _, preset -> preset.id }) { index, preset ->
                                        PresetRow(
                                            preset = preset,
                                            highlight = searchQuery.trim().ifEmpty { null },
                                            shapes = groupShapes(index, templates.size),
                                            onUse = {
                                                onTemplateApplied(preset.id)
                                                onDismiss()
                                            },
                                            onUseNegative = null,
                                            onToggleFavorite = { onToggleFavorite(preset.id) },
                                            onEdit = { onEditPreset(preset.id) },
                                            onDuplicate = { onDuplicatePreset(preset.id) },
                                            onDelete = { presetToDelete = preset }
                                        )
                                    }
                                    if (prompts.isNotEmpty()) {
                                        item(key = "prompts_count") {
                                            SearchCountLine(stringResource(R.string.prompts_count, prompts.size), modifier = Modifier.padding(top = 16.dp, bottom = 6.dp))
                                        }
                                    }
                                }
                                itemsIndexed(prompts, key = { _, preset -> preset.id }) { index, preset ->
                                    PresetRow(
                                        preset = preset,
                                        highlight = searchQuery.trim().ifEmpty { null },
                                        shapes = groupShapes(index, prompts.size),
                                        onUse = {
                                            onPresetSelected(preset.id)
                                            onDismiss()
                                        },
                                        onUseNegative = onPresetSelectedNegative?.let { onUseNegative ->
                                            {
                                                onUseNegative(preset.id)
                                                onDismiss()
                                            }
                                        },
                                        onToggleFavorite = { onToggleFavorite(preset.id) },
                                        onEdit = { onEditPreset(preset.id) },
                                        onDuplicate = { onDuplicatePreset(preset.id) },
                                        onDelete = { presetToDelete = preset }
                                    )
                                }
                            }
                        }
                    }
                }
                // The page's main action, above a showing snackbar (its height measured with the 12 dp under it): the
                // screen's snackbars are under the page, so only its own count
                val lift = if (snackbarHostState.currentSnackbarData != null) snackbarHeight else 0.dp
                CompositionLocalProvider(LocalSnackbarLift provides lift) {
                    ExtendedFloatingActionButton(
                        onClick = onNewPrompt,
                        icon = { Icon(ImageVector.vectorResource(R.drawable.ic_add), contentDescription = null) },
                        text = { Text(stringResource(R.string.button_new_prompt)) },
                        shape = CircleShape,
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.align(Alignment.BottomCenter).mainActionPlace(systemBar = false)
                    )
                }
                SnackbarHost(snackbarHostState, Modifier.align(Alignment.BottomCenter)) { data ->
                    Snackbar(
                        data,
                        shape = MaterialTheme.shapes.extraLarge,
                        modifier = Modifier
                            .padding(start = 12.dp, end = 12.dp, bottom = 12.dp)
                            .onSizeChanged { snackbarHeight = with(density) { it.height.toDp() } }
                    )
                }
            }
        }
    }

    presetToDelete?.let { preset ->
        ConfirmDialog(
            title = stringResource(R.string.title_delete_named, preset.name),
            text = stringResource(R.string.msg_delete_prompt),
            confirmLabel = stringResource(R.string.button_delete),
            icon = ImageVector.vectorResource(R.drawable.ic_delete),
            destructive = true,
            onConfirm = { onDeletePreset(preset.id) },
            onDismiss = { presetToDelete = null }
        )
    }
}

/** No prompts yet (offer to save the current one), or none matching the filters. */
@Composable
private fun LibraryEmptyState(filtering: Boolean, onSaveCurrent: (() -> Unit)?, modifier: Modifier) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = modifier
            .fillMaxWidth()
            .padding(24.dp)
    ) {
        Icon(
            if (filtering) ImageVector.vectorResource(R.drawable.ic_search_off) else ImageVector.vectorResource(R.drawable.ic_bookmark),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(48.dp)
        )
        Spacer(Modifier.height(12.dp))
        Text(
            stringResource(if (filtering) R.string.msg_prompt_library_no_match else R.string.msg_prompt_library_empty),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (!filtering && onSaveCurrent != null) {
            Spacer(Modifier.height(16.dp))
            FilledTonalButton(onClick = onSaveCurrent, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.button_save_current_prompt)) }
        }
    }
}

/**
 * A prompt or a template: its name and one line of it, and a star for favorites. Tap uses it; holding it opens its
 * menu. [onUseNegative] loads the prompt into the negative prompt field instead, from the menu; null (a template, whose
 * placeholder has no meaning there) leaves it out.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PresetRow(
    preset: PromptPreset,
    highlight: String?,
    shapes: ListItemShapes,
    onUse: () -> Unit,
    onUseNegative: (() -> Unit)?,
    onToggleFavorite: () -> Unit,
    onEdit: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit
) {
    var showMenu by remember { mutableStateOf(false) }
    val menuLabel = stringResource(R.string.button_more_options)
    val colors = ListItemDefaults.segmentedColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
    val supporting: @Composable () -> Unit = { Text(preset.prompt, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    val trailing: @Composable () -> Unit = {
        IconButton(onClick = onToggleFavorite) {
            Icon(
                if (preset.isFavorite) ImageVector.vectorResource(R.drawable.ic_star) else ImageVector.vectorResource(R.drawable.ic_star_outlined),
                contentDescription = stringResource(R.string.prompt_preset_toggle_favorite),
                tint = if (preset.isFavorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
    val name: @Composable () -> Unit = { Text(highlighted(preset.name, highlight), maxLines = 1, overflow = TextOverflow.Ellipsis) }
    Box {
        SegmentedListItem(
            onClick = onUse,
            onLongClick = { showMenu = true },
            onLongClickLabel = menuLabel,
            shapes = shapes,
            colors = colors,
            supportingContent = supporting,
            trailingContent = trailing,
            verticalAlignment = Alignment.CenterVertically,
            content = name
        )
        DropdownMenuPopup(expanded = showMenu, onDismissRequest = { showMenu = false }) {
            DropdownMenuGroup(shapes = MenuDefaults.groupShape(0, 2)) {
                val actions = buildList {
                    onUseNegative?.let { add(Triple(R.string.prompt_preset_use_negative, ImageVector.vectorResource(R.drawable.ic_block), it)) }
                    add(Triple(R.string.prompt_preset_edit, ImageVector.vectorResource(R.drawable.ic_edit), onEdit))
                    add(Triple(R.string.prompt_preset_duplicate, ImageVector.vectorResource(R.drawable.ic_content_copy), onDuplicate))
                }
                actions.forEachIndexed { index, (labelRes, icon, action) ->
                    DropdownMenuItem(
                        text = { Text(stringResource(labelRes)) },
                        leadingIcon = { Icon(icon, contentDescription = null) },
                        shape = MenuDefaults.itemShape(index, actions.size).shape,
                        onClick = {
                            showMenu = false
                            action()
                        }
                    )
                }
            }
            Spacer(Modifier.height(MenuDefaults.GroupSpacing))
            DropdownMenuGroup(shapes = MenuDefaults.groupShape(1, 2)) {
                val error = MaterialTheme.colorScheme.error
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.prompt_preset_delete), color = error) },
                    leadingIcon = { Icon(ImageVector.vectorResource(R.drawable.ic_delete), contentDescription = null, tint = error) },
                    shape = MenuDefaults.itemShape(0, 1).shape,
                    onClick = {
                        showMenu = false
                        onDelete()
                    }
                )
            }
        }
    }
}
