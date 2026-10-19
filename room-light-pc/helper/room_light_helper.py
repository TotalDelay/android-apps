#!/usr/bin/env python3
"""Room Light PC helper.

A small local service (127.0.0.1 only) that relays the Room Light phone
contract to the Room Light app on David's phone over Tailscale. The top bar
widget and the Modularity widget only ever talk to this helper; it keeps the
phone's address and pairing code in ~/.config/room-light-pc/config.json
(mode 600) and never hands the code out.

Standard library only.
"""

import argparse
import json
import os
import re
import socket
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

LOCAL_PORT = 8766
PHONE_PORT = 8765
POLL_SECONDS = 3.0          # how often the phone is asked while someone watches
WATCH_SECONDS = 10.0        # how long one "watch" request keeps the polling on
IDLE_MAX_AGE = 20.0         # without watchers, a cached state this fresh is fine
FAVORITES_MAX_AGE = 60.0

NOT_SET_UP = "Not set up yet: pick your phone and type the code from the Room Light app"
UNREACHABLE = "Phone not reachable (is it on and on Tailscale?)"
WRONG_CODE = "Wrong code"
PC_OFF = "PC control is off on the phone"
NOT_ROOM_LIGHT = "That address answers, but it is not the Room Light app"
ODD_ANSWER = "The phone answered something unexpected"

CODE_RE = re.compile(r"^[A-Za-z0-9]{8}$")
HEX_RE = re.compile(r"^#[0-9A-Fa-f]{6}$")
ADDRESS_RE = re.compile(r"^[A-Za-z0-9.\-:\[\]]+$")
PHONE_NAME_RE = re.compile(r"pixel|android|phone|galaxy|samsung|oneplus|xiaomi|nothing", re.I)


def default_config_path():
    base = os.environ.get("XDG_CONFIG_HOME") or os.path.join(os.path.expanduser("~"), ".config")
    return os.path.join(base, "room-light-pc", "config.json")


# ---------------------------------------------------------------- settings --

class Config:
    """The helper's settings file. Written with mode 600."""

    def __init__(self, path):
        self.path = path
        self.data = {}
        self.load()

    def load(self):
        try:
            with open(self.path, encoding="utf-8") as f:
                d = json.load(f)
            self.data = d if isinstance(d, dict) else {}
        except (OSError, ValueError):
            self.data = {}

    def save(self):
        folder = os.path.dirname(self.path)
        os.makedirs(folder, mode=0o700, exist_ok=True)
        tmp = self.path + ".tmp"
        fd = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
        with os.fdopen(fd, "w", encoding="utf-8") as f:
            json.dump(self.data, f, indent=2)
        os.chmod(tmp, 0o600)
        os.replace(tmp, self.path)

    @property
    def address(self):
        return self.data.get("address") or ""

    @property
    def code(self):
        return self.data.get("code") or ""

    @property
    def port(self):
        try:
            return int(self.data.get("port") or PHONE_PORT)
        except (TypeError, ValueError):
            return PHONE_PORT

    @property
    def name(self):
        return self.data.get("name") or ""

    @property
    def configured(self):
        return bool(self.address and self.code)


def clean_address(text):
    """Accepts what a person may paste: 'http://100.1.2.3:8765/', ' pixel-11 '."""
    a = (text or "").strip()
    a = re.sub(r"^[a-zA-Z]+://", "", a)
    a = a.split("/")[0]
    port = None
    m = re.match(r"^(\[[^\]]+\]|[^:]+):(\d+)$", a)
    if m:
        a, port = m.group(1), int(m.group(2))
    a = a.strip("[]")
    if not a or not ADDRESS_RE.match(a):
        return None, None
    return a, port


def clean_code(text):
    c = re.sub(r"[\s\-]", "", text or "")
    return c if CODE_RE.match(c) else None


# --------------------------------------------------------------- tailscale --

