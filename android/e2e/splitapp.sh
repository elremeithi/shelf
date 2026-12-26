#!/usr/bin/env bash
# Makes a small app in several parts, the way the Play Store delivers most apps: splitapp.sh <a new folder>
# base.apk holds the app, split_config.*.apk its pictures for one kind of screen each.
set -euo pipefail
out="$1"; sdk="${ANDROID_HOME:?}"
tools="$(ls -d "$sdk"/build-tools/* | sort -V | tail -1)"; jar="$(ls "$sdk"/platforms/*/android.jar | sort -V | tail -1)"
mkdir -p "$out/res/values" "$out/res/drawable-xxhdpi" "$out/res/drawable-mdpi"
cat > "$out/AndroidManifest.xml" <<'X'
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="com.example.parts" android:versionCode="7" android:versionName="1.7">
  <uses-sdk android:minSdkVersion="26" android:targetSdkVersion="35" />
  <application android:label="App in parts" android:icon="@drawable/ic" android:hasCode="false" />
</manifest>
X
echo '<resources><string name="one">One</string></resources>' > "$out/res/values/s.xml"
for d in mdpi xxhdpi; do # one point of colour each
  echo iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg== | base64 -d > "$out/res/drawable-$d/ic.png"
done
cd "$out"
"$tools/aapt2" compile --dir res -o res.zip
"$tools/aapt2" link -o base0.apk --manifest AndroidManifest.xml -I "$jar" --split split0.apk:xxhdpi res.zip
[ -f key.jks ] || keytool -genkeypair -keystore key.jks -storepass android -alias k -keyalg RSA -validity 9999 -dname CN=example >/dev/null 2>&1
for p in base:base0 split_config.xxhdpi:split0; do
  "$tools/zipalign" -f 4 "${p#*:}.apk" "${p%%:*}.apk"
  "$tools/apksigner" sign --ks key.jks --ks-pass pass:android "${p%%:*}.apk"
done
rm -f base0.apk split0.apk
ls -l "$out"/*.apk
