#!/bin/sh
# Builds module/mist-system.zip from the release APK (Mist.apk) and the overlay.
set -e
cd "$(dirname "$0")"
SDK="${ANDROID_HOME:-$LOCALAPPDATA/Android/Sdk}"
TOOLS=$(ls -d "$SDK"/build-tools/* | tail -1)
JAR=$(ls -d "$SDK"/platforms/android-*/android.jar | tail -1)
rm -rf out && mkdir -p out
"$TOOLS/aapt2" compile --dir overlay/res -o out/res.zip
"$TOOLS/aapt2" link -I "$JAR" --manifest overlay/AndroidManifest.xml --min-sdk-version 33 --target-sdk-version 33 -o out/overlay.apk out/res.zip
cp -r files out/module
mkdir -p out/module/system/product/overlay out/module/system/system_ext/priv-app/Mist
"$TOOLS/zipalign" -f 4 out/overlay.apk out/module/system/product/overlay/MistRecentsOverlay.apk
"$TOOLS/apksigner.bat" sign --ks "$USERPROFILE/.android/debug.keystore" --ks-pass pass:android out/module/system/product/overlay/MistRecentsOverlay.apk
rm -f out/module/system/product/overlay/*.idsig
cp ../Mist.apk out/module/system/system_ext/priv-app/Mist/Mist.apk
python -c "import shutil; shutil.make_archive('mist-system', 'zip', 'out/module')"
echo built mist-system.zip