def tailscale_phones(runner=None):
    """Phones on David's Tailscale network: [{name, address, online, os}], phones first.

    Returns (phones, error). `runner` returns the JSON text (for tests)."""
    try:
        if runner:
            text = runner()
        else:
            text = subprocess.run(["tailscale", "status", "--json"], capture_output=True,
                                  text=True, timeout=6).stdout
        data = json.loads(text)
    except FileNotFoundError:
        return [], "Tailscale is not installed on this PC"
    except (subprocess.SubprocessError, ValueError, OSError):
        return [], "Could not read the Tailscale network (is Tailscale running?)"
    phones = []
    for peer in (data.get("Peer") or {}).values():
        host = peer.get("HostName") or ""
        dns = (peer.get("DNSName") or "").rstrip(".")
        os_name = (peer.get("OS") or "").lower()
        if os_name != "android" and not PHONE_NAME_RE.search(host + " " + dns):
            continue
        if os_name == "ios":
            continue
        ips = peer.get("TailscaleIPs") or []
        v4 = [ip for ip in ips if ":" not in ip]
        address = (v4 or ips or [""])[0]
        if not address:
            continue
        phones.append({"name": host or dns.split(".")[0], "address": address,
                       "online": bool(peer.get("Online")), "os": os_name})
    phones.sort(key=lambda p: (not p["online"], p["name"].lower()))
    return phones, None


# ------------------------------------------------------------------- phone --

class PhoneError(Exception):
    def __init__(self, message, status=None):
        super().__init__(message)
        self.message = message
        self.status = status


def _is_refused(err):
    seen = 0
    while err is not None and seen < 5:
        if isinstance(err, ConnectionRefusedError):
            return True
        err = getattr(err, "reason", None) or err.__cause__ or err.__context__
        seen += 1
    return False


def phone_request(address, port, code, method, path, body=None, timeout=4.0):
    """One request to the phone; returns the parsed JSON or raises PhoneError."""
    host = f"[{address}]" if ":" in address else address
    url = f"http://{host}:{port}{path}"
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(url, data=data, method=method)
    req.add_header("Authorization", f"Bearer {code}")
    req.add_header("Accept", "application/json")
    if data is not None:
        req.add_header("Content-Type", "application/json")
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            raw = r.read()
    except urllib.error.HTTPError as e:
        try:
            err_body = e.read()
        except OSError:
            err_body = b""
        finally:
            e.close()
        if e.code in (401, 403):
            raise PhoneError(WRONG_CODE, e.code)
        if e.code == 400:
            msg = ""
            try:
                msg = json.loads(err_body or b"{}").get("error") or ""
            except (ValueError, AttributeError):
                pass
            raise PhoneError(f"The phone said: {msg}" if msg else "The phone did not accept that", 400)
        if e.code == 404:
            raise PhoneError(NOT_ROOM_LIGHT, 404)
        raise PhoneError(f"The phone answered with an error ({e.code})", e.code)
    except urllib.error.URLError as e:
        if _is_refused(e):
            raise PhoneError(PC_OFF)
        raise PhoneError(UNREACHABLE)
    except ConnectionRefusedError:
        raise PhoneError(PC_OFF)
    except (socket.timeout, TimeoutError, ConnectionError, OSError):
        raise PhoneError(UNREACHABLE)
    try:
        return json.loads(raw or b"null")
    except ValueError:
        raise PhoneError(ODD_ANSWER)


# --------------------------------------------------------------------- hub --

def check_command(path, body):
    """Validates a command the same way the phone does. Returns (clean_body, error)."""
    if not isinstance(body, dict):
        return None, "Send a JSON object"
    if path == "/power":
        if not isinstance(body.get("on"), bool):
            return None, "on must be true or false"
        return {"on": body["on"]}, None
    if path == "/brightness":
        lvl = body.get("level")
        if isinstance(lvl, bool) or not isinstance(lvl, (int, float)):
            return None, "level must be a number from 1 to 255"
        lvl = int(round(lvl))
        if not 1 <= lvl <= 255:
            return None, "level must be a number from 1 to 255"
        return {"level": lvl}, None
    if path == "/color":
        hx = body.get("hex")
        if not isinstance(hx, str) or not HEX_RE.match(hx):
            return None, "hex must look like #RRGGBB"
        return {"hex": hx.upper()}, None
    if path == "/white":
        wid = body.get("id")
        if wid not in ("warm", "cool"):
            return None, "id must be warm or cool"
        return {"id": wid}, None
    return None, "Unknown command"


