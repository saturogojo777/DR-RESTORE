package com.drrestore.app.data.import

/**
 * Turns whatever the picker or a share intent hands over into a file name this app controls.
 *
 * A display name comes from another app and can contain anything: a path, a `..`, a newline, 4000
 * characters of emoji. It is never used as a path — only ever as a name inside one directory this app
 * created — and even then it is reduced to `[A-Za-z0-9._-]`, which also keeps `-wal` / `-journal`
 * detection possible because those suffixes survive.
 */
object ImportNaming {

    private val SIBLING_SUFFIXES = listOf("-journal", "-wal", "-shm")
    private const val MAX_NAME_LENGTH = 80
    private const val FALLBACK_NAME = "imported.db"

    fun sanitize(displayName: String?, fallback: String = FALLBACK_NAME): String {
        val raw = displayName
            ?.substringAfterLast('/')
            ?.substringAfterLast('\\')
            ?.trim()
            .orEmpty()
        val cleaned = buildString(raw.length) {
            for (character in raw) {
                append(if (character.isLetterOrDigit() || character in "._-") character else '_')
            }
        }.trimStart('.')
        if (cleaned.isBlank()) return fallback
        // keep the tail: that is where the extension lives, and a truncated name is better than none
        return if (cleaned.length <= MAX_NAME_LENGTH) cleaned else cleaned.takeLast(MAX_NAME_LENGTH).trimStart('.', '_')
    }

    /** `msgstore.db-wal` → `-wal`. Null when this file is a database rather than a sibling. */
    fun siblingSuffix(name: String): String? =
        SIBLING_SUFFIXES.firstOrNull { name.endsWith(it, ignoreCase = true) }?.lowercase()

    fun isSibling(name: String): Boolean = siblingSuffix(name) != null

    /**
     * `msgstore.db-wal` → `msgstore.db`. Siblings are copied next to the database as `<base><suffix>`
     * so that the engine pairs them by name and not by guesswork.
     */
    fun baseName(name: String): String {
        val suffix = siblingSuffix(name) ?: return name
        return name.dropLast(suffix.length).ifBlank { FALLBACK_NAME }
    }

    /** The `-shm` file is SQLite's shared-memory index: it carries no row bytes, so it is not kept. */
    fun isSharedMemoryIndex(name: String): Boolean = name.endsWith("-shm", ignoreCase = true)
}
