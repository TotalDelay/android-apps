# Room Light on the PC

Controls the Bluetooth room light from this Linux PC. The PC has no Bluetooth,
so it goes the long way round:

    PC  ->  Tailscale  ->  Room Light app on the phone  ->  Bluetooth  ->  light

What you get:

- **A light bulb in the top bar.** Bright when the light is on, dim when it is
  off or the phone cannot be reached. Hover it to see the brightness and what
  is going on. Click it for a small panel: on/off switch, brightness slider,
  the first 8 colours from the phone app's list, Warm white and Cool white.
  Click anywhere else or press Escape to close it.
- **A widget for Modularity**, with the same controls, to place on an
  environment's screen.

## Setting it up (once)

1. On the phone, open Room Light and turn on **PC control**. It shows an
   8-character code.
2. Make sure the phone and the PC are both on Tailscale.
3. Click the light bulb in the top bar (or use the Modularity widget). The
   first time it shows the setup step: pick the phone (it finds phones on
   Tailscale by itself; you can also type the phone's Tailscale address),
   type the code, press **Connect**.

That's it. The phone and code are kept in `~/.config/room-light-pc/config.json`
(only readable by you). "Change phone" at the bottom of the panel runs the
setup again, for example after the code was changed on the phone.

## When something is wrong

The panel and the bulb's tooltip say it in plain words:

- *Phone not reachable (is it on and on Tailscale?)*: the phone is off, asleep
  without network, or not on Tailscale.
- *PC control is off on the phone*: the phone answers, but PC control is
  switched off in the Room Light app.
- *Wrong code*: the code was changed on the phone; use "Change phone" and type
  the new one.
- *The Room Light helper on this PC is not running*: run `./install.sh` again.

## Installing and removing

    ./install.sh      # installs or updates; safe to run again
    ./uninstall.sh    # removes everything but the phone settings
    ./uninstall.sh --forget   # also forgets the phone and code

`install.sh` copies the helper to `~/.local/share/room-light-pc`, starts it as
a background service that starts with the computer, puts the bulb in the top
bar (right side; your bar settings are backed up first, next to
`~/.config/omarchy/shell.json`) and reloads the bar.

This PC's top bar is Omarchy's own bar (not Waybar), and its pop-out panels
already float at the top right, close on a click outside or Escape, and use
the current Omarchy theme's colours. So no extra window rules are needed.

## The Modularity widget

`modularity-widget/` holds a self-made block for Modularity:
`block.mjs` (its code) and `widget/index.html` (its page). Block settings:
in: none, out: none, widget: true. It talks to the same helper, so setup done
in the top bar counts for the widget too, and the other way round.

## How the pieces fit (for whoever works on it next)

- `helper/room_light_helper.py`: the helper. Python, nothing to install. It
  listens on 127.0.0.1:8766 only and relays to the phone on port 8765 with the
  code. Local addresses: `GET /state` (`?watch=1` keeps it asking the phone
  every 3 s while something is open), `GET /favorites`, `GET /bar`,
  `GET /setup`, `POST /setup`, `POST /forget`, and the four commands
  `POST /power`, `/brightness`, `/color`, `/white` (same bodies as the phone).
  It never hands the code back out. Newer brightness values replace older ones
  still waiting, so dragging the slider does not pile up.
- `bar-widget/`: the bulb and its panel for the Omarchy bar.
- `modularity-widget/`: the Modularity block and page.
- `dev/fake_phone.py`: a pretend phone with the same contract, for testing
  without the phone. `dev/widget_preview.mjs` shows the widget page outside
  Modularity.
- `tests/`: the helper's tests, against the pretend phone. Run them with:

      python3 -m unittest discover tests

## Screenshots (taken with the pretend phone)

`docs/` has the bar panel (setup, on, not reachable), the Modularity widget
(setup, on, not reachable) and the bulb in the bar.