COMMANDS = ("/power", "/brightness", "/color", "/white")


class Hub:
    """Holds the settings, the cached phone state and the command line to the phone."""

    def __init__(self, config, tailscale_runner=None, poll_seconds=POLL_SECONDS):
        self.config = config
        self.tailscale_runner = tailscale_runner
        self.poll_seconds = poll_seconds
        self.lock = threading.Lock()
        self.state = None
        self.state_at = 0.0
        self.error = None if config.configured else NOT_SET_UP
        self.favorites = None
        self.favorites_at = 0.0
        self.watch_until = 0.0
        self.tried_at = 0.0
        self.fetching = threading.Lock()
        # commands: path -> {"body", "waiters"}; latest value of a command wins
        self.pending = {}
        self.sending = False
        self.cmd_lock = threading.Lock()
        self.stop = threading.Event()
        self.wake = threading.Event()

    # -- phone access --
    def _phone(self, method, path, body=None, timeout=4.0):
        c = self.config
        if not c.configured:
            raise PhoneError(NOT_SET_UP)
        return phone_request(c.address, c.port, c.code, method, path, body, timeout)

    def _set_state(self, st):
        with self.lock:
            if isinstance(st, dict) and "link" in st:
                self.state = st
                self.state_at = time.time()
                self.error = None
            else:
                self.error = ODD_ANSWER

    def _set_error(self, msg):
        with self.lock:
            self.error = msg

    def refresh_state(self):
        if not self.fetching.acquire(blocking=False):
            # someone is already asking the phone: wait for that answer instead
            with self.fetching:
                return
        try:
            self.tried_at = time.time()
            self._set_state(self._phone("GET", "/state"))
        except PhoneError as e:
            self._set_error(e.message)
        finally:
            self.fetching.release()

    def snapshot(self):
        with self.lock:
            c = self.config
            return {
                "ok": self.error is None,
                "configured": c.configured,
                "error": self.error,
                "state": self.state,
                "updated": self.state_at or None,
                "phone": {"address": c.address, "name": c.name} if c.configured else None,
            }

    def get_state(self, watch=False, max_age=None):
        now = time.time()
        if watch:
            with self.lock:
                self.watch_until = now + WATCH_SECONDS
            self.wake.set()
        if max_age is None:
            max_age = self.poll_seconds + 1 if watch else IDLE_MAX_AGE
        if self.config.configured:
            with self.lock:
                if self.error is not None:
                    # failed recently: do not hammer an unreachable phone
                    stale = now - self.tried_at > min(max_age, self.poll_seconds)
                else:
                    stale = now - self.state_at > max_age
            if stale:
                self.refresh_state()
        return self.snapshot()

    def get_favorites(self, fresh=False):
        if not self.config.configured:
            return {"ok": False, "configured": False, "error": NOT_SET_UP, "favorites": None}
        now = time.time()
        if fresh or self.favorites is None or now - self.favorites_at > FAVORITES_MAX_AGE:
            try:
                fav = self._phone("GET", "/favorites")
                if not isinstance(fav, dict):
                    raise PhoneError(ODD_ANSWER)
                colors = [x for x in (fav.get("colors") or []) if isinstance(x, dict)
                          and isinstance(x.get("hex"), str) and HEX_RE.match(x["hex"])][:8]
                whites = [x for x in (fav.get("whites") or []) if isinstance(x, dict)
                          and x.get("id") in ("warm", "cool")]
                with self.lock:
                    self.favorites = {"colors": colors, "whites": whites}
                    self.favorites_at = now
            except PhoneError as e:
                if self.favorites is None:
                    return {"ok": False, "configured": True, "error": e.message, "favorites": None}
                self._set_error(e.message)
        return {"ok": True, "configured": True, "error": None, "favorites": self.favorites}

    # -- commands --
    def command(self, path, body, timeout=8.0):
        clean, err = check_command(path, body)
        if err:
            return 400, {"ok": False, "error": err}
        if not self.config.configured:
            return 409, {"ok": False, "configured": False, "error": NOT_SET_UP}
        waiter = {"event": threading.Event(), "result": None}
        start_sender = False
        with self.cmd_lock:
            slot = self.pending.get(path)
            if slot:
                slot["body"] = clean
                slot["waiters"].append(waiter)
            else:
                self.pending[path] = {"body": clean, "waiters": [waiter]}
            if not self.sending:
                self.sending = True
                start_sender = True
        if start_sender:
            threading.Thread(target=self._send_loop, daemon=True).start()
        if not waiter["event"].wait(timeout):
            return 504, {"ok": False, "error": UNREACHABLE}
        res = waiter["result"]
        return (200 if res.get("ok") else 502), res

    def _send_loop(self):
        while True:
            with self.cmd_lock:
                if not self.pending:
                    self.sending = False
                    return
                path = next(iter(self.pending))
                slot = self.pending.pop(path)
            try:
                st = self._phone("POST", path, slot["body"], timeout=6.0)
                self._set_state(st)
                res = self.snapshot()
            except PhoneError as e:
                if e.status != 400:
                    self._set_error(e.message)
                res = dict(self.snapshot(), ok=False, error=e.message)
            for w in slot["waiters"]:
                w["result"] = res
                w["event"].set()

    # -- setup --
    def setup_info(self):
        phones, ts_error = tailscale_phones(self.tailscale_runner)
        c = self.config
        return {"ok": True, "configured": c.configured, "address": c.address, "name": c.name,
                "phones": phones, "tailscaleError": ts_error}

    def setup(self, body):
        if not isinstance(body, dict):
            return 400, {"ok": False, "error": "Send a JSON object"}
        address, port = clean_address(body.get("address"))
        if not address:
            return 400, {"ok": False, "error": "Pick your phone or type its Tailscale address"}
        code = clean_code(body.get("code"))
        if not code:
            return 400, {"ok": False, "error": "The code is 8 letters or digits, as shown in the Room Light app"}
        port = port or (int(body["port"]) if str(body.get("port") or "").isdigit() else self.config.port)
        tried = [code] + ([code.upper()] if code.upper() != code else [])
        last = None
        for attempt in tried:
            try:
                ping = phone_request(address, port, attempt, "GET", "/ping")
                if not isinstance(ping, dict) or ping.get("app") != "room-light":
                    return 502, {"ok": False, "error": NOT_ROOM_LIGHT}
                st = phone_request(address, port, attempt, "GET", "/state")
            except PhoneError as e:
                last = e
                if e.message == WRONG_CODE:
                    continue
                return 502, {"ok": False, "error": e.message}
            name = body.get("name") if isinstance(body.get("name"), str) else ""
            if not name:
                for p in tailscale_phones(self.tailscale_runner)[0]:
                    if p["address"] == address:
                        name = p["name"]
            self.config.data = {"address": address, "code": attempt, "name": name[:60]}
            if port != PHONE_PORT:
                self.config.data["port"] = port
            self.config.save()
            with self.lock:
                self.favorites = None
                self.state = None
                self.state_at = 0.0
                self.error = None
            self._set_state(st)
            return 200, self.snapshot()
        return 502, {"ok": False, "error": last.message if last else WRONG_CODE}

    def forget(self):
        self.config.data = {}
        self.config.save()
        with self.lock:
            self.state = None
            self.state_at = 0.0
            self.favorites = None
            self.error = NOT_SET_UP
        return 200, self.snapshot()

    # -- what the bulb in the bar shows --
    def bar(self, watch=False):
        s = self.get_state(watch=watch)
        return 200, dict(s, **bar_view(s))

    # -- background polling while somebody watches --
    def poll_loop(self):
        while not self.stop.is_set():
            with self.lock:
                watching = time.time() < self.watch_until
            if watching and self.config.configured:
                self.refresh_state()
                self.wake.wait(self.poll_seconds)
            else:
                self.wake.wait(30)
            self.wake.clear()


