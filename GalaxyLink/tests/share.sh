#!/bin/bash
# Query Android's resolver only. Never open a photo or start an actual share.
set -euo pipefail
cd "$(dirname "$0")/.."
[[ "$(adb -d shell getprop ro.product.model)" == "SM-S931B" ]]
for type in image/heif image/heic image/jpeg image/png image/webp 'image/*' text/plain video/mp4 application/pdf; do
  result=$(adb -d shell "cmd package query-activities --components --user 0 -a android.intent.action.SEND -c android.intent.category.DEFAULT -t '$type' -p local.galaxylink")
  echo "$type → $result"
  if [[ "$type" == image/* ]]; then
    [[ "$result" == "local.galaxylink/.ShareImage" ]]
  else
    [[ "$result" == "No activities found" ]]
  fi
done
result=$(adb -d shell "cmd package query-activities --components --user 0 -a android.intent.action.SEND_MULTIPLE -t 'image/*' -p local.galaxylink")
echo "Multiple images → $result"
[[ "$result" == "No activities found" ]]
label=$(adb -d shell 'cmd package query-activities --user 0 -a android.intent.action.SEND -t image/heif -p local.galaxylink' | awk '/labelRes=/ && !found {split($1,kv,"=");print kv[2];found=1}')
[[ -n "$label" ]]
/opt/homebrew/share/android-commandlinetools/build-tools/34.0.0/aapt2 dump resources build/GalaxyLink.apk | grep -F -A1 "resource $label string/send_mac" | grep -F '"Send to Mac"'
