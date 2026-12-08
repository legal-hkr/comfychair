@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class)

package sh.hnet.comfychair.ui.components.dialogs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import sh.hnet.comfychair.R
import sh.hnet.comfychair.ui.components.shared.LocalFormPages
import sh.hnet.comfychair.ui.components.shared.menuScroll

/*
 * One dialog pattern for the whole app (spec §11): the component's own container, 28 dp corners and scrim; a headline
 * (a question for confirmations, the task for forms); text buttons only, labeled with verbs, the confirming one last
 * and in the error color only when it removes data or lowers security. Variants: A confirmation, B form, C choice,
 * D information with a list, E full screen.
 */

/**
 * The confirming button, filled as Android's own dialogs draw it (the family's decision 6 of 27 Nov 2026; M3's dialog
 * guidelines still show text buttons): primary, or error / onError for removing or risky actions; a loading indicator
 * while busy. A dialog with one button has this one.
 */
@Composable
private fun ConfirmButton(label: String, onClick: () -> Unit, enabled: Boolean = true, destructive: Boolean = false, busy: Boolean = false) {
    Button(
        onClick = onClick,
        enabled = enabled && !busy,
        shapes = ButtonDefaults.shapes(),
        colors = if (destructive) {
            ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError)
        } else {
            ButtonDefaults.buttonColors()
        }
    ) {
        if (busy) {
            LoadingIndicator(color = LocalContentColor.current, modifier = Modifier.size(24.dp))
        } else {
            Text(label)
        }
    }
}

/** The dismissing or second action of a dialog (Cancel, Copy…), outlined beside the filled confirming one; [destructive] in the error color. */
@Composable
private fun DismissButton(label: String, onClick: () -> Unit, enabled: Boolean = true, destructive: Boolean = false, busy: Boolean = false) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled && !busy,
        shapes = ButtonDefaults.shapes(),
        colors = if (destructive) ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error) else ButtonDefaults.outlinedButtonColors()
    ) {
        if (busy) {
            LoadingIndicator(color = LocalContentColor.current, modifier = Modifier.size(24.dp))
        } else {
            Text(label)
        }
    }
}

/** An icon above the headline: only for destructive, risky or error dialogs. */
@Composable
private fun DialogIcon(icon: ImageVector, risky: Boolean) {
    Icon(icon, contentDescription = null, tint = if (risky) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary)
}

/**
 * A · Confirmation: the question, its consequence, Cancel and the verb.
 *
 * @param icon Only for destructive or risky actions
 * @param destructive The verb removes data or lowers security: in the error color
 * @param dismissLabel Cancel, or a verb when the choice is two-sided ("Keep editing")
 * @param content What the decision is about, under the text (e.g. a certificate's fingerprint)
 */
@Composable
fun ConfirmDialog(
    title: String,
    text: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    icon: ImageVector? = null,
    destructive: Boolean = false,
    dismissLabel: String = stringResource(R.string.button_cancel),
    content: (@Composable () -> Unit)? = null
) = ConfirmDialog(title, AnnotatedString(text), confirmLabel, onConfirm, onDismiss, icon, destructive, dismissLabel, content)

/** [ConfirmDialog] with styled text, e.g. names in bold ([sh.hnet.comfychair.ui.components.shared.boldNamesResource]). */
@Composable
fun ConfirmDialog(
    title: String,
    text: AnnotatedString,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    icon: ImageVector? = null,
    destructive: Boolean = false,
    dismissLabel: String = stringResource(R.string.button_cancel),
    content: (@Composable () -> Unit)? = null
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = icon?.let { { DialogIcon(it, destructive) } },
        title = { Text(title) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                Text(text)
                content?.invoke()
            }
        },
        confirmButton = {
            ConfirmButton(confirmLabel, onClick = {
                onDismiss()
                onConfirm()
            }, destructive = destructive)
        },
        dismissButton = { DismissButton(dismissLabel, onDismiss) },
        modifier = Modifier.semantics { paneTitle = title }
    )
}

