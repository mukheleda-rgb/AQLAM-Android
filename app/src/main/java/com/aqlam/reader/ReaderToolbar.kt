package com.aqlam.reader

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp

internal data class ReaderToolbarAction(
    val label: String,
    val onClick: () -> Unit,
    val enabled: Boolean = true,
)

private enum class ReaderMenu { NAVIGATION, APPEARANCE, MORE }

@Composable
internal fun ReaderToolbar(
    tint: Color,
    navigationLabel: String,
    appearanceLabel: String,
    searchLabel: String,
    moreLabel: String,
    navigation: List<ReaderToolbarAction>,
    appearance: List<ReaderToolbarAction>,
    more: List<ReaderToolbarAction>,
    onSearch: () -> Unit,
    modifier: Modifier = Modifier,
    searchEnabled: Boolean = true,
    menuContainer: Color = Color.Unspecified,
) {
    var currentMenu by remember { mutableStateOf<ReaderMenu?>(null) }
    val customMenu = menuContainer != Color.Unspecified
    val container = if (customMenu) menuContainer else MaterialTheme.colorScheme.surfaceContainer
    val menuInk = if (customMenu) tint else MaterialTheme.colorScheme.onSurface
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ReaderMenuButton(
            R.drawable.ic_reader_navigation, navigationLabel, tint, navigation, menuInk, container,
            currentMenu == ReaderMenu.NAVIGATION, { currentMenu = ReaderMenu.NAVIGATION },
            { currentMenu = null },
        )
        ReaderMenuButton(
            R.drawable.ic_reader_appearance, appearanceLabel, tint, appearance, menuInk, container,
            currentMenu == ReaderMenu.APPEARANCE, { currentMenu = ReaderMenu.APPEARANCE },
            { currentMenu = null },
        )
        ReaderToolbarIcon(R.drawable.ic_reader_search, searchLabel, tint, searchEnabled) {
            currentMenu = null
            onSearch()
        }
        ReaderMenuButton(
            R.drawable.ic_reader_more, moreLabel, tint, more, menuInk, container,
            currentMenu == ReaderMenu.MORE, { currentMenu = ReaderMenu.MORE },
            { currentMenu = null },
        )
    }
}

@Composable
private fun ReaderMenuButton(
    @DrawableRes icon: Int,
    label: String,
    tint: Color,
    actions: List<ReaderToolbarAction>,
    menuInk: Color,
    menuContainer: Color,
    expanded: Boolean,
    onOpen: () -> Unit,
    onClose: () -> Unit,
) {
    Box {
        ReaderToolbarIcon(icon, label, tint, actions.isNotEmpty(), onOpen)
        DropdownMenu(
            expanded = expanded && actions.isNotEmpty(),
            onDismissRequest = onClose,
            modifier = Modifier.heightIn(max = 360.dp),
            containerColor = menuContainer,
        ) {
            actions.forEach { action ->
                DropdownMenuItem(
                    text = { Text(action.label, color = if (action.enabled) menuInk else menuInk.copy(alpha = .38f)) },
                    enabled = action.enabled,
                    onClick = {
                        onClose()
                        action.onClick()
                    },
                )
            }
        }
    }
}

@Composable
private fun ReaderToolbarIcon(
    @DrawableRes icon: Int,
    label: String,
    tint: Color,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick, modifier = Modifier.size(48.dp), enabled = enabled) {
        Icon(
            painter = painterResource(icon),
            contentDescription = label,
            modifier = Modifier.size(24.dp),
            tint = if (enabled) tint else tint.copy(alpha = .38f),
        )
    }
}
