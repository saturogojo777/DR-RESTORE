#!/usr/bin/env python3
"""
Prototype of the recovery algorithm that is ported to Kotlin in
app/src/main/java/com/drrestore/app/data/sqlite/. Kept in the repo so the measured
recall numbers in PHASE2_NOTES.md can be reproduced without a JVM.

    python3 tools/prototype_recover.py
"""
import json
import os
import re
import struct
import time

FIX = os.path.join("app", "src", "test", "resources", "sqlite")


# ---------------------------------------------------------------- varints / records
def read_varint(buf, off):
    value = 0
    for i in range(9):
        b = buf[off + i]
        if i == 8:
            return (value << 8) | b, 9
        value = (value << 7) | (b & 0x7F)
        if not b & 0x80:
            return value, i + 1
    raise ValueError("bad varint")


def decode_record(payload, encoding, strict=False):
    header_size, n = read_varint(payload, 0)
    if header_size <= 0 or header_size > len(payload):
        raise ValueError("bad header size")
    types = []
    off = n
    while off < header_size:
        t, k = read_varint(payload, off)
        types.append(t)
        off += k
    values = []
    off = header_size
    for t in types:
        if t == 0:
            values.append(None)
        elif t in (1, 2, 3, 4, 5, 6):
            size = {1: 1, 2: 2, 3: 3, 4: 4, 5: 6, 6: 8}[t]
            raw = payload[off:off + size]
            if len(raw) < size:
                raise ValueError("truncated int")
            values.append(int.from_bytes(raw, "big", signed=True))
            off += size
        elif t == 7:
            values.append(struct.unpack(">d", payload[off:off + 8])[0])
            off += 8
        elif t in (8, 9):
            values.append(0 if t == 8 else 1)
        elif t >= 12:
            size = (t - 12) // 2 if t % 2 == 0 else (t - 13) // 2
            raw = payload[off:off + size]
            if len(raw) < size:
                raise ValueError("truncated text/blob")
            if t % 2 == 0:
                values.append(raw)                                  # blob
            else:
                values.append(raw.decode(encoding, errors="replace"))
            off += size
        else:
            if strict:
                raise ValueError("reserved serial type")
            values.append(None)
    if strict and off != len(payload):
        raise ValueError("trailing payload bytes")
    return values


# ---------------------------------------------------------------- file structures
class SqliteFile:
    def __init__(self, data):
        self.data = data
        if data[:16] != b"SQLite format 3\x00":
            raise ValueError("not a SQLite file")
        raw = int.from_bytes(data[16:18], "big")
        self.page_size = 65536 if raw == 1 else raw
        self.reserved = data[20]
        self.usable = self.page_size - self.reserved
        enc = int.from_bytes(data[56:60], "big")
        self.encoding = "utf-16-le" if enc == 2 else "utf-16-be" if enc == 3 else "utf-8"
        self.page_count = int.from_bytes(data[28:32], "big") or len(data) // self.page_size
        self.freelist_head = int.from_bytes(data[32:36], "big")
        self.freelist_count = int.from_bytes(data[36:40], "big")

    def page(self, no):
        start = (no - 1) * self.page_size
        return self.data[start:start + self.page_size]


def btree_header(page, page_no):
    """Page 1 has the 100-byte file header first. Leaf pages have an 8-byte b-tree header and the
    cell pointer array starts right after it; interior pages have 12 bytes because the right-most
    child pointer sits at offset 8 — reading both with the same offset silently loses every page
    that hangs off an interior node's cell array."""
    base = 100 if page_no == 1 else 0
    ptype = page[base]
    interior = ptype in (2, 5)
    hdr = 12 if interior else 8
    cell_count = int.from_bytes(page[base + 3:base + 5], "big")
    return {
        "type": ptype,
        "base": base,
        "freeblock": int.from_bytes(page[base + 1:base + 3], "big"),
        "cell_count": cell_count,
        "content_start": int.from_bytes(page[base + 5:base + 7], "big") or 65536,
        "fragmented": page[base + 7],
        "rightmost": int.from_bytes(page[base + 8:base + 12], "big") if interior else 0,
        "pointer_array": [int.from_bytes(page[base + hdr + 2 * i:base + hdr + 2 + 2 * i], "big")
                          for i in range(cell_count)],
    }


