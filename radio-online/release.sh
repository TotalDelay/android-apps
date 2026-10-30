#!/usr/bin/env bash
# Publishes a Radio Online release for the app's self-updater.
#
#   ./release.sh              build the signed APK and publish it as release v<versionName>
#   ./release.sh --dry-run    build and prepare the files, publish nothing
#   ./release.sh --repo-only  only make sure the public releases repo exists
#
# The signing key lives OUTSIDE this repo in ~/.config/radio-online/ and is created
# on first use. Never copy it into the repo: losing it or changing it means phones
# refuse the next update.
# The public repo TotalDelay/radio-releases holds only a README and releases
# (APK + latest.json). Never push source code there.
set -euo pipefail

REPO="TotalDelay/radio-releases"
CONF_DIR="$HOME/.config/radio-online"
KEYSTORE="$CONF_DIR/release.jks"
PROPS="$CONF_DIR/signing.properties"
ALIAS="radio-online"

cd "$(dirname "$(readlink -f "$0")")"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
export JAVA_HOME="${JAVA_HOME:-/usr/lib/jvm/java-21-openjdk}"

MODE="publish"
case "${1:-}" in
  --dry-run) MODE="dry" ;;
  --repo-only) MODE="repo" ;;
  "") ;;
  *) echo "unknown option: $1" >&2; exit 2 ;;
esac

die() { echo "release: $*" >&2; exit 1; }

ensure_repo() {
  if gh repo view "$REPO" >/dev/null 2>&1; then return; fi
  echo "Creating public repo $REPO"
  gh repo create "$REPO" --public \
    --description "Release builds of the Radio Online Android app (no source code)"
  local readme
  readme=$(cat <<'EOF'
# Radio Online releases

Release builds of the Radio Online Android app. This repo holds no source code,
only releases. Each release has the app file (APK) and `latest.json`, which the
app reads to update itself:

```
https://github.com/TotalDelay/radio-releases/releases/latest/download/latest.json
```
EOF
)
  gh api -X PUT "repos/$REPO/contents/README.md" \
    -f message="README" -f content="$(printf '%s\n' "$readme" | base64 -w0)" >/dev/null
}

ensure_key() {
  mkdir -p "$CONF_DIR"; chmod 700 "$CONF_DIR"
  if [[ -f "$KEYSTORE" && -f "$PROPS" ]]; then return; fi
  [[ -f "$KEYSTORE" ]] && die "$KEYSTORE exists but $PROPS is missing; restore it, do not make a new key"
  echo "Creating release signing key at $KEYSTORE"
  local pass
  pass=$(head -c 32 /dev/urandom | base64 | tr -dc 'A-Za-z0-9' | head -c 32)
  "$JAVA_HOME/bin/keytool" -genkeypair -noprompt -keystore "$KEYSTORE" -storetype PKCS12 \
    -alias "$ALIAS" -keyalg RSA -keysize 4096 -validity 36500 \
    -storepass "$pass" -keypass "$pass" -dname "CN=Radio Online, O=David Grubesic" >/dev/null
  umask 077
  cat > "$PROPS" <<EOF
storeFile=$KEYSTORE
storePassword=$pass
keyAlias=$ALIAS
keyPassword=$pass
EOF
  chmod 600 "$KEYSTORE" "$PROPS"
}

if [[ "$MODE" == "repo" ]]; then ensure_repo; echo "Repo ready: https://github.com/$REPO"; exit 0; fi

# Version from the app's build file.
GRADLE_FILE="app/build.gradle.kts"
[[ -f "$GRADLE_FILE" ]] || die "no $GRADLE_FILE"
VCODE=$(grep -oP '^\s*versionCode\s*=\s*\K[0-9]+' "$GRADLE_FILE" | head -1)
VNAME=$(grep -oP '^\s*versionName\s*=\s*"\K[^"]+' "$GRADLE_FILE" | head -1)
[[ -n "$VCODE" && -n "$VNAME" ]] || die "could not read versionCode/versionName from $GRADLE_FILE"
[[ "$VNAME" =~ ^[A-Za-z0-9._-]+$ ]] || die "versionName '$VNAME' must be letters, digits, dots or dashes"
TAG="v$VNAME"
echo "Version $VNAME (code $VCODE)"

if [[ "$MODE" == "publish" ]]; then
  ensure_repo
  gh release view "$TAG" --repo "$REPO" >/dev/null 2>&1 && die "release $TAG already exists; raise versionName and versionCode"
  # versionCode must go up, or phones will never take the update.
  PUBLISHED=$(curl -fsSL "https://github.com/$REPO/releases/latest/download/latest.json" 2>/dev/null \
    | grep -oP '"versionCode"\s*:\s*\K[0-9]+' || true)
  if [[ -n "$PUBLISHED" && "$VCODE" -le "$PUBLISHED" ]]; then
    die "versionCode $VCODE is not higher than the published $PUBLISHED"
  fi
fi

ensure_key
./gradlew -q assembleRelease
APK_SRC="app/build/outputs/apk/release/app-release.apk"
[[ -f "$APK_SRC" ]] || die "no signed release APK at $APK_SRC (is the signing snippet in $GRADLE_FILE?)"

APKSIGNER=$(ls -d "$ANDROID_HOME"/build-tools/*/apksigner 2>/dev/null | sort -V | tail -1)
[[ -n "$APKSIGNER" ]] || die "apksigner not found"
"$APKSIGNER" verify "$APK_SRC" || die "APK is not signed"
KEY_SHA=$("$JAVA_HOME/bin/keytool" -list -v -keystore "$KEYSTORE" -alias "$ALIAS" \
  -storepass "$(grep -oP '^storePassword=\K.*' "$PROPS")" | grep -oP 'SHA256:\s*\K\S+' | tr -d ':' | tr 'A-F' 'a-f')
"$APKSIGNER" verify --print-certs "$APK_SRC" | grep -q "SHA-256 digest: $KEY_SHA" \
  || die "APK is not signed with $KEYSTORE"

OUT="build/release-$VNAME"
rm -rf "$OUT"; mkdir -p "$OUT"
APK_NAME="radio-online-$VNAME.apk"
cp "$APK_SRC" "$OUT/$APK_NAME"
cat > "$OUT/latest.json" <<EOF
{
  "versionCode": $VCODE,
  "versionName": "$VNAME",
  "apkUrl": "https://github.com/$REPO/releases/download/$TAG/$APK_NAME"
}
EOF
echo "Prepared $OUT/$APK_NAME and $OUT/latest.json"

if [[ "$MODE" == "dry" ]]; then echo "Dry run: nothing published."; exit 0; fi

gh release create "$TAG" --repo "$REPO" --latest \
  --title "Radio Online $VNAME" --notes "Radio Online $VNAME (version code $VCODE)." \
  "$OUT/$APK_NAME" "$OUT/latest.json"
echo "Published https://github.com/$REPO/releases/tag/$TAG"
