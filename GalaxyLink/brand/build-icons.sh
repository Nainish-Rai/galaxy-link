#!/bin/bash
# Regenerate the README preview, Mac icon, menu bar template, and Android marks.
# Requires librsvg (rsvg-convert), xmllint and macOS iconutil.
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

# A monochrome, optically spaced version for the menu bar and themed launchers.
SOURCE_DATE_EPOCH=0 rsvg-convert -f pdf -w 18pt -h 18pt link-template.svg -o GalaxyLinkTemplate.pdf
path=$(xmllint --xpath 'string(//*[local-name()="path"]/@d)' link-template.svg)
[[ -n "$path" ]]
res=../android/res
cat > "$res/drawable/galaxy_logo_mono.xml" <<XML
<?xml version="1.0" encoding="utf-8"?>
<!-- Generated from brand/link-template.svg by brand/build-icons.sh. -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp" android:height="108dp"
    android:viewportWidth="36" android:viewportHeight="36">
    <group android:translateX="9" android:translateY="9">
        <path android:strokeWidth="2" android:strokeLineCap="round"
            android:strokeColor="#FFFFFF" android:pathData="$path"/>
    </group>
</vector>
XML

# Keep the interlocking paths identical on both platforms. Android supplies its own mask.
attribute() {
    local value
    value=$(xmllint --xpath "string(//*[@id='$1']/@$2)" galaxy-link.svg)
    [[ -n "$value" ]] || { echo "Missing $1/@$2" >&2; return 1; }
    printf '%s' "$value"
}
blue=$(attribute tile fill)
width=$(attribute links stroke-width)
cat > "$res/drawable/galaxy_logo_back.xml" <<XML
<?xml version="1.0" encoding="utf-8"?>
<!-- Generated from brand/galaxy-link.svg by brand/build-icons.sh. -->
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">
    <solid android:color="$blue"/>
</shape>
XML

# The 108dp adaptive layer includes 18dp of motion padding on each side.
{
    cat <<'XML'
<?xml version="1.0" encoding="utf-8"?>
<!-- Generated from brand/galaxy-link.svg by brand/build-icons.sh. -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp" android:height="108dp"
    android:viewportWidth="1344" android:viewportHeight="1344">
    <group android:translateX="672" android:translateY="672">
XML
    for layer in galaxy mac overlap; do
        stroke=$(attribute "$layer" stroke)
        data=$(attribute "$layer" d)
        echo "        <path android:strokeWidth=\"$width\" android:strokeColor=\"$stroke\""
        echo "            android:pathData=\"$data\"/>"
    done
    echo '    </group>'
    echo '</vector>'
} > "$res/drawable/galaxy_logo_front.xml"
