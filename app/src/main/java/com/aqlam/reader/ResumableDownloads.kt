package com.aqlam.reader

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.URL
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipException
import java.util.zip.ZipFile
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import org.json.JSONObject

internal class ResumableDownloads(val context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("resumable_downloads", Context.MODE_PRIVATE)
    private val work = WorkManager.getInstance(app)
    private val folder = File(app.filesDir, "download_parts").apply { mkdirs() }
    private val books = File(app.filesDir, "books").apply { mkdirs() }

    data class Task(
        val id: Long,
        val title: String,
        val url: String,
        val state: String,
        val bytes: Long,
        val total: Long,
        val failure: String = "",
    )

    companion object {
        internal val lock = Any()
        internal const val MAX = 250_000_000L
        private const val DOWNLOAD_WORK_TAG = "aqlam-resumable-download"
        internal const val COMPLETED_OUTPUT_KEY = "aqlam-download-completed"
        private const val ORPHAN_AGE = 24L * 60 * 60 * 1_000
    }

    private fun key(id: Long, field: String) = "$id:$field"

    internal fun record(id: Long): JSONObject? = try {
        prefs.getString(key(id, "record"), null)?.let(::JSONObject)
    } catch (error: Exception) {
        Log.w("AqlamDownloads", "Invalid download record", error)
        null
    }

    internal fun state(id: Long) = prefs.getString(key(id, "state"), "removed") ?: "removed"
    internal fun active(id: Long) = state(id) in setOf("queued", "running")
    internal fun partial(id: Long) = File(folder, "$id.part")

    internal fun target(id: Long, title: String): File {
        val safe = title.replace(Regex("[^\\p{L}\\p{N} ._-]"), "_").trim().take(90).ifBlank { "book" }
        return File(books, "$safe-$id.epub")
    }

    internal fun total(id: Long) = prefs.getLong(key(id, "total"), -1)
    internal fun validator(id: Long) = prefs.getString(key(id, "validator"), "").orEmpty()

    internal fun mayResume(id: Long, validator: String): Boolean =
        if (prefs.getInt(key(id, "rangePolicy"), 0) == 1) DownloadIntegrity.canResume(validator)
        else DownloadIntegrity.validatorFor(validator, null) != null // Older dates were not proven strong.

    internal fun checksum(id: Long): DownloadIntegrity.Digest? = DownloadIntegrity.storedDigest(
        prefs.getString(key(id, "digestAlgorithm"), null),
        prefs.getString(key(id, "digestHex"), null),
    )

    internal fun metadata(
        id: Long,
        total: Long,
        validator: String?,
        checksum: DownloadIntegrity.Digest?,
    ): Boolean = synchronized(lock) {
        if (!active(id)) return@synchronized false
        prefs.edit().putLong(key(id, "total"), total).putString(key(id, "validator"), validator.orEmpty())
            .putString(key(id, "digestAlgorithm"), checksum?.algorithm)
            .putString(key(id, "digestHex"), checksum?.hex)
            .putInt(key(id, "rangePolicy"), 1)
            .commit()
    }

    internal fun transition(id: Long, next: String, failure: String = ""): Boolean = synchronized(lock) {
        if (!active(id)) return@synchronized false
        prefs.edit().putString(key(id, "state"), next).putString(key(id, "failure"), failure).commit()
    }

    private fun schedule(id: Long) {
        val request = OneTimeWorkRequestBuilder<BookTransferWorker>()
            .setInputData(workDataOf("id" to id))
            .addTag(DOWNLOAD_WORK_TAG)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
            .build()
        work.enqueueUniqueWork("aqlam-download-$id", ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }

    fun enqueue(title: String, url: String): Long {
        require(URL(url).let { it.protocol == "https" && it.userInfo == null && it.host.isNotBlank() })
        val id = synchronized(lock) {
            var value = UUID.randomUUID().mostSignificantBits and Long.MAX_VALUE
            while (record(value) != null || value == 0L) {
                value = UUID.randomUUID().mostSignificantBits and Long.MAX_VALUE
            }
            val data = JSONObject().put("title", title).put("url", url).toString()
            check(prefs.edit().putString(key(value, "record"), data)
                .putString(key(value, "state"), "queued").commit())
            value
        }
        schedule(id)
        return id
    }

    fun pause(id: Long) {
        val paused = synchronized(lock) {
            active(id) && prefs.edit().putString(key(id, "state"), "paused").commit()
        }
        if (paused) TransferSessions.interrupt(id)
    }

    fun resume(id: Long) {
        val restart = synchronized(lock) {
            state(id) in setOf("paused", "failed") && record(id) != null &&
                prefs.edit().putString(key(id, "state"), "queued").remove(key(id, "failure")).commit()
        }
        if (restart) schedule(id)
    }

    fun remove(id: Long) {
        if (id <= 0L) return
        val removed = synchronized(lock) {
            if (record(id) == null) return@synchronized false
            val fields = listOf(
                "record", "state", "total", "validator", "digestAlgorithm", "digestHex", "failure", "rangePolicy",
            )
            prefs.edit().apply { fields.forEach { remove(key(id, it)) } }.commit()
        }
        if (removed) {
            TransferSessions.interrupt(id)
            deletePart(id)
        }
    }

    internal fun deletePart(id: Long) {
        val file = partial(id)
        if (file.exists() && !file.delete()) Log.w("AqlamDownloads", "Could not remove an incomplete download")
    }

    internal fun cleanOrphanParts(now: Long = System.currentTimeMillis()) = synchronized(lock) {
        val last = prefs.getLong("lastPartCleanup", 0L)
        if (now >= last && now - last < ORPHAN_AGE) return@synchronized
        val ownFiles = folder.listFiles().orEmpty()
        ownFiles.forEach { file ->
            val id = file.name.takeIf { it.matches(Regex("[1-9][0-9]*\\.part")) }
                ?.removeSuffix(".part")?.toLongOrNull() ?: return@forEach
            val lastWrite = file.lastModified()
            if (record(id) == null && !TransferSessions.contains(id) &&
                lastWrite > 0L && now >= lastWrite && now - lastWrite >= ORPHAN_AGE &&
                file.isFile && !Files.isSymbolicLink(file.toPath()) && !file.delete()) {
                Log.w("AqlamDownloads", "Could not clean an orphan transfer")
            }
        }
        prefs.edit().putLong("lastPartCleanup", now).apply()
    }

    fun tasks(): List<Task> = prefs.all.keys.filter { it.endsWith(":record") }
        .mapNotNull { it.substringBefore(':').toLongOrNull() }.sortedDescending().mapNotNull { id ->
            val data = record(id) ?: return@mapNotNull null
            val state = state(id)
            val title = data.optString("title")
            val bytes = if (state == "done") target(id, title).length() else partial(id).length()
            val failure = prefs.getString(key(id, "failure"), "").orEmpty()
            Task(id, title, data.optString("url"), state, bytes, total(id), failure)
        }

    private fun preferenceSignals(match: (String?) -> Boolean): Flow<Unit> = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (match(key)) trySend(Unit)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun taskUpdates(): Flow<List<Task>> = merge(
        work.getWorkInfosByTagFlow(DOWNLOAD_WORK_TAG).map { Unit },
        preferenceSignals { key -> key == null || key.endsWith(":record") || key.endsWith(":state") ||
            key.endsWith(":total") || key.endsWith(":failure") },
    ).onStart { emit(Unit) }.conflate().map { tasks() }.distinctUntilChanged().flowOn(Dispatchers.IO)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun completionSignals(): Flow<Unit> = merge(
        work.getWorkInfosByTagFlow(DOWNLOAD_WORK_TAG).map { infos ->
            infos.asSequence().filter {
                it.state == WorkInfo.State.SUCCEEDED && it.outputData.getBoolean(COMPLETED_OUTPUT_KEY, false)
            }.map { it.id }.toSet()
        }.distinctUntilChanged().filter { it.isNotEmpty() }.map { Unit },
        preferenceSignals { it == "completed" }.filter { prefs.getBoolean("completed", false) },
    ).onStart { emit(Unit) }.conflate()

    fun consumeCompleted(): Boolean = synchronized(lock) {
        val changed = prefs.getBoolean("completed", false)
        if (changed) prefs.edit().putBoolean("completed", false).commit()
        changed
    }

    internal fun finish(id: Long, title: String, staged: File): Boolean = synchronized(lock) {
        if (!active(id)) return@synchronized false
        val target = target(id, title)
        if (staged != target) {
            check(!target.exists() && staged.renameTo(target)) {
                "Could not move the verified download into the library"
            }
        }
        prefs.edit().putString(key(id, "state"), "done").putLong(key(id, "total"), target.length())
            .remove(key(id, "failure")).putBoolean("completed", true).commit()
    }
}

private object TransferSessions {
    private val active = ConcurrentHashMap<Long, TransferSession>()
    fun start(id: Long, session: TransferSession) = active.putIfAbsent(id, session) == null
    fun finish(id: Long, session: TransferSession) { active.remove(id, session) }
    fun interrupt(id: Long) { active[id]?.stop() }
    fun contains(id: Long) = active.containsKey(id)
}

private class TransferSession {
    private val stopped = AtomicBoolean(false)
    @Volatile var connection: HttpsURLConnection? = null

    fun stop() {
        if (!stopped.compareAndSet(false, true)) return
        val active = connection ?: return
        disconnects.execute {
            try {
                active.disconnect()
            } catch (error: Exception) {
                Log.w("AqlamDownloads", "Could not interrupt an active connection", error)
            }
        }
    }

    companion object {
        private val disconnects = Executors.newCachedThreadPool()
    }

    fun isCancelled(): Boolean = stopped.get()

    fun check(active: Boolean) {
        if (!active || isCancelled()) throw InterruptedTransfer()
    }
}

private class InterruptedTransfer : IOException("Download paused or cancelled")
private class InvalidTransfer(val kind: String) : IOException("Invalid download: $kind")

class BookTransferWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    private val session = TransferSession()

    override fun onStopped() { session.stop() }

    override fun doWork(): Result {
        val manager = ResumableDownloads(applicationContext)
        val id = inputData.getLong("id", 0)
        if (id <= 0L) return Result.success()
        val record = manager.record(id) ?: return Result.success()
        if (!manager.active(id)) return Result.success()
        if (!TransferSessions.start(id, session)) return Result.retry()
        val title = record.optString("title")
        val part = manager.partial(id)
        val check = { session.check(!isStopped && manager.active(id)) }
        try {
            try {
                manager.cleanOrphanParts()
            } catch (error: Exception) {
                Log.w("AqlamDownloads", "Could not check for orphan download parts", error)
            }
            if (!manager.transition(id, "running")) return Result.success()
            val installed = manager.target(id, title)
            if (installed.isFile) {
                verify(installed, manager.checksum(id), check)
                return completed(manager.finish(id, title, installed))
            }
            var previous = manager.validator(id)
            var offset = part.length()
            if (offset > 0L && (!manager.mayResume(id, previous) || offset > ResumableDownloads.MAX)) {
                resetPart(manager, id, part)
                manager.metadata(id, -1, null, null)
                offset = 0L
                previous = ""
            }
            try {
                updateNotification(id, title, offset, -1, wait = true)
            } catch (error: Exception) {
                Log.w("AqlamDownloads", "Could not start a foreground download", error)
                return retry(manager, id, "background")
            }
            check()
            return download(manager, id, title, record.getString("url"), part, offset, previous, check)
        } catch (_: InterruptedTransfer) {
            return Result.success()
        } catch (error: InvalidTransfer) {
            if (!manager.active(id) || isStopped) return Result.success()
            Log.w("AqlamDownloads", "Download failed its local integrity check", error)
            // A known corrupt or oversized part must never be reused on retry.
            manager.deletePart(id)
            manager.metadata(id, -1, null, null)
            manager.transition(id, "failed", error.kind)
            return Result.success()
        } catch (error: Exception) {
            if (!manager.active(id) || isStopped || session.isCancelled()) return Result.success()
            Log.w("AqlamDownloads", "Download transfer interrupted (${error.javaClass.simpleName})")
            if (error is IllegalArgumentException || error is ZipException) {
                manager.deletePart(id)
                manager.metadata(id, -1, null, null)
                manager.transition(id, "failed", "integrity")
                return Result.success()
            }
            return retry(manager, id, "network")
        } finally {
            session.connection?.disconnect()
            TransferSessions.finish(id, session)
            if (manager.state(id) == "removed") manager.deletePart(id)
        }
    }

    private fun connect(address: String, offset: Long, previous: String, check: () -> Unit): HttpsURLConnection {
        var url = URL(address)
        repeat(6) {
            check()
            require(url.protocol == "https" && url.userInfo == null && url.host.isNotBlank())
            val conn = url.openConnection() as HttpsURLConnection
            session.connection = conn
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 15_000
            conn.readTimeout = 15_000
            conn.setRequestProperty("Accept-Encoding", "identity")
            conn.setRequestProperty("User-Agent", "AQLAM-Android/1.0 (EPUB download)")
            conn.setRequestProperty("Want-Repr-Digest", "sha-256=5, sha-512=9")
            if (offset > 0L) {
                conn.setRequestProperty("Range", "bytes=$offset-")
                conn.setRequestProperty("If-Range", previous)
            }
            if (conn.responseCode !in setOf(301, 302, 303, 307, 308)) return conn
            val destination = conn.getHeaderField("Location") ?: throw InvalidTransfer("http")
            val resolved = URL(url, destination)
            conn.disconnect()
            url = resolved
        }
        throw InvalidTransfer("http")
    }

    private fun updateNotification(id: Long, title: String, count: Long, total: Long, wait: Boolean) {
        val info = DownloadNotifications.foreground(applicationContext, id, title, count, total)
        val requested = setForegroundAsync(info)
        if (wait) requested.get(15, TimeUnit.SECONDS)
    }

    private fun retry(manager: ResumableDownloads, id: Long, reason: String): Result {
        if (!manager.active(id) || isStopped) return Result.success()
        if (!DownloadIntegrity.canRetry(runAttemptCount)) {
            manager.transition(id, "failed", reason)
            return Result.success()
        }
        return if (manager.transition(id, "queued", reason)) Result.retry() else Result.success()
    }

    private fun completed(saved: Boolean): Result =
        if (saved) Result.success(workDataOf(ResumableDownloads.COMPLETED_OUTPUT_KEY to true)) else Result.success()

    private fun verify(file: File, digest: DownloadIntegrity.Digest?, check: () -> Unit) {
        check()
        if (file.length() !in 1..ResumableDownloads.MAX) throw InvalidTransfer("size")
        if (digest != null && !DownloadIntegrity.verifyDigest(file, digest, check)) throw InvalidTransfer("integrity")
        ZipFile(file).use { zip ->
            val container = zip.getEntry("META-INF/container.xml")
            if (container == null || container.isDirectory) throw InvalidTransfer("integrity")
        }
        check()
    }

    private fun download(
        manager: ResumableDownloads,
        id: Long,
        title: String,
        address: String,
        part: File,
        offset: Long,
        previous: String,
        check: () -> Unit,
    ): Result {
        val connection = connect(address, offset, previous, check)
        val response = DownloadIntegrity.inspect(
            status = connection.responseCode,
            offset = offset,
            maxBytes = ResumableDownloads.MAX,
            contentLength = connection.getHeaderField("Content-Length"),
            contentRange = connection.getHeaderField("Content-Range"),
            etag = connection.getHeaderField("ETag"),
            lastModified = connection.getHeaderField("Last-Modified"),
            previousValidator = previous,
            reprDigest = connection.getHeaderField("Repr-Digest"),
            contentDigest = connection.getHeaderField("Content-Digest"),
            legacyDigest = connection.getHeaderField("Digest"),
            date = connection.getHeaderField("Date"),
            contentEncoding = connection.getHeaderField("Content-Encoding"),
            previousTotal = manager.total(id).takeIf { offset > 0L && it > 0L },
            previousDigest = manager.checksum(id).takeIf { offset > 0L },
        )
        when (response) {
            is DownloadDecision.Restart -> {
                manager.deletePart(id)
                manager.metadata(id, -1, null, null)
                return retry(manager, id, "resume")
            }
            is DownloadDecision.Retry -> return retry(manager, id, "http")
            is DownloadDecision.Reject -> {
                Log.w("AqlamDownloads", "Rejected download response: ${response.reason}")
                if (connection.responseCode == 200 || connection.responseCode == 206) {
                    throw InvalidTransfer("integrity")
                }
                manager.transition(id, "failed", "http")
                return Result.success()
            }
            is DownloadDecision.Accept -> {
                // Do not commit a new validator while an older file body is still on disk.
                if (response.offset == 0L && offset > 0L) resetPart(manager, id, part)
                val digest = response.digest
                if (!manager.metadata(id, response.totalLength ?: -1, response.validator, digest)) {
                    check()
                    throw IOException("Could not persist the transfer metadata")
                }
                val streamed = stream(connection, part, response, id, title, check)
                if (!DownloadIntegrity.validTransfer(response, streamed, part.length())) {
                    // Keep a strongly validated partial on transport truncation for a later Range request.
                    if (response.transferLength != null && streamed < response.transferLength) {
                        return retry(manager, id, "network")
                    }
                    throw InvalidTransfer("size")
                }
                val total = response.totalLength
                if (total != null && part.length() < total) return retry(manager, id, "resume")
                verify(part, digest, check)
                return completed(manager.finish(id, title, part))
            }
        }
    }

    private fun resetPart(manager: ResumableDownloads, id: Long, part: File) {
        manager.deletePart(id)
        if (part.exists() || Files.isSymbolicLink(part.toPath())) throw IOException("Could not safely restart download")
    }

    private fun stream(
        connection: HttpsURLConnection,
        part: File,
        policy: DownloadDecision.Accept,
        id: Long,
        title: String,
        check: () -> Unit,
    ): Long {
        val started = SystemClock.elapsedRealtime()
        var lastProgress = started
        var streamed = 0L
        if (Files.isSymbolicLink(part.toPath())) throw InvalidTransfer("integrity")
        RandomAccessFile(part, "rw").use { output ->
            output.setLength(policy.offset)
            output.seek(policy.offset)
            connection.inputStream.use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    check()
                    if (SystemClock.elapsedRealtime() - started > 420_000L) {
                        throw IOException("Transfer time slice ended")
                    }
                    val length = input.read(buffer)
                    if (length < 0) break
                    check()
                    streamed += length
                    if (streamed > ResumableDownloads.MAX - policy.offset ||
                        policy.transferLength?.let { streamed > it } == true) throw InvalidTransfer("size")
                    output.write(buffer, 0, length)
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastProgress >= 750L) {
                        lastProgress = now
                        val total = policy.totalLength ?: -1
                        val complete = policy.offset + streamed
                        setProgressAsync(workDataOf("bytes" to complete, "total" to total))
                        updateNotification(id, title, complete, total, wait = false)
                    }
                }
            }
            output.fd.sync()
        }
        return streamed
    }
}
