package com.sigmoid1723.bookreader

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import java.io.File
import java.io.IOException
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.readium.adapter.pdfium.document.PdfiumDocumentFactory
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.services.content.contentServiceFactory
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.services.isRestricted
import org.readium.r2.shared.util.asset.AssetRetriever
import org.readium.r2.shared.util.getOrElse
import org.readium.r2.shared.util.http.DefaultHttpClient
import org.readium.r2.streamer.PublicationOpener
import org.readium.r2.streamer.parser.DefaultPublicationParser

internal const val SAMPLE_BOOK_ID = "sample-lion-and-mouse"

@Entity(tableName = "books")
data class Book(
    @PrimaryKey val id: String,
    val title: String,
    val author: String,
    val format: String,
    val added: Long,
    val locator: String? = null,
    val progress: Double? = null,
    @ColumnInfo(defaultValue = "0") val removed: Boolean = false,
    @ColumnInfo(defaultValue = "0") val starred: Boolean = false,
    val lastReadAt: Long? = null,
    @ColumnInfo(defaultValue = "1") val imported: Boolean = true,
)

data class BookRemoval(val id: String, val removed: Boolean = true)

enum class LibrarySort(val label: String) {
    LAST_READ("Last read"),
    RECENTLY_ADDED("Recently added"),
    TITLE("Title (A–Z)"),
    AUTHOR("Author (A–Z)"),
    PROGRESS("Most read"),
}

@Dao
interface BookDao {
    @Query("""
        SELECT * FROM books WHERE removed = 0 AND id != '$SAMPLE_BOOK_ID'
        ORDER BY starred DESC,
            CASE WHEN :sort = 'LAST_READ' THEN lastReadAt END DESC,
            CASE WHEN :sort IN ('LAST_READ', 'RECENTLY_ADDED') THEN added END DESC,
            CASE WHEN :sort = 'AUTHOR' THEN author = '' END,
            CASE WHEN :sort = 'AUTHOR' THEN author END COLLATE NOCASE,
            CASE WHEN :sort = 'PROGRESS' THEN COALESCE(progress, 0) END DESC,
            title COLLATE NOCASE, id
    """)
    fun observeBooks(sort: LibrarySort = LibrarySort.LAST_READ): Flow<List<Book>>

    @Query("SELECT * FROM books WHERE id = :id AND removed = 0")
    suspend fun find(id: String): Book?

    @Query("SELECT * FROM books WHERE id = :id")
    suspend fun findForImport(id: String): Book?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(book: Book)

    @Update(entity = Book::class)
    suspend fun removeFromShelf(books: List<BookRemoval>)

    @Query("UPDATE books SET lastReadAt = :time WHERE id = :id AND removed = 0")
    suspend fun markRead(id: String, time: Long)

    @Query("UPDATE books SET starred = :starred WHERE id = :id AND removed = 0")
    suspend fun setStarred(id: String, starred: Boolean)

    @Query("UPDATE books SET removed = 0, added = :added, imported = :imported WHERE id = :id")
    suspend fun restoreToShelf(id: String, added: Long, imported: Boolean)

    @Query("UPDATE books SET locator = :locator, progress = :progress WHERE id = :id")
    suspend fun savePosition(id: String, locator: String, progress: Double?)

    @Query("SELECT * FROM bookmarks WHERE bookId = :bookId ORDER BY id DESC")
    fun observeBookmarks(bookId: String): Flow<List<Bookmark>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addBookmark(bookmark: Bookmark): Long

    @Delete
    suspend fun deleteBookmark(bookmark: Bookmark)

    @Query("SELECT * FROM highlights WHERE bookId = :bookId ORDER BY createdAt DESC, id DESC")
    fun observeHighlights(bookId: String): Flow<List<Highlight>>

    @Query("SELECT * FROM highlights WHERE bookId = :bookId AND anchor = :anchor LIMIT 1")
    suspend fun findHighlight(bookId: String, anchor: String): Highlight?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertHighlight(highlight: Highlight): Long

    @Update
    suspend fun updateHighlight(highlight: Highlight)

    @Delete
    suspend fun deleteHighlight(highlight: Highlight)
}

@Database(entities = [Book::class, Bookmark::class, Highlight::class], version = 7, exportSchema = false)
abstract class LibraryDatabase : RoomDatabase() {
    abstract fun books(): BookDao

