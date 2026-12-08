package sh.hnet.comfychair.viewmodel

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.net.Uri
import androidx.core.graphics.scale
import androidx.lifecycle.viewModelScope
import java.io.ByteArrayOutputStream
import java.util.Collections
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import sh.hnet.comfychair.ComfyUIClient
import sh.hnet.comfychair.R
import sh.hnet.comfychair.WorkflowManager
import sh.hnet.comfychair.WorkflowType
import sh.hnet.comfychair.cache.MediaStateHolder
import sh.hnet.comfychair.connection.ConnectionFailure
import sh.hnet.comfychair.connection.ConnectionManager
import sh.hnet.comfychair.ui.components.config.CommonGenerationState
import sh.hnet.comfychair.util.DebugLogger
import sh.hnet.comfychair.util.GenerationOutput
import sh.hnet.comfychair.util.GenerationOutputs
import sh.hnet.comfychair.util.Obfuscator
import sh.hnet.comfychair.util.SeasonalPrompts
import sh.hnet.comfychair.util.ServerInputs
import sh.hnet.comfychair.viewmodel.base.BaseGenerationViewModel
import sh.hnet.comfychair.viewmodel.base.GenerationParams
import sh.hnet.comfychair.workflow.ReferenceImages

/**
 * Data class representing a path drawn on the mask canvas
 *
 * @param filled An area, not a stroke: the whole image an inverted mask starts from (a stroke of it would be a thin
 *   frame, and the inverted mask came out empty)
 */
data class MaskPathData(
    val path: Path,
    val isEraser: Boolean,
    val brushSize: Float,
    val filled: Boolean = false
) {
    /** The paint's style for this path. */
    val style: Paint.Style get() = if (filled) Paint.Style.FILL else Paint.Style.STROKE
}

/**
 * UI state for the view mode toggle
 */
enum class ImageToImageViewMode {
    SOURCE,
    PREVIEW
}

/**
 * UI state for the Image-to-Image mode (Inpainting vs Editing)
 */
enum class ImageToImageMode {
    INPAINTING,  // Existing: requires mask
    EDITING      // New: no mask, optional reference images
}

/**
 * Fallback values of the Editing mode; a workflow's saved values and template defaults come first.
 */
private val editingDefaults = GenerationParams(megapixels = "2.0", steps = "4", cfg = "1.0", scheduler = "simple")

/**
 * UI state for the Image-to-image screen.
 *
 * Each mode has its own workflow and generation parameters ([inpaintingParams], [editingParams]); the
 * positive prompt is shared. The state exposes the current mode's params directly through delegation, so
 * `state.steps` etc. always read the mode on screen. Field visibility is controlled by the workflow's
 * placeholders (`capabilities`).
 */
data class ImageToImageUiState(
    val mode: ImageToImageMode = ImageToImageMode.EDITING,
    val inpaintingParams: GenerationParams = GenerationParams(),
    val editingParams: GenerationParams = editingDefaults,

    // View state
    val viewMode: ImageToImageViewMode = ImageToImageViewMode.SOURCE,
    val sourceImage: Bitmap? = null,
    // The server's input files the source and the references are, while they are (spec §21: used by name)
    val sourceServer: ServerSource? = null,
    val previewImage: Bitmap? = null,
    val maskPaths: List<MaskPathData> = emptyList(),
    val brushSize: Float = 50f,
    val isEraserMode: Boolean = false,

    // All result files of the last job, in server order (the first image is the one shown)
    val generationOutputs: List<GenerationOutput> = emptyList(),
    // Result shown in the preview (index into generationOutputs)
    val currentResultIndex: Int = 0,

    // Preview image file info (for metadata extraction)
    val previewImageFilename: String? = null,
    val previewImageSubfolder: String? = null,
    val previewImageType: String? = null,

    // Workflows offered in each mode
    val availableWorkflows: List<WorkflowItem> = emptyList(),
    val editingWorkflows: List<WorkflowItem> = emptyList(),

    // Reference images (Editing mode), in the order they fill the workflow's slots
    val references: List<ReferenceImage> = emptyList(),

    val isUploading: Boolean = false,
    val isFetching: Boolean = false
) : CommonGenerationState by (if (mode == ImageToImageMode.EDITING) editingParams else inpaintingParams) {

    /** Workflows offered in the current mode. */
    val currentModeWorkflows: List<WorkflowItem>
        get() = if (mode == ImageToImageMode.EDITING) editingWorkflows else availableWorkflows

    /**
     * The references the workflow takes: as many as it has slots, in Editing mode. The others are kept and come back
     * with a workflow taking more.
     */
    val usedReferences: List<ReferenceImage>
        get() = if (mode == ImageToImageMode.EDITING) references.take(capabilities.referenceSlots.size) else emptyList()

    /** Whether another reference fits the workflow's slots. */
    val canAddReference: Boolean
        get() = mode == ImageToImageMode.EDITING && references.size < capabilities.referenceSlots.size
}

/**
 * A reference image, and the server's input file it is while it comes from there (spec §21: used by name). Made off
 * the main thread: it scales its thumbnail.
 */
