#!/usr/bin/env bash
# Builds every app in this folder (each app is a subfolder with its own gradlew).
set -e
found=0
for g in */gradlew; do
  [ -e "$g" ] || continue
  found=1
  d=$(dirname "$g")
  echo "== building $d"
  (cd "$d" && ./gradlew --quiet assembleDebug)
done
[ $found = 1 ] || echo "no apps yet"
