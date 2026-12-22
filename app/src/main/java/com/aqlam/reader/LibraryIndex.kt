package com.aqlam.reader

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

internal const val LIBRARY_INDEX_VERSION = 1
private const val INDEX_WORK = "aqlam_text_index"
private const val SLOT_FILTER = "indexedVersion NOT IN (:version, -:version) AND (:root IS NULL OR substr(path, 1, length(:root)) = :root)"

@Entity(tableName = "books")
internal data class IndexedBook(
    @PrimaryKey val path: String,
    val title: String,
    val size: Long,
    val modified: Long,
    val sample: String? = null,
    @ColumnInfo(defaultValue = "0") val indexedVersion: Int = 0,
    val topicAr: String? = null,
    val topicEn: String? = null,
    @ColumnInfo(defaultValue = "0") val addedAt: Long = 0,
)

@Fts4(tokenizer = FtsOptions.TOKENIZER_UNICODE61, prefix = [2, 3])
@Entity(tableName = "book_terms")
internal data class IndexedBookTerms(
    @PrimaryKey @ColumnInfo(name = "rowid") val rowId: Long,
    val terms: String,
)

internal data class IndexedTopic(val path: String, val topicAr: String?, val topicEn: String?)

@Dao
internal interface BookIndexDao {
    @Query("SELECT path,title,size,modified,NULL AS sample,indexedVersion,topicAr,topicEn,addedAt FROM books ORDER BY title COLLATE NOCASE")
    suspend fun all(): List<IndexedBook>

    @Query("SELECT path,title,size,modified,NULL AS sample,indexedVersion,topicAr,topicEn,addedAt FROM books WHERE " +
        SLOT_FILTER + " ORDER BY path LIMIT :maxRows")
    suspend fun pending(version: Int, root: String?, maxRows: Int): List<IndexedBook>

    @Query("SELECT EXISTS(SELECT 1 FROM books WHERE " + SLOT_FILTER + ")")
    suspend fun hasPending(version: Int, root: String?): Boolean

    @Query("SELECT count(*) FROM books WHERE " + SLOT_FILTER)
    fun observePending(version: Int, root: String?): Flow<Int>

    @Query("SELECT path,topicAr,topicEn FROM books WHERE indexedVersion IN (:version, -:version)")
    fun observeTopics(version: Int): Flow<List<IndexedTopic>>

    @Query("SELECT books.path FROM book_terms JOIN books ON book_terms.rowid=books.rowid " +
        "WHERE book_terms MATCH :match AND books.indexedVersion IN (:version, -:version)")
    suspend fun search(match: String, version: Int): List<String>

    @Query("SELECT books.path FROM book_terms JOIN books ON book_terms.rowid=books.rowid " +
        "WHERE book_terms MATCH :match AND books.indexedVersion IN (:version, -:version)")
    fun observeSearch(match: String, version: Int): Flow<List<String>>

    @Query("SELECT rowid FROM books WHERE path=:path")
    suspend fun rowId(path: String): Long?

    @Query("UPDATE books SET sample=COALESCE(:sample,sample), topicAr=:ar, topicEn=:en, indexedVersion=:version " +
        "WHERE path=:path AND title=:title AND modified=:modified AND size=:size")
    suspend fun finish(path: String, title: String, modified: Long, size: Long, sample: String?, ar: String, en: String, version: Int): Int

    @Query("UPDATE books SET size=:newSize, modified=:newModified, sample=NULL, topicAr=NULL, topicEn=NULL, indexedVersion=0 " +
        "WHERE path=:path AND modified=:oldModified AND size=:oldSize")
    suspend fun invalidate(path: String, oldModified: Long, oldSize: Long, newModified: Long, newSize: Long): Int

    @Query("UPDATE books SET indexedVersion=0 WHERE path=:path AND indexedVersion=:failedVersion")
    suspend fun retry(path: String, failedVersion: Int)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(books: List<IndexedBook>)

    @Insert
    suspend fun putTerms(terms: IndexedBookTerms)

    @Query("DELETE FROM book_terms WHERE rowid=:rowId")
    suspend fun removeTerms(rowId: Long)

    @Query("DELETE FROM books WHERE path=:path")
    suspend fun remove(path: String)
}

@Database(entities = [IndexedBook::class, IndexedBookTerms::class], version = 3, exportSchema = false)
internal abstract class LibraryIndex : RoomDatabase() {
    abstract fun dao(): BookIndexDao

    suspend fun snapshot(): List<IndexedBook> = dao().all()

