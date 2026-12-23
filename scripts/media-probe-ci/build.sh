#!/usr/bin/env bash
set -euxo pipefail
cd "$(git rev-parse --show-toplevel)"
root="$PWD/scripts/media-probe-ci"
out="$PWD/media-probe-build"
sdk="$ANDROID_HOME/build-tools/36.0.0"
jar="$ANDROID_HOME/platforms/android-36/android.jar"
mkdir -p "$out/assets" "$out/test-classes"
# Verify pure-Java multi-failure diagnostic retention and attempt-callback isolation before building APKs.
javac -source 8 -target 8 -d "$out/test-classes" "$root/common/"*.java "$root/test/Limit1ARegressionTest.java"
java -cp "$out/test-classes" nl.atlas.mediaprobe.test.Limit1ARegressionTest
# Entirely generated, job-owned media. No input from a device or repository photos.
ffmpeg -nostdin -y -f lavfi -i color=c=blue:s=64x64 -frames:v 1 -threads 1 "$out/assets/photo.jpg"
ffmpeg -nostdin -y -f lavfi -i color=c=green:s=64x64:r=10 -t 1 -c:v libx264 -pix_fmt yuv420p -threads 1 "$out/assets/video.mp4"
keytool -genkeypair -keystore "$out/probe.jks" -storepass android -keypass android -alias probe -keyalg RSA -keysize 2048 -validity 1 -dname 'CN=Disposable synthetic probe'
for app in producer receiver; do
  dir="$out/$app"
  mkdir -p "$dir/classes" "$dir/dex"
  javac -source 8 -target 8 -classpath "$jar" -d "$dir/classes" "$root/common/"*.java "$root/$app/"*.java
  mapfile -t classes < <(find "$dir/classes" -name '*.class' -print)
  "$sdk/d8" --lib "$jar" --min-api 29 --output "$dir/dex" "${classes[@]}"
  assets=()
  if [[ "$app" == producer ]]; then assets=(-A "$out/assets"); fi
  "$sdk/aapt2" link -I "$jar" --manifest "$root/$app/AndroidManifest.xml" "${assets[@]}" -o "$dir/unsigned.apk"
  (cd "$dir/dex" && zip -j "$dir/unsigned.apk" classes.dex)
  "$sdk/zipalign" -f 4 "$dir/unsigned.apk" "$dir/aligned.apk"
  "$sdk/apksigner" sign --ks "$out/probe.jks" --ks-pass pass:android --key-pass pass:android --out "$out/$app.apk" "$dir/aligned.apk"
  "$sdk/apksigner" verify --print-certs "$out/$app.apk"
done
# PROBE ONLY (#1717), never merged: manage_media.sh runs an instrumented test of the app.
gradle :app:assembleDebugAndroidTest --no-daemon --stacktrace
