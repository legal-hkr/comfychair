package sh.hnet.comfychair.ui.components.shared

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * Scrolling for a long group of an Expressive menu (`DropdownMenuPopup` doesn't scroll by itself), given as that `DropdownMenuGroup`'s `modifier`, as in the family's other apps (Dialer's and Contacts' `menuScroll`): the group scrolls its items inside its own shape and is never taller than the menu. Not around the whole menu: there a long group was as tall as all its items, and Compose hit-tests a clip by a path with a 0.01 px square through Skia's path ops, which drop it from 8192 px into the group on, so every item below that took no taps (Contacts' countries from the 58th on). In a menu of several groups, the long group stands in a `Box(Modifier.weight(1f, fill = false))` (the menu's content is a column), so it scrolls in what the other groups leave: the weight can't go on the group itself, which puts its modifier on its inner column.
 */
@Composable
fun Modifier.menuScroll(): Modifier = verticalScroll(rememberScrollState())