def freeblock_chain(page, page_no):
    h = btree_header(page, page_no)
    out, off = [], h["freeblock"]
    while off and off + 4 <= len(page):
        nxt = int.from_bytes(page[off:off + 2], "big")
        size = int.from_bytes(page[off + 2:off + 4], "big")
        if size < 4 or off + size > len(page):
            break
        out.append((off, size))
        off = nxt
    return out


def read_cell(page, off, usable, page_no):
    """Table-leaf cell: varint payload length, varint rowid, payload (with overflow)."""
    payload_len, n1 = read_varint(page, off)
    rowid, n2 = read_varint(page, off + n1)
    if payload_len < 0 or payload_len > 100_000_000:
        raise ValueError("payload size")
    max_local = usable - 35
    if payload_len <= max_local:
        payload = page[off + n1 + n2: off + n1 + n2 + payload_len]
    else:
        local = max_local
        payload = page[off + n1 + n2: off + n1 + n2 + local]
        if len(payload) != local:
            raise ValueError("short local payload")
    return rowid, payload


# ---------------------------------------------------------------- schema
def parse_schema(db):
    """Live sqlite_master rows -> {table: {columns, root}} plus all known table names."""
    tables = {}
    page = db.page(1)
    h = btree_header(page, 1)
    cells = list(h["pointer_array"])
    # the schema tree may be deeper than one page; follow interior pages
    stack = [1]
    seen = set()
    while stack:
        no = stack.pop()
        if no in seen:
            continue
        seen.add(no)
        p = db.page(no)
        hh = btree_header(p, no)
        if hh["type"] == 5:
            for off in hh["pointer_array"]:
                child = int.from_bytes(p[off:off + 4], "big")
                stack.append(child)
        elif hh["type"] == 13:
            for off in hh["pointer_array"]:
                try:
                    rowid, payload = read_cell(p, off, db.usable, no)
                    values = decode_record(payload, db.encoding)
                except Exception:
                    continue
                if len(values) < 5 or values[0] != "table":
                    continue
                name, root, sql = values[1], values[3], values[4]
                if not isinstance(sql, str) or not isinstance(root, int):
                    continue
                cols = re.search(r"\((.*)\)", sql, re.S)
                if not cols:
                    continue
                columns, types = [], []
                for part in re.split(r",(?![^()]*\))", cols.group(1)):
                    part = part.strip()
                    if not part or part.upper().startswith(("PRIMARY KEY", "UNIQUE", "FOREIGN", "CHECK", "CONSTRAINT")):
                        continue
                    words = part.split()
                    columns.append(words[0].strip('"`[]'))
                    types.append(words[1].upper() if len(words) > 1 else "")
                tables[name] = {"root": root, "columns": columns, "types": types, "sql": sql}
    return tables


def walk_tree(db, root):
    """Pages belonging to a b-tree, plus live rowids."""
    pages, rowids, stack, seen = [], set(), [root], set()
    while stack:
        no = stack.pop()
        if no in seen or no < 1 or no > db.page_count:
            continue
        seen.add(no)
        p = db.page(no)
        h = btree_header(p, no)
        if h["type"] not in (2, 5, 10, 13):
            continue
        pages.append((no, h["type"]))
        if h["type"] in (5, 2):
            for off in h["pointer_array"]:
                stack.append(int.from_bytes(p[off:off + 4], "big"))
            if h["rightmost"]:
                stack.append(h["rightmost"])
        if h["type"] == 13:
            for off in h["pointer_array"]:
                try:
                    rowid, _ = read_cell(p, off, db.usable, no)
                    rowids.add(rowid)
                except Exception:
                    pass
    return pages, rowids


