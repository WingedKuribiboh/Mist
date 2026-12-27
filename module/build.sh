#!/bin/sh
# Builds module/mist-system.zip from the release APK (Mist.apk) and the overlay.
set -e
cd "$(dirname "$0")"
SDK="${ANDROID_HOME:-$LOCALAPPDATA/Android/Sdk}"
TOOLS=$(ls -d "$SDK"/build-tools/* | tail -1)
JAR=$(ls -d "$SDK"/platforms/android-*/android.jar | tail -1)
rm -rf out && mkdir -p out
# The overlay is kept in files/ because the app ships it too; build it again only when its sources change.
OVERLAY=files/system/product/overlay/MistRecentsOverlay.apk
if [ ! -f "$OVERLAY" ] || [ -n "$(find overlay -type f -newer "$OVERLAY")" ]; then
    "$TOOLS/aapt2" compile --dir overlay/res -o out/res.zip
    "$TOOLS/aapt2" link -I "$JAR" --manifest overlay/AndroidManifest.xml --min-sdk-version 33 --target-sdk-version 33 -o out/overlay.apk out/res.zip
    mkdir -p "$(dirname "$OVERLAY")"
    "$TOOLS/zipalign" -f 4 out/overlay.apk "$OVERLAY"
    "$TOOLS/apksigner.bat" sign --ks "$USERPROFILE/.android/debug.keystore" --ks-pass pass:android "$OVERLAY"
    rm -f "$OVERLAY.idsig"
fi
cp -r files out/module
# Kept out of files/ since that is also the app's asset source dir (app/build.gradle.kts) — these
# per-accent boot animations are only ever read by bootanim-sync.sh, never by the app itself.
cp -r bootanim out/module/bootanim
mkdir -p out/module/system/system_ext/priv-app/Mist
cp ../Mist.apk out/module/system/system_ext/priv-app/Mist/Mist.apk
python -c "import shutil; shutil.make_archive('mist-system', 'zip', 'out/module')"
echo built mist-system.zip
