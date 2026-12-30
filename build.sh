#!/usr/bin/env bash
# Build Nazzilha.apk (unofficial GPL-3.0 fork of Zajil) from this
# text-only repository. Binaries are fetched/regenerated at build time
# (see BINARY-ASSETS.md): Gradle 9.8.2 and the IBM Plex Sans Arabic
# font from their official sources with SHA-256 verification, and the
# protection blocklists from their public sources.
# Signing key: nazzilha-release.p12 + signing.properties in this folder,
# generated on first build for the builder; keep both out of Git.
#
# Requirements: JDK 17, Android SDK (platform 37, build-tools 37,
# NDK 29.0.14206865), Rust with the aarch64-linux-android target and
# cargo-ndk 4.1.2 (rustup target add aarch64-linux-android;
# cargo install cargo-ndk --version 4.1.2 --locked).
set -euo pipefail
cd "$(dirname "$0")"
ROOT="$PWD"

if [ -z "${ANDROID_HOME:-}" ]; then
  if [ -d "$HOME/Android/Sdk" ]; then
    ANDROID_HOME="$HOME/Android/Sdk"
  elif [ -d "$HOME/workspace/android-toolchain/sdk" ]; then
    ANDROID_HOME="$HOME/workspace/android-toolchain/sdk"
  else
    ANDROID_HOME=/opt/android-sdk
  fi
fi
export ANDROID_HOME
if [ -x "$HOME/workspace/android-toolchain/jdk/bin/java" ]; then
  export JAVA_HOME="$HOME/workspace/android-toolchain/jdk"
  export PATH="$JAVA_HOME/bin:$PATH"
