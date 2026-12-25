package com.drrestore.app.data.scan

import com.drrestore.app.domain.model.FileListingResult
import com.drrestore.app.domain.model.MediaQueryResult
import com.drrestore.app.domain.model.StorageVolumeInfo
import com.drrestore.app.domain.repository.TrashProbeRepository

class TrashProbeRepositoryImpl(
    private val volumeEnumerator: VolumeEnumerator,
    private val filesystemTrashScanner: FilesystemTrashScanner,
    private val mediaStoreTrashQuery: MediaStoreTrashQuery,
) : TrashProbeRepository {

    override suspend fun listVolumes(): List<StorageVolumeInfo> = volumeEnumerator.listVolumes()

    override suspend fun scanFileSystemTrash(): List<FileListingResult> =
        filesystemTrashScanner.scanAll()

    override suspend fun queryMediaStoreTrash(): List<MediaQueryResult> =
        mediaStoreTrashQuery.queryAll()
}
