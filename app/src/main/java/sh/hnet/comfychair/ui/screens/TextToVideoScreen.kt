package sh.hnet.comfychair.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import sh.hnet.comfychair.R
import sh.hnet.comfychair.model.ScreenType
import sh.hnet.comfychair.navigation.MainRoute
import sh.hnet.comfychair.queue.JobRegistry
import sh.hnet.comfychair.ui.components.LocalMediaViewer
import sh.hnet.comfychair.ui.components.ResultHeroImage
import sh.hnet.comfychair.ui.components.ResultHeroVideo
import sh.hnet.comfychair.ui.components.ResultsPreview
import sh.hnet.comfychair.ui.components.UseAsSource
import sh.hnet.comfychair.ui.components.VideoPlayer
import sh.hnet.comfychair.ui.components.config.singleWorkflowGroup
import sh.hnet.comfychair.ui.components.config.toBottomSheetConfig
import sh.hnet.comfychair.ui.components.generation.EmptyResultState
import sh.hnet.comfychair.ui.components.generation.GenerationControls
import sh.hnet.comfychair.ui.components.generation.GenerationOptionsSheet
import sh.hnet.comfychair.ui.components.generation.GenerationPreviewArea
import sh.hnet.comfychair.ui.components.generation.GenerationScreenEffects
import sh.hnet.comfychair.ui.components.generation.GenerationTopBar
import sh.hnet.comfychair.ui.components.generation.PromptDock
import sh.hnet.comfychair.ui.components.generation.PromptPresetDialogs
import sh.hnet.comfychair.ui.components.generation.RecipeChips
import sh.hnet.comfychair.ui.components.generation.ResultActionsMenu
import sh.hnet.comfychair.ui.components.generation.ResultMedia
import sh.hnet.comfychair.ui.components.generation.ScreenJobStatus
import sh.hnet.comfychair.ui.components.generation.WorkflowIcons
import sh.hnet.comfychair.ui.components.generation.jobDescription
import sh.hnet.comfychair.ui.components.generation.rememberJobSubmitter
import sh.hnet.comfychair.ui.components.generation.rememberPromptInputState
import sh.hnet.comfychair.ui.components.generation.resultSendActions
import sh.hnet.comfychair.ui.components.generation.videoSendActions
import sh.hnet.comfychair.ui.components.loadResultBitmap
import sh.hnet.comfychair.ui.components.readShownVideo
import sh.hnet.comfychair.ui.components.rememberResultsViewer
import sh.hnet.comfychair.util.VideoUtils
import sh.hnet.comfychair.viewmodel.ContentType
import sh.hnet.comfychair.viewmodel.GenerationViewModel
import sh.hnet.comfychair.viewmodel.PromptPresetViewModel
import sh.hnet.comfychair.viewmodel.TextToVideoViewModel

