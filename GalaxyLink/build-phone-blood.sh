#!/bin/bash
# Builds the Blood version of the Android app into build/blood-phone.
#
# The same APK pairs with any Mac by scanning its code. By default it is signed with a throwaway key,
# so it cannot update an installed app. To use your own key, which `bash keys.sh` makes once:
#   GALAXY_REAL_IDENTITY=1 bash build-phone-blood.sh
# GALAXY_SIGNING_DIR names another folder with signing.p12 and signing.pass. release.sh uses it.
# GALAXY_P2P=/path/to/binary packages another mobile data helper, such as the Go one.
set -euo pipefail
cd "$(dirname "$0")"
umask 077
export JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
sdk=/opt/homebrew/share/android-commandlinetools
export ANDROID_NDK_HOME="${ANDROID_NDK_HOME:-$sdk/ndk/29.0.14206865}"
export PATH="$HOME/.blood/bin:$JAVA_HOME/bin:$sdk/build-tools/34.0.0:$PATH"
jar="$sdk/platforms/android-34/android.jar"
out="$PWD/build/blood-phone"
mkdir -p "$out"
work=$(mktemp -d "$out/work.XXXXXX")
trap 'rm -rf "$work"' EXIT

if [[ -n "${GALAXY_SIGNING_DIR:-}" ]]; then
  config="$GALAXY_SIGNING_DIR"
elif [[ "${GALAXY_REAL_IDENTITY:-0}" == 1 ]]; then
  config="$HOME/Library/Application Support/Galaxy Link"
else
  config="$out/throwaway"
  mkdir -p "$config"
  if [[ ! -f "$config/signing.p12" ]]; then
    openssl rand -hex 32 > "$config/signing.pass"
    keytool -genkeypair -alias throwaway -keyalg RSA -keysize 3072 -validity 30 -dname 'CN=Throwaway' \
      -keystore "$config/signing.p12" -storepass:file "$config/signing.pass" 2>/dev/null
  fi
fi

# ZXing reads the QR code. Only its QR reader goes into the app.
zxing="${GALAXY_ZXING:-$HOME/.cache/galaxylink-deps/core-3.5.3.jar}"
if [[ ! -f "$zxing" ]]; then
  mkdir -p "$(dirname "$zxing")"
  curl -fsSL -o "$zxing.part" https://repo1.maven.org/maven2/com/google/zxing/core/3.5.3/core-3.5.3.jar
  mv "$zxing.part" "$zxing"
fi
echo "8d8064c1636fdaef7189dd9055c7d59950a8940a12f2293956446ec3c109fd82  $zxing" | shasum -a 256 -c - >/dev/null

mkdir -p "$work"/{gen,classes,assets,lib/arm64-v8a}
cp brand/HankenGrotesk.ttf brand/HankenGrotesk-OFL.txt ../LICENSE THIRD_PARTY_LICENSES.txt "$work/assets/"
aapt2 compile --dir android/res -o "$work/base.zip"
aapt2 link -A "$work/assets" -I "$jar" --manifest android/AndroidManifest.xml --java "$work/gen" -o "$work/app.apk" "$work/base.zip"
javac --release 8 -Xlint:-options -encoding UTF-8 -cp "$jar:$zxing" -d "$work/classes" $(find blood/phone/java -name '*.java') "$work/gen/local/galaxylink/R.java"

(cd blood && blood build phone --emit cdylib --target android-arm64 --opt z --lto full -o "$work/lib/arm64-v8a/libgalaxy.so")
# Android 16 devices can use 16 KB pages, and an undersized segment fails to load there.
"$ANDROID_NDK_HOME"/toolchains/llvm/prebuilt/darwin-x86_64/bin/llvm-readelf -lW "$work/lib/arm64-v8a/libgalaxy.so" |
  awk '/LOAD/ { n++; if ($NF != "0x4000") bad = 1 } END { exit bad || !n }' || { echo "libgalaxy.so is not 16 KB aligned"; exit 1; }
if [[ -n "${GALAXY_P2P:-}" ]]; then
  cp "$GALAXY_P2P" "$work/lib/arm64-v8a/libgalaxyp2p.so"
else
  bash blood/direct/build.sh android "$work/lib/arm64-v8a/libgalaxyp2p.so"
fi

cd "$work"
(cd classes && jar xf "$zxing" com/google/zxing/common com/google/zxing/qrcode/{decoder,detector,QRCodeReader.class} \
  com/google/zxing/{BarcodeFormat,BinaryBitmap,Binarizer,ChecksumException,DecodeHintType,FormatException,LuminanceSource}.class \
  com/google/zxing/{NotFoundException,PlanarYUVLuminanceSource,Reader,ReaderException,Result,ResultMetadataType,ResultPoint,ResultPointCallback}.class)
jar cf classes.jar -C classes .
d8 --release --min-api 30 --lib "$jar" --output . classes.jar
zip -q -0 app.apk classes.dex
zip -q app.apk lib/arm64-v8a/libgalaxy.so lib/arm64-v8a/libgalaxyp2p.so
zipalign -p 4 app.apk aligned.apk
apksigner sign --ks "$config/signing.p12" --ks-pass "file:$config/signing.pass" --out GalaxyLink.apk aligned.apk
apksigner verify GalaxyLink.apk
cp GalaxyLink.apk classes.dex lib/arm64-v8a/*.so "$out/"
ls -l "$out" | awk 'NF > 8 { print $5, $9 }'
