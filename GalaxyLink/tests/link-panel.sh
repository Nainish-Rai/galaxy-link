#!/bin/bash
# Exercise the real AppKit controls with a synthetic peer and inert callbacks.
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build
folder=$(mktemp -d "$PWD/build/overview.XXXXXX")
echo "$folder"
app="$folder/PanelChecks.app/Contents"
mkdir -p "$app"/{MacOS,Resources}
cp brand/GalaxyLinkTemplate.pdf brand/HankenGrotesk.ttf "$app/Resources/"
swiftc -warnings-as-errors mac/Lime.swift mac/LinkPanel.swift tests/link-panel.swift -o "$app/MacOS/PanelChecks"
"$app/MacOS/PanelChecks" "$folder"
