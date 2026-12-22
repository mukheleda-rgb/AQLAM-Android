package com.aqlam.reader

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp

@Composable
internal fun MainActivity.AqlamTabBar(
    tabs: List<String>, selected: Int, glass: Boolean, arabic: Boolean, bottom: Boolean,
    onSelect: (Int) -> Unit,
) {
    val surface = MaterialTheme.colorScheme.surface
    val background = if (glass) surface.copy(alpha = .72f) else surface
    if (bottom) {
        NavigationBar(
            modifier = Modifier.fillMaxWidth(),
            containerColor = background,
            windowInsets = WindowInsets(0, 0, 0, 0),
        ) {
            tabs.forEachIndexed { index, label ->
                NavigationBarItem(
                    selected = selected == index,
                    onClick = { onSelect(index) },
                    icon = { TabGlyph(index, label) },
                    label = { Text(label, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    alwaysShowLabel = true,
                )
            }
        }
    } else {
        TabRow(
            selectedTabIndex = selected,
            modifier = Modifier.fillMaxWidth(),
            containerColor = background,
        ) {
            tabs.forEachIndexed { index, label ->
                Tab(selected = selected == index, onClick = { onSelect(index) },
                    icon = { TabGlyph(index, label) },
                    text = { Text(label, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) })
            }
        }
    }
}
