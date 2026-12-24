#!/usr/bin/env bash
# build.sh <out.apk>: a tiny app for the copies check, signed with a key made here and thrown away.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd); out=$1; work=$(mktemp -d)
bt=$(ls -d "$ANDROID_HOME"/build-tools/*/ | sort -V | tail -1); jar=$(ls "$ANDROID_HOME"/platforms/android-3*/android.jar | sort -V | tail -1)
"$bt/aapt2" link -I "$jar" --manifest "$here/AndroidManifest.xml" -o "$work/a.apk"
javac -nowarn -source 8 -target 8 -cp "$jar" -d "$work/c" "$here/Caller.java"
"$bt/d8" --lib "$jar" --min-api 23 --output "$work" "$work"/c/test/caller/*.class
(cd "$work" && zip -q a.apk classes.dex)
"$bt/zipalign" -f 4 "$work/a.apk" "$work/b.apk"
keytool -genkeypair -keystore "$work/k.p12" -storetype PKCS12 -storepass android -alias t -keyalg RSA -keysize 2048 -validity 2 -dname 'CN=CI test'
"$bt/apksigner" sign --ks "$work/k.p12" --ks-pass pass:android --out "$out" "$work/b.apk"
