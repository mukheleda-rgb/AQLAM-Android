package com.aqlam.reader

internal data class DiscoverCategory(val id: String, val ar: String, val en: String, val subject: String)

internal object DiscoverRotation {
    val categories = listOf(
        DiscoverCategory("fiction", "الروايات والأدب", "Fiction & literature", "fiction"),
        DiscoverCategory("history", "التاريخ والحضارات", "History", "history"),
        DiscoverCategory("science", "العلوم والطبيعة", "Science & nature", "science"),
        DiscoverCategory("religion", "الدين والفكر", "Religion & thought", "religion"),
        DiscoverCategory("technology", "التقنية والهندسة", "Technology", "technology"),
        DiscoverCategory("philosophy", "الفلسفة وعلم النفس", "Philosophy", "philosophy"),
        DiscoverCategory("biography", "السير والتراجم", "Biography", "biography"),
        DiscoverCategory("business", "الاقتصاد وتطوير الذات", "Business & personal growth", "business"),
        DiscoverCategory("free", "الكتب المجانية", "Free books", "fiction"),
    )
    val defaults = setOf("fiction", "history", "science", "religion", "free")
    fun validSelection(ids: Set<String>): Set<String> =
        ids.intersect(categories.map { it.id }.toSet()).ifEmpty { defaults }

    fun nextRevision(value: Int): Int = if (value == Int.MAX_VALUE) 0 else value + 1

    fun <T> rotate(items: List<T>, day: Long, revision: Int): List<T> {
        if (items.isEmpty()) return emptyList()
        val start = Math.floorMod(day + revision.toLong(), items.size.toLong()).toInt()
        return items.drop(start) + items.take(start)
    }

    fun <T> daily(
        pools: List<List<T>>, day: Long, revision: Int, key: (T) -> String, limit: Int = 16
    ): List<T> {
        if (limit <= 0) return emptyList()
        val rotated = pools.map { rotate(it, day, revision) }
        val result = linkedMapOf<String, T>()
        for (index in 0 until (rotated.maxOfOrNull { it.size } ?: 0)) {
            for (pool in rotated) {
                pool.getOrNull(index)?.let { result.putIfAbsent(key(it), it) }
                if (result.size >= limit) return result.values.toList()
            }
        }
        return result.values.toList()
    }
}
