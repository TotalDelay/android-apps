"""Tests for the Room Light PC helper, against the fake phone.

Run from the room-light-pc folder:  python3 -m unittest discover tests
"""

import json
import os
import socket
import stat
import sys
import tempfile
import threading
import time
import unittest
import urllib.error
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(HERE, "..", "helper"))
sys.path.insert(0, os.path.join(HERE, "..", "dev"))

import fake_phone  # noqa: E402
import room_light_helper as h  # noqa: E402


def free_port():
    s = socket.socket()
    s.bind(("127.0.0.1", 0))
    p = s.getsockname()[1]
    s.close()
    return p


TAILSCALE_JSON = json.dumps({
    "Self": {"HostName": "pc", "OS": "linux", "TailscaleIPs": ["100.64.0.10"]},
    "Peer": {
        "a": {"HostName": "Pixel 11", "DNSName": "pixel-11.tail.ts.net.", "OS": "android",
              "TailscaleIPs": ["100.64.0.11", "fd7a::1"], "Online": False},
        "b": {"HostName": "localhost", "DNSName": "iphone-12.tail.ts.net.", "OS": "iOS",
              "TailscaleIPs": ["100.64.0.12"], "Online": True},
        "c": {"HostName": "laptop", "DNSName": "laptop.tail.ts.net.", "OS": "linux",
              "TailscaleIPs": ["100.1.1.1"], "Online": True},
        "d": {"HostName": "old-phone", "DNSName": "old-phone.tail.ts.net.", "OS": "android",
              "TailscaleIPs": ["100.2.2.2"], "Online": True},
    },
})


class HelperTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.cfg_path = os.path.join(self.tmp.name, "room-light-pc", "config.json")
        self.phone_srv, self.phone = fake_phone.start(code="TEST1234")
        self.phone_port = self.phone_srv.server_address[1]
        self.hub = h.Hub(h.Config(self.cfg_path), tailscale_runner=lambda: TAILSCALE_JSON,
                         poll_seconds=0.2)
        self.port = free_port()
        self.srv = h.serve(self.hub, self.port)
        threading.Thread(target=self.srv.serve_forever, args=(0.05,), daemon=True).start()

    def tearDown(self):
        self.hub.stop.set()
        self.hub.wake.set()
        self.srv.shutdown()
        self.srv.server_close()
        self.phone_srv.shutdown()
        self.phone_srv.server_close()
        self.tmp.cleanup()

    # -- helpers --
    def req(self, method, path, body=None, headers=None):
        data = json.dumps(body).encode() if body is not None else None
        r = urllib.request.Request(f"http://127.0.0.1:{self.port}{path}", data=data, method=method)
        if data is not None:
            r.add_header("Content-Type", "application/json")
        for k, v in (headers or {}).items():
            r.add_header(k, v)
        try:
            with urllib.request.urlopen(r, timeout=15) as resp:
                return resp.status, json.loads(resp.read())
        except urllib.error.HTTPError as e:
            with e:
                return e.code, json.loads(e.read())

    def set_up_phone(self, code="TEST1234"):
        return self.req("POST", "/setup", {"address": "127.0.0.1", "port": self.phone_port, "code": code})

    # -- tests --
    def test_not_set_up(self):
        st, j = self.req("GET", "/state")
        self.assertEqual(st, 200)
        self.assertFalse(j["configured"])
        self.assertEqual(j["error"], h.NOT_SET_UP)
        st, j = self.req("POST", "/power", {"on": True})
        self.assertEqual(st, 409)
        st, j = self.req("GET", "/bar")
        self.assertFalse(j["lit"])
        self.assertIn("not set up", j["tooltip"])

    def test_setup_wrong_code_saves_nothing(self):
        st, j = self.set_up_phone("WRONG999")
        self.assertEqual(st, 502)
        self.assertEqual(j["error"], h.WRONG_CODE)
        self.assertFalse(os.path.exists(self.cfg_path))

    def test_setup_bad_inputs(self):
        st, j = self.req("POST", "/setup", {"address": "", "code": "TEST1234"})
        self.assertEqual(st, 400)
        st, j = self.req("POST", "/setup", {"address": "127.0.0.1", "code": "abc"})
        self.assertEqual(st, 400)
        self.assertIn("8 letters or digits", j["error"])

    def test_setup_saves_private_config_and_never_returns_code(self):
        st, j = self.set_up_phone("test1234")      # typed in lower case still works
        self.assertEqual(st, 200, j)
        self.assertTrue(j["configured"])
        self.assertEqual(j["state"]["brightness"], 180)
        mode = stat.S_IMODE(os.stat(self.cfg_path).st_mode)
        self.assertEqual(mode, 0o600)
        with open(self.cfg_path) as f:
            saved = json.load(f)
        self.assertEqual(saved["code"], "TEST1234")
        self.assertEqual(saved["port"], self.phone_port)
        for path in ("/state", "/setup", "/favorites", "/bar"):
            _, j = self.req("GET", path)
            self.assertNotIn("TEST1234", json.dumps(j), path)

    def test_commands_reach_phone(self):
        self.set_up_phone()
        st, j = self.req("POST", "/power", {"on": False})
        self.assertEqual(st, 200, j)
        self.assertIs(j["state"]["on"], False)
        st, j = self.req("POST", "/brightness", {"level": 100})
        self.assertEqual(j["state"]["brightness"], 100)
        st, j = self.req("POST", "/color", {"hex": "#00ff00"})
        self.assertEqual(j["state"]["color"], "#00FF00")
        self.assertEqual(j["state"]["mode"], "color")
        st, j = self.req("POST", "/white", {"id": "warm"})
        self.assertEqual(j["state"]["mode"], "white")
        self.assertEqual([p for p, _ in self.phone.log], ["/power", "/brightness", "/color", "/white"])
        st, j = self.req("GET", "/state")
        self.assertTrue(j["ok"])
        self.assertEqual(j["state"]["mode"], "white")

    def test_bad_commands_rejected_locally(self):
        self.set_up_phone()
        for path, body in (("/brightness", {"level": 0}), ("/brightness", {"level": 256}),
                           ("/brightness", {"level": True}), ("/color", {"hex": "red"}),
                           ("/white", {"id": "hot"}), ("/power", {"on": "yes"})):
            st, j = self.req("POST", path, body)
            self.assertEqual(st, 400, (path, body))
            self.assertFalse(j["ok"])
        self.assertEqual(self.phone.log, [])

    def test_phone_bad_input_message(self):
        with self.assertRaises(h.PhoneError) as cm:
            h.phone_request("127.0.0.1", self.phone_port, "TEST1234", "POST", "/brightness", {"level": 0})
        self.assertEqual(cm.exception.status, 400)
        self.assertIn("level must be 1-255", cm.exception.message)

    def test_favorites(self):
        self.set_up_phone()
        self.phone.favorites["colors"].append({"name": "Ninth", "hex": "#123456"})
        self.phone.favorites["colors"].insert(0, {"name": "Broken", "hex": "nope"})
        st, j = self.req("GET", "/favorites?fresh=1")
        self.assertTrue(j["ok"])
        self.assertEqual(len(j["favorites"]["colors"]), 8)
        self.assertEqual(j["favorites"]["colors"][0]["name"], "Red")
        self.assertEqual([w["id"] for w in j["favorites"]["whites"]], ["warm", "cool"])

    def test_pc_control_off(self):
        self.set_up_phone()
        self.hub.config.data["port"] = free_port()     # nothing listens there
        self.hub.tried_at = 0
        self.hub.state_at = 0
        st, j = self.req("GET", "/state")
        self.assertEqual(j["error"], h.PC_OFF)
        self.assertFalse(j["ok"])
        st, j = self.req("POST", "/power", {"on": True})
        self.assertEqual(st, 502)
        self.assertEqual(j["error"], h.PC_OFF)

    def test_unreachable(self):
        with self.assertRaises(h.PhoneError) as cm:
            h.phone_request("192.0.2.1", 8765, "TEST1234", "GET", "/state", timeout=0.5)
        self.assertEqual(cm.exception.message, h.UNREACHABLE)

    def test_code_changed_on_phone(self):
        self.set_up_phone()
        self.phone.code = "NEWCODE1"
        self.hub.state_at = 0
        _, j = self.req("GET", "/state")
        self.assertEqual(j["error"], h.WRONG_CODE)
        _, b = self.req("GET", "/bar")
        self.assertEqual(b["tooltip"], "Room light: Wrong code")

    def test_not_room_light(self):
        self.phone.ping = {"app": "something-else"}
        st, j = self.set_up_phone()
        self.assertEqual(st, 502)
        self.assertEqual(j["error"], h.NOT_ROOM_LIGHT)

    def test_watch_polls_in_background(self):
        self.set_up_phone()
        self.req("GET", "/state?watch=1")
        with self.phone.lock:
            self.phone.state["brightness"] = 42
        time.sleep(0.8)
        self.assertEqual(self.hub.snapshot()["state"]["brightness"], 42)

    def test_forget(self):
        self.set_up_phone()
        st, j = self.req("POST", "/forget", {})
        self.assertFalse(j["configured"])
        with open(self.cfg_path) as f:
            self.assertEqual(json.load(f), {})

    def test_local_only_guards(self):
        st, j = self.req("GET", "/state", headers={"Origin": "https://evil.example"})
        self.assertEqual(st, 403)
        st, j = self.req("GET", "/state", headers={"Host": "evil.example:8766"})
        self.assertEqual(st, 403)
        r = urllib.request.Request(f"http://127.0.0.1:{self.port}/power", data=b'{"on":true}',
                                   method="POST", headers={"Content-Type": "text/plain"})
        with self.assertRaises(urllib.error.HTTPError) as cm:
            urllib.request.urlopen(r, timeout=5)
        cm.exception.close()
        self.assertEqual(cm.exception.code, 415)

    def test_setup_lists_phones(self):
        _, j = self.req("GET", "/setup")
        names = [p["name"] for p in j["phones"]]
        self.assertEqual(names, ["old-phone", "Pixel 11"])   # online first, iPhone and laptop left out
        self.assertEqual(j["phones"][1]["address"], "100.64.0.11")