# ---------------------------------------------------------------- recovery sources
def looks_like_text(values, columns):
    texts = [v for v in values if isinstance(v, str)]
    if not texts:
        return False
    for t in texts:
        if not t or len(t) > 4096:
            return False
        printable = sum(1 for ch in t if ch.isprintable())
        if printable / len(t) < 0.9:
            return False
    return len(values) == len(columns)


def match_table(values, tables):
    for name, meta in tables.items():
        if len(values) == len(meta["columns"]) and looks_like_text(values, meta["columns"]):
            return name
    return None


def type_ok(value, declared):
    d = declared or ""
    if value is None:
        return True
    if "INT" in d:
        return isinstance(value, int) and not isinstance(value, bool)
    if "CHAR" in d or "CLOB" in d or "TEXT" in d:
        return isinstance(value, str)
    if "BLOB" in d:
        return True
    if "REAL" in d or "FLOA" in d or "DOUB" in d:
        return isinstance(value, (int, float))
    return True


def values_fit(values, meta):
    if len(values) != len(meta["columns"]):
        return False
    types = meta.get("types") or [""] * len(values)
    return all(type_ok(v, t) for v, t in zip(values, types))


def _decode_values(types, buf, data_pos, encoding, strict=True):
    values = []
    for t in types:
        if t == 0:
            values.append(None)
        elif t in (1, 2, 3, 4, 5, 6):
            size = {1: 1, 2: 2, 3: 3, 4: 4, 5: 6, 6: 8}[t]
            raw = buf[data_pos:data_pos + size]
            if len(raw) < size:
                raise ValueError("truncated int")
            values.append(int.from_bytes(raw, "big", signed=True))
            data_pos += size
        elif t == 7:
            if data_pos + 8 > len(buf):
                raise ValueError("truncated real")
            values.append(struct.unpack(">d", buf[data_pos:data_pos + 8])[0])
            data_pos += 8
        elif t in (8, 9):
            values.append(0 if t == 8 else 1)
        elif t >= 12:
            size = (t - 12) // 2 if t % 2 == 0 else (t - 13) // 2
            if size == 0 or data_pos + size > len(buf):
                raise ValueError("truncated value")
            raw = buf[data_pos:data_pos + size]
            values.append(raw if t % 2 == 0 else raw.decode(encoding, errors="strict"))
            data_pos += size
        else:
            raise ValueError("reserved serial type")
    return values, data_pos


def _candidates(buf, off, want):
    """Two record readings of the bytes at `off`:
       INTACT - the header-size byte survived, only the payload length is unknown
       RESYNC - a freeblock header overwrote the first bytes, so the serial types are at `off`
       Yields (types, data_pos, mode)."""
    # INTACT
    try:
        hs, n = read_varint(buf, off)
        if n <= hs <= 64 and off + hs <= len(buf):
            types, pos = [], off + n
            while pos < off + hs:
                t, k = read_varint(buf, pos)
                types.append(t)
                pos += k
            if len(types) == want and pos == off + hs:
                yield types, off + hs, "INTACT"
    except Exception:
        pass
    # RESYNC / RESYNC_NULL: the freeblock header ate the length varint, the rowid varint, the
    # header-size byte and - when the rowid needs two bytes - the first serial type as well. A
    # lost leading type is reconstructed as NULL, which is exactly what an INTEGER PRIMARY KEY
    # alias stores in the record.
    for dropped in range(0, 2):     # 1 covers the 4-byte freeblock header; 2 produced only noise
        count = want - dropped
        if count < 1:
            continue
        try:
            types, pos = [], off
            while len(types) < count:
                t, k = read_varint(buf, pos)
                if t in (10, 11) or t > 4096:
                    raise ValueError("bad serial type")
                types.append(t)
                pos += k
        except Exception:
            continue
        yield [0] * dropped + types, pos, ("RESYNC" if dropped == 0 else f"RESYNC_NULL{dropped}")


