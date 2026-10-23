#!/usr/bin/env python3
"""Experiments: can the room light take a colour without jumping to full brightness?

Development tool, not installed. Talks straight to the Room Light app on the phone
(PC control, test-only commands /debug/raw and /debug/autopress), with the phone's
address and pairing code from ~/.config/room-light-pc/config.json.

Every experiment:
  1. sets a known start: light on, a start colour (or white), and a known LOW
     brightness, pressed the way the app does it (LOW+1, then LOW);
  2. reads the light's status (0x0815) -> "before";
  3. does its variant (the frames listed below);
  4. reads the status again shortly after and a bit later -> "soon" / "later".
The reported brightness is status payload[5]; payload[1..3] look like R G B.

The app's own brightness press after colours (AutoPress) is switched off while the
experiments run and put back afterwards, as are the light's power and colour.

    python3 dev/light_experiments.py --list
    python3 dev/light_experiments.py                 # all experiments
    python3 dev/light_experiments.py --only rgb_4th_byte,two_frames_one_write --hold 6
    python3 dev/light_experiments.py --dry-run       # print the frames, send nothing
    python3 dev/light_experiments.py --address 127.0.0.1 --port 18765 --code ABCD2345

Results are printed and saved as JSON (default ~/.cache/room-light-pc/experiments/).
"""

import argparse
import datetime as dt
import json
import os
import sys
import time
import urllib.error
import urllib.request

CONFIG = os.path.join(os.environ.get("XDG_CONFIG_HOME") or os.path.expanduser("~/.config"),
                      "room-light-pc", "config.json")
OUT_DIR = os.path.expanduser("~/.cache/room-light-pc/experiments")
PORT = 8765
TIMEOUT = 45  # a request may have to wait for the phone to reconnect to the light

LOW = 0x30            # the "known low brightness" (48 of 255, about 19 %)
START_RGB = (0xFF, 0x80, 0x00)   # orange: the colour each colour experiment starts from
TEST_RGB = (0x00, 0x60, 0xFF)    # blue: the colour the variant sends
WARM_PRESET = 1       # the app's warm white
COOL_PRESET = 3       # the app's cool white


# ------------------------------------------------------------------ frames --

def frame(cmd, *payload):
    body = bytes([len(payload), cmd >> 8, cmd & 0xFF, *payload])
    return b"\x55\xAA" + body + bytes([(-sum(body)) & 0xFF])


def hx(b):
    return b.hex(" ").upper()


def cmd(code, *payload):
    """A command for /debug/raw: command and payload bytes, framed by the phone."""
    return hx(bytes([code >> 8, code & 0xFF, *payload]))


def whole(*frames):
    """Whole frames sent exactly as given, in one Bluetooth write."""
    return hx(b"".join(frames))


POWER, BRIGHT, RGB, RANDOM, SCENE, WARMCOOL, WHITE_BRIGHT, WHITE_PRESET, STATUS, MODE = (
    0x0805, 0x0801, 0x0802, 0x0803, 0x0806, 0x0807, 0x0808, 0x0809, 0x0815, 0x0102)


def press(code, level):
    """What a hand on the slider sends: a neighbouring level, then the level."""
    near = 254 if level >= 255 else level + 1
    return [cmd(code, near), cmd(code, level)]


def colour_start(level=LOW):
    return [cmd(POWER, 1), cmd(RGB, *START_RGB)] + press(BRIGHT, level)


def white_start(level=LOW):
    return [cmd(POWER, 1), cmd(WHITE_PRESET, WARM_PRESET)] + press(WHITE_BRIGHT, level)


def scaled(rgb, level):
    return tuple(round(c * level / 255) for c in rgb)


