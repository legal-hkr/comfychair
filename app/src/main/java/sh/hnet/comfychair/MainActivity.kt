package sh.hnet.comfychair

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import sh.hnet.comfychair.cache.InMemoryVideo
import sh.hnet.comfychair.storage.PreferencesMaintenance
import sh.hnet.comfychair.ui.components.ErrorSnackbars
import sh.hnet.comfychair.ui.components.WhatsNew
import sh.hnet.comfychair.ui.components.shared.FORM_PAGE_SNACKBAR_LIFT
import sh.hnet.comfychair.ui.components.shared.LocalFormPages
import sh.hnet.comfychair.ui.screens.FirstRun
import sh.hnet.comfychair.ui.screens.LoginScreen
import sh.hnet.comfychair.ui.screens.WelcomeWizard
import sh.hnet.comfychair.ui.theme.ComfyChairTheme

/**
 * MainActivity - The login/connection screen
 *
 * This activity handles the initial connection to the ComfyUI server.
 * Users enter the hostname and port, then click Connect to test the connection.
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Before anything is shown: after an update, the main screens offer What's new once
        WhatsNew.recordStart(this)

        // Run preferences maintenance in background to clean up stale entries, and remove
        // media files left in the cache directory (share files, pre-in-memory playback files)
        lifecycleScope.launch(Dispatchers.IO) {
            PreferencesMaintenance.performMaintenance(applicationContext)
            InMemoryVideo.deleteShareFiles(applicationContext)
        }

        setContent {
            ComfyChairTheme {
                // A start with no configuration at all goes through the welcome wizard first
                var showWizard by rememberSaveable { mutableStateOf(FirstRun.isNeeded(applicationContext)) }
                // The wizard's pages (form pages) count themselves: the snackbars stand above their button, not over it
                // (the family's decision of 28 Nov 2026), and glide back down when the last page goes
                val formPages = remember { mutableIntStateOf(0) }
                val formPageLift by animateDpAsState(
                    if (formPages.intValue > 0) FORM_PAGE_SNACKBAR_LIFT else 0.dp,
                    MaterialTheme.motionScheme.defaultSpatialSpec()
                )
                CompositionLocalProvider(LocalFormPages provides formPages) {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        if (showWizard) WelcomeWizard(onFinished = { showWizard = false }) else LoginScreen()
                    }
                }
                // The login screen's and the wizard's errors, above the keyboard and the navigation bar
                val snackbarHostState = remember { SnackbarHostState() }
                ErrorSnackbars(snackbarHostState)
                Box(Modifier.fillMaxSize().navigationBarsPadding().imePadding(), contentAlignment = Alignment.BottomCenter) {
                    // An offset, not padding: the spatial spring overshoots below zero on its way down, which padding doesn't accept
                    SnackbarHost(snackbarHostState, Modifier.offset { IntOffset(0, -formPageLift.coerceAtLeast(0.dp).roundToPx()) }) { data ->
                        Snackbar(data, shape = MaterialTheme.shapes.extraLarge, modifier = Modifier.padding(horizontal = 12.dp))
                    }
                }
            }
        }
    }
}
