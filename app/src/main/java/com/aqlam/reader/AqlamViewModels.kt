package com.aqlam.reader

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

internal class LibraryViewModel : ViewModel() {
    private val mutableBooks = MutableStateFlow<List<BookEntry>>(emptyList())
    private val mutableSelection = MutableStateFlow<Set<String>>(emptySet())
    private val mutableQuery = MutableStateFlow("")
    val books: StateFlow<List<BookEntry>> = mutableBooks.asStateFlow()
    val selection: StateFlow<Set<String>> = mutableSelection.asStateFlow()
    val query: StateFlow<String> = mutableQuery.asStateFlow()

    fun setBooks(value: List<BookEntry>) {
        val snapshot = value.toList()
        mutableBooks.value = snapshot
        if (mutableSelection.value.isNotEmpty()) {
            val existing = snapshot.mapTo(HashSet()) { it.path }
            mutableSelection.update { it.intersect(existing) }
        }
    }

    fun removeBooks(paths: Set<String>) {
        if (paths.isEmpty()) return
        mutableBooks.update { books -> books.filterNot { it.path in paths } }
        mutableSelection.update { it - paths }
    }

    fun setSelection(paths: Set<String>) {
        mutableSelection.value = paths.toSet()
    }

    fun setQuery(value: String) {
        mutableQuery.value = value
    }
}

internal class ShelvesViewModel : ViewModel() {
    private val mutableShelves = MutableStateFlow<List<Shelf>>(emptyList())
    val shelves: StateFlow<List<Shelf>> = mutableShelves.asStateFlow()

    fun setShelves(value: List<Shelf>) {
        mutableShelves.value = value.map { it.copy(paths = it.paths.toList()) }
    }
}

internal class HomeViewModel : ViewModel() {
    private val mutableRecent = MutableStateFlow<List<String>>(emptyList())
    private val mutableFavorites = MutableStateFlow<Set<String>>(emptySet())
    private val mutableFavoriteShelf = MutableStateFlow("")
    val recent: StateFlow<List<String>> = mutableRecent.asStateFlow()
    val favorites: StateFlow<Set<String>> = mutableFavorites.asStateFlow()
    val favoriteShelf: StateFlow<String> = mutableFavoriteShelf.asStateFlow()

    fun setRecent(value: List<String>) {
        mutableRecent.value = value.toList()
    }

    fun recordOpened(path: String): List<String> {
        if (path.isNotBlank()) mutableRecent.update { recent ->
            (listOf(path) + recent.filterNot { it == path }).take(MAX_RECENT)
        }
        return mutableRecent.value
    }

    fun setFavorites(value: Set<String>) {
        mutableFavorites.value = value.toSet()
    }

    fun setFavoriteShelf(value: String) {
        mutableFavoriteShelf.value = value
    }

    private companion object {
        const val MAX_RECENT = 100
    }
}

internal class SettingsViewModel : ViewModel() {
    private val mutableQuery = MutableStateFlow("")
    val query: StateFlow<String> = mutableQuery.asStateFlow()

    fun setQuery(value: String) {
        mutableQuery.value = value
    }
}

internal class DiscoverViewModel : ViewModel() {
    private val mutableImportEpoch = MutableStateFlow(0L)
    val importEpoch: StateFlow<Long> = mutableImportEpoch.asStateFlow()

    fun onBooksImported(count: Int = 1) {
        if (count > 0) mutableImportEpoch.update { it + 1 }
    }
}

internal class ReaderViewModel : ViewModel() {
    private val mutableBook = MutableStateFlow<BookEntry?>(null)
    private val mutableAnchor = MutableStateFlow<Int?>(null)
    private val mutableOriginPage = MutableStateFlow(0)
    val book: StateFlow<BookEntry?> = mutableBook.asStateFlow()
    val anchor: StateFlow<Int?> = mutableAnchor.asStateFlow()
    val originPage: StateFlow<Int> = mutableOriginPage.asStateFlow()

    fun openBook(value: BookEntry, originPage: Int? = null) {
        if (value.path != mutableBook.value?.path) mutableAnchor.value = null
        originPage?.let(::setOriginPage)
        mutableBook.value = value
    }

    fun closeBook() {
        mutableBook.value = null
        mutableAnchor.value = null
    }

    fun setAnchor(offset: Int?) {
        mutableAnchor.value = offset?.coerceAtLeast(0).takeIf { mutableBook.value != null }
    }

    fun setOriginPage(index: Int) {
        mutableOriginPage.value = index.coerceAtLeast(0)
    }
}
