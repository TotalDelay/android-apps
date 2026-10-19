#!/usr/bin/env python3
"""A stand-in for the Room Light app's PC control on the phone.

Implements the phone contract with in-memory state, for testing the PC side
without a phone. Not installed; only for development and the tests.

    python3 dev/fake_phone.py [--port 8765] [--code TEST1234] [--host 127.0.0.1]
"""

import argparse
import json
import re
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

HEX_RE = re.compile(r"^#[0-9A-Fa-f]{6}$")

FAVORITES = {
    "colors": [
        {"name": "Red", "hex": "#FF2A1F"},
        {"name": "Orange", "hex": "#FF8A00"},
        {"name": "Yellow", "hex": "#FFD400"},
        {"name": "Green", "hex": "#2BD94A"},
        {"name": "Teal", "hex": "#00C9B7"},
        {"name": "Blue", "hex": "#2F6BFF"},
        {"name": "Purple", "hex": "#8E3BFF"},
        {"name": "Pink", "hex": "#FF3DA8"},
    ],
    "whites": [{"name": "Warm white", "id": "warm"}, {"name": "Cool white", "id": "cool"}],
}


class FakePhone:
    def __init__(self, code="TEST1234"):
        self.code = code
        self.lock = threading.Lock()
        self.state = {"on": True, "brightness": 180, "mode": "color", "color": "#FF8A00", "link": "resting"}
        self.favorites = json.loads(json.dumps(FAVORITES))
        self.log = []          # every accepted command, for tests
        self.ping = {"app": "room-light", "version": 1}

    def apply(self, path, body):
        if not isinstance(body, dict):
            return 400, {"error": "expected a JSON object"}
        s = self.state
        if path == "/power":
            if not isinstance(body.get("on"), bool):
                return 400, {"error": "on must be a boolean"}
            s["on"] = body["on"]
        elif path == "/brightness":
            lvl = body.get("level")
            if isinstance(lvl, bool) or not isinstance(lvl, int) or not 1 <= lvl <= 255:
                return 400, {"error": "level must be 1-255"}
            s["brightness"] = lvl
        elif path == "/color":
            hx = body.get("hex")
            if not isinstance(hx, str) or not HEX_RE.match(hx):
                return 400, {"error": "hex must be #RRGGBB"}
            s.update(mode="color", color=hx.upper(), on=True)
        elif path == "/white":
            if body.get("id") not in ("warm", "cool"):
                return 400, {"error": "id must be warm or cool"}
            s.update(mode="white", color=None, on=True)
        else:
            return 404, {"error": "not found"}
        s["link"] = "connected"
        self.log.append((path, body))
        return 200, dict(s)


def make_handler(phone):
    class Handler(BaseHTTPRequestHandler):
        def log_message(self, fmt, *args):
            pass

        def _send(self, status, obj):
            data = json.dumps(obj).encode()
            self.send_response(status)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)

        def _authed(self):
            if self.headers.get("Authorization") != f"Bearer {phone.code}":
                self._send(401, {"error": "wrong code"})
                return False
            return True

        def do_GET(self):
            if not self._authed():
                return
            with phone.lock:
                if self.path == "/ping":
                    return self._send(200, phone.ping)
                if self.path == "/state":
                    return self._send(200, dict(phone.state))
                if self.path == "/favorites":
                    return self._send(200, phone.favorites)
            self._send(404, {"error": "not found"})

        def do_POST(self):
            if not self._authed():
                return
            try:
                n = int(self.headers.get("Content-Length") or 0)
                body = json.loads(self.rfile.read(n) or b"null")
            except ValueError:
                return self._send(400, {"error": "bad JSON"})
            with phone.lock:
                self._send(*phone.apply(self.path, body))

    return Handler


def start(port=0, code="TEST1234", host="127.0.0.1"):
    """Starts a fake phone in a thread; returns (server, phone). port 0 picks a free one."""
    phone = FakePhone(code)
    server = ThreadingHTTPServer((host, port), make_handler(phone))
    server.daemon_threads = True
    threading.Thread(target=server.serve_forever, args=(0.05,), daemon=True).start()
    return server, phone


if __name__ == "__main__":
    ap = argparse.ArgumentParser(description="Fake Room Light phone")
    ap.add_argument("--port", type=int, default=8765)
    ap.add_argument("--code", default="TEST1234")
    ap.add_argument("--host", default="127.0.0.1")
    a = ap.parse_args()
    phone = FakePhone(a.code)
    srv = ThreadingHTTPServer((a.host, a.port), make_handler(phone))
    print(f"fake phone on {a.host}:{a.port}, code {a.code}", flush=True)
    try:
        srv.serve_forever()
    except KeyboardInterrupt:
        pass