# Each step is a hex string for /debug/raw or ("wait", seconds).
# "expect" is the brightness the light should report if the variant keeps it.
EXPERIMENTS = [
    dict(name="control_rgb",
         why="Control: a plain colour, as the app sends it today. Expected to jump to full. "
             "Also shows whether the status reply sees the jump at all.",
         start=colour_start(), steps=[cmd(RGB, *TEST_RGB)], expect=LOW),
    dict(name="rgb_4th_byte",
         why="Colour with the brightness as a 4th byte (like the 3-byte scene form other "
             "models of this light take).",
         start=colour_start(), steps=[cmd(RGB, *TEST_RGB, LOW)], expect=LOW),
    dict(name="rgb_4th_byte_zero",
         why="Colour with a 4th byte of 0, in case it is a 'keep brightness' flag.",
         start=colour_start(), steps=[cmd(RGB, *TEST_RGB, 0)], expect=LOW),
    dict(name="two_frames_one_write",
         why="Colour and brightness frames together in one Bluetooth write (16 bytes), so "
             "the light may handle both before it shows anything.",
         start=colour_start(),
         steps=[whole(frame(RGB, *TEST_RGB), frame(BRIGHT, LOW + 1))], expect=LOW + 1),
    dict(name="colour_while_off",
         why="Switch off, send colour and brightness while dark, switch on again: if the "
             "light keeps them while off, the jump never shows.",
         start=colour_start(),
         steps=[cmd(POWER, 0), ("wait", 0.3), cmd(RGB, *TEST_RGB), ("wait", 0.3), STATUS]
               + press(BRIGHT, LOW) + [cmd(POWER, 1)], expect=LOW),
    dict(name="white_via_warm_cool",
         why="Whites: change the warm/cool level (0x0807) instead of picking a white preset.",
         start=white_start(), steps=[cmd(WARMCOOL, 0xC0)], expect=LOW),
    dict(name="same_colour_again",
         why="The colour the light already shows, sent again: does every colour jump, or "
             "only a change?",
         start=colour_start(), steps=[cmd(RGB, *START_RGB)], expect=LOW),
    dict(name="brightness_before_colour",
         why="Brightness first, colour after (iLink sends colour first).",
         start=colour_start(), steps=[cmd(BRIGHT, LOW + 1), cmd(RGB, *TEST_RGB)], expect=LOW + 1),
    dict(name="fast_follow",
         why="Colour, then the brightness press straight away (the app waits 300 ms today): "
             "measures whether a quicker press is taken, for a shorter flash.",
         start=colour_start(), steps=[cmd(RGB, *TEST_RGB)] + press(BRIGHT, LOW), expect=LOW),
    dict(name="colour_then_same_level",
         why="Colour, then only the exact level (no neighbour first): tells whether the light "
             "ignores a level it thinks it already has (why the app presses LOW+1 first).",
         start=colour_start(), steps=[cmd(RGB, *TEST_RGB), ("wait", 0.5), cmd(BRIGHT, LOW)],
         expect=LOW),
    dict(name="white_preset_2nd_byte",
         why="White preset with the brightness as a 2nd byte.",
         start=white_start(), steps=[cmd(WHITE_PRESET, COOL_PRESET, LOW)], expect=LOW),
    dict(name="control_white",
         why="Control: a plain white preset, as the app sends it today. Expected to jump.",
         start=white_start(), steps=[cmd(WHITE_PRESET, COOL_PRESET)], expect=LOW),
    dict(name="mode_3_then_rgb",
         why="Mode select 3 (what iLink sends when opening its white tab) before a colour.",
         start=colour_start(), steps=[cmd(MODE, 3), ("wait", 0.3), cmd(RGB, *TEST_RGB)],
         expect=LOW),
    dict(name="led_random",
         why="LED_RANDOM (0x0803): in iLink's command list but never sent by it.",
         start=colour_start(), steps=[cmd(RANDOM)], expect=LOW),
    dict(name="prescaled_rgb_at_full",
         why="Reference for the fallback: brightness at full, colour values scaled down to "
               "LOW. Brightness reads 255 by design; only David's eyes can judge it.",
         start=colour_start(255), steps=[cmd(RGB, *scaled(TEST_RGB, LOW))], expect=255),
]
STATUS_STEP = STATUS  # a bare 0x0815 inside steps means: read the status there