    /**
     * A scan without shared-storage permission proves absence only under the private managed root.
     * Unaffected v1 rows and samples survive migration; only rows that must be rechecked are queued.
     */
    suspend fun refresh(
        found: List<IndexedBook>,
        pruneMissing: Boolean = true,
        scannedLibraryRoot: String? = null,
        relinkedPaths: Map<String, String> = emptyMap(),
    ): Boolean {
        val prefix = scannedLibraryRoot?.trimEnd(File.separatorChar)?.plus(File.separator)
        return withTransaction {
            val dao = dao()
            val old = dao.all().associateBy { it.path }
            val scanned = found.associateBy { it.path }
            val sourceByTarget = relinkedPaths.entries.associate { it.value to it.key }
            val now = System.currentTimeMillis()
            val changed = scanned.values.filter { next ->
                val prev = old[next.path]
                prev == null || prev.modified != next.modified || prev.size != next.size || prev.title != next.title
            }
            val removed = old.keys.filterNot { it in scanned }.filter { pruneMissing || prefix != null && it.startsWith(prefix) }
            (removed.asSequence() + changed.asSequence().map { it.path }).forEach { path ->
                dao.rowId(path)?.let { dao.removeTerms(it) }
            }
            removed.forEach { dao.remove(it) }
            if (changed.isNotEmpty()) dao.put(changed.map { next ->
                val previous = old[next.path] ?: sourceByTarget[next.path]?.let(old::get)
                next.copy(
                    sample = null,
                    indexedVersion = 0,
                    topicAr = null,
                    topicEn = null,
                    addedAt = RecentBooksPolicy.addedTime(previous?.addedAt, previous?.modified, now),
                )
            })
            scanned.keys.forEach { path ->
                if (old[path]?.indexedVersion == -LIBRARY_INDEX_VERSION) dao.retry(path, -LIBRARY_INDEX_VERSION)
            }
            if (pruneMissing || prefix != null) dao.hasPending(LIBRARY_INDEX_VERSION, if (pruneMissing) null else prefix)
            else false
        }
    }

    suspend fun removePaths(paths: Set<String>) {
        if (paths.isEmpty()) return
        withTransaction {
            val dao = dao()
            paths.forEach { path ->
                dao.rowId(path)?.let { dao.removeTerms(it) }
                dao.remove(path)
            }
        }
    }

    fun observePending(localRoot: String? = null): Flow<Int> =
        dao().observePending(LIBRARY_INDEX_VERSION, localRoot?.trimEnd(File.separatorChar)?.plus(File.separator))

    val pendingCount: Flow<Int> get() = observePending()

    suspend fun search(query: String): Set<String> {
        val match = LibrarySearchTerms.match(query) ?: return emptySet()
        return dao().search(match, LIBRARY_INDEX_VERSION).toSet()
    }

    fun observeSearch(query: String): Flow<Set<String>> {
        val match = LibrarySearchTerms.match(query) ?: return flowOf(emptySet())
        return dao().observeSearch(match, LIBRARY_INDEX_VERSION).map { it.toSet() }.distinctUntilChanged()
    }

    fun observeCategories(arabic: Boolean): Flow<Map<String, String>> =
        dao().observeTopics(LIBRARY_INDEX_VERSION).map { topics ->
            topics.mapNotNull { topic ->
                (if (arabic) topic.topicAr else topic.topicEn)?.let { topic.path to it }
            }.toMap()
        }.distinctUntilChanged()

    internal suspend fun updateVersion(book: IndexedBook, size: Long, modified: Long) {
        withTransaction {
            val current = dao().invalidate(book.path, book.modified, book.size, modified, size)
            if (current != 0) dao().rowId(book.path)?.let { dao().removeTerms(it) }
        }
    }

    internal suspend fun complete(book: IndexedBook, text: String?, shouldRetryAfterScan: Boolean) {
        val sample = text?.take(60_000)
        val topic = classifyBookTopic(book.path, book.title, sample.orEmpty())
        val terms = LibrarySearchTerms.normalized(book.title.take(512) + "\n" + text.orEmpty())
        val version = if (shouldRetryAfterScan) -LIBRARY_INDEX_VERSION else LIBRARY_INDEX_VERSION
        withTransaction {
            if (dao().finish(book.path, book.title, book.modified, book.size, sample, topic.ar, topic.en, version) != 0) {
                dao().rowId(book.path)?.let { rowId ->
                    dao().removeTerms(rowId)
                    if (terms.isNotBlank()) dao().putTerms(IndexedBookTerms(rowId, terms))
                }
            }
        }
    }

    companion object {
        internal val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE books ADD COLUMN indexedVersion INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE books ADD COLUMN topicAr TEXT")
                db.execSQL("ALTER TABLE books ADD COLUMN topicEn TEXT")
                db.execSQL("CREATE VIRTUAL TABLE IF NOT EXISTS `book_terms` USING FTS4(`terms` TEXT NOT NULL, tokenize=unicode61, prefix=`2,3`)")
            }
        }

        internal val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE books ADD COLUMN addedAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE books SET addedAt = modified")
            }
        }

        @Volatile private var database: LibraryIndex? = null
        fun open(context: Context): LibraryIndex = database ?: synchronized(this) {
            database ?: Room.databaseBuilder(context.applicationContext, LibraryIndex::class.java, "aqlam-index.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                .build().also { database = it }
        }

        fun enqueue(context: Context) {
            val request = OneTimeWorkRequestBuilder<LibraryIndexWorker>()
                .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
                .setBackoffCriteria(BackoffPolicy.LINEAR, 15, TimeUnit.SECONDS)
                .build()
            // Appending avoids an enqueue/finish race if a scan discovers books just as a worker exits.
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(INDEX_WORK, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        }
    }
}
