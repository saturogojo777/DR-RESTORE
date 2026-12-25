package com.drrestore.app.data.sqlite

import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** Column as declared in `sqlite_master`: only the name and the declared type are needed. */
internal data class ColumnMeta(val name: String, val declaredType: String)

/** One table from `sqlite_master`, with the root page of its b-tree. */
internal data class TableMeta(val name: String, val rootPage: Int, val columns: List<ColumnMeta>) {
    val columnCount: Int get() = columns.size
}

/**
 * Record ("row") decoding, plus the validation that decides whether a row shaped by accident in a
 * page's leftover bytes may be presented as recovered data.
 */
internal object SqliteRecord {

    /** Serial types 1..6 carry fixed-width integers of this many bytes. */
    fun integerSize(serialType: Long): Int = when (serialType) {
        1L -> 1
        2L -> 2
        3L -> 3
        4L -> 4
        5L -> 6
        6L -> 8
        else -> 0
    }

    /**
     * Decodes a text value strictly. A lenient decode turns arbitrary page bytes into strings full of
     * replacement characters, which then look like a plausible column value and get reported as
     * recovered data — the schema text of page 1 is a particularly convincing example.
     */
    fun decodeText(raw: ByteArray, charset: Charset): String? {
        if (raw.isEmpty()) return ""
        val decoder = charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val text = try {
            decoder.decode(java.nio.ByteBuffer.wrap(raw)).toString()
        } catch (e: CharacterCodingException) {
            return null
        }
        if (text.indexOf('\uFFFD') >= 0) return null
        return text
    }

    /** Byte length of the value a serial type describes, or -1 for the reserved types 10 and 11. */
    fun serialTypeSize(serialType: Long): Int = when {
        serialType == 0L -> 0
        serialType in 1L..4L -> integerSize(serialType)
        serialType == 5L -> 6
        serialType == 6L -> 8
        serialType == 7L -> 8
        serialType == 8L || serialType == 9L -> 0
        serialType == 10L || serialType == 11L -> -1
        serialType >= 12L -> if (serialType % 2 == 0L) ((serialType - 12) / 2).toInt() else ((serialType - 13) / 2).toInt()
        else -> -1
    }

    /**
     * Decodes the values of a record whose serial-type array is already known.
     * Returns null when the bytes run out, so a wrong candidate offset is simply rejected.
     */
    fun decodeValues(types: List<Long>, buf: ByteArray, startPos: Int, charset: Charset): Pair<List<Any?>, Int>? {
        val values = ArrayList<Any?>(types.size)
        var pos = startPos
        for (type in types) {
            val size = serialTypeSize(type)
            if (size < 0) return null
            when {
                type == 0L -> values += null
                type in 1L..6L -> {
                    if (pos + size > buf.size) return null
                    var v = 0L
                    for (i in 0 until size) v = (v shl 8) or (buf.u8(pos + i).toLong())
                    // sign-extend
                    val shift = 64 - 8 * size
                    v = (v shl shift) shr shift
                    values += v
                    pos += size
                }
                type == 7L -> {
                    if (pos + 8 > buf.size) return null
                    var bits = 0L
                    for (i in 0 until 8) bits = (bits shl 8) or buf.u8(pos + i).toLong()
                    values += java.lang.Double.longBitsToDouble(bits)
                    pos += 8
                }
                type == 8L -> values += 0L
                type == 9L -> values += 1L
                else -> {
                    if (size == 0 || pos + size > buf.size) return null
                    val raw = buf.copyOfRange(pos, pos + size)
                    if (type % 2 == 0L) {
                        values += raw
                    } else {
                        values += decodeText(raw, charset) ?: return null
                    }
                    pos += size
                }
            }
        }
        return values to pos
    }

    /**
     * Decodes a complete record payload (its serial types start at the header-size varint).
     * With [strict] the record must consume the payload exactly, which is what makes carving safe.
     */
    fun decodePayload(payload: ByteArray, charset: Charset, strict: Boolean): List<Any?>? {
        val headerSize = payload.readVarint(0)?.value ?: return null
        if (headerSize <= 0 || headerSize > payload.size) return null
        val headerVarintBytes = payload.readVarint(0)!!.bytes
        val types = ArrayList<Long>()
        var pos = headerVarintBytes
        while (pos < headerSize) {
            val t = payload.readVarint(pos) ?: return null
            if (t.value == 10L || t.value == 11L) {
                if (strict) return null
                types += 0L
            } else {
                types += t.value
            }
            pos += t.bytes
        }
        if (pos != headerSize.toInt()) return null
        val decoded = decodeValues(types, payload, headerSize.toInt(), charset) ?: return null
        if (strict && decoded.second != payload.size) return null
        return decoded.first
    }

    /** Declared-type compatibility, the filter that stops random bytes from becoming "messages". */
    fun typeMatches(value: Any?, declaredType: String): Boolean {
        if (value == null) return true
        val declared = declaredType.uppercase()
        return when {
            declared.contains("INT") -> value is Long || value is Int
            declared.contains("CHAR") || declared.contains("CLOB") || declared.contains("TEXT") -> value is String
            declared.contains("BLOB") -> true
            declared.contains("REAL") || declared.contains("FLOA") || declared.contains("DOUB") ->
                value is Long || value is Int || value is Double || value is Float
            else -> true
        }
    }

