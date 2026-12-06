@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class)

package sh.hnet.comfychair.ui.screens

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import sh.hnet.comfychair.R
import sh.hnet.comfychair.connection.ConnectionManager
import sh.hnet.comfychair.navigation.MainRoute
import sh.hnet.comfychair.navigation.SettingsRoute
import sh.hnet.comfychair.storage.MediaStorageMode
import sh.hnet.comfychair.storage.ServerStorage
import sh.hnet.comfychair.ui.components.settings.SettingsGroup
import sh.hnet.comfychair.ui.components.settings.SettingsNavigationRow
import sh.hnet.comfychair.ui.components.settings.SettingsPage
import sh.hnet.comfychair.ui.navigation.LocalTabReselects
import sh.hnet.comfychair.ui.screens.settings.appLanguages
import sh.hnet.comfychair.ui.screens.settings.currentLanguageTag
import sh.hnet.comfychair.ui.screens.settings.edgeRouters
import sh.hnet.comfychair.viewmodel.SettingsViewModel

/**
 * The Settings tab: the server the app is connected to, then the app's and the data's topic pages, each row showing
 * its current value where it has one.
 */
@Composable
fun SettingsRootScreen(viewModel: SettingsViewModel, onOpenPage: (SettingsRoute) -> Unit) {
    val context = LocalContext.current
    val serverName = remember {
        ConnectionManager.currentServerId?.let { ServerStorage(context).getServer(it)?.name }
    }
    // Address shown so it's clear which server these settings are about
    val address = ConnectionManager.hostname.takeIf { it.isNotEmpty() }?.let { "$it:${ConnectionManager.port}" }
    val mediaStorageMode by viewModel.mediaStorageMode.collectAsState()
    val debugLogging by viewModel.isDebugLoggingEnabled.collectAsState()
    val routerId by viewModel.edgeRouterId.collectAsState()
    val languageTag = remember { currentLanguageTag(context) }

    // Settings tapped again on this list: back to its top
    val reselects = LocalTabReselects.current
    val scrollToTop = remember(reselects) { reselects.filter { it == MainRoute.Settings }.map { } }
    SettingsPage(
        title = stringResource(R.string.action_settings),
        onNavigateBack = null,
        subtitle = (serverName ?: address)?.let { stringResource(R.string.label_settings_connected_to, it) },
        scrollToTop = scrollToTop
    ) {
        SettingsGroup(stringResource(R.string.title_settings_group_server)) {
            row { shapes ->
                SettingsNavigationRow(
                    shapes, ImageVector.vectorResource(R.drawable.ic_storage), serverName ?: stringResource(R.string.nav_server_settings),
                    supporting = address
                ) { onOpenPage(SettingsRoute.Server) }
            }
            row { shapes ->
                SettingsNavigationRow(shapes, ImageVector.vectorResource(R.drawable.ic_account_tree), stringResource(R.string.nav_workflows_settings)) {
                    onOpenPage(SettingsRoute.Workflows)
                }
            }
        }
        SettingsGroup(stringResource(R.string.title_settings_group_app)) {
            row { shapes ->
                SettingsNavigationRow(
                    shapes, ImageVector.vectorResource(R.drawable.ic_wifi), stringResource(R.string.title_settings_connection),
                    supporting = stringResource(R.string.desc_settings_connection)
                ) { onOpenPage(SettingsRoute.Connection) }
            }
            row { shapes ->
                SettingsNavigationRow(
                    shapes, ImageVector.vectorResource(R.drawable.ic_auto_awesome), stringResource(R.string.title_settings_generation),
                    supporting = stringResource(R.string.desc_settings_generation_row)
                ) { onOpenPage(SettingsRoute.Generation) }
            }
            row { shapes ->
                SettingsNavigationRow(
                    shapes, ImageVector.vectorResource(R.drawable.ic_shield), stringResource(R.string.title_settings_media_privacy),
                    supporting = stringResource(
                        when (mediaStorageMode) {
                            MediaStorageMode.MEMORY_ONLY -> R.string.label_media_storage_memory_only
                            MediaStorageMode.MEMORY_PERSISTED -> R.string.label_media_storage_memory_persisted
                            MediaStorageMode.DEVICE -> R.string.label_media_storage_device
                        }
                    )
                ) { onOpenPage(SettingsRoute.MediaPrivacy) }
            }
            row { shapes ->
                SettingsNavigationRow(
                    shapes, ImageVector.vectorResource(R.drawable.ic_translate), stringResource(R.string.title_settings_language_page),
                    supporting = stringResource(
                        (appLanguages.firstOrNull { it.localeTag == languageTag } ?: appLanguages.first()).nameRes
                    )
                ) { onOpenPage(SettingsRoute.Language) }
            }
            row { shapes ->
                SettingsNavigationRow(
                    shapes, ImageVector.vectorResource(R.drawable.ic_polyline), stringResource(R.string.title_settings_workflow_editor),
                    supporting = edgeRouters.firstOrNull { it.first == routerId }?.let { stringResource(it.second) }
                ) { onOpenPage(SettingsRoute.WorkflowEditor) }
            }
        }
        SettingsGroup(stringResource(R.string.title_settings_group_data)) {
            row { shapes ->
                SettingsNavigationRow(
                    shapes, ImageVector.vectorResource(R.drawable.ic_settings_backup_restore), stringResource(R.string.title_backup_restore)
                ) { onOpenPage(SettingsRoute.Backup) }
            }
            row { shapes ->
                SettingsNavigationRow(shapes, ImageVector.vectorResource(R.drawable.ic_delete_sweep), stringResource(R.string.title_settings_cache_page)) {
                    onOpenPage(SettingsRoute.Cache)
                }
            }
            row { shapes ->
                SettingsNavigationRow(
                    shapes, ImageVector.vectorResource(R.drawable.ic_bug_report), stringResource(R.string.title_settings_debug_log),
                    supporting = stringResource(if (debugLogging) R.string.state_enabled else R.string.state_disabled)
                ) { onOpenPage(SettingsRoute.DebugLog) }
            }
            row { shapes ->
                SettingsNavigationRow(shapes, ImageVector.vectorResource(R.drawable.ic_restart_alt), stringResource(R.string.title_settings_reset)) {
                    onOpenPage(SettingsRoute.Reset)
                }
            }
        }
        SettingsGroup {
            row { shapes ->
                SettingsNavigationRow(shapes, ImageVector.vectorResource(R.drawable.ic_info), stringResource(R.string.nav_about_settings)) {
                    onOpenPage(SettingsRoute.About)
                }
            }
        }
    }
}
