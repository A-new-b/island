#!/usr/bin/env bash
# Dependency-free debug build using the Android SDK, JDK 17+ and zip.
set -eu
cd "$(dirname "$0")"
sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
tools=${BUILD_TOOLS:-"$sdk/build-tools/35.0.0"}
android=${ANDROID_JAR:-"$sdk/platforms/android-35/android.jar"}
src=mobile/src/main
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
mkdir -p build "$out/res/drawable-nodpi" "$out/classes" "$out/assets/web"
cp -R ../frontend/{*.js,*.css,index.html,manifest.webmanifest,assets,LICENSE-lucide} "$out/assets/web/"
cp ../frontend/assets/icon-512.png "$out/res/drawable-nodpi/island.png"
"$tools/aapt2" compile --dir "$out/res" -o "$out/resources.zip"
"$tools/aapt2" link -o "$out/base.apk" -I "$android" --manifest "$src/AndroidManifest.xml" \
    --min-sdk-version 26 --target-sdk-version 35 --version-code 3 --version-name 0.3.0 \
    -A "$out/assets" "$out/resources.zip"
javac --release 11 -encoding UTF-8 -classpath "$android" -d "$out/classes" "$src"/java/app/island/mobile/*.java
"$tools/d8" --min-api 26 --lib "$android" --output "$out" "$out"/classes/app/island/mobile/*.class
(cd "$out" && zip -q base.apk classes.dex)
"$tools/zipalign" -f 4 "$out/base.apk" "$out/aligned.apk"
key=build/debug.keystore
if [ ! -f "$key" ]; then
    keytool -genkeypair -keystore "$key" -storepass android -keypass android -alias androiddebugkey \
        -keyalg RSA -keysize 2048 -validity 10000 -dname 'CN=Island Local Debug'
fi
"$tools/apksigner" sign --ks "$key" --ks-pass pass:android --out build/Island-debug.apk "$out/aligned.apk"
"$tools/apksigner" verify build/Island-debug.apk
