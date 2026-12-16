package com.aqlam.reader

import android.content.Context
import android.util.Log
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** A portable local library backup: preferences and app-created assets, never any book files. */
internal object FullBackup {
    private const val MAX_TOTAL = 300_000_000L
    private const val MAX_FILE = 35_000_000L
    private const val MAX_ZIP_BYTES = 315_000_000L
    private const val MAX_ENTRIES = 5_000
    private const val METADATA = "metadata.json"
    private const val ASSETS = "assets/"
    private const val TAG = "AQLAM"
    private val bg = Regex("bg[0-7]")
    private val font = Regex("fonts/[a-zA-Z0-9_-]{1,100}\\.otf")
    private val cover = Regex("covers/[a-f0-9]{64}\\.jpg")

    internal fun allowed(name: String): Boolean =
        bg.matches(name) || name == "custom-font.otf" || font.matches(name) || cover.matches(name)

    private fun prefs(context: Context, group: String) = context.getSharedPreferences(group, Context.MODE_PRIVATE)

    @Synchronized
    fun write(context: Context, output: OutputStream) {
        try {
            val encoded = BackupRestore.archiveMetadata(prefs(context, "reading"), prefs(context, "reading_stats"),
                prefs(context, "mira"), prefs(context, BackupRestore.IDENTITY_PREFS)).toString()
            val metadata = encoded.toByteArray(Charsets.UTF_8)
            require(metadata.size <= MAX_FILE)
            // Never create a backup that our restore path would reject on metadata validation.
            BackupRestore.parseArchive(encoded)
            val home = context.filesDir.canonicalFile
            val allowedFiles = (home.listFiles().orEmpty().asSequence() + sequenceOf("fonts", "covers").flatMap { dir ->
                val subdir = File(home, dir)
                require(subdir.canonicalFile == subdir.absoluteFile) { "Unexpected asset directory path" }
                subdir.listFiles().orEmpty().asSequence()
            }).filter { it.isFile }.map { it.relativeTo(home).invariantSeparatorsPath }
                .filter(::allowed).sorted().toList()
            require(allowedFiles.size < MAX_ENTRIES)
            val candidates = allowedFiles.map { path -> path to safeAsset(home, path) }
            require(candidates.all { (_, file) -> file.length() <= MAX_FILE })
            require(metadata.size.toLong() + candidates.sumOf { (_, file) -> file.length() } <= MAX_TOTAL)
            ZipOutputStream(output).use { zip ->
                zip.putNextEntry(ZipEntry(METADATA))
                zip.write(metadata)
                zip.closeEntry()
                var remaining = MAX_TOTAL - metadata.size
                candidates.forEach { (path, file) ->
                    zip.putNextEntry(ZipEntry(ASSETS + path))
                    val written = file.inputStream().use { copyBounded(it, zip, minOf(MAX_FILE, remaining)) }
                    remaining -= written
                    zip.closeEntry()
                }
            }
        } catch (failure: Exception) {
            Log.w(TAG, "Could not write AQLAM local backup", failure)
            throw failure
        }
    }

    @Synchronized
    fun restore(context: Context, input: InputStream) {
        val home = context.filesDir.canonicalFile
        val changes: (BackupRestore.Payload) -> List<BackupRestore.Change> = { payload ->
            BackupRestore.prepare(
                payload, prefs(context, "reading"), prefs(context, "reading_stats"), prefs(context, "mira"),
                prefs(context, BackupRestore.IDENTITY_PREFS),
            )
        }
        try {
            BufferedInputStream(input).use { buffered ->
                if (!isZip(buffered)) {
                    BackupRestore.commit(changes(BackupRestore.read(buffered)))
                    return
                }
                applyArchive(context.cacheDir, home, buffered, changes)
            }
        } catch (failure: Exception) {
            Log.w(TAG, "Could not restore AQLAM local backup", failure)
            throw failure
        }
    }

    internal fun isZip(input: BufferedInputStream): Boolean {
        input.mark(4)
        val first = input.read()
        val second = input.read()
        val third = input.read()
        val fourth = input.read()
        input.reset()
        return first == 0x50 && second == 0x4B &&
            (third == 3 && fourth == 4 || third == 5 && fourth == 6)
    }

    internal data class StagedArchive(val metadata: BackupRestore.Payload, val assets: List<String>)

