package com.drrestore.app.domain.repository

import com.drrestore.app.domain.model.FileListingResult
import com.drrestore.app.domain.model.MediaQueryResult
import com.drrestore.app.domain.model.StorageVolumeInfo

/**
 * Read-only probing of what the OS exposes about trashed media.
 * Implementations must never modify, move or delete a user file.
 */
interface TrashProbeRepository {
    suspend fun listVolumes(): List<StorageVolumeInfo>

    /** Q1: plain File-API listing for `.trashed-*` / `.pending-*` names. */
    suspend fun scanFileSystemTrash(): List<FileListingResult>

    /** Q2: MediaStore queries filtered with QUERY_ARG_MATCH_TRASHED. */
    suspend fun queryMediaStoreTrash(): List<MediaQueryResult>
}
