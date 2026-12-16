package com.aqlam.reader

import android.content.SharedPreferences
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.lang.reflect.Proxy
import java.nio.file.Files
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class FullBackupTest {
    private fun metadata(version: Int): JSONObject = JSONObject().put("version", version)
        .put("mira", JSONObject().put("theme", 4))
        .put("reading", JSONObject().put("/book", 12))
        .put("reading_stats", JSONObject().put("2026-12-16", 13))
        .apply {
            if (version == 2) {
                val entries = JSONArray().put(JSONObject().put("path", "/old/A.epub")
                    .put("contentId", "sha256-v1:" + "a".repeat(64)).put("size", 3).put("modified", 4))
                put("format", "aqlam-local-backup")
                put("book_identity_v1", JSONObject().put("entries",
                    JSONObject().put("type", "s").put("value", entries.toString())))
            }
        }

    private fun zip(meta: JSONObject, vararg extra: Pair<String, String>): ByteArray =
        ByteArrayOutputStream().let { out ->
            ZipOutputStream(out).use { archive ->
                (listOf("metadata.json" to meta.toString()) + extra).forEach { (path, value) ->
                    archive.putNextEntry(ZipEntry(path))
                    archive.write(value.toByteArray())
                    archive.closeEntry()
                }
            }
            out.toByteArray()
        }

    private fun <T> temp(action: (File) -> T): T {
        val dir = Files.createTempDirectory("aqlam-full-backup-test").toFile()
        return try { action(dir) } finally { dir.deleteRecursively() }
    }

    @Test fun validatesAndStagesV1AndV2WithoutTouchingLiveAssets() {
        for (version in 1..2) temp { dir ->
            val data = zip(metadata(version), "assets/bg1" to "test-image", "assets/fonts/font_1.otf" to "test-font")
            val input = BufferedInputStream(ByteArrayInputStream(data))
            assertTrue(FullBackup.isZip(input))
            val staged = FullBackup.stageArchive(dir, input)
            assertEquals(listOf("bg1", "fonts/font_1.otf"), staged.assets)
            assertEquals(4, staged.metadata.settings["theme"])
            assertEquals(12, staged.metadata.reading["/book"])
            assertEquals(13, staged.metadata.statistics["2026-12-16"])
            assertEquals(version == 2, "entries" in staged.metadata.identities)
            assertEquals("test-image", File(dir, "new/bg1").readText())
        }
    }

    @Test fun rejectsNonAssetsAndTruncatedZip() {
        temp { dir ->
            val bad = zip(metadata(2), "assets/../books/novel.epub" to "Not a backed-up asset")
            assertThrows(IllegalArgumentException::class.java) { FullBackup.stageArchive(dir, bad.inputStream()) }
        }
        temp { dir ->
            val complete = zip(metadata(2), "assets/bg1" to "image")
            val truncated = complete.copyOf(complete.size - 16)
            assertThrows(java.util.zip.ZipException::class.java) {
                FullBackup.stageArchive(dir, truncated.inputStream())
            }
        }
    }

    @Test fun rejectsCorruptZipEntryEvenWhenCentralDirectoryIsValid() {
        val marker = "CRC-test-asset".toByteArray()
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("metadata.json"))
            zip.write(metadata(2).toString().toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("assets/bg0").apply {
                method = ZipEntry.STORED
                size = marker.size.toLong()
                compressedSize = size
                crc = CRC32().apply { update(marker) }.value
            })
            zip.write(marker)
            zip.closeEntry()
        }
        val corrupt = out.toByteArray()
        val payload = (0..corrupt.size - marker.size).first { pos ->
            marker.indices.all { corrupt[pos + it] == marker[it] }
        }
        corrupt[payload] = 'X'.code.toByte()
        temp { dir ->
            assertThrows(IllegalArgumentException::class.java) {
                FullBackup.stageArchive(dir, corrupt.inputStream())
            }
        }
    }

    @Test fun validatesLegacyJsonBeforeAnyWriteAndRejectsCorruptIdentityEvenWhenOtherGroupsAreValid() {
        val json = """{"version":1,"shelves":[],"favorites":["/old/A.epub"],"recent":[]}"""
        val input = BufferedInputStream(json.byteInputStream())
        assertFalse(FullBackup.isZip(input))
        assertEquals(setOf("/old/A.epub"), BackupRestore.read(input).settings["favorites"])

        val broken = metadata(2)
        broken.getJSONObject("book_identity_v1").put("entries", "invalid registry")
        assertThrows(Exception::class.java) { BackupRestore.parseArchive(broken.toString()) }
        val wrongType = metadata(1)
        wrongType.getJSONObject("reading").put("readerPaper", true)
        assertThrows(IllegalArgumentException::class.java) { BackupRestore.parseArchive(wrongType.toString()) }
    }

    @Test fun rollbackRestoresAttemptedKeysAndKeepsOtherExistingPrefs() {
        val read = FakePreferences(mutableMapOf("book" to 5, "untouched" to "hello"))
        val stats = FakePreferences(mutableMapOf("2026-12-16" to 8), failFirstCommit = true)
        val settings = FakePreferences(mutableMapOf("theme" to 2))
        val payload = BackupRestore.Payload(
            mapOf("book" to 9, "fresh" to true), mapOf("2026-12-16" to 29), mapOf("theme" to 4),
        )
        val changes = BackupRestore.prepare(payload, read.store, stats.store, settings.store)
        assertEquals(0, read.commits)
        val logged = mutableListOf<String>()
        assertThrows(IllegalStateException::class.java) {
            BackupRestore.commit(changes) { message, _ -> logged += message }
        }
        assertEquals(mapOf("book" to 5, "untouched" to "hello"), read.values)
        assertEquals(mapOf("2026-12-16" to 8), stats.values)
        assertEquals(mapOf("theme" to 2), settings.values)
        assertTrue(logged.any { "rolling back" in it })
        assertEquals(0, settings.commits)
    }

    private class FakePreferences(val values: MutableMap<String, Any>, val failFirstCommit: Boolean = false) {
        var commits = 0
        private fun editor(): SharedPreferences.Editor {
            val writes = linkedMapOf<String, Any?>()
            val type = SharedPreferences.Editor::class.java
            return type.cast(Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { proxy, method, args ->
                when {
                    method.name == "commit" -> {
                        commits++
                        writes.forEach { (k, v) -> if (v == null) values.remove(k) else values[k] = v }
                        !(failFirstCommit && commits == 1)
                    }
                    method.name.startsWith("put") -> { writes[args[0] as String] = args[1]; proxy }
                    method.name == "remove" -> { writes[args[0] as String] = null; proxy }
                    else -> error("Unexpected editor call: " + method.name)
                }
            })
        }

        val store: SharedPreferences = SharedPreferences::class.java.let { type ->
            type.cast(Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, _ ->
                when (method.name) {
                    "getAll" -> values.toMap()
                    "edit" -> editor()
                    else -> error("Unexpected preferences call: " + method.name)
                }
            })
        }
    }
}
