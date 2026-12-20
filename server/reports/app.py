#!/usr/bin/env python3
"""Receives the anonymous reports sent by SuplaDroid when the user turns them on, and the problem
reports a user sends by hand.

POST /reports with a JSON body: only the known fields are kept, everything else is dropped. Reports
older than a year are deleted.

POST /issues with the logs as a .tar.gz, the description in its first file: it is kept as it came and
answered with a short code for the forum. Problem reports older than 90 days are deleted.

The sender's IP address is never stored.
"""
import io
import json
import os
import re
import secrets
import sqlite3
import tarfile
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

DB = os.environ.get("REPORTS_DB", "/data/reports.db")
PORT = int(os.environ.get("REPORTS_PORT", "8090"))
MAX_BODY = 16 * 1024
KEEP_DAYS = 365
PER_HOUR = 30  # reports from one address in an hour, against floods
ISSUES = os.environ.get("ISSUES_DIR", "/data/issues")
MAX_ISSUE = 4 * 1024 * 1024
ISSUES_KEEP_DAYS = 90
ISSUES_PER_HOUR = 5
ISSUES_MAX_TOTAL = 1024 * 1024 * 1024  # all of them together, so a flood cannot fill the disk
CODE_LETTERS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"  # no 0/O or 1/I to mix up

# field: (type, max length or None)
FIELDS = {
    "schema": (int, None), "id": (str, 36), "event": (str, 20), "app": (str, 20), "cloud": (str, 20),
    "android": (str, 10), "sdk": (int, None), "maker": (str, 40), "model": (str, 60), "abi": (str, 20),
    "ram_mb": (int, None), "free_mb": (int, None), "battery_exempt": (bool, None),
    "setup_seconds": (int, None), "setup_stage": (str, 80), "restore": (str, 20),
    "uptime_h": (int, None), "boot_start": (bool, None),
    "services": (dict, None), "devices": (int, None), "channels": (int, None), "clients": (int, None),
    "log": (str, 6000), "from": (str, 20), "start": (str, 10), "start_minutes": (int, None),
}
EVENTS = {"daily", "setup_done", "setup_failed", "start_failed", "updated", "test"}
ID = re.compile(r"^[0-9a-f-]{36}$")

lock = threading.Lock()
recent = {}


def db():
    con = sqlite3.connect(DB)
    con.execute("""CREATE TABLE IF NOT EXISTS reports (
        received INTEGER NOT NULL, id TEXT NOT NULL, event TEXT NOT NULL, data TEXT NOT NULL)""")
    con.execute("CREATE INDEX IF NOT EXISTS reports_id ON reports (id, received)")
    con.execute("""CREATE TABLE IF NOT EXISTS issues (
        received INTEGER NOT NULL, code TEXT PRIMARY KEY, size INTEGER NOT NULL, text TEXT NOT NULL)""")
    return con


def issue_text(data):
    """The description, from the first file of the archive; only that one is unpacked."""
    try:
        with tarfile.open(fileobj=io.BytesIO(data), mode="r|gz") as tar:
            first = tar.next()
            if first is None or first.name != "issue.txt" or not first.isfile() or first.size > 16384:
                return None
            return tar.extractfile(first).read().decode("utf-8", "replace")
    except (tarfile.TarError, OSError, EOFError):
        return None


def drop_old_issues(con, now):
    for (code,) in con.execute("SELECT code FROM issues WHERE received < ?", (now - ISSUES_KEEP_DAYS * 86400,)).fetchall():
        try:
            os.remove(os.path.join(ISSUES, code + ".tar.gz"))
        except FileNotFoundError:
            pass
        con.execute("DELETE FROM issues WHERE code = ?", (code,))


