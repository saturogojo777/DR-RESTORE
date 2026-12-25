package com.drrestore.app.data.recovery

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.drrestore.app.domain.model.ProbeReport
import com.drrestore.app.domain.repository.ProbeReportRepository
import com.drrestore.app.domain.repository.SavedReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * Writes the probe report where the user can pick it up (Downloads/DRRestore/).
 * This is the only place in Phase 1 that creates a file, and it never touches user media.
 */
class ProbeReportStore(private val context: Context) : ProbeReportRepository {

    override suspend fun save(report: ProbeReport, rendered: String): SavedReport =
        withContext(Dispatchers.IO) {
            val fileName = "drrestore-phase1-probe-${report.run.id}.txt"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                saveViaMediaStore(fileName, rendered)
            } else {
                saveViaFileApi(fileName, rendered)
            }
        }

    private fun saveViaMediaStore(fileName: String, content: String): SavedReport {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$SUBFOLDER")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("could not create the report in Downloads")

        resolver.openOutputStream(uri)?.use { stream ->
            stream.write(content.toByteArray(Charsets.UTF_8))
        } ?: throw IOException("could not open the report stream")

        resolver.update(uri, ContentValues().apply {
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }, null, null)

        return SavedReport(
            location = "Downloads/$SUBFOLDER/$fileName",
            shareableText = content,
        )
    }

    private fun saveViaFileApi(fileName: String, content: String): SavedReport {
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val dir = File(downloads, SUBFOLDER)
        if (!dir.exists() && !dir.mkdirs()) throw IOException("could not create ${dir.absolutePath}")
        val file = File(dir, fileName)
        file.writeText(content)
        return SavedReport(location = file.absolutePath, shareableText = content)
    }

    private companion object {
        const val SUBFOLDER = "DRRestore"
    }
}