def bar_view(s):
    """Plain-words summary for the top bar bulb: lit (bool) and tooltip text."""
    st = s.get("state") or {}
    if not s.get("configured"):
        return {"lit": False, "tooltip": "Room light: not set up yet. Click to connect your phone."}
    if s.get("error"):
        return {"lit": False, "tooltip": "Room light: " + s["error"]}
    on = st.get("on")
    link = st.get("link")
    parts = []
    if on is True:
        b = st.get("brightness")
        pct = f", brightness {round(b * 100 / 255)}%" if isinstance(b, (int, float)) else ""
        what = ""
        if st.get("mode") == "white":
            what = ", white"
        elif st.get("mode") == "color" and st.get("color"):
            what = ", colour " + st["color"]
        parts.append("on" + pct + what)
    elif on is False:
        parts.append("off")
    else:
        parts.append("state not known yet")
    link_words = {"resting": "", "searching": "phone is looking for the light",
                  "connecting": "phone is connecting to the light", "connected": "",
                  "failed": "phone could not reach the light"}.get(link, "")
    if link_words:
        parts.append(link_words)
    return {"lit": on is True, "tooltip": "Room light: " + "; ".join(parts)}


# -------------------------------------------------------------- local http --

def make_handler(hub, port):
    allowed_hosts = {f"127.0.0.1:{port}", f"localhost:{port}"}

    class Handler(BaseHTTPRequestHandler):
        server_version = "RoomLightPC/1"

        def log_message(self, fmt, *args):  # quiet; systemd keeps errors only
            pass

        def _send(self, status, obj):
            data = json.dumps(obj).encode()
            self.send_response(status)
            self.send_header("Content-Type", "application/json")
            self.send_header("Cache-Control", "no-store")
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)

        def _guard(self):
            # Only local programs: refuse browsers (they send Origin) and DNS-rebinding hosts.
            if self.headers.get("Origin") is not None:
                self._send(403, {"ok": False, "error": "Not allowed"})
                return False
            if self.headers.get("Host") not in allowed_hosts:
                self._send(403, {"ok": False, "error": "Not allowed"})
                return False
            return True

        def do_GET(self):
            if not self._guard():
                return
            u = urllib.parse.urlparse(self.path)
            q = urllib.parse.parse_qs(u.query)
            flag = lambda k: q.get(k, ["0"])[0] in ("1", "true", "yes")
            if u.path == "/health":
                return self._send(200, {"ok": True, "app": "room-light-pc", "version": 1})
            if u.path == "/state":
                return self._send(200, hub.get_state(watch=flag("watch")))
            if u.path == "/favorites":
                return self._send(200, hub.get_favorites(fresh=flag("fresh")))
            if u.path == "/bar":
                return self._send(*hub.bar(watch=flag("watch")))
            if u.path == "/setup":
                return self._send(200, hub.setup_info())
            self._send(404, {"ok": False, "error": "Unknown address"})

        def do_POST(self):
            if not self._guard():
                return
            ctype = (self.headers.get("Content-Type") or "").split(";")[0].strip().lower()
            if ctype != "application/json":
                return self._send(415, {"ok": False, "error": "Send JSON"})
            try:
                n = int(self.headers.get("Content-Length") or 0)
                body = json.loads(self.rfile.read(min(n, 65536)) or b"{}") if n else {}
            except ValueError:
                return self._send(400, {"ok": False, "error": "Send JSON"})
            path = urllib.parse.urlparse(self.path).path
            if path in COMMANDS:
                return self._send(*hub.command(path, body))
            if path == "/setup":
                return self._send(*hub.setup(body))
            if path == "/forget":
                return self._send(*hub.forget())
            self._send(404, {"ok": False, "error": "Unknown address"})

    return Handler


def serve(hub, port=LOCAL_PORT):
    server = ThreadingHTTPServer(("127.0.0.1", port), make_handler(hub, port))
    server.daemon_threads = True
    threading.Thread(target=hub.poll_loop, daemon=True).start()
    return server


def main(argv=None):
    ap = argparse.ArgumentParser(description="Room Light PC helper")
    ap.add_argument("--port", type=int, default=int(os.environ.get("ROOM_LIGHT_PC_PORT", LOCAL_PORT)))
    ap.add_argument("--config", default=os.environ.get("ROOM_LIGHT_PC_CONFIG", default_config_path()))
    args = ap.parse_args(argv)
    hub = Hub(Config(args.config))
    server = serve(hub, args.port)
    print(f"room-light-pc helper on 127.0.0.1:{args.port}", file=sys.stderr, flush=True)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        hub.stop.set()
        hub.wake.set()


if __name__ == "__main__":
    main()
