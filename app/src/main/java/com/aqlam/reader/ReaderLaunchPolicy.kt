package com.aqlam.reader

import android.content.Intent
import android.util.Log

/** Widget/deep launch may select only an item already found by the app's own index. */
internal object ReaderLaunchPolicy {
    const val EXTRA_OPEN_BOOK = "open_book"
    private const val MAX_PATH_CHARS = 4_096

    fun requestedPath(intent: Intent?): String? {
        val raw = try {
            intent?.getStringExtra(EXTRA_OPEN_BOOK)
        } catch (_: RuntimeException) {
            // Log only the event, never the caller’s extras or paths.
            Log.w("AQLAM", "Ignored a malformed reader launch request")
            null
        }
        return raw?.takeIf(::validPath)
    }

    fun match(requested: String?, indexedPaths: Collection<String>): String? {
        if (requested == null || !validPath(requested)) return null
        // Do not canonicalize, URI-decode, or probe any caller-supplied path.
        return requested.takeIf { it in indexedPaths }
    }

    fun validPath(path: String): Boolean {
        if (path.length !in 2..MAX_PATH_CHARS || path[0] != '/' || path.last() == '/') return false
        if (path.any { Character.isISOControl(it) || it == '\\' }) return false
        return path.drop(1).split('/').none { it.isEmpty() || it == "." || it == ".." }
    }
}
