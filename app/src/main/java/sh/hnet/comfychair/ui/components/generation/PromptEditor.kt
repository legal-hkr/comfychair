package sh.hnet.comfychair.ui.components.generation

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.ToggleButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.PopupProperties
import kotlinx.coroutines.launch
import sh.hnet.comfychair.R
import sh.hnet.comfychair.model.PromptBrick
import sh.hnet.comfychair.model.PromptComposition
import sh.hnet.comfychair.model.PromptPreset
import sh.hnet.comfychair.model.PromptTemplates
import sh.hnet.comfychair.ui.components.config.CommonGenerationState
import sh.hnet.comfychair.ui.components.dialogs.FullScreenDialogBars
import sh.hnet.comfychair.ui.components.shared.PromptPresetDropdown
import sh.hnet.comfychair.ui.components.shared.TooltipIconButton
import sh.hnet.comfychair.ui.components.shared.menuScroll
import sh.hnet.comfychair.ui.components.shared.rememberSpellCheckOutputTransformation
import sh.hnet.comfychair.viewmodel.PromptPresetUiState
import sh.hnet.comfychair.viewmodel.PromptPresetViewModel

/** The two prompts of a workflow, as tabs of the prompt editor. */
enum class PromptTab { POSITIVE, NEGATIVE }

private val ComposerShape = RoundedCornerShape(24.dp)

/**
 * The prompt in the dock and its full-screen editor. The dock shows the positive prompt (with the prompt library and
 * clear); tapping it opens the editor. A workflow with only a negative prompt shows that one, opening the editor on its
 * tab; a workflow without prompts shows nothing.
 *
 * @param preview Shown small in the editor, so what is described stays in view
 * @param generateEnabled Whether the editor's Generate may submit (as the dock's Generate button)
 * @param onGenerate Submits a job; the editor closes, back to the screen to follow it
 */
@Composable
fun PromptDock(
    state: CommonGenerationState,
    onPositiveChange: (String) -> Unit,
    onNegativeChange: (String) -> Unit,
    preview: Bitmap?,
    presetViewModel: PromptPresetViewModel,
    presetUiState: PromptPresetUiState,
    spellCheckEnabled: Boolean,
    generateEnabled: Boolean,
    onGenerate: () -> Unit
) {
    val hasPositive = state.capabilities.hasPositivePrompt
    val hasNegative = state.capabilities.hasNegativePrompt
    if (!hasPositive && !hasNegative) return
    var editorTab by rememberSaveable { mutableStateOf<PromptTab?>(null) }
    val positiveChange: (String) -> Unit = {
        onPositiveChange(it)
        presetViewModel.clearActivePreset()
    }
    val negativeChange: (String) -> Unit = {
        onNegativeChange(it)
        presetViewModel.clearActivePreset(negative = true)
    }

    if (hasPositive) {
        PromptComposer(
            text = state.positivePrompt,
            placeholderRes = R.string.hint_describe_generation,
            onOpen = { editorTab = PromptTab.POSITIVE },
            onClear = { positiveChange("") },
            composition = presetUiState.compositionOf(state.positivePrompt),
            leading = { PromptLibraryButton(state.positivePrompt, presetViewModel, presetUiState) }
        )
    } else {
        PromptComposer(
            text = state.negativePrompt,
            placeholderRes = R.string.hint_negative_prompt,
            onOpen = { editorTab = PromptTab.NEGATIVE },
            onClear = { negativeChange("") },
            composition = presetUiState.compositionOf(state.negativePrompt)
        )
    }

    editorTab?.let { tab ->
        PromptEditor(
            initialTab = tab,
            hasPositive = hasPositive,
            hasNegative = hasNegative,
            positive = state.positivePrompt,
            onPositiveChange = positiveChange,
            negative = state.negativePrompt,
            onNegativeChange = negativeChange,
            preview = preview,
            presetViewModel = presetViewModel,
            presetUiState = presetUiState,
            spellCheckEnabled = spellCheckEnabled,
            generateEnabled = generateEnabled,
            onGenerate = {
                onGenerate()
                editorTab = null
            },
            onDismiss = { editorTab = null }
        )
    }
}

/**
 * The prompt as the dock shows it: a filled field of up to three lines; tapping it opens the editor. The text of
 * templates applied around it ([composition]) is dimmed, the user's own words at full strength.
 */