class ReferenceImage(val bitmap: Bitmap, val server: ServerSource? = null) {
    /** A small copy for the strip, so that the thumbnails don't each put a whole image on the GPU. */
    val thumbnail: Bitmap = run {
        val scale = REFERENCE_THUMBNAIL_PX.toFloat() / maxOf(bitmap.width, bitmap.height)
        if (scale >= 1f) bitmap
        else bitmap.scale((bitmap.width * scale).toInt().coerceAtLeast(1), (bitmap.height * scale).toInt().coerceAtLeast(1))
    }
}

// The longer side of a reference's thumbnail: the strip's 44 dp at up to 4x density
private const val REFERENCE_THUMBNAIL_PX = 176

/**
 * ViewModel for the Image-to-image screen
 */
class ImageToImageViewModel : BaseGenerationViewModel<ImageToImageUiState>() {

    override val initialState = ImageToImageUiState()

    override fun ImageToImageUiState.params() =
        if (mode == ImageToImageMode.EDITING) editingParams else inpaintingParams

    // Each mode has its own prompt: inpainting describes the result, editing gives an instruction
    override fun ImageToImageUiState.withParams(params: GenerationParams) =
        if (mode == ImageToImageMode.EDITING) copy(editingParams = params) else copy(inpaintingParams = params)

    override fun ImageToImageUiState.mapAllParams(transform: (GenerationParams) -> GenerationParams) =
        copy(inpaintingParams = transform(inpaintingParams), editingParams = transform(editingParams))

    override val fallbackParams: GenerationParams
        get() = if (_uiState.value.mode == ImageToImageMode.EDITING) editingDefaults else GenerationParams()

    // Constants
    companion object {
        private const val TAG = "ImageToImage"
        const val OWNER_ID = "IMAGE_TO_IMAGE"
        private const val PREFS_NAME = "ImageToImageFragmentPrefs"

        // Global preferences (camelCase keys for BackupManager compatibility)
        private const val PREF_POSITIVE_PROMPT = "positivePrompt"  // Inpainting (shared by both modes until 0.9.0)
        private const val PREF_EDITING_POSITIVE_PROMPT = "editingPositivePrompt"
        private const val PREF_SELECTED_WORKFLOW_ID = "selectedWorkflowId"
        private const val PREF_MODE = "mode"
        private const val PREF_SELECTED_EDITING_WORKFLOW_ID = "selectedEditingWorkflowId"

        private const val FEATHER_RADIUS = 8
    }

    init {
        // Keep the result list for process death (disk-first mode only, see MediaStateHolder)
        viewModelScope.launch {
            _uiState
                .map { it.generationOutputs to it.currentResultIndex }
                .distinctUntilChanged()
                .drop(1)
                .collect { (outputs, index) ->
                    MediaStateHolder.saveGenerationOutputs(applicationContext, OWNER_ID, outputs, index)
                }
        }
        // Observe workflow changes to refresh list when workflows are added/updated/deleted
        viewModelScope.launch {
            WorkflowManager.workflowsVersion.collect {
                loadWorkflows()
            }
        }
    }

    override fun onInitialize() {
        DebugLogger.i(TAG, "Initializing")

        loadWorkflows()
        restorePreferences()
        loadSavedImages()
    }

    private fun loadWorkflows() {
        // Load inpainting workflows (ITI_INPAINTING)
        val inpaintingWorkflows = WorkflowManager.getEnabledWorkflowsByType(WorkflowType.ITI_INPAINTING)
            .map { WorkflowItem(id = it.id, name = it.name) }
            .sortedBy { it.displayName }
        // Load editing workflows (ITI_EDITING)
        val editingWorkflows = WorkflowManager.getEnabledWorkflowsByType(WorkflowType.ITI_EDITING)
            .map { WorkflowItem(id = it.id, name = it.name) }
            .sortedBy { it.displayName }

        val state = _uiState.value
        val inpaintingItem = inpaintingWorkflows.find { it.name == state.inpaintingParams.selectedWorkflow }
            ?: inpaintingWorkflows.firstOrNull()
        val editingItem = editingWorkflows.find { it.name == state.editingParams.selectedWorkflow }
            ?: editingWorkflows.firstOrNull()

        _uiState.update { it.copy(availableWorkflows = inpaintingWorkflows, editingWorkflows = editingWorkflows) }

        // Reload workflow values to refresh capability flags from WorkflowDefaults
        // This is important after backup restore when workflowsVersion triggers this function
        loadModeWorkflows(inpaintingItem, editingItem)
    }

    /** Load each mode's workflow values (or clear the selection when the mode has no workflow). */
    private fun loadModeWorkflows(inpaintingItem: WorkflowItem?, editingItem: WorkflowItem?) {
        _uiState.update { state ->
            state.copy(
                inpaintingParams = inpaintingItem
                    ?.let { paramsForWorkflow(state.inpaintingParams, it.id, it.name, GenerationParams()) }
                    ?: state.inpaintingParams.copy(selectedWorkflow = "", selectedWorkflowId = ""),
                editingParams = editingItem
                    ?.let { paramsForWorkflow(state.editingParams, it.id, it.name, editingDefaults) }
                    ?: state.editingParams.copy(selectedWorkflow = "", selectedWorkflowId = "")
            )
        }
    }

