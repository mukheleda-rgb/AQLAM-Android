package com.aqlam.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun MainActivity.LibraryScreen(
    model: LibraryViewModel,
    books: List<BookEntry>,
    arabic: Boolean,
    grid: Boolean,
    coverSize: Float,
    opacity: Float,
    onOpen: (BookEntry) -> Unit,
    onOptions: (BookEntry) -> Unit,
    onFavorite: (Set<String>) -> Unit,
    onShelf: (Boolean) -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    header: @Composable () -> Unit,
) {
    val labels = aqlamResources(arabic)
    val selection by model.selection.collectAsState()
    fun check(book: BookEntry, checked: Boolean) {
        model.setSelection(if (checked) selection + book.path else selection - book.path)
    }
    val bookItem: @Composable (BookEntry) -> Unit = { book ->
        Box {
            BookTile(book, grid, opacity, Modifier.fillMaxWidth(), {
                if (selection.isEmpty()) onOptions(book) else check(book, true)
            }) {
                if (selection.isEmpty()) onOpen(book) else check(book, book.path !in selection)
            }
            if (selection.isNotEmpty()) {
                Checkbox(
                    checked = book.path in selection,
                    onCheckedChange = { checked -> check(book, checked) },
                    modifier = Modifier.align(Alignment.TopEnd),
                )
            }
        }
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (selection.isNotEmpty()) {
            Text(labels.getString(R.string.local_ui_selected) + selection.size)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = { model.setSelection(books.map(BookEntry::path).toSet()) }) {
                    Text(labels.getString(R.string.local_ui_all))
                }
                TextButton(onClick = { model.setSelection(emptySet()) }) {
                    Text(labels.getString(R.string.local_ui_cancel))
                }
                TextButton(onClick = onDelete) { Text(labels.getString(R.string.local_ui_delete)) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = {
                    onFavorite(selection)
                    model.setSelection(emptySet())
                }) { Text(labels.getString(R.string.local_ui_favorite)) }
                TextButton(onClick = { onShelf(false) }) { Text(labels.getString(R.string.local_ui_add_to_shelf)) }
                TextButton(onClick = { onShelf(true) }) { Text(labels.getString(R.string.local_ui_move_to_shelf)) }
            }
        }
        if (grid) {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(coverSize.dp),
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) { header() }
                items(books, key = BookEntry::path) { book -> bookItem(book) }
            }
        } else {
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item { header() }
                items(books, key = BookEntry::path) { book -> bookItem(book) }
            }
        }
    }
}