@Composable
private fun PromptComposer(
    text: String,
    placeholderRes: Int,
    onOpen: () -> Unit,
    onClear: () -> Unit,
    composition: PromptComposition? = null,
    leading: (@Composable () -> Unit)? = null
) {
    val placeholder = stringResource(placeholderRes)
    val dimColor = MaterialTheme.colorScheme.outline
    val shown = remember(text, composition, dimColor) { withTemplatesDimmed(text, composition, dimColor) }
    Surface(
        onClick = onOpen,
        shape = ComposerShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 56.dp)
                .padding(start = if (leading != null) 4.dp else 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            leading?.invoke()
            Text(
                text = if (text.isEmpty()) AnnotatedString(placeholder) else shown,
                style = MaterialTheme.typography.bodyLarge,
                color = if (text.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = 12.dp)
            )
            if (text.isNotEmpty()) {
                IconButton(onClick = onClear) {
                    Icon(ImageVector.vectorResource(R.drawable.ic_close), contentDescription = stringResource(R.string.content_description_clear))
                }
            } else {
                Spacer(Modifier.width(12.dp))
            }
        }
    }
}

/**
 * The prompt library menu: favorite prompts, the library, saving and resetting the prompt. [negative] takes them for
 * the negative prompt: a favorite or the library's prompt replaces it, Reset restores the workflow's default negative.
 */
@Composable
private fun PromptLibraryButton(
    prompt: String,
    presetViewModel: PromptPresetViewModel,
    presetUiState: PromptPresetUiState,
    negative: Boolean = false
) {
    PromptPresetDropdown(
        favorites = presetUiState.favorites,
        inUse = (if (negative) presetUiState.activeNegativePresetId else presetUiState.activePresetId) != null ||
            presetUiState.compositionOf(prompt) != null,
        currentPromptIsEmpty = prompt.isEmpty(),
        onPresetSelected = { presetViewModel.onPresetSelected(it, negative = negative) },
        onOpenLibrary = { presetViewModel.showLibrary(negative) },
        onSaveCurrentPrompt = { presetViewModel.showSaveDialog(prompt) },
        onResetPrompt = { presetViewModel.resetPrompt(negative) }
    )
}

