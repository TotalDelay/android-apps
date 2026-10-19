#!/usr/bin/env bash
# Removes Room Light PC for the current user: the bar bulb, the helper service
# and its files. Keeps the settings (phone and code) unless --forget is given.
set -uo pipefail

PLUGIN_ID="admin.roomlight"
PLUGIN_DIR="$HOME/.config/omarchy/plugins/$PLUGIN_ID"
UNIT="room-light-pc.service"
SHELL_JSON="$HOME/.config/omarchy/shell.json"

say() { printf '%s\n' "$*"; }

# ---- the bulb ---------------------------------------------------------------
if [[ -f $SHELL_JSON ]] && grep -q "\"$PLUGIN_ID\"" "$SHELL_JSON"; then
  backup="$SHELL_JSON.bak-room-light-$(date +%Y%m%d-%H%M%S)"
  cp -p "$SHELL_JSON" "$backup"
  removed=0
  if command -v omarchy >/dev/null && omarchy-shell shell ping >/dev/null 2>&1; then
    omarchy plugin disable "$PLUGIN_ID" >/dev/null 2>&1 && removed=1
  fi
  if [[ $removed = 0 ]] || grep -q "\"$PLUGIN_ID\"" "$SHELL_JSON"; then
    tmp=$(mktemp)
    jq --arg id "$PLUGIN_ID" '
      if .bar.layout then .bar.layout |= with_entries(.value |= map(select(.id != $id))) else . end
      | if .plugins then .plugins |= map(select(.id != $id)) else . end
    ' "$SHELL_JSON" > "$tmp" && cat "$tmp" > "$SHELL_JSON"
    rm -f "$tmp"
  fi
  say "Took the bulb out of the bar (backup: $backup)"
fi
rm -rf "$PLUGIN_DIR"
if command -v omarchy-shell >/dev/null && omarchy-shell shell ping >/dev/null 2>&1; then
  omarchy-shell shell rescanPlugins >/dev/null 2>&1 || true
fi

# ---- the helper -------------------------------------------------------------
systemctl --user disable --now "$UNIT" >/dev/null 2>&1 || true
rm -f "$HOME/.config/systemd/user/$UNIT"
systemctl --user daemon-reload
rm -rf "$HOME/.local/share/room-light-pc"
say "Stopped and removed the helper"

if [[ ${1:-} == "--forget" ]]; then
  rm -rf "$HOME/.config/room-light-pc"
  say "Forgot the phone and code"
else
  say "Kept the phone settings in ~/.config/room-light-pc (run with --forget to remove them)"
fi
