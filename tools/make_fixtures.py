#!/usr/bin/env python3
"""
Generates SQLite fixtures with KNOWN deletions, plus ground_truth.json.

Each fixture is a small database built with Python's sqlite3, so the JVM unit tests can assert
what a recovery engine must find — and what it must refuse to claim. Run:

    python3 tools/make_fixtures.py

Output: app/src/test/resources/sqlite/*.db (+ -wal / -journal) and ground_truth.json
"""
import json
import os
import shutil
import sqlite3
import time

OUT = os.path.join("app", "src", "test", "resources", "sqlite")
PAGE_SIZE = 1024
BASE_DATE = 1_700_000_000_000

SCHEMA = """
CREATE TABLE messages(
    _id INTEGER PRIMARY KEY,
    address TEXT NOT NULL,
    body TEXT,
    date INTEGER
);
"""


def connect(path, secure_delete):
    """Ubuntu's SQLite is compiled with SQLITE_SECURE_DELETE=1; a normal app database is not,
    so it is switched off explicitly for the fixtures that must stay recoverable."""
    for suffix in ("", "-wal", "-shm", "-journal"):
        if os.path.exists(path + suffix):
            os.remove(path + suffix)
    con = sqlite3.connect(path)
    con.execute(f"PRAGMA page_size={PAGE_SIZE}")
    con.execute(f"PRAGMA secure_delete={'ON' if secure_delete else 'OFF'}")
    return con


def message_rows(count, prefix):
    return [
        (i, f"+92{3000000000 + i}", f"{prefix}-{i:04d}", BASE_DATE + i * 1000)
        for i in range(1, count + 1)
    ]


def fixture_freeblocks():
    """DELETE leaves freed cells inside live pages -> freeblock chain + page slack evidence."""
    path = os.path.join(OUT, "freeblocks.db")
    con = connect(path, secure_delete=False)
    con.executescript(SCHEMA)
    con.executemany("INSERT INTO messages VALUES (?,?,?,?)", message_rows(300, "MSG"))
    con.commit()
    deleted = [i for i in range(1, 301) if i % 3 == 0]                  # 100 rows
    con.executemany("DELETE FROM messages WHERE _id=?", [(i,) for i in deleted])
    con.commit()
    con.close()
    return {
        "file": "freeblocks.db",
        "deleted": [f"MSG-{i:04d}" for i in deleted],
        "live": [f"MSG-{i:04d}" for i in range(1, 301) if i % 3 != 0],
        "note": "100 of 300 rows deleted in one transaction, no VACUUM, secure_delete off",
    }


def fixture_freelist():
    """DELETE everything from a blob-heavy table -> whole leaf pages go to the freelist untouched."""
    path = os.path.join(OUT, "freelist.db")
    con = connect(path, secure_delete=False)
    con.executescript(
        "CREATE TABLE payloads(_id INTEGER PRIMARY KEY, title TEXT, blob BLOB);"
        "CREATE TABLE keep(_id INTEGER PRIMARY KEY, v TEXT);"
    )
    con.executemany("INSERT INTO keep VALUES (?,?)", [(i, f"KEEP-{i:03d}") for i in range(1, 6)])
    blob = b"F" * 700
    con.executemany(
        "INSERT INTO payloads VALUES (?,?,?)",
        [(i, f"NOTE-{i:04d}", blob) for i in range(1, 61)],
    )
    con.commit()
    con.execute("DELETE FROM payloads")
    con.commit()
    con.close()
    return {
        "file": "freelist.db",
        "deleted": [f"NOTE-{i:04d}" for i in range(1, 61)],
        "live": [f"KEEP-{i:03d}" for i in range(1, 6)],
        "note": "whole table deleted; leaf pages handed to the freelist without being zeroed",
    }


def fixture_wal():
    """Pre-delete page versions stay in -wal frames while no checkpoint runs."""
    path = os.path.join(OUT, "wal_history.db")
    con = connect(path, secure_delete=False)
    con.execute("PRAGMA journal_mode=WAL")
    con.execute("PRAGMA wal_autocheckpoint=0")
    con.executescript(SCHEMA)
    con.executemany("INSERT INTO messages VALUES (?,?,?,?)", message_rows(150, "WAL"))
    con.commit()
    deleted = [i for i in range(1, 151) if i % 2 == 0]                  # 75 rows
    con.executemany("DELETE FROM messages WHERE _id=?", [(i,) for i in deleted])
    con.commit()
    # snapshot the pair while the connection is open: closing would checkpoint and delete the WAL
    shutil.copyfile(path, path + ".copy")
    shutil.copyfile(path + "-wal", path + "-wal.copy")
    con.close()
    os.replace(path + ".copy", path)
    os.replace(path + "-wal.copy", path + "-wal")
    if os.path.exists(path + "-shm"):
        os.remove(path + "-shm")
    return {
        "file": "wal_history.db",
        "walFile": "wal_history.db-wal",
        "deleted": [f"WAL-{i:04d}" for i in deleted],
        "live": [f"WAL-{i:04d}" for i in range(1, 151) if i % 2 != 0],
        "note": "WAL mode, autocheckpoint off: superseded frames still hold the deleted rows",
    }


