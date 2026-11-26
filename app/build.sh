#!/usr/bin/env bash
# Baut CleanDesktop.apk ohne Gradle – nur mit Android SDK (Build-Tools 35, Plattform 34) und JDK 17+.
#
#   bash build.sh
#
# Signatur: Standardmaessig wird ../../CleanDesktop-keystore/darkhome.keystore benutzt (liegt bewusst
# NICHT im Repository). Eigener Schluessel:  KEYSTORE=/pfad/zu/key.keystore KS_PASS=geheim bash build.sh
# Gibt es keinen, wird ein neuer erzeugt (dann lassen sich bereits installierte Versionen nicht updaten).
set -euo pipefail
cd "$(dirname "$0")"

SDK="${ANDROID_HOME:-$LOCALAPPDATA/Android/Sdk}"
BT="$SDK/build-tools/35.0.0"
JAR="$SDK/platforms/android-34/android.jar"
OUT=build
KEYSTORE="${KEYSTORE:-../../CleanDesktop-keystore/darkhome.keystore}"
KS_PASS="${KS_PASS:-darkhome}"
KS_ALIAS="${KS_ALIAS:-darkhome}"

EXE=""; BAT=""
case "$(uname -s)" in MINGW*|MSYS*|CYGWIN*) EXE=".exe"; BAT=".bat";; esac

rm -rf "$OUT"; mkdir -p "$OUT/classes" "$OUT/dex"

# 1. Ressourcen
"$BT/aapt2$EXE" compile --dir res -o "$OUT/res.zip"
"$BT/aapt2$EXE" link -o "$OUT/unsigned.apk" -I "$JAR" --manifest AndroidManifest.xml \
    --rename-manifest-package com.cleandesktop.launcher \
    --java "$OUT/gen" "$OUT/res.zip" --min-sdk-version 28 --target-sdk-version 30

# 2. Java -> Bytecode -> DEX
javac --release 8 -classpath "$JAR" -Xlint:-options -encoding UTF-8 \
    -d "$OUT/classes" $(find src "$OUT/gen" -name '*.java')
"$BT/d8$BAT" --release --min-api 28 --lib "$JAR" --output "$OUT/dex" $(find "$OUT/classes" -name '*.class')

# 3. Zusammenpacken, ausrichten, signieren
cp "$OUT/unsigned.apk" "$OUT/with-dex.apk"
(cd "$OUT/dex" && zip -q -j ../with-dex.apk classes.dex) 2>/dev/null || \
    (cd "$OUT/dex" && jar uf ../with-dex.apk classes.dex)
"$BT/zipalign$EXE" -f -p 4 "$OUT/with-dex.apk" "$OUT/aligned.apk"

if [ ! -f "$KEYSTORE" ]; then
    echo "Kein Keystore unter $KEYSTORE - erzeuge einen neuen."
    mkdir -p "$(dirname "$KEYSTORE")"
    keytool -genkeypair -keystore "$KEYSTORE" -alias "$KS_ALIAS" -keyalg RSA -keysize 2048 -validity 10000 \
        -storepass "$KS_PASS" -keypass "$KS_PASS" -dname "CN=CleanDesktop" >/dev/null 2>&1
fi
"$BT/apksigner$BAT" sign --ks "$KEYSTORE" --ks-key-alias "$KS_ALIAS" --ks-pass "pass:$KS_PASS" --key-pass "pass:$KS_PASS" \
    --out CleanDesktop.apk "$OUT/aligned.apk"
rm -f CleanDesktop.apk.idsig
echo "OK -> $(pwd)/CleanDesktop.apk"
