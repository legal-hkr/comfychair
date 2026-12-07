package sh.hnet.comfychair.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import sh.hnet.comfychair.R
import sh.hnet.comfychair.model.PromptPreset
import sh.hnet.comfychair.model.PromptTemplates
import sh.hnet.comfychair.model.ScreenType
import sh.hnet.comfychair.model.displayName
import sh.hnet.comfychair.storage.PromptPresetStorage
import sh.hnet.comfychair.ui.components.dialogs.DialogDropdownField
import sh.hnet.comfychair.ui.components.dialogs.DialogTextField
import sh.hnet.comfychair.ui.components.dialogs.FullScreenFormDialog

/**
 * Dialog for saving or editing a prompt preset.
 *
 * @param editingPreset The preset being edited, or null for creating a new preset
 * @param currentPrompt The current prompt text to pre-fill when creating a new preset
 * @param writingNew Whether it was opened for a new prompt written from scratch ([currentPrompt] empty or a template's placeholder), not to save the current one
 * @param existingTags Tags from other presets to show as suggestions
 * @param isNameTaken Function to check if a name is already taken (used when showScreenTypeSelector = false)
 * @param onDismiss Called when the dialog should be dismissed
 * @param onSave Called with name, prompt, and tags when save is confirmed (used when showScreenTypeSelector = false)
 * @param showScreenTypeSelector When true, shows a dropdown to select the target screen type
 * @param storage Required when showScreenTypeSelector = true, used for internal name validation
 * @param onSaveWithScreenType Called when showScreenTypeSelector = true, includes the selected screen type
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun PromptPresetDialog(
    editingPreset: PromptPreset?,
    currentPrompt: String,
    writingNew: Boolean = false,
    existingTags: Set<String>,
    isNameTaken: (String, String?) -> Boolean,
    onDismiss: () -> Unit,
    onSave: (name: String, prompt: String, tags: List<String>) -> Unit,
    showScreenTypeSelector: Boolean = false,
    storage: PromptPresetStorage? = null,
    onSaveWithScreenType: ((name: String, prompt: String, tags: List<String>, ScreenType) -> Unit)? = null
) {
    val isEditMode = editingPreset != null

    // Form state
    var name by remember { mutableStateOf(editingPreset?.name ?: "") }
    // On its own state: the selection can become the template's placeholder. Remembered as the form's other fields
    val promptState = remember { TextFieldState(editingPreset?.prompt ?: currentPrompt) }
    val prompt = promptState.text.toString()
    val placeholders = PromptTemplates.count(prompt)
    var tags by remember { mutableStateOf(editingPreset?.tags ?: emptyList()) }
    var tagInput by remember { mutableStateOf("") }

    // Screen type selector state (only used when showScreenTypeSelector = true)
    var selectedScreenType by remember { mutableStateOf(ScreenType.TEXT_TO_IMAGE) }

    // When showing screen type selector, derive tags from storage based on selected type
    val effectiveExistingTags = if (showScreenTypeSelector && storage != null) {
        remember(selectedScreenType) {
            storage.getTagsForScreen(selectedScreenType)
        }
    } else {
        existingTags
    }

    // Error state
    var nameError by remember { mutableStateOf<String?>(null) }

    // Focus
    val nameFocusRequester = remember { FocusRequester() }

    // String resources for validation
    val errorRequired = stringResource(R.string.error_required)
    val errorNameTaken = stringResource(R.string.error_prompt_preset_name_taken)
    // The placeholder stands out as a token: shown only, the text stays plain
    val tokenStyle = SpanStyle(background = MaterialTheme.colorScheme.secondaryContainer, color = MaterialTheme.colorScheme.onSecondaryContainer)
    val placeholderHighlight = remember(tokenStyle) { PlaceholderHighlight(tokenStyle) }

    fun validate(): Boolean {
        nameError = null
        val trimmedName = name.trim()
        if (trimmedName.isEmpty()) {
            nameError = errorRequired
            return false
        }
        // Use storage for validation when screen type selector is shown,
        // otherwise use the passed isNameTaken function
        val nameTaken = if (showScreenTypeSelector && storage != null) {
            storage.isNameTaken(trimmedName, selectedScreenType, editingPreset?.id)
        } else {
            isNameTaken(trimmedName, editingPreset?.id)
        }
        if (nameTaken) {
            nameError = errorNameTaken
            return false
        }
        return true
    }

    fun addTag(tag: String) {
        val trimmed = tag.trim().lowercase()
        if (trimmed.isNotEmpty() && trimmed !in tags.map { it.lowercase() }) {
            tags = tags + trimmed
        }
        tagInput = ""
    }

    LaunchedEffect(Unit) {
        nameFocusRequester.requestFocus()
    }

    // What was there when the form opened, to ask before throwing edits away
    val initial = remember { Triple(name, prompt, tags) }
    val hasChanges = Triple(name, prompt, tags) != initial || tagInput.isNotBlank()

    // Full screen: the prompt is long text and the keyboard takes half the screen
    FullScreenFormDialog(
        title = stringResource(
            when {
                isEditMode -> R.string.title_prompt_preset_edit
                writingNew -> R.string.title_new_prompt
                else -> R.string.title_prompt_preset_save
            }
        ),
        confirmLabel = stringResource(R.string.button_save),
        hasChanges = hasChanges,
        // A template takes the prompt in one place, and has something around it (alone, the placeholder would give the prompt back)
        confirmEnabled = prompt.isNotBlank() && placeholders <= 1 && prompt.trim() != PromptTemplates.PLACEHOLDER,
        onDismiss = onDismiss,
        onConfirm = {
            // A tag still being typed counts
            if (tagInput.isNotBlank()) addTag(tagInput)
            if (validate()) {
                if (showScreenTypeSelector && onSaveWithScreenType != null) {
                    onSaveWithScreenType(name.trim(), prompt.trim(), tags, selectedScreenType)
                } else {
                    onSave(name.trim(), prompt.trim(), tags)
                }
            }
        }
    ) {
        // Which screen's library (only when saving from outside a screen, e.g. a result's details)
        if (showScreenTypeSelector) {
            DialogDropdownField(
                label = stringResource(R.string.label_prompt_preset_screen_type),
                options = ScreenType.entries.map { it to it.displayName() },
                selected = selectedScreenType,
                onSelect = { selectedScreenType = it }
            )
        }

        DialogTextField(
            value = name,
            onValueChange = {
                name = it
                nameError = null
            },
            label = stringResource(R.string.label_prompt_preset_name),
            error = nameError,
            modifier = Modifier.focusRequester(nameFocusRequester)
        )

        // A template (GH #64): {prompt} once, where the prompt being written goes
        Column {
            DialogTextField(
                state = promptState,
                label = stringResource(R.string.hint_prompt),
                error = if (placeholders > 1) stringResource(R.string.error_prompt_placeholder_once) else null,
                supporting = stringResource(R.string.hint_prompt_template),
                outputTransformation = placeholderHighlight
            )
            AssistChip(
                onClick = {
                    promptState.edit {
                        val start = selection.min
                        replace(start, selection.max, PromptTemplates.PLACEHOLDER)
                        selection = TextRange(start + PromptTemplates.PLACEHOLDER.length)
                    }
                },
                // Over a selection it takes its place, otherwise it goes in at the cursor
                label = { Text(stringResource(if (promptState.selection.collapsed) R.string.button_insert_placeholder else R.string.button_selection_to_placeholder)) },
                leadingIcon = { Icon(ImageVector.vectorResource(R.drawable.ic_data_object), contentDescription = null, modifier = Modifier.size(AssistChipDefaults.IconSize)) },
                enabled = placeholders == 0,
                modifier = Modifier.padding(top = 4.dp)
            )
        }

        // Tags: typed, a comma or Enter turns them into chips; existing tags suggested below
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = tagInput,
                onValueChange = { newValue ->
                    if (newValue.endsWith(",") || newValue.endsWith("\n")) addTag(newValue.dropLast(1)) else tagInput = newValue
                },
                label = { Text(stringResource(R.string.label_prompt_preset_tags)) },
                placeholder = { Text(stringResource(R.string.hint_prompt_preset_add_tag)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (tagInput.isNotBlank()) addTag(tagInput) }),
                modifier = Modifier.fillMaxWidth()
            )
            if (tags.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    tags.forEach { tag ->
                        InputChip(
                            selected = false,
                            onClick = { tags = tags - tag },
                            label = { Text(tag) },
                            trailingIcon = {
                                Icon(
                                    ImageVector.vectorResource(R.drawable.ic_close),
                                    contentDescription = stringResource(R.string.prompt_preset_remove_tag),
                                    modifier = Modifier.size(InputChipDefaults.IconSize)
                                )
                            }
                        )
                    }
                }
            }
            val suggestedTags = effectiveExistingTags - tags.map { it.lowercase() }.toSet()
            if (suggestedTags.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.prompt_preset_suggested_tags),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    suggestedTags.take(10).forEach { tag ->
                        SuggestionChip(onClick = { tags = tags + tag }, label = { Text(tag) })
                    }
                }
            }
        }
    }
}

/** Marks every placeholder of a template ([PromptTemplates.PLACEHOLDER]) with [style]. */
private class PlaceholderHighlight(private val style: SpanStyle) : OutputTransformation {
    override fun TextFieldBuffer.transformOutput() {
        val text = asCharSequence()
        var at = text.indexOf(PromptTemplates.PLACEHOLDER)
        while (at >= 0) {
            addStyle(style, at, at + PromptTemplates.PLACEHOLDER.length)
            at = text.indexOf(PromptTemplates.PLACEHOLDER, at + PromptTemplates.PLACEHOLDER.length)
        }
    }
}
