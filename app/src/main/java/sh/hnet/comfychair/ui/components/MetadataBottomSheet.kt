@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.comfychair.ui.components

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.Locale
import sh.hnet.comfychair.R
import sh.hnet.comfychair.model.PromptPreset
import sh.hnet.comfychair.storage.PromptPresetStorage
import sh.hnet.comfychair.ui.components.shared.NoOverscrollContainer
import sh.hnet.comfychair.ui.components.shared.TooltipIconButton
import sh.hnet.comfychair.ui.components.shared.segmentedItemShape
import sh.hnet.comfychair.util.GenerationMetadata
import sh.hnet.comfychair.util.PrivacyUtils

/**
 * Bottom sheet displaying generation metadata from ComfyUI.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MetadataBottomSheet(
    metadata: GenerationMetadata?,
    isLoading: Boolean,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberBottomSheetState(SheetValue.Hidden, enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded))

    // Storage for saving prompts to library
    val storage = remember { PromptPresetStorage(context) }

    // Dialog state for saving prompt to library
    var showSavePromptDialog by remember { mutableStateOf(false) }
    var promptToSave by remember { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) }
    ) {
        NoOverscrollContainer {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 32.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                // Title
                Text(
                    text = stringResource(R.string.title_generation_parameters),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(bottom = 16.dp)
                )

                when {
                    isLoading -> {
                        // Loading state
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(200.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                LoadingIndicator()
                                Spacer(modifier = Modifier.height(16.dp))
                                Text(
                                    text = stringResource(R.string.metadata_loading),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                    metadata == null -> {
                        // No metadata available
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(100.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = stringResource(R.string.metadata_not_available),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    else -> {
                        // Display metadata
                        // One segmented block: rows 2 dp apart
                        val items = remember(metadata) { buildMetadataItems(metadata, context) }
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            items.forEachIndexed { index, item ->
                                MetadataRow(
                                    label = item.label,
                                    value = item.shown,
                                    shape = segmentedItemShape(index, items.size),
                                    onCopy = { copyToClipboard(context, item.value) },
                                    onSave = if (item.isPositivePrompt) {
                                        {
                                            promptToSave = item.value
                                            showSavePromptDialog = true
                                        }
                                    } else null
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // Save prompt to library dialog
    if (showSavePromptDialog) {
        PromptPresetDialog(
            editingPreset = null,
            currentPrompt = promptToSave,
            existingTags = emptySet(),
            isNameTaken = { _, _ -> false },  // Not used in screen type selector mode
            onDismiss = { showSavePromptDialog = false },
            onSave = { _, _, _ -> },  // Not used in screen type selector mode
            showScreenTypeSelector = true,
            storage = storage,
            onSaveWithScreenType = { name, prompt, tags, screenType ->
                val preset = PromptPreset.create(screenType, name, prompt, tags)
                storage.addPreset(preset)
                showSavePromptDialog = false
                Toast.makeText(context, R.string.msg_prompt_preset_saved, Toast.LENGTH_SHORT).show()
            }
        )
    }
}

/**
 * A single row in the metadata sheet.
 *
 * @param label The label to display
 * @param value The value to display
 * @param shape Its place in the segmented block
 * @param onCopy Called when the copy button is tapped
 * @param onSave Optional callback for save action; when provided, a save button is shown
 */
@Composable
private fun MetadataRow(
    label: String,
    value: String,
    shape: Shape,
    onCopy: () -> Unit,
    onSave: (() -> Unit)? = null
) {
    Surface(shape = shape, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = value,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 5,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (onSave != null) {
                TooltipIconButton(Icons.Outlined.BookmarkAdd, stringResource(R.string.metadata_save_prompt), onSave)
            }
            TooltipIconButton(
                Icons.Outlined.ContentCopy,
                stringResource(R.string.content_description_copy_value, label),
                onCopy
            )
        }
    }
}

/**
 * Data class for metadata item display.
 */
private data class MetadataItem(
    val label: String,
    /** What Copy and Save take */
    val value: String,
    /** What the row shows, when it differs from [value] */
    val shown: String = value,
    val isPositivePrompt: Boolean = false
)

/**
 * Build list of metadata items to display.
 */
private fun buildMetadataItems(metadata: GenerationMetadata, context: Context): List<MetadataItem> {
    val items = mutableListOf<MetadataItem>()

    metadata.positivePrompt?.let {
        items.add(MetadataItem(
            label = context.getString(R.string.metadata_positive_prompt),
            value = it,
            isPositivePrompt = true
        ))
    }

    metadata.negativePrompt?.let {
        items.add(MetadataItem(context.getString(R.string.metadata_negative_prompt), it))
    }

    metadata.models.forEach { model ->
        items.add(MetadataItem(context.getString(R.string.metadata_model), model))
    }

    metadata.unets.forEach { unet ->
        items.add(MetadataItem(context.getString(R.string.metadata_unet), unet))
    }

    metadata.loras.forEach { lora ->
        val loraValue = "${lora.name} (${String.format(Locale.getDefault(), "%.2f", lora.strength)})"
        items.add(MetadataItem(context.getString(R.string.metadata_lora), loraValue))
    }

    metadata.seed?.let {
        items.add(MetadataItem(context.getString(R.string.metadata_seed), it.toString()))
    }

    metadata.steps?.let {
        items.add(MetadataItem(context.getString(R.string.metadata_steps), it.toString()))
    }

    metadata.cfg?.let {
        items.add(MetadataItem(context.getString(R.string.metadata_cfg), String.format(Locale.getDefault(), "%.1f", it)))
    }

    metadata.sampler?.let {
        items.add(MetadataItem(context.getString(R.string.metadata_sampler), it))
    }

    metadata.scheduler?.let {
        items.add(MetadataItem(context.getString(R.string.metadata_scheduler), it))
    }

    if (metadata.width != null && metadata.height != null) {
        // The size generated at, as the options take it (copied as before); the file's own after it when an upscaler
        // made it larger
        val fileSize = if (metadata.fileWidth != null && metadata.fileHeight != null &&
            (metadata.fileWidth != metadata.width || metadata.fileHeight != metadata.height)
        ) " (${metadata.fileWidth}×${metadata.fileHeight})" else ""
        items.add(MetadataItem(
            context.getString(R.string.metadata_size),
            value = "${metadata.width} x ${metadata.height}",
            shown = "${metadata.width}×${metadata.height}$fileSize"
        ))
    }

    metadata.vaes.forEach { vae ->
        items.add(MetadataItem(context.getString(R.string.metadata_vae), vae))
    }

    return items
}

/**
 * Copy text to clipboard and show toast.
 */
private fun copyToClipboard(context: Context, text: String) {
    PrivacyUtils.copySensitiveText(context, "metadata", text)
    Toast.makeText(context, R.string.msg_copied_to_clipboard, Toast.LENGTH_SHORT).show()
}