@Composable
fun TextToVideoScreen(
    generationViewModel: GenerationViewModel,
    textToVideoViewModel: TextToVideoViewModel,
    onUseAsSource: UseAsSource,
    presetViewModel: PromptPresetViewModel = viewModel()
) {
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    val ownerId = TextToVideoViewModel.OWNER_ID

    val uiState by textToVideoViewModel.uiState.collectAsState()
    val presetUiState by presetViewModel.uiState.collectAsState()
    val queueState by JobRegistry.queueState.collectAsState()

    GenerationScreenEffects(textToVideoViewModel, generationViewModel, presetViewModel, ScreenType.TEXT_TO_VIDEO, ownerId)
    val promptInput = rememberPromptInputState()
    var showOptionsSheet by remember { mutableStateOf(false) }

    val isThisScreenExecuting = queueState.executingOwnerId == ownerId
    // Several results of the last job are shown as a pager with a thumbnail strip
    val showResults = !isThisScreenExecuting && uiState.generationOutputs.size > 1
    val isThisScreenQueued = !isThisScreenExecuting && queueState.hasWaitingJob(ownerId)
    val videoUri = uiState.currentVideoUri
    val previewBitmap = uiState.previewBitmap

    // Video plays only while the screen is resumed, so it doesn't render over navigation transitions
    var isScreenVisible by remember { mutableStateOf(true) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            isScreenVisible = event.targetState.isAtLeast(Lifecycle.State.RESUMED)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val mediaViewer = LocalMediaViewer.current
    val context = LocalContext.current

    // Generate from the dock and from the prompt editor
    val submitJob = rememberJobSubmitter(
        generationViewModel = generationViewModel,
        ownerId = ownerId,
        // Read when submitting, for the queue sheet (kept in memory only)
        describeJob = { uiState.jobDescription(presetUiState) },
        prepareWorkflow = { textToVideoViewModel.prepareWorkflow() },
        contentType = ContentType.VIDEO
    )

    Column(modifier = Modifier.fillMaxSize()) {
        GenerationTopBar(
            screen = MainRoute.TextToVideo,
            ownerId = ownerId,
            generationViewModel = generationViewModel
        )

        GenerationPreviewArea {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .heightIn(min = 150.dp)
                    .background(MaterialTheme.colorScheme.surfaceContainer)
                    .clickable(enabled = videoUri != null && !showResults) {
                        // Open the single video in the media viewer
                        videoUri?.let { uri -> mediaViewer.openVideo(uri, originKey = VIDEO_ORIGIN) }
                    },
                contentAlignment = Alignment.Center
            ) {
                when {
                    showResults -> {
                        val results = uiState.generationOutputs
                        val openViewer = rememberResultsViewer(results, textToVideoViewModel::onCurrentResultChange)
                        // The screen already plays the job's first video
                        val firstVideo = results.firstOrNull { it.isVideo }
                        ResultsPreview(
                            results = results,
                            currentIndex = uiState.currentResultIndex,
                            onCurrentIndexChange = textToVideoViewModel::onCurrentResultChange,
                            onOpenViewer = openViewer,
                            stripEnabled = !isThisScreenQueued,
                            heroOverlay = { current ->
                                // A new menu for each result, so it doesn't stay open after swiping
                                key(current.id) {
                                    ResultActionsMenu(
                                        media = ResultMedia.output(current, VideoUtils.GalleryPrefix.TEXT_TO_VIDEO),
                                        sendActions = resultSendActions(onUseAsSource, current) { loadResultBitmap(current) },
                                        resultNumber = results.indexOf(current) + 1
                                    )
                                }
                            }
                        ) { output, isCurrent ->
                            if (output.isVideo) {
                                ResultHeroVideo(
                                    output = output,
                                    isCurrent = isCurrent,
                                    isActive = isScreenVisible,
                                    preloadedUri = videoUri.takeIf { output == firstVideo }
                                )
                            } else {
                                ResultHeroImage(output)
                            }
                        }
                    }
                    // Live preview during generation
                    previewBitmap != null -> {
                        Image(
                            bitmap = previewBitmap.asImageBitmap(),
                            contentDescription = stringResource(R.string.content_description_preview),
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop
                        )
                    }
                    videoUri != null -> {
                        VideoPlayer(
                            videoUri = videoUri,
                            modifier = Modifier.fillMaxSize(),
                            isActive = isScreenVisible,
                            showPlaybackStatus = true,
                            // The viewer flies the video's first frame out of the preview and back
                            originKey = VIDEO_ORIGIN,
                            originCorner = 28.dp
                        )
                        ResultActionsMenu(
                            media = ResultMedia.video(videoUri, VideoUtils.GalleryPrefix.TEXT_TO_VIDEO),
                            sendActions = videoSendActions(onUseAsSource) { readShownVideo(context, videoUri) }
                        )
                    }
                    // Nothing generated yet
                    else -> {
                        EmptyResultState()
                    }
                }
                // Over the live frames while this screen's job runs
                ScreenJobStatus(ownerId, generationViewModel)
            }
        }

        // The prompt; tapping it opens the full-screen editor (absent for workflows without prompts)
        PromptDock(
            state = uiState,
            onPositiveChange = textToVideoViewModel::onPositivePromptChange,
            onNegativeChange = textToVideoViewModel::onNegativePromptChange,
            preview = uiState.previewBitmap,
            presetViewModel = presetViewModel,
            presetUiState = presetUiState,
            spellCheckEnabled = promptInput.spellCheckEnabled,
            generateEnabled = textToVideoViewModel.hasValidConfiguration(),
            onGenerate = { submitJob(false) }
        )

        RecipeChips(
            state = uiState,
            viewModel = textToVideoViewModel,
            icon = WorkflowIcons.default,
            groups = singleWorkflowGroup(uiState.availableWorkflows, textToVideoViewModel::onWorkflowChange)
        )

        GenerationControls(
            // Read here, where the screen observes its state
            isEnabled = textToVideoViewModel.hasValidConfiguration(),
            generationViewModel = generationViewModel,
            ownerId = ownerId,
            hasPositivePrompt = uiState.capabilities.hasPositivePrompt,
            isFetching = uiState.isFetching,
            optionsOpen = showOptionsSheet,
            onOpenOptions = { showOptionsSheet = true },
            submit = submitJob
        )
    }

    GenerationOptionsSheet(
        visible = showOptionsSheet,
        onDismiss = { showOptionsSheet = false },
        viewModel = textToVideoViewModel,
        state = uiState
    ) { callbacks -> uiState.toBottomSheetConfig(callbacks) }

    PromptPresetDialogs(presetViewModel, presetUiState, uiState.positivePrompt, uiState.negativePrompt)
}

/** Origin of the single video in the preview, for the media viewer's flight. */
private const val VIDEO_ORIGIN = "ttv_video"