/**
 * Full-screen prompt editor over the screen, above the keyboard: the result in small, the Positive and Negative
 * prompts as tabs (Negative only when the workflow has it), on either tab the templates applied as chips with Add
 * template and the prompt they make (GH #64), the user's own words, and a row above the keyboard with the prompt library, saving to it, clearing, and Generate, which
 * also closes it. Done or Back closes it; the text is kept as typed.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PromptEditor(
    initialTab: PromptTab,
    hasPositive: Boolean,
    hasNegative: Boolean,
    positive: String,
    onPositiveChange: (String) -> Unit,
    negative: String,
    onNegativeChange: (String) -> Unit,
    preview: Bitmap?,
    presetViewModel: PromptPresetViewModel,
    presetUiState: PromptPresetUiState,
    spellCheckEnabled: Boolean,
    generateEnabled: Boolean,
    onGenerate: () -> Unit,
    onDismiss: () -> Unit
) {
    var tab by rememberSaveable { mutableStateOf(initialTab) }
    val text = if (tab == PromptTab.POSITIVE) positive else negative
    val onTextChange = if (tab == PromptTab.POSITIVE) onPositiveChange else onNegativeChange
    // Templates applied around the tab's prompt (GH #64): the same row and card on both pages
    val composition = presetUiState.compositionOf(text)
    val currentComposition by rememberUpdatedState(composition)

    // The field holds the user's own words only, the templates around them (`around`) shown with them in the preview
    // above it: the keyboard sees and edits only the user's words. Changes made elsewhere (a preset, a template,
    // clearing) replace the field's text, the cursor at the end. `synced` is the prompt last passed either way, so the
    // field's own changes coming back as `text` don't reset it
    val around = remember(tab) { mutableStateOf(composition) }
    val field = remember(tab) { TextFieldState(composition?.original ?: text) }
    val synced = remember(tab) { arrayOf(text) }
    val currentOnTextChange by rememberUpdatedState(onTextChange)
    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(field) {
        snapshotFlow { field.text.toString() }.collect { own ->
            val wrap = around.value
            val edited = wrap?.copy(original = own)
            val prompt = edited?.text ?: own
            if (prompt != synced[0]) {
                synced[0] = prompt
                if (wrap != null && edited != null) {
                    presetViewModel.onCompositionChanged(wrap, edited)
                    around.value = edited
                }
                // A merge's Undo is for the text as it was merged
                snackbarHostState.currentSnackbarData?.dismiss()
                currentOnTextChange(prompt)
            }
        }
    }
    // Another composition of the same prompt (a template merged into the user's words, or that undone; templates deleted
    // in the library): the field's text becomes the new original, the cursor staying by the same words
    fun recompose(next: PromptComposition) {
        val shift = (around.value?.originalStart ?: 0) - next.originalStart
        around.value = next.takeIf { it.bricks.isNotEmpty() }
        field.edit {
            val old = selection
            replace(0, length, next.original)
            selection = TextRange((old.start + shift).coerceIn(0, length), (old.end + shift).coerceIn(0, length))
        }
    }
    LaunchedEffect(field, text) {
        if (text != synced[0]) {
            synced[0] = text
            // Changed from outside (a template applied, removed or edited): a merge's Undo would bring back what it was
            snackbarHostState.currentSnackbarData?.takeIf { it.visuals.actionLabel != null }?.dismiss()
            val wrap = currentComposition
            around.value = wrap
            val own = wrap?.original ?: text
            // Templates applied or removed around the same words keep the cursor where it is
            if (field.text.toString() != own) {
                field.edit {
                    replace(0, length, own)
                    selection = TextRange(own.length)
                }
            }
        }
    }
    // The templates gone while the prompt stayed (deleted, or no longer templates, in the library): its text is plain now.
    // Only for the prompt the field shows; while typing, the view model can be a step ahead of the text
    LaunchedEffect(field, composition == null) {
        if (composition == null && around.value != null && text == synced[0]) recompose(PromptComposition(text))
    }
    LaunchedEffect(tab) { snackbarHostState.currentSnackbarData?.dismiss() }
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    val templateNames = presetUiState.allPresets.associate { it.id to it.name }
    val merge: (PromptBrick) -> Unit = { brick ->
        around.value?.let { wrap ->
            val merged = wrap.merged(brick.presetId)
            presetViewModel.onCompositionChanged(wrap, merged)
            recompose(merged)
            val name = templateNames[brick.presetId]
            val message = if (wrap.bricks.size - merged.bricks.size == 1 && name != null) {
                resources.getString(R.string.msg_template_merged, name)
            } else {
                resources.getString(R.string.msg_templates_merged)
            }
            // One Undo at a time: an earlier merge's would bring back a state this one has changed
            snackbarHostState.currentSnackbarData?.dismiss()
            val after = merged.takeIf { it.bricks.isNotEmpty() }
            scope.launch {
                val result = snackbarHostState.showSnackbar(message, actionLabel = resources.getString(R.string.button_undo), duration = SnackbarDuration.Short)
                if (result == SnackbarResult.ActionPerformed && synced[0] == wrap.text && around.value == after) {
                    presetViewModel.onCompositionChanged(merged, wrap)
                    recompose(wrap)
                }
            }
        }
    }

    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(tab) { focusRequester.requestFocus() }
    val spellCheck = rememberSpellCheckOutputTransformation(field, enabled = spellCheckEnabled)
    val previewBitmap = remember(preview) { preview?.asImageBitmap() }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        FullScreenDialogBars()
        Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxSize()) {
            // Safe drawing includes the keyboard, so the row above it stays in view
            Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                Column(Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        previewBitmap?.let {
                            Image(
                                it,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.size(40.dp).clip(RoundedCornerShape(10.dp))
                            )
                        }
                        if (hasPositive && hasNegative) {
                            Row(horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
                                ToggleButton(
                                    checked = tab == PromptTab.POSITIVE,
                                    onCheckedChange = { if (it) tab = PromptTab.POSITIVE },
                                    shapes = ButtonGroupDefaults.connectedLeadingButtonShapes()
                                ) { Text(stringResource(R.string.tab_prompt_positive)) }
                                ToggleButton(
                                    checked = tab == PromptTab.NEGATIVE,
                                    onCheckedChange = { if (it) tab = PromptTab.NEGATIVE },
                                    shapes = ButtonGroupDefaults.connectedTrailingButtonShapes()
                                ) { Text(stringResource(R.string.tab_prompt_negative)) }
                            }
                        } else {
                            Text(
                                stringResource(if (tab == PromptTab.POSITIVE) R.string.tab_prompt_positive else R.string.tab_prompt_negative),
                                style = MaterialTheme.typography.titleMedium
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        TooltipIconButton(ImageVector.vectorResource(R.drawable.ic_check), stringResource(R.string.button_done), onDismiss)
                    }

                    // The same template row on both pages, wrapping the tab's prompt
                    val negative = tab == PromptTab.NEGATIVE
                    TemplateChips(
                        applied = around.value?.bricks.orEmpty(),
                        presets = presetUiState.allPresets,
                        onApply = { presetViewModel.onTemplateApplied(it, text, negative = negative) },
                        onRemove = { presetViewModel.onTemplateRemoved(it.presetId, text, negative = negative) },
                        onMerge = merge,
                        onEdit = { presetViewModel.showEditDialog(it.presetId) },
                        onNewTemplate = { presetViewModel.showNewDialog(PromptTemplates.PLACEHOLDER) },
                        onOpenLibrary = { presetViewModel.showLibrary(negative) },
                        modifier = Modifier.padding(bottom = 8.dp)
                    )

                    // With templates, one card reading as the prompt will be generated: their text before the user's
                    // words, the field with the words, their text after. The field stays the same composable either
                    // way (only its surroundings change), so applying the first template keeps the focus and keyboard
                    val wrap = around.value
                    val fieldStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = 17.sp)
                    val cardPadding = if (wrap != null) 6.dp else 0.dp
                    val cardGap = 6.dp
                    BoxWithConstraints(
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp)
                    ) {
                        val density = LocalDensity.current
                        var beforeHeight by remember { mutableIntStateOf(0) }
                        var afterHeight by remember { mutableIntStateOf(0) }
                        val before = wrap?.before.orEmpty()
                        val after = wrap?.after.orEmpty()
                        // The field fills what the card leaves (at least 96 dp) and grows with its text; then the card
                        // scrolls as a whole, the field bringing its cursor into view
                        val aroundHeight = with(density) {
                            (if (before.isNotEmpty()) beforeHeight.toDp() + cardGap else 0.dp) +
                                (if (after.isNotEmpty()) afterHeight.toDp() + cardGap else 0.dp)
                        }
                        val fieldMin = (maxHeight - cardPadding * 2 - aroundHeight).coerceAtLeast(if (wrap != null) 96.dp else 0.dp)
                        Column(
                            verticalArrangement = Arrangement.spacedBy(cardGap),
                            modifier = Modifier
                                .fillMaxSize()
                                .then(
                                    if (wrap != null) {
                                        Modifier
                                            .clip(MaterialTheme.shapes.largeIncreased)
                                            .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                    } else {
                                        Modifier
                                    }
                                )
                                .verticalScroll(rememberScrollState())
                                .padding(cardPadding)
                        ) {
                            if (before.isNotEmpty()) {
                                Text(
                                    before,
                                    style = fieldStyle,
                                    color = MaterialTheme.colorScheme.outline,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .onSizeChanged { beforeHeight = it.height }
                                        .padding(horizontal = 16.dp, vertical = 6.dp)
                                )
                            }
                            TextField(
                                state = field,
                                placeholder = {
                                    Text(
                                        stringResource(
                                            when {
                                                wrap != null -> R.string.hint_your_words
                                                tab == PromptTab.POSITIVE -> R.string.hint_describe_generation
                                                else -> R.string.hint_negative_prompt
                                            }
                                        )
                                    )
                                },
                                textStyle = fieldStyle,
                                outputTransformation = spellCheck,
                                keyboardOptions = KeyboardOptions(autoCorrectEnabled = spellCheckEnabled),
                                // Nested in the card: its corners follow the card's, less its padding
                                shape = RoundedCornerShape(if (wrap != null) 14.dp else 24.dp),
                                // No underline: the rounded container is the field
                                colors = TextFieldDefaults.colors(
                                    focusedIndicatorColor = Color.Transparent,
                                    unfocusedIndicatorColor = Color.Transparent,
                                    disabledIndicatorColor = Color.Transparent
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = fieldMin)
                                    .focusRequester(focusRequester)
                            )
                            if (after.isNotEmpty()) {
                                Text(
                                    after,
                                    style = fieldStyle,
                                    color = MaterialTheme.colorScheme.outline,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .onSizeChanged { afterHeight = it.height }
                                        .padding(horizontal = 16.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }

                    // Above the keyboard
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(64.dp)
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // The library menu and the save take the tab's prompt: the same buttons on the positive and
                        // the negative page, from the same code
                        PromptLibraryButton(text, presetViewModel, presetUiState, negative = tab == PromptTab.NEGATIVE)
                        TooltipIconButton(
                            ImageVector.vectorResource(R.drawable.ic_bookmark_add),
                            stringResource(R.string.metadata_save_prompt),
                            { presetViewModel.showSaveDialog(text) },
                            enabled = text.isNotBlank()
                        )
                        TooltipIconButton(
                            ImageVector.vectorResource(R.drawable.ic_backspace),
                            stringResource(R.string.content_description_clear),
                            { onTextChange("") },
                            enabled = text.isNotEmpty()
                        )
                        Spacer(Modifier.weight(1f))
                        Button(
                            onClick = onGenerate,
                            enabled = generateEnabled,
                            contentPadding = PaddingValues(horizontal = 20.dp),
                            modifier = Modifier.height(48.dp)
                        ) {
                            Icon(ImageVector.vectorResource(R.drawable.ic_auto_awesome), contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                            Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                            Text(stringResource(R.string.button_generate))
                        }
                    }
                }
                // The editor's own (a window over the app's): above the row over the keyboard, as the app's over Generate
                SnackbarHost(
                    snackbarHostState,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 64.dp)
                ) { data ->
                    Snackbar(data, shape = MaterialTheme.shapes.extraLarge, modifier = Modifier.padding(horizontal = 12.dp))
                }
            }
        }
    }
}

/**
 * The templates applied around the prompt as chips, innermost first (the order they wrap it in), then Add template; one
 * row, scrolling sideways, so the field never moves. A chip's menu removes its template, merges it into the user's words
 * or edits the saved template.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun TemplateChips(
    applied: List<PromptBrick>,
    presets: List<PromptPreset>,
    onApply: (String) -> Unit,
    onRemove: (PromptBrick) -> Unit,
    onMerge: (PromptBrick) -> Unit,
    onEdit: (PromptBrick) -> Unit,
    onNewTemplate: () -> Unit,
    onOpenLibrary: () -> Unit,
    modifier: Modifier = Modifier
) {
    val names = presets.associate { it.id to it.name }
    val rowState = rememberLazyListState()
    // A template applied: Add template, after it, stays in view
    LaunchedEffect(applied.size) {
        if (applied.isNotEmpty()) rowState.animateScrollToItem(applied.size)
    }
    LazyRow(
        state = rowState,
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.fillMaxWidth()
    ) {
        items(applied, key = { it.presetId }) { brick ->
            TemplateChip(
                name = names[brick.presetId] ?: brick.text,
                onRemove = { onRemove(brick) },
                onMerge = { onMerge(brick) },
                onEdit = { onEdit(brick) }
            )
        }
        item(key = "add") {
            AddTemplateChip(
                templates = presets.filter { preset -> PromptTemplates.isTemplate(preset.prompt) },
                applied = applied.mapTo(HashSet()) { it.presetId },
                onApply = onApply,
                onNewTemplate = onNewTemplate,
                onOpenLibrary = onOpenLibrary
            )
        }
    }
}

/** The template menus' popup: it leaves the focus (and the keyboard) with the prompt field. */
private val TypingMenuProperties = PopupProperties(focusable = false)