/**
 * B · Form: up to three outlined fields under the task as headline; optionally a destructive action of the form
 * ([destructiveLabel], e.g. Delete field) before Cancel, in the error color. The verb stays disabled until the form is valid;
 * while a request runs it shows a loading indicator and the dialog can't be dismissed.
 *
 * @param supportingText One line under the headline (e.g. the file being imported)
 */
@Composable
fun FormDialog(
    title: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    confirmEnabled: Boolean = true,
    busy: Boolean = false,
    supportingText: String? = null,
    destructiveLabel: String? = null,
    onDestructive: () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit
) {
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        properties = DialogProperties(dismissOnBackPress = !busy, dismissOnClickOutside = !busy),
        title = { Text(title) },
        text = {
            // Scrolls when the keyboard leaves too little room
            Column(
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                supportingText?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                content()
            }
        },
        confirmButton = { ConfirmButton(confirmLabel, onConfirm, enabled = confirmEnabled, busy = busy) },
        dismissButton = {
            // A destructive action of the form (e.g. Delete field) comes first, in the error color
            // Wrapping when both don't fit (French, a large font)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                destructiveLabel?.let { label -> DismissButton(label, onDestructive, enabled = !busy, destructive = true) }
                DismissButton(stringResource(R.string.button_cancel), onDismiss, enabled = !busy)
            }
        },
        modifier = Modifier.semantics { paneTitle = title }
    )
}

/**
 * An outlined field of a form. An error shows inline: the error state, a trailing icon and the message below.
 *
 * @param multiLine 3 to 8 lines, then scrolls
 * @param optional Says "Optional" as its placeholder
 * @param onDone The keyboard's Done on the last field (submits when the form is valid); null gives Next
 */
@Composable
fun DialogTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    error: String? = null,
    multiLine: Boolean = false,
    optional: Boolean = false,
    enabled: Boolean = true,
    keyboardType: KeyboardType = KeyboardType.Text,
    supporting: String? = null,
    // An example value; an optional field says "Optional" instead
    placeholder: String? = null,
    onDone: (() -> Unit)? = null,
    // An action at the field's end (e.g. back to a built-in name); an error's icon takes its place
    trailingAction: (@Composable () -> Unit)? = null
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        placeholder = when {
            optional -> ({ Text(stringResource(R.string.hint_optional)) })
            placeholder != null -> ({ Text(placeholder) })
            else -> null
        },
        isError = error != null,
        trailingIcon = error?.let { { Icon(ImageVector.vectorResource(R.drawable.ic_error), contentDescription = null, tint = MaterialTheme.colorScheme.error) } }
            ?: trailingAction,
        supportingText = (error ?: supporting)?.let { { Text(it) } },
        singleLine = !multiLine,
        minLines = if (multiLine) 3 else 1,
        maxLines = if (multiLine) 8 else 1,
        enabled = enabled,
        keyboardOptions = KeyboardOptions(
            keyboardType = keyboardType,
            imeAction = if (onDone != null) ImeAction.Done else if (multiLine) ImeAction.Default else ImeAction.Next
        ),
        keyboardActions = KeyboardActions(onDone = { onDone?.invoke() }),
        modifier = modifier.fillMaxWidth()
    )
}

/**
 * A long text of a form on the field's own state ([TextFieldState]): for forms that work with the selection (e.g.
 * turning it into a placeholder) or show the text transformed ([outputTransformation]). 3 to 8 lines, then scrolls;
 * an error shows as in [DialogTextField].
 */
@Composable
fun DialogTextField(
    state: TextFieldState,
    label: String,
    modifier: Modifier = Modifier,
    error: String? = null,
    supporting: String? = null,
    outputTransformation: OutputTransformation? = null
) {
    OutlinedTextField(
        state = state,
        label = { Text(label) },
        isError = error != null,
        trailingIcon = error?.let { { Icon(ImageVector.vectorResource(R.drawable.ic_error), contentDescription = null, tint = MaterialTheme.colorScheme.error) } },
        supportingText = (error ?: supporting)?.let { { Text(it) } },
        lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 3, maxHeightInLines = 8),
        outputTransformation = outputTransformation,
        modifier = modifier.fillMaxWidth()
    )
}