fi
export PATH="${CARGO_HOME:-$HOME/.cargo}/bin:$PATH"
# Rust installed via rustup without cargo proxies on PATH:
for d in "$HOME"/.rustup/toolchains/*/bin; do
  [ -x "$d/cargo" ] && PATH="$d:$PATH"
done
export PATH
OUT="${1:-$ROOT/Nazzilha.apk}"
case "$OUT" in /*) ;; *) OUT="$ROOT/$OUT" ;; esac

command -v cargo >/dev/null || {
  echo "cargo not found. Install Rust: https://rustup.rs" >&2; exit 1; }
cargo ndk --version >/dev/null 2>&1 || {
  echo "cargo-ndk not found. Run:" >&2
  echo "  rustup target add aarch64-linux-android" >&2
  echo "  cargo install cargo-ndk --version 4.1.2 --locked" >&2; exit 1; }

fetch() { # file url sha256
  if [ -f "$1" ] && echo "$3  $1" | sha256sum -c - >/dev/null 2>&1; then
    echo "ok (cached): $1"; return
  fi
  echo "downloading: $1"
  mkdir -p "$(dirname "$1")"
  curl -fsSL --retry 3 -o "$1.tmp" "$2"
  echo "$3  $1.tmp" | sha256sum -c -
  mv "$1.tmp" "$1"
}

echo "==> Fetching Gradle 9.8.2 (official distribution, hash-checked)"
fetch .gradle-dist/gradle-9.8.2-bin.zip \
  https://services.gradle.org/distributions/gradle-9.8.2-bin.zip \
  21bd5da2de49b642904077f38c0efdc7778e92b3ed0889392dca61b97e389607
if [ ! -x .gradle-dist/gradle-9.8.2/bin/gradle ]; then
  (cd .gradle-dist && python3 -c \
    "import zipfile; zipfile.ZipFile('gradle-9.8.2-bin.zip').extractall()")
  chmod +x .gradle-dist/gradle-9.8.2/bin/gradle
fi
GRADLE="$ROOT/.gradle-dist/gradle-9.8.2/bin/gradle"

echo "==> Fetching IBM Plex Sans Arabic (google/fonts, OFL-1.1, hash-checked)"
FONT_BASE=https://raw.githubusercontent.com/google/fonts/702964cf46bd/ofl/ibmplexsansarabic
FONT_DIR=android/app/src/main/res/font
fetch "$FONT_DIR/plex_arabic_regular.ttf" "$FONT_BASE/IBMPlexSansArabic-Regular.ttf" \
  6f611412270a132bbac838da9259d4c68569b4175f3b3b8fa3fa36a30b56dab9
fetch "$FONT_DIR/plex_arabic_medium.ttf" "$FONT_BASE/IBMPlexSansArabic-Medium.ttf" \
  b8363ab9f733dfa4f8e96b8b2102c24b5cf4110fb96d1d3d9a9412f6fb49cf74
fetch "$FONT_DIR/plex_arabic_semibold.ttf" "$FONT_BASE/IBMPlexSansArabic-SemiBold.ttf" \
  597bd5502e5997be4414e4c9c88834b30ff3784250c84f20bce2b20e53ebd467
fetch "$FONT_DIR/plex_arabic_bold.ttf" "$FONT_BASE/IBMPlexSansArabic-Bold.ttf" \
  691e0c891a38637ae6bbdb69700f8042cb0724a137bee615068ffdb92244f61f

echo "==> Regenerating protection blocklists from their public sources"
# The list hosts occasionally drop a transfer; retry the whole refresh.
for attempt in 1 2 3; do
  if sh tools/blocklists/refresh.sh; then break; fi
  [ "$attempt" = 3 ] && { echo "blocklist refresh failed" >&2; exit 1; }
  echo "retrying blocklist refresh ($attempt)..."
  sleep 5
done
if [ ! -s android/app/src/main/assets/blocklists/adult.hashes ]; then
  echo "NOTE: adult.hashes not present; creating an empty placeholder."
  echo "      The app runs with an empty adult list. Rebuild the real one"
  echo "      with tools/blocklists/make-adult-hashes.py (see BINARY-ASSETS.md)."
  : > android/app/src/main/assets/blocklists/adult.hashes
fi

echo "sdk.dir=$ANDROID_HOME" > android/local.properties

echo "==> Building release APK (unsigned; signed below with the builder key)"
(cd android && "$GRADLE" assembleRelease)
UNSIGNED=$(ls android/app/build/outputs/apk/release/*.apk | head -1)
echo "unsigned: $UNSIGNED"

BT=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)
if [ ! -f signing.properties ]; then
  echo "==> Generating signing password (signing.properties, keep private)"
  python3 - <<'PY'
import secrets
with open('signing.properties', 'w') as f:
    f.write('storepass=' + secrets.token_urlsafe(24) + '\n')
    f.write('alias=nazzilha\n')
PY
  chmod 600 signing.properties
fi
STOREPASS=$(grep '^storepass=' signing.properties | cut -d= -f2-)
ALIAS=$(grep '^alias=' signing.properties | cut -d= -f2-)
if [ ! -f nazzilha-release.p12 ]; then
  echo "==> Generating release keystore"
  keytool -genkeypair -keystore nazzilha-release.p12 -storetype PKCS12 \
    -storepass "$STOREPASS" -keypass "$STOREPASS" -alias "$ALIAS" \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Nazzilha,O=Dev Mishari,C=YE"
  chmod 600 nazzilha-release.p12
fi

echo "==> Aligning and signing"
"$BT/zipalign" -f 4 "$UNSIGNED" build-aligned.apk
"$BT/apksigner" sign --ks nazzilha-release.p12 \
  --ks-pass "pass:$STOREPASS" --key-pass "pass:$STOREPASS" \
  --ks-key-alias "$ALIAS" \
  --v1-signing-enabled true \
  --v2-signing-enabled true \
  --v3-signing-enabled true \
  --v4-signing-enabled false \
  --out "$OUT" build-aligned.apk
rm -f build-aligned.apk
"$BT/apksigner" verify --verbose "$OUT"
echo "APK ready: $OUT"
ls -lh "$OUT"
