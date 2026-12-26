package com.drrestore.app.data.export

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.drrestore.app.domain.export.ExportFormat
import com.drrestore.app.domain.export.ExportResult
import com.drrestore.app.domain.export.RecoveryExporter
import com.drrestore.app.domain.model.RecoveryReport
import com.drrestore.app.domain.repository.RecoveryExportRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Writes an export where a user can actually find it again.
 *
 * - API 29+: `MediaStore.Downloads`, relative path `Download/DR-Restore`. No storage permission is
 *   needed for the app's own inserts, and the file shows up in Files/Downloads immediately.
 * - API 26–28: the app's external files directory plus a `FileProvider` URI, because a plain
 *   `file://` URI cannot be shared with another app on Android 7+.
 *
 * The name always carries a UTC timestamp so two exports never overwrite each other and the user can
 * tell which scan produced which file.
 */
class RecoveryExportRepositoryImpl(
    private val context: Context,
    private val exporter: RecoveryExporter = RecoveryExporter(),
    private val now: () -> Long = System::currentTimeMillis,
    private val zone: ZoneId = ZoneId.systemDefault(),
) : RecoveryExportRepository {

    private val nameStamp: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.US).withZone(ZoneId.of("UTC"))

    override suspend fun export(report: RecoveryReport, format: ExportFormat): ExportResult =
        withContext(Dispatchers.IO) {
            val generatedAt = now()
            val text = exporter.render(report, format, zone)
            val bytes = text.toByteArray(Charsets.UTF_8)
            val fileName = "dr-restore-${nameStamp.format(Instant.ofEpochMilli(generatedAt))}.${format.extension}"

            val written = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                writeToDownloads(fileName, format, bytes)
            } else {
                writeToAppFiles(fileName, format, bytes)
            }

            ExportResult(
                format = format,
                uri = written.first.toString(),
                displayPath = written.second,
                bytes = bytes.size,
                generatedAtEpochMs = generatedAt,
            )
        }

    /** Returns (uri, user-visible location). */
    private fun writeToDownloads(fileName: String, format: ExportFormat, bytes: ByteArray): Pair<Uri, String> {
        val relativePath = "${Environment.DIRECTORY_DOWNLOADS}/DR-Restore"
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, format.mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("MediaStore refused to create $fileName")
        try {
            val stream = resolver.openOutputStream(uri) ?: error("could not open $fileName for writing")
            stream.use { it.write(bytes) }
            val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            resolver.update(uri, done, null, null)
        } catch (failure: Throwable) {
            // a half-written pending row would be invisible to the user but still on disk
            runCatching { resolver.delete(uri, null, null) }
            throw failure
        }
        return uri to "$relativePath/$fileName"
    }

    private fun writeToAppFiles(fileName: String, format: ExportFormat, bytes: ByteArray): Pair<Uri, String> {
        val directory = File(context.getExternalFilesDir(null) ?: context.filesDir, "exports").apply { mkdirs() }
        val file = File(directory, fileName)
        file.writeBytes(bytes)
        val authority = "${context.packageName}.exports"
        val uri = FileProvider.getUriForFile(context, authority, file)
        return uri to file.absolutePath
    }
}