/**
 * A choice inside a form: an outlined field like the form's other fields, opening the app's menu (M3 Expressive: one
 * group, the chosen option checked, as wide as the field).
 */
@Composable
fun <T> DialogDropdownField(
    label: String,
    options: List<Pair<T, String>>,
    selected: T?,
    onSelect: (T) -> Unit,
    enabled: Boolean = true
) {
    var expanded by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    var fieldWidth by remember { mutableStateOf<Dp?>(null) }
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { if (enabled) expanded = it },
        modifier = Modifier.onSizeChanged { fieldWidth = with(density) { it.width.toDp() } }
    ) {
        OutlinedTextField(
            value = options.firstOrNull { it.first == selected }?.second ?: "",
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            enabled = enabled,
            modifier = Modifier
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                .fillMaxWidth()
        )
        // The items carry the width (the group has no side padding of its own); the menu fits around them
        val sized = fieldWidth?.let { Modifier.width(it) } ?: Modifier
        DropdownMenuPopup(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuGroup(shapes = MenuDefaults.groupShape(0, 1), modifier = Modifier.menuScroll()) {
                options.forEachIndexed { index, (value, text) ->
                    val isSelected = value == selected
                    DropdownMenuItem(
                        text = { Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        shape = MenuDefaults.itemShape(index, options.size).shape,
                        leadingIcon = {
                            if (isSelected) Icon(ImageVector.vectorResource(R.drawable.ic_check), contentDescription = null)
                            else Spacer(Modifier.size(24.dp))
                        },
                        onClick = {
                            expanded = false
                            onSelect(value)
                        },
                        modifier = sized.semantics {
                            role = Role.RadioButton
                            this.selected = isSelected
                        }
                    )
                }
            }
        }
    }
}

/**
 * D · Information: what happened (icon and headline), what to do (text), optional details as a compact list of
 * selectable identifiers, a dismiss verb and at most one helper.
 *
 * @param error The icon in the error color (something failed or is risky)
 */
