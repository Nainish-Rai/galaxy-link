#!/bin/bash
# Builds the files of one release in build/release. This publishes and installs nothing.
#   bash release.sh 2.0.0-beta.1
# The phone app is signed with the key in "~/Library/Application Support/Galaxy Link Release".
# Back that folder up: phones only accept updates signed with the same key.
set -euo pipefail
cd "$(dirname "$0")"
umask 077
version=${1:?Which version?}
keys="$HOME/Library/Application Support/Galaxy Link Release"
export JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
export PATH="$JAVA_HOME/bin:/opt/homebrew/share/android-commandlinetools/build-tools/34.0.0:$PATH"
out="$PWD/build/release"
rm -rf "$out"
mkdir -p "$out" "$keys"
if [[ ! -f "$keys/signing.p12" ]]; then
  openssl rand -hex 32 > "$keys/signing.pass"
  keytool -genkeypair -alias galaxylink -keyalg RSA -keysize 4096 -validity 10950 -dname 'CN=Galaxy Link' \
    -keystore "$keys/signing.p12" -storepass:file "$keys/signing.pass" 2>/dev/null
fi

bash build-mac-blood.sh
GALAXY_SIGNING_DIR="$keys" bash build-phone-blood.sh
app="build/blood-mac/Galaxy Link.app"
signer=$(sed -n 's/^  signer=//p' ../install.sh)
codesign --verify --strict --deep -R="certificate leaf = H\"$signer\"" "$app"
grep -q "^  version=$version\$" ../install.sh || { echo "install.sh installs another version"; exit 1; }

# Nothing in a release may name the person who built it.
for f in "$app"/Contents/MacOS/* build/blood-phone/*.so build/blood-phone/classes.dex; do
  if strings - "$f" | grep -qF "$HOME"; then echo "$f contains $HOME"; exit 1; fi
done

# Everyone on the Mac may open it.
chmod -R go+rX "$app"
ditto -c -k --keepParent "$app" "$out/GalaxyLink-$version-mac.zip"
stage=$(mktemp -d)
trap 'rm -rf "$stage"' EXIT
ditto "$app" "$stage/Galaxy Link.app"
ln -s /Applications "$stage/Applications"
hdiutil create -quiet -volname "Galaxy Link" -srcfolder "$stage" -format UDZO "$out/GalaxyLink-$version-mac.dmg"
cp build/blood-phone/GalaxyLink.apk "$out/GalaxyLink-$version-android.apk"
apksigner verify --print-certs "$out/GalaxyLink-$version-android.apk" | grep "SHA-256"
(cd "$out" && shasum -a 256 -- * > SHA256SUMS && cat SHA256SUMS)
chmod 644 "$out"/*