    private fun restorePreferences() {
        val context = applicationContext ?: return
        val serverId = ConnectionManager.currentServerId ?: return
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        // Load global preferences with serverId prefix
        val savedPrompt = prefs.getString("${serverId}_$PREF_POSITIVE_PROMPT", null)
        val positivePrompt = savedPrompt ?: SeasonalPrompts.getImageToImagePrompt()
        // Editing's own prompt; before it had one, the shared prompt counts when the user wrote it (not a default)
        val editingPrompt = prefs.getString("${serverId}_$PREF_EDITING_POSITIVE_PROMPT", null)
            ?: savedPrompt?.takeUnless { SeasonalPrompts.isImageToImageDefault(it) }
            ?: SeasonalPrompts.getImageEditPrompt()
        val savedWorkflowId = prefs.getString("${serverId}_$PREF_SELECTED_WORKFLOW_ID", null)
        val savedMode = prefs.getString("${serverId}_$PREF_MODE", ImageToImageMode.EDITING.name)
        val savedEditingWorkflowId = prefs.getString("${serverId}_$PREF_SELECTED_EDITING_WORKFLOW_ID", null)

        // Restore mode
        val mode = try {
            ImageToImageMode.valueOf(savedMode ?: ImageToImageMode.EDITING.name)
        } catch (e: Exception) {
            ImageToImageMode.EDITING
        }

        // Mode and each mode's prompt first
        _uiState.update {
            it.copy(
                mode = mode,
                inpaintingParams = it.inpaintingParams.copy(positivePrompt = positivePrompt),
                editingParams = it.editingParams.copy(positivePrompt = editingPrompt)
            )
        }

        // Saved workflow of each mode, else the current selection (set by loadWorkflows), else the first one
        val state = _uiState.value
        val inpaintingItem = state.availableWorkflows.find { it.id == savedWorkflowId }
            ?: state.availableWorkflows.find { it.name == state.inpaintingParams.selectedWorkflow }
            ?: state.availableWorkflows.firstOrNull()
        val editingItem = state.editingWorkflows.find { it.id == savedEditingWorkflowId }
            ?: state.editingWorkflows.find { it.name == state.editingParams.selectedWorkflow }
            ?: state.editingWorkflows.firstOrNull()

        loadModeWorkflows(inpaintingItem, editingItem)
    }

    override fun saveConfiguration() {
        val context = applicationContext ?: return
        val serverId = ConnectionManager.currentServerId ?: return
        val state = _uiState.value
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        // Save global preferences with serverId prefix
        prefs.edit()
            .putString("${serverId}_$PREF_POSITIVE_PROMPT", state.inpaintingParams.positivePrompt)
            .putString("${serverId}_$PREF_EDITING_POSITIVE_PROMPT", state.editingParams.positivePrompt)
            .putString("${serverId}_$PREF_MODE", state.mode.name)
            .putString("${serverId}_$PREF_SELECTED_WORKFLOW_ID", state.inpaintingParams.selectedWorkflowId)
            .putString("${serverId}_$PREF_SELECTED_EDITING_WORKFLOW_ID", state.editingParams.selectedWorkflowId)
            .apply()

        // Per-workflow values of both modes' workflows
        saveWorkflowValues(state.inpaintingParams)
        saveWorkflowValues(state.editingParams)
    }

    private fun loadSavedImages() {
        // Results strip of the last job (disk-first mode only)
        if (_uiState.value.generationOutputs.isEmpty()) {
            MediaStateHolder.loadGenerationOutputs(applicationContext, OWNER_ID)?.let { (outputs, index) ->
                _uiState.update { it.copy(generationOutputs = outputs, currentResultIndex = index) }
            }
        }
        // Restore from cache (memory in memory-first mode, disk in disk-first mode)
        val sourceImage = MediaStateHolder.getBitmap(MediaStateHolder.MediaKey.ItiSource, applicationContext)
        val previewImage = MediaStateHolder.getBitmap(MediaStateHolder.MediaKey.ItiPreview, applicationContext)
        // The references, stored by their place in the list without gaps: up to 16 files read and scaled, so not here
        viewModelScope.launch(Dispatchers.IO) {
            referencesLock.withLock {
                // References shown already (one added meanwhile) win
                if (_uiState.value.references.isNotEmpty()) return@withLock
                val context = applicationContext
                val stored = (1..ReferenceImages.MAX_SLOTS).map {
                    MediaStateHolder.getBitmap(MediaStateHolder.MediaKey.IteReference(it), applicationContext)
                }
                val references = stored.filterNotNull().map { ReferenceImage(it) }
                // A gap (an earlier version's second slot alone, a file that couldn't be read) closes up, so a place
                // left behind can't come back later as a reference nobody added
                if (context != null && stored.indexOfLast { it != null } >= references.size) {
                    references.forEachIndexed { i, reference ->
                        if (stored[i] !== reference.bitmap) {
                            MediaStateHolder.putBitmap(MediaStateHolder.MediaKey.IteReference(i + 1), reference.bitmap, context)
                        }
                    }
                    dropReferencePlaces(context, from = references.size)
                }
                _uiState.update { it.copy(references = it.references.ifEmpty { references }) }
            }
        }

        // Fill in only what isn't shown yet: an image chosen or generated meanwhile wins
        _uiState.update {
            it.copy(
                sourceImage = it.sourceImage ?: sourceImage,
                previewImage = it.previewImage ?: previewImage
            )
        }
    }

