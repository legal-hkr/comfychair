package sh.hnet.comfychair.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import sh.hnet.comfychair.R
import sh.hnet.comfychair.model.PromptBrick
import sh.hnet.comfychair.model.PromptComposition
import sh.hnet.comfychair.model.PromptPreset
import sh.hnet.comfychair.model.PromptTemplates
import sh.hnet.comfychair.model.ScreenType
import sh.hnet.comfychair.model.compositionOf
import sh.hnet.comfychair.model.remembered
import sh.hnet.comfychair.storage.PromptPresetStorage

/**
 * UI state for prompt preset management.
 */
data class PromptPresetUiState(
    val favorites: List<PromptPreset> = emptyList(),
    val allPresets: List<PromptPreset> = emptyList(),
    val availableTags: Set<String> = emptySet(),
    val searchQuery: String = "",
    val selectedTags: Set<String> = emptySet(),
    val filterFavoritesOnly: Boolean = false,
    val activePresetId: String? = null,
    // The preset in the negative prompt field (the positive one above marks the positive field)
    val activeNegativePresetId: String? = null,
    val showLibrarySideSheet: Boolean = false,
    // The field the library was opened for: true fills the negative prompt, false the positive one
    val libraryNegative: Boolean = false,
    val showSaveDialog: Boolean = false,
    val editingPreset: PromptPreset? = null,
    val currentPromptForSave: String = "",
    // The dialog opened for a new prompt written from scratch (the library's New prompt, New template), not the current one
    val writingNew: Boolean = false,
    // The screen's prompts with templates applied, the most recent first (GH #64)
    val compositions: List<PromptComposition> = emptyList()
) {
    /** The templates applied around [prompt], while it is what they make; null for a plain prompt. */
    fun compositionOf(prompt: String): PromptComposition? = sh.hnet.comfychair.model.compositionOf(compositions, prompt)
}

/**
 * Events emitted by the PromptPresetViewModel.
 */
sealed class PromptPresetEvent {
    /** A saved prompt applied to a field: [negative] picks the negative prompt, false the positive one. */
    data class PresetApplied(val prompt: String, val negative: Boolean = false) : PromptPresetEvent()
    /** A template applied to prompts was edited: each prompt it made (key) becomes the one it makes now (value). */
    data class TemplateEdited(val rewritten: Map<String, String>) : PromptPresetEvent()
    data class ShowToast(val messageResId: Int) : PromptPresetEvent()
    data object MaxFavoritesReached : PromptPresetEvent()
    /** A prompt reset was asked for: [negative] picks the negative prompt, false the positive one. */
    data class ResetPrompt(val negative: Boolean = false) : PromptPresetEvent()
}

/**
 * ViewModel for managing prompt presets.
 * Each instance handles presets for a specific screen type.
 */
class PromptPresetViewModel : ViewModel() {
    private var storage: PromptPresetStorage? = null
    private var currentScreenType: ScreenType = ScreenType.TEXT_TO_IMAGE

    private val _uiState = MutableStateFlow(PromptPresetUiState())
    val uiState: StateFlow<PromptPresetUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<PromptPresetEvent>()
    val events = _events.asSharedFlow()

    // Messages while the library is open: its own snackbar, which its New prompt button rises above (a toast would cover
    // it, and the screen's snackbars are under the library)
    private val _libraryMessages = MutableSharedFlow<Int>()
    val libraryMessages = _libraryMessages.asSharedFlow()

    private fun notify(messageResId: Int) {
        viewModelScope.launch {
            if (_uiState.value.showLibrarySideSheet) _libraryMessages.emit(messageResId) else _events.emit(PromptPresetEvent.ShowToast(messageResId))
        }
    }

    /**
     * Initialize the ViewModel with context and screen type.
     * Must be called before using other methods.
     */
    fun initialize(context: Context, screenType: ScreenType) {
        storage = PromptPresetStorage(context)
        currentScreenType = screenType
        refreshPresets()
        // Writes from elsewhere in the app (a result's details save to any screen's library)
        if (changesJob == null) {
            changesJob = viewModelScope.launch {
                PromptPresetStorage.changes.drop(1).collect { refreshPresets() }
            }
        }
    }

    private var changesJob: Job? = null

