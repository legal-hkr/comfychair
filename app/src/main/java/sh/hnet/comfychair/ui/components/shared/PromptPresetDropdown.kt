package sh.hnet.comfychair.ui.components.shared

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import sh.hnet.comfychair.R
import sh.hnet.comfychair.model.PromptPreset
import sh.hnet.comfychair.model.PromptTemplates

/**
 * The prompt library menu (Expressive grouped menu, like the workflow menu): the favorite prompts, which replace the
 * whole prompt, then the library and saving the current prompt, and apart, resetting the prompt. Templates aren't in it:
 * the editor applies them (GH #64). The button is filled while the prompt is a saved one or has templates applied.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PromptPresetDropdown(
    favorites: List<PromptPreset>,
    inUse: Boolean,
    currentPromptIsEmpty: Boolean,
    onPresetSelected: (String) -> Unit,
    onOpenLibrary: () -> Unit,
    onSaveCurrentPrompt: () -> Unit,
    onResetPrompt: () -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    val close = { expanded = false }
    val prompts = favorites.filterNot { PromptTemplates.isTemplate(it.prompt) }

    Box(modifier = modifier) {
        IconButton(onClick = { expanded = true }) {
            Icon(
                imageVector = if (inUse) ImageVector.vectorResource(R.drawable.ic_bookmark) else ImageVector.vectorResource(R.drawable.ic_bookmark_outlined),
                contentDescription = stringResource(R.string.button_prompt_presets),
                tint = if (inUse) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        val groupCount = if (prompts.isNotEmpty()) 3 else 2
        DropdownMenuPopup(expanded = expanded, onDismissRequest = close) {
            var group = 0
            if (prompts.isNotEmpty()) {
                // The favorites can be many: they scroll in what the actions below leave. The weight goes on a box around the
                // group, as the group puts its modifier on its inner column, where the menu's column can't see it
                Box(Modifier.weight(1f, fill = false)) {
                    DropdownMenuGroup(shapes = MenuDefaults.groupShape(group++, groupCount), modifier = Modifier.menuScroll()) {
                        MenuDefaults.DropdownMenuGroupLabel { Text(stringResource(R.string.prompt_library_filter_favorites)) }
                        prompts.forEachIndexed { index, preset ->
                            DropdownMenuItem(
                                text = { Text(preset.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                supportingText = { Text(preset.prompt, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                shape = MenuDefaults.itemShape(index, prompts.size).shape,
                                onClick = {
                                    close()
                                    onPresetSelected(preset.id)
                                },
                                modifier = Modifier.widthIn(max = 280.dp)
                            )
                        }
                    }
                }
                Spacer(Modifier.height(MenuDefaults.GroupSpacing))
            }
            DropdownMenuGroup(shapes = MenuDefaults.groupShape(group++, groupCount)) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.prompt_presets_open_library)) },
                    shape = MenuDefaults.itemShape(0, 2).shape,
                    leadingIcon = { Icon(ImageVector.vectorResource(R.drawable.ic_library_books), contentDescription = null) },
                    onClick = {
                        close()
                        onOpenLibrary()
                    }
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.prompt_presets_save_current)) },
                    shape = MenuDefaults.itemShape(1, 2).shape,
                    enabled = !currentPromptIsEmpty,
                    leadingIcon = { Icon(ImageVector.vectorResource(R.drawable.ic_bookmark_add), contentDescription = null) },
                    onClick = {
                        close()
                        onSaveCurrentPrompt()
                    }
                )
            }
            Spacer(Modifier.height(MenuDefaults.GroupSpacing))
            DropdownMenuGroup(shapes = MenuDefaults.groupShape(group, groupCount)) {
                val error = MaterialTheme.colorScheme.error
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.prompt_preset_reset_prompt), color = error) },
                    shape = MenuDefaults.itemShape(0, 1).shape,
                    leadingIcon = { Icon(ImageVector.vectorResource(R.drawable.ic_restart_alt), contentDescription = null, tint = error) },
                    onClick = {
                        close()
                        onResetPrompt()
                    }
                )
            }
        }
    }
}