    companion object {
        internal val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE books ADD COLUMN removed INTEGER NOT NULL DEFAULT 0")
            }
        }

        internal val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE books ADD COLUMN starred INTEGER NOT NULL DEFAULT 0")
            }
        }

        internal val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE books ADD COLUMN lastReadAt INTEGER")
            }
        }

        internal val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE books ADD COLUMN imported INTEGER NOT NULL DEFAULT 1")
            }
        }

        internal val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS bookmarks (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        bookId TEXT NOT NULL,
                        anchor TEXT NOT NULL,
                        locator TEXT NOT NULL,
                        label TEXT NOT NULL,
                        FOREIGN KEY(bookId) REFERENCES books(id) ON DELETE CASCADE
                    )
                """.trimIndent())
                db.execSQL("CREATE UNIQUE INDEX index_bookmarks_bookId_anchor ON bookmarks (bookId, anchor)")
            }
        }

        internal val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS highlights (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        bookId TEXT NOT NULL,
                        anchor TEXT NOT NULL,
                        href TEXT NOT NULL,
                        locator TEXT NOT NULL,
                        quote TEXT NOT NULL,
                        note TEXT NOT NULL,
                        color TEXT NOT NULL,
                        chapter TEXT NOT NULL,
                        createdAt INTEGER NOT NULL,
                        updatedAt INTEGER NOT NULL,
                        FOREIGN KEY(bookId) REFERENCES books(id) ON DELETE CASCADE
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS index_highlights_bookId ON highlights (bookId)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_highlights_bookId_anchor ON highlights (bookId, anchor)")
            }
        }
    }
}

class BookreaderApp : Application() {
    private val activities = mutableSetOf<Activity>()

    val library by lazy {
        val db = Room.databaseBuilder(this, LibraryDatabase::class.java, "library.db")
            .addMigrations(LibraryDatabase.MIGRATION_1_2, LibraryDatabase.MIGRATION_2_3,
                LibraryDatabase.MIGRATION_3_4, LibraryDatabase.MIGRATION_4_5,
                LibraryDatabase.MIGRATION_5_6, LibraryDatabase.MIGRATION_6_7)
            .build()
        Library(this, db.books())
    }

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                activities.add(activity)
            }

            override fun onActivityDestroyed(activity: Activity) {
                activities.remove(activity)
            }

            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        })
    }

    internal fun closeActivities() {
        getSystemService(ActivityManager::class.java).appTasks.forEach { it.finishAndRemoveTask() }
        // A book opened by another app can share the caller's task.
        activities.toList().forEach { if (!it.isFinishing) it.finish() }
    }
}

class Library(private val context: Context, val books: BookDao) {
    private val directory = File(context.filesDir, "books")
    internal val covers = ShelfCovers(context, this)
    private val http = DefaultHttpClient()
    private val assets = AssetRetriever(context.contentResolver, http)
    private val opener = PublicationOpener(
        publicationParser = DefaultPublicationParser(
            context, httpClient = http, assetRetriever = assets, pdfFactory = PdfiumDocumentFactory(context)
        )
    )
    private val shelfMutex = Mutex()
    // Imported files are content-addressed and immutable, so their byte lengths stay constant.
    private val fileSizes = ConcurrentHashMap<String, Long>()

    fun file(book: Book) = File(directory, "${book.id}.${book.format.lowercase()}")

    internal fun cachedFileSize(book: Book): Long? = fileSizes[book.id]

    internal suspend fun fileSize(book: Book): Long? = fileSizes[book.id] ?: withContext(Dispatchers.IO) {
        val target = file(book)
        val length = target.length()
        if (length > 0L || target.isFile) {
            fileSizes[book.id] = length
            length
        } else null
    }

    internal suspend fun openSample(): Book = withContext(Dispatchers.IO) {
        shelfMutex.withLock {
            val book = books.find(SAMPLE_BOOK_ID)
                ?: Book(SAMPLE_BOOK_ID, "The Lion and the Mouse", "Aesop", "EPUB", 0, imported = false)
            val destination = file(book)
            if (!destination.isFile) {
                directory.mkdirs()
                val temp = File.createTempFile("sample-", ".tmp", directory)
                try {
                    context.assets.open("lion-and-mouse.epub").use { source ->
                        temp.outputStream().use { source.copyTo(it) }
                    }
                    if (!temp.renameTo(destination)) throw IOException("Could not prepare the sample book.")
                } finally {
                    temp.delete()
                }
            }
            books.insert(book)
            book
        }
    }

    suspend fun removeFromShelf(ids: Set<String>) = shelfMutex.withLock {
        books.removeFromShelf(ids.map { BookRemoval(it) })
    }

    suspend fun open(book: Book, forSpeech: Boolean = false): Publication =
        open(if (book.format == "TXT") textPublication(book, file(book)) else file(book), forSpeech)

    private fun textPublication(book: Book, source: File): File {
        val cache = File(context.cacheDir, "txt-${book.id}.epub")
        if (cache.isFile) return cache
        val temp = File.createTempFile("txt-", ".tmp", context.cacheDir)
        try {
            PlainText.writePublication(source, temp, book)
            if (!temp.renameTo(cache)) throw IOException("The plain-text book could not be prepared.")
            return cache
        } finally {
            temp.delete()
        }
    }

    @OptIn(ExperimentalReadiumApi::class)
    suspend fun open(file: File, forSpeech: Boolean = false): Publication {
        val asset = assets.retrieve(file).getOrElse { throw IOException("Choose a readable EPUB or PDF file.") }
        val publication = opener.open(asset, allowUserInteraction = false, onCreatePublication = {
            if (forSpeech) servicesBuilder.contentServiceFactory = SpeechPassage::content
        }).getOrElse {
            asset.close()
            throw IOException("The book could not be opened. It may be damaged or protected.")
        }
        if (publication.isRestricted || format(publication) == null || publication.readingOrder.isEmpty()) {
            publication.close()
            throw IOException("Choose a DRM-free EPUB or PDF with readable pages.")
        }
        return publication
    }

    private fun format(publication: Publication): String? = when {
        publication.conformsTo(Publication.Profile.EPUB) -> "EPUB"
        publication.conformsTo(Publication.Profile.PDF) -> "PDF"
        else -> null
    }

    suspend fun addToLibrary(id: String) = shelfMutex.withLock {
        books.find(id)?.let { placeOnShelf(it, imported = true) }
    }

    suspend fun import(uri: Uri, imported: Boolean = true): Book = withContext(Dispatchers.IO) {
        shelfMutex.withLock {
            directory.mkdirs()
            val temp = File.createTempFile("import-", ".tmp", directory)
            try {
                val resolver = context.contentResolver
                val digest = MessageDigest.getInstance("SHA-256")
                val input = resolver.openInputStream(uri) ?: throw IOException("The file is unavailable.")
                DigestInputStream(input, digest).use { source ->
                    temp.outputStream().use { destination -> source.copyTo(destination, COPY_BUFFER_BYTES) }
                }
                val id = digest.digest().joinToString("") { "%02x".format(it) }
                val existing = books.findForImport(id)
                if (existing != null && file(existing).isFile) return@withLock placeOnShelf(existing, imported)

                val name = displayName(uri)
                val title = name?.substringBeforeLast('.')?.takeIf { it.isNotBlank() } ?: "Untitled"
                val book = if (name?.endsWith(".txt", ignoreCase = true) == true ||
                    resolver.getType(uri)?.substringBefore(';')?.equals("text/plain", ignoreCase = true) == true) {
                    Book(id, title, "", "TXT", System.currentTimeMillis()).also { textPublication(it, temp) }
                } else {
                    val publication = open(temp)
                    try {
                        Book(id, publication.metadata.title?.takeIf { it.isNotBlank() } ?: title,
                            publication.metadata.authors.joinToString(", ") { it.name },
                            requireNotNull(format(publication)), System.currentTimeMillis())
                    } finally {
                        publication.close()
                    }
                }
                val saved = file(book)
                if (!temp.renameTo(saved)) throw IOException("The book could not be saved.")
                fileSizes[book.id] = saved.length()
                if (existing != null) return@withLock placeOnShelf(existing, imported)
                val entry = book.copy(imported = imported)
                books.insert(entry)
                entry
            } finally {
                temp.delete()
            }
        }
    }

    private suspend fun placeOnShelf(book: Book, imported: Boolean): Book {
        if (!book.removed && (book.imported || !imported)) return book
        val restored = book.copy(removed = false, added = System.currentTimeMillis(), imported = imported)
        books.restoreToShelf(restored.id, restored.added, restored.imported)
        return restored
    }

    internal fun displayName(uri: Uri): String? {
        if (uri.scheme == "file") return uri.lastPathSegment
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                val column = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (column < 0 || !it.moveToFirst()) null else it.getString(column)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: RuntimeException) {
            null
        }
    }

    private companion object {
        const val COPY_BUFFER_BYTES = 64 * 1024
    }
}
