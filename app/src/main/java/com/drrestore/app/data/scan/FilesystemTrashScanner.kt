package com.drrestore.app.data.scan

import android.os.SystemClock
import com.drrestore.app.domain.model.FileListingResult
import com.drrestore.app.domain.model.StorageVolumeInfo
import com.drrestore.app.domain.model.TrashedFileHit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Q1 probe: can a plain `File` listing see MediaStore's trashed files?
 *
 * Trashing renames a file in place to `.trashed-<expiryEpochSeconds>-<originalName>`, so if the
 * File API can see it at all, the name alone proves it — no MediaStore involvement.
 * Read-only: only listFiles()/length()/lastModified() are touched.
 */
class FilesystemTrashScanner(private val volumeEnumerator: VolumeEnumerator) {

    suspend fun scanAll(): List<FileListingResult> = withContext(Dispatchers.IO) {
        volumeEnumerator.listVolumes().map { scanVolume(it) }
    }

    fun scanVolume(volume: StorageVolumeInfo): FileListingResult {
        val startedAt = SystemClock.elapsedRealtime()
        val rootPath = volume.rootPath
            ?: return emptyResult(volume, "no root path exposed for this volume", startedAt)

        val root = File(rootPath)
        if (!root.isDirectory || !root.canRead()) {
            return emptyResult(volume, "root not readable with current permissions", startedAt)
        }

        val queue = ArrayDeque<Pair<File, Int>>()
        queue.addLast(root to 0)
        val visited = HashSet<String>()
        val trashed = mutableListOf<TrashedFileHit>()
        val vendorBins = mutableListOf<String>()
        var directories = 0
        var entries = 0
        var pending = 0
        var denied = 0
        var budgetExhausted = false

        while (queue.isNotEmpty()) {
            if (entries >= MAX_ENTRIES || SystemClock.elapsedRealtime() - startedAt >= MAX_MILLIS) {
                budgetExhausted = true
                break
            }
            val (dir, depth) = queue.removeFirst()
            if (depth > MAX_DEPTH) continue
            if (!visited.add(dir.absolutePath)) continue

            // Android/data and Android/obb stay unreadable even with All-files access on API 30+.
            val parentName = dir.parentFile?.name
            if (parentName == "Android" && (dir.name == "data" || dir.name == "obb")) continue

            val children = try {
                dir.listFiles()
            } catch (security: SecurityException) {
                denied++
                null
            } catch (io: java.io.IOException) {
                denied++
                null
            }

            if (children == null) {
                denied++
                continue
            }
            directories++

            if (dir.name in VENDOR_BIN_NAMES) {
                children.take(MAX_VENDOR_SAMPLES).forEach { child ->
                    if (child.isFile) vendorBins += child.absolutePath
                }
            }

            for (child in children) {
                entries++
                if (entries >= MAX_ENTRIES) {
                    budgetExhausted = true
                    break
                }
                val name = child.name
                when {
                    child.isDirectory -> queue.addLast(child to depth + 1)

                    TRASHED_PATTERN.matches(name) -> {
                        val expiry = TRASHED_PATTERN.matchEntire(name)
                            ?.groupValues?.getOrNull(1)?.toLongOrNull()
                        trashed += TrashedFileHit(
                            path = child.absolutePath,
                            volumeId = volume.id,
                            sizeBytes = child.length(),
                            lastModifiedEpochMs = child.lastModified(),
                            expiresAtEpochSeconds = expiry,
                        )
                    }

                    PENDING_PATTERN.matches(name) -> pending++

                    else -> Unit
                }
            }
        }

        return FileListingResult(
            volumeId = volume.id,
            rootPath = rootPath,
            rootReadable = true,
            error = null,
            directoriesVisited = directories,
            entriesSeen = entries,
            trashedHits = trashed,
            pendingCount = pending,
            vendorBinHits = vendorBins.distinct(),
            deniedDirectories = denied,
            durationMs = SystemClock.elapsedRealtime() - startedAt,
            budgetExhausted = budgetExhausted,
        )
    }

    private fun emptyResult(volume: StorageVolumeInfo, error: String, startedAt: Long) = FileListingResult(
        volumeId = volume.id,
        rootPath = volume.rootPath,
        rootReadable = false,
        error = error,
        directoriesVisited = 0,
        entriesSeen = 0,
        trashedHits = emptyList(),
        pendingCount = 0,
        vendorBinHits = emptyList(),
        deniedDirectories = 0,
        durationMs = SystemClock.elapsedRealtime() - startedAt,
        budgetExhausted = false,
    )

    private companion object {
        val TRASHED_PATTERN = Regex("""^\.trashed-(\d+)-.+$""")
        val PENDING_PATTERN = Regex("""^\.pending-(\d+)-.+$""")
        const val MAX_ENTRIES = 150_000
        const val MAX_MILLIS = 25_000L
        const val MAX_DEPTH = 12
        const val MAX_VENDOR_SAMPLES = 20
        val VENDOR_BIN_NAMES = setOf(
            ".Trash", ".trash", ".trashBin", ".TrashBin", ".globalTrash", ".recycle", "recycle",
            ".Gallery2", "LOST.DIR", "dustbin", ".dustbin", "Trash", ".RecycleBin",
        )
    }
}