/** An applied template: its name; tapping it opens its menu. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun TemplateChip(name: String, onRemove: () -> Unit, onMerge: () -> Unit, onEdit: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val close = { expanded = false }
    Box {
        InputChip(
            selected = true,
            onClick = { expanded = true },
            label = { Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 160.dp)) },
            trailingIcon = { Icon(ImageVector.vectorResource(R.drawable.ic_arrow_drop_down), contentDescription = null, modifier = Modifier.size(InputChipDefaults.IconSize)) }
        )
        // Not focusable, as Material's menus of an editable field: the keyboard stays up while it's open. Back then
        // reaches the editor's window first, so it closes the menu here
        BackHandler(enabled = expanded, onBack = close)
        DropdownMenuPopup(expanded = expanded, onDismissRequest = close, properties = TypingMenuProperties) {
            DropdownMenuGroup(shapes = MenuDefaults.groupShape(0, 2)) {
                listOf(
                    Triple(R.string.button_remove_template, R.drawable.ic_close, onRemove),
                    Triple(R.string.button_merge_into_text, R.drawable.ic_call_merge, onMerge)
                ).forEachIndexed { index, (label, icon, action) ->
                    DropdownMenuItem(
                        text = { Text(stringResource(label)) },
                        leadingIcon = { Icon(ImageVector.vectorResource(icon), contentDescription = null) },
                        shape = MenuDefaults.itemShape(index, 2).shape,
                        onClick = {
                            close()
                            action()
                        }
                    )
                }
            }
            Spacer(Modifier.height(MenuDefaults.GroupSpacing))
            DropdownMenuGroup(shapes = MenuDefaults.groupShape(1, 2)) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.button_edit_template)) },
                    leadingIcon = { Icon(ImageVector.vectorResource(R.drawable.ic_edit), contentDescription = null) },
                    shape = MenuDefaults.itemShape(0, 1).shape,
                    onClick = {
                        close()
                        onEdit()
                    }
                )
            }
        }
    }
}

/**
 * Add template and its menu: the favorite templates, then all the others, without the applied ones; with none saved yet,
 * New template; last, the prompt library. A template applies at once and closes the menu.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AddTemplateChip(
    templates: List<PromptPreset>,
    applied: Set<String>,
    onApply: (String) -> Unit,
    onNewTemplate: () -> Unit,
    onOpenLibrary: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val close = { expanded = false }
    val offered = templates.filterNot { it.id in applied }
    val favorites = offered.filter { it.isFavorite }
    val others = offered.filterNot { it.isFavorite }
    Box {
        AssistChip(
            onClick = { expanded = true },
            label = { Text(stringResource(R.string.button_add_template)) },
            leadingIcon = { Icon(ImageVector.vectorResource(R.drawable.ic_add), contentDescription = null, modifier = Modifier.size(AssistChipDefaults.IconSize)) }
        )
        val groups = listOf(favorites, others).filter { it.isNotEmpty() }
        val groupCount = groups.size + (if (templates.isEmpty()) 1 else 0) + 1
        // Not focusable, as Material's menus of an editable field: the keyboard stays up while it's open. Back then
        // reaches the editor's window first, so it closes the menu here
        BackHandler(enabled = expanded, onBack = close)
        DropdownMenuPopup(expanded = expanded, onDismissRequest = close, properties = TypingMenuProperties) {
            var group = 0
            // The templates can be many: each group scrolls in what the others leave. The weight goes on a box around the
            // group, as the group puts its modifier on its inner column, where the menu's column can't see it
            groups.forEach { list ->
                Box(Modifier.weight(1f, fill = false)) {
                    DropdownMenuGroup(shapes = MenuDefaults.groupShape(group++, groupCount), modifier = Modifier.menuScroll()) {
                        MenuDefaults.DropdownMenuGroupLabel {
                            Text(stringResource(if (list === favorites) R.string.prompt_library_filter_favorites else R.string.label_all_templates))
                        }
                        list.forEachIndexed { index, preset ->
                            DropdownMenuItem(
                                text = { Text(preset.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                supportingText = { Text(preset.prompt, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                shape = MenuDefaults.itemShape(index, list.size).shape,
                                onClick = {
                                    close()
                                    onApply(preset.id)
                                },
                                modifier = Modifier.widthIn(max = 280.dp)
                            )
                        }
                    }
                }
                Spacer(Modifier.height(MenuDefaults.GroupSpacing))
            }
            if (templates.isEmpty()) {
                DropdownMenuGroup(shapes = MenuDefaults.groupShape(group++, groupCount)) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.button_new_template)) },
                        supportingText = { Text(stringResource(R.string.hint_new_template)) },
                        leadingIcon = { Icon(ImageVector.vectorResource(R.drawable.ic_add), contentDescription = null) },
                        shape = MenuDefaults.itemShape(0, 1).shape,
                        onClick = {
                            close()
                            onNewTemplate()
                        },
                        modifier = Modifier.widthIn(max = 280.dp)
                    )
                }
                Spacer(Modifier.height(MenuDefaults.GroupSpacing))
            }
            DropdownMenuGroup(shapes = MenuDefaults.groupShape(group, groupCount)) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.prompt_presets_open_library)) },
                    leadingIcon = { Icon(ImageVector.vectorResource(R.drawable.ic_library_books), contentDescription = null) },
                    shape = MenuDefaults.itemShape(0, 1).shape,
                    onClick = {
                        close()
                        onOpenLibrary()
                    }
                )
            }
        }
    }
}

/** [text] with the text of the templates applied around it ([composition], while it makes [text]) in [dimColor]. */
private fun withTemplatesDimmed(text: String, composition: PromptComposition?, dimColor: Color): AnnotatedString = buildAnnotatedString {
    append(text)
    if (composition != null && composition.text == text) {
        val dim = SpanStyle(color = dimColor)
        if (composition.before.isNotEmpty()) addStyle(dim, 0, composition.originalStart)
        if (composition.after.isNotEmpty()) addStyle(dim, composition.originalEnd, text.length)
    }
}