class CoalesceTest(unittest.TestCase):
    def test_latest_brightness_wins(self):
        with tempfile.TemporaryDirectory() as d:
            cfg = h.Config(os.path.join(d, "c.json"))
            cfg.data = {"address": "x", "code": "TEST1234"}
            hub = h.Hub(cfg)
            sent = []

            def slow_phone(method, path, body=None, timeout=4.0):
                time.sleep(0.2)
                sent.append(body["level"])
                return {"on": True, "brightness": body["level"], "mode": "white", "color": None,
                        "link": "connected"}

            hub._phone = slow_phone
            results = {}

            def go(n):
                results[n] = hub.command("/brightness", {"level": n})

            threads = []
            for n in range(1, 11):
                t = threading.Thread(target=go, args=(n,))
                t.start()
                threads.append(t)
                time.sleep(0.01)
            for t in threads:
                t.join()
            self.assertEqual(sent[0], 1)
            self.assertEqual(sent[-1], 10)
            self.assertLessEqual(len(sent), 3)
            self.assertTrue(all(r[0] == 200 for r in results.values()))
            self.assertEqual(hub.snapshot()["state"]["brightness"], 10)


class PureTest(unittest.TestCase):
    def test_clean_address(self):
        self.assertEqual(h.clean_address(" http://100.64.0.11:8765/ "), ("100.64.0.11", 8765))
        self.assertEqual(h.clean_address("pixel-11"), ("pixel-11", None))
        self.assertEqual(h.clean_address("pixel-11.tailnet.ts.net"), ("pixel-11.tailnet.ts.net", None))
        self.assertEqual(h.clean_address("bad host; rm"), (None, None))

    def test_clean_code(self):
        self.assertEqual(h.clean_code(" ab12-cd34 "), "ab12cd34")
        self.assertIsNone(h.clean_code("abc"))
        self.assertIsNone(h.clean_code("ABCD123!"))

    def test_bar_view(self):
        base = {"configured": True, "error": None}
        v = h.bar_view(dict(base, state={"on": True, "brightness": 255, "mode": "color",
                                          "color": "#FF0000", "link": "connected"}))
        self.assertTrue(v["lit"])
        self.assertEqual(v["tooltip"], "Room light: on, brightness 100%, colour #FF0000")
        v = h.bar_view(dict(base, state={"on": False, "brightness": 10, "mode": None,
                                          "color": None, "link": "resting"}))
        self.assertFalse(v["lit"])
        self.assertEqual(v["tooltip"], "Room light: off")
        v = h.bar_view(dict(base, state={"on": None, "brightness": None, "mode": None,
                                          "color": None, "link": "failed"}))
        self.assertIn("could not reach the light", v["tooltip"])
        v = h.bar_view({"configured": True, "error": h.UNREACHABLE, "state": {"on": True}})
        self.assertFalse(v["lit"])

    def test_tailscale_missing(self):
        def boom():
            raise FileNotFoundError()
        phones, err = h.tailscale_phones(boom)
        self.assertEqual(phones, [])
        self.assertIn("not installed", err)


if __name__ == "__main__":
    unittest.main()
