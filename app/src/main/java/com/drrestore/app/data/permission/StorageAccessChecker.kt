package com.drrestore.app.data.permission

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import androidx.core.content.ContextCompat
import com.drrestore.app.domain.model.AccessSnapshot
import com.drrestore.app.domain.repository.PermissionRepository

/**
 * Single source of truth for "what can we actually see right now".
 * Q1 and Q2 answers are only meaningful together with this snapshot.
 */
class StorageAccessChecker(private val context: Context) : PermissionRepository {

    override fun currentAccess(): AccessSnapshot {
        val sdk = Build.VERSION.SDK_INT
        val allFiles = if (sdk >= Build.VERSION_CODES.R) {
            runCatching { Environment.isExternalStorageManager() }.getOrDefault(false)
        } else {
            false
        }
        val legacyRead = sdk <= Build.VERSION_CODES.S_V2 && granted(Manifest.permission.READ_EXTERNAL_STORAGE)
        val readImages = sdk >= Build.VERSION_CODES.TIRAMISU &&
            granted("android.permission.READ_MEDIA_IMAGES")
        val readVideo = sdk >= Build.VERSION_CODES.TIRAMISU &&
            granted("android.permission.READ_MEDIA_VIDEO")
        val readAudio = sdk >= Build.VERSION_CODES.TIRAMISU &&
            granted("android.permission.READ_MEDIA_AUDIO")

        return AccessSnapshot(
            sdkInt = sdk,
            isAllFilesAccess = allFiles,
            isLegacyReadGranted = legacyRead,
            readImagesGranted = readImages,
            readVideoGranted = readVideo,
            readAudioGranted = readAudio,
        )
    }

    override fun hasAllFilesAccess(): Boolean = currentAccess().isAllFilesAccess

    private fun granted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}