def live_cell_intervals(page, usable, page_no):
    """Byte ranges occupied by live cells. A record carved from *inside* a live cell is an artifact
    of an older page generation, not a deleted row, so those offsets are skipped."""
    h = btree_header(page, page_no)
    out = []
    for off in h["pointer_array"]:
        try:
            payload_len, n1 = read_varint(page, off)
            rowid, n2 = read_varint(page, off + n1)
        except Exception:
            continue
        max_local = usable - 35
        local = payload_len if payload_len <= max_local else max_local
        out.append((off, off + n1 + n2 + local))
    return out


def carve_records(buf, start, end, tables, encoding, blocked=()):
    """Record-level carving for cells whose framing bytes are damaged or absent.

    Two readings are tried per offset (see _candidates). A candidate is accepted only when the
    record matches a known table's declared column count *and* declared column types, and every
    text value is printable — the structure of the record itself is the only evidence used.
    """
    out, seen = [], set()
    blocked_ranges = list(blocked)
    for off in range(start, max(start, end)):
        if any(lo < off < hi for lo, hi in blocked_ranges):
            continue
        for table, meta in tables.items():
            # One reading per offset: the most intact one wins, so an offset cannot produce both the
            # real row and a shifted misreading of the same bytes.
            for types, data_pos, mode in _candidates(buf, off, len(meta["columns"])):
                try:
                    values, _ = _decode_values(types, buf, data_pos, encoding)
                except Exception:
                    continue
                if not values_fit(values, meta):
                    continue
                texts = [v for v in values if isinstance(v, str)]
                if not texts or any(not t or len(t) > 2048 or not t.isprintable() for t in texts):
                    continue
                key = (table, tuple(str(v) for v in values))
                if key in seen:
                    continue
                seen.add(key)
                out.append({"table": table, "rowid": None, "values": values,
                            "offset": off, "mode": mode})
                break
    return out


def scan_region_for_records(buf, start, end, usable, tables, encoding, skip_offsets=()):
    """Carve cells out of a byte range: every offset is tried as 'payload-len varint, rowid
    varint, record', and only a fully consistent record is accepted (strict decode)."""
    found, seen = [], set()
    skip = set(skip_offsets)
    for off in range(start, max(start, end)):
        if off in skip:
            continue
        try:
            rowid, payload = read_cell(buf, off, usable, 2)
            values = decode_record(payload, encoding, strict=True)
        except Exception:
            continue
        if rowid <= 0:
            continue
        name = match_table(values, tables)
        if not name:
            continue
        key = (name, rowid, tuple(str(v) for v in values))
        if key in seen:
            continue
        seen.add(key)
        found.append({"table": name, "rowid": rowid, "values": values, "offset": off})
    return found


def recover_page_regions(db, tables):
    """In-page sources, scanned on the pages a table's b-tree actually owns:
      FREEBLOCK       - blocks on the freeblock chain
      PAGE_SLACK      - the unallocated gap between pointer array and cell content area
      PAGE_CARVE      - framed cells that survived inside the cell content area
      PAGE_CARVE_RESYNC - record-level carving for cells whose framing bytes were destroyed

    A page may only produce rows for the table that owns it: the leftover bytes of a message page
    are not chat rows just because they can be misread that way. Offsets inside a live cell are
    skipped, because those bytes belong to a row that still exists."""
    out = []
    for table, meta in tables.items():
        own = {table: meta}
        pages, _ = walk_tree(db, meta["root"])
        for no, ptype in pages:
            if ptype not in (10, 13):
                continue
            p = db.page(no)
            h = btree_header(p, no)
            live_offsets = set(h["pointer_array"])
            blocked = live_cell_intervals(p, db.usable, no)
            for off, size in freeblock_chain(p, no):
                out += [{**r, "source": "FREEBLOCK", "page": no}
                        for r in scan_region_for_records(p, off, off + min(size, 128), db.usable,
                                                         own, db.encoding, live_offsets)]
            gap_start = (h["base"] + (12 if h["type"] in (2, 5) else 8)
                         + 2 * len(h["pointer_array"]))
            if h["content_start"] > gap_start:
                out += [{**r, "source": "PAGE_SLACK", "page": no}
                        for r in scan_region_for_records(p, gap_start, min(h["content_start"], gap_start + 1024),
                                                         db.usable, own, db.encoding, live_offsets)]
            out += [{**r, "source": "PAGE_CARVE", "page": no}
                    for r in scan_region_for_records(p, h["content_start"], db.usable,
                                                     db.usable, own, db.encoding, live_offsets)]
            out += [{**r, "source": "PAGE_CARVE_RESYNC", "page": no}
                    for r in carve_records(p, h["content_start"], db.usable, own, db.encoding, blocked)]
    return out