    /**
     * Spool and inspect the ZIP central directory, then measure every extracted entry and verify its CRC.
     * This rejects truncated ZIPs and duplicate names instead of accepting a parsed prefix.
     */
    internal fun stageArchive(cache: File, input: InputStream): StagedArchive {
        val packed = File(cache, "archive.zip")
        packed.outputStream().use { copyBounded(input, it, MAX_ZIP_BYTES) }
        val staged = File(cache, "new").also { check(it.mkdirs()) }
        var total = 0L
        val names = mutableSetOf<String>()
        val assets = mutableListOf<String>()
        ZipFile(packed).use { zip ->
            require(zip.size() in 1..MAX_ENTRIES) { "Invalid backup entry count" }
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                val name = entry.name
                require(!entry.isDirectory && names.add(name)) { "Duplicate or directory backup entry" }
                val relative = if (name == METADATA) METADATA else {
                    require(name.startsWith(ASSETS)) { "Unexpected ZIP entry" }
                    name.removePrefix(ASSETS).also { require(allowed(it)) { "Invalid asset path" }; assets.add(it) }
                }
                require(entry.size in 0..minOf(MAX_FILE, MAX_TOTAL - total)) { "Asset size outside backup limits" }
                val dest = File(staged, relative)
                ensureParent(dest)
                val crc = CRC32()
                val written = zip.getInputStream(entry).use { source ->
                    dest.outputStream().use { target ->
                        copyBounded(source, target, minOf(MAX_FILE, MAX_TOTAL - total), crc)
                    }
                }
                require(written == entry.size && crc.value == entry.crc) { "Backup entry checksum mismatch" }
                total += written
            }
        }
        require(METADATA in names) { "Missing backup metadata" }
        val metadata = File(staged, METADATA).inputStream().use { source ->
            StageOneLogic.strictUtf8(StageOneLogic.readBytes(source, MAX_FILE.toInt()))
        }
        return StagedArchive(BackupRestore.parseArchive(metadata), assets)
    }

    private fun applyArchive(
        cache: File, home: File, input: InputStream, changes: (BackupRestore.Payload) -> List<BackupRestore.Change>,
    ) {
        val stage = File(cache, "restore-" + UUID.randomUUID()).also { check(it.mkdirs()) }
        var preserveRecovery = false
        val applied = mutableListOf<Pair<String, Boolean>>()
        try {
            val payload = stageArchive(stage, input)
            val prepared = changes(payload.metadata)
            val old = File(stage, "originals").also { check(it.mkdirs()) }
            val staged = File(stage, "new")
            // Capture *all* old assets before the first write to the live library.
            val originals = payload.assets.map { path ->
                val destination = safeAsset(home, path)
                val existed = destination.exists()
                if (existed) {
                    require(destination.isFile && destination.length() <= MAX_FILE)
                    val saved = File(old, path)
                    ensureParent(saved)
                    destination.inputStream().use { source ->
                        saved.outputStream().use { copyBounded(source, it, MAX_FILE) }
                    }
                }
                path to existed
            }
            originals.forEach { item ->
                val path = item.first
                atomicCopy(File(staged, path), safeAsset(home, path))
                applied.add(item)
            }
            BackupRestore.commit(prepared)
        } catch (failure: Exception) {
            if (applied.isNotEmpty()) Log.w(TAG, "Restore failed; rolling back assets", failure)
            applied.asReversed().forEach { (path, existed) ->
                try {
                    val destination = safeAsset(home, path)
                    if (existed) atomicCopy(File(File(stage, "originals"), path), destination)
                    else Files.deleteIfExists(destination.toPath())
                } catch (rollback: Exception) {
                    preserveRecovery = true
                    Log.w(TAG, "Restore asset rollback failed; retaining recovery files", rollback)
                    failure.addSuppressed(rollback)
                }
            }
            throw failure
        } finally {
            if (!preserveRecovery && !stage.deleteRecursively()) Log.w(TAG, "Could not remove backup staging files")
        }
    }

    private fun safeAsset(home: File, relative: String): File {
        require(allowed(relative))
        val file = File(home, relative).absoluteFile
        require(file.canonicalFile == file && file.path.startsWith(home.path + File.separator)) { "Unsafe asset path" }
        return file
    }

    private fun ensureParent(file: File) {
        val parent = requireNotNull(file.parentFile)
        check(parent.isDirectory || parent.mkdirs())
    }

    /** Replace atomically on the same filesystem; failed replacement cannot truncate the original. */
    private fun atomicCopy(source: File, target: File) {
        ensureParent(target)
        val temp = File.createTempFile(".aqlam-restore-", ".tmp", target.parentFile)
        try {
            source.inputStream().use { initial ->
                FileOutputStream(temp).use {
                    copyBounded(initial, it, MAX_FILE)
                    it.fd.sync()
                }
            }
            Files.move(
                temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING,
            )
        } finally {
            if (temp.exists() && !temp.delete()) Log.w(TAG, "Could not remove pending asset")
        }
    }

    private fun copyBounded(source: InputStream, target: OutputStream, limit: Long, crc: CRC32? = null): Long {
        require(limit >= 0)
        var total = 0L
        val buffer = ByteArray(65_536)
        while (true) {
            val n = source.read(buffer)
            if (n < 0) return total
            require(n.toLong() <= limit - total) { "Backup exceeds allowed size" }
            target.write(buffer, 0, n)
            crc?.update(buffer, 0, n)
            total += n
        }
    }
}