def clean(body):
    out = {}
    for key, value in body.items():
        if key not in FIELDS:
            continue
        kind, size = FIELDS[key]
        if kind is int and (isinstance(value, bool) or not isinstance(value, int)):
            continue
        if kind is dict:
            if not isinstance(value, dict) or len(value) > 20:
                continue
            value = {str(k)[:30]: bool(v) for k, v in value.items() if isinstance(v, bool)}
        elif not isinstance(value, kind):
            continue
        if size and len(value) > size:
            value = value[:size]
        out[key] = value
    if out.get("schema") != 1 or out.get("event") not in EVENTS or not ID.match(out.get("id", "")):
        return None
    return out


def too_many(address, kind="reports", limit=PER_HOUR):
    now = time.time()
    key = (kind, address)
    with lock:
        times = [t for t in recent.get(key, []) if now - t < 3600]
        times.append(now)
        recent[key] = times
        if len(recent) > 10000:
            recent.clear()
        return len(times) > limit


class Handler(BaseHTTPRequestHandler):
    def reply(self, code, text):
        data = (text + "\n").encode()
        self.send_response(code)
        self.send_header("Content-Type", "text/plain; charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self):
        self.reply(200 if self.path.rstrip("/") == "/reports" else 404,
                   "SuplaDroid reports. See https://github.com/Goral64/SuplaDroid/blob/main/README.en.md#reports")

    def do_POST(self):
        if self.path.rstrip("/") == "/issues":
            return self.issue()
        if self.path.rstrip("/") != "/reports":
            return self.reply(404, "not found")
        address = self.headers.get("X-Real-IP") or self.client_address[0]
        if too_many(address):
            return self.reply(429, "too many reports")
        try:
            length = int(self.headers.get("Content-Length", "0"))
        except ValueError:
            length = 0
        if length <= 0 or length > MAX_BODY:
            return self.reply(413, "too big")
        try:
            body = json.loads(self.rfile.read(length))
        except (ValueError, UnicodeDecodeError):
            return self.reply(400, "not json")
        report = clean(body) if isinstance(body, dict) else None
        if report is None:
            return self.reply(400, "not a report")
        now = int(time.time())
        with lock, db() as con:
            con.execute("INSERT INTO reports VALUES (?, ?, ?, ?)",
                        (now, report["id"], report["event"], json.dumps(report, ensure_ascii=False)))
            con.execute("DELETE FROM reports WHERE received < ?", (now - KEEP_DAYS * 86400,))
        self.reply(200, "ok")

    def issue(self):
        address = self.headers.get("X-Real-IP") or self.client_address[0]
        if too_many(address, "issues", ISSUES_PER_HOUR):
            return self.reply(429, "too many problem reports, try again in an hour")
        try:
            length = int(self.headers.get("Content-Length", "0"))
        except ValueError:
            length = 0
        if length <= 0 or length > MAX_ISSUE:
            return self.reply(413, "too big")
        data = self.rfile.read(length)
        text = issue_text(data) if data[:2] == b"\x1f\x8b" else None
        if text is None:
            return self.reply(400, "not a problem report")
        now = int(time.time())
        with lock, db() as con:
            drop_old_issues(con, now)
            total = con.execute("SELECT COALESCE(SUM(size), 0) FROM issues").fetchone()[0]
            if total + len(data) > ISSUES_MAX_TOTAL:
                return self.reply(507, "no room for problem reports right now, try again later")
            while True:
                code = "SDR-" + "".join(secrets.choice(CODE_LETTERS) for _ in range(4))
                if not con.execute("SELECT 1 FROM issues WHERE code = ?", (code,)).fetchone():
                    break
            os.makedirs(ISSUES, exist_ok=True)
            with open(os.path.join(ISSUES, code + ".tar.gz"), "wb") as f:
                f.write(data)
            con.execute("INSERT INTO issues VALUES (?, ?, ?, ?)", (now, code, len(data), text[:4000]))
        self.reply(200, code)

    def log_message(self, *args):
        pass  # no access log: it would keep the addresses


if __name__ == "__main__":
    db().close()
    ThreadingHTTPServer(("0.0.0.0", PORT), Handler).serve_forever()
