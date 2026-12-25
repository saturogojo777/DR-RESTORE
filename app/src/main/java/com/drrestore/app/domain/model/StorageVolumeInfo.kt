package com.drrestore.app.domain.model

/** One shared-storage volume as reported by StorageManager. */
data class StorageVolumeInfo(
    val id: String,
    val mediaStoreVolumeName: String?,
    val description: String,
    val rootPath: String?,
    val isPrimary: Boolean,
    val isRemovable: Boolean,
    val state: String,
)
