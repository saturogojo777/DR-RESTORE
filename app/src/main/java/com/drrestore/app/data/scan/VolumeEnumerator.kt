package com.drrestore.app.data.scan

import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import com.drrestore.app.domain.model.StorageVolumeInfo

/** Lists shared-storage volumes. Root paths are only reliably available on API 30+. */
class VolumeEnumerator(private val context: Context) {

    fun listVolumes(): List<StorageVolumeInfo> {
        val storageManager = context.getSystemService(Context.STORAGE_SERVICE) as? StorageManager
        val volumes = mutableListOf<StorageVolumeInfo>()

        storageManager?.storageVolumes?.forEach { volume ->
            val rootPath = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                volume.directory?.absolutePath
            } else {
                if (volume.isPrimary) Environment.getExternalStorageDirectory()?.absolutePath else null
            }
            val mediaStoreName = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                volume.mediaStoreVolumeName
            } else {
                null
            }
            volumes += StorageVolumeInfo(
                id = volume.uuid ?: if (volume.isPrimary) "primary" else volume.state,
                mediaStoreVolumeName = mediaStoreName,
                description = runCatching { volume.getDescription(context) }.getOrDefault("?"),
                rootPath = rootPath,
                isPrimary = volume.isPrimary,
                isRemovable = volume.isRemovable,
                state = volume.state,
            )
        }

        if (volumes.none { it.isPrimary }) {
            volumes += StorageVolumeInfo(
                id = "primary",
                mediaStoreVolumeName = "external_primary",
                description = "primary (fallback)",
                rootPath = Environment.getExternalStorageDirectory()?.absolutePath,
                isPrimary = true,
                isRemovable = false,
                state = Environment.getExternalStorageState(),
            )
        }
        return volumes
    }
}
