package com.aqlam.reader

internal enum class BuiltInBackground(val id: String) {
    BLUE("blue"),
    WAVES("waves"),
    ARCS("arcs");

    companion object {
        const val PREFERENCE = "bundledBackground"
        const val CUSTOM = "custom"

        fun valid(value: String): Boolean = value == CUSTOM || entries.any { it.id == value }

        fun resolve(saved: String?, hasLegacySelection: Boolean): BuiltInBackground? = when {
            saved == CUSTOM -> null
            saved != null -> entries.firstOrNull { it.id == saved }
                ?: if (hasLegacySelection) null else BLUE
            hasLegacySelection -> null
            else -> BLUE
        }
    }
}

internal enum class BackgroundFilter(val id: String, val degrees: Float = 0f) {
    ORIGINAL("original"),
    TEAL("teal", -55f),
    VIOLET("violet", 50f),
    WARM("warm", 158f),
    MONO("mono");

    companion object {
        const val PREFERENCE = "bundledBackgroundFilter"

        fun resolve(saved: String?): BackgroundFilter =
            entries.firstOrNull { it.id == saved } ?: ORIGINAL
    }
}
