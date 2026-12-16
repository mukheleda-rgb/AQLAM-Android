package com.aqlam.reader

/** A single immutable snapshot of title and author overrides, shared by cards, shelves and search. */
internal data class BookLabels(
    val titles: Map<String, String> = emptyMap(),
    val authors: Map<String, String> = emptyMap()
) {
    fun displayTitle(path: String, fileName: String): String = titles[path]?.ifBlank { fileName } ?: fileName

    fun author(path: String): String = authors[path].orEmpty()

    companion object {
        fun fromPreferences(settings: Map<String, *>): BookLabels {
            val titles = mutableMapOf<String, String>()
            val authors = mutableMapOf<String, String>()
            settings.forEach { (key, value) ->
                if (value is String && value.isNotBlank()) {
                    when {
                        key.startsWith("title:") -> titles[key.removePrefix("title:")] = value
                        key.startsWith("author:") -> authors[key.removePrefix("author:")] = value
                    }
                }
            }
            return BookLabels(titles.toMap(), authors.toMap())
        }
    }
}
