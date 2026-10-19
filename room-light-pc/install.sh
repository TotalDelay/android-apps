#!/usr/bin/env bash
# Installs Room Light PC for the current user. Safe to run again (updates in place).
#   - the helper to ~/.local/share/room-light-pc and a systemd user service (enabled, started)
#   - the light bulb for the Omarchy bar (~/.config/omarchy/plugins/admin.roomlight),
#     placed in the bar next to the other right-hand icons
# Settings (phone address and code) live in ~/.config/room-light-pc/config.json and
# are never touched here.
set -euo pipefail

SRC="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
DEST="$HOME/.local/share/room-light-pc"
PLUGIN_ID="admin.roomlight"
PLUGIN_DIR="$HOME/.config/omarchy/plugins/$PLUGIN_ID"
UNIT_DIR="$HOME/.config/systemd/user"
UNIT="room-light-pc.service"
SHELL_JSON="$HOME/.config/omarchy/shell.json"

say() { printf '%s\n' "$*"; }

# ---- 1. files ----------------------------------------------------------------
mkdir -p "$DEST/helper" "$DEST/modularity-widget/widget"
install -m 755 "$SRC/helper/room_light_helper.py" "$DEST/helper/room_light_helper.py"
install -m 644 "$SRC/modularity-widget/block.mjs" "$DEST/modularity-widget/block.mjs"
install -m 644 "$SRC/modularity-widget/widget/index.html" "$DEST/modularity-widget/widget/index.html"
install -m 755 "$SRC/uninstall.sh" "$DEST/uninstall.sh"
install -m 644 "$SRC/README.md" "$DEST/README.md"
say "Copied the helper to $DEST"

# ---- 2. the helper as a user service -----------------------------------------
mkdir -p "$UNIT_DIR"
cat > "$UNIT_DIR/$UNIT" <<EOF
[Unit]
Description=Room Light PC helper (relays to the Room Light app on the phone)
After=network-online.target tailscaled.service
Wants=network-online.target

[Service]
ExecStart=/usr/bin/python3 %h/.local/share/room-light-pc/helper/room_light_helper.py
Restart=on-failure
RestartSec=3

[Install]
WantedBy=default.target
EOF
systemctl --user daemon-reload
systemctl --user enable "$UNIT" >/dev/null 2>&1
systemctl --user restart "$UNIT"
for _ in $(seq 1 30); do
  curl -fsS -m 1 http://127.0.0.1:8766/health >/dev/null 2>&1 && break
  sleep 0.2
done
if curl -fsS -m 2 http://127.0.0.1:8766/health >/dev/null 2>&1; then
  say "Helper running on 127.0.0.1:8766"
else
  say "Warning: the helper did not answer; see: journalctl --user -u $UNIT"
fi

# ---- 3. the bulb in the Omarchy bar ------------------------------------------
mkdir -p "$PLUGIN_DIR"
for f in manifest.json BarWidget.qml Panel.qml Api.js; do
  install -m 644 "$SRC/bar-widget/$f" "$PLUGIN_DIR/$f"
done
say "Copied the bar bulb to $PLUGIN_DIR"

if [[ -f $SHELL_JSON ]]; then
  if ! grep -q "\"$PLUGIN_ID\"" "$SHELL_JSON"; then
    backup="$SHELL_JSON.bak-room-light-$(date +%Y%m%d-%H%M%S)"
    cp -p "$SHELL_JSON" "$backup"
    say "Backed up the bar settings to $backup"
    placed=0
    if command -v omarchy-shell >/dev/null && omarchy-shell shell ping >/dev/null 2>&1; then
      omarchy-shell shell rescanPlugins >/dev/null 2>&1 || true
      sleep 1
      after=""
      grep -q '"admin.phonebridge"' "$SHELL_JSON" && after="--after admin.phonebridge"
      # shellcheck disable=SC2086
      if omarchy plugin enable "$PLUGIN_ID" --section right $after >/dev/null 2>&1; then
        placed=1
      fi
    fi
    if [[ $placed = 0 ]]; then
      # Shell not running: add the entry to the right-hand section ourselves.
      tmp=$(mktemp)
      jq --arg id "$PLUGIN_ID" '
        .bar.layout.right = (
          (.bar.layout.right // []) as $r
          | ([$r | to_entries[] | select(.value.id == "admin.phonebridge") | .key] | first) as $i
          | if $i == null then $r + [{id: $id}] else $r[:$i+1] + [{id: $id}] + $r[$i+1:] end)
      ' "$SHELL_JSON" > "$tmp" && cat "$tmp" > "$SHELL_JSON"
      rm -f "$tmp"
    fi
    say "Added the bulb to the bar"
  else
    say "The bulb is already in the bar"
  fi
else
  say "No $SHELL_JSON found; add the 'Room Light' widget from the bar settings"
fi

# reload the bar so it picks up the new files (the shell may still be busy
# reloading after the step above, so give it a few seconds)
if command -v omarchy-shell >/dev/null; then
  for _ in 1 2 3 4 5 6; do
    if omarchy-shell shell ping >/dev/null 2>&1; then
      omarchy-shell shell rescanPlugins >/dev/null 2>&1 || true
      say "Reloaded the bar"
      break
    fi
    sleep 1
  done
fi

if [[ -f "$HOME/.config/room-light-pc/config.json" ]] && grep -q '"code"' "$HOME/.config/room-light-pc/config.json"; then
  say "Done. Already set up with a phone."
else
  say "Done. Click the light bulb in the bar and type the code from the Room Light app on the phone."
fi