@Composable
fun InfoDialog(
    icon: ImageVector,
    title: String,
    text: String,
    onDismiss: () -> Unit,
    details: List<String> = emptyList(),
    error: Boolean = false,
    dismissLabel: String = stringResource(R.string.button_dismiss),
    helperLabel: String? = null,
    onHelper: (() -> Unit)? = null
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { DialogIcon(icon, error) },
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                if (text.isNotEmpty()) Text(text)
                if (details.isNotEmpty()) {
                    SelectionContainer {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                            modifier = Modifier
                                .heightIn(max = 240.dp)
                                .verticalScroll(rememberScrollState())
                        ) {
                            details.forEachIndexed { index, detail ->
                                Surface(
                                    shape = ListItemDefaults.segmentedShapes(index, details.size).shape,
                                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                ) {
                                    Text(
                                        detail,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontFamily = FontFamily.Monospace,
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        // The dismiss verb last, the helper before it
        confirmButton = { ConfirmButton(dismissLabel, onDismiss) },
        dismissButton = if (helperLabel != null && onHelper != null) {
            { DismissButton(helperLabel, onHelper) }
        } else null,
        modifier = Modifier.semantics { paneTitle = title }
    )
}

/** An option of a [ChoiceDialog]: its label and a second line (e.g. the slot type). */
class DialogChoice<T>(val value: T, val label: String, val supporting: String? = null)

/**
 * C · Choice: a question, one line of context and radio rows. Choosing is the action, so a tap commits and closes; the
 * only button is Cancel.
 */
@Composable
fun <T> ChoiceDialog(
    title: String,
    text: String,
    choices: List<DialogChoice<T>>,
    onChoose: (T) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                Text(text, modifier = Modifier.padding(bottom = 8.dp))
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    choices.forEach { choice ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .selectable(selected = false, role = Role.RadioButton, onClick = { onChoose(choice.value) })
                        ) {
                            RadioButton(selected = false, onClick = null)
                            Column(Modifier.padding(start = 16.dp)) {
                                Text(choice.label, style = MaterialTheme.typography.bodyLarge)
                                choice.supporting?.let {
                                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        },
        // The only button: filled, as a dialog's one button (the family's decision 6)
        confirmButton = { ConfirmButton(stringResource(R.string.button_cancel), onDismiss) },
        modifier = Modifier.semantics { paneTitle = title }
    )
}

/**
 * A secure field (password, token): no keyboard suggestions or learning, no copy, and a toggle to show the text.
 *
 * @param supporting Shown under the field when there's no error (e.g. how it's stored)
 */
@Composable
fun DialogSecureField(
    state: TextFieldState,
    label: String,
    modifier: Modifier = Modifier,
    error: String? = null,
    supporting: String? = null
) {
    var visible by remember { mutableStateOf(false) }
    OutlinedSecureTextField(
        state = state,
        label = { Text(label) },
        isError = error != null,
        supportingText = (error ?: supporting)?.let { { Text(it) } },
        textObfuscationMode = if (visible) TextObfuscationMode.Visible else TextObfuscationMode.RevealLastTyped,
        trailingIcon = {
            IconButton(onClick = { visible = !visible }) {
                Icon(
                    if (visible) ImageVector.vectorResource(R.drawable.ic_visibility_off) else ImageVector.vectorResource(R.drawable.ic_visibility),
                    contentDescription = stringResource(
                        if (visible) R.string.content_description_hide_password else R.string.content_description_show_password
                    )
                )
            }
        },
        modifier = modifier.fillMaxWidth()
    )
}

/** An action of an [ActionDialog]: the confirming one goes last and is filled, the others outlined. */
class DialogAction(
    val label: String,
    val onClick: () -> Unit,
    val destructive: Boolean = false,
    val busy: Boolean = false,
    val enabled: Boolean = true
)

/**
 * A dialog with an icon, headline, text and its actions as buttons, wrapping to more rows when they don't fit
 * (e.g. Return to login, Work offline, Reconnect). The last action is the confirming one.
 *
 * @param onDismissRequest Back and a tap outside; null keeps the dialog until an action is chosen
 */
@Composable
fun ActionDialog(
    icon: ImageVector,
    title: String,
    text: String,
    actions: List<DialogAction>,
    onDismissRequest: (() -> Unit)?,
    error: Boolean = false
) {
    val busy = actions.any { it.busy }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismissRequest?.invoke() },
        properties = DialogProperties(
            dismissOnBackPress = onDismissRequest != null && !busy,
            dismissOnClickOutside = onDismissRequest != null && !busy
        ),
        icon = { DialogIcon(icon, error) },
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                actions.forEachIndexed { index, action ->
                    val enabled = action.enabled && !(busy && !action.busy)
                    if (index == actions.lastIndex) {
                        ConfirmButton(action.label, action.onClick, enabled = enabled, destructive = action.destructive, busy = action.busy)
                    } else {
                        DismissButton(action.label, action.onClick, enabled = enabled, destructive = action.destructive, busy = action.busy)
                    }
                }
            }
        },
        modifier = Modifier.semantics { paneTitle = title }
    )
}

/**
 * The system bars of a full-screen dialog: its own window draws them over its page, and a dialog's window doesn't take
 * the activity's bar appearance, so their icons follow the theme here (dark icons on a light page). Call it first in the
 * dialog's content.
 */
@Composable
fun FullScreenDialogBars() {
    val view = LocalView.current
    val window = (view.parent as? DialogWindowProvider)?.window
    val light = MaterialTheme.colorScheme.surface.luminance() > 0.5f
    if (window != null) {
        SideEffect {
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = light
                isAppearanceLightNavigationBars = light
            }
        }
    }
}

