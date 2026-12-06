package sh.hnet.comfychair.ui.components

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.CoroutineScope

/**
 * The main activity's snackbar host, for pages that report the outcome of an action after leaving (e.g. "Workflow
 * deleted" on the list). Null outside the main activity.
 */
val LocalAppSnackbarHostState = staticCompositionLocalOf<SnackbarHostState?> { null }

/**
 * The main activity's coroutine scope, for a snackbar a page shows as it leaves: launched in the page's own scope it was
 * canceled when the page left the composition after its transition, half a second later ("Workflow deleted" vanished
 * at once). Null outside the main activity.
 */
val LocalAppSnackbarScope = staticCompositionLocalOf<CoroutineScope?> { null }
