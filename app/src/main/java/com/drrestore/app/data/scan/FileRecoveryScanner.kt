package com.drrestore.app.data.scan

import com.drrestore.app.domain.model.FileEvidence
import com.drrestore.app.domain.model.FileScanResult
import com.drrestore.app.domain.model.FileScanStats
import com.drrestore.app.domain.model.RecoveredFile
import java.io.File

/** One shared-storage root to walk, with the volume id used to label its hits. */
data class ScanRoot(val volumeId: String, val rootPath: String?)

/** Hard limits, so a phone with 200k files cannot turn a scan into a hang. */
data class ScanBudget(
    val maxEntries: Int = 150_000,
    val maxMillis: Long = 25_000,
    val maxDepth: Int = 14,
)

/**
 * File-level recovery pipeline.
 *
 * Nothing here uses Android APIs, so the classification rules are unit-tested on real temporary
 * directories: a `.trashed-<expiry>-<name>` file is MediaStore's 30-day bin, `.pending-...` is its
 * 7-day staging name, and the OEM bins plus thumbnail and dot folders are the places where deleted
 * media survives after the MediaStore row is gone.
 *
 * The scanner is read-only: it calls `listFiles()`, `length()` and `lastModified()` only.
 */
class FileRecoveryScanner(
    private val now: () -> Long = System::currentTimeMillis,
) {

    fun scan(roots: List<ScanRoot>, budget: ScanBudget = ScanBudget()): FileScanResult {
        val files = LinkedHashMap<String, RecoveredFile>()
        val stats = mutableListOf<FileScanStats>()
        for (root in roots) {
            val result = scanRoot(root, budget, files)
            stats += result
        }
        return FileScanResult(files.values.toList(), stats)
    }

    private fun scanRoot(
        root: ScanRoot,
        budget: ScanBudget,
        into: MutableMap<String, RecoveredFile>,
    ): FileScanStats {
        val startedAt = now()
        val path = root.rootPath
            ?: return FileScanStats(
                volumeId = root.volumeId,
                rootPath = null,
                readable = false,
                directoriesVisited = 0,
                entriesSeen = 0,
                deniedDirectories = 0,
                durationMs = 0,
                budgetExhausted = false,
                error = "no root path exposed for this volume",
            )
        val rootDir = File(path)
        if (!rootDir.isDirectory || !rootDir.canRead()) {
            return FileScanStats(
                volumeId = root.volumeId,
                rootPath = path,
                readable = false,
                directoriesVisited = 0,
                entriesSeen = 0,
                deniedDirectories = 0,
                durationMs = now() - startedAt,
                budgetExhausted = false,
                error = "root not readable with the current permissions",
            )
        }

        val queue = ArrayDeque<Pair<File, Int>>()
        queue.addLast(rootDir to 0)
        val visited = HashSet<String>()
        var directories = 0
        var entries = 0
        var denied = 0
        var exhausted = false

        while (queue.isNotEmpty()) {
            if (entries >= budget.maxEntries || now() - startedAt >= budget.maxMillis) {
                exhausted = true
                break
            }
            val (dir, depth) = queue.removeFirst()
            if (depth > budget.maxDepth) continue
            if (!visited.add(dir.absolutePath)) continue
            if (isUnreadablePlatformDirectory(dir)) continue

            val children = try {
                dir.listFiles()
            } catch (security: SecurityException) {
                null
            } catch (io: java.io.IOException) {
                null
            }
            if (children == null) {
                denied++
                continue
            }
            directories++

            for (child in children) {
                entries++
                if (entries >= budget.maxEntries) {
                    exhausted = true
                    break
                }
                if (child.isDirectory) {
                    queue.addLast(child to depth + 1)
                    continue
                }
                val evidence = classify(child, dir) ?: continue
                val key = child.absolutePath
                if (into.containsKey(key)) continue
                into[key] = RecoveredFile(
                    path = key,
                    name = child.name,
                    sizeBytes = runCatching { child.length() }.getOrDefault(0L),
                    lastModifiedEpochMs = runCatching { child.lastModified() }.getOrDefault(0L),
                    expiresAtEpochSeconds = expiryOf(child.name),
                    evidence = evidence,
                    volumeId = root.volumeId,
                )
            }
        }

        return FileScanStats(
            volumeId = root.volumeId,
            rootPath = path,
            readable = true,
            directoriesVisited = directories,
            entriesSeen = entries,
            deniedDirectories = denied,
            durationMs = now() - startedAt,
            budgetExhausted = exhausted,
        )
    }

    companion object {
        /** MediaStore trash naming, straight from AOSP `FileUtils`: `(?i)^\.(pending|trashed)-(\d+)-([^/]+)$` */
        val TRASH_PATTERN = Regex("""^\.trashed-(\d+)-.+$""")
        val PENDING_PATTERN = Regex("""^\.pending-(\d+)-.+$""")

        val THUMBNAIL_DIRS = setOf(".thumbnails", ".thumbnail", "thumbnails", ".thumbs", "thumb")
        val OEM_BIN_DIRS = setOf(
            ".Trash", ".trash", ".trashBin", ".TrashBin", ".globalTrash", ".recycle", "recycle",
            ".Gallery2", "LOST.DIR", "dustbin", ".dustbin", "Trash", ".RecycleBin", ".deleted",
        )
        val IGNORED_FILE_NAMES = setOf(".nomedia", ".DS_Store", "Thumbs.db")

        private fun isUnreadablePlatformDirectory(dir: File): Boolean {
            // Android/data and Android/obb stay unreadable even with All-files access on API 30+.
            val parent = dir.parentFile ?: return false
            return parent.name == "Android" && (dir.name == "data" || dir.name == "obb")
        }

        fun expiryOf(name: String): Long? =
            (TRASH_PATTERN.matchEntire(name) ?: PENDING_PATTERN.matchEntire(name))
                ?.groupValues?.getOrNull(1)?.toLongOrNull()

        /**
         * Decides whether [file] (a child of [parentDir]) is evidence of deletion. The directory
         * names are checked on the path below the scan root, so `DCIM/.thumbnails/123.jpg` and
         * `MIUI/Gallery/cloud/.trashBin/…` are recognised regardless of the volume layout.
         */
        fun classify(file: File, parentDir: File): FileEvidence? {
            val name = file.name
            if (name in IGNORED_FILE_NAMES) return null
            if (TRASH_PATTERN.matches(name)) return FileEvidence.TRASH_NAME
            if (PENDING_PATTERN.matches(name)) return FileEvidence.PENDING_NAME

            var dir: File? = parentDir
            var sawHidden = false
            var guard = 0
            while (dir != null && guard++ < 40) {
                val dirName = dir.name
                if (dirName in THUMBNAIL_DIRS) return FileEvidence.THUMBNAIL_CACHE
                if (dirName in OEM_BIN_DIRS) return FileEvidence.OEM_TRASH_BIN
                if (dirName.startsWith(".") && dirName.isNotEmpty()) sawHidden = true
                dir = dir.parentFile
            }
            if (sawHidden) return FileEvidence.HIDDEN_FOLDER
            // anything else is live user media, which is not evidence of a deletion
            return null
        }
    }
}