/**
 * E · Full-screen form: × and the title at the top, outlined fields, and the action as a full-width button pinned at
 * the bottom above the keyboard (in thumb reach). Closing with changes asks first.
 *
 * @param hasChanges Something was edited: closing asks "Discard changes?"
 */
@Composable
fun FullScreenFormDialog(
    title: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    hasChanges: Boolean,
    confirmEnabled: Boolean = true,
    busy: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    var confirmDiscard by remember { mutableStateOf(false) }
    val close = { if (hasChanges) confirmDiscard = true else onDismiss() }
    Dialog(
        onDismissRequest = { if (!busy) close() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        FullScreenDialogBars()
        FormPage(
            title = title,
            navigationIcon = ImageVector.vectorResource(R.drawable.ic_close),
            navigationLabel = stringResource(R.string.content_description_close),
            onNavigate = close,
            confirmLabel = confirmLabel,
            onConfirm = onConfirm,
            confirmEnabled = confirmEnabled,
            busy = busy,
            content = content
        )
    }
    if (confirmDiscard) {
        ConfirmDialog(
            title = stringResource(R.string.title_discard_changes),
            text = stringResource(R.string.msg_discard_changes),
            confirmLabel = stringResource(R.string.button_discard),
            dismissLabel = stringResource(R.string.button_keep_editing),
            icon = ImageVector.vectorResource(R.drawable.ic_warning),
            destructive = true,
            onConfirm = onDismiss,
            onDismiss = { confirmDiscard = false }
        )
    }
}


/**
 * A full page with one task: a top bar (navigation and title; none when [title] is null), content that scrolls and one
 * full-width filled button at the bottom, which rides on the keyboard. The full-screen form dialogs and the welcome
 * wizard's pages are built on it.
 *
 * @param busy The button shows a loading indicator and the navigation is disabled (e.g. while saving)
 * @param confirmIcon Shown before the button's label
 * @param contentSpacing Space between the content's items (form fields need room for their floating labels)
 */
@Composable
fun FormPage(
    title: String?,
    confirmLabel: String,
    onConfirm: () -> Unit,
    navigationIcon: ImageVector? = null,
    navigationLabel: String? = null,
    onNavigate: () -> Unit = {},
    confirmEnabled: Boolean = true,
    busy: Boolean = false,
    confirmIcon: ImageVector? = null,
    contentSpacing: Dp = 22.dp,
    content: @Composable ColumnScope.() -> Unit
) {
    // Counted while on screen, so the activity's snackbars stand above the button (LocalFormPages)
    val pages = LocalFormPages.current
    DisposableEffect(pages) {
        pages?.let { it.intValue += 1 }
        onDispose { pages?.let { it.intValue -= 1 } }
    }
    Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxSize().semantics { title?.let { paneTitle = it } }) {
        // Safe drawing includes the keyboard, so the button stays above it
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            if (title != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 4.dp, end = 16.dp, top = 8.dp, bottom = 8.dp)
                ) {
                    if (navigationIcon != null) {
                        IconButton(onClick = onNavigate, enabled = !busy) {
                            Icon(navigationIcon, contentDescription = navigationLabel)
                        }
                    }
                    Text(
                        title,
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier
                            .padding(start = 8.dp)
                            .semantics { heading() }
                    )
                }
            }
            Column(
                verticalArrangement = Arrangement.spacedBy(contentSpacing),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                content = content
            )
            Button(
                onClick = onConfirm,
                enabled = confirmEnabled && !busy,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
                    .height(56.dp)
            ) {
                if (busy) {
                    LoadingIndicator(color = LocalContentColor.current, modifier = Modifier.size(24.dp))
                } else {
                    if (confirmIcon != null) {
                        Icon(confirmIcon, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                    }
                    Text(confirmLabel)
                }
            }
        }
    }
}

