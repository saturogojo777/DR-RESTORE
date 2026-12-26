package com.drrestore.app.domain.repository

import com.drrestore.app.domain.import.ImportOutcome

/**
 * Phase 7: the opposite direction to every other repository here — these bytes come *from* the user.
 *
 * A copy is only ever read: it is written once into app-private storage (the one place the app is
 * allowed to write besides an export), never back to where it came from, never opened through SQLite,
 * and never shared onward by this layer.
 */
interface DatabaseImportRepository {
    /**
     * Copies the handed-over [uris] into app storage and picks the database out of them, keeping
     * `-wal` / `-journal` files as siblings of the same name so the engine can pair them.
     */
    suspend fun import(uris: List<String>): ImportOutcome
}
