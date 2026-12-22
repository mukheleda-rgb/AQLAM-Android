package com.aqlam.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun MainActivity.HomeScreen(
    model: HomeViewModel,
    arabic: Boolean,
    books: List<BookEntry>,
    shelves: List<Shelf>,
    sections: List<String>,
    hiddenSections: Set<String>,
    opacity: Float,
    onOpen: (BookEntry) -> Unit,
    onOptions: (BookEntry) -> Unit,
    stats: @Composable () -> Unit,
) {
    val labels = aqlamResources(arabic)
    val favorites by model.favorites.collectAsState()
    val recent by model.recent.collectAsState()
    val favoriteShelf by model.favoriteShelf.collectAsState()
    val byPath = remember(books) { books.associateBy(BookEntry::path) }
    val current = recent.firstNotNullOfOrNull { byPath[it] }
    val pinned = shelves.firstOrNull { it.id == favoriteShelf }
    val recentlyAdded = remember(books) { RecentBooksPolicy.latest(books) }
    sections.filterNot { it in hiddenSections }.forEach { section ->
        key(section) {
            when (section) {
                "stats" -> stats()
                "current" -> {
                    Text(labels.getString(R.string.local_ui_continue_reading), style = MaterialTheme.typography.titleLarge)
                    if (current != null) {
                        BookTile(current, false, opacity, Modifier.fillMaxWidth(), { onOptions(current) }) {
                            onOpen(current)
                        }
                        val page = repositories.books.progress(current.path).page
                        Text(labels.getString(R.string.local_ui_last_page) + (page + 1))
                    } else {
                        Text(labels.getString(R.string.local_ui_open_a_book_to_begin))
                    }
                }
                "recent" -> HomeBookRow(labels.getString(R.string.local_ui_recently_read),
                    recent.mapNotNull { byPath[it] }, arabic, opacity, onOpen, onOptions)
                "added" -> HomeBookRow(
                    if (arabic) "آخر الكتب المضافة" else "Recently added",
                    recentlyAdded, arabic, opacity, onOpen, onOptions,
                )
                "favorites" -> HomeBookRow(labels.getString(R.string.local_ui_favorites),
                    books.filter { it.path in favorites }, arabic, opacity, onOpen, onOptions)
                "shelf" -> {
                    val title = labels.getString(R.string.local_ui_favorite_shelf_2) + (pinned?.let { " • " + it.name } ?: "")
                    HomeBookRow(title, pinned?.paths?.mapNotNull { byPath[it] }.orEmpty(), arabic, opacity, onOpen, onOptions)
                }
            }
            HorizontalDivider()
        }
    }
}

@Composable
private fun MainActivity.HomeBookRow(
    title: String,
    books: List<BookEntry>,
    arabic: Boolean,
    opacity: Float,
    onOpen: (BookEntry) -> Unit,
    onOptions: (BookEntry) -> Unit,
) {
    HorizontalDivider(Modifier.padding(vertical = 6.dp))
    Text(title, style = MaterialTheme.typography.titleLarge)
    if (books.isEmpty()) {
        Text(if (arabic) "لا توجد كتب هنا بعد" else "No books yet", style = MaterialTheme.typography.bodySmall)
    } else {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(books, key = BookEntry::path) { book ->
                BookTile(book, true, opacity, Modifier.width(120.dp), { onOptions(book) }) { onOpen(book) }
            }
        }
    }
}
