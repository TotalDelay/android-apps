#!/usr/bin/env bash
# Builds every app in this folder (each app is a subfolder with its own gradlew).
set -e
export JAVA_HOME=${ANDROID_JAVA_HOME:-/usr/lib/jvm/java-21-openjdk}
export ANDROID_HOME=${ANDROID_HOME:-$HOME/Android/Sdk}
found=0
for g in */gradlew; do
  [ -e "$g" ] || continue
  found=1
  d=$(dirname "$g")
  echo "== building $d"
  (cd "$d" && ./gradlew --quiet assembleDebug)
done
[ $found = 1 ] || echo "no apps yet"