    override fun onStoredMediaAvailable() = loadSavedImages()

    override fun onReloadSavedState() {
        _uiState.update { it.copy(inpaintingParams = GenerationParams(), editingParams = editingDefaults) }
        loadWorkflows()
        restorePreferences()
    }

    override fun onClearShownMedia() {
        _uiState.update {
            it.copy(
                sourceImage = null,
                maskPaths = emptyList(),
                previewImage = null,
                references = emptyList(),
                generationOutputs = emptyList(),
                currentResultIndex = 0
            )
        }
    }


    // View mode
    fun onViewModeChange(mode: ImageToImageViewMode) {
        _uiState.value = _uiState.value.copy(viewMode = mode)
    }

    // Image-to-Image mode (Inpainting vs Editing)
    fun onModeChange(mode: ImageToImageMode) {
        // Each mode keeps its own workflow and values, so switching only changes which ones are shown
        _uiState.update { it.copy(mode = mode) }
        saveConfiguration()
    }

    // Reference images (Editing mode). Each is stored by its place in the list (MediaKey.IteReference), so a change
    // of the list rewrites the places that hold another image now and drops the ones past its end.

    /** Add a reference from the device after the others. */
    fun onAddReference(context: Context, uri: Uri) = setReference(null, context) { SourceUploads.decodeImage(context, uri) }

    /** Replace the reference at [index] with one from the device. */
    fun onReplaceReference(index: Int, context: Context, uri: Uri) =
        setReference(index, context) { SourceUploads.decodeImage(context, uri) }

    /** A reference from the server's input folder, added ([index] null) or in place of one: used by name (spec §21). */
    fun onServerReference(index: Int?, context: Context, name: String) =
        setReference(index, context, name) { SourceUploads.serverImage(name) }

    private fun setReference(index: Int?, context: Context, serverName: String? = null, load: suspend () -> Bitmap?) {
        viewModelScope.launch(Dispatchers.IO) {
            val bitmap = load() ?: run {
                _events.emit(GenerationScreenEvent.ShowToast(R.string.error_save_image))
                return@launch
            }
            val reference = ReferenceImage(bitmap, serverName?.let { ServerSource(it, bitmap) })
            updateReferences(context) { list ->
                when {
                    index == null -> list + reference
                    index in list.indices -> list.toMutableList().also { it[index] = reference }
                    else -> list
                }
            }
        }
    }

    fun onRemoveReference(index: Int) {
        val context = applicationContext ?: return
        // Device storage mode writes the places that changed
        viewModelScope.launch(Dispatchers.IO) {
            updateReferences(context) { list -> list.filterIndexed { i, _ -> i != index } }
        }
    }

    /** Move the reference at [index] one place earlier ([by] -1) or later (1). */
    fun onMoveReference(index: Int, by: Int) {
        val context = applicationContext ?: return
        viewModelScope.launch(Dispatchers.IO) {
            updateReferences(context) { list ->
                val target = index + by
                if (index !in list.indices || target !in list.indices) list
                else list.toMutableList().also { Collections.swap(it, index, target) }
            }
        }
    }

    /** Put a generated image after the references, while the workflow takes another. */
    fun useAsReference(bitmap: Bitmap) {
        val context = applicationContext ?: return
        if (!_uiState.value.canAddReference) return
        viewModelScope.launch(Dispatchers.IO) {
            updateReferences(context) { list -> list + ReferenceImage(bitmap) }
        }
    }

    // One change of the list at a time, its places written before the next: the stored order stays the shown one
    private suspend fun updateReferences(context: Context, change: (List<ReferenceImage>) -> List<ReferenceImage>) =
        referencesLock.withLock {
            var before = emptyList<ReferenceImage>()
            var after = emptyList<ReferenceImage>()
            _uiState.update {
                before = it.references
                after = change(it.references).take(ReferenceImages.MAX_SLOTS)
                it.copy(references = after)
            }
            after.forEachIndexed { i, reference ->
                if (before.getOrNull(i)?.bitmap !== reference.bitmap) {
                    MediaStateHolder.putBitmap(MediaStateHolder.MediaKey.IteReference(i + 1), reference.bitmap, context)
                }
            }
            for (i in after.size until before.size) {
                MediaStateHolder.evictAndDeleteFromDisk(context, MediaStateHolder.MediaKey.IteReference(i + 1))
            }
        }

    private val referencesLock = Mutex()

