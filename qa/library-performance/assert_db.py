"""Check real on-device Room rows and the worker's FTS payload, using only synthetic data."""
import pathlib
import sqlite3
import subprocess
import sys
import tempfile
import time

PACKAGE = "com.aqlam.reader"
DB = "aqlam-index.db"
MARKER = "AqlamPerformanceMigration.txt"
VERSION = int(sys.argv[1])


def read_snapshot(folder):
    for suffix in ("", "-wal"):
        save = folder / (DB + suffix)
        save.unlink(missing_ok=True)
        cat = subprocess.run(
            ["adb", "exec-out", "run-as", PACKAGE, "cat", f"databases/{DB}{suffix}"],
            capture_output=True, timeout=10, check=False,
        )
        if cat.returncode == 0 and cat.stdout:
            save.write_bytes(cat.stdout)
    return folder / DB


def inspect(path):
    if not path.exists():
        return False
    with sqlite3.connect(path) as db:
        version = db.execute("PRAGMA user_version").fetchone()[0]
        if version != VERSION:
            return False
        row = db.execute("SELECT path FROM books WHERE title = ?", (MARKER,)).fetchone()
        if row is None:
            return False
        if VERSION == 1:
            return True
        if VERSION >= 3:
            added = db.execute("SELECT addedAt FROM books WHERE path = ?", (row[0],)).fetchone()
            if not added or added[0] <= 0:
                return False
        # The worker must have indexed the actual Arabic file bytes on Android.
        hit = db.execute(
            "SELECT books.indexedVersion FROM book_terms JOIN books ON book_terms.rowid = books.rowid "
            "WHERE book_terms MATCH ? AND books.path = ?",
            ('"القران"*', row[0]),
        ).fetchone()
        return bool(hit and hit[0] in (1, -1))


deadline = time.monotonic() + 105
last_error = ""
while time.monotonic() < deadline:
    with tempfile.TemporaryDirectory() as directory:
        try:
            if inspect(read_snapshot(pathlib.Path(directory))):
                print(f"Room v{VERSION} fixture present" + ("; Android Arabic FTS match passed." if VERSION >= 2 else "."))
                break
        except (sqlite3.Error, subprocess.SubprocessError) as error:
            last_error = str(error)
    time.sleep(4)
else:
    raise SystemExit(f"Did not verify the synthetic fixture in Room v{VERSION}: {last_error}")
