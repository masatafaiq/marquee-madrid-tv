#!/usr/bin/env bash
set -euo pipefail

SDK=/opt/android-sdk
BUILD_TOOLS="$SDK/build-tools/35.0.0"
PLATFORM="$SDK/platforms/android-34/android.jar"

PROJ=/home/antigravity/MarqueeMadridLauncher
APP="$PROJ/app"
OUT="$PROJ/build_out"
rm -rf "$OUT"
mkdir -p "$OUT/res_compiled" "$OUT/gen" "$OUT/obj" "$OUT/dex"

echo "1. Compiling resources with aapt2..."
"$BUILD_TOOLS/aapt2" compile --dir "$APP/src/main/res" -o "$OUT/res.zip"

echo "2. Linking resources and manifest..."
"$BUILD_TOOLS/aapt2" link \
  -I "$PLATFORM" \
  --manifest "$APP/src/main/AndroidManifest.xml" \
  --java "$OUT/gen" \
  --min-sdk-version 24 \
  --target-sdk-version 34 \
  --version-code 1 \
  --version-name "1.0.0" \
  -o "$OUT/unsigned_unaligned.apk" \
  "$OUT/res.zip"

echo "3. Compiling Java sources..."
javac --release 11 \
  -classpath "$PLATFORM" \
  -d "$OUT/obj" \
  "$OUT/gen/com/marquee/madridtv/R.java" \
  "$APP/src/main/java/com/marquee/madridtv/MatchesRepository.java" \
  "$APP/src/main/java/com/marquee/madridtv/MainActivity.java"

echo "4. Converting class files to classes.dex with d8..."
"$BUILD_TOOLS/d8" --lib "$PLATFORM" --min-api 24 --output "$OUT/dex" $(find "$OUT/obj" -name '*.class')

echo "5. Adding classes.dex to APK..."
python3 -c "
import zipfile
with zipfile.ZipFile('$OUT/unsigned_unaligned.apk', 'a') as z:
    z.write('$OUT/dex/classes.dex', 'classes.dex')
"

echo "6. Aligning APK with zipalign..."
"$BUILD_TOOLS/zipalign" -f -p 4 "$OUT/unsigned_unaligned.apk" "$OUT/unsigned_aligned.apk"

echo "7. Generating release keystore (if missing) and signing APK..."
KEYSTORE="$PROJ/marquee_release.jks"
if [ ! -f "$KEYSTORE" ]; then
  keytool -genkeypair -v \
    -keystore "$KEYSTORE" \
    -storepass marqueemadrid \
    -keypass marqueemadrid \
    -alias marquee \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Marquee Madrid TV, OU=TV, O=Marquee, L=Baghdad, C=IQ"
fi

"$BUILD_TOOLS/apksigner" sign \
  --ks "$KEYSTORE" \
  --ks-pass pass:marqueemadrid \
  --ks-key-alias marquee \
  --key-pass pass:marqueemadrid \
  --out "$PROJ/MarqueeMadridTV-v1.0.0.apk" \
  "$OUT/unsigned_aligned.apk"

"$BUILD_TOOLS/apksigner" verify --verbose "$PROJ/MarqueeMadridTV-v1.0.0.apk"
ls -lh "$PROJ/MarqueeMadridTV-v1.0.0.apk"
