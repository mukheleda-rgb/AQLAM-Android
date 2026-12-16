package com.aqlam.reader

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

/** Uses the pager column's existing spacing, including between individual settings sections. */
@Composable
internal fun SettingsScreen(
    query: String,
    onQueryChanged: (String) -> Unit,
    arabic: Boolean,
    content: @Composable (Set<SettingsSectionKey>) -> Unit,
) {
    val labels = aqlamResources(arabic)
    val sections = remember(query) { SettingsSearch.matches(query) }
    Text(labels.getString(R.string.settings_title), style = MaterialTheme.typography.headlineSmall)
    Text(labels.getString(R.string.settings_subtitle), style = MaterialTheme.typography.bodySmall)
    SettingsSearchField(query, onQueryChanged, arabic)
    if (sections.isEmpty()) {
        Text(labels.getString(R.string.settings_search_empty), style = MaterialTheme.typography.bodyMedium)
    }
    content(sections)
}
