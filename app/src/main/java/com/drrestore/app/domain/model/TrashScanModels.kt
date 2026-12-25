package com.drrestore.app.domain.model

/** A file whose *name* marks it as trashed/pending, found by plain File listing (Q1). */
data class TrashedFileHit(
    val path: String,
    val volumeId: String,
    val sizeBytes: Long,
    val lastModifiedEpochMs: Long,
    val expiresAtEpochSeconds: Long?,
)

/** Result of sweeping one volume with the File API only (no MediaStore involved). */
data class FileListingResult(
    val volumeId: String,
    val rootPath: String?,
    val rootReadable: Boolean,
    val error: String?,
    val directoriesVisited: Int,
    val entriesSeen: Int,
    val trashedHits: List<TrashedFileHit>,
    val pendingCount: Int,
    val vendorBinHits: List<String>,
    val deniedDirectories: Int,
    val durationMs: Long,
    val budgetExhausted: Boolean,
)

/** One MediaStore trash row (Q2). */
data class MediaTrashRow(
    val collection: String,
    val volumeName: String?,
    val id: Long,
    val displayName: String?,
    val ownerPackage: String?,
    val dateExpiresEpochSeconds: Long?,
)

/** Result of a MediaStore query filtered by IS_TRASHED for one collection (Q2). */
data class MediaQueryResult(
    val collection: String,
    val volumeName: String,
    val matchMode: String,
    val rowCount: Int,
    val ownRowCount: Int,
    val foreignRowCount: Int,
    val unknownOwnerRowCount: Int,
    val ownerPackages: List<String>,
    val error: String?,
    val sampleRows: List<MediaTrashRow>,
)
