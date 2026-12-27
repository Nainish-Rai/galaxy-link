#!/bin/bash
# Query the live Android resolver only. Never open a photo or start a share.
set -euo pipefail
cd "$(dirname "$0")/.."
[[ "$(adb -d shell getprop ro.product.model)" == "SM-S931B" ]]
for type in image/heif image/heic image/jpeg image/png image/webp 'image/*' text/plain video/mp4 application/pdf; do
  result=$(adb -d shell "cmd package query-activities --components --user 0 -a android.intent.action.SEND -c android.intent.category.DEFAULT -t '$type' -p local.galaxylink" | tr -d '\r' | LC_ALL=C sort)
  echo "$type → $result"
  expected="local.galaxylink/.DropShare"
  if [[ "$type" == image/* ]]; then
    expected+=$'\nlocal.galaxylink/.ShareImage'
  elif [[ "$type" == text/plain ]]; then
    expected+=$'\nlocal.galaxylink/.HandoffShare'
  fi
  [[ "$result" == "$expected" ]]
done
result=$(adb -d shell "cmd package query-activities --components --user 0 -a android.intent.action.SEND_MULTIPLE -t 'image/*' -p local.galaxylink")
echo "Multiple images → $result"
[[ "$result" == "No activities found" ]]
# With two image targets, the order depends on which was used last.
labels=$(adb -d shell 'cmd package query-activities --user 0 -a android.intent.action.SEND -t image/heif -p local.galaxylink' | awk '/labelRes=/ {split($1,kv,"=");print kv[2]}')
resources=$(/opt/homebrew/share/android-commandlinetools/build-tools/34.0.0/aapt2 dump resources build/GalaxyLink.apk)
for name in send_mac drop_mac; do
  label=$(awk -v key="string/$name" '$1=="resource" && $3==key {print $2}' <<<"$resources")
  [[ -n "$label" ]]
  grep -Fx "$label" <<<"$labels"
done
python3 tests/share-manifest.py