    /**
     * Refresh presets from storage.
     * Call this when returning to the screen to catch external changes.
     */
    fun refreshPresets() {
        val storage = storage ?: return
        val newAllPresets = storage.getPresetsForScreen(currentScreenType)
        // Templates deleted, or no longer templates, can't be taken away: the prompts they made are plain text now
        val templateIds = newAllPresets.filter { PromptTemplates.isTemplate(it.prompt) }.mapTo(HashSet()) { it.id }
        val stored = storage.getCompositions(currentScreenType)
        val compositions = stored.filter { composition -> composition.bricks.all { it.presetId in templateIds } }
        if (compositions.size != stored.size) storage.saveCompositions(currentScreenType, compositions)
        _uiState.update { state ->
            // Clear activePresetId if the preset no longer exists
            val validActivePresetId = if (state.activePresetId != null &&
                newAllPresets.none { it.id == state.activePresetId }) {
                null
            } else {
                state.activePresetId
            }
            val validActiveNegativePresetId = if (state.activeNegativePresetId != null &&
                newAllPresets.none { it.id == state.activeNegativePresetId }) {
                null
            } else {
                state.activeNegativePresetId
            }
            state.copy(
                favorites = storage.getFavoritesForScreen(currentScreenType),
                allPresets = newAllPresets,
                availableTags = storage.getTagsForScreen(currentScreenType),
                activePresetId = validActivePresetId,
                activeNegativePresetId = validActiveNegativePresetId,
                compositions = compositions
            )
        }
    }