    /** Stored references from place [from] (0-based) on, read or not, let go: past the end of the list. */
    private suspend fun dropReferencePlaces(context: Context, from: Int) {
        for (i in from until ReferenceImages.MAX_SLOTS) {
            MediaStateHolder.evictAndDeleteFromDisk(context, MediaStateHolder.MediaKey.IteReference(i + 1))
        }
    }

    /**
     * Use a generated image as the source image (clearing the mask) and switch to the Source tab.
     *
     * May run before the screen was first opened, i.e. before [initialize]: the context is then
     * passed in so the image is stored where [loadSavedImages] will read it, otherwise the
     * initialization would bring back the previous source.
     */
    fun useAsSource(context: Context, bitmap: Bitmap) {
        val appContext = applicationContext ?: context.applicationContext
        MediaStateHolder.putBitmap(MediaStateHolder.MediaKey.ItiSource, bitmap, appContext)
        _uiState.update {
            it.copy(sourceImage = bitmap, maskPaths = emptyList(), viewMode = ImageToImageViewMode.SOURCE)
        }
    }

    /** Remove the source image and its mask (also from the device in device storage mode). */
    fun clearSourceImage() {
        val context = applicationContext ?: return
        _uiState.update { it.copy(sourceImage = null, maskPaths = emptyList()) }
        viewModelScope.launch { MediaStateHolder.evictAndDeleteFromDisk(context, MediaStateHolder.MediaKey.ItiSource) }
    }

    // Source image
    fun onSourceImageChange(context: Context, uri: Uri) = setSource(context) { SourceUploads.decodeImage(context, uri) }

    /** The source from the server's input folder: shown as any, used by name when generating (spec §21). */
    fun onServerSourceImage(context: Context, name: String) = setSource(context, name) { SourceUploads.serverImage(name) }

    private fun setSource(context: Context, serverName: String? = null, load: suspend () -> Bitmap?) {
        viewModelScope.launch(Dispatchers.IO) {
            val bitmap = load() ?: run {
                _events.emit(GenerationScreenEvent.ShowToast(R.string.error_save_image))
                return@launch
            }
            // Store in cache (memory or disk based on mode)
            MediaStateHolder.putBitmap(MediaStateHolder.MediaKey.ItiSource, bitmap, context)
            _uiState.update {
                // A new image clears the mask
                it.copy(sourceImage = bitmap, sourceServer = serverName?.let { name -> ServerSource(name, bitmap) }, maskPaths = emptyList())
            }
        }
    }

    // Mask operations
    fun addMaskPath(path: Path, isEraser: Boolean, brushSize: Float) {
        val pathData = MaskPathData(path, isEraser, brushSize)
        _uiState.value = _uiState.value.copy(
            maskPaths = _uiState.value.maskPaths + pathData
        )
    }

    fun onBrushSizeChange(size: Float) {
        _uiState.value = _uiState.value.copy(brushSize = size)
    }

    fun onEraserModeChange(isEraser: Boolean) {
        _uiState.value = _uiState.value.copy(isEraserMode = isEraser)
    }

    fun clearMask() {
        _uiState.value = _uiState.value.copy(maskPaths = emptyList())
    }

    fun invertMask() {
        // Mark that mask is inverted - actual inversion happens when generating mask bitmap
        // For visual feedback, we'll use a special flag
        val sourceImage = _uiState.value.sourceImage ?: return

        viewModelScope.launch {
            // Create a full-coverage path and toggle all existing paths
            val fullPath = Path().apply {
                addRect(RectF(0f, 0f, sourceImage.width.toFloat(), sourceImage.height.toFloat()), Path.Direction.CW)
            }

            // Add inverted background
            val invertedPaths = mutableListOf<MaskPathData>()
            invertedPaths.add(MaskPathData(fullPath, isEraser = false, brushSize = 1f, filled = true))

            // Add existing paths as erasers (to remove painted areas)
            _uiState.value.maskPaths.forEach { pathData ->
                invertedPaths.add(pathData.copy(isEraser = !pathData.isEraser))
            }

            _uiState.value = _uiState.value.copy(maskPaths = invertedPaths)
        }
    }

    fun hasMask(): Boolean {
        return _uiState.value.maskPaths.isNotEmpty()
    }

    /**
     * Generate the mask bitmap from current paths
     * Returns black/white bitmap where white = inpaint area
     */
    fun generateMaskBitmap(): Bitmap? {
        val sourceImage = _uiState.value.sourceImage ?: return null
        if (_uiState.value.maskPaths.isEmpty()) return null

        // Create mask at source image size
        val maskBitmap = Bitmap.createBitmap(sourceImage.width, sourceImage.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(maskBitmap)

        // Start with black background
        canvas.drawColor(Color.BLACK)

        // Draw white for painted areas
        val paintPaint = Paint().apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
            isAntiAlias = true
        }

        val erasePaint = Paint().apply {
            color = Color.BLACK
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
            isAntiAlias = true
        }

        _uiState.value.maskPaths.forEach { pathData ->
            val paint = if (pathData.isEraser) erasePaint else paintPaint
            paint.strokeWidth = pathData.brushSize
            paint.style = pathData.style
            canvas.drawPath(pathData.path, paint)
        }

        // Apply feathering
        return applyFeathering(maskBitmap, FEATHER_RADIUS)
    }