def recover_freelist(db, tables):
    out, trunk = [], db.freelist_head
    guard = 0
    while trunk and guard < 10_000:
        guard += 1
        p = db.page(trunk)
        if len(p) < 8:
            break
        leaves = int.from_bytes(p[4:8], "big")
        for i in range(min(leaves, (db.page_size - 8) // 4)):
            no = int.from_bytes(p[8 + 4 * i:12 + 4 * i], "big")
            if not no:
                continue
            lp = db.page(no)
            h = btree_header(lp, no)                       # freelist leaf pages are untouched
            if h["type"] not in (10, 13):
                continue
            for off in h["pointer_array"]:
                try:
                    rowid, payload = read_cell(lp, off, db.usable, no)
                    values = decode_record(payload, db.encoding)
                except Exception:
                    continue
                name = match_table(values, tables)
                if name:
                    out.append({"table": name, "rowid": rowid, "values": values,
                                "source": "FREELIST_PAGE", "page": no})
        trunk = int.from_bytes(p[0:4], "big")
    return out


def wal_checksum(buf, big_endian, s0, s1):
    for i in range(0, len(buf) - 7, 8):
        x0 = int.from_bytes(buf[i:i + 4], "big" if big_endian else "little")
        x1 = int.from_bytes(buf[i + 4:i + 8], "big" if big_endian else "little")
        s0 = (s0 + x0 + s1) & 0xFFFFFFFF
        s1 = (s1 + x1 + s0) & 0xFFFFFFFF
    return s0, s1


def read_wal_frames(wal_path, default_page_size):
    """Returns the valid frames in file order plus stats. A frame is trusted only if both salts and
    both cumulative checksums agree with the running checksum of the WAL header."""
    frames, stats = [], {"frames": 0, "valid": 0, "pages": 0, "historical_frames": 0}
    if not os.path.exists(wal_path):
        return frames, default_page_size, stats
    data = open(wal_path, "rb").read()
    if len(data) < 32:
        return frames, default_page_size, stats
    magic = int.from_bytes(data[0:4], "big")
    if magic not in (0x377F0682, 0x377F0683):
        return frames, default_page_size, stats
    big_endian = magic == 0x377F0683
    page_size = int.from_bytes(data[8:12], "big") or default_page_size
    salt1 = int.from_bytes(data[16:20], "big")
    salt2 = int.from_bytes(data[20:24], "big")
    s0, s1 = wal_checksum(data[0:24], big_endian, 0, 0)
    off = 32
    while off + 24 + page_size <= len(data):
        fh = data[off:off + 24]
        page = data[off + 24: off + 24 + page_size]
        stats["frames"] += 1
        cand0, cand1 = wal_checksum(fh[0:8] + page, big_endian, s0, s1)
        ok = (int.from_bytes(fh[8:12], "big") == salt1
              and int.from_bytes(fh[12:16], "big") == salt2
              and cand0 == int.from_bytes(fh[16:20], "big")
              and cand1 == int.from_bytes(fh[20:24], "big"))
        if ok:
            stats["valid"] += 1
            s0, s1 = cand0, cand1
            frames.append((int.from_bytes(fh[0:4], "big"), page))
        off += 24 + page_size
    return frames, page_size, stats


def merged_image(db_bytes, frames, page_size):
    """The database as SQLite would read it: the main file with the newest WAL frame per page on
    top. Parsing the schema or the live rows out of the main file alone is wrong whenever the
    schema page itself sits in the WAL."""
    image = bytearray(db_bytes)
    latest = {}
    for page_no, page in frames:
        latest[page_no] = page
    for page_no, page in latest.items():
        need = page_no * page_size
        if len(image) < need:
            image.extend(b"\x00" * (need - len(image)))
        image[(page_no - 1) * page_size: need] = page
    return bytes(image), latest


def wal_historical_rows(frames, latest, tables, usable, encoding):
    """Rows from every frame that is NOT the newest image of its page: those page versions were
    superseded by a later commit, which is exactly the evidence a live database no longer shows."""
    out, stats = [], {"historical_frames": 0}
    for page_no, page in frames:
        if latest.get(page_no) is page:
            continue
        stats["historical_frames"] += 1
        h = btree_header(page, page_no)
        if h["type"] not in (10, 13):
            continue
        for c in h["pointer_array"]:
            try:
                rowid, payload = read_cell(page, c, usable, page_no)
                values = decode_record(payload, encoding, strict=True)
            except Exception:
                continue
            name = match_table(values, tables)
            if name:
                out.append({"table": name, "rowid": rowid, "values": values,
                            "source": "WAL_FRAME", "page": page_no})
    return out, stats


def journal_nonces(data, sector, page_size):
    """Every journal section starts with its own 28-byte header and a fresh nonce, so a single nonce
    read from offset 0 only validates the first section. A header is only believed when its magic is
    correct or (for a hot journal) its page-size field matches the database."""
    magic = bytes([0xD9, 0xD5, 0x05, 0xF9, 0x20, 0xA1, 0x63, 0xD7])
    nonces = set()
    for i in range(0, max(0, len(data) - 28) + 1, sector):
        n = int.from_bytes(data[i + 12:i + 16], "big")
        declared = int.from_bytes(data[i + 24:i + 28], "big")
        if not n:
            continue
        if data[i:i + 8] == magic or declared == page_size:
            nonces.add(n)
    return nonces


def journal_checksum(page, nonce):
    acc, x = nonce, len(page) - 200
    while x > 0:                     # SQLite: i = pageSize-200; while(i>0) { cksum += aData[i]; i -= 200; }
        acc = (acc + page[x]) & 0xFFFFFFFF
        x -= 200
    return acc


def recover_journal(db, journal_path, tables):
    """Rollback-journal page records are byte-exact pre-transaction page images, i.e. the strongest
    evidence available. Records are located by validating their checksum against the nonce of the
    section they belong to, so a damaged or zeroed header does not hide them."""
    out, stats = [], {"pages": 0, "valid": 0, "header_magic": None, "sections": 0}
    if not os.path.exists(journal_path):
        return out, stats
    data = open(journal_path, "rb").read()
    if len(data) < 64:
        return out, stats
    expected = bytes([0xD9, 0xD5, 0x05, 0xF9, 0x20, 0xA1, 0x63, 0xD7])
    stats["header_magic"] = "valid" if data[:8] == expected else "zeroed/uncommitted"
    page_size = int.from_bytes(data[24:28], "big") or db.page_size
    sector = max(512, int.from_bytes(data[20:24], "big") or 512)
    seen_pages = set()
    for off in range(sector, len(data) - (4 + page_size + 4) + 1, 4):
        page_no = int.from_bytes(data[off:off + 4], "big")
        if page_no < 1 or page_no > max(db.page_count, 1) + 1024:
            continue
        page = data[off + 4: off + 4 + page_size]
        stored = int.from_bytes(data[off + 4 + page_size: off + 8 + page_size], "big")
        stats["pages"] += 1
        nonces = journal_nonces(data, sector, page_size)
        ok = any(journal_checksum(page, n) == stored for n in nonces)
        if not ok:
            continue
        stats["valid"] += 1
        if page_no in seen_pages:
            continue
        seen_pages.add(page_no)
        h = btree_header(page, page_no)
        if h["type"] not in (10, 13):
            continue
        for c in h["pointer_array"]:
            try:
                rowid, payload = read_cell(page, c, db.usable, page_no)
                values = decode_record(payload, db.encoding, strict=True)
            except Exception:
                continue
            name = match_table(values, tables)
            if name:
                out.append({"table": name, "rowid": rowid, "values": values,
                            "source": "JOURNAL_PAGE", "page": page_no})
    stats["sections"] = len(journal_nonces(data, sector, page_size))
    return out, stats


# ---------------------------------------------------------------- driver
def recover(db_path, wal_path=None, journal_path=None):
    raw = open(db_path, "rb").read()
    base = SqliteFile(raw)
    frames, page_size, wal_stats = read_wal_frames(
        wal_path or (db_path + "-wal"), base.page_size)
    if frames:
        image, latest = merged_image(raw, frames, page_size)
        db = SqliteFile(image)
    else:
        latest = {}
        db = base
    tables = parse_schema(db)
    live = []
    for name, meta in tables.items():
        pages, _ = walk_tree(db, meta["root"])
        for no, ptype in pages:
            if ptype != 13:
                continue
            p = db.page(no)
            for off in btree_header(p, no)["pointer_array"]:
                try:
                    rowid, payload = read_cell(p, off, db.usable, no)
                    values = decode_record(payload, db.encoding, strict=True)
                except Exception:
                    continue
                live.append({"table": name, "rowid": rowid, "values": values,
                             "source": "LIVE", "page": no})
    recovered = []
    recovered += recover_page_regions(db, tables)
    recovered += recover_freelist(db, tables)
    owner = {}
    for name, meta in tables.items():
        pages, _ = walk_tree(db, meta["root"])
        for no, _ptype in pages:
            owner.setdefault(no, name)
    recovered += carve_file(db, tables, owner)
    wal_rows, hist_stats = wal_historical_rows(frames, latest, tables, db.usable, db.encoding)
    wal_stats.update(hist_stats)
    recovered += wal_rows
    jrn_rows, jrn_stats = recover_journal(db, journal_path or (db_path + "-journal"), tables)
    recovered += jrn_rows

    live_text_index = {}
    live_text_any = set()          # every text still visible in some live row, any table
    for r in live:
        for v in r["values"]:
            if isinstance(v, str) and len(v) >= 4:
                live_text_index.setdefault(r["table"], set()).add(v)
                live_text_any.add(v)
    live_keys = {(r["table"], r["rowid"]) for r in live}
    live_sigs = {(r["table"], tuple(str(v) for v in r["values"])) for r in live}
    dedup = {}
    for row in recovered:
        sig = (row["table"], tuple(str(v) for v in row["values"]))
        if sig in live_sigs:
            continue                                  # identical row still present: still live
        if row["rowid"] is not None and (row["table"], row["rowid"]) in live_keys:
            continue                                  # rowid occupied by a live row: still live
        if row["source"] in ("PAGE_CARVE", "PAGE_CARVE_RESYNC", "FILE_CARVE", "FREE_BLOCK", "PAGE_SLACK"):
            texts = {v for v in row["values"] if isinstance(v, str) and len(v) >= 4}
            if texts and texts <= live_text_any:
                continue                              # a text field is still present in a live row
                                                      # anywhere: without a rowid, neither the table
                                                      # nor the deletion can be proven
        dedup.setdefault((sig, row["rowid"]), row)
    recovered = list(dedup.values())
    zero_ratio = zeroed_region_ratio(db)
    return live, recovered, {
        "wal": wal_stats,
        "journal": jrn_stats,
        "recoveredFrom": {},
        "zeroedRatioOfFreedRegions": round(zero_ratio, 3),
        "secureDeleteSuspected": zero_ratio > 0.9,
        "pages": db.page_count,
    }


def carve_file(db, tables, owner=None):
    """Last resort: sweep every byte of every page for recoverable records, skipping the live cell
    offsets. This is what finds remnants of cells that were freed and then coalesced into the
    unallocated space of a page that was later defragmented.

    A page that belongs to a table's b-tree may only produce rows for *that* table: the leftover
    bytes of a message page are not chat rows just because they can be read that way."""
    owner = owner or {}
    out = []
    for no in range(1, db.page_count + 1):
        p = db.page(no)
        if len(p) < 8:
            continue
        h = btree_header(p, no)
        skip = set(h["pointer_array"]) if h["type"] in (10, 13) else set()
        blocked = live_cell_intervals(p, db.usable, no) if h["type"] in (10, 13) else []
        candidates = {owner[no]: tables[owner[no]]} if no in owner else tables
        out += [{**r, "source": "FILE_CARVE", "page": no}
                for r in carve_records(p, h["base"], db.usable, candidates, db.encoding, blocked)
                if r["offset"] not in skip]
    return out


def zeroed_region_ratio(db):
    """Share of freed regions (freeblocks + freelist leaf pages) that is all zero bytes.
    High ratio => secure_delete was on; recovery should then claim nothing."""
    total = zero = 0
    for no in range(1, min(db.page_count, 400) + 1):
        page = db.page(no)
        if len(page) < 8:
            continue
        h = btree_header(page, no)
        regions = []
        if h["type"] in (10, 13):
            regions += [(off, size) for off, size in freeblock_chain(page, no)]
        for off, size in regions:
            chunk = page[off:off + size]
            total += len(chunk)
            zero += sum(1 for b in chunk if b == 0)
    trunk = db.freelist_head
    guard = 0
    while trunk and guard < 2000:
        guard += 1
        p = db.page(trunk)
        leaves = int.from_bytes(p[4:8], "big")
        for i in range(min(leaves, (db.page_size - 8) // 4)):
            no = int.from_bytes(p[8 + 4 * i:12 + 4 * i], "big")
            if not no:
                continue
            lp = db.page(no)
            if btree_header(lp, no)["type"] not in (10, 13):
                total += len(lp)
                zero += sum(1 for b in lp if b == 0)
        trunk = int.from_bytes(p[0:4], "big")
    return (zero / total) if total else 0.0


def body_of(row):
    """The fixture marker at the start of a text value, e.g. 'WA-0007' inside 'WA-0007 hello'."""
    for v in row["values"]:
        m = re.match(r"^[A-Z]+-\d+", v) if isinstance(v, str) else None
        if m:
            return m.group(0)
    return None


def main():
    truth = json.load(open(os.path.join(FIX, "ground_truth.json")))
    print(f"{'fixture':18s} {'del':>4s} {'found':>5s} {'recall':>7s} {'false':>5s} {'unscored':>8s}  per-layer deleted rows")
    for fixture in truth["fixtures"]:
        path = os.path.join(FIX, fixture["file"])
        started = time.time()
        live, recovered, stats = recover(path)
        elapsed = (time.time() - started) * 1000
        deleted = set(fixture["deleted"])
        live_bodies = set(fixture["live"])
        found, false_claims, unscored = set(), set(), 0
        per_layer = {}
        for row in recovered:
            body = body_of(row)
            if not body:
                unscored += 1
                continue
            if body in deleted:
                found.add(body)
                per_layer.setdefault(row["source"], set()).add(body)
            elif body in live_bodies:
                false_claims.add(body)
        recall = len(found) / max(1, len(deleted))
        layers = " ".join(f"{k}={len(v)}" for k, v in sorted(per_layer.items()))
        print(f"{fixture['file']:18s} {len(deleted):4d} {len(found):5d} {recall:7.1%} "
              f"{len(false_claims):5d} {unscored:8d}  {layers}")
        if false_claims:
            print("    false 'deleted' claims:", sorted(false_claims)[:5])
        print(f"    {elapsed:.0f} ms  stats: {stats}")


if __name__ == "__main__":
    main()