def fixture_journal():
    """An open (hot) rollback journal holds byte-exact pre-delete page images."""
    path = os.path.join(OUT, "journal_hot.db")
    con = connect(path, secure_delete=False)
    con.execute("PRAGMA journal_mode=DELETE")
    con.executescript(SCHEMA)
    con.executemany("INSERT INTO messages VALUES (?,?,?,?)", message_rows(200, "JRN"))
    con.commit()
    # A hot journal exists because pages were already rewritten on disk. A one-page cache forces
    # SQLite to spill each modified page to the database file as the transaction progresses, which
    # is the state a crash would leave behind.
    con.execute("PRAGMA cache_size=1")
    con.execute("PRAGMA cache_spill=ON")
    deleted = [i for i in range(40, 90)]                                # 50 rows
    con.executemany("DELETE FROM messages WHERE _id=?", [(i,) for i in deleted])  # implicit txn
    shutil.copyfile(path, path + ".copy")
    shutil.copyfile(path + "-journal", path + "-journal.copy")
    con.rollback()
    con.close()
    os.replace(path + ".copy", path)
    os.replace(path + "-journal.copy", path + "-journal")
    return {
        "file": "journal_hot.db",
        "journalFile": "journal_hot.db-journal",
        "deleted": [f"JRN-{i:04d}" for i in deleted],
        "live": [f"JRN-{i:04d}" for i in range(1, 201) if not (40 <= i < 90)],
        "note": "uncommitted DELETE captured mid-transaction; journal header magic is still zero",
    }


def fixture_msgstore():
    """A WhatsApp-shaped database: chat + message tables, some messages deleted afterwards."""
    path = os.path.join(OUT, "msgstore_like.db")
    con = connect(path, secure_delete=False)
    con.executescript(
        """
        CREATE TABLE chat(_id INTEGER PRIMARY KEY, jid TEXT, subject TEXT);
        CREATE TABLE message(
            _id INTEGER PRIMARY KEY,
            key_remote_jid TEXT,
            data TEXT,
            timestamp INTEGER,
            from_me INTEGER
        );
        """
    )
    con.executemany(
        "INSERT INTO chat VALUES (?,?,?)",
        [(i, f"{i}@s.whatsapp.net", f"Chat {i}") for i in range(1, 21)],
    )
    con.executemany(
        "INSERT INTO message VALUES (?,?,?,?,?)",
        [
            (i, f"{(i % 20) + 1}@s.whatsapp.net", f"WA-{i:04d} halo, kya haal hai?",
             1_700_000_000_000 + i * 60_000, i % 2)
            for i in range(1, 101)
        ],
    )
    con.commit()
    deleted = [i for i in range(1, 101) if i % 7 == 0]                  # 14 messages
    con.executemany("DELETE FROM message WHERE _id=?", [(i,) for i in deleted])
    con.commit()
    con.close()
    return {
        "file": "msgstore_like.db",
        "deleted": [f"WA-{i:04d}" for i in deleted],
        "live": [f"WA-{i:04d}" for i in range(1, 101) if i % 7 != 0],
        "note": "WhatsApp-shaped schema (chat + message) with 14 deleted messages",
    }


def fixture_single_delete():
    """The everyday case: one row deleted from a table nobody rewrote afterwards."""
    path = os.path.join(OUT, "single_delete.db")
    con = connect(path, secure_delete=False)
    con.executescript(SCHEMA)
    con.executemany("INSERT INTO messages VALUES (?,?,?,?)", message_rows(80, "ONE"))
    con.commit()
    con.execute("DELETE FROM messages WHERE _id=37")
    con.commit()
    con.close()
    return {
        "file": "single_delete.db",
        "deleted": ["ONE-0037"],
        "live": [f"ONE-{i:04d}" for i in range(1, 81) if i != 37],
        "note": "single-row delete: the freed cell should still be intact",
    }


def fixture_secure_delete():
    """Same shape as freeblocks.db but secure_delete=ON: nothing is recoverable, and the engine
    must report that instead of inventing rows."""
    path = os.path.join(OUT, "secure_delete.db")
    con = connect(path, secure_delete=True)
    con.executescript(SCHEMA)
    con.executemany("INSERT INTO messages VALUES (?,?,?,?)", message_rows(120, "SEC"))
    con.commit()
    deleted = [i for i in range(1, 121) if i % 4 == 0]                  # 30 rows
    con.executemany("DELETE FROM messages WHERE _id=?", [(i,) for i in deleted])
    con.commit()
    con.close()
    return {
        "file": "secure_delete.db",
        "deleted": [f"SEC-{i:04d}" for i in deleted],
        "live": [f"SEC-{i:04d}" for i in range(1, 121) if i % 4 != 0],
        "expectRecovery": "none",
        "note": "secure_delete=ON zeroes freed bytes; the honest result is 'nothing to recover'",
    }


def main():
    os.makedirs(OUT, exist_ok=True)
    started = time.time()
    truth = {
        "generated_by": "tools/make_fixtures.py",
        "page_size": PAGE_SIZE,
        "fixtures": [
            fixture_freeblocks(),
            fixture_freelist(),
            fixture_wal(),
            fixture_journal(),
            fixture_msgstore(),
            fixture_single_delete(),
            fixture_secure_delete(),
        ],
    }
    with open(os.path.join(OUT, "ground_truth.json"), "w") as fh:
        json.dump(truth, fh, indent=2)
    # a tab-separated mirror of the truth, so the JVM tests need no JSON dependency
    for fx in truth["fixtures"]:
        lines = [f"file\t{fx['file']}", f"deletedCount\t{len(fx['deleted'])}",
                 f"liveCount\t{len(fx['live'])}"]
        lines += [f"deleted\t{b}" for b in fx["deleted"]]
        lines += [f"live\t{b}" for b in fx["live"]]
        lines.append(f"expect\t{fx.get('expectRecovery', 'deleted')}")
        with open(os.path.join(OUT, fx["file"] + ".truth"), "w") as fh:
            fh.write("\n".join(lines) + "\n")
    for f in sorted(os.listdir(OUT)):
        p = os.path.join(OUT, f)
        print(f"{f:26s} {os.path.getsize(p):8d} bytes")
    print(f"generated in {time.time() - started:.2f}s")


if __name__ == "__main__":
    main()
