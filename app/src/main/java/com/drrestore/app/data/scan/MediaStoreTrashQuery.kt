package com.drrestore.app.data.scan

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.BaseColumns
import android.provider.MediaStore
import com.drrestore.app.domain.eval.ProbeVerdictEvaluator
import com.drrestore.app.domain.model.MediaQueryResult
import com.drrestore.app.domain.model.MediaTrashRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Q2 probe: query MediaStore for trashed rows only.
 *
 * Trashed rows are filtered out of every query by default; you have to pass
 * QUERY_ARG_MATCH_TRASHED in the query-args Bundle (API 30+). Each result records the owner
 * package so a report can distinguish "our own trash" from "another app's trash".
 */
class MediaStoreTrashQuery(
    private val context: Context,
    private val ownPackage: String,
) {

    suspend fun queryAll(): List<MediaQueryResult> = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return@withContext listOf(
                MediaQueryResult(
                    collection = "n/a",
                    volumeName = "n/a",
                    matchMode = ProbeVerdictEvaluator.MATCH_ONLY,
                    rowCount = 0,
                    foreignRowCount = 0,
                    unknownOwnerRowCount = 0,
                    ownerPackages = emptyList(),
                    error = "QUERY_ARG_MATCH_TRASHED requires API 30+",
                    sampleRows = emptyList(),
                    ownRowCount = 0,
                )
            )
        }

        val volumes = VolumeEnumerator(context).listVolumes()
            .mapNotNull { it.mediaStoreVolumeName }
            .ifEmpty { listOf(MediaStore.VOLUME_EXTERNAL_PRIMARY) }
            .distinct()

        val modes = listOf(
            ContentResolver.MATCH_ONLY to "MATCH_ONLY",
            ContentResolver.MATCH_INCLUDE to "MATCH_INCLUDE",
        )

        val results = mutableListOf<MediaQueryResult>()
        for (volumeName in volumes) {
            for (collection in collectionsFor(volumeName)) {
                for ((matchValue, matchLabel)) in modes) {
                    results += query(volumeName, collection, matchValue, matchLabel)
                }
            }
        }
        results
    }

    private fun query(
        volumeName: String,
        collection: Collection,
        matchValue: String,
        matchLabel: String,
    ): MediaQueryResult {
        val projection = arrayOf(
            BaseColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.OWNER_PACKAGE_NAME,
            MediaStore.MediaColumns.IS_TRASHED,
            MediaStore.MediaColumns.DATE_EXPIRES,
        )
        val args = Bundle().apply {
            putString(MediaStore.QUERY_ARG_MATCH_TRASHED, matchValue)
            putInt(ContentResolver.QUERY_ARG_LIMIT, MAX_ROWS)
        }

        return try {
            val rows = mutableListOf<MediaTrashRow>()
            var total = 0
            context.contentResolver.query(
                collection.uri,
                projection,
                args,
                null,
            )?.use { cursor ->
                total = cursor.count
                val idIndex = cursor.getColumnIndexOrThrow(BaseColumns._ID)
                val nameIndex = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                val ownerIndex = cursor.getColumnIndex(MediaStore.MediaColumns.OWNER_PACKAGE_NAME)
                val expiresIndex = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_EXPIRES)
                while (cursor.moveToNext() && rows.size < MAX_ROWS) {
                    rows += MediaTrashRow(
                        collection = collection.name,
                        volumeName = volumeName,
                        id = cursor.getLong(idIndex),
                        displayName = nameIndex.takeIf { it >= 0 }?.let {
                            if (cursor.isNull(it)) null else cursor.getString(it)
                        },
                        ownerPackage = ownerIndex.takeIf { it >= 0 }?.let {
                            if (cursor.isNull(it)) null else cursor.getString(it)
                        },
                        dateExpiresEpochSeconds = expiresIndex.takeIf { it >= 0 }?.let {
                            if (cursor.isNull(it)) null else cursor.getLong(it)
                        },
                    )
                }
            }

            val foreign = rows.count { it.ownerPackage != null && it.ownerPackage != ownPackage }
            val unknown = rows.count { it.ownerPackage == null }
            MediaQueryResult(
                collection = collection.name,
                volumeName = volumeName,
                matchMode = matchLabel,
                rowCount = total,
                foreignRowCount = foreign,
                unknownOwnerRowCount = unknown,
                ownerPackages = rows.mapNotNull { it.ownerPackage }.distinct().sorted(),
                error = null,
                sampleRows = rows.take(SAMPLE_ROWS),
                ownRowCount = rows.count { it.ownerPackage == ownPackage },
            )
        } catch (security: SecurityException) {
            failure(collection, volumeName, matchLabel, "SecurityException: ${security.message}")
        } catch (illegal: IllegalArgumentException) {
            failure(collection, volumeName, matchLabel, "IllegalArgumentException: ${illegal.message}")
        } catch (runtime: RuntimeException) {
            failure(collection, volumeName, matchLabel, "${runtime.javaClass.simpleName}: ${runtime.message}")
        }
    }

    private fun failure(collection: Collection, volumeName: String, matchLabel: String, error: String) =
        MediaQueryResult(
            collection = collection.name,
            volumeName = volumeName,
            matchMode = matchLabel,
            rowCount = 0,
            foreignRowCount = 0,
            unknownOwnerRowCount = 0,
            ownerPackages = emptyList(),
            error = error,
            sampleRows = emptyList(),
            ownRowCount = 0,
        )

    private data class Collection(val name: String, val uri: Uri)

    private fun collectionsFor(volumeName: String): List<Collection> = listOf(
        Collection("images", MediaStore.Images.Media.getContentUri(volumeName)),
        Collection("video", MediaStore.Video.Media.getContentUri(volumeName)),
        Collection("audio", MediaStore.Audio.Media.getContentUri(volumeName)),
        Collection("downloads", MediaStore.Downloads.getContentUri(volumeName)),
        Collection("files", MediaStore.Files.getContentUri(volumeName)),
    )

    private companion object {
        const val MAX_ROWS = 200
        const val SAMPLE_ROWS = 20
    }
}
