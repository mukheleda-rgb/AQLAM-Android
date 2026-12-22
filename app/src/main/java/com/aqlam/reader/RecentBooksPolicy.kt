package com.aqlam.reader

internal object RecentBooksPolicy {
    fun addedTime(previousAdded: Long?, previousModified: Long?, now: Long): Long {
        return previousAdded?.takeIf { it > 0 } ?: previousModified?.takeIf { it > 0 } ?: now
    }

    fun latest(books: List<BookEntry>, limit: Int = 30): List<BookEntry> {
        return books.sortedWith(
            compareByDescending<BookEntry> { it.addedAt }
                .thenByDescending { it.modified }
                .thenBy { it.path },
        ).take(limit.coerceAtLeast(0))
    }
}
