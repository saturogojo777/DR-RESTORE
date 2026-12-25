package com.drrestore.app.data.sqlite

import com.drrestore.app.domain.model.DatabaseScanTarget
import com.drrestore.app.domain.model.SkippedDatabase
import java.io.File

/** Limits for finding databases on shared storage. */
data class DiscoveryBudget(
    val maxEntries: Int = 60_000,
    val maxMillis: Long = 15_000,
    val maxDepth: Int = 12,
    /** Above this the engine is not run: the file is read into memory. */
    val maxDatabaseBytes: Long = 32L * 1024 * 1024,
    val maxDatabases: Int = 6,
)

data class DiscoveryResult(
    val targets: List<DatabaseScanTarget>,
    val skipped: List<SkippedDatabase>,
    val entriesSeen: Int,
    val directoriesVisited: Int,
    val deniedDirectories: Int,
    val budgetExhausted: Boolean,
)

/**
 * Finds SQLite databases that a non-rooted app is actually allowed to read.
 *
 * The important consequence: SMS/MMS databases (`/data/data/com.android.providers.telephony/…`)
 * are *not* reachable without root, so this pipeline targets what does live on shared storage —
 * WhatsApp's `Databases/` folder (under `Android/media`, which All-files access can read) and any
 * other app that keeps a database on the sdcard. `Android/data` and `Android/obb` stay excluded
 * because they are unreadable even with `MANAGE_EXTERNAL_STORAGE` on API 30+.
 */
class DatabaseDiscovery(
    private val now: () -> Long = System::currentTimeMillis,
) {

    fun discover(roots: List<Pair<String, String?>>, budget: DiscoveryBudget = DiscoveryBudget()): DiscoveryResult {
        val startedAt = now()
        val targets = mutableListOf<DatabaseScanTarget>()
        val skipped = mutableListOf<SkippedDatabase>()
        val seen = LinkedHashSet<String>()
        var entries = 0
        var directories = 0
        var denied = 0
        var exhausted = false

        outer@ for ((_, rootPath) in roots) {
            val root = rootPath?.let { File(it) } ?: continue
            if (!root.isDirectory || !root.canRead()) continue
            val queue = ArrayDeque<Pair<File, Int>>()
            val visited = HashSet<String>()
            queue.addLast(root to 0)
            while (queue.isNotEmpty()) {
                if (entries >= budget.maxEntries || now() - startedAt >= budget.maxMillis) {
                    exhausted = true
                    break@outer
                }
                val (dir, depth) = queue.removeFirst()
                if (depth > budget.maxDepth || !visited.add(dir.absolutePath)) continue
                val parent = dir.parentFile
                if (parent?.name == "Android" && (dir.name == "data" || dir.name == "obb")) continue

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
                    if (child.isDirectory) {
                        queue.addLast(child to depth + 1)
                        continue
                    }
                    if (!isDatabaseName(child.name)) continue
                    val path = child.absolutePath
                    if (!seen.add(path)) continue
                    val size = runCatching { child.length() }.getOrDefault(0L)
                    when {
                        size <= 0 -> skipped += SkippedDatabase(path, "empty file")
                        size > budget.maxDatabaseBytes ->
                            skipped += SkippedDatabase(path, "larger than ${budget.maxDatabaseBytes / (1024 * 1024)} MB")
                        targets.size >= budget.maxDatabases ->
                            skipped += SkippedDatabase(path, "database limit reached")
                        !child.canRead() -> skipped += SkippedDatabase(path, "not readable")
                        else -> targets += DatabaseScanTarget(
                            path = path,
                            sizeBytes = size,
                            hasWal = File("$path-wal").isFile,
                            hasJournal = File("$path-journal").isFile,
                        )
                    }
                }
            }
        }
        return DiscoveryResult(targets, skipped, entries, directories, denied, exhausted)
    }

    companion object {
        /** `-wal`, `-shm` and `-journal` belong to their database and are read with it. */
        val DATABASE_SUFFIXES = listOf(".db", ".sqlite", ".sqlite3", ".db3")

        fun isDatabaseName(name: String): Boolean {
            val lower = name.lowercase()
            if (lower.endsWith("-wal") || lower.endsWith("-shm") || lower.endsWith("-journal")) return false
            return DATABASE_SUFFIXES.any { lower.endsWith(it) }
        }
    }
}