    /**
     * Update search query for filtering.
     */
    fun onSearchQueryChange(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    /**
     * Toggle a tag in the filter selection.
     */
    fun onTagToggle(tag: String) {
        _uiState.update { state ->
            val newTags = if (tag in state.selectedTags) {
                state.selectedTags - tag
            } else {
                state.selectedTags + tag
            }
            state.copy(selectedTags = newTags)
        }
    }

    /**
     * Clear all tag filters.
     */
    fun clearTagFilters() {
        _uiState.update { it.copy(selectedTags = emptySet()) }
    }

    /** Lift the tag and favorites filters (the search stays). */
    fun clearFilters() {
        _uiState.update { it.copy(selectedTags = emptySet(), filterFavoritesOnly = false) }
    }

    /**
     * Toggle the favorites-only filter.
     */
    fun onToggleFavoritesFilter() {
        _uiState.update { it.copy(filterFavoritesOnly = !it.filterFavoritesOnly) }
    }

    /**
     * Get presets filtered by current search query, selected tags, and favorites filter.
     */
    fun getFilteredPresets(): List<PromptPreset> {
        val state = _uiState.value
        return state.allPresets.filter { preset ->
            val matchesFavorites = !state.filterFavoritesOnly || preset.isFavorite
            val matchesSearch = state.searchQuery.isEmpty() ||
                preset.name.contains(state.searchQuery, ignoreCase = true) ||
                preset.prompt.contains(state.searchQuery, ignoreCase = true)
            val matchesTags = state.selectedTags.isEmpty() ||
                preset.tags.any { it in state.selectedTags }
            matchesFavorites && matchesSearch && matchesTags
        }
    }

    /**
     * Select and apply a preset. With [negative] the prompt goes to the negative prompt field instead of the positive
     * one (and marks [PromptPresetUiState.activeNegativePresetId], the negative field's own indicator). Also dismisses
     * the library side sheet if it was open.
     */
    fun onPresetSelected(presetId: String, negative: Boolean = false) {
        val preset = storage?.getPreset(presetId) ?: return
        _uiState.update { state ->
            state.copy(
                activePresetId = if (negative) state.activePresetId else presetId,
                activeNegativePresetId = if (negative) presetId else state.activeNegativePresetId,
                showLibrarySideSheet = false,
                searchQuery = "",
                selectedTags = emptySet()
            )
        }
        viewModelScope.launch {
            _events.emit(PromptPresetEvent.PresetApplied(preset.prompt, negative))
        }
    }

    /**
     * Applies the template [presetId] around [prompt] as the outermost (GH #64); nothing when it's applied already. The
     * plain saved prompt in use stays, as the words are still its. With [negative] the prompt is the negative one, and
     * the made prompt goes there.
     */
    fun onTemplateApplied(presetId: String, prompt: String, negative: Boolean = false) {
        val preset = storage?.getPreset(presetId) ?: return
        if (!PromptTemplates.isTemplate(preset.prompt)) return
        val current = _uiState.value.compositionOf(prompt)
        if (current?.applies(presetId) == true) return
        applyComposition((current ?: PromptComposition(prompt)).with(PromptBrick(presetId, preset.prompt)), replacing = current, negative = negative)
    }

    /** Takes the template [presetId] away from around [prompt], wherever it is: the user's words and the others stay.
     * With [negative] the prompt is the negative one, and the made prompt goes there. */
    fun onTemplateRemoved(presetId: String, prompt: String, negative: Boolean = false) {
        val current = _uiState.value.compositionOf(prompt) ?: return
        applyComposition(current.without(presetId), replacing = current, negative = negative)
    }

    private fun applyComposition(next: PromptComposition, replacing: PromptComposition?, negative: Boolean = false) {
        // In place of the one it changes: the screen's other prompts keep theirs
        remember(next, replacing)
        viewModelScope.launch {
            _events.emit(PromptPresetEvent.PresetApplied(next.text, negative))
        }
    }

    /**
     * The editor changed the composition of the prompt from [old] to [new], with the text either the same (a template
     * merged into the user's words, or that undone) or as the editor passes it on (the user's words edited).
     */
    fun onCompositionChanged(old: PromptComposition, new: PromptComposition) {
        remember(new, replacing = old)
    }

    /**
     * The template [presetId] now reads [text]: the prompts it's applied to take it, the user's words and the other
     * templates staying (owner, 8.12.2026). The compositions as they were stay too, behind the new ones, for a prompt
     * that isn't shown now (Image to image's other mode, another server).
     */
    private fun rewriteTemplate(presetId: String, text: String) {
        val compositions = _uiState.value.compositions
        // Only the composition in effect for its text (the most recent): an older one with the same text may still apply
        // a template the shown prompt has merged into its words
        val rewritten = compositions
            .filter { it.applies(presetId) && compositionOf(compositions, it.text) === it }
            .associate { composition ->
                composition.text to composition.copy(bricks = composition.bricks.map { if (it.presetId == presetId) it.copy(text = text) else it })
            }
        if (rewritten.isEmpty()) return
        // The new ones first, then those the edit doesn't touch, the old ones last: only those can make room
        val next = (rewritten.values + compositions.filterNot { it.applies(presetId) } + compositions.filter { it.applies(presetId) })
            .distinct()
            .take(PromptComposition.KEPT)
        _uiState.update { it.copy(compositions = next) }
        storage?.saveCompositions(currentScreenType, next)
        viewModelScope.launch {
            _events.emit(PromptPresetEvent.TemplateEdited(rewritten.mapValues { it.value.text }))
        }
    }

    private fun remember(composition: PromptComposition, replacing: PromptComposition? = null) {
        val compositions = remembered(_uiState.value.compositions, composition, replacing)
        _uiState.update { it.copy(compositions = compositions) }
        storage?.saveCompositions(currentScreenType, compositions)
    }

    /**
     * Request prompt reset to default: the positive one to the seasonal default, or, with [negative], the negative one
     * to the workflow's default. The actual reset is handled by the generation screen's ViewModel.
     */
    fun resetPrompt(negative: Boolean = false) {
        _uiState.update { state ->
            if (negative) state.copy(activeNegativePresetId = null) else state.copy(activePresetId = null)
        }
        viewModelScope.launch {
            _events.emit(PromptPresetEvent.ResetPrompt(negative))
        }
    }

    /**
     * Toggle favorite status of a preset.
     */
    fun onToggleFavorite(presetId: String) {
        val success = storage?.toggleFavorite(presetId) ?: return
        if (!success) {
            viewModelScope.launch {
                if (_uiState.value.showLibrarySideSheet) _libraryMessages.emit(R.string.prompt_preset_max_favorites) else _events.emit(PromptPresetEvent.MaxFavoritesReached)
            }
        }
        refreshPresets()
    }

    /**
     * Save a new preset or update an existing one.
     */
    fun onSavePreset(name: String, prompt: String, tags: List<String>) {
        val storage = storage ?: return
        val editing = _uiState.value.editingPreset

        if (editing != null) {
            // Update existing preset
            val updated = editing.copy(
                name = name,
                prompt = prompt,
                tags = tags
            )
            storage.updatePreset(updated)
            if (updated.prompt != editing.prompt && PromptTemplates.isTemplate(updated.prompt)) {
                rewriteTemplate(editing.id, updated.prompt)
            }
        } else {
            // Create new preset
            val preset = PromptPreset.create(
                screenType = currentScreenType,
                name = name,
                prompt = prompt,
                tags = tags
            )
            storage.addPreset(preset)
        }

        _uiState.update { it.copy(showSaveDialog = false, editingPreset = null, writingNew = false) }
        refreshPresets()

        notify(R.string.msg_prompt_preset_saved)
    }

    /**
     * Duplicate a preset with a "(n)" suffix where n is the next available number.
     */
    fun onDuplicatePreset(presetId: String) {
        val original = storage?.getPreset(presetId) ?: return
        val existingNames = _uiState.value.allPresets.map { it.name }.toSet()
        val duplicateName = generateUniqueName(original.name, existingNames)

        val duplicate = PromptPreset.create(
            screenType = original.screenType,
            name = duplicateName,
            prompt = original.prompt,
            tags = original.tags
        )
        storage?.addPreset(duplicate)
        refreshPresets()

        notify(R.string.msg_prompt_preset_duplicated)
    }

    /**
     * Generate a unique name by appending (n) where n is the next available number.
     * The original name is kept intact, e.g. "My Preset (2)" becomes "My Preset (2) (1)".
     */
    private fun generateUniqueName(originalName: String, existingNames: Set<String>): String {
        // Find all numbers already used with this exact base name
        val numberPattern = Regex("""^\Q$originalName\E \((\d+)\)$""")
        val usedNumbers = existingNames.mapNotNull { name ->
            numberPattern.matchEntire(name)?.groupValues?.get(1)?.toIntOrNull()
        }.toSet()

        // Find the next available number starting from 1
        var nextNumber = 1
        while (nextNumber in usedNumbers) {
            nextNumber++
        }

        return "$originalName ($nextNumber)"
    }

    /**
     * Delete a preset.
     */
    fun onDeletePreset(presetId: String) {
        storage?.deletePreset(presetId)
        _uiState.update { state ->
            state.copy(
                activePresetId = if (state.activePresetId == presetId) null else state.activePresetId,
                activeNegativePresetId = if (state.activeNegativePresetId == presetId) null else state.activeNegativePresetId
            )
        }
        refreshPresets()

        notify(R.string.msg_prompt_preset_deleted)
    }

    /**
     * Show the save dialog for creating a new preset.
     */
    fun showSaveDialog(currentPrompt: String) {
        _uiState.update { state ->
            state.copy(
                showSaveDialog = true,
                editingPreset = null,
                currentPromptForSave = currentPrompt,
                writingNew = false
            )
        }
    }

    /** Show the save dialog for a new prompt written from scratch, starting with [text] (a template's placeholder). */
    fun showNewDialog(text: String = "") {
        _uiState.update { state ->
            state.copy(
                showSaveDialog = true,
                editingPreset = null,
                currentPromptForSave = text,
                writingNew = true
            )
        }
    }

    /**
     * Show the edit dialog for an existing preset.
     */
    fun showEditDialog(presetId: String) {
        val preset = storage?.getPreset(presetId) ?: return
        _uiState.update { state ->
            state.copy(
                showSaveDialog = true,
                editingPreset = preset,
                currentPromptForSave = preset.prompt,
                writingNew = false
            )
        }
    }

    /**
     * Dismiss the save/edit dialog.
     */
    fun dismissSaveDialog() {
        _uiState.update { state ->
            state.copy(
                showSaveDialog = false,
                editingPreset = null,
                currentPromptForSave = "",
                writingNew = false
            )
        }
    }

    /**
     * Show the prompt library side sheet. [negative] opens it for the negative prompt: what its rows fill when tapped
     * and what templates wrap around.
     */
    fun showLibrary(negative: Boolean = false) {
        _uiState.update { it.copy(showLibrarySideSheet = true, libraryNegative = negative) }
    }

    /**
     * Dismiss the prompt library side sheet.
     */
    fun dismissLibrary() {
        _uiState.update { state ->
            state.copy(
                showLibrarySideSheet = false,
                libraryNegative = false,
                searchQuery = "",
                selectedTags = emptySet(),
                filterFavoritesOnly = false
            )
        }
    }

    /**
     * Clear the active preset indicator.
     * Called when user modifies the prompt manually; [negative] clears the negative field's.
     */
    fun clearActivePreset(negative: Boolean = false) {
        _uiState.update { state ->
            if (negative) state.copy(activeNegativePresetId = null) else state.copy(activePresetId = null)
        }
    }

    /**
     * Check if a name is already taken for the current screen type.
     */
    fun isNameTaken(name: String, excludeId: String? = null): Boolean {
        return storage?.isNameTaken(name, currentScreenType, excludeId) ?: false
    }
}
