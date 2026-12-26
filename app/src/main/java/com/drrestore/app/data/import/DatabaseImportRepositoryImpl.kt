package com.drrestore.app.data.import

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import com.drrestore.app.domain.import.ImportOutcome
import com.drrestore.app.domain.import.ImportedDatabase
import com.drrestore.app.domain.repository.DatabaseImportRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Copies a database the user picked (or shared into the app) into app-private storage.
 *
 * Everything about this class assumes the bytes are hostile: the display name comes from another app,
 * the stream can be any length or fail halfway, and the "database" can be an encrypted backup, a zip,
 * or a photo. So the name is sanitized, the copy is capped and hashed while it is written, the SQLite
 * header is checked after the copy, and a rejected import leaves nothing behind.
 *
 * Old imports are pruned: these files are copies of personal data and the app keeps the newest three,
 * not an ever-growing archive.
 */
class DatabaseImportRepositoryImpl(
    private val context: Context,
    private val importer: FileImporter = FileImporter(),
    private val now: () -> Long = System::currentTimeMillis,
    private val keepImports: Int = 3,
) : DatabaseImportRepository {

    override suspend fun import(uris: List<String>): ImportOutcome = withContext(Dispatchers.IO) {
        if (uris.isEmpty()) return@withContext ImportOutcome.Rejected("no file was handed to the app")

        val sources = uris.distinct().map { uri ->
            val parsed = runCatching { Uri.parse(uri) }.getOrNull()
                ?: return@withContext ImportOutcome.Rejected("that is not a file this app can open: $uri")
            Source(uri = uri, parsed = parsed, displayName = displayName(parsed))
        }
        Log.i(TAG, "sources=${sources.map { it.displayName }}")
        val database = sources.firstOrNull { !ImportNaming.isSibling(ImportNaming.sanitize(it.displayName)) }
            ?: return@withContext ImportOutcome.Rejected(
                "only a -wal/-journal/-shm file was handed over: share the database file itself with it",
            )
        val base = ImportNaming.baseName(ImportNaming.sanitize(database.displayName))

        val importedAt = now()
        val dir = File(File(context.filesDir, DIRECTORY), importedAt.toString())
        if (!dir.isDirectory && !dir.mkdirs()) {
            return@withContext ImportOutcome.Rejected("the app could not create its import directory")
        }

        val copiedSiblings = mutableListOf<String>()
        try {
            val copy = importer.copy(
                open = { open(database.parsed) ?: throw FileImporter.WriteFailed(database.uri, java.io.IOException("unreadable")) },
                target = File(dir, base),
                maxBytes = FileImporter.DATABASE_MAX_BYTES,
            )
            Log.i(TAG, "copied ${copy.file.name} ${copy.bytes} B to ${dir.path}")
            val header = readHeader(copy.file)
            if (!FileImporter.looksLikeSqlite(header)) {
                dir.deleteRecursively()
                return@withContext ImportOutcome.Rejected(
                    "${database.displayName} does not start with the SQLite header, so it is not a database: " +
                        "it may be an encrypted backup, a zip, or a different kind of file",
                )
            }
            for (source in sources) {
                if (source.uri == database.uri) continue
                val name = ImportNaming.sanitize(source.displayName)
                val suffix = ImportNaming.siblingSuffix(name) ?: continue
                if (ImportNaming.isSharedMemoryIndex(name)) continue
                val siblingTarget = File(dir, base + suffix)
                importer.copy(
                    open = { open(source.parsed) ?: throw FileImporter.WriteFailed(source.uri, java.io.IOException("unreadable")) },
                    target = siblingTarget,
                    maxBytes = FileImporter.SIBLING_MAX_BYTES,
                )
                copiedSiblings += siblingTarget.name
            }
            prune(dir)
            ImportOutcome.Imported(
                ImportedDatabase(
                    displayName = database.displayName,
                    localPath = copy.file.absolutePath,
                    bytes = copy.bytes,
                    sha256 = copy.sha256,
                    importedAtEpochMs = importedAt,
                    siblings = copiedSiblings,
                ),
            )
        } catch (cancelled: CancellationException) {
            dir.deleteRecursively()
            throw cancelled
        } catch (tooLarge: FileImporter.TooLarge) {
            dir.deleteRecursively()
            ImportOutcome.Rejected("${database.displayName} is too large: ${tooLarge.message}")
        } catch (throwable: Throwable) {
            dir.deleteRecursively()
            ImportOutcome.Rejected(
                "the copy could not be read: ${throwable.message ?: throwable.javaClass.simpleName}",
            )
        }
    }

    private fun open(uri: Uri) = runCatching { context.contentResolver.openInputStream(uri) }.getOrNull()

    /** The first 16 bytes, read by hand: `readNBytes` is API 33+ and this app supports 26. */
    private fun readHeader(file: File): ByteArray = runCatching {
        file.inputStream().use { stream ->
            val buffer = ByteArray(16)
            var read = 0
            while (read < buffer.size) {
                val chunk = stream.read(buffer, read, buffer.size - read)
                if (chunk <= 0) break
                read += chunk
            }
            buffer.copyOf(read)
        }
    }.getOrDefault(ByteArray(0))

    private fun displayName(uri: Uri): String {
        val fromResolver = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        }.getOrNull()
        return fromResolver ?: uri.lastPathSegment?.substringAfterLast('/') ?: "imported.db"
    }

    /** Keeps the newest [keepImports] directories, deletes the rest. */
    private fun prune(current: File) {
        val root = current.parentFile ?: return
        val dirs = root.listFiles()?.filter { it.isDirectory } ?: return
        dirs.sortedByDescending { it.name.toLongOrNull() ?: 0L }
            .drop(keepImports)
            .forEach { it.deleteRecursively() }
    }

    private data class Source(val uri: String, val parsed: Uri, val displayName: String)

    companion object {
        const val DIRECTORY = "imports"
        private const val TAG = "DRRestoreImport"
    }
}