    fun valuesFit(value: List<Any?>, table: TableMeta): Boolean {
        if (value.size != table.columnCount) return false
        for (i in value.indices) {
            if (!typeMatches(value[i], table.columns[i].declaredType)) return false
        }
        return true
    }

    /**
     * A carved row is only accepted when every text value is fully printable.
     *
     * Allowing a few control characters looks harmless and is not: the bytes of a record that was
     * read one byte off its start still decode into a row that fits the schema, and the only thing
     * that separates it from a real row is that its strings contain control bytes. Measured on the
     * message fixture, a 90 %-printable rule let 10 such fragments through; requiring plain text
     * lets none through, at the cost of not carving rows that genuinely contain raw newlines.
     */
    private fun isAcceptableText(text: String): Boolean {
        if (text.isEmpty() || text.length > 2048) return false
        for (ch in text) if (ch.isISOControl()) return false
        return true
    }

    fun textsOf(values: List<Any?>): List<String> = values.filterIsInstance<String>()

    fun looksLikeRow(values: List<Any?>, table: TableMeta): Boolean {
        if (values.size != table.columnCount) return false
        val texts = textsOf(values)
        if (texts.isEmpty()) return false
        return texts.all { isAcceptableText(it) }
    }

    fun matchTable(values: List<Any?>, tables: List<TableMeta>): TableMeta? =
        tables.firstOrNull { looksLikeRow(values, it) }

    /** Stable identity of a value list, used to dedupe the same row found by several layers. */
    fun signature(values: List<Any?>): String = values.joinToString("\u0001") { stringOf(it) }

    fun stringOf(value: Any?): String = when (value) {
        null -> ""
        is ByteArray -> value.joinToString("") { "%02x".format(it) }
        is Double -> if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()
        else -> value.toString()
    }
}

/**
 * The readings of the bytes at one offset. A deleted cell loses bytes from its front when SQLite
 * writes a four-byte freeblock header over it:
 *
 *  - [INTACT]  header-size byte survived, only the payload length is unknown
 *  - [RESYNC]  header-size byte gone, serial types start at the offset
 *  - [RESYNC_NULL] header-size byte *and* leading serial types gone; a lost leading type is
 *    reconstructed as NULL, which is exactly what an `INTEGER PRIMARY KEY` column stores
 */
internal enum class CarveMode(val label: String) {
    INTACT("INTACT"),
    RESYNC("RESYNC"),
    RESYNC_NULL1("RESYNC_NULL1"),
    RESYNC_NULL2("RESYNC_NULL2");

    companion object {
        fun ofDroppedTypes(dropped: Int): CarveMode = when (dropped) {
            0 -> RESYNC
            1 -> RESYNC_NULL1
            else -> RESYNC_NULL2
        }
    }
}

internal data class CarveCandidate(val types: List<Long>, val dataStart: Int, val mode: CarveMode)

/** Enumerates the record readings of the bytes at [offset] for a table with [columnCount] columns. */
internal fun carveCandidates(buf: ByteArray, offset: Int, columnCount: Int): List<CarveCandidate> {
    val out = ArrayList<CarveCandidate>(3)
    // INTACT: header-size varint present, types follow, data starts right after the header.
    val headerSize = buf.readVarint(offset)
    if (headerSize != null) {
        val hs = headerSize.value
        if (headerSize.bytes <= hs && hs <= 64 && offset + hs <= buf.size) {
            val types = ArrayList<Long>()
            var pos = offset + headerSize.bytes
            var ok = true
            while (pos < offset + hs) {
                val t = buf.readVarint(pos)
                if (t == null || t.value == 10L || t.value == 11L || t.value > 4096) {
                    ok = false
                    break
                }
                types += t.value
                pos += t.bytes
            }
            if (ok && types.size == columnCount && pos == offset + hs.toInt()) {
                out += CarveCandidate(types, offset + hs.toInt(), CarveMode.INTACT)
            }
        }
    }
    // RESYNC family: types start at the offset, leading types reconstructed as NULL.
    // Only one dropped type is needed: a freeblock header is exactly four bytes, which eats the
    // length varint, the rowid varint, the header-size byte and the first (NULL) serial type.
    // Dropping two types as well produced nothing but truncated fragments, so it is not attempted.
    for (dropped in 0..1) {
        val count = columnCount - dropped
        if (count < 1) continue
        val types = ArrayList<Long>(count)
        var pos = offset
        var ok = true
        while (types.size < count) {
            val t = buf.readVarint(pos)
            if (t == null || t.value == 10L || t.value == 11L || t.value > 4096) {
                ok = false
                break
            }
            types += t.value
            pos += t.bytes
        }
        if (!ok) continue
        repeat(dropped) { types.add(0, 0L) }
        out += CarveCandidate(types, pos, CarveMode.ofDroppedTypes(dropped))
    }
    return out
}