# ------------------------------------------------------------------ phone --

class Phone:
    def __init__(self, address, port, code, dry=False):
        host = f"[{address}]" if ":" in address else address
        self.base = f"http://{host}:{port}"
        self.code = code
        self.dry = dry

    def call(self, method, path, body=None):
        if self.dry:
            return {}
        data = json.dumps(body).encode() if body is not None else None
        req = urllib.request.Request(self.base + path, data=data, method=method)
        req.add_header("Authorization", f"Bearer {self.code}")
        if data is not None:
            req.add_header("Content-Type", "application/json")
        try:
            with urllib.request.urlopen(req, timeout=TIMEOUT) as r:
                return json.loads(r.read() or b"null")
        except urllib.error.HTTPError as e:
            msg = e.read().decode(errors="replace")
            raise SystemExit(f"{method} {path}: the phone answered {e.code} {msg}")
        except (urllib.error.URLError, OSError) as e:
            raise SystemExit(f"{method} {path}: phone not reachable ({e})")

    def raw(self, hex_text):
        if self.dry:
            print(f"      send {hex_text}")
            return {"sent": hex_text, "reply": "", "parsed": None}
        return self.call("POST", "/debug/raw", {"hex": hex_text})

    def status(self):
        r = self.raw(cmd(STATUS, 0x06))
        s = r.get("status")
        if s is not None:
            s["payload"] = r["parsed"]["payload"]
        return s


def run_steps(phone, steps, gap):
    """Sends steps in order. Returns the status reads taken inside the steps."""
    reads = []
    for st in steps:
        if isinstance(st, tuple) and st[0] == "wait":
            time.sleep(st[1])
        elif st == STATUS_STEP:
            reads.append(phone.status())
        else:
            phone.raw(st)
            time.sleep(gap)
    return reads


def verdict(e, before, soon, later):
    if not soon or not later:
        return "no status"
    start_level = 255 if e["name"] == "prescaled_rgb_at_full" else LOW
    note = "" if before and before["brightness"] == start_level else \
        f" (start read {before['brightness'] if before else '?'}, not {start_level})"
    if soon["brightness"] == e["expect"] and later["brightness"] == e["expect"]:
        return "kept" + note
    if later["brightness"] == 255:
        return "jumped to full" + note
    return f"changed ({soon['brightness']} then {later['brightness']})" + note


def remember(phone):
    """What the light shows now, to put back at the end."""
    app = phone.call("GET", "/state")
    st = phone.status()
    auto = phone.call("GET", "/debug/autopress")
    return {"app": app, "status": st, "autopress": (auto or {}).get("on", True)}


