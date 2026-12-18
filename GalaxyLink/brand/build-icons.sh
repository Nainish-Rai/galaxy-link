#!/bin/bash
# Regenerate the README preview and Mac icon from the editable vector.
# Requires librsvg (rsvg-convert) and macOS iconutil.
set -euo pipefail
cd "$(dirname "$0")"
out=$(mktemp -d)
setdir="$out/GalaxyLink.iconset"
mkdir "$setdir"
trap 'rm "$setdir"/icon_*.png; rmdir "$setdir" "$out"' EXIT
for points in 16 32 128 256 512; do
    for scale in 1 2; do
        size=$((points * scale))
        suffix=""
        if [[ $scale == 2 ]]; then suffix="@2x"; fi
        rsvg-convert -w "$size" -h "$size" galaxy-link.svg -o "$setdir/icon_${points}x${points}${suffix}.png"
    done
done
iconutil -c icns -o GalaxyLink.icns "$setdir"
cp "$setdir/icon_512x512.png" galaxy-link.png
