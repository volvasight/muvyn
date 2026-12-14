#!/usr/bin/env bash
# Builds desktop/build/appimage/MUVYN-<version>-x86_64.AppImage from the app folder Gradle makes.
# Needs a JDK with jpackage (21 or newer), curl, strip (binutils) and zip. The listener also needs mpv installed.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
root="$here/../.."
cd "$root"

version="$(sed -n 's/.*packageVersion = "\(.*\)".*/\1/p' desktop/build.gradle.kts)"
./gradlew :desktop:createReleaseDistributable

app="desktop/build/compose/binaries/main-release/app/muvyn"
out="desktop/build/appimage"
dir="$out/AppDir"
rm -rf "$dir"; mkdir -p "$dir/usr"
cp -r "$app"/. "$dir/usr/"
# smaller download: no debug symbols in the native libraries (Java's, Skia's), and only SQLite's Linux x64 part, not its
# Windows, Mac and ARM ones
find "$dir" -name '*.so' -exec strip --strip-unneeded {} +
for j in "$dir"/usr/lib/app/sqlite-bundled-jvm-*.jar; do zip -qd "$j" 'natives/linux_arm64/*' 'natives/windows_x64/*' 'natives/osx_*'; done

# a startup cache (Java's AOT cache): a short run records what the app loads, then it is stored ready to use, which halves
# the time to the first window. It must be made last, from these exact files: a file changed afterwards turns it off. It
# needs a screen; without one the AppImage is built without it and starts as before.
train() {
  local data; data="$(mktemp -d)"; mkdir -p "$data/muvyn"
  # a copy of this computer's library without the bot's token or the songs, so the run opens Home as a user would
  local lib="${XDG_DATA_HOME:-$HOME/.local/share}/muvyn"
  [ -d "$lib" ] && find "$lib" -maxdepth 1 -type f ! -name discord-bot.token ! -name '*.lck' -exec cp {} "$data/muvyn/" \;
  XDG_DATA_HOME="$data" MUVYN_MPV_ARGS="--ao=null" JAVA_TOOL_OPTIONS="-XX:AOTMode=record -XX:AOTConfiguration=$out/app.aotconf" \
    "$dir/usr/bin/muvyn" > "$out/train.log" 2>&1 &
  local pid=$!
  sleep 20; kill "$pid"; wait "$pid" || true
  JAVA_TOOL_OPTIONS="-XX:AOTMode=create -XX:AOTConfiguration=$out/app.aotconf -XX:AOTCache=$dir/usr/lib/muvyn.aot" \
    "$dir/usr/bin/muvyn" >> "$out/train.log" 2>&1
  rm -rf "$data" "$out/app.aotconf"
  [ -s "$dir/usr/lib/muvyn.aot" ] && echo 'java-options=-XX:AOTCache=$APPDIR/../muvyn.aot' >> "$dir/usr/lib/app/muvyn.cfg"
}
train || echo "No startup cache (see $out/train.log)"

cat > "$dir/AppRun" <<'RUN'
#!/bin/sh
here="$(dirname "$(readlink -f "$0")")"
exec "$here/usr/bin/muvyn" "$@"
RUN
chmod +x "$dir/AppRun"

cat > "$dir/muvyn.desktop" <<'DESKTOP'
[Desktop Entry]
Type=Application
Name=MUVYN
Comment=Music from YouTube, with no ads and no skip limit
Exec=muvyn
Icon=muvyn
Categories=AudioVideo;Audio;Player;
Terminal=false
# the window's class, so a dock or taskbar can match the open window to this entry and its icon
StartupWMClass=com-muvyn-desktop-MainKt
DESKTOP
cp "$here/muvyn.png" "$dir/muvyn.png"
cp "$here/muvyn.png" "$dir/.DirIcon"

tool="$out/appimagetool-x86_64.AppImage"
if [ ! -x "$tool" ]; then
  curl -L --fail -o "$tool" "https://github.com/AppImage/appimagetool/releases/download/continuous/appimagetool-x86_64.AppImage"
  chmod +x "$tool"
fi
# --appimage-extract-and-run: works without FUSE
# zstd at its strongest with 1 MB blocks packs about 4 MB tighter than the default
ARCH=x86_64 "$tool" --appimage-extract-and-run --mksquashfs-opt -b --mksquashfs-opt 1M --mksquashfs-opt -Xcompression-level --mksquashfs-opt 19 "$dir" "$out/MUVYN-$version-x86_64.AppImage"
echo "Built $out/MUVYN-$version-x86_64.AppImage"
