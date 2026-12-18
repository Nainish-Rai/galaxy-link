#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
umask 077
config="$HOME/Library/Application Support/Galaxy Link"
[[ "$(adb -d shell getprop ro.product.model)" == "SM-S931B" ]] || { echo "Expected the paired Samsung"; exit 1; }
adb -d install --user 0 -r build/GalaxyLink.apk
adb -d shell am start --user 0 -n local.galaxylink/.Main
for i in {1..12}; do
    if adb -d shell test -s /sdcard/Android/data/local.galaxylink/files/tls-phone.der; then break; fi
    sleep 1
done
adb -d pull /sdcard/Android/data/local.galaxylink/files/tls-phone.der build/phone.der
openssl x509 -inform DER -in build/phone.der -noout
if [[ -e "$config/phone.der" ]]; then
    cmp -s build/phone.der "$config/phone.der" || { echo "Phone identity changed. Review before pairing."; exit 1; }
else
    install -m 600 build/phone.der "$config/phone.der"
fi
for i in {1..15}; do
    if adb -d shell test -s /sdcard/Android/data/local.galaxylink/files/discovery.der; then break; fi
    sleep 1
done
adb -d pull /sdcard/Android/data/local.galaxylink/files/discovery.der build/discovery.der
openssl pkey -pubin -inform DER -in build/discovery.der -noout
if [[ -e "$config/discovery.der" ]]; then
    cmp -s build/discovery.der "$config/discovery.der" || { echo "Discovery identity changed. Review before pairing."; exit 1; }
else
    install -m 600 build/discovery.der "$config/discovery.der"
fi
