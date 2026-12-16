#!/usr/bin/env python3
"""Receives the anonymous reports sent by SuplaDroid when the user turns them on.

One endpoint, POST /reports with a JSON body. Only the known fields are kept, everything else is
dropped; the sender's IP address is not stored. Reports older than a year are deleted.
"""
import json
import os
import re
import sqlite3
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

DB = os.environ.get("REPORTS_DB", "/data/reports.db")
PORT = int(os.environ.get("REPORTS_PORT", "8090"))
MAX_BODY = 16 * 1024
KEEP_DAYS = 365
PER_HOUR = 30  # reports from one address in an hour, against floods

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
    return con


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


def too_many(address):
    now = time.time()
    with lock:
        times = [t for t in recent.get(address, []) if now - t < 3600]
        times.append(now)
        recent[address] = times
        if len(recent) > 10000:
            recent.clear()
        return len(times) > PER_HOUR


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

    def log_message(self, *args):
        pass  # no access log: it would keep the addresses


if __name__ == "__main__":
    db().close()
    ThreadingHTTPServer(("0.0.0.0", PORT), Handler).serve_forever()