    private fun applyFeathering(mask: Bitmap, radius: Int): Bitmap {
        if (radius <= 0) return mask

        val width = mask.width
        val height = mask.height
        val pixels = IntArray(width * height)
        mask.getPixels(pixels, 0, width, 0, 0, width, height)

        // Convert to grayscale values (0-255)
        val values = IntArray(width * height) { i ->
            Color.red(pixels[i]) // Since it's black/white, R=G=B
        }

        // Horizontal pass
        val tempValues = IntArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                var sum = 0
                var count = 0
                for (dx in -radius..radius) {
                    val nx = x + dx
                    if (nx in 0 until width) {
                        sum += values[y * width + nx]
                        count++
                    }
                }
                tempValues[y * width + x] = sum / count
            }
        }

        // Vertical pass
        val blurredValues = IntArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                var sum = 0
                var count = 0
                for (dy in -radius..radius) {
                    val ny = y + dy
                    if (ny in 0 until height) {
                        sum += tempValues[ny * width + x]
                        count++
                    }
                }
                blurredValues[y * width + x] = sum / count
            }
        }

        // Convert back to pixels
        for (i in pixels.indices) {
            val v = blurredValues[i]
            pixels[i] = Color.rgb(v, v, v)
        }

        val result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        result.setPixels(pixels, 0, width, 0, 0, width, height)

        return result
    }

    /**
     * Workflow selection in the current mode.
     */
    override fun onWorkflowChange(workflowName: String) {
        val workflowItem = _uiState.value.currentModeWorkflows.find { it.name == workflowName } ?: return
        DebugLogger.d(TAG, "onWorkflowChange: ${Obfuscator.workflowName(workflowName)}")
        switchWorkflow(workflowItem.id, workflowItem.name)
    }

    /**
     * Reset the current mode's prompt to its seasonal default (an instruction in editing, a description in inpainting).
     */
    override fun resetPromptToDefault() {
        val ctx = applicationContext ?: return
        val serverId = ConnectionManager.currentServerId ?: return
        val editing = _uiState.value.mode == ImageToImageMode.EDITING

        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                // Clear the mode's saved prompt
                val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val key = if (editing) PREF_EDITING_POSITIVE_PROMPT else PREF_POSITIVE_PROMPT
                prefs.edit().remove("${serverId}_$key").apply()
            }

            // Set prompt to seasonal default
            val defaultPrompt = if (editing) SeasonalPrompts.getImageEditPrompt() else SeasonalPrompts.getImageToImagePrompt()
            updateParams(save = false) { it.copy(positivePrompt = defaultPrompt) }

            // Emit toast event
            _events.emit(GenerationScreenEvent.ShowToast(R.string.msg_prompt_preset_reset_success))
        }
    }

    // Validation

    override fun hasValidConfiguration(): Boolean {
        val state = _uiState.value
        // Both modes need a source image (Inpainting also a mask, checked when the workflow is prepared)
        return state.sourceImage != null && isReadyToGenerate(state.params())
    }

    /**
     * Upload source image (with mask for inpainting, without for editing) to ComfyUI and prepare workflow
     */
    suspend fun prepareWorkflow(): String? {
        val client = comfyUIClient ?: return null
        val context = applicationContext ?: return null

        // Check connection before uploading
        val connected = suspendCoroutine { cont ->
            ConnectionManager.ensureConnection(context) { success ->
                cont.resumeWith(Result.success(success))
            }
        }
        if (!connected) return null  // Dialog already shown by ensureConnection

        val state = _uiState.value
        val sourceImage = state.sourceImage ?: return null

        DebugLogger.i(TAG, "Preparing workflow (mode: ${state.mode})")

        _uiState.update { it.copy(isUploading = true) }
        return try {
            when (state.mode) {
                ImageToImageMode.EDITING -> prepareEditingWorkflow(client, sourceImage, state)
                ImageToImageMode.INPAINTING -> prepareInpaintingWorkflow(client, sourceImage, state)
            }
        } finally {
            _uiState.update { it.copy(isUploading = false) }
        }
    }

    /**
     * Prepare workflow for Editing mode (no mask, optional reference images)
     */
    private suspend fun prepareEditingWorkflow(
        client: ComfyUIClient,
        sourceImage: Bitmap,
        state: ImageToImageUiState
    ): String? {
        // The source and the references in the server's input folder: by name when they come from it, else uploaded
        val source = SourceUploads.image(client, "editing_source", sourceImage, state.sourceServer)
        val uploadedSource = source.filename ?: run {
            if (!SourceUploads.alertIfConnection(applicationContext, source.failure)) {
                _events.emit(GenerationScreenEvent.ShowToast(R.string.error_save_image))
            }
            return null
        }
        // The references fill the workflow's slots in order
        val references = mutableMapOf<Int, String>()
        state.usedReferences.zip(state.capabilities.referenceSlots).forEachIndexed { i, (reference, slot) ->
            val uploaded = SourceUploads.image(client, "reference_${i + 1}", reference.bitmap, reference.server)
            // A stall or refused credentials stop here; another failure goes on without the reference
            if (uploaded.filename != null) references[slot] = uploaded.filename
            else if (SourceUploads.alertIfConnection(applicationContext, uploaded.failure)) return null
        }

        val p = state.editingParams
        return WorkflowManager.prepareWorkflow(
            p.selectedWorkflowId, withSubmittedSeed(p),
            WorkflowManager.WorkflowImages(source = uploadedSource, references = references)
        )
    }

    /**
     * Prepare workflow for Inpainting mode (requires mask)
     */
    private suspend fun prepareInpaintingWorkflow(
        client: ComfyUIClient,
        sourceImage: Bitmap,
        state: ImageToImageUiState
    ): String? {
        // Generate mask
        val maskBitmap = generateMaskBitmap()
        if (maskBitmap == null) {
            _events.emit(GenerationScreenEvent.ShowToast(R.string.hint_paint_mask))
            return null
        }

        // Combine source image with mask in alpha channel
        val imageWithMask = combineImageWithMask(sourceImage, maskBitmap)
        maskBitmap.recycle()

        // Convert bitmap to PNG byte array
        val imageBytes = withContext(Dispatchers.IO) {
            val outputStream = ByteArrayOutputStream()
            imageWithMask.compress(Bitmap.CompressFormat.PNG, 100, outputStream)
            outputStream.toByteArray()
        }

        imageWithMask.recycle()

        // The source itself goes to the server's input folder too, so it can be picked there later (spec §21) as on
        // the other screens; once per content, nothing when it came from there. The workflow doesn't need it: a
        // failure doesn't stop the job (one of the connection stops it below anyway)
        SourceUploads.image(client, "inpainting_image", sourceImage, state.sourceServer)

        // Upload to ComfyUI (the mask is in the file: always this image, never a server file by name)
        val uploaded = SourceUploads.bytes(client, ServerInputs.INPAINT_PREFIX, imageBytes)
        val uploadedFilename = uploaded.filename ?: run {
            if (!SourceUploads.alertIfConnection(applicationContext, uploaded.failure)) {
                _events.emit(GenerationScreenEvent.ShowToast(R.string.error_save_image))
            }
            return null
        }

        val p = state.inpaintingParams
        return WorkflowManager.prepareWorkflow(
            p.selectedWorkflowId, withSubmittedSeed(p), WorkflowManager.WorkflowImages(source = uploadedFilename)
        )
    }

    /**
     * Combine source image with mask in alpha channel (mask white = transparent)
     */
    private fun combineImageWithMask(source: Bitmap, mask: Bitmap): Bitmap {
        val result = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)

        val sourcePixels = IntArray(source.width * source.height)
        val maskPixels = IntArray(mask.width * mask.height)

        source.getPixels(sourcePixels, 0, source.width, 0, 0, source.width, source.height)
        mask.getPixels(maskPixels, 0, mask.width, 0, 0, mask.width, mask.height)

        for (i in sourcePixels.indices) {
            val r = Color.red(sourcePixels[i])
            val g = Color.green(sourcePixels[i])
            val b = Color.blue(sourcePixels[i])

            // Mask brightness - white = inpaint area = transparent alpha
            val maskBrightness = Color.red(maskPixels[i])
            val alpha = 255 - maskBrightness // Invert: white mask -> 0 alpha (transparent)

            sourcePixels[i] = Color.argb(alpha, r, g, b)
        }

        result.setPixels(sourcePixels, 0, source.width, 0, 0, source.width, source.height)
        return result
    }

    /**
     * Fetch and save generated image from history
     * @param promptId The prompt ID to fetch
     * @param onComplete Callback with success boolean (true if image was fetched and set)
     */
    fun fetchGeneratedImage(promptId: String, onComplete: (success: Boolean) -> Unit) {
        val client = comfyUIClient ?: run {
            onComplete(false)
            return
        }
        val context = applicationContext ?: run {
            onComplete(false)
            return
        }

        _uiState.update { it.copy(isFetching = true) }

        client.fetchHistory(promptId) { historyJson ->
            if (historyJson == null) {
                _uiState.update { it.copy(isFetching = false) }
                onComplete(false)
                return@fetchHistory
            }

            val outputs = GenerationOutputs.fromHistory(historyJson, promptId)
            val image = outputs.firstOrNull { !it.isVideo }
            if (image != null) {
                val filename = image.filename
                val subfolder = image.subfolder
                val type = image.type

                client.fetchImage(filename, subfolder, type) { bitmap, failureType ->
                    _uiState.update { it.copy(isFetching = false) }
                    if (bitmap != null) {
                        // Store in cache (memory or disk based on mode)
                        MediaStateHolder.putBitmap(MediaStateHolder.MediaKey.ItiPreview, bitmap, context)

                        _uiState.value = _uiState.value.copy(
                            previewImage = bitmap,
                            generationOutputs = outputs,
                            currentResultIndex = 0,
                            previewImageFilename = filename,
                            previewImageSubfolder = subfolder,
                            previewImageType = type,
                            viewMode = ImageToImageViewMode.PREVIEW
                        )
                        onComplete(true)
                    } else if (failureType == ConnectionFailure.STALLED) {
                        ConnectionManager.showConnectionAlert(context, failureType)
                        onComplete(false)
                    } else {
                        onComplete(false)
                    }
                }
                return@fetchHistory
            }

            _uiState.update { it.copy(isFetching = false) }
            onComplete(false)
        }
    }

    fun onPreviewBitmapChange(bitmap: Bitmap) {
        _uiState.value = _uiState.value.copy(previewImage = bitmap)
        saveLastPreviewImage(bitmap)
    }

    /**
     * Select the result shown in the preview when a job produced several files.
     */
    fun onCurrentResultChange(index: Int) {
        _uiState.update { it.copy(currentResultIndex = index.coerceIn(0, (it.generationOutputs.size - 1).coerceAtLeast(0))) }
    }

    /**
     * Clear preview for a specific execution. Only clears if this is a new promptId
     * to prevent duplicate clears when navigating back to the screen.
     */
    override fun clearPreviewForExecution(promptId: String) {
        if (promptId == lastClearedForPromptId) {
            return // Already cleared for this promptId
        }
        lastClearedForPromptId = promptId
        // Evict from cache so loadSavedImages() won't restore the old preview
        // when navigating back to this screen during generation
        MediaStateHolder.evict(MediaStateHolder.MediaKey.ItiPreview)
        _uiState.value = _uiState.value.copy(
            previewImage = null,
            generationOutputs = emptyList(),
            currentResultIndex = 0,
            previewImageFilename = null,
            previewImageSubfolder = null,
            previewImageType = null
        )
    }

    fun clearPreview() {
        lastClearedForPromptId = null // Reset tracking when manually clearing
        _uiState.value = _uiState.value.copy(
            previewImage = null,
            generationOutputs = emptyList(),
            currentResultIndex = 0,
            previewImageFilename = null,
            previewImageSubfolder = null,
            previewImageType = null
        )
    }

    // Event handling

    /**
     * Start listening for generation events from the GenerationViewModel.
     * This registers this ViewModel as the active event handler.
     */
    override fun startListening(generationViewModel: GenerationViewModel) {
        generationViewModelRef = generationViewModel

        // If generation is running for this screen, switch to preview mode
        val state = generationViewModel.generationState.value
        if (state.isGenerating && state.ownerId == OWNER_ID) {
            _uiState.value = _uiState.value.copy(viewMode = ImageToImageViewMode.PREVIEW)
        }

        generationViewModel.registerEventHandler(OWNER_ID) { event ->
            handleGenerationEvent(event)
        }
    }

    /**
     * Stop listening for generation events.
     * Note: We keep the generationViewModelRef if generation is still running,
     * as the handler may still be called for completion events.
     */
    override fun stopListening(generationViewModel: GenerationViewModel) {
        generationViewModel.unregisterEventHandler(OWNER_ID)
        // Only clear ref if no generation is active (handler was actually unregistered)
        // If generation is running, the handler is kept and needs the ref
        if (!generationViewModel.generationState.value.isGenerating) {
            if (generationViewModelRef == generationViewModel) {
                generationViewModelRef = null
            }
        }
    }

    /**
     * Handle generation events from the GenerationViewModel.
     */
    private fun handleGenerationEvent(event: GenerationEvent) {
        when (event) {
            is GenerationEvent.PreviewImage -> {
                onPreviewBitmapChange(event.bitmap)
            }
            is GenerationEvent.ImageGenerated -> {
                val promptId = event.promptId
                DebugLogger.i(TAG, "ImageGenerated: ${Obfuscator.promptId(promptId)}")
                fetchGeneratedImage(promptId) { success ->
                    if (success) {
                        generationViewModelRef?.completeGeneration(promptId)
                    }
                    // If not successful, don't complete - will retry on next return
                }
            }
            is GenerationEvent.ConnectionLostDuringGeneration -> {
                DebugLogger.w(TAG, "ConnectionLostDuringGeneration")
                viewModelScope.launch {
                    val message = applicationContext?.getString(R.string.msg_connection_lost_generation_may_continue)
                        ?: "Connection lost. Will check for completion when reconnected."
                    _events.emit(GenerationScreenEvent.ShowToastMessage(message))
                }
                // DON'T clear state - generation may still be running on server
            }
            is GenerationEvent.ClearPreviewForResume -> {
                // Don't clear - keep the preview visible during navigation
                // New live previews will naturally replace the current one
            }
            else -> {}
        }
    }

    private fun saveLastPreviewImage(bitmap: Bitmap) {
        // Store in cache (memory or disk based on mode)
        MediaStateHolder.putBitmap(MediaStateHolder.MediaKey.ItiPreview, bitmap, applicationContext)
    }
}