def restore(phone, was):
    app, st = was["app"] or {}, was["status"] or {}
    level = (app.get("brightness") or (st or {}).get("brightness") or 255)
    steps = [cmd(POWER, 1)]
    if app.get("mode") == "white":
        # The app's state does not say which white; warm is the app's first one.
        steps += [cmd(WHITE_PRESET, WARM_PRESET)] + press(WHITE_BRIGHT, level)
    else:
        hexcol = app.get("color") or (st.get("rgb") if st else None) or "#FFFFFF"
        rgb = bytes.fromhex(hexcol.lstrip("#"))
        steps += [cmd(RGB, *rgb), ("wait", 0.5)] + press(BRIGHT, level)
    if app.get("on") is False or (app.get("on") is None and st and st.get("on") is False):
        steps.append(cmd(POWER, 0))
    run_steps(phone, steps, 0.3)
    phone.call("POST", "/debug/autopress", {"on": bool(was["autopress"])})
    return steps


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--list", action="store_true", help="list the experiments and exit")
    ap.add_argument("--only", help="comma separated experiment names")
    ap.add_argument("--address", help="phone address (default: from the PC control settings)")
    ap.add_argument("--port", type=int)
    ap.add_argument("--code", help="pairing code (default: from the PC control settings)")
    ap.add_argument("--hold", type=float, default=0,
                    help="seconds to leave each result showing (time for David to look)")
    ap.add_argument("--gap", type=float, default=0.15, help="pause between writes, seconds")
    ap.add_argument("--dry-run", action="store_true", help="print the frames, send nothing")
    ap.add_argument("--out", help="JSON file for the results")
    a = ap.parse_args()

    if a.list:
        for e in EXPERIMENTS:
            print(f"{e['name']:24} {e['why']}")
        return
    chosen = EXPERIMENTS
    if a.only:
        names = [n.strip() for n in a.only.split(",") if n.strip()]
        unknown = [n for n in names if n not in {e["name"] for e in EXPERIMENTS}]
        if unknown:
            raise SystemExit(f"unknown experiment(s): {', '.join(unknown)}")
        chosen = [e for e in EXPERIMENTS if e["name"] in names]

    cfg = {}
    if os.path.exists(CONFIG):
        with open(CONFIG) as f:
            cfg = json.load(f)
    address = a.address or cfg.get("address")
    code = a.code or cfg.get("code")
    port = a.port or cfg.get("port") or PORT
    if not (address and code) and not a.dry_run:
        raise SystemExit("no phone address or code (set up the PC control first, or pass --address/--code)")
    phone = Phone(address or "-", port, code or "-", dry=a.dry_run)

    if not a.dry_run:
        ping = phone.call("GET", "/ping")
        print(f"phone: {address}:{port} {ping}")
    was = remember(phone) if not a.dry_run else {"app": {}, "status": None, "autopress": True}
    print(f"light before the experiments: {json.dumps(was)}")
    phone.call("POST", "/debug/autopress", {"on": False})

    results = []
    try:
        for e in chosen:
            print(f"\n== {e['name']}: {e['why']}")
            run_steps(phone, e["start"], a.gap)
            time.sleep(1.0)
            before = phone.status()
            t0 = time.monotonic()
            inside = run_steps(phone, e["steps"], a.gap)
            soon = phone.status()
            soon_ms = round((time.monotonic() - t0) * 1000)
            time.sleep(1.5)
            later = phone.status()
            v = verdict(e, before, soon, later) if not a.dry_run else "dry run"
            r = dict(name=e["name"], why=e["why"], start=e["start"],
                     steps=[s if isinstance(s, str) else list(s) if isinstance(s, tuple) else "STATUS"
                            for s in e["steps"]],
                     expect=e["expect"], before=before, inside=inside, soon=soon, soon_ms=soon_ms,
                     later=later, verdict=v)
            results.append(r)
            b = lambda s: s["brightness"] if s else "?"
            print(f"   brightness before {b(before)}, soon ({soon_ms} ms) {b(soon)}, later {b(later)}"
                  f"; colour later {later.get('rgb') if later else '?'} -> {v}")
            if a.hold:
                time.sleep(a.hold)
    finally:
        restored = restore(phone, was) if not a.dry_run else []
        print(f"\nlight put back ({len([s for s in restored if isinstance(s, str)])} writes), "
              f"brightness press after colours back {'on' if was['autopress'] else 'off'}")

    control = next((r for r in results if r["name"] == "control_rgb"), None)
    if control and control["verdict"] == "kept":
        print("\nNOTE: the control colour did not show a jump in the status reply, so the "
              "reported brightness cannot see the jump; David's eyes are the evidence.")

    out = a.out
    if not out and not a.dry_run:
        os.makedirs(OUT_DIR, exist_ok=True)
        out = os.path.join(OUT_DIR, dt.datetime.now().strftime("%Y-%m-%d_%H%M%S") + ".json")
    if out:
        with open(out, "w") as f:
            json.dump({"when": dt.datetime.now().isoformat(timespec="seconds"), "low": LOW,
                       "light_before": was, "results": results}, f, indent=2)
        print(f"results saved to {out}")

    print("\nsummary:")
    for r in results:
        print(f"  {r['name']:24} {r['verdict']}")


if __name__ == "__main__":
    sys.exit(main())
