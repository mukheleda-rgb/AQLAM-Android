package com.aqlam.reader

import org.junit.Assert.*
import org.junit.Test

class AqlamViewModelsTest {
    private val first = BookEntry("/books/one.epub", "one.epub", 7L, 12L)
    private val second = BookEntry("/books/two.pdf", "two.pdf", 8L, 13L)

    @Test fun libraryRefreshAndRemovalReconcileOnlyExistingSelection() {
        val state = LibraryViewModel()
        val incoming = mutableListOf(first, second)
        state.setBooks(incoming)
        incoming.clear()
        assertEquals(listOf(first, second), state.books.value)
        state.setSelection(setOf(first.path, second.path))
        state.removeBooks(setOf(first.path))
        assertEquals(listOf(second), state.books.value)
        assertEquals(setOf(second.path), state.selection.value)
        state.setBooks(listOf(first))
        assertTrue(state.selection.value.isEmpty())
        state.setQuery("رواية")
        assertEquals("رواية", state.query.value)
    }

    @Test fun shelvesPublishNestedListsIndependentlyOfInputMutations() {
        val store = ShelvesViewModel()
        val paths = mutableListOf(first.path)
        val incoming = mutableListOf(Shelf("s1", "Favorite", paths))
        store.setShelves(incoming)
        paths += second.path
        incoming.clear()
        assertEquals(listOf(Shelf("s1", "Favorite", listOf(first.path))), store.shelves.value)
    }

    @Test fun homeReordersRecentsWithoutAffectingFavoritesOrThePinnedShelf() {
        val store = HomeViewModel()
        store.setRecent(listOf(first.path, second.path))
        store.setFavorites(setOf(first.path))
        store.setFavoriteShelf("s1")
        assertEquals(listOf(second.path, first.path), store.recordOpened(second.path))
        assertEquals(setOf(first.path), store.favorites.value)
        assertEquals("s1", store.favoriteShelf.value)
        store.setRecent(List(100) { "/books/$it.epub" })
        assertEquals(100, store.recordOpened(first.path).size)
        assertEquals(first.path, store.recent.value.first())
    }

    @Test fun invalidImportDoesNotPublishAndSuccessfulBatchesEachPublishOnce() {
        val store = DiscoverViewModel()
        store.onBooksImported(0)
        store.onBooksImported(-1)
        assertEquals(0L, store.importEpoch.value)
        store.onBooksImported(5)
        store.onBooksImported()
        assertEquals(2L, store.importEpoch.value)
    }

    @Test fun readerTracksOriginAndClearsPreviousAnchorWhenOpeningDifferentBook() {
        val store = ReaderViewModel()
        store.setAnchor(4)
        assertNull(store.anchor.value)
        store.openBook(first, originPage = 2)
        store.setAnchor(40)
        val updated = first.copy(size = 8L)
        store.openBook(updated)
        assertEquals(updated, store.book.value)
        assertEquals(40, store.anchor.value)
        store.openBook(second, originPage = 3)
        assertEquals(second, store.book.value)
        assertNull(store.anchor.value)
        store.setAnchor(-10)
        assertEquals(0, store.anchor.value)
        store.closeBook()
        assertNull(store.book.value)
        assertNull(store.anchor.value)
        assertEquals(3, store.originPage.value)
    }

    @Test fun settingsSearchMaintainsTheExactTextTyped() {
        val store = SettingsViewModel()
        store.setQuery("  الصفحة ")
        assertEquals("  الصفحة ", store.query.value)
    }
}
