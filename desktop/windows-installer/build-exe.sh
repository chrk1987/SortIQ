#!/usr/bin/env bash
# Builds desktop/build/windows/StorIQ-Setup-<version>.exe on Linux. Needs: sudo apt install nsis unzip curl
set -euo pipefail
cd "$(dirname "$0")/../.."

# Eclipse Temurin Java for 64-bit Windows, packed into the installer. Change all three together.
JAVA_URL="https://github.com/adoptium/temurin21-binaries/releases/download/jdk-21.0.13.1%2B2/OpenJDK21U-jre_x64_windows_hotspot_21.0.13.1_2.zip"
JAVA_SHA256="e15ee1e54a5a3b38027a09cedfa87bc3348d7dd3ce50866dd3d9671d7fffc6c1"
JAVA_DIR="jdk-21.0.13.1+2-jre"

command -v makensis >/dev/null || { echo "makensis is missing: sudo apt install nsis" >&2; exit 1; }
VERSION=$(sed -n 's/.*packageVersion = "\(.*\)".*/\1/p' desktop/build.gradle.kts)
WORK="$PWD/desktop/build/windows"
ZIP="$WORK/java-${JAVA_SHA256:0:12}.zip"

./gradlew :desktop:windowsJar
if [ ! -f "$ZIP" ]; then
  curl -fL --retry 3 -o "$ZIP.part" "$JAVA_URL"
  echo "$JAVA_SHA256  $ZIP.part" | sha256sum -c -
  mv "$ZIP.part" "$ZIP"
fi
rm -rf "$WORK/java"
unzip -q "$ZIP" -d "$WORK/java"

OUT="$WORK/StorIQ-Setup-$VERSION.exe"
makensis -V2 -DVERSION="$VERSION" -DJAR="$WORK/StorIQ-windows.jar" -DRUNTIME="$WORK/java/$JAVA_DIR" \
  -DICON="$PWD/desktop/icons/storiq.ico" -DOUT="$OUT" desktop/windows-installer/storiq.nsi
echo "Done: $OUT"
